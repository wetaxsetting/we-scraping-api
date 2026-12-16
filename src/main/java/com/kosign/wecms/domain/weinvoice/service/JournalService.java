package com.kosign.wecms.domain.weinvoice.service;

import com.kosign.wecms.common.exception.BusinessException;
import com.kosign.wecms.domain.weinvoice.catalog.CatalogWorkbook.ExportFile;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.Account;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.DefaultVersion;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.PostingDefaults;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerRules;
import com.kosign.wecms.domain.weinvoice.common.CompanyAccessGuard;
import com.kosign.wecms.domain.weinvoice.common.InvoiceCodes;
import com.kosign.wecms.domain.weinvoice.journal.JournalApi.BulkAccountRequest;
import com.kosign.wecms.domain.weinvoice.journal.JournalApi.ExportRequest;
import com.kosign.wecms.domain.weinvoice.journal.JournalApi.Flags;
import com.kosign.wecms.domain.weinvoice.journal.JournalApi.JournalView;
import com.kosign.wecms.domain.weinvoice.journal.JournalApi.PeriodRequest;
import com.kosign.wecms.domain.weinvoice.journal.JournalApi.RelatedView;
import com.kosign.wecms.domain.weinvoice.journal.JournalApi.ReprocessRequest;
import com.kosign.wecms.domain.weinvoice.journal.JournalApi.RuleRequest;
import com.kosign.wecms.domain.weinvoice.journal.JournalApi.RuleView;
import com.kosign.wecms.domain.weinvoice.journal.JournalApi.Skipped;
import com.kosign.wecms.domain.weinvoice.journal.JournalApi.Target;
import com.kosign.wecms.domain.weinvoice.journal.JournalApi.VoucherView;
import com.kosign.wecms.domain.weinvoice.journal.JournalEngine;
import com.kosign.wecms.domain.weinvoice.journal.JournalEngine.Proposal;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.Edits;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.Entry;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.Inv;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.OrigPosting;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.Rule;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.Voucher;
import com.kosign.wecms.domain.weinvoice.journal.JournalWorkbook;
import com.kosign.wecms.domain.weinvoice.journal.VatReconciler;
import com.kosign.wecms.domain.weinvoice.repository.JournalRepository;
import com.kosign.wecms.domain.weinvoice.repository.LedgerRepository;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

import static com.kosign.wecms.domain.weinvoice.journal.JournalEngine.CREDIT;
import static com.kosign.wecms.domain.weinvoice.journal.JournalEngine.DEBIT;
import static com.kosign.wecms.domain.weinvoice.journal.JournalModel.APPROVED;
import static com.kosign.wecms.domain.weinvoice.journal.JournalModel.DRAFT;
import static com.kosign.wecms.domain.weinvoice.journal.JournalModel.EXPORTED;

/**
 * Tự động hạch toán (UI Spec v1.2 §3.9, §3.13–3.15): one saved voucher per invoice and MST. Opening a period proposes
 * and saves a Nháp voucher for each invoice that has none (cancelled / replaced invoices and, unless asked, cash-register
 * invoices are left out). Every change re-proposes the voucher with the current rules / posting defaults while keeping
 * the cells typed by hand. Exported vouchers are never changed until unlocked.
 *
 * <p>Record: docs/features/addon-service/weinvoice/weinvoice-auto-journal-v1-2-2026-12-02.md.
 */
@Service
public class JournalService {

    static final int MAX_DAYS = 366;

    private final JournalRepository repo;
    private final LedgerRepository ledgerRepo;
    private final LedgerService ledger;
    private final CompanyAccessGuard guard;

    public JournalService(JournalRepository repo, LedgerRepository ledgerRepo, LedgerService ledger,
                          CompanyAccessGuard guard) {
        this.repo = repo;
        this.ledgerRepo = ledgerRepo;
        this.ledger = ledger;
        this.guard = guard;
    }

    /**
     * What every operation needs: the MST, its rules, posting defaults and chart. {@code d} = defaults valid today;
     * {@code versions} = every version (UI Spec v1.4 §3.25 — a proposal uses the version valid on the issue date).
     */
    record Ctx(String owner, String mst, String companyName, String user, List<Rule> rules, PostingDefaults d,
               List<Account> chart, List<DefaultVersion> versions) {

        Ctx(String owner, String mst, String companyName, String user, List<Rule> rules, PostingDefaults d,
            List<Account> chart) {
            this(owner, mst, companyName, user, rules, d, chart, List.of());
        }

        /** Defaults of the version valid on {@code isoDate}; {@code d} when no version covers it. */
        PostingDefaults defaultsAt(String isoDate) {
            if (versions != null) {
                for (DefaultVersion v : versions) if (v.validOn(isoDate)) return v.defaults();
            }
            return d;
        }
    }

