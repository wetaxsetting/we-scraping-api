package com.kosign.wecms.domain.weinvoice.service;

import com.kosign.wecms.common.exception.BusinessException;
import com.kosign.wecms.domain.weinvoice.catalog.CatalogWorkbook;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.Account;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.BatchResult;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.BatchRowResult;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.BulkPatch;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.CatalogResponse;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.FieldError;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.Group;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.GroupSaveRequest;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.HistoryEntry;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.Item;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.Result;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.Unit;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.UnitSuggestion;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerRules;
import com.kosign.wecms.domain.weinvoice.common.CompanyAccessGuard;
import com.kosign.wecms.domain.weinvoice.repository.ItemCatalogRepository;
import com.kosign.wecms.domain.weinvoice.repository.LedgerRepository;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Item catalogue of one managed MST: groups, units, items (UI Spec v1.2 §3.17). Catalogue only — items are not
 * linked to invoice lines yet and there is no stock. The 5 standard groups and 45 units are copied on first read.
 *
 * <p>Record: docs/features/addon-service/weinvoice/weinvoice-ledger-catalog-v1-2-2026-12-02.md.
 */
@Service
public class ItemCatalogService {

    private final ItemCatalogRepository repo;
    private final LedgerRepository ledgerRepo;
    private final LedgerService ledger;
    private final CompanyAccessGuard guard;

    public ItemCatalogService(ItemCatalogRepository repo, LedgerRepository ledgerRepo, LedgerService ledger,
                              CompanyAccessGuard guard) {
        this.repo = repo;
        this.ledgerRepo = ledgerRepo;
        this.ledger = ledger;
        this.guard = guard;
    }

    public CatalogResponse catalog(String mstIn) {
        String mst = mst(mstIn);
        String owner = guard.ownerId();
        ensureSeeded(owner, mst);
        return new CatalogResponse(repo.groups(owner, mst), repo.units(owner, mst), repo.items(owner, mst));
    }

    /**
     * Excel list of items ({@code ids} = the rows the screen shows after its filters; empty = all) or, with
     * {@code template}, the import template.
     */
    public CatalogWorkbook.ExportFile exportItems(String mstIn, List<String> ids, boolean template) {
        String mst = mst(mstIn);
        if (template) return CatalogWorkbook.itemsTemplate();
        String owner = guard.ownerId();
        ensureSeeded(owner, mst);
        Map<String, String> unitNames = new HashMap<>();
        repo.units(owner, mst).forEach(u -> unitNames.put(u.id(), u.name()));
        List<Item> items = repo.items(owner, mst);
        if (ids != null && !ids.isEmpty()) {
            Map<String, Item> byId = new HashMap<>();
            items.forEach(it -> byId.put(it.id(), it));
            items = ids.stream().map(byId::get).filter(Objects::nonNull).toList();
        }
        return CatalogWorkbook.items(mst, items, unitNames);
    }

    public CatalogWorkbook.ExportFile exportUnits(String mstIn) {
        String mst = mst(mstIn);
        String owner = guard.ownerId();
        ensureSeeded(owner, mst);
        return CatalogWorkbook.units(mst, repo.units(owner, mst));
    }

    /* ------------------------------------------------------------ groups */

    public Result saveGroup(String mstIn, GroupSaveRequest req) {
        if (req == null || req.group() == null) throw new BusinessException("WBE3045");
        String mst = mst(mstIn);
        String owner = guard.ownerId();
        ensureSeeded(owner, mst);
        List<Group> groups = repo.groups(owner, mst);
        String original = LedgerRules.blankToNull(req.original());
        if (original != null && groups.stream().noneMatch(g -> g.code().equals(original))) {
            throw new BusinessException("WBE3045");
        }
        Group g = req.group();
        String err = LedgerRules.validateGroup(groups, g, original);
        if (err != null) return Result.fail(err);
        Group clean = new Group(g.code().trim(), g.name().trim(), g.prefix().trim(), g.active(), false, 0);
        repo.saveGroup(owner, mst, clean, original, guard.userId());
        return Result.success(clean.code());
    }

    public Result setGroupActive(String mstIn, String code, boolean active) {
        String mst = mst(mstIn);
        repo.setGroupActive(guard.ownerId(), mst, code, active, guard.userId());
        return Result.success(code);
    }

