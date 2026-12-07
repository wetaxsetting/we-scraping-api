package com.kosign.wecms.domain.weinvoice.service;

import com.kosign.wecms.domain.weinvoice.dto.InvoiceRow;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel;
import com.kosign.wecms.domain.weinvoice.repository.InvoiceDetailRepository.ItemRow;
import com.kosign.wecms.domain.weinvoice.repository.PackRepository.CqtRow;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** UI Spec v1.1 §3.11 (Excel 3 sheets) and §3.12 (GDT original list). */
class InvoiceWorkbookTest {

    @Test
    void excel_hasSummaryAndOneDetailSheetPerDirection() throws Exception {
        List<InvoiceRow> rows = List.of(invoice("1", "purchase", "C26TAA"), invoice("2", "sales", "C26TBB"));
        Map<Long, List<ItemRow>> items = Map.of(1L, List.of(
                item(1, null, "Hàng A", "100000", "10"),
                item(2, 3, "Chiết khấu", "10000", "10")));
        try (XSSFWorkbook wb = read(InvoiceWorkbook.invoiceSheets(rows, items))) {
            assertThat(wb.getNumberOfSheets()).isEqualTo(3);
            assertThat(wb.getSheetName(0)).isEqualTo("Tổng hợp");
            assertThat(wb.getSheetName(1)).isEqualTo("Chi tiết bán ra");
            assertThat(wb.getSheetName(2)).isEqualTo("Chi tiết mua vào");

            org.apache.poi.xssf.usermodel.XSSFSheet sum = wb.getSheetAt(0);
            assertThat(sum.getRow(0).getCell(0).getStringCellValue()).startsWith("⚠️ Ghi chú");
            assertThat(sum.getMergedRegion(0).getLastColumn()).isEqualTo(24);
            assertThat(sum.getRow(1).getCell(0).getStringCellValue()).isEqualTo("STT");
            Cell date = sum.getRow(2).getCell(1);
            assertThat(DateUtil.isCellDateFormatted(date)).isTrue();
            assertThat(date.getLocalDateTimeCellValue().toLocalDate()).isEqualTo(LocalDate.of(2026, 10, 5));
            assertThat(sum.getRow(2).getCell(12).getCellStyle().getDataFormatString()).isEqualTo("#,##0");
            assertThat(sum.getRow(1).getCell(10).getStringCellValue()).isEqualTo("Loại tiền");
            assertThat(sum.getRow(1).getCell(16).getStringCellValue()).isEqualTo("Tổng quy đổi (VND)");
            assertThat(sum.getRow(1).getCell(24).getStringCellValue()).isEqualTo("Số PO");
            assertThat(sum.getRow(2).getCell(10).getStringCellValue()).isEqualTo("VND");
            assertThat(sum.getRow(2).getCell(20).getStringCellValue()).isEqualTo("(không mã)");
            assertThat(InvoiceWorkbook.SUMMARY_HEADER).noneMatch(h -> h.contains("₫"));
            assertThat(sum.getCTWorksheet().isSetAutoFilter()).isTrue();

            Sheet sales = wb.getSheetAt(1);
            assertThat(sales.getRow(1).getCell(5).getStringCellValue()).isEqualTo("MST người mua");
            assertThat(sales.getRow(2).getCell(8).getStringCellValue()).isEqualTo(InvoiceWorkbook.NO_LINES);

            Sheet purchase = wb.getSheetAt(2);
            assertThat(purchase.getRow(2).getCell(8).getStringCellValue()).isEqualTo("Hàng A");
            assertThat(purchase.getRow(2).getCell(13).getStringCellValue()).isEqualTo("10%");
            // discount line is negative
            assertThat(purchase.getRow(3).getCell(12).getNumericCellValue()).isEqualTo(-10000d);
        }
    }

    @Test
    void rateLabel_keepsSpecialRates() {
        assertThat(InvoiceWorkbook.rateLabel("8")).isEqualTo("8%");
        assertThat(InvoiceWorkbook.rateLabel("10.00%")).isEqualTo("10%");
        assertThat(InvoiceWorkbook.rateLabel("KCT")).isEqualTo("KCT");
        assertThat(InvoiceWorkbook.rateLabel("kkknt")).isEqualTo("KKKNT");
    }