    Ctx ctx(String mstIn) {
        var company = guard.requireCompany(mstIn);
        String owner = guard.ownerId();
        String mst = company.mst();
        List<Account> chart = ledger.loadChart(owner, mst);
        PostingDefaults d = PostingDefaults.fromMap(ledgerRepo.defaults(owner, mst));
        return new Ctx(owner, mst, company.companyName(), guard.userId(), repo.rules(owner, mst), d, chart,
                ledgerRepo.defaultVersions(owner, mst));
    }

    // ================================================================== period view

    /** Saved vouchers of the period; invoices without one get a Nháp voucher first. */
    public JournalView open(String mstIn, PeriodRequest req) {
        Ctx c = ctx(mstIn);
        LocalDate[] p = period(req == null ? null : req.from(), req == null ? null : req.to());
        boolean cash = req != null && Boolean.TRUE.equals(req.includeCashRegister());
        Period pd = loadPeriod(c, p);
        int created = ensure(c, pd, cash);
        return view(c, p, pd, cash, created);
    }

    /** Invoices of the period, their vouchers and the vouchers of their original invoices. */
    record Period(List<Inv> invs, Map<Long, Voucher> vouchers, Map<Long, Long> origIdOf, Map<Long, Voucher> origs) {
    }

    Period loadPeriod(Ctx c, LocalDate[] p) {
        List<Inv> invs = repo.invoices(c.mst(), p[0], p[1]);
        List<Long> ids = invs.stream().map(Inv::id).toList();
        Map<Long, Voucher> vouchers = new HashMap<>(repo.vouchers(c.owner(), c.mst(), ids));
        Map<Long, Long> origIdOf = originals(c, invs);
        Set<Long> outside = new LinkedHashSet<>(origIdOf.values());
        outside.removeAll(vouchers.keySet());
        Map<Long, Voucher> origs = new HashMap<>(repo.vouchers(c.owner(), c.mst(), outside));
        return new Period(invs, vouchers, origIdOf, origs);
    }

    private Map<Long, Long> originals(Ctx c, List<Inv> invs) {
        Map<Long, Long> out = new HashMap<>();
        for (Inv inv : invs) {
            if (inv.related() == null) continue;
            String seller = inv.purchase() ? inv.partnerMst() : c.mst();
            if (seller == null || seller.isBlank()) continue;
            Long id = repo.originalId(c.mst(), InvoiceCodes.engineDirection(inv.direction()), seller, inv.related());
            if (id != null && id != inv.id()) out.put(inv.id(), id);
        }
        return out;
    }

    private Voucher origVoucher(Period pd, long invId) {
        Long o = pd.origIdOf().get(invId);
        if (o == null) return null;
        Voucher v = pd.vouchers().get(o);
        return v != null ? v : pd.origs().get(o);
    }

    /** Why an invoice gets no new voucher: cancelled · replaced · cashRegister, or null. */
    static String excluded(Inv inv, boolean includeCash) {
        if (inv.tthai() == 6) return "cancelled";
        if (inv.tthai() == 4) return "replaced";
        if (inv.cashRegister() && !includeCash) return "cashRegister";
        return null;
    }

    /** Creates Nháp vouchers for invoices without one (originals before their replacements / adjustments). */
    int ensure(Ctx c, Period pd, boolean includeCash) {
        List<Inv> todo = new ArrayList<>();
        for (Inv inv : pd.invs()) {
            if (!pd.vouchers().containsKey(inv.id()) && excluded(inv, includeCash) == null) todo.add(inv);
        }
        todo.sort(Comparator.comparing((Inv i) -> i.related() != null));
        List<Voucher> out = new ArrayList<>();
        for (Inv inv : todo) {
            Voucher v = fresh(c, inv, origVoucher(pd, inv.id()));
            pd.vouchers().put(inv.id(), v);
            out.add(v);
        }
        repo.saveVouchers(c.owner(), c.mst(), out, c.user());
        return out.size();
    }

    /** A new Nháp voucher for the invoice (no hand edits, the invoice's exchange rate, VAT from the XML). */
    Voucher fresh(Ctx c, Inv inv, Voucher orig) {
        Proposal p = JournalEngine.propose(inv, c.rules(), c.defaultsAt(inv.date()), inv.xmlRate(), Map.of(), VatReconciler.SRC_XML,
                origPosting(orig), null, null);
        return new Voucher(inv.id(), inv.direction(), JournalEngine.voucherNo(inv), DRAFT, p.entries(),
                new Edits(Map.of(), Map.of()), inv.currency(), inv.xmlRate(), false, VatReconciler.SRC_XML, null, null,
                null, null);
    }

