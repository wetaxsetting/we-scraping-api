package com.kosign.wecms.domain.weinvoice.service;

import com.kosign.wecms.domain.weinvoice.dto.InvoiceDetail;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel;
import com.kosign.wecms.domain.weinvoice.journal.VatReconciler;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Items popup line tax = the §3.14 reconciled tax (UI Spec v1.2 B8, prototype ItemsTable) — 2026-12-02. */
class InvoiceDetailItemsReconcileTest {

    private static BigDecimal bd(String s) {
        return new BigDecimal(s);
    }

    private static InvoiceDetail.Item item(int no, Integer kind, String amount, String rate, String tax) {
        return new InvoiceDetail.Item(no, kind, null, "X" + no, "cái", BigDecimal.ONE, bd(amount), null, bd(amount),
                null, rate, tax == null ? null : bd(tax), tax == null ? null : bd(tax), bd("5"));
    }

    @Test
    void lineTaxIsReconciledAllocationAndZeroForUntaxedLines() {
        // 333 / 333 / 334 at 10%, XML total tax 100, line taxes 33 / 33 / 33 -> line 3 gets 34; KCT and a note get 0
        List<JournalModel.Line> lines = List.of(
                new JournalModel.Line(1, 1, null, "A", null, null, null, bd("333"), "10%", bd("33")),
                new JournalModel.Line(2, 1, null, "B", null, null, null, bd("333"), "10%", bd("33")),
                new JournalModel.Line(3, 1, null, "C", null, null, null, bd("334"), "10%", bd("33")),
                new JournalModel.Line(4, 1, null, "D", null, null, null, bd("50"), "KCT", null),
                new JournalModel.Line(5, 4, null, "note", null, null, null, null, null, null));
        JournalModel.Inv inv = new JournalModel.Inv(1, "purchase", "2026-10-01", "1", "C26TAA", "1", "0101234567", "A", 1,
                false, "VND", null, bd("1050"), bd("100"), bd("1150"), bd("1150"), true, lines, List.of(), List.of(), null,
                null, null, null);
        VatReconciler.Result vat = VatReconciler.check(inv, VatReconciler.SRC_XML);

        List<InvoiceDetail.Item> out = InvoiceQueryService.reconciled(List.of(
                item(1, 1, "333", "10%", "33"), item(2, 1, "333", "10%", "33"), item(3, 1, "334", "10%", "33"),
                item(4, 1, "50", "KCT", "7"), item(5, 4, "0", null, null)), vat);

        assertThat(out.get(2).taxAmount()).isEqualByComparingTo("34");
        assertThat(out.get(2).taxXml()).isEqualByComparingTo("33");
        assertThat(out.get(0).taxAmount()).isEqualByComparingTo("33");
        assertThat(out.get(3).taxAmount()).isEqualByComparingTo("0");
        assertThat(out.get(4).taxAmount()).isEqualByComparingTo("0");
        assertThat(out.get(0).discountRate()).isEqualByComparingTo("5");
    }

    @Test
    void withoutReconciliationTheXmlTaxIsKept() {
        List<InvoiceDetail.Item> in = List.of(item(1, 1, "100", "10%", "11"));
        assertThat(InvoiceQueryService.reconciled(in, null).get(0).taxAmount()).isEqualByComparingTo("11");
    }
}