    /** {@code cat.err.group_used} (params {@code n}) while items belong to the group. */
    public Result deleteGroup(String mstIn, String code) {
        String mst = mst(mstIn);
        String owner = guard.ownerId();
        Group g = repo.groups(owner, mst).stream().filter(x -> x.code().equals(code)).findFirst().orElse(null);
        if (g == null) return Result.success();
        if (g.items() > 0) return Result.fail("cat.err.group_used", Map.of("n", String.valueOf(g.items())));
        repo.deleteGroup(owner, mst, code);
        return Result.success();
    }

    /* ------------------------------------------------------------ units */

    /** Create ({@code id} empty) or update; errors {@code cat.err.unit_*} / {@code alias_*} with params {@code a}, {@code u}. */
    public Result saveUnit(String mstIn, Unit u) {
        if (u == null) throw new BusinessException("WBE3045");
        String mst = mst(mstIn);
        String owner = guard.ownerId();
        ensureSeeded(owner, mst);
        List<Unit> units = repo.units(owner, mst);
        Long id = parseId(u.id());
        if (id != null && units.stream().noneMatch(x -> x.id().equals(u.id().trim()))) id = null;
        Unit probe = new Unit(id == null ? null : String.valueOf(id), u.name(), u.desc(), u.aliases(), u.active(), 0);
        String[] err = LedgerRules.validateUnit(units, probe);
        if (err != null) {
            Map<String, String> p = new HashMap<>();
            if (err[1] != null) p.put("a", err[1]);
            if (err[2] != null) p.put("u", err[2]);
            return Result.fail(err[0], p);
        }
        String aliases = String.join("; ", LedgerRules.aliasList(u.aliases()));
        Unit clean = new Unit(probe.id(), u.name().trim(), LedgerRules.trim(u.desc()), aliases, u.active(), 0);
        long saved = repo.saveUnit(owner, mst, clean, id, guard.userId());
        return Result.success(String.valueOf(saved));
    }

    public Result setUnitsActive(String mstIn, List<String> ids, boolean active) {
        String mst = mst(mstIn);
        repo.setUnitsActive(guard.ownerId(), mst, parseIds(ids), active, guard.userId());
        return Result.success();
    }

    /** {@code cat.err.unit_used} (params {@code n}) while an item uses the unit. */
    public Result deleteUnit(String mstIn, String id) {
        String mst = mst(mstIn);
        String owner = guard.ownerId();
        Unit u = repo.units(owner, mst).stream().filter(x -> x.id().equals(id)).findFirst().orElse(null);
        if (u == null) return Result.success();
        if (u.items() > 0) return Result.fail("cat.err.unit_used", Map.of("n", String.valueOf(u.items())));
        repo.deleteUnit(owner, mst, Long.parseLong(u.id()));
        return Result.success();
    }

    /** Units written on the MST's invoice lines that match no unit name / alias yet, most frequent first. */
    public List<UnitSuggestion> unitSuggestions(String mstIn) {
        String mst = mst(mstIn);
        String owner = guard.ownerId();
        ensureSeeded(owner, mst);
        List<Unit> units = repo.units(owner, mst);
        List<UnitSuggestion> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (UnitSuggestion s : repo.invoiceUnits(mst)) {
            String k = LedgerRules.lowerKey(s.name());
            if (LedgerRules.findUnit(units, s.name()) != null || s.name().length() > 50) continue;
            if (!seen.add(k)) {
                // same unit written with other spacing / case: merge counts
                for (int i = 0; i < out.size(); i++) {
                    if (LedgerRules.lowerKey(out.get(i).name()).equals(k)) {
                        out.set(i, new UnitSuggestion(out.get(i).name(), out.get(i).count() + s.count()));
                    }
                }
                continue;
            }
            out.add(s);
        }
        out.sort((a, b) -> Long.compare(b.count(), a.count()));
        return out;
    }

    /* ------------------------------------------------------------ items */