    @Test
    void cqtList_monthWorkbookHasOneSheetPerListTypeInGdtLayout() throws Exception {
        String raw = "{\"nbmst\":\"0300000001\",\"nbten\":\"A\",\"nmmst\":\"0101234567\",\"nmten\":\"B\","
                + "\"tgtcthue\":1000.0,\"tgtthue\":80.0,\"tgtttbso\":1080.0,\"dvtte\":\"VND\",\"tgia\":1.0,"
                + "\"_tthai_text\":\"Hóa đơn mới\",\"ttxly\":5}";
        String mtt = "{\"nbmst\":\"0300000002\",\"nbdchi\":\"HN\",\"tthai\":1,\"ttxly\":8}";
        List<CqtRow> rows = List.of(
                new CqtRow(1, "mua", "mua", "2026-10-05", 1, "C26TAA", 7, "0300000001", "A", "0101234567", "B",
                        BigDecimal.TEN, BigDecimal.ONE, BigDecimal.valueOf(11), null, raw, null, null),
                new CqtRow(2, "mua", null, "2026-10-06", 1, "C26MAA", 8, "0300000002", "C", "0101234567", "B",
                        BigDecimal.TEN, BigDecimal.ONE, BigDecimal.valueOf(11), 1, mtt, null, null),
                new CqtRow(3, "mua", "mua", "2026-11-01", 1, "C26TAA", 9, "0300000001", "A", "0101234567", "B",
                        BigDecimal.TEN, BigDecimal.ONE, BigDecimal.valueOf(11), 1, null, null, null));
        var months = CqtListWorkbook.byMonth(rows);
        assertThat(months).containsOnlyKeys("2026-10", "2026-11");
        assertThat(months.get("2026-10")).containsOnlyKeys("mua", "mua-mtt");
        assertThat(CqtListWorkbook.monthFileName("2026-10", true)).isEqualTo("bang-ke-goc-CQT_2026-10__THIEU.xlsx");

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        CqtListWorkbook.writeMonth(out, "2026-10", months.get("2026-10"), LocalDate.of(2026, 10, 3), null);
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(out.toByteArray()))) {
            Sheet normal = wb.getSheet("Mua vào - có mã");
            assertThat(normal.getRow(2).getCell(0).getStringCellValue()).isEqualTo("DANH SÁCH HÓA ĐƠN");
            assertThat(normal.getRow(3).getCell(0).getStringCellValue()).isEqualTo("Từ ngày 03/10/2026 đến ngày 31/10/2026");
            assertThat(normal.getRow(5).getPhysicalNumberOfCells()).isEqualTo(19);
            assertThat(normal.getRow(6).getCell(3).getStringCellValue()).isEqualTo("7");
            assertThat(normal.getRow(6).getCell(4).getStringCellValue()).isEqualTo("05/10/2026");
            assertThat(normal.getRow(6).getCell(10).getNumericCellValue()).isEqualTo(1000d);
            assertThat(normal.getRow(6).getCell(16).getStringCellValue()).isEqualTo("1.0");
            assertThat(normal.getRow(6).getCell(17).getStringCellValue()).isEqualTo("Hóa đơn mới");
            assertThat(normal.getRow(6).getCell(18).getStringCellValue()).isEqualTo("Đã cấp mã hóa đơn");

            Sheet cash = wb.getSheet("Mua vào - máy tính tiền");
            assertThat(cash.getRow(2).getCell(0).getStringCellValue()).isEqualTo("DANH SÁCH HÓA ĐƠN MÁY TÍNH TIỀN");
            assertThat(cash.getRow(5).getPhysicalNumberOfCells()).isEqualTo(17);
            assertThat(cash.getRow(5).getCell(7).getStringCellValue()).isEqualTo("Địa chỉ người bán");
            assertThat(cash.getRow(6).getCell(16).getStringCellValue())
                    .isEqualTo("Cục Thuế đã nhận hóa đơn có mã khởi tạo từ máy tính tiền");
        }
    }

    @Test
    void cqtReadme_namesIncompleteMonths() {
        assertThat(InvoiceExportService.cqtReadme(5, List.of("2026-10"))).contains("__THIEU").contains("2026-10");
        assertThat(InvoiceExportService.cqtReadme(5, List.of())).doesNotContain("__THIEU");
    }

    @org.junit.jupiter.api.Test
    void excel_v12_feeLineForeignCurrencyAndPo() throws Exception {
        InvoiceRow usd = new InvoiceRow("7", "purchase", "2026-10-05", "1", "C26TAA", "7", "0300000001", "Người bán",
                "0101234567", "Người mua", "0300000001", "Người bán", "USD", new BigDecimal("25750"),
                new BigDecimal("100.50"), new BigDecimal("10.05"), new BigDecimal("115.55"), new BigDecimal("2975412.5"),
                "original", "normal", "00AB", "MISA", "0101243150", true, true, false, false, null, null, null, List.of(),
                "gdt", null, new BigDecimal("5.00"), null, "PO-119963", null, null, List.of(), 0, List.of(), null);
        Map<Long, List<ItemRow>> items = Map.of(7L, List.of(item(1, 1, "Hàng A", "100.50", "10")));
        try (XSSFWorkbook wb = read(InvoiceWorkbook.invoiceSheets(List.of(usd), items))) {
            org.apache.poi.xssf.usermodel.XSSFSheet sum = wb.getSheetAt(0);
            assertThat(sum.getRow(2).getCell(10).getStringCellValue()).isEqualTo("USD");
            assertThat(sum.getRow(2).getCell(11).getNumericCellValue()).isEqualTo(25750d);
            assertThat(sum.getRow(2).getCell(12).getCellStyle().getDataFormatString()).isEqualTo("#,##0.00");
            assertThat(sum.getRow(2).getCell(14).getNumericCellValue()).isEqualTo(5d);
            assertThat(sum.getRow(2).getCell(24).getStringCellValue()).isEqualTo("PO-119963");
            Sheet purchase = wb.getSheetAt(1);
            assertThat(purchase.getRow(3).getCell(8).getStringCellValue()).isEqualTo(InvoiceWorkbook.FEE_LINE);
            assertThat(purchase.getRow(3).getCell(14).getNumericCellValue()).isZero();
            assertThat(purchase.getRow(3).getCell(15).getNumericCellValue()).isEqualTo(5d);
        }
    }

    /** 2026-12-02 (UI Spec v1.2 B12): reconciled line tax, one row per LPhi, Đơn giá with up to 6 decimals. */
    @Test
    void excel_v12_reconciledTaxFeePerLphiAndPriceDecimals() throws Exception {
        InvoiceRow r = invoice("1", "purchase", "C26TAA");
        // three lines 333 / 333 / 334 at 10%, no line tax in XML; XML total tax 100 -> calc 33+33+33, +1 to line 3
        List<ItemRow> lines = List.of(
                new ItemRow(1, 1, null, "A", "kg", new BigDecimal("2.5"), new BigDecimal("133.200001"), null, null,
                        new BigDecimal("333"), "10%", null, null),
                new ItemRow(2, 1, null, "B", "kg", BigDecimal.ONE, new BigDecimal("333"), null, null,
                        new BigDecimal("333"), "10%", null, null),
                new ItemRow(3, 1, null, "C", "kg", BigDecimal.ONE, new BigDecimal("334"), null, null,
                        new BigDecimal("334"), "10%", null, null));
        List<JournalModel.Line> jl = List.of(
                new JournalModel.Line(1, 1, null, "A", "kg", null, null, new BigDecimal("333"), "10%", null),
                new JournalModel.Line(2, 1, null, "B", "kg", null, null, new BigDecimal("333"), "10%", null),
                new JournalModel.Line(3, 1, null, "C", "kg", null, null, new BigDecimal("334"), "10%", null));
        JournalModel.Inv inv = new JournalModel.Inv(1, "purchase", "2026-10-05", "1", "C26TAA", "123", "0300000001",
                "Người bán", 1, false, "VND", null, new BigDecimal("1000"), new BigDecimal("100"), new BigDecimal("1130"),
                new BigDecimal("1130"), true, jl, List.of(),
                List.of(new JournalModel.Fee("Phí dịch vụ", new BigDecimal("20")), new JournalModel.Fee(null, new BigDecimal("10"))),
                null, null, null, null);
        try (XSSFWorkbook wb = read(InvoiceWorkbook.invoiceSheets(List.of(r), Map.of(1L, lines), Map.of(1L, inv)))) {
            Sheet d = wb.getSheetAt(1);
            assertThat(d.getRow(2).getCell(14).getNumericCellValue()).isEqualTo(33d);
            assertThat(d.getRow(4).getCell(14).getNumericCellValue()).isEqualTo(34d);
            assertThat(d.getRow(4).getCell(15).getNumericCellValue()).isEqualTo(368d);
            assertThat(d.getRow(2).getCell(11).getNumericCellValue()).isEqualTo(133.200001d);
            assertThat(d.getRow(2).getCell(11).getCellStyle().getDataFormatString()).isEqualTo("#,##0.######");
            assertThat(d.getRow(3).getCell(11).getCellStyle().getDataFormatString()).isEqualTo("#,##0");
            assertThat(d.getRow(5).getCell(8).getStringCellValue()).isEqualTo("Phí dịch vụ");
            assertThat(d.getRow(5).getCell(12).getNumericCellValue()).isEqualTo(20d);
            assertThat(d.getRow(5).getCell(14).getNumericCellValue()).isZero();
            assertThat(d.getRow(6).getCell(8).getStringCellValue()).isEqualTo(InvoiceWorkbook.FEE_LINE);
            assertThat(d.getRow(6).getCell(15).getNumericCellValue()).isEqualTo(10d);
            assertThat(d.getLastRowNum()).isEqualTo(6);
        }
    }

    private static XSSFWorkbook read(List<InvoiceWorkbook.SheetData> sheets) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        InvoiceWorkbook.write(out, sheets);
        return new XSSFWorkbook(new ByteArrayInputStream(out.toByteArray()));
    }

    private static InvoiceRow invoice(String id, String direction, String symbol) {
        return new InvoiceRow(id, direction, "2026-10-05", "1", symbol, "123", "0300000001", "Người bán", "0101234567",
                "Người mua", "0300000001", "Người bán", "VND", BigDecimal.ONE, new BigDecimal("100000"),
                new BigDecimal("10000"), new BigDecimal("110000"), new BigDecimal("110000"), "original", "normal", null,
                "MISA", "0101243150", true, true, false, false, "ABC", null, null, List.of(), "gdt", null, null, null, null, null, null, List.of(), 0, List.of(), null);
    }

    private static ItemRow item(int no, Integer kind, String name, String amount, String rate) {
        return new ItemRow(no, kind, null, name, "cái", BigDecimal.ONE, new BigDecimal(amount), null, null,
                new BigDecimal(amount), rate, null, null);
    }
}
