package com.kosign.wecms.domain.weinvoice.catalog;

import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.Account;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.Item;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.Unit;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Excel files of the catalogue screens (UI Spec v1.2 §3.16, §3.17) — the lists and the import templates the prototype
 * built in the browser. Column headers are the prototype's, so a downloaded list can be edited and imported back.
 * Lists are small (a few hundred rows), so a plain {@link XSSFWorkbook} is enough.
 *
 * <p>Record: docs/features/addon-service/weinvoice/weinvoice-ledger-catalog-v1-2-2026-12-02.md.
 */
public final class CatalogWorkbook {

    public record ExportFile(String fileName, byte[] content) {
        public static final String MEDIA_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    }

    static final List<String> ACCOUNT_HEAD = List.of("STT", "Số tài khoản", "Tên tài khoản", "Tài khoản tổng hợp",
            "Tính chất", "Tên tiếng Anh", "Tên tiếng Hàn", "Diễn giải", "Trạng thái");
    /** Same header as the web's {@code EXCEL_HEAD} (lib/api/weinvoice/ledger.ts), which the import reads by name. */
    static final List<String> ITEM_HEAD = List.of("Mã (*)", "Tên (*)", "Tính chất", "Nhóm VTHH", "Đơn vị tính chính",
            "Thuế suất GTGT (%)", "Giảm thuế theo quy định", "Tài khoản kho", "TK chi phí", "TK doanh thu",
            "TK chiết khấu", "TK giảm giá", "TK trả lại", "Diễn giải khi mua", "Diễn giải khi bán", "Mô tả",
            "Trạng thái");
    static final List<String> UNIT_HEAD = List.of("Đơn vị tính", "Mô tả", "Cách viết khác trên HĐ", "Trạng thái");

    private static final Map<String, String> NATURE_VI = Map.of("D", "Dư Nợ", "C", "Dư Có", "B", "Lưỡng tính",
            "N", "Không có số dư");
    private static final Map<String, String> TYPE_VI = Map.of("goods", "Hàng hoá", "service", "Dịch vụ",
            "material", "Nguyên vật liệu", "product", "Thành phẩm", "tool", "Công cụ dụng cụ");
    private static final String ACTIVE = "Đang sử dụng";
    private static final String INACTIVE = "Ngừng sử dụng";

    private CatalogWorkbook() {
    }

    public static ExportFile accounts(String companyName, String mst, List<Account> chart) {
        List<List<Object>> body = new ArrayList<>();
        int i = 0;
        for (Account a : chart) {
            body.add(List.of(++i, a.no(), a.name(), nz(a.parent()), NATURE_VI.getOrDefault(a.nature(), ""),
                    nz(a.nameEn()), nz(a.nameKo()), nz(a.desc()), a.active() ? ACTIVE : INACTIVE));
        }
        String sub = (companyName == null || companyName.isBlank() ? "" : companyName + " — ") + "MST " + mst;
        return new ExportFile("Danh_muc_tai_khoan_" + mst + ".xlsx",
                write("Hệ thống tài khoản", List.of("DANH SÁCH HỆ THỐNG TÀI KHOẢN", sub), ACCOUNT_HEAD, body,
                        new int[]{5, 12, 50, 12, 14, 40, 30, 30, 14}));
    }

    public static ExportFile accountsTemplate() {
        List<List<Object>> body = List.of(List.of(1, "6427", "Chi phí dịch vụ mua ngoài", "642", "Lưỡng tính",
                "Outsource expense", "외주 용역비", "", ACTIVE));
        return new ExportFile("Mau_nhap_danh_muc_tai_khoan.xlsx",
                write("Mẫu", List.of("DANH SÁCH HỆ THỐNG TÀI KHOẢN", ""), ACCOUNT_HEAD, body,
                        new int[]{5, 12, 50, 12, 14, 40, 30, 30, 14}));
    }

    /** {@code unitNames}: unit id → name. */
    public static ExportFile items(String mst, List<Item> items, Map<String, String> unitNames) {
        List<List<Object>> body = new ArrayList<>();
        for (Item it : items) {
            body.add(List.of(it.code(), it.name(), TYPE_VI.getOrDefault(it.type(), ""), nz(it.group()),
                    unitNames.getOrDefault(nz(it.unitId()), ""), nz(it.vatRate()), rdc(it.taxRdc()), nz(it.invAcc()),
                    nz(it.expAcc()), nz(it.revAcc()), nz(it.discAcc()), nz(it.allowAcc()), nz(it.rtnAcc()),
                    nz(it.buyDesc()), nz(it.sellDesc()), nz(it.desc()), it.active() ? ACTIVE : INACTIVE));
        }
        return new ExportFile("Danh_muc_VTHH_" + mst + ".xlsx", write("VTHH", List.of(), ITEM_HEAD, body, itemWidths()));
    }

    public static ExportFile itemsTemplate() {
        List<List<Object>> body = List.of(List.of("HH00001", "Ốc vít M6 (ví dụ)", "Hàng hoá", "HH", "Cái", "8",
                "Chưa xác định", "156", "6321", "5111", "5211", "5213", "5212", "", "", "", ACTIVE));
        return new ExportFile("Mau_nhap_VTHH.xlsx", write("VTHH", List.of(), ITEM_HEAD, body, itemWidths()));
    }

    public static ExportFile units(String mst, List<Unit> units) {
        List<List<Object>> body = new ArrayList<>();
        for (Unit u : units) {
            body.add(List.of(u.name(), nz(u.desc()), nz(u.aliases()), u.active() ? ACTIVE : INACTIVE));
        }
        return new ExportFile("Don_vi_tinh_" + mst + ".xlsx",
                write("Đơn vị tính", List.of(), UNIT_HEAD, body, new int[]{16, 30, 40, 16}));
    }

    /* ------------------------------------------------------------ */

    private static int[] itemWidths() {
        return ITEM_HEAD.stream().mapToInt(h -> h.matches(".*(Tên|Diễn giải|Mô tả).*") ? 36 : 14).toArray();
    }

    private static String rdc(String r) {
        return "yes".equals(r) ? "Có" : "no".equals(r) ? "Không" : "Chưa xác định";
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    /** Title lines (merged across the header width), header row, body rows. */
    static byte[] write(String sheetName, List<String> titles, List<String> head, List<List<Object>> body,
                        int[] widths) {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sh = wb.createSheet(sheetName);
            Font bold = wb.createFont();
            bold.setBold(true);
            CellStyle boldStyle = wb.createCellStyle();
            boldStyle.setFont(bold);
            int r = 0;
            for (String title : titles) {
                Row row = sh.createRow(r);
                Cell c = row.createCell(0);
                c.setCellValue(title);
                c.setCellStyle(boldStyle);
                sh.addMergedRegion(new CellRangeAddress(r, r, 0, head.size() - 1));
                r++;
            }
            Row hr = sh.createRow(r++);
            for (int c = 0; c < head.size(); c++) {
                Cell cell = hr.createCell(c);
                cell.setCellValue(head.get(c));
                cell.setCellStyle(boldStyle);
            }
            for (List<Object> values : body) {
                Row row = sh.createRow(r++);
                for (int c = 0; c < values.size(); c++) {
                    Object v = values.get(c);
                    Cell cell = row.createCell(c);
                    if (v instanceof Number n) cell.setCellValue(n.doubleValue());
                    else cell.setCellValue(v == null ? "" : v.toString());
                }
            }
            for (int c = 0; c < widths.length; c++) sh.setColumnWidth(c, widths[c] * 256);
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
