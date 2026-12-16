package com.kosign.wecms.domain.weinvoice.journal;

import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.PostingDefaults;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.Edits;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.Entry;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.Fee;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.Inv;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.Line;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.OrigPosting;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.Rule;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

import static com.kosign.wecms.domain.weinvoice.journal.JournalModel.FEE;
import static com.kosign.wecms.domain.weinvoice.journal.JournalModel.GOODS;
import static com.kosign.wecms.domain.weinvoice.journal.JournalModel.ITEM;
import static com.kosign.wecms.domain.weinvoice.journal.JournalModel.MAIN;
import static com.kosign.wecms.domain.weinvoice.journal.JournalModel.SERVICE;
import static com.kosign.wecms.domain.weinvoice.journal.JournalModel.VAT;

/**
 * Proposes the double-entry voucher of one invoice — UI Spec v1.2 §3.9b–c, §3.13–3.15. Pure: no I/O.
 *
 * <p>Purchase: Nợ main (cost / goods) / Có counter (payable); VAT Nợ 1331 / Có counter. Sales: Nợ counter
 * (receivable) / Có main (revenue); VAT Nợ counter / Có 33311.
 */
public final class JournalEngine {

    public static final String DEBIT = "debit";
    public static final String CREDIT = "credit";

    /** Item names that are services ("dịch vụ") — matched on the folded (no diacritics, lower case) name. */
    static final Pattern SERVICE_RE = Pattern.compile("dich vu|cuoc|phi |phi$|thue (van phong|nha|xe|mat bang)|sua chua"
            + "|bao tri|bao duong|tu van|van chuyen|quang cao|tien dien|dien nang|dien sinh hoat|tien nuoc"
            + "|nuoc sinh hoat|cap nuoc|internet|vien thong|an uong|khach san|ve may bay|dao tao|phan mem"
            + "|ban quyen|thue bao|hosting|bao hiem");

    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final int VNO_MAX = 20;

    /** Result of one proposal. {@code byRule} = item entries whose accounts came from a rule. */
    public record Proposal(List<Entry> entries, VatReconciler.Result vat, int byRule) {
    }

    private JournalEngine() {
    }

    // ------------------------------------------------------------------ helpers

    /** Lower case, no diacritics, {@code đ → d}, single spaces. */
    public static String fold(String s) {
        if (s == null) return "";
        String n = Normalizer.normalize(s.replace('đ', 'd').replace('Đ', 'D'), Normalizer.Form.NFD);
        return MARKS.matcher(n).replaceAll("").toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
    }

    /** {@code MV}/{@code BR} + template + symbol + {@code -} + number without leading zeros (≤ 20 characters). */
    public static String voucherNo(Inv inv) {
        return voucherNo(inv, "");
    }

    /**
     * Voucher number with a suffix (MISA split {@code -NK} / {@code -HH} / {@code -DV}, §3.18) within 20 characters.
     * Too long → the template is dropped first, then the left of the symbol; the {@code MV}/{@code BR} prefix, the
     * invoice number and the suffix are always kept.
     */
    public static String voucherNo(Inv inv, String suffix) {
        String prefix = inv.purchase() ? "MV" : "BR";
        String sfx = suffix == null ? "" : suffix;
        String no = stripZeros(inv.number());
        String sym = inv.symbol() == null ? "" : inv.symbol().trim();
        String tpl = inv.templateNo() == null ? "" : inv.templateNo().trim();
        String v = prefix + tpl + sym + "-" + no + sfx;
        if (v.length() > VNO_MAX) v = prefix + sym + "-" + no + sfx;
        if (v.length() > VNO_MAX) {
            String body = sym + "-" + no;
            int room = Math.max(0, VNO_MAX - prefix.length() - sfx.length());
            v = prefix + body.substring(Math.max(0, body.length() - room)) + sfx;
        }
        return v;
    }

    static String stripZeros(String n) {
        if (n == null) return "";
        String s = n.trim().replaceFirst("^0+(?=.)", "");
        return s;
    }

    /** Goods or service, guessed from the item name. */
    public static String lineClass(String name) {
        return SERVICE_RE.matcher(fold(name)).find() ? SERVICE : GOODS;
    }

