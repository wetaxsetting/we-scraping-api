package com.kosign.wecms.domain.weinvoice.service;

import com.kosign.wecms.domain.weinvoice.catalog.CatalogWorkbook;
import com.kosign.wecms.common.exception.BusinessException;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.Account;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.AccountImportRequest;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.AccountSaveRequest;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.ChartResponse;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.ImportError;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.ImportRow;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.ImportSummary;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.DefaultVersion;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.DefaultVersionRequest;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.DefaultVersionsResponse;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.PostingDefaults;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.Result;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.Usage;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerRules;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerStandard;
import com.kosign.wecms.domain.weinvoice.common.CompanyAccessGuard;
import com.kosign.wecms.domain.weinvoice.repository.LedgerRepository;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Chart of accounts and posting defaults of one managed MST (UI Spec v1.2 §3.16; posting defaults §3.9).
 * The chart is copied from the TT99 standard the first time the MST's chart is read; from then on it is the user's.
 *
 * <p>Record: docs/features/addon-service/weinvoice/weinvoice-ledger-catalog-v1-2-2026-12-02.md.
 */
@Service
public class LedgerService {

    private final LedgerRepository repo;
    private final CompanyAccessGuard guard;

    public LedgerService(LedgerRepository repo, CompanyAccessGuard guard) {
        this.repo = repo;
        this.guard = guard;
    }

    public ChartResponse chart(String mstIn) {
        String mst = guard.requireCompany(mstIn).mst();
        String owner = guard.ownerId();
        List<Account> chart = loadChart(owner, mst);
        Map<String, String> defaults = repo.defaults(owner, mst);
        List<Usage> usage = new ArrayList<>();
        repo.usage(owner, mst).forEach((no, n) -> usage.add(new Usage(no, n)));
        usage.sort((a, b) -> a.no().compareTo(b.no()));
        return new ChartResponse(chart, customized(chart, defaults), PostingDefaults.fromMap(defaults), usage);
    }

    /** Excel list of the chart ({@code template=true}: the empty import template). */
    public CatalogWorkbook.ExportFile exportAccounts(String mstIn, boolean template) {
        var company = guard.requireCompany(mstIn);
        if (template) return CatalogWorkbook.accountsTemplate();
        return CatalogWorkbook.accounts(company.companyName(), company.mst(),
                loadChart(guard.ownerId(), company.mst()));
    }

    /** Chart of the MST, copying the standard chart on first use. Also used by the item catalogue and journal. */
    public List<Account> loadChart(String owner, String mst) {
        if (!repo.initialized(owner, mst, LedgerRepository.CTLG_ACCOUNTS)) {
            repo.seedChart(owner, mst, LedgerStandard.chart(), LedgerStandard.DEFAULTS.toMap(), guard.userId(), true);
        }
        return repo.accounts(owner, mst);
    }

    public Result save(String mstIn, AccountSaveRequest req) {
        if (req == null || req.account() == null) throw new BusinessException("WBE3045");
        String mst = guard.requireCompany(mstIn).mst();
        String owner = guard.ownerId();
        List<Account> chart = loadChart(owner, mst);
        String original = LedgerRules.blankToNull(req.original());
        if (original != null && LedgerRules.find(chart, original) == null) return Result.fail("parent_missing");
        String err = LedgerRules.validateAccount(chart, req.account(), original);
        if (err != null) return Result.fail(err);
        Account stored = original == null ? null : LedgerRules.find(chart, original);
        Account a = LedgerRules.normalize(req.account(), stored != null && stored.std());
        repo.saveAccount(owner, mst, a, original, guard.userId());
        return Result.success(a.no());
    }

    /** {@code has_children} / {@code in_use} (params {@code u} = number of references) or ok. */
    public Result delete(String mstIn, String no) {
        String mst = guard.requireCompany(mstIn).mst();
        String owner = guard.ownerId();
        List<Account> chart = loadChart(owner, mst);
        if (LedgerRules.find(chart, no) == null) return Result.success();
        if (LedgerRules.hasChildren(chart, no)) return Result.fail("has_children");
        int used = repo.usage(owner, mst).getOrDefault(no, 0);
        if (used > 0) return Result.fail("in_use", Map.of("u", String.valueOf(used)));
        repo.deleteAccount(owner, mst, no);
        return Result.success();
    }

    /** Stop / resume an account together with all its child accounts. */
    public Result setActive(String mstIn, String no, boolean active) {
        String mst = guard.requireCompany(mstIn).mst();
        String owner = guard.ownerId();
        List<Account> chart = loadChart(owner, mst);
        if (LedgerRules.find(chart, no) == null) return Result.fail("parent_missing");
        repo.setActive(owner, mst, LedgerRules.subtree(chart, no), active, guard.userId());
        return Result.success(no);
    }

