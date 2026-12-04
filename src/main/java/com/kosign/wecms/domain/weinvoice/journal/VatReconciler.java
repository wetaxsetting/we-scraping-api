package com.kosign.wecms.domain.weinvoice.journal;

import com.kosign.wecms.domain.weinvoice.common.InvoiceCodes;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.Inv;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.Line;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.RateSum;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * VAT per line and reconciliation with the XML totals — UI Spec v1.2 §3.14.
 *
 * <ul>
 *   <li>Every taxed line has its XML tax ({@code HHDVu/TThue}) and the sums agree with the XML → the XML line tax is used.</li>
 *   <li>Otherwise "thuế tự tính" = amount × rate (rounded) per line, then allocated so each rate adds up to the XML tax of
 *       that rate ({@code THTTLTSuat/LTSuat}) by the largest-remainder method. Without LTSuat: one taxed rate → compared
 *       with the invoice tax; several rates → compared at total level.</li>
 *   <li>Status: match · round (difference ≤ ½ the number of lines, at least 1 unit → allocated ±1) · abnormal (larger,
 *       or the XML tax ≠ XML base × rate). On abnormal the user picks the source: {@code xml} (default — the difference
 *       goes to the largest line) or {@code calc}.</li>
 * </ul>
 */
public final class VatReconciler {

    public static final String MATCH = "match";
    public static final String ROUND = "round";
    public static final String ABNORMAL = "abnormal";

    public static final String SRC_XML = "xml";
    public static final String SRC_CALC = "calc";

    /** One taxable line: base (discounts negative), calculated tax, tax used for posting. */
    public record LineVat(int seq, String rate, BigDecimal base, BigDecimal exact, BigDecimal calc, BigDecimal alloc,
                          BigDecimal xml, boolean qtyWarn) {
    }

    /**
     * @param taxPct XML base of the rate ({@code LTSuat/ThTien}) × the rate, rounded to the unit — the tax the XML base
     *               implies; null when the XML has no per-rate base or the rate is not a percentage (KCT / KKKNT). The
     *               screen flags {@code taxXml} ≠ {@code taxPct} beyond one unit ("Thuế XML ≠ Tiền hàng XML × thuế suất").
     */
    public record RateCheck(String rate, int lines, BigDecimal baseLines, BigDecimal baseXml, BigDecimal taxCalc,
                            BigDecimal taxXml, String status, BigDecimal used, boolean fromLines, BigDecimal taxPct) {
    }

    /**
     * @param okSum the per-rate XML totals ({@code THTTLTSuat/LTSuat}) add up to the invoice totals (Σ ThTien =
     *              TgTCThue and Σ TThue = TgTThue, within one unit); null when the XML has no per-rate totals.
     */
    public record Totals(BigDecimal baseXml, BigDecimal taxXml, BigDecimal totalXml, BigDecimal baseLines,
                         BigDecimal taxUsed, BigDecimal fees, boolean okBase, boolean okTax, boolean okTotal,
                         Boolean okSum) {
    }

    /** {@code basis}: ltsuat (per-rate XML totals) · total (invoice tax only) · none (no taxed line). */
    public record Result(String status, String src, BigDecimal unit, List<LineVat> lines, List<RateCheck> rates,
                         Totals totals, String basis) {

        public Map<Integer, BigDecimal> allocBySeq() {
            Map<Integer, BigDecimal> m = new HashMap<>();
            for (LineVat l : lines) m.put(l.seq(), l.alloc());
            return m;
        }

        public Map<Integer, LineVat> bySeq() {
            Map<Integer, LineVat> m = new HashMap<>();
            for (LineVat l : lines) m.put(l.seq(), l);
            return m;
        }
    }

    private VatReconciler() {
    }

    /** Rounding unit: 1 đồng for VND, 0.01 for a foreign currency. */
    public static int scale(String currency) {
        return currency == null || "VND".equals(currency) ? 0 : 2;
    }

    /** Normalised rate: {@code 10%}, {@code 8%}, {@code 0%}, {@code KCT}, {@code KKKNT}, {@code 5.26%}; "" when unreadable. */
    public static String rateKey(String raw) {
        BigDecimal r = InvoiceCodes.vatRate(raw);
        if (r == null) return "";
        if (r.compareTo(BigDecimal.valueOf(-1)) == 0) return "KCT";
        if (r.compareTo(BigDecimal.valueOf(-2)) == 0) return "KKKNT";
        return r.stripTrailingZeros().toPlainString() + "%";
    }