    public static List<String> keywords(String keyword) {
        List<String> out = new ArrayList<>();
        if (keyword == null) return out;
        for (String k : keyword.split(";")) {
            String f = fold(k);
            if (!f.isEmpty()) out.add(f);
        }
        return out;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static String nz(String a, String b) {
        return blank(a) ? b : a.trim();
    }

    /** Partner + keyword 4 · keyword 3 · partner 2 · else 1 (more specific rules sit first). */
    public static int specificity(Rule r) {
        boolean p = !blank(r.partnerMst());
        boolean k = !keywords(r.keyword()).isEmpty();
        return p && k ? 4 : k ? 3 : p ? 2 : 1;
    }

    /** Position for a new rule: before the first rule (same direction or not) that is less specific. */
    public static int insertAt(List<Rule> ordered, Rule r) {
        int s = specificity(r);
        for (int i = 0; i < ordered.size(); i++) if (specificity(ordered.get(i)) < s) return i;
        return ordered.size();
    }

    /**
     * Whether a rule applies to a line ({@code line == null}: invoice without lines — then only rules without
     * keyword, line kind and VAT rate conditions apply).
     */
    public static boolean matches(Rule r, Inv inv, Line line, String cls) {
        if (!r.enabled()) return false;
        // UI Spec v1.4 §3.25: only rules valid on the invoice issue date
        if (!r.validOn(inv.date())) return false;
        if (!Objects.equals(r.direction(), inv.direction())) return false;
        if (!blank(r.partnerMst()) && !r.partnerMst().trim().equals(inv.partnerMst() == null ? "" : inv.partnerMst().trim()))
            return false;
        List<String> kws = keywords(r.keyword());
        if (line == null) return kws.isEmpty() && blank(r.lineKind()) && blank(r.vatRate());
        boolean discount = Integer.valueOf(3).equals(line.kind());
        String lk = r.lineKind() == null ? "" : r.lineKind().trim();
        if (lk.isEmpty()) {
            if (discount) return false;
        } else if ("discount".equals(lk)) {
            if (!discount) return false;
        } else if (discount || !lk.equals(cls)) {
            return false;
        }
        if (!blank(r.vatRate()) && !VatReconciler.rateKey(r.vatRate()).equals(VatReconciler.rateKey(line.rate())))
            return false;
        if (!kws.isEmpty()) {
            String name = fold(line.name());
            String code = fold(line.code());
            String mode = r.match() == null ? "contains" : r.match();
            boolean hit = false;
            for (String k : kws) {
                if (test(mode, name, k) || (!code.isEmpty() && test(mode, code, k))) {
                    hit = true;
                    break;
                }
            }
            if (!hit) return false;
        }
        return true;
    }

    private static boolean test(String mode, String text, String k) {
        return switch (mode) {
            case "starts" -> text.startsWith(k);
            case "equals" -> text.equals(k);
            default -> text.contains(k);
        };
    }

    public static Rule firstMatch(List<Rule> rules, Inv inv, Line line, String cls) {
        for (Rule r : rules) if (matches(r, inv, line, cls)) return r;
        return null;
    }

    /** VND amount = round(fcy × rate); VND invoices are their own amount; missing rate → 0. */
    public static BigDecimal vnd(BigDecimal fcy, String currency, BigDecimal rate) {
        if (fcy == null) return BigDecimal.ZERO;
        if (VatReconciler.scale(currency) == 0) return fcy.setScale(0, RoundingMode.HALF_UP);
        if (rate == null) return BigDecimal.ZERO;
        return fcy.multiply(rate).setScale(0, RoundingMode.HALF_UP);
    }

    // ------------------------------------------------------------------ proposal

    /**
     * Proposes the voucher of {@code inv}. When {@code stored} / {@code edits} are given, hand-edited sides of the stored
     * voucher are kept (by entry id) and VAT is grouped from the merged item accounts.
     *
     * @param rate     exchange rate used (user-entered or the invoice's); ignored for VND
     * @param cls      line class chosen by the user (entry id → goods / service)
     * @param orig     posting of the original invoice's voucher, for an adjustment (§3.15) — may be null
     */
    public static Proposal propose(Inv inv, List<Rule> rules, PostingDefaults d, BigDecimal rate,
                                   Map<String, String> cls, String vatSrc, OrigPosting orig,
                                   List<Entry> stored, Edits edits) {
        boolean buy = inv.purchase();
        Map<String, String> clsMap = cls == null ? Map.of() : cls;
        Map<String, Entry> old = new HashMap<>();
        if (stored != null) for (Entry e : stored) old.put(e.id(), e);
        Map<String, List<String>> sides = edits == null || edits.sides() == null ? Map.of() : edits.sides();
        boolean fromOrig = orig != null && inv.related() != null && inv.related().kind() == 2;
        String cur = inv.currency();

        VatReconciler.Result vat = VatReconciler.check(inv, vatSrc);
        Map<Integer, VatReconciler.LineVat> vatBySeq = vat.bySeq();

        List<Entry> items = new ArrayList<>();
        Map<String, String> vatAccOf = new HashMap<>();
        int byRule = 0;

        List<Line> lines = new ArrayList<>(inv.lines());
        lines.sort(Comparator.comparingInt(Line::seq));
        if (!lines.isEmpty()) {
            Entry prevItem = null;
            for (Line l : lines) {
                String id = "i" + l.seq();
                String c = clsMap.getOrDefault(id, lineClass(l.name()));
                Integer k = l.kind();
                boolean zero = l.amount() == null || l.amount().signum() == 0;
                if (Integer.valueOf(2).equals(k) || Integer.valueOf(4).equals(k) || zero) {
                    items.add(new Entry(id, ITEM, l.seq(), l.name(), c, k, l.code(), l.unit(), l.qty(), l.price(),
                            VatReconciler.rateKey(l.rate()), null, null, buy ? DEBIT : CREDIT,
                            l.amount() == null ? BigDecimal.ZERO : l.amount(), BigDecimal.ZERO, null, null, null, null,
                            false, false, l.name()));
                    continue;
                }
                VatReconciler.LineVat lv = vatBySeq.get(l.seq());
                boolean discount = Integer.valueOf(3).equals(k);
                Rule rule = firstMatch(rules, inv, l, c);
                String main;
                String counter;
                String vatAcc;
                boolean orig1 = false;
                BigDecimal fcy = VatReconciler.base(l);
                String mainSide = DEBIT;
                if (rule != null) {
                    byRule++;
                    main = rule.main();
                    counter = nz(rule.counter(), buy ? d.payable() : d.receivable());
                    vatAcc = nz(rule.vatAcc(), buy ? d.vatIn() : d.vatOut());
                } else if (fromOrig) {
                    orig1 = true;
                    main = orig.main();
                    counter = orig.counter();
                    vatAcc = nz(orig.vatAcc(), buy ? d.vatIn() : d.vatOut());
                } else if (discount && buy) {
                    Entry ref = prevItem;
                    main = ref != null ? ref.account(DEBIT) : (SERVICE.equals(c) ? d.service() : d.goods());
                    counter = ref != null ? ref.account(CREDIT) : d.payable();
                    vatAcc = ref != null ? vatAccOf.getOrDefault(ref.id(), d.vatIn()) : d.vatIn();
                } else if (discount) {
                    main = d.salesDisc();
                    counter = d.receivable();
                    vatAcc = d.vatOut();
                } else if (buy) {
                    main = SERVICE.equals(c) ? d.service() : d.goods();
                    counter = d.payable();
                    vatAcc = d.vatIn();
                } else {
                    main = SERVICE.equals(c) ? d.revenueSvc() : d.revenue();
                    counter = d.receivable();
                    vatAcc = d.vatOut();
                }
                String debit;
                String credit;
                if (buy) {
                    debit = main;
                    credit = counter;
                } else if (discount) {
                    // sales discount: Nợ 5211 / Có 131 with the absolute amount
                    debit = main;
                    credit = counter;
                    fcy = fcy.abs();
                } else {
                    debit = counter;
                    credit = main;
                    mainSide = CREDIT;
                }
                Entry e = new Entry(id, ITEM, l.seq(), l.name(), c, k, l.code(), l.unit(), l.qty(), l.price(),
                        VatReconciler.rateKey(l.rate()), debit, credit, mainSide, fcy, vnd(fcy, cur, rate),
                        lv == null ? null : lv.calc(), lv == null ? null : lv.alloc(), null,
                        rule == null ? null : rule.id(), orig1, true, l.name());
                e = keepEdited(e, old.get(id), sides.get(id));
                // an unedited purchase discount follows the (possibly hand-edited) line above
                if (discount && buy && rule == null && !orig1 && prevItem != null && sides.get(id) == null) {
                    e = e.withAccounts(prevItem.account(DEBIT), prevItem.account(CREDIT));
                }
                vatAccOf.put(id, vatAcc);
                items.add(e);
                if (!discount) prevItem = e;
            }
        } else {
            // invoice without lines (no XML, or XML without HHDVu): one pair for the whole invoice
            String c = clsMap.getOrDefault("m", lineClass(inv.partnerName()));
            Rule rule = firstMatch(rules, inv, null, c);
            String main;
            String counter;
            String vatAcc;
            boolean orig1 = false;
            if (rule != null) {
                byRule++;
                main = rule.main();
                counter = nz(rule.counter(), buy ? d.payable() : d.receivable());
                vatAcc = nz(rule.vatAcc(), buy ? d.vatIn() : d.vatOut());
            } else if (fromOrig) {
                orig1 = true;
                main = orig.main();
                counter = orig.counter();
                vatAcc = nz(orig.vatAcc(), buy ? d.vatIn() : d.vatOut());
            } else if (buy) {
                main = SERVICE.equals(c) ? d.service() : d.goods();
                counter = d.payable();
                vatAcc = d.vatIn();
            } else {
                main = SERVICE.equals(c) ? d.revenueSvc() : d.revenue();
                counter = d.receivable();
                vatAcc = d.vatOut();
            }
            BigDecimal fcy = inv.preTax();
            if (fcy == null && inv.total() != null)
                fcy = inv.total().subtract(inv.tax() == null ? BigDecimal.ZERO : inv.tax());
            if (fcy == null) fcy = BigDecimal.ZERO;
            String desc = "HĐ " + nz(inv.symbol(), "") + " " + stripZeros(inv.number()) + " - " + nz(inv.partnerName(), "");
            Entry e = new Entry("m", MAIN, null, desc, c, null, null, null, null, null, onlyRate(inv),
                    buy ? main : counter, buy ? counter : main, buy ? DEBIT : CREDIT, fcy, vnd(fcy, cur, rate), null,
                    inv.tax(), null, rule == null ? null : rule.id(), orig1, fcy.signum() != 0, desc);
            e = keepEdited(e, old.get("m"), sides.get("m"));
            vatAccOf.put("m", vatAcc);
            items.add(e);
        }

        // VAT grouped by (rate, VAT account, counter account)
        List<Entry> vatEntries = new ArrayList<>();
        Map<String, BigDecimal> groupSum = new LinkedHashMap<>();
        Map<String, String[]> groupKey = new LinkedHashMap<>();
        Map<String, Integer> perRate = new HashMap<>();
        Map<String, String> groupOfKey = new HashMap<>();
        List<Entry> withGroup = new ArrayList<>();
        for (Entry e : items) {
            BigDecimal tax = e.vatAlloc();
            if (!e.posted() || tax == null || tax.signum() == 0) {
                withGroup.add(e);
                continue;
            }
            // the side opposite the main account (sales discount Nợ 5211 / Có 131 → 131)
            String counter = e.account(DEBIT.equals(e.mainSide()) ? CREDIT : DEBIT);
            String rk = e.rate() == null ? "" : e.rate();
            String vAcc = vatAccOf.get(e.id());
            String key = rk + "|" + vAcc + "|" + counter;
            String gid = groupOfKey.get(key);
            if (gid == null) {
                int n = perRate.merge(rk, 1, Integer::sum) - 1;
                gid = "v:" + rk + ":" + n;
                groupOfKey.put(key, gid);
                groupKey.put(gid, new String[]{rk, vAcc, counter});
                groupSum.put(gid, BigDecimal.ZERO);
            }
            groupSum.merge(gid, tax, BigDecimal::add);
            withGroup.add(new Entry(e.id(), e.line(), e.seq(), e.name(), e.cls(), e.kind(), e.code(), e.unit(), e.qty(),
                    e.price(), e.rate(), e.debit(), e.credit(), e.mainSide(), e.fcy(), e.amount(), e.vatCalc(),
                    e.vatAlloc(), gid, e.ruleId(), e.fromOrig(), e.posted(), e.desc()));
        }
        for (var g : groupKey.entrySet()) {
            String gid = g.getKey();
            String rk = g.getValue()[0];
            String vAcc = g.getValue()[1];
            String counter = g.getValue()[2];
            BigDecimal fcy = groupSum.get(gid);
            String desc = "Thuế GTGT" + (rk.isEmpty() ? "" : " " + rk);
            Entry e = new Entry(gid, VAT, null, desc, null, null, null, null, null, null, rk,
                    buy ? vAcc : counter, buy ? counter : vAcc, buy ? DEBIT : CREDIT, fcy, vnd(fcy, cur, rate), null,
                    null, null, null, false, true, desc);
            vatEntries.add(keepEdited(e, old.get(gid), sides.get(gid)));
        }

        // fees (DSLPhi): own line, no VAT
        List<Entry> fees = new ArrayList<>();
        if (inv.fees() != null) {
            Entry largest = null;
            for (Entry e : withGroup) {
                if (!e.posted() || Integer.valueOf(3).equals(e.kind())) continue;
                if (largest == null || e.fcy().abs().compareTo(largest.fcy().abs()) > 0) largest = e;
            }
            int idx = 0;
            for (Fee f : inv.fees()) {
                idx++;
                if (f.amount() == null || f.amount().signum() == 0) continue;
                String id = "f" + idx;
                String debit;
                String credit;
                if (buy) {
                    debit = largest != null ? largest.account(DEBIT) : d.service();
                    credit = largest != null ? largest.account(CREDIT) : d.payable();
                } else {
                    debit = largest != null ? largest.account(DEBIT) : d.receivable();
                    credit = d.feeOut();
                }
                Entry e = new Entry(id, FEE, null, f.name(), null, null, null, null, null, null, null, debit, credit,
                        buy ? DEBIT : CREDIT, f.amount(), vnd(f.amount(), cur, rate), null, null, null, null, false, true,
                        nz(f.name(), "Phí"));
                fees.add(keepEdited(e, old.get(id), sides.get(id)));
            }
        }

        List<Entry> all = new ArrayList<>(withGroup);
        all.addAll(fees);
        all.addAll(vatEntries);
        return new Proposal(all, vat, byRule);
    }

    private static String onlyRate(Inv inv) {
        if (inv.rateSums() != null && inv.rateSums().size() == 1)
            return VatReconciler.rateKey(inv.rateSums().get(0).rate());
        return "";
    }

    /** Keeps the hand-edited sides of the stored entry with the same id. */
    static Entry keepEdited(Entry proposed, Entry stored, List<String> editedSides) {
        if (stored == null || editedSides == null || editedSides.isEmpty()) return proposed;
        String d = editedSides.contains(DEBIT) ? stored.debit() : proposed.debit();
        String c = editedSides.contains(CREDIT) ? stored.credit() : proposed.credit();
        return proposed.withAccounts(d, c);
    }

    /** Ids, accounts or amounts differ between two versions of a voucher. */
    public static boolean differs(List<Entry> a, List<Entry> b) {
        if (a.size() != b.size()) return true;
        Map<String, Entry> m = new HashMap<>();
        for (Entry e : b) m.put(e.id(), e);
        for (Entry e : a) {
            Entry o = m.get(e.id());
            if (o == null) return true;
            if (!Objects.equals(e.debit(), o.debit()) || !Objects.equals(e.credit(), o.credit())) return true;
            if (cmp(e.amount(), o.amount()) != 0 || cmp(e.fcy(), o.fcy()) != 0) return true;
            if (e.posted() != o.posted()) return true;
        }
        return false;
    }

    private static int cmp(BigDecimal a, BigDecimal b) {
        return (a == null ? BigDecimal.ZERO : a).compareTo(b == null ? BigDecimal.ZERO : b);
    }
}
