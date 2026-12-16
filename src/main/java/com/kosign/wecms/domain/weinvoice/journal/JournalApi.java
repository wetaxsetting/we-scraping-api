package com.kosign.wecms.domain.weinvoice.journal;

import com.kosign.wecms.domain.weinvoice.journal.JournalModel.Entry;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * Request / response shapes of {@code /api/v1/weinvoice/companies/{mst}/journal*} (UI Spec v1.2 §3.9, §3.13–3.15).
 * Wire names are the snake_case of the components (global Jackson strategy). Record:
 * docs/features/addon-service/weinvoice/weinvoice-auto-journal-v1-2-2026-12-02.md.
 */
public final class JournalApi {

    private JournalApi() {
    }

    /** Period [from, to] (ISO dates); cash-register invoices are left out unless {@code includeCashRegister}. */
    public record PeriodRequest(String from, String to, Boolean includeCashRegister) {
    }

    /** {@code mode}: new · unedited · selected ({@code invIds}). */
    public record ReprocessRequest(String from, String to, Boolean includeCashRegister, String mode, List<Long> invIds) {
    }

    /** {@code account} blank = drop the hand edit and go back to the proposal. */
    public record EditSideRequest(String side, String account) {
    }

    public record ClassRequest(String cls) {
    }

    public record Target(long invId, List<String> entryIds) {
    }

    /** {@code side}: main · counter · vat. */
    public record BulkAccountRequest(List<Target> targets, String side, String account) {
    }

    /** {@code rate} null = back to the invoice's exchange rate. */
    public record RateRequest(BigDecimal rate) {
    }

    public record VatSrcRequest(String src) {
    }

    /** {@code status}: draft · approved. */
    public record StatusRequest(List<Long> invIds, String status) {
    }

    /** {@code format}: listing · general · fast · misa. Listing never marks vouchers exported. */
    public record ExportRequest(String from, String to, String format, List<Long> invIds) {
    }

    public record Count(int count) {
    }

    /**
     * {@code id} null / 0 = new rule (placed by specificity: partner + keyword first). {@code validFrom} / {@code validTo}
     * ISO dates (blank = unbounded, UI Spec v1.4 §3.25). {@code applyFrom} (only with an id): "Áp dụng từ ngày X" — the
     * stored rule ends X − 1 and a new rule with this content starts X, right under it; blank = edit in place.
     */
    public record RuleRequest(Long id, String direction, String partnerMst, String partnerName, String keyword,
                              String match, String lineKind, String vatRate, String main, String counter,
                              String vatAcc, Boolean enabled, String src, String validFrom, String validTo,
                              String applyFrom) {

        public RuleRequest(Long id, String direction, String partnerMst, String partnerName, String keyword,
                           String match, String lineKind, String vatRate, String main, String counter, String vatAcc,
                           Boolean enabled, String src) {
            this(id, direction, partnerMst, partnerName, keyword, match, lineKind, vatRate, main, counter, vatAcc,
                    enabled, src, null, null, null);
        }
    }

    public record EnabledRequest(Boolean enabled) {
    }

    public record MoveRequest(Integer delta) {
    }

    /**
     * One rule + how many item lines of the period it posted ({@code hits}, filled by the view). {@code validFrom} /
     * {@code validTo} ISO dates or null; {@code used} = some saved voucher was posted by it (editing it asks "apply
     * from …", UI Spec v1.4 §3.25).
     */
    public record RuleView(long id, String direction, String partnerMst, String partnerName, String keyword,
                           String match, String lineKind, String vatRate, String main, String counter, String vatAcc,
                           boolean enabled, String src, int hits, int specificity, String createdAt, String validFrom,
                           String validTo, boolean used) {
    }

    public record Skipped(int cancelled, int replaced, int cashRegister) {
    }

    /**
     * Warnings of one voucher.
     *
     * @param outdated        not exported and the unedited cells differ from what current rules / defaults propose
     * @param srcChanged      the invoice was cancelled / replaced after the voucher was made — never exported
     * @param noRate          foreign currency without an exchange rate — VND is 0, never exported
     * @param totalBad        TgTTTBSo ≠ pre-tax + VAT + fees − reductions
     * @param origExported    replacement invoice whose original voucher was already exported (§3.15)
     * @param invalidAccounts posted accounts that are not active leaf accounts of the chart
     */
    public record Flags(boolean outdated, boolean srcChanged, boolean noRate, boolean totalBad, boolean origExported,
                        List<String> invalidAccounts) {
    }

    /** Original invoice of a replacement ({@code replace}) / adjustment ({@code adjust}), when it is in the engine. */
    public record RelatedView(String kind, String symbol, String number, Long invId, String vno, String status) {
    }

    /**
     * One saved voucher with its invoice head, flags and VAT reconciliation. {@code listNo} = the invoice comes with a
     * separate list (bảng kê); {@code nonTaxable} / {@code other} = TGTKCThue / TGTKhac amounts the posting leaves out.
     */
    public record VoucherView(long invId, String direction, String date, String templateNo, String symbol,
                              String number, String partnerMst, String partnerName, int tthai, boolean cashRegister,
                              boolean hasXml, String vno, String status, String currency, BigDecimal rate,
                              BigDecimal xmlRate, boolean rateEdited, String vatSrc, BigDecimal preTax, BigDecimal tax,
                              BigDecimal total, List<Entry> entries, Map<String, List<String>> edited,
                              Map<String, String> cls, int byRule, VatReconciler.Result vat, Flags flags,
                              RelatedView related, String exportedAt, String exportFmt, String updatedAt,
                              String listNo, BigDecimal nonTaxable, BigDecimal other) {
    }

    /**
     * Saved vouchers of the period (both directions).
     *
     * @param created vouchers proposed and saved as Nháp by this call
     */
    public record JournalView(String from, String to, int invoices, Skipped skipped, int created, int byRule,
                              int editedSides, List<VoucherView> vouchers, List<RuleView> rules) {
    }
}