    /** Create ({@code id} empty) or update one item; field errors as the prototype's {@code ItemErr[]}. */
    public Result saveItem(String mstIn, Item it) {
        if (it == null) throw new BusinessException("WBE3045");
        String mst = mst(mstIn);
        String owner = guard.ownerId();
        Ctx c = context(owner, mst);
        Item stored = byId(c.items, it.id());
        Item probe = withId(it, stored == null ? null : stored.id());
        List<FieldError> errs = LedgerRules.validateItem(probe, c.items, c.groups, c.units, c.chart);
        if (!errs.isEmpty()) return Result.fields(errs);
        long id = repo.saveItem(owner, mst, probe, stored == null ? null : Long.parseLong(stored.id()),
                stored == null ? "created" : changeNote(stored, probe), guard.userId());
        return Result.success(String.valueOf(id));
    }

    /**
     * Saves several items (Excel import). Rows are validated in order against the catalogue as it stands after
     * the previous rows; an invalid row is reported and skipped, the others are saved.
     */
    public BatchResult saveItems(String mstIn, List<Item> items) {
        String mst = mst(mstIn);
        String owner = guard.ownerId();
        Ctx c = context(owner, mst);
        List<Item> current = new ArrayList<>(c.items);
        List<BatchRowResult> rows = new ArrayList<>();
        int saved = 0;
        List<Item> in = items == null ? List.of() : items;
        for (int i = 0; i < in.size(); i++) {
            Item it = in.get(i);
            Item stored = byId(current, it.id());
            if (stored == null && it.code() != null) {
                stored = current.stream().filter(x -> x.code().equalsIgnoreCase(it.code().trim())).findFirst().orElse(null);
            }
            Item probe = withId(it, stored == null ? null : stored.id());
            List<FieldError> errs = LedgerRules.validateItem(probe, current, c.groups, c.units, c.chart);
            if (!errs.isEmpty()) {
                rows.add(new BatchRowResult(i, null, LedgerRules.trim(it.code()), errs));
                continue;
            }
            long id = repo.saveItem(owner, mst, probe, stored == null ? null : Long.parseLong(stored.id()),
                    stored == null ? "import" : "import: " + changeNote(stored, probe), guard.userId());
            Item savedItem = withId(probe, String.valueOf(id));
            if (stored != null) current.set(current.indexOf(stored), savedItem);
            else current.add(savedItem);
            rows.add(new BatchRowResult(i, String.valueOf(id), probe.code().trim(), List.of()));
            saved++;
        }
        return new BatchResult(saved, rows);
    }

    public Result setItemsActive(String mstIn, List<String> ids, boolean active) {
        String mst = mst(mstIn);
        repo.setItemsActive(guard.ownerId(), mst, parseIds(ids), active, guard.userId());
        return Result.success();
    }

    /** Always allowed in this release: nothing references an item yet (invoice-line linking comes later). */
    public Result deleteItems(String mstIn, List<String> ids) {
        String mst = mst(mstIn);
        repo.deleteItems(guard.ownerId(), mst, parseIds(ids));
        return Result.success();
    }

    /**
     * Bulk edit: applies the non-null fields of {@code patch} to every selected item. All items are validated
     * first; if any fails nothing is saved and the first error is returned.
     */
    public Result bulkUpdate(String mstIn, List<String> ids, BulkPatch patch) {
        if (patch == null) throw new BusinessException("WBE3045");
        String mst = mst(mstIn);
        String owner = guard.ownerId();
        Ctx c = context(owner, mst);
        Set<String> wanted = new HashSet<>(ids == null ? List.of() : ids);
        List<Item[]> changes = new ArrayList<>();
        for (Item it : c.items) {
            if (!wanted.contains(it.id())) continue;
            Item n = apply(it, patch);
            List<FieldError> errs = LedgerRules.validateItem(n, c.items, c.groups, c.units, c.chart);
            if (!errs.isEmpty()) return Result.fields(List.of(errs.get(0)));
            changes.add(new Item[]{it, n});
        }
        for (Item[] ch : changes) {
            String note = changeNote(ch[0], ch[1]);
            if (note == null) continue;
            repo.saveItem(owner, mst, ch[1], Long.parseLong(ch[0].id()), "bulk: " + note, guard.userId());
        }
        return Result.success();
    }

    public List<HistoryEntry> history(String mstIn, String id) {
        String mst = mst(mstIn);
        Long itemId = parseId(id);
        if (itemId == null) throw new BusinessException("WBE3045");
        return repo.history(guard.ownerId(), mst, itemId);
    }

