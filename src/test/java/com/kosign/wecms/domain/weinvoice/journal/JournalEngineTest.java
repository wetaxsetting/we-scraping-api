package com.kosign.wecms.domain.weinvoice.journal;

import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.PostingDefaults;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.Edits;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.Entry;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.Fee;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.Inv;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.Line;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.OrigPosting;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.RateSum;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.Related;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.Rule;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.Voucher;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class JournalEngineTest {

    static final PostingDefaults D = new PostingDefaults("6427", "156", "1331", "3311", "1311", "5111", "5113", "5211",
            "33311", "3388");

    static BigDecimal bd(String s) {
        return new BigDecimal(s);
    }

    static Line line(int seq, Integer kind, String name, String amount, String rate, String tax) {
        return new Line(seq, kind, null, name, null, null, null, amount == null ? null : bd(amount), rate,
                tax == null ? null : bd(tax));
    }

    static Inv inv(String dir, List<Line> lines, String preTax, String tax, List<RateSum> sums, List<Fee> fees,
                   String currency, BigDecimal rate, Related related) {
        BigDecimal p = preTax == null ? null : bd(preTax);
        BigDecimal t = tax == null ? null : bd(tax);
        BigDecimal f = BigDecimal.ZERO;
        if (fees != null) for (Fee x : fees) f = f.add(x.amount());
        BigDecimal total = p == null || t == null ? null : p.add(t).add(f);
        return new Inv(1, dir, "2026-10-01", "1", "C26TAA", "000123", "0101234567", "Công ty A", 1, false, currency,
                rate, p, t, total, total, !lines.isEmpty(), lines, sums == null ? List.of() : sums,
                fees == null ? List.of() : fees, related, null, null, null);
    }

    static Rule rule(long id, String dir, String partner, String kw, String match, String kind, String rate, String main,
                     String counter, String vatAcc) {
        return new Rule(id, dir, partner, null, kw, match, kind, rate, main, counter, vatAcc, true, "manual", 0, null);
    }

    static Entry byId(List<Entry> es, String id) {
        return es.stream().filter(e -> e.id().equals(id)).findFirst().orElseThrow();
    }

    @Test
    void voucherNumberDropsLeadingZerosAndStaysWithinTwentyChars() {
        Inv i = inv("purchase", List.of(), "100", "10", null, null, "VND", null, null);
        assertThat(JournalEngine.voucherNo(i)).isEqualTo("MV1C26TAA-123");
        Inv s = inv("sales", List.of(), "100", "10", null, null, "VND", null, null);
        assertThat(JournalEngine.voucherNo(s)).startsWith("BR");
        Inv longNo = new Inv(1, "purchase", null, "1", "C26TAA", "00012345678901", null, null, 1, false, "VND", null,
                null, null, null, null, false, List.of(), List.of(), List.of(), null, null, null, null);
        assertThat(JournalEngine.voucherNo(longNo)).hasSizeLessThanOrEqualTo(20).startsWith("MV").endsWith("12345678901");
    }

    /** Regression (audit M1): a split MISA voucher of an 8-digit invoice used to become "V1C26TCP-12345678-NK". */
    @Test
    void misaSplitVoucherNumberKeepsPrefixNumberAndSuffix() {
        Inv i = new Inv(1, "purchase", null, "1", "C26TCP", "12345678", null, null, 1, false, "VND", null,
                null, null, null, null, false, List.of(), List.of(), List.of(), null, null, null, null);
        Voucher v = new Voucher(1, "purchase", JournalEngine.voucherNo(i), "approved", List.of(), null,
                "VND", null, false, "xml", null, null, null, null);
        assertThat(v.vno()).isEqualTo("MV1C26TCP-12345678");
        JournalWorkbook.Doc d = new JournalWorkbook.Doc(i, v, null);

        assertThat(JournalWorkbook.voucherNo(d, "-NK")).isEqualTo("MVC26TCP-12345678-NK");
        assertThat(JournalWorkbook.voucherNo(d, "")).isEqualTo("MV1C26TCP-12345678");

        Inv shortNo = new Inv(1, "sales", null, "1", "C26TCP", "0001234", null, null, 1, false, "VND", null,
                null, null, null, null, false, List.of(), List.of(), List.of(), null, null, null, null);
        Voucher sv = new Voucher(1, "sales", JournalEngine.voucherNo(shortNo), "approved", List.of(), null,
                "VND", null, false, "xml", null, null, null, null);
        // fits → saved number + suffix, unchanged
        assertThat(JournalWorkbook.voucherNo(new JournalWorkbook.Doc(shortNo, sv, null), "-DV")).isEqualTo("BR1C26TCP-1234-DV");

        Inv huge = new Inv(1, "purchase", null, "1", "C26TCP", "123456789012", null, null, 1, false, "VND", null,
                null, null, null, null, false, List.of(), List.of(), List.of(), null, null, null, null);
        assertThat(JournalEngine.voucherNo(huge, "-HH")).hasSize(20).startsWith("MV").endsWith("123456789012-HH");
    }

    @Test
    void lineClassGuessesServicesFromFoldedName() {
        assertThat(JournalEngine.lineClass("Cước dịch vụ Internet tháng 10")).isEqualTo("service");
        assertThat(JournalEngine.lineClass("Tiền điện kỳ 1")).isEqualTo("service");
        assertThat(JournalEngine.lineClass("Giấy A4 Double A")).isEqualTo("goods");
        assertThat(JournalEngine.fold("Đường  Phố")).isEqualTo("duong pho");
    }

    @Test
    void purchaseLinesUseDefaultsAndVatIsGroupedPerRate() {
        Inv i = inv("purchase", List.of(
                line(1, 1, "Giấy A4", "1000000", "10%", "100000"),
                line(2, 1, "Phí vận chuyển", "200000", "10%", "20000"),
                line(3, 1, "Bút bi", "100000", "8%", "8000")), "1300000", "128000", null, null, "VND", null, null);
        var p = JournalEngine.propose(i, List.of(), D, null, null, "xml", null, null, null);
        Entry i1 = byId(p.entries(), "i1");
        assertThat(i1.debit()).isEqualTo("156");
        assertThat(i1.credit()).isEqualTo("3311");
        assertThat(byId(p.entries(), "i2").debit()).isEqualTo("6427");
        Entry v10 = byId(p.entries(), "v:10%:0");
        assertThat(v10.debit()).isEqualTo("1331");
        assertThat(v10.credit()).isEqualTo("3311");
        assertThat(v10.amount()).isEqualByComparingTo("120000");
        assertThat(byId(p.entries(), "v:8%:0").amount()).isEqualByComparingTo("8000");
        assertThat(i1.vatGroup()).isEqualTo("v:10%:0");
        assertThat(p.vat().status()).isEqualTo("match");
    }

    @Test
    void salesPostsRevenueOnCreditAndDiscountToSalesDiscount() {
        Inv i = inv("sales", List.of(
                line(1, 1, "Phần mềm kế toán", "1000000", "10%", null),
                line(2, 3, "Chiết khấu thương mại", "100000", "10%", null)), "900000", "90000", null, null, "VND",
                null, null);
        var p = JournalEngine.propose(i, List.of(), D, null, null, "xml", null, null, null);
        Entry i1 = byId(p.entries(), "i1");
        assertThat(i1.debit()).isEqualTo("1311");
        assertThat(i1.credit()).isEqualTo("5113");
        Entry disc = byId(p.entries(), "i2");
        assertThat(disc.debit()).isEqualTo("5211");
        assertThat(disc.credit()).isEqualTo("1311");
        assertThat(disc.amount()).isEqualByComparingTo("100000");
        Entry vat = byId(p.entries(), "v:10%:0");
        assertThat(vat.debit()).isEqualTo("1311");
        assertThat(vat.credit()).isEqualTo("33311");
        assertThat(vat.amount()).isEqualByComparingTo("90000");
    }

    @Test
    void purchaseDiscountFollowsHandEditedLineAbove() {
        Inv i = inv("purchase", List.of(
                line(1, 1, "Máy in", "1000000", "10%", null),
                line(2, 3, "Chiết khấu", "100000", "10%", null)), "900000", "90000", null, null, "VND", null, null);
        var first = JournalEngine.propose(i, List.of(), D, null, null, "xml", null, null, null);
        assertThat(byId(first.entries(), "i2").amount()).isEqualByComparingTo("-100000");
        assertThat(byId(first.entries(), "i2").debit()).isEqualTo("156");
        List<Entry> stored = new ArrayList<>();
        for (Entry e : first.entries()) stored.add(e.id().equals("i1") ? e.withAccounts("2113", e.credit()) : e);
        var again = JournalEngine.propose(i, List.of(), D, null, null, "xml", null, stored,
                new Edits(Map.of("i1", List.of("debit")), Map.of()));
        assertThat(byId(again.entries(), "i1").debit()).isEqualTo("2113");
        assertThat(byId(again.entries(), "i2").debit()).isEqualTo("2113");
    }

    @Test
    void promotionNoteAndZeroLinesAreShownButNotPosted() {
        Inv i = inv("purchase", List.of(
                line(1, 1, "Bia", "500000", "10%", null),
                line(2, 2, "Hàng khuyến mại", "0", "10%", null),
                line(3, 4, "Ghi chú", null, null, null)), "500000", "50000", null, null, "VND", null, null);
        var p = JournalEngine.propose(i, List.of(), D, null, null, "xml", null, null, null);
        assertThat(byId(p.entries(), "i2").posted()).isFalse();
        assertThat(byId(p.entries(), "i3").posted()).isFalse();
        assertThat(byId(p.entries(), "i1").posted()).isTrue();
    }

    @Test
    void firstMatchingRuleWinsAndKeywordMatchesItemCode() {
        Rule partnerKw = rule(1, "purchase", "0101234567", "may tinh", "contains", null, null, "2111", "3311", "1332");
        Rule kwOnly = rule(2, "purchase", null, "may tinh;laptop", "contains", null, null, "1531", null, null);
        Inv i = inv("purchase", List.of(line(1, 1, "Máy tính Dell", "20000000", "10%", null)), "20000000", "2000000",
                null, null, "VND", null, null);
        var p = JournalEngine.propose(i, List.of(partnerKw, kwOnly), D, null, null, "xml", null, null, null);
        Entry e = byId(p.entries(), "i1");
        assertThat(e.debit()).isEqualTo("2111");
        assertThat(e.ruleId()).isEqualTo(1L);
        assertThat(byId(p.entries(), "v:10%:0").debit()).isEqualTo("1332");
        assertThat(p.byRule()).isEqualTo(1);

        Line coded = new Line(1, 1, "LAPTOP-01", "Thiết bị", null, null, null, bd("100"), "10%", null);
        assertThat(JournalEngine.matches(kwOnly, i, coded, "goods")).isTrue();
        Line discount = line(2, 3, "Laptop chiết khấu", "10", "10%", null);
        assertThat(JournalEngine.matches(kwOnly, i, discount, "goods")).isFalse();
    }

    @Test
    void specificityOrdersNewRules() {
        List<Rule> ordered = List.of(
                rule(1, "purchase", "0101", "a", null, null, null, "1", "2", null),
                rule(2, "purchase", null, "b", null, null, null, "1", "2", null),
                rule(3, "purchase", "0102", null, null, null, null, "1", "2", null),
                rule(4, "purchase", null, null, null, null, null, "1", "2", null));
        assertThat(JournalEngine.insertAt(ordered, rule(9, "purchase", null, "c", null, null, null, "1", "2", null)))
                .isEqualTo(2);
        assertThat(JournalEngine.insertAt(ordered, rule(9, "purchase", "0103", "c", null, null, null, "1", "2", null)))
                .isEqualTo(1);
    }

    @Test
    void invoiceWithoutLinesGetsOnePairAndVat() {
        Inv i = inv("purchase", List.of(), "1000000", "100000", null, null, "VND", null, null);
        i = new Inv(i.id(), i.direction(), i.date(), i.templateNo(), i.symbol(), i.number(), i.partnerMst(),
                "Tổng công ty Viễn thông", 1, false, "VND", null, i.preTax(), i.tax(), i.total(), i.totalXml(), false,
                List.of(), List.of(), List.of(), null, null, null, null);
        var p = JournalEngine.propose(i, List.of(), D, null, null, "xml", null, null, null);
        Entry m = byId(p.entries(), "m");
        assertThat(m.debit()).isEqualTo("6427");
        assertThat(m.amount()).isEqualByComparingTo("1000000");
        Entry vat = p.entries().stream().filter(e -> "vat".equals(e.line())).findFirst().orElseThrow();
        assertThat(vat.amount()).isEqualByComparingTo("100000");
    }

    @Test
    void feesPostWithoutVat() {
        Inv i = inv("purchase", List.of(line(1, 1, "Vé máy bay", "1000000", "8%", null)), "1000000", "80000", null,
                List.of(new Fee("Phí sân bay", bd("50000"))), "VND", null, null);
        var p = JournalEngine.propose(i, List.of(), D, null, null, "xml", null, null, null);
        Entry f = byId(p.entries(), "f1");
        assertThat(f.debit()).isEqualTo("6427");
        assertThat(f.credit()).isEqualTo("3311");
        assertThat(f.vatGroup()).isNull();
        assertThat(p.vat().totals().okTotal()).isTrue();

        Inv s = inv("sales", List.of(line(1, 1, "Hàng", "1000000", "10%", null)), "1000000", "100000", null,
                List.of(new Fee("Phí", bd("20000"))), "VND", null, null);
        Entry sf = byId(JournalEngine.propose(s, List.of(), D, null, null, "xml", null, null, null).entries(), "f1");
        assertThat(sf.debit()).isEqualTo("1311");
        assertThat(sf.credit()).isEqualTo("3388");
    }

    @Test
    void foreignCurrencyConvertsAtRateAndMissingRateGivesZero() {
        Inv i = inv("purchase", List.of(line(1, 1, "Software", "100.50", "10%", null)), "100.50", "10.05", null, null,
                "USD", bd("25000"), null);
        var p = JournalEngine.propose(i, List.of(), D, bd("25000"), null, "xml", null, null, null);
        assertThat(byId(p.entries(), "i1").amount()).isEqualByComparingTo("2512500");
        assertThat(byId(p.entries(), "i1").fcy()).isEqualByComparingTo("100.50");
        var none = JournalEngine.propose(i, List.of(), D, null, null, "xml", null, null, null);
        assertThat(byId(none.entries(), "i1").amount()).isEqualByComparingTo("0");
    }

    @Test
    void adjustmentTakesAccountsFromOriginalVoucher() {
        Inv i = inv("purchase", List.of(line(1, 1, "Giấy", "-100000", "10%", null)), "-100000", "-10000", null, null,
                "VND", null, new Related(2, "1", "C26TAA", "99"));
        var p = JournalEngine.propose(i, List.of(), D, null, null, "xml",
                new OrigPosting("MV1C26TAA-99", "1521", "3312", null, false), null, null);
        Entry e = byId(p.entries(), "i1");
        assertThat(e.debit()).isEqualTo("1521");
        assertThat(e.credit()).isEqualTo("3312");
        assertThat(e.fromOrig()).isTrue();
        assertThat(e.amount()).isEqualByComparingTo("-100000");
    }

    @Test
    void lineClassOverrideAndDiffers() {
        Inv i = inv("purchase", List.of(line(1, 1, "Giấy", "100", "10%", null)), "100", "10", null, null, "VND",
                null, null);
        var a = JournalEngine.propose(i, List.of(), D, null, null, "xml", null, null, null);
        var b = JournalEngine.propose(i, List.of(), D, null, Map.of("i1", "service"), "xml", null, null, null);
        assertThat(byId(b.entries(), "i1").debit()).isEqualTo("6427");
        assertThat(JournalEngine.differs(a.entries(), b.entries())).isTrue();
        assertThat(JournalEngine.differs(a.entries(), a.entries())).isFalse();
    }
}