    /** Restores the standard chart and the standard posting defaults (prototype "Khôi phục danh mục chuẩn"). */
    public ChartResponse reset(String mstIn) {
        String mst = guard.requireCompany(mstIn).mst();
        String owner = guard.ownerId();
        // Accounts outside the standard chart are deleted by the reset; posting defaults are reset too, but items,
        // journal rules and saved vouchers would keep pointing at the deleted numbers → refuse and name them.
        Set<String> removed = new HashSet<>();
        loadChart(owner, mst).forEach(a -> removed.add(a.no()));
        LedgerStandard.chart().forEach(a -> removed.remove(a.no()));
        List<String> blocked = new ArrayList<>();
        repo.referencesOutsideDefaults(owner, mst).entrySet().stream()
                .filter(e -> removed.contains(e.getKey()) && e.getValue() > 0)
                .sorted(Map.Entry.comparingByKey())
                .forEach(e -> blocked.add(e.getKey() + " (" + e.getValue() + ")"));
        if (!blocked.isEmpty()) throw new BusinessException("WBE3048", String.join(", ", blocked));
        repo.seedChart(owner, mst, LedgerStandard.chart(), LedgerStandard.DEFAULTS.toMap(), guard.userId(), false);
        return chart(mst);
    }

    /**
     * Applies imported rows in order ({@code add}: new numbers only, existing ones skipped; {@code update}: also
     * overwrite existing ones). A row may name its parent; without one the longest existing prefix is used.
     * Each row is validated against the chart as it stands after the previous rows.
     */
    public ImportSummary importAccounts(String mstIn, AccountImportRequest req) {
        String mst = guard.requireCompany(mstIn).mst();
        String owner = guard.ownerId();
        boolean update = req != null && "update".equals(req.mode());
        List<Account> chart = new ArrayList<>(loadChart(owner, mst));
        List<Account> toWrite = new ArrayList<>();
        List<ImportError> errors = new ArrayList<>();
        int added = 0;
        int updated = 0;
        int skipped = 0;
        for (ImportRow r : req == null || req.rows() == null ? List.<ImportRow>of() : req.rows()) {
            String no = LedgerRules.trim(r.no());
            Account existing = LedgerRules.find(chart, no);
            if (existing != null && !update) {
                skipped++;
                continue;
            }
            String parent = LedgerRules.blankToNull(r.parent());
            if (parent == null && existing != null) {
                parent = existing.parent();
            } else if (parent == null && !no.isEmpty()) {
                Set<String> nos = new HashSet<>();
                chart.forEach(a -> nos.add(a.no()));
                parent = LedgerStandard.parentOf(no, nos);
            }
            // A file without a (valid) Tính chất keeps the stored nature; a new account takes its parent's (prototype
            // "Thêm" form copies the parent's nature too), "D" only without a parent.
            String nature = LedgerRules.natureCode(r.nature());
            if (nature == null) {
                Account p = LedgerRules.find(chart, parent);
                nature = existing != null ? existing.nature() : p != null ? p.nature() : "D";
            }
            String name = LedgerRules.blankToNull(r.name()) == null && existing != null ? existing.name() : r.name();
            Account a = new Account(no, name, parent, nature, r.desc() == null && existing != null ? existing.desc() : r.desc(),
                    existing != null && existing.fx(), existing == null ? "" : existing.track(),
                    existing != null && existing.trackBank(),
                    r.nameEn() == null && existing != null ? existing.nameEn() : r.nameEn(),
                    r.nameKo() == null && existing != null ? existing.nameKo() : r.nameKo(),
                    r.active() == null ? existing == null || existing.active() : r.active(), false);
            String err = LedgerRules.validateAccount(chart, a, existing == null ? null : no);
            if (err != null) {
                errors.add(new ImportError(no, err));
                continue;
            }
            Account n = LedgerRules.normalize(a, existing != null && existing.std());
            if (existing != null) {
                chart.set(chart.indexOf(existing), n);
                updated++;
            } else {
                chart.add(n);
                added++;
            }
            toWrite.removeIf(x -> x.no().equals(n.no()));
            toWrite.add(n);
        }
        repo.upsertAccounts(owner, mst, toWrite, guard.userId());
        return new ImportSummary(added, updated, skipped, errors);
    }

    /**
     * Saves the posting defaults of the version valid today (the pre-v1.4 single-set call). Every posting default must be
     * an active detail (leaf) account; error = {@code missing|inactive|parent}.
     */
    public Result saveDefaults(String mstIn, PostingDefaults d) {
        String mst = guard.requireCompany(mstIn).mst();
        List<DefaultVersion> versions = repo.defaultVersions(guard.ownerId(), mst);
        String today = LocalDate.now().toString();
        String from = versions.stream().filter(v -> v.validOn(today)).map(DefaultVersion::from).findFirst()
                .orElse(versions.isEmpty() ? null : versions.get(versions.size() - 1).from());
        return saveDefaultVersion(mstIn, new DefaultVersionRequest(from, null, d)).result();
    }