    /** Re-proposal keeping the voucher's hand edits, line classes, exchange rate and VAT source. */
    Proposal repropose(Ctx c, Inv inv, Voucher v, Voucher orig) {
        Edits e = v.edits() == null ? new Edits(Map.of(), Map.of()) : v.edits();
        return JournalEngine.propose(inv, c.rules(), c.defaultsAt(inv.date()), rateOf(v, inv), e.cls(), v.vatSrc(), origPosting(orig),
                v.entries(), e);
    }

    static BigDecimal rateOf(Voucher v, Inv inv) {
        return v.rateEdited() ? v.rate() : inv.xmlRate();
    }

    /** Accounts of the original invoice's voucher (its first posted goods / service line and VAT line). */
    static OrigPosting origPosting(Voucher v) {
        if (v == null) return null;
        Entry item = null;
        Entry vat = null;
        for (Entry e : v.entries()) {
            if (!e.posted()) continue;
            boolean itemLike = JournalModel.ITEM.equals(e.line()) || JournalModel.MAIN.equals(e.line());
            if (item == null && itemLike && !Integer.valueOf(3).equals(e.kind())) item = e;
            if (vat == null && JournalModel.VAT.equals(e.line())) vat = e;
        }
        if (item == null) return null;
        String main = item.account(item.mainSide());
        String counter = item.account(DEBIT.equals(item.mainSide()) ? CREDIT : DEBIT);
        return new OrigPosting(v.vno(), main, counter, vat == null ? null : vat.account(vat.mainSide()),
                EXPORTED.equals(v.status()));
    }

    JournalView view(Ctx c, LocalDate[] p, Period pd, boolean includeCash, int created) {
        int cancelled = 0;
        int replaced = 0;
        int cash = 0;
        int byRule = 0;
        int edited = 0;
        Map<Long, Integer> hits = new HashMap<>();
        List<VoucherView> out = new ArrayList<>();
        for (Inv inv : pd.invs()) {
            String why = excluded(inv, includeCash);
            Voucher v = pd.vouchers().get(inv.id());
            if ("cancelled".equals(why)) cancelled++;
            else if ("replaced".equals(why)) replaced++;
            else if ("cashRegister".equals(why)) cash++;
            if (v == null) continue;
            if ("cashRegister".equals(why)) continue;
            VoucherView vv = voucherView(c, inv, v, origVoucher(pd, inv.id()), pd.origIdOf().get(inv.id()));
            if (vv.byRule() > 0) byRule++;
            for (List<String> s : vv.edited().values()) edited += s.size();
            for (Entry e : v.entries()) if (e.ruleId() != null) hits.merge(e.ruleId(), 1, Integer::sum);
            out.add(vv);
        }
        return new JournalView(p[0].toString(), p[1].toString(), out.size(), new Skipped(cancelled, replaced, cash),
                created, byRule, edited, out, ruleViews(c.rules(), hits, repo.usedRuleIds(c.owner(), c.mst())));
    }

    VoucherView voucherView(Ctx c, Inv inv, Voucher v, Voucher orig, Long origId) {
        BigDecimal rate = rateOf(v, inv);
        Proposal fresh = repropose(c, inv, v, orig);
        boolean exported = EXPORTED.equals(v.status());
        boolean outdated = !exported && JournalEngine.differs(v.entries(), fresh.entries());
        boolean srcChanged = inv.tthai() == 4 || inv.tthai() == 6;
        boolean noRate = VatReconciler.scale(inv.currency()) != 0 && rate == null;
        boolean totalBad = !fresh.vat().totals().okTotal();
        boolean origExported = inv.related() != null && inv.related().kind() == 1 && orig != null
                && EXPORTED.equals(orig.status());
        Set<String> invalid = new LinkedHashSet<>();
        int rules = 0;
        for (Entry e : v.entries()) {
            if (!e.posted()) continue;
            if (e.ruleId() != null) rules++;
            for (String a : new String[]{e.debit(), e.credit()}) {
                if (!"ok".equals(LedgerRules.postable(c.chart(), a))) invalid.add(a == null ? "" : a);
            }
        }
        RelatedView rel = null;
        if (inv.related() != null) {
            rel = new RelatedView(inv.related().kind() == 1 ? "replace" : "adjust", inv.related().symbol(),
                    inv.related().number(), origId, orig == null ? null : orig.vno(),
                    orig == null ? null : orig.status());
        }
        Edits ed = v.edits() == null ? new Edits(Map.of(), Map.of()) : v.edits();
        return new VoucherView(inv.id(), inv.direction(), inv.date(), inv.templateNo(), inv.symbol(), inv.number(),
                inv.partnerMst(), inv.partnerName(), inv.tthai(), inv.cashRegister(), inv.hasXml(), v.vno(), v.status(),
                inv.currency(), rate, inv.xmlRate(), v.rateEdited(), v.vatSrc(), inv.preTax(), inv.tax(), inv.total(),
                v.entries(), ed.sides() == null ? Map.of() : ed.sides(), ed.cls() == null ? Map.of() : ed.cls(), rules,
                fresh.vat(), new Flags(outdated, srcChanged, noRate, totalBad, origExported, List.copyOf(invalid)), rel,
                v.exportedAt(), v.exportFmt(), v.updatedAt(), inv.listNo(), inv.nonTaxable(), inv.other());
    }