    /** Percent of a rate key; 0 for KCT / KKKNT / unreadable. */
    public static BigDecimal pct(String key) {
        if (key == null || !key.endsWith("%")) return BigDecimal.ZERO;
        return new BigDecimal(key.substring(0, key.length() - 1));
    }

    /** Line kinds that are posted with an amount (1 goods/service, 3 discount, 5 special, none written). */
    public static boolean taxable(Line l) {
        Integer k = l.kind();
        return (k == null || k == 1 || k == 3 || k == 5) && l.amount() != null && l.amount().signum() != 0;
    }

    /** Line base: discount lines reduce the base whatever sign the XML used. */
    public static BigDecimal base(Line l) {
        BigDecimal a = l.amount() == null ? BigDecimal.ZERO : l.amount();
        return Integer.valueOf(3).equals(l.kind()) ? a.abs().negate() : a;
    }

    private static BigDecimal lineXmlTax(Line l) {
        if (l.tax() == null) return null;
        return Integer.valueOf(3).equals(l.kind()) ? l.tax().abs().negate() : l.tax();
    }

    public static Result check(Inv inv, String srcIn) {
        String src = SRC_CALC.equals(srcIn) ? SRC_CALC : SRC_XML;
        int scale = scale(inv.currency());
        BigDecimal unit = BigDecimal.ONE.movePointLeft(scale);
        BigDecimal fees = BigDecimal.ZERO;
        if (inv.fees() != null) for (var f : inv.fees()) if (f.amount() != null) fees = fees.add(f.amount());

        List<Line> taxed = new ArrayList<>();
        for (Line l : inv.lines()) if (taxable(l)) taxed.add(l);

        // calculated tax per line
        List<LineVat> lines = new ArrayList<>();
        Map<String, List<Integer>> groups = new LinkedHashMap<>();
        for (Line l : taxed) {
            String key = rateKey(l.rate());
            BigDecimal b = base(l);
            BigDecimal exact = b.multiply(pct(key)).divide(BigDecimal.valueOf(100), 6, RoundingMode.HALF_UP);
            BigDecimal calc = exact.setScale(scale, RoundingMode.HALF_UP);
            lines.add(new LineVat(l.seq(), key, b, exact, calc, calc, lineXmlTax(l), qtyWarn(l, scale)));
            groups.computeIfAbsent(key, k -> new ArrayList<>()).add(lines.size() - 1);
        }

        Map<String, RateSum> sums = new HashMap<>();
        if (inv.rateSums() != null) for (RateSum s : inv.rateSums()) sums.put(rateKey(s.rate()), s);
        boolean ltsuat = !sums.isEmpty();
        long taxedRates = groups.keySet().stream().filter(k -> pct(k).signum() != 0).count();
        String basis = taxedRates == 0 ? "none" : ltsuat ? "ltsuat" : "total";

        // XML line tax complete and consistent → use it as is
        boolean fromLines = !lines.isEmpty() && lines.stream()
                .allMatch(v -> v.xml() != null || pct(v.rate()).signum() == 0);
        if (fromLines) {
            for (var e : groups.entrySet()) {
                BigDecimal sumXml = sumOf(lines, e.getValue(), true);
                BigDecimal target = target(e.getKey(), sums, ltsuat, taxedRates, inv.tax());
                if (target != null && sumXml.compareTo(target) != 0) fromLines = false;
            }
            if (fromLines && !ltsuat && taxedRates > 1 && inv.tax() != null) {
                BigDecimal all = BigDecimal.ZERO;
                for (LineVat v : lines) all = all.add(v.xml() == null ? BigDecimal.ZERO : v.xml());
                if (all.compareTo(inv.tax()) != 0) fromLines = false;
            }
        }

        List<RateCheck> rates = new ArrayList<>();
        String worst = MATCH;
        if (fromLines) {
            for (int i = 0; i < lines.size(); i++) {
                LineVat v = lines.get(i);
                BigDecimal used = v.xml() == null ? v.calc() : v.xml();
                lines.set(i, new LineVat(v.seq(), v.rate(), v.base(), v.exact(), v.calc(), used, v.xml(), v.qtyWarn()));
            }
            for (var e : groups.entrySet()) {
                RateSum s = sums.get(e.getKey());
                rates.add(new RateCheck(e.getKey(), e.getValue().size(), baseOf(lines, e.getValue()),
                        s == null ? null : s.base(), sumOf(lines, e.getValue(), false),
                        target(e.getKey(), sums, ltsuat, taxedRates, inv.tax()), MATCH,
                        allocOf(lines, e.getValue()), true, taxPct(e.getKey(), s, scale)));
            }
        } else {
            for (var e : groups.entrySet()) {
                String key = e.getKey();
                List<Integer> idx = e.getValue();
                BigDecimal target = target(key, sums, ltsuat, taxedRates, inv.tax());
                BigDecimal calcSum = sumOf(lines, idx, false);
                String st = MATCH;
                if (target != null) {
                    BigDecimal diff = target.subtract(calcSum);
                    BigDecimal tol = tolerance(unit, idx.size());
                    RateSum s = sums.get(key);
                    boolean baseOff = s != null && s.base() != null && target.subtract(
                            s.base().multiply(pct(key)).divide(BigDecimal.valueOf(100), scale, RoundingMode.HALF_UP))
                            .abs().compareTo(tol) > 0;
                    if (diff.signum() == 0 && !baseOff) st = MATCH;
                    else if (diff.abs().compareTo(tol) <= 0 && !baseOff) {
                        st = ROUND;
                        largestRemainder(lines, idx, diff, unit);
                    } else {
                        st = ABNORMAL;
                        if (SRC_XML.equals(src)) toLargest(lines, idx, diff);
                    }
                }
                worst = worse(worst, st);
                RateSum s = sums.get(key);
                rates.add(new RateCheck(key, idx.size(), baseOf(lines, idx), s == null ? null : s.base(), calcSum,
                        target, st, allocOf(lines, idx), false, taxPct(key, s, scale)));
            }
            // several taxed rates without LTSuat → compare at total level
            if (!ltsuat && taxedRates > 1 && inv.tax() != null) {
                List<Integer> all = new ArrayList<>();
                for (int i = 0; i < lines.size(); i++) if (pct(lines.get(i).rate()).signum() != 0) all.add(i);
                BigDecimal diff = inv.tax().subtract(sumOf(lines, all, false));
                String st;
                if (diff.signum() == 0) st = MATCH;
                else if (diff.abs().compareTo(tolerance(unit, all.size())) <= 0) {
                    st = ROUND;
                    largestRemainder(lines, all, diff, unit);
                } else {
                    st = ABNORMAL;
                    if (SRC_XML.equals(src)) toLargest(lines, all, diff);
                }
                worst = worse(worst, st);
            }
        }

        BigDecimal baseLines = BigDecimal.ZERO;
        BigDecimal taxUsed = BigDecimal.ZERO;
        for (LineVat v : lines) {
            baseLines = baseLines.add(v.base());
            taxUsed = taxUsed.add(v.alloc());
        }
        BigDecimal preTax = inv.preTax();
        BigDecimal tax = inv.tax();
        BigDecimal totalXml = inv.totalXml();
        boolean okBase = lines.isEmpty() || preTax == null || baseLines.subtract(preTax).abs().compareTo(unit) <= 0;
        boolean okTax = lines.isEmpty() || tax == null || taxUsed.subtract(tax).abs().compareTo(unit) <= 0;
        boolean okTotal = totalXml == null || preTax == null || tax == null
                || totalXml.subtract(preTax.add(tax).add(fees)).abs().compareTo(unit) <= 0;
        return new Result(worst, src, unit, lines, rates,
                new Totals(preTax, tax, totalXml, baseLines, taxUsed, fees, okBase, okTax, okTotal,
                        okSum(inv.rateSums(), preTax, tax, unit)), basis);
    }