    /** "Khôi phục mặc định" (UI Spec v1.4 §3.25): back to one standard version valid for all time. */
    public Result resetDefaults(String mstIn) {
        String mst = guard.requireCompany(mstIn).mst();
        String owner = guard.ownerId();
        loadChart(owner, mst);
        repo.saveDefaults(owner, mst, LedgerStandard.DEFAULTS.toMap(), guard.userId());
        return Result.success();
    }

    /** Versions of the posting defaults (UI Spec v1.4 §3.25); seeds the standard version on first use (D4). */
    public DefaultVersionsResponse defaultVersions(String mstIn) {
        String mst = guard.requireCompany(mstIn).mst();
        String owner = guard.ownerId();
        loadChart(owner, mst);
        return new DefaultVersionsResponse(Result.success(), repo.defaultVersions(owner, mst));
    }

    /**
     * Edits one version: in place, or "Áp dụng từ ngày X" — the version ends X − 1 and a new version from X keeps the
     * old end. X must be after the version start and inside it (error {@code apply_from}). Accounts as
     * {@link #saveDefaults}.
     */
    public DefaultVersionsResponse saveDefaultVersion(String mstIn, DefaultVersionRequest req) {
        if (req == null || req.defaults() == null) throw new BusinessException("WBE3045");
        String mst = guard.requireCompany(mstIn).mst();
        String owner = guard.ownerId();
        List<Account> chart = loadChart(owner, mst);
        Map<String, String> m = new LinkedHashMap<>();
        req.defaults().toMap().forEach((k, v) -> m.put(k, LedgerRules.trim(v)));
        for (Map.Entry<String, String> e : m.entrySet()) {
            if (e.getValue().isEmpty()) return fail(owner, mst, Result.fail("missing", Map.of("key", e.getKey())));
            String st = LedgerRules.postable(chart, e.getValue());
            if (!"ok".equals(st)) return fail(owner, mst, Result.fail(st, Map.of("key", e.getKey(), "a", e.getValue())));
        }
        PostingDefaults d = PostingDefaults.fromMap(m);
        List<DefaultVersion> versions = new ArrayList<>(repo.defaultVersions(owner, mst));
        if (versions.isEmpty()) versions.add(new DefaultVersion(null, null, LedgerStandard.DEFAULTS));
        String key = LedgerRules.blankToNull(req.versionFrom());
        int i = 0;
        while (i < versions.size() && !Objects.equals(versions.get(i).from(), key)) i++;
        if (i == versions.size()) throw new BusinessException("WBE3045");
        DefaultVersion sel = versions.get(i);
        String x = LedgerRules.blankToNull(req.applyFrom());
        if (x == null) {
            versions.set(i, new DefaultVersion(sel.from(), sel.to(), d));
        } else {
            LocalDate at;
            try {
                at = LocalDate.parse(x.length() > 10 ? x.substring(0, 10) : x);
            } catch (DateTimeParseException ex) {
                return fail(owner, mst, Result.fail("apply_from", Map.of("a", x)));
            }
            String iso = at.toString();
            if ((sel.from() != null && iso.compareTo(sel.from()) <= 0) || (sel.to() != null && iso.compareTo(sel.to()) > 0)) {
                return fail(owner, mst, Result.fail("apply_from", Map.of("a", iso)));
            }
            versions.set(i, new DefaultVersion(sel.from(), at.minusDays(1).toString(), sel.defaults()));
            versions.add(i + 1, new DefaultVersion(iso, sel.to(), d));
        }
        repo.saveDefaultVersions(owner, mst, versions, guard.userId());
        return new DefaultVersionsResponse(Result.success(), repo.defaultVersions(owner, mst));
    }

    private DefaultVersionsResponse fail(String owner, String mst, Result r) {
        return new DefaultVersionsResponse(r, repo.defaultVersions(owner, mst));
    }

    /** Different from the standard chart / defaults → the screen offers "restore standard". */
    static boolean customized(List<Account> chart, Map<String, String> defaults) {
        List<Account> std = LedgerStandard.chart();
        if (chart.size() != std.size()) return true;
        Map<String, Account> byNo = new LinkedHashMap<>();
        chart.forEach(a -> byNo.put(a.no(), a));
        for (Account s : std) {
            Account a = byNo.get(s.no());
            if (a == null || !a.std() || !Objects.equals(a.name(), s.name()) || !Objects.equals(a.parent(), s.parent())
                    || !Objects.equals(a.nature(), s.nature()) || a.active() != s.active()
                    || !Objects.equals(a.nameEn(), s.nameEn()) || !Objects.equals(a.nameKo(), s.nameKo())
                    || !a.desc().isEmpty() || a.fx() || !a.track().isEmpty() || a.trackBank()) {
                return true;
            }
        }
        return !LedgerStandard.DEFAULTS.toMap().equals(defaults);
    }
}