    // ================================================================== one voucher

    /** Loads one voucher with its invoice and original voucher; refuses exported vouchers unless {@code allowExported}. */
    record One(Ctx c, Inv inv, Voucher v, Voucher orig, Long origId) {
    }

    One one(String mstIn, long invId, boolean allowExported) {
        Ctx c = ctx(mstIn);
        List<Inv> invs = repo.invoicesById(c.mst(), List.of(invId));
        Voucher v = repo.vouchers(c.owner(), c.mst(), List.of(invId)).get(invId);
        if (invs.isEmpty() || v == null) throw new BusinessException("WBE3046");
        if (!allowExported && EXPORTED.equals(v.status())) throw new BusinessException("WBE3047");
        Inv inv = invs.get(0);
        Map<Long, Long> o = originals(c, invs);
        Long origId = o.get(invId);
        Voucher orig = origId == null ? null : repo.vouchers(c.owner(), c.mst(), List.of(origId)).get(origId);
        return new One(c, inv, v, orig, origId);
    }

    /** Applies {@code change} to the stored voucher, re-proposes it (keeping hand edits) and saves it. */
    private VoucherView change(String mstIn, long invId, Function<Voucher, Voucher> change) {
        One o = one(mstIn, invId, false);
        Voucher changed = change.apply(o.v());
        Proposal p = repropose(o.c(), o.inv(), changed, o.orig());
        Voucher saved = changed.with(p.entries(), changed.edits(), changed.rate(), changed.rateEdited(),
                changed.vatSrc(), changed.status());
        repo.saveVouchers(o.c().owner(), o.c().mst(), List.of(saved), o.c().user());
        return voucherView(o.c(), o.inv(), saved, o.orig(), o.origId());
    }

    /** Types an account into one cell ({@code account} blank = back to the proposal). */
    public VoucherView editSide(String mstIn, long invId, String entryId, String side, String account) {
        String s = side(side);
        String acc = account == null ? "" : account.trim();
        return change(mstIn, invId, v -> {
            if (v.entries().stream().noneMatch(e -> e.id().equals(entryId))) throw new BusinessException("WBE3046");
            return withEdits(v, Map.of(entryId, Map.of(s, acc)));
        });
    }

    /** Line class (goods / service) chosen by hand → unedited cells follow the new class. */
    public VoucherView setClass(String mstIn, long invId, String entryId, String cls) {
        String k = JournalModel.SERVICE.equals(cls) ? JournalModel.SERVICE : JournalModel.GOODS;
        return change(mstIn, invId, v -> {
            Edits ed = v.edits() == null ? new Edits(Map.of(), Map.of()) : v.edits();
            Map<String, String> m = new LinkedHashMap<>(ed.cls() == null ? Map.of() : ed.cls());
            m.put(entryId, k);
            return v.with(v.entries(), new Edits(ed.sides(), m), v.rate(), v.rateEdited(), v.vatSrc(), v.status());
        });
    }

    /** Exchange rate typed by the accountant ({@code null} = back to the invoice's rate). */
    public VoucherView setRate(String mstIn, long invId, BigDecimal rate) {
        if (rate != null && rate.signum() <= 0) throw new BusinessException("WBE3046");
        return change(mstIn, invId, v -> v.with(v.entries(), v.edits(), rate, rate != null, v.vatSrc(), v.status()));
    }