    /** XML base of the rate × the rate, rounded; null without a per-rate base or for KCT / KKKNT. */
    static BigDecimal taxPct(String key, RateSum s, int scale) {
        if (s == null || s.base() == null || key == null || !key.endsWith("%")) return null;
        return s.base().multiply(pct(key)).divide(BigDecimal.valueOf(100), scale, RoundingMode.HALF_UP);
    }

    /** Σ per-rate XML base / tax = invoice pre-tax / tax (within one unit); null when the XML has no per-rate totals. */
    static Boolean okSum(List<RateSum> sums, BigDecimal preTax, BigDecimal tax, BigDecimal unit) {
        if (sums == null || sums.isEmpty()) return null;
        BigDecimal base = BigDecimal.ZERO;
        BigDecimal t = BigDecimal.ZERO;
        for (RateSum s : sums) {
            if (s.base() != null) base = base.add(s.base());
            if (s.tax() != null) t = t.add(s.tax());
        }
        boolean okBase = preTax == null || base.subtract(preTax).abs().compareTo(unit) <= 0;
        boolean okTax = tax == null || t.subtract(tax).abs().compareTo(unit) <= 0;
        return okBase && okTax;
    }

    /** XML tax a rate must add up to: LTSuat of that rate, or the invoice tax when only one rate carries tax. */
    private static BigDecimal target(String key, Map<String, RateSum> sums, boolean ltsuat, long taxedRates,
                                     BigDecimal invTax) {
        if (ltsuat) {
            RateSum s = sums.get(key);
            if (s != null) return s.tax() == null ? BigDecimal.ZERO : s.tax();
            return pct(key).signum() == 0 ? null : BigDecimal.ZERO;
        }
        if (pct(key).signum() == 0) return null;
        return taxedRates == 1 ? invTax : null;
    }

