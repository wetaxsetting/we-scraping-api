package com.kosign.wecms.domain.weinvoice.journal;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * Data of the auto-journal (UI Spec v1.2 §3.9, §3.13–3.15). Record:
 * docs/features/addon-service/weinvoice/weinvoice-auto-journal-v1-2-2026-12-02.md.
 *
 * <p>Amounts of an {@link Inv} are in the invoice currency ("nguyên tệ"); {@link Entry#amount()} is the VND amount
 * posted (= round(fcy × rate), 0 when the rate is missing).
 */
public final class JournalModel {

    public static final String PURCHASE = "purchase";
    public static final String SALES = "sales";

    public static final String GOODS = "goods";
    public static final String SERVICE = "service";

    /** Entry kinds. */
    public static final String ITEM = "item";
    public static final String VAT = "vat";
    public static final String FEE = "fee";
    public static final String MAIN = "main";

    private JournalModel() {
    }

    /**
     * Invoice as the engine needs it.
     *
     * @param tthai        effective engine status (1 original … 6 cancelled)
     * @param xmlRate      exchange rate written on the invoice ({@code TGia}); null when missing
     * @param totalXml     {@code TgTTTBSo} (total payment) — null when the XML has none
     * @param rateSums     {@code THTTLTSuat/LTSuat}; empty when the XML has none
     * @param related      {@code TTHDLQuan} (adjustment / replacement), null otherwise
     * @param listNo       {@code SBKe} — the invoice comes with a separate list
     * @param nonTaxable   {@code TGTKCThue}; {@code other} = {@code TGTKhac}
     */
    public record Inv(long id, String direction, String date, String templateNo, String symbol, String number,
                      String partnerMst, String partnerName, int tthai, boolean cashRegister, String currency,
                      BigDecimal xmlRate, BigDecimal preTax, BigDecimal tax, BigDecimal total, BigDecimal totalXml,
                      boolean hasXml, List<Line> lines, List<RateSum> rateSums, List<Fee> fees, Related related,
                      String listNo, BigDecimal nonTaxable, BigDecimal other) {

        public boolean purchase() {
            return !SALES.equals(direction);
        }
    }

    /** One {@code HHDVu} line. {@code kind} = {@code TChat}: 1 goods/service, 2 promotion, 3 discount, 4 note. */
    public record Line(int seq, Integer kind, String code, String name, String unit, BigDecimal qty, BigDecimal price,
                       BigDecimal amount, String rate, BigDecimal tax) {
    }

    public record RateSum(String rate, BigDecimal base, BigDecimal tax) {
    }

    public record Fee(String name, BigDecimal amount) {
    }

    /** {@code TTHDLQuan}: kind 1 = replaces, 2 = adjusts the original identified by template / symbol / number. */
    public record Related(int kind, String templateNo, String symbol, String number) {
    }

    /**
     * Posting rule (§3.9c). Empty condition = any. {@code lineKind} goods / service / discount (empty = any line except
     * discounts); {@code match} contains / starts / equals; {@code vatRate} as {@link VatReconciler#rateKey}.
     * {@code validFrom} / {@code validTo}: ISO dates of the validity period judged on the invoice issue date
     * (UI Spec v1.4 §3.25); null = unbounded on that side.
     */
    public record Rule(long id, String direction, String partnerMst, String partnerName, String keyword, String match,
                       String lineKind, String vatRate, String main, String counter, String vatAcc, boolean enabled,
                       String src, int order, String createdAt, String validFrom, String validTo) {

        /** A rule valid for all time. */
        public Rule(long id, String direction, String partnerMst, String partnerName, String keyword, String match,
                    String lineKind, String vatRate, String main, String counter, String vatAcc, boolean enabled,
                    String src, int order, String createdAt) {
            this(id, direction, partnerMst, partnerName, keyword, match, lineKind, vatRate, main, counter, vatAcc,
                    enabled, src, order, createdAt, null, null);
        }

        /** Whether the rule is valid on {@code isoDate} (null date = no date to judge → valid). */
        public boolean validOn(String isoDate) {
            if (isoDate == null || isoDate.isBlank()) return true;
            String d = isoDate.length() > 10 ? isoDate.substring(0, 10) : isoDate;
            if (validFrom != null && !validFrom.isBlank() && d.compareTo(validFrom) < 0) return false;
            return validTo == null || validTo.isBlank() || d.compareTo(validTo) <= 0;
        }

        public Rule withValidity(String from, String to) {
            return new Rule(id, direction, partnerMst, partnerName, keyword, match, lineKind, vatRate, main, counter,
                    vatAcc, enabled, src, order, createdAt, from, to);
        }
    }

    /**
     * One double-entry line: {@code debit} / {@code credit} / {@code amount}. {@code mainSide} says which side holds the
     * "main" account (purchase item: debit, sales item: credit, VAT line: the VAT account side).
     *
     * @param posted false = shown only (promotion, note, zero line) — never exported
     */
    public record Entry(String id, String line, Integer seq, String name, String cls, Integer kind, String code,
                        String unit, BigDecimal qty, BigDecimal price, String rate, String debit, String credit,
                        String mainSide, BigDecimal fcy, BigDecimal amount, BigDecimal vatCalc, BigDecimal vatAlloc,
                        String vatGroup, Long ruleId, boolean fromOrig, boolean posted, String desc) {

        public Entry withAccounts(String d, String c) {
            return new Entry(id, line, seq, name, cls, kind, code, unit, qty, price, rate, d, c, mainSide, fcy, amount,
                    vatCalc, vatAlloc, vatGroup, ruleId, fromOrig, posted, desc);
        }

        public String account(String side) {
            return "debit".equals(side) ? debit : credit;
        }
    }

    /** Accounts of the original invoice's voucher an adjustment follows (§3.15). */
    public record OrigPosting(String vno, String main, String counter, String vatAcc, boolean exported) {
    }

    /** Hand-edited sides per entry id ({@code {"i1": ["debit"]}}) and hand-picked line classes. */
    public record Edits(Map<String, List<String>> sides, Map<String, String> cls) {
    }

    public static final String DRAFT = "draft";
    public static final String APPROVED = "approved";
    public static final String EXPORTED = "exported";

    /**
     * Saved voucher ({@code winv_jrnl_vchr}).
     *
     * @param rate       exchange rate used (null = missing for a foreign currency); {@code rateEdited} = typed by the user
     * @param vatSrc     {@link VatReconciler#SRC_XML} / {@link VatReconciler#SRC_CALC}
     * @param exportedAt ISO instant of the last export, null when never exported
     */
    public record Voucher(long invId, String direction, String vno, String status, List<Entry> entries, Edits edits,
                          String currency, BigDecimal rate, boolean rateEdited, String vatSrc, String exportedAt,
                          String exportFmt, String createdAt, String updatedAt) {

        public Voucher with(List<Entry> e, Edits ed, BigDecimal r, boolean re, String src, String st) {
            return new Voucher(invId, direction, vno, st, e, ed, currency, r, re, src, exportedAt, exportFmt, createdAt,
                    updatedAt);
        }
    }
}