    /** VAT source when line VAT and the XML totals differ abnormally: xml · calc. */
    public VoucherView setVatSrc(String mstIn, long invId, String src) {
        String s = VatReconciler.SRC_CALC.equals(src) ? VatReconciler.SRC_CALC : VatReconciler.SRC_XML;
        return change(mstIn, invId, v -> v.with(v.entries(), v.edits(), v.rate(), v.rateEdited(), s, v.status()));
    }

    /** Đã xuất → Đã duyệt (editable again). */
    public VoucherView unlock(String mstIn, long invId) {
        One o = one(mstIn, invId, true);
        repo.unlock(o.c().owner(), o.c().mst(), invId, o.c().user());
        Voucher v = repo.vouchers(o.c().owner(), o.c().mst(), List.of(invId)).get(invId);
        return voucherView(o.c(), o.inv(), v, o.orig(), o.origId());
    }

    /** Deletes a voucher that is not exported (e.g. after the invoice was cancelled). */
    public void remove(String mstIn, long invId) {
        One o = one(mstIn, invId, false);
        repo.deleteVoucher(o.c().owner(), o.c().mst(), invId);
    }

    /** Nháp ↔ Đã duyệt; exported vouchers are left as they are. */
    public int setStatus(String mstIn, List<Long> invIds, String status) {
        Ctx c = ctx(mstIn);
        String st = APPROVED.equals(status) ? APPROVED : DRAFT;
        if (invIds == null || invIds.isEmpty()) return 0;
        return repo.setStatus(c.owner(), c.mst(), new LinkedHashSet<>(invIds), st, c.user());
    }

    /**
     * One account for many cells: {@code main} = cost / revenue side of item lines, {@code counter} = the other side,
     * {@code vat} = the VAT account of VAT lines. Exported vouchers and cancelled / replaced invoices are skipped.
     * Returns the number of cells changed.
     */
    public int bulkAccount(String mstIn, BulkAccountRequest req) {
        if (req == null || req.targets() == null || req.account() == null || req.account().isBlank()) return 0;
        String side = req.side() == null ? "main" : req.side();
        if (!oneOf(side, "main", "counter", "vat")) throw new BusinessException("WBE3046");
        Ctx c = ctx(mstIn);
        String acc = req.account().trim();
        Map<Long, List<String>> wanted = new LinkedHashMap<>();
        for (Target t : req.targets()) wanted.put(t.invId(), t.entryIds());
        List<Inv> invs = repo.invoicesById(c.mst(), wanted.keySet());
        Map<Long, Voucher> vs = repo.vouchers(c.owner(), c.mst(), wanted.keySet());
        Map<Long, Long> origIdOf = originals(c, invs);
        Map<Long, Voucher> origs = repo.vouchers(c.owner(), c.mst(), origIdOf.values());
        int cells = 0;
        List<Voucher> save = new ArrayList<>();
        for (Inv inv : invs) {
            Voucher v = vs.get(inv.id());
            if (v == null || EXPORTED.equals(v.status()) || inv.tthai() == 4 || inv.tthai() == 6) continue;
            List<String> only = wanted.get(inv.id());
            Map<String, Map<String, String>> edits = new LinkedHashMap<>();
            for (Entry e : v.entries()) {
                if (!e.posted()) continue;
                if (only != null && !only.isEmpty() && !only.contains(e.id())) continue;
                boolean vatLine = JournalModel.VAT.equals(e.line());
                if ("vat".equals(side) != vatLine) continue;
                String s = "counter".equals(side) ? (DEBIT.equals(e.mainSide()) ? CREDIT : DEBIT) : e.mainSide();
                if (Objects.equals(e.account(s), acc)) continue;
                edits.put(e.id(), Map.of(s, acc));
                cells++;
            }
            if (edits.isEmpty()) continue;
            Voucher changed = withEdits(v, edits);
            Voucher orig = origs.get(origIdOf.get(inv.id()));
            Proposal p = repropose(c, inv, changed, orig);
            save.add(changed.with(p.entries(), changed.edits(), changed.rate(), changed.rateEdited(), changed.vatSrc(),
                    changed.status()));
        }
        repo.saveVouchers(c.owner(), c.mst(), save, c.user());
        return cells;
    }