    /** ½ the number of lines, at least 1 unit. */
    private static BigDecimal tolerance(BigDecimal unit, int lines) {
        return unit.multiply(BigDecimal.valueOf(Math.max(1, lines / 2)));
    }

    private static void largestRemainder(List<LineVat> lines, List<Integer> idx, BigDecimal diff, BigDecimal unit) {
        int steps = diff.divide(unit, 0, RoundingMode.HALF_UP).abs().intValue();
        if (steps == 0 || idx.isEmpty()) return;
        boolean up = diff.signum() > 0;
        List<Integer> order = new ArrayList<>(idx);
        Comparator<Integer> byRem = Comparator.comparing(i -> lines.get(i).exact().subtract(lines.get(i).calc()));
        order.sort(up ? byRem.reversed() : byRem);
        BigDecimal step = up ? unit : unit.negate();
        for (int s = 0; s < steps; s++) {
            int i = order.get(s % order.size());
            LineVat v = lines.get(i);
            lines.set(i, new LineVat(v.seq(), v.rate(), v.base(), v.exact(), v.calc(), v.alloc().add(step), v.xml(),
                    v.qtyWarn()));
        }
    }

    private static void toLargest(List<LineVat> lines, List<Integer> idx, BigDecimal diff) {
        if (idx.isEmpty() || diff.signum() == 0) return;
        int best = idx.get(0);
        for (int i : idx) if (lines.get(i).base().abs().compareTo(lines.get(best).base().abs()) > 0) best = i;
        LineVat v = lines.get(best);
        lines.set(best, new LineVat(v.seq(), v.rate(), v.base(), v.exact(), v.calc(), v.alloc().add(diff), v.xml(),
                v.qtyWarn()));
    }

    private static boolean qtyWarn(Line l, int scale) {
        if (l.qty() == null || l.price() == null || l.amount() == null) return false;
        if (!(l.kind() == null || l.kind() == 1)) return false;
        BigDecimal p = l.qty().multiply(l.price()).setScale(scale, RoundingMode.HALF_UP);
        return p.subtract(l.amount()).abs().compareTo(BigDecimal.ONE.movePointLeft(scale)) > 0;
    }

    private static BigDecimal sumOf(List<LineVat> lines, List<Integer> idx, boolean xml) {
        BigDecimal s = BigDecimal.ZERO;
        for (int i : idx) {
            BigDecimal v = xml ? lines.get(i).xml() : lines.get(i).calc();
            if (v != null) s = s.add(v);
        }
        return s;
    }

    private static BigDecimal allocOf(List<LineVat> lines, List<Integer> idx) {
        BigDecimal s = BigDecimal.ZERO;
        for (int i : idx) s = s.add(lines.get(i).alloc());
        return s;
    }

    private static BigDecimal baseOf(List<LineVat> lines, List<Integer> idx) {
        BigDecimal s = BigDecimal.ZERO;
        for (int i : idx) s = s.add(lines.get(i).base());
        return s;
    }

    private static String worse(String a, String b) {
        int ra = ABNORMAL.equals(a) ? 2 : ROUND.equals(a) ? 1 : 0;
        int rb = ABNORMAL.equals(b) ? 2 : ROUND.equals(b) ? 1 : 0;
        return rb > ra ? b : a;
    }
}