    /* ------------------------------------------------------------ helpers */

    private record Ctx(List<Group> groups, List<Unit> units, List<Item> items, List<Account> chart) {
    }

    private Ctx context(String owner, String mst) {
        ensureSeeded(owner, mst);
        return new Ctx(repo.groups(owner, mst), repo.units(owner, mst), repo.items(owner, mst), ledger.loadChart(owner, mst));
    }

    private void ensureSeeded(String owner, String mst) {
        if (!ledgerRepo.initialized(owner, mst, LedgerRepository.CTLG_ITEMS)) {
            repo.seed(owner, mst, guard.userId());
        }
    }

    private String mst(String mstIn) {
        return guard.requireCompany(mstIn).mst();
    }

    static Item apply(Item it, BulkPatch p) {
        return new Item(it.id(), it.code(), it.name(), it.type(),
                p.group() != null ? p.group() : it.group(),
                p.unitId() != null ? p.unitId() : it.unitId(),
                p.vatRate() != null ? p.vatRate() : it.vatRate(),
                p.taxRdc() != null ? p.taxRdc() : it.taxRdc(),
                p.invAcc() != null ? p.invAcc() : it.invAcc(),
                p.expAcc() != null ? p.expAcc() : it.expAcc(),
                p.revAcc() != null ? p.revAcc() : it.revAcc(),
                p.discAcc() != null ? p.discAcc() : it.discAcc(),
                p.allowAcc() != null ? p.allowAcc() : it.allowAcc(),
                p.rtnAcc() != null ? p.rtnAcc() : it.rtnAcc(),
                edited(it, p), it.buyDesc(), it.sellDesc(), it.desc(), it.sctGroup(),
                // the main unit changed → drop a conversion to the new main unit
                p.unitId() == null || it.convs() == null ? it.convs()
                        : it.convs().stream().filter(cv -> !Objects.equals(cv.unitId(), p.unitId())).toList(),
                it.active(), it.createdAt(), it.updatedAt());
    }

    private static List<String> edited(Item it, BulkPatch p) {
        List<String> out = new ArrayList<>(it.accEdited() == null ? List.of() : it.accEdited());
        String[] set = {p.invAcc(), p.expAcc(), p.revAcc(), p.discAcc(), p.allowAcc(), p.rtnAcc()};
        List<String> keys = com.kosign.wecms.domain.weinvoice.catalog.LedgerStandard.ACC_KEYS;
        for (int i = 0; i < set.length; i++) if (set[i] != null && !out.contains(keys.get(i))) out.add(keys.get(i));
        return out;
    }

    /** "fields: a, b" for the change log; {@code null} when nothing changed. */
    static String changeNote(Item before, Item after) {
        List<String> d = LedgerRules.diff(before, after);
        return d.isEmpty() ? null : "changed: " + String.join(", ", d);
    }

    private static Item byId(List<Item> items, String id) {
        if (id == null || id.isBlank()) return null;
        return items.stream().filter(x -> x.id().equals(id.trim())).findFirst().orElse(null);
    }

    private static Item withId(Item it, String id) {
        return new Item(id, LedgerRules.trim(it.code()), LedgerRules.trim(it.name()), it.type(), LedgerRules.trim(it.group()),
                LedgerRules.trim(it.unitId()), it.vatRate() == null ? "" : it.vatRate(),
                it.taxRdc() == null ? "unknown" : it.taxRdc(), it.invAcc(), it.expAcc(), it.revAcc(), it.discAcc(),
                it.allowAcc(), it.rtnAcc(), it.accEdited(), it.buyDesc(), it.sellDesc(), it.desc(), it.sctGroup(),
                it.convs(), it.active(), it.createdAt(), it.updatedAt());
    }

    private static Long parseId(String id) {
        if (id == null || id.isBlank()) return null;
        try {
            return Long.parseLong(id.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static List<Long> parseIds(List<String> ids) {
        List<Long> out = new ArrayList<>();
        if (ids == null) return out;
        for (String s : ids) {
            Long v = parseId(s);
            if (v != null) out.add(v);
        }
        return out;
    }
}