    /**
     * Puts typed accounts into the stored entries and records them as hand edits ({@code ""} = drop the edit).
     * The re-proposal then keeps exactly these sides.
     */
    static Voucher withEdits(Voucher v, Map<String, Map<String, String>> changes) {
        Edits ed = v.edits() == null ? new Edits(Map.of(), Map.of()) : v.edits();
        Map<String, List<String>> sides = new LinkedHashMap<>();
        if (ed.sides() != null) ed.sides().forEach((k, s) -> sides.put(k, new ArrayList<>(s)));
        List<Entry> entries = new ArrayList<>();
        for (Entry e : v.entries()) {
            Map<String, String> ch = changes.get(e.id());
            if (ch == null) {
                entries.add(e);
                continue;
            }
            String d = e.debit();
            String cr = e.credit();
            List<String> s = sides.computeIfAbsent(e.id(), k -> new ArrayList<>());
            for (var x : ch.entrySet()) {
                if (x.getValue().isEmpty()) {
                    s.remove(x.getKey());
                    continue;
                }
                if (DEBIT.equals(x.getKey())) d = x.getValue();
                else cr = x.getValue();
                if (!s.contains(x.getKey())) s.add(x.getKey());
            }
            if (s.isEmpty()) sides.remove(e.id());
            entries.add(e.withAccounts(d, cr));
        }
        return v.with(entries, new Edits(sides, ed.cls() == null ? Map.of() : ed.cls()), v.rate(), v.rateEdited(),
                v.vatSrc(), v.status());
    }

    private static String side(String s) {
        if (DEBIT.equals(s) || CREDIT.equals(s)) return s;
        throw new BusinessException("WBE3046");
    }

    // ================================================================== reprocess

    /**
     * Xử lý lại. {@code new}: vouchers for invoices without one. {@code unedited}: current rules / defaults for the cells
     * not typed by hand (status kept). {@code selected}: the given vouchers proposed again from scratch (hand edits,
     * line classes and typed rate dropped, back to Nháp). Exported vouchers never change. Returns vouchers changed.
     */
    public int reprocess(String mstIn, ReprocessRequest req) {
        Ctx c = ctx(mstIn);
        String mode = req == null || req.mode() == null ? "new" : req.mode();
        boolean cash = req != null && Boolean.TRUE.equals(req.includeCashRegister());
        if ("selected".equals(mode)) {
            List<Long> ids = req == null || req.invIds() == null ? List.of() : req.invIds();
            if (ids.isEmpty()) return 0;
            List<Inv> invs = repo.invoicesById(c.mst(), ids);
            Map<Long, Voucher> vs = repo.vouchers(c.owner(), c.mst(), ids);
            Map<Long, Long> origIdOf = originals(c, invs);
            Map<Long, Voucher> origs = repo.vouchers(c.owner(), c.mst(), origIdOf.values());
            List<Voucher> save = new ArrayList<>();
            for (Inv inv : invs) {
                Voucher v = vs.get(inv.id());
                if (v != null && EXPORTED.equals(v.status())) continue;
                if (v == null && excluded(inv, true) != null) continue;
                save.add(fresh(c, inv, origs.get(origIdOf.get(inv.id()))));
            }
            repo.saveVouchers(c.owner(), c.mst(), save, c.user());
            return save.size();
        }
        LocalDate[] p = period(req == null ? null : req.from(), req == null ? null : req.to());
        Period pd = loadPeriod(c, p);
        if ("unedited".equals(mode)) {
            List<Voucher> save = new ArrayList<>();
            for (Inv inv : pd.invs()) {
                Voucher v = pd.vouchers().get(inv.id());
                if (v == null || EXPORTED.equals(v.status()) || inv.tthai() == 4 || inv.tthai() == 6) continue;
                Proposal fresh = repropose(c, inv, v, origVoucher(pd, inv.id()));
                if (!JournalEngine.differs(v.entries(), fresh.entries())) continue;
                save.add(v.with(fresh.entries(), v.edits(), v.rate(), v.rateEdited(), v.vatSrc(), v.status()));
            }
            repo.saveVouchers(c.owner(), c.mst(), save, c.user());
            return save.size();
        }
        return ensure(c, pd, cash);
    }

    // ================================================================== rules

    public List<RuleView> rules(String mstIn) {
        Ctx c = ctx(mstIn);
        return ruleList(c);
    }

    /** Current rules of the MST with their "used" flag (no period hits). */
    private List<RuleView> ruleList(Ctx c) {
        return ruleViews(repo.rules(c.owner(), c.mst()), Map.of(), repo.usedRuleIds(c.owner(), c.mst()));
    }

