package com.kosign.wecms.domain.weinvoice.journal;

import com.kosign.wecms.domain.weinvoice.journal.JournalModel.Inv;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.Line;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.RateSum;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static com.kosign.wecms.domain.weinvoice.journal.JournalEngineTest.bd;
import static com.kosign.wecms.domain.weinvoice.journal.JournalEngineTest.inv;
import static com.kosign.wecms.domain.weinvoice.journal.JournalEngineTest.line;
import static org.assertj.core.api.Assertions.assertThat;

class VatReconcilerTest {

    @Test
    void rateKeys() {
        assertThat(VatReconciler.rateKey("10%")).isEqualTo("10%");
        assertThat(VatReconciler.rateKey("KCT")).isEqualTo("KCT");
        assertThat(VatReconciler.rateKey("KKKNT")).isEqualTo("KKKNT");
        assertThat(VatReconciler.rateKey("KHAC:5.26%")).isEqualTo("5.26%");
        assertThat(VatReconciler.rateKey(null)).isEmpty();
    }

    @Test
    void xmlLineTaxUsedWhenCompleteAndConsistent() {
        Inv i = inv("purchase", List.of(line(1, 1, "A", "333", "10%", "34"), line(2, 1, "B", "333", "10%", "33")),
                "666", "67", null, null, "VND", null, null);
        var r = VatReconciler.check(i, "xml");
        assertThat(r.status()).isEqualTo(VatReconciler.MATCH);
        assertThat(r.allocBySeq().get(1)).isEqualByComparingTo("34");
        assertThat(r.rates().get(0).fromLines()).isTrue();
    }

    @Test
    void roundingDifferenceAllocatedByLargestRemainder() {
        // calc: 33.3 → 33, 33.3 → 33, 33.4 → 33 = 99; XML says 100 → +1 to the largest remainder (line 3)
        Inv i = inv("purchase", List.of(line(1, 1, "A", "333", "10%", null), line(2, 1, "B", "333", "10%", null),
                line(3, 1, "C", "334", "10%", null)), "1000", "100", null, null, "VND", null, null);
        var r = VatReconciler.check(i, "xml");
        assertThat(r.status()).isEqualTo(VatReconciler.ROUND);
        assertThat(r.allocBySeq().get(3)).isEqualByComparingTo("34");
        assertThat(r.totals().taxUsed()).isEqualByComparingTo("100");
    }

    @Test
    void abnormalDifferenceFollowsChosenSource() {
        Inv i = inv("purchase", List.of(line(1, 1, "A", "1000", "10%", null), line(2, 1, "B", "500", "10%", null)),
                "1500", "200", null, null, "VND", null, null);
        var xml = VatReconciler.check(i, "xml");
        assertThat(xml.status()).isEqualTo(VatReconciler.ABNORMAL);
        assertThat(xml.allocBySeq().get(1)).isEqualByComparingTo("150");
        assertThat(xml.totals().taxUsed()).isEqualByComparingTo("200");
        var calc = VatReconciler.check(i, "calc");
        assertThat(calc.totals().taxUsed()).isEqualByComparingTo("150");
        assertThat(calc.totals().okTax()).isFalse();
    }

    @Test
    void perRateTargetsFromLtsuat() {
        Inv i = inv("purchase", List.of(line(1, 1, "A", "1000", "10%", null), line(2, 1, "B", "1000", "8%", null),
                line(3, 1, "C", "500", "KCT", null)), "2500", "180",
                List.of(new RateSum("10%", bd("1000"), bd("100")), new RateSum("8%", bd("1000"), bd("80"))), null,
                "VND", null, null);
        var r = VatReconciler.check(i, "xml");
        assertThat(r.basis()).isEqualTo("ltsuat");
        assertThat(r.status()).isEqualTo(VatReconciler.MATCH);
        assertThat(r.allocBySeq().get(3)).isEqualByComparingTo("0");
    }

    @Test
    void discountReducesBaseAndForeignCurrencyRoundsToCents() {
        Inv i = inv("purchase", List.of(line(1, 1, "A", "100.10", "10%", null), line(2, 3, "CK", "10.10", "10%", null)),
                "90.00", "9.00", null, null, "USD", BigDecimal.ONE, null);
        var r = VatReconciler.check(i, "xml");
        assertThat(r.unit()).isEqualByComparingTo("0.01");
        assertThat(r.allocBySeq().get(2)).isEqualByComparingTo("-1.01");
        assertThat(r.totals().taxUsed()).isEqualByComparingTo("9.00");
    }

    @Test
    void totalPaymentMismatchFlagged() {
        Inv base = inv("purchase", List.of(line(1, 1, "A", "1000", "10%", null)), "1000", "100", null, null, "VND",
                null, null);
        Inv bad = new Inv(base.id(), base.direction(), base.date(), base.templateNo(), base.symbol(), base.number(),
                base.partnerMst(), base.partnerName(), 1, false, "VND", null, base.preTax(), base.tax(), base.total(),
                bd("1200"), true, base.lines(), List.of(), List.of(), null, null, null, null);
        assertThat(VatReconciler.check(bad, "xml").totals().okTotal()).isFalse();
        assertThat(VatReconciler.check(base, "xml").totals().okTotal()).isTrue();
    }

    @Test
    void qtyTimesPriceMismatchWarns() {
        Line l = new Line(1, 1, null, "A", "cái", bd("3"), bd("100"), bd("310"), "10%", null);
        Inv i = inv("purchase", List.of(l), "310", "31", null, null, "VND", null, null);
        assertThat(VatReconciler.check(i, "xml").lines().get(0).qtyWarn()).isTrue();
    }

    @Test
    void taxPctIsXmlBaseTimesRateAndFlagsSelfInconsistentXml() {
        // J5: LTSuat 10% base 1000, tax 120 -> base x rate = 100 (screen shows the warning), KCT has no taxPct
        Inv i = inv("purchase", List.of(line(1, 1, "A", "1000", "10%", "120"), line(2, 1, "B", "50", "KCT", null)),
                "1050", "120", List.of(new RateSum("10%", bd("1000"), bd("120")), new RateSum("KCT", bd("50"), null)),
                null, "VND", null, null);
        var r = VatReconciler.check(i, "xml");
        var ten = r.rates().stream().filter(x -> "10%".equals(x.rate())).findFirst().orElseThrow();
        assertThat(ten.taxPct()).isEqualByComparingTo("100");
        assertThat(ten.taxXml()).isEqualByComparingTo("120");
        var kct = r.rates().stream().filter(x -> "KCT".equals(x.rate())).findFirst().orElseThrow();
        assertThat(kct.taxPct()).isNull();
    }

    @Test
    void okSumComparesPerRateTotalsWithInvoiceTotals() {
        List<RateSum> sums = List.of(new RateSum("10%", bd("1000"), bd("100")), new RateSum("8%", bd("1000"), bd("80")));
        List<JournalModel.Line> lines = List.of(line(1, 1, "A", "1000", "10%", "100"), line(2, 1, "B", "1000", "8%", "80"));
        assertThat(VatReconciler.check(inv("purchase", lines, "2000", "180", sums, null, "VND", null, null), "xml")
                .totals().okSum()).isTrue();
        // J4: sum of LTSuat tax 180 != TgTThue 190 -> false
        assertThat(VatReconciler.check(inv("purchase", lines, "2000", "190", sums, null, "VND", null, null), "xml")
                .totals().okSum()).isFalse();
        // no LTSuat -> null (screen shows a dash)
        assertThat(VatReconciler.check(inv("purchase", lines, "2000", "180", null, null, "VND", null, null), "xml")
                .totals().okSum()).isNull();
    }
}
