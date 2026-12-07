package com.kosign.wecms.domain.weinvoice.service;

import com.kosign.wecms.domain.weinvoice.repository.InvoiceDetailRepository.ItemRow;
import com.kosign.wecms.domain.weinvoice.repository.PackRepository.PackRow;
import com.kosign.wecms.domain.weinvoice.repository.PackRepository.RenderExtra;
import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Server-rendered "bản thể hiện" (UI Spec v1.2 C3) matches the web copy ({@code InvoiceSheet} / {@code exporter.ts}):
 * yellow "Thay thế / Điều chỉnh cho …" line, fee table, fee + trade-discount totals, unit price up to 6 decimals.
 */
class RenderedInvoicePdfTest {

    private static final List<ItemRow> ITEMS = List.of(new ItemRow(1, 1, null, "Dịch vụ vận chuyển", "chuyến",
            new BigDecimal("2.5"), new BigDecimal("12345.678901"), null, null, new BigDecimal("30864"), "8%", null, null));

    @Test
    void replacement_showsRelatedLine_feeTable_feeAndDiscountTotals_andSixDecimalPrice() throws Exception {
        RenderExtra extra = new RenderExtra(
                List.of(new RenderExtra.Fee("Phí bảo hiểm", new BigDecimal("15000")),
                        new RenderExtra.Fee("Phí cầu đường", new BigDecimal("5000"))),
                new BigDecimal("20000"), new BigDecimal("3000"),
                new RenderExtra.Related("replaces", "1", "C26TAA", "123", "2026-09-05", "Sai đơn giá"));

        String text = text(RenderedInvoicePdf.render(row(2), ITEMS, extra));

        assertThat(text).contains("Thay thế cho hoá đơn Mẫu số 1 Ký hiệu C26TAA Số 123 ngày 05/09/2026 — Sai đơn giá");
        assertThat(text).contains("Tên loại phí", "Tiền phí", "Phí bảo hiểm", "15.000", "Phí cầu đường", "5.000");
        assertThat(text).contains("Tổng tiền phí:", "20.000");
        assertThat(text).contains("Tổng tiền chiết khấu thương mại:", "3.000");
        assertThat(text).contains("12.345,678901");
    }

    @Test
    void adjustment_saysDieuChinhCho() throws Exception {
        RenderExtra extra = new RenderExtra(List.of(), null, null,
                new RenderExtra.Related("adjusts", "1", "C26TBB", "7", null, null));

        String text = text(RenderedInvoicePdf.render(row(3), List.of(), extra));

        assertThat(text).contains("Điều chỉnh cho hoá đơn Mẫu số 1 Ký hiệu C26TBB Số 7");
        assertThat(text).doesNotContain("Thay thế cho", "Tên loại phí", "Tổng tiền phí", "chiết khấu thương mại");
    }

    @Test
    void plainInvoice_hasNoExtras() throws Exception {
        String text = text(RenderedInvoicePdf.render(row(1), ITEMS, RenderExtra.NONE));

        assertThat(text).doesNotContain("Thay thế cho", "Điều chỉnh cho", "Tên loại phí", "Tổng tiền phí",
                "chiết khấu thương mại");
        assertThat(text).contains("Tổng tiền thanh toán:");
        assertThat(RenderedInvoicePdf.render(row(1), ITEMS, null)).isNotEmpty();
    }

    @Test
    void relatedLine_matchesWebCopyText() {
        assertThat(RenderedInvoicePdf.relatedLine(new RenderExtra.Related("replaces", "1", "C26TAA", "00123",
                "2026-09-05T00:00:00", null))).isEqualTo("Thay thế cho hoá đơn Mẫu số 1 Ký hiệu C26TAA Số 00123 ngày 05/09/2026");
        assertThat(RenderedInvoicePdf.relatedLine(new RenderExtra.Related("adjusts", null, "C26TAA", "5", null, "Giảm giá")))
                .isEqualTo("Điều chỉnh cho hoá đơn Ký hiệu C26TAA Số 5 — Giảm giá");
        assertThat(RenderedInvoicePdf.relatedLine(null)).isNull();
    }

    private static String text(byte[] pdf) throws Exception {
        PdfReader reader = new PdfReader(pdf);
        StringBuilder s = new StringBuilder();
        PdfTextExtractor ex = new PdfTextExtractor(reader);
        for (int p = 1; p <= reader.getNumberOfPages(); p++) s.append(ex.getTextFromPage(p)).append('\n');
        return s.toString();
    }

    private static PackRow row(long id) {
        return new PackRow(id, "mua", "mua", "2026-10-01", 1, "C26TCC", id, "0300000001", "Công ty A", "Hà Nội",
                "0101234567", "Công ty Mua", "TP HCM", new BigDecimal("30864"), new BigDecimal("2469"),
                new BigDecimal("50333"), 2, "M1", "VND", null, null, null, null, null, null, null, null, null, null,
                null, null, null, null);
    }
}