    static List<RuleView> ruleViews(List<Rule> rules, Map<Long, Integer> hits, Set<Long> used) {
        List<RuleView> out = new ArrayList<>();
        for (Rule r : rules) {
            out.add(new RuleView(r.id(), r.direction(), r.partnerMst(), r.partnerName(), r.keyword(), r.match(),
                    r.lineKind(), r.vatRate(), r.main(), r.counter(), r.vatAcc(), r.enabled(), r.src(),
                    hits.getOrDefault(r.id(), 0), JournalEngine.specificity(r), r.createdAt(), r.validFrom(),
                    r.validTo(), used != null && used.contains(r.id())));
        }
        return out;
    }

    /**
     * Creates (placed by specificity) or updates a rule. The main account is required. Validity {@code validFrom} –
     * {@code validTo} (UI Spec v1.4 §3.25; to ≥ from, else {@code WBE3050}). With {@code applyFrom} on an existing rule
     * ("Áp dụng từ ngày X"): the stored rule keeps its content and ends X − 1, a new rule with the edited content is
     * valid from X (to the requested end) right under it; X must lie after the stored start and inside its period
     * ({@code WBE3051}). Returns the rule list.
     */
    public List<RuleView> saveRule(String mstIn, RuleRequest req) {
        if (req == null || req.main() == null || req.main().isBlank()) throw new BusinessException("WBE3046");
        Ctx c = ctx(mstIn);
        String dir = JournalModel.SALES.equals(req.direction()) ? JournalModel.SALES : JournalModel.PURCHASE;
        String match = oneOf(req.match(), "contains", "starts", "equals") ? req.match() : "contains";
        String kind = oneOf(req.lineKind(), "goods", "service", "discount") ? req.lineKind() : null;
        String src = "learned".equals(req.src()) ? "learned" : "manual";
        long id = req.id() == null ? 0 : req.id();
        if (id > 0 && c.rules().stream().noneMatch(r -> r.id() == req.id())) throw new BusinessException("WBE3046");
        String rate = req.vatRate() == null || req.vatRate().isBlank() ? null : VatReconciler.rateKey(req.vatRate());
        String from = isoDay(req.validFrom());
        String to = isoDay(req.validTo());
        if (from != null && to != null && to.compareTo(from) < 0) throw new BusinessException("WBE3050");
        Rule r = new Rule(id, dir, trim(req.partnerMst()), trim(req.partnerName()), trim(req.keyword()), match, kind,
                rate, req.main().trim(), trim(req.counter()), trim(req.vatAcc()), !Boolean.FALSE.equals(req.enabled()),
                src, 0, null, from, to);
        List<Long> order = c.rules().stream().map(Rule::id).toList();
        String applyFrom = isoDay(req.applyFrom());
        if (id > 0 && applyFrom != null) {
            Rule old = c.rules().stream().filter(x -> x.id() == req.id()).findFirst().orElseThrow();
            if ((old.validFrom() != null && applyFrom.compareTo(old.validFrom()) <= 0)
                    || (old.validTo() != null && applyFrom.compareTo(old.validTo()) > 0)) {
                throw new BusinessException("WBE3051");
            }
            String newTo = to != null ? to : old.validTo();
            if (newTo != null && newTo.compareTo(applyFrom) < 0) throw new BusinessException("WBE3050");
            Rule ended = old.withValidity(old.validFrom(), LocalDate.parse(applyFrom).minusDays(1).toString());
            Rule started = new Rule(0, r.direction(), r.partnerMst(), r.partnerName(), r.keyword(), r.match(),
                    r.lineKind(), r.vatRate(), r.main(), r.counter(), r.vatAcc(), r.enabled(), r.src(), 0, null,
                    applyFrom, newTo);
            repo.splitRule(c.owner(), c.mst(), ended, started, order, c.user());
            return ruleList(c);
        }
        int at = id > 0 ? -1 : JournalEngine.insertAt(c.rules(), r);
        repo.saveRule(c.owner(), c.mst(), r, order, at, c.user());
        return ruleList(c);
    }

    /** ISO date ({@code yyyy-MM-dd}, a longer ISO string is cut) or null when blank; {@code WBE3046} when malformed. */
    static String isoDay(String v) {
        if (v == null || v.isBlank()) return null;
        try {
            return LocalDate.parse(v.trim().length() > 10 ? v.trim().substring(0, 10) : v.trim()).toString();
        } catch (DateTimeParseException e) {
            throw new BusinessException("WBE3046");
        }
    }

    public List<RuleView> setRuleEnabled(String mstIn, long id, boolean enabled) {
        Ctx c = ctx(mstIn);
        repo.setRuleEnabled(c.owner(), c.mst(), id, enabled, c.user());
        return ruleList(c);
    }

    /** Moves a rule up ({@code delta} −1) or down (+1) in the priority order. */
    public List<RuleView> moveRule(String mstIn, long id, int delta) {
        Ctx c = ctx(mstIn);
        List<Long> order = new ArrayList<>(c.rules().stream().map(Rule::id).toList());
        int i = order.indexOf(id);
        if (i < 0) throw new BusinessException("WBE3046");
        int j = Math.max(0, Math.min(order.size() - 1, i + (delta < 0 ? -1 : 1)));
        if (i != j) {
            order.remove(i);
            order.add(j, id);
            repo.reorder(c.owner(), c.mst(), order);
        }
        return ruleList(c);
    }

    /** Copy placed right after the rule, disabled so it does not change anything until edited. */
    public List<RuleView> duplicateRule(String mstIn, long id) {
        Ctx c = ctx(mstIn);
        Rule r = c.rules().stream().filter(x -> x.id() == id).findFirst()
                .orElseThrow(() -> new BusinessException("WBE3046"));
        Rule copy = new Rule(0, r.direction(), r.partnerMst(), r.partnerName(), r.keyword(), r.match(), r.lineKind(),
                r.vatRate(), r.main(), r.counter(), r.vatAcc(), false, "manual", 0, null, r.validFrom(), r.validTo());
        List<Long> order = c.rules().stream().map(Rule::id).toList();
        repo.saveRule(c.owner(), c.mst(), copy, order, order.indexOf(id) + 1, c.user());
        return ruleList(c);
    }

    public List<RuleView> deleteRule(String mstIn, long id) {
        Ctx c = ctx(mstIn);
        repo.deleteRule(c.owner(), c.mst(), id);
        return ruleList(c);
    }

    // ================================================================== export

    /** Result of an export: the file and how many vouchers it holds. */
    public record Export(ExportFile file, int vouchers) {
    }

    /**
     * Bảng kê (listing) · file nhập chung / FAST (one row per Nợ-Có pair) · MISA (ZIP of the 4 MISA templates). Only the
     * given vouchers that are not flagged srcChanged / noRate; the import formats mark them Đã xuất.
     */
    public Export export(String mstIn, ExportRequest req) {
        if (req == null || req.invIds() == null || req.invIds().isEmpty()) throw new BusinessException("WBE3046");
        String fmt = req.format() == null ? "general" : req.format();
        if (!oneOf(fmt, "listing", "general", "fast", "misa")) throw new BusinessException("WBE3046");
        Ctx c = ctx(mstIn);
        LocalDate[] p = period(req.from(), req.to());
        List<Inv> invs = repo.invoicesById(c.mst(), req.invIds());
        Map<Long, Voucher> vs = repo.vouchers(c.owner(), c.mst(), req.invIds());
        List<JournalWorkbook.Doc> docs = new ArrayList<>();
        for (Inv inv : invs) {
            Voucher v = vs.get(inv.id());
            if (v == null || inv.tthai() == 4 || inv.tthai() == 6) continue;
            BigDecimal rate = rateOf(v, inv);
            if (VatReconciler.scale(inv.currency()) != 0 && rate == null) continue;
            docs.add(new JournalWorkbook.Doc(inv, v, rate));
        }
        if (docs.isEmpty()) throw new BusinessException("WBE3046");
        String period = p[0] + "_" + p[1];
        ExportFile file = switch (fmt) {
            case "listing" -> JournalWorkbook.listing(c.mst(), c.companyName(), period, docs);
            case "misa" -> JournalWorkbook.misa(c.mst(), period, docs);
            default -> JournalWorkbook.importFile(fmt, c.mst(), period, docs);
        };
        if (!"listing".equals(fmt)) {
            repo.markExported(c.owner(), c.mst(), docs.stream().map(x -> x.inv().id()).toList(), fmt, c.user());
        }
        return new Export(file, docs.size());
    }

    // ================================================================== helpers

    static LocalDate[] period(String from, String to) {
        try {
            LocalDate f = LocalDate.parse(from);
            LocalDate t = LocalDate.parse(to);
            if (t.isBefore(f) || f.plusDays(MAX_DAYS).isBefore(t)) throw new BusinessException("WBE3046");
            return new LocalDate[]{f, t};
        } catch (DateTimeParseException | NullPointerException e) {
            throw new BusinessException("WBE3046");
        }
    }

    /** Null-safe membership ({@code Set.of(..).contains(null)} throws). */
    static boolean oneOf(String v, String... allowed) {
        if (v == null) return false;
        for (String a : allowed) if (a.equals(v)) return true;
        return false;
    }

    private static String trim(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
