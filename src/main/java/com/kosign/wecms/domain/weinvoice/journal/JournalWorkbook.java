package com.kosign.wecms.domain.weinvoice.journal;

import com.kosign.wecms.domain.weinvoice.catalog.CatalogWorkbook.ExportFile;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.Entry;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.Inv;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.Voucher;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static com.kosign.wecms.domain.weinvoice.journal.JournalEngine.CREDIT;
import static com.kosign.wecms.domain.weinvoice.journal.JournalEngine.DEBIT;

/**
 * Files of the auto-journal screen (UI Spec v1.2 §3.9): the proposal listing (Bảng kê), the generic / FAST import file
 * (one row per Nợ-Có pair) and the MISA import ZIP (the 4 MISA templates: Bán hàng · Mua hàng qua kho · Mua hàng không
 * qua kho · Mua dịch vụ, columns and sheet names from the templates the PO supplied). Built from the saved vouchers —
 * what the user sees and approved — never re-proposed.
 *
 * <p>Record: docs/features/addon-service/weinvoice/weinvoice-auto-journal-v1-2-2026-12-02.md.
 */
public final class JournalWorkbook {

    public static final String ZIP_TYPE = "application/zip";

    /** One voucher with its invoice and the exchange rate used. */
    public record Doc(Inv inv, Voucher v, BigDecimal rate) {
    }

    private JournalWorkbook() {
    }

    // ================================================================== listing

    static final List<String> LISTING_HEAD = List.of("STT", "Ngày HĐ", "Số HĐ", "Chiều", "Đối tác", "MST / CCCD",
            "Diễn giải", "Tài khoản", "Phát sinh Nợ (VND)", "Phát sinh Có (VND)", "Ghi chú");

    /** One row per account and side of each voucher (amounts summed), with a balance check at the bottom. */
    public static ExportFile listing(String mst, String companyName, String period, List<Doc> docs) {
        List<List<Object>> body = new ArrayList<>();
        BigDecimal debit = BigDecimal.ZERO;
        BigDecimal credit = BigDecimal.ZERO;
        int no = 0;
        for (Doc d : docs) {
            no++;
            String note = hasRule(d.v()) ? "Tự động (quy tắc)" : edited(d.v()) ? "Đã sửa tay" : "Cần kiểm";
            Map<String, BigDecimal> sums = new LinkedHashMap<>();
            Map<String, String> desc = new HashMap<>();
            for (Entry e : d.v().entries()) {
                if (!e.posted() || e.amount() == null || e.amount().signum() == 0) continue;
                for (String side : new String[]{DEBIT, CREDIT}) {
                    String key = side + "|" + nz(e.account(side));
                    sums.merge(key, e.amount(), BigDecimal::add);
                    desc.putIfAbsent(key, description(d, e));
                }
            }
            for (var s : sums.entrySet()) {
                String[] k = s.getKey().split("\\|", 2);
                boolean isDebit = DEBIT.equals(k[0]);
                if (isDebit) debit = debit.add(s.getValue());
                else credit = credit.add(s.getValue());
                body.add(List.of(no, date(d.inv().date()), d.inv().number() == null ? "" : d.inv().number(),
                        d.inv().purchase() ? "Mua vào" : "Bán ra", nz(d.inv().partnerName()), nz(d.inv().partnerMst()),
                        desc.get(s.getKey()), k[1], isDebit ? s.getValue() : "", isDebit ? "" : s.getValue(), note));
            }
        }
        int diff = debit.compareTo(credit);
        body.add(List.of("", "", "", "", "", "", "TỔNG CỘNG", "", debit, credit,
                diff == 0 ? "Cân" : "Lệch " + debit.subtract(credit).toPlainString()));
        List<String> titles = List.of("BẢNG KÊ ĐỊNH KHOẢN ĐỀ XUẤT — " + nz(companyName) + " (" + mst + ") — "
                        + period.replace("_", " → "),
                "Định khoản ĐỀ XUẤT tự động — kế toán phải đối chiếu trước khi ghi sổ. Giá vốn / tồn kho không nằm trong bảng này.");
        byte[] x = xlsx(List.of(new SheetData("Định khoản đề xuất", titles, LISTING_HEAD, body,
                new int[]{5, 11, 11, 9, 40, 14, 44, 10, 16, 16, 16}, Set.of(8, 9))));
        return new ExportFile("Bang_ke_dinh_khoan_" + mst + "_" + period + ".xlsx", x);
    }

    // ================================================================== generic / FAST import file

    static final List<String> IMPORT_HEAD = List.of("Ngày hạch toán", "Ngày chứng từ", "Số chứng từ", "Diễn giải",
            "TK Nợ", "TK Có", "Số tiền (VND)", "Mã đối tượng (MST)", "Tên đối tượng", "Loại tiền", "Tỷ giá",
            "Số tiền nguyên tệ", "Tên hàng", "ĐVT", "Số lượng", "Đơn giá", "Thuế suất", "Thuế dòng (nguyên tệ)");

    public static ExportFile importFile(String fmt, String mst, String period, List<Doc> docs) {
        List<List<Object>> body = new ArrayList<>();
        for (Doc d : docs) {
            Inv inv = d.inv();
            for (Entry e : d.v().entries()) {
                if (!e.posted()) continue;
                boolean item = JournalModel.ITEM.equals(e.line());
                boolean fee = JournalModel.FEE.equals(e.line());
                boolean disc = Integer.valueOf(3).equals(e.kind());
                List<Object> r = new ArrayList<>();
                r.add(date(inv.date()));
                r.add(date(inv.date()));
                r.add(d.v().vno());
                r.add(description(d, e));
                r.add(nz(e.debit()));
                r.add(nz(e.credit()));
                r.add(e.amount());
                r.add(nz(inv.partnerMst()));
                r.add(nz(inv.partnerName()));
                r.add(nz(inv.currency()));
                r.add(d.rate() == null ? "" : d.rate());
                r.add(e.fcy() == null ? "" : e.fcy());
                r.add(item || fee ? nz(e.name()) : "");
                r.add(nz(e.unit()));
                r.add(item && !disc && e.qty() != null ? e.qty() : "");
                r.add(item && !disc && e.price() != null ? e.price() : "");
                r.add(nz(e.rate()));
                r.add(item && e.vatAlloc() != null ? e.vatAlloc() : "");
                body.add(r);
            }
        }
        String target = "fast".equals(fmt) ? "FAST" : "PHẦN MỀM KẾ TOÁN";
        List<String> titles = List.of("FILE NHẬP " + target + " — CHỨNG TỪ ĐỊNH KHOẢN — " + period.replace("_", " → "),
                "Mỗi dòng là 1 cặp định khoản (Nợ/Có) theo dòng hàng; thuế GTGT gộp theo thuế suất. Khi nhập vào "
                        + ("fast".equals(fmt) ? "FAST" : "phần mềm kế toán")
                        + ", dùng bước \"map cột\" để khớp với mẫu của phần mềm. Kiểm tra kỹ trước khi ghi sổ.");
        byte[] x = xlsx(List.of(new SheetData("Chứng từ định khoản", titles, IMPORT_HEAD, body,
                new int[]{13, 13, 16, 50, 8, 8, 16, 18, 44, 9, 10, 16, 40, 8, 10, 14, 9, 14}, Set.of(6, 11, 15, 17))));
        return new ExportFile("Nhap_" + ("fast".equals(fmt) ? "fast" : "chung") + "_" + mst + "_" + period + ".xlsx", x);
    }

    // ================================================================== MISA

    static final List<String> SALES_HEAD = List.of("Hiển thị trên sổ", "Hình thức bán hàng", "Phương thức thanh toán", "Kiêm phiếu xuất kho", "XK vào khu phi thuế quan và các TH được coi như XK", "Lập kèm hóa đơn", "Đã lập hóa đơn", "Ngày hạch toán (*)", "Ngày chứng từ (*)", "Số chứng từ (*)", "Số phiếu xuất", "Lý do xuất", "Mẫu số HĐ", "Ký hiệu HĐ", "Số hóa đơn", "Ngày hóa đơn", "Mã khách hàng", "Tên khách hàng", "Địa chỉ", "Mã số thuế", "Diễn giải", "Nộp vào TK", "NV bán hàng", "Loại tiền", "Tỷ giá", "Mã hàng (*)", "Tên hàng", "Hàng khuyến mại", "TK Tiền/Chi phí/Nợ (*)", "TK Doanh thu/Có (*)", "ĐVT", "Số lượng", "Đơn giá sau thuế", "Đơn giá", "Thành tiền", "Thành tiền quy đổi", "Tỷ lệ CK (%)", "Tiền chiết khấu", "Tiền chiết khấu quy đổi", "TK chiết khấu", "Giá tính thuế XK", "% thuế XK", "Tiền thuế XK", "TK thuế XK", "% thuế GTGT", "Tiền thuế GTGT", "Tiền thuế GTGT quy đổi", "TK thuế GTGT", "HH không TH trên tờ khai thuế GTGT", "Kho", "TK giá vốn", "TK Kho", "Đơn giá vốn", "Tiền vốn", "Hàng hóa giữ hộ/bán hộ");
    static final List<String> PUR_WH_HEAD = List.of("Hiển thị trên sổ", "Hình thức mua hàng", "Phương thức thanh toán", "Nhận kèm hóa đơn", "Ngày hạch toán (*)", "Ngày chứng từ (*)", "Số phiếu nhập (*)", "Số chứng từ thanh toán", "Mẫu số HĐ", "Ký hiệu HĐ", "Số hóa đơn", "Ngày hóa đơn", "Mã nhà cung cấp", "Tên nhà cung cấp", "Người giao hàng", "Diễn giải", "NV mua hàng", "Loại tiền", "Tỷ giá", "Mã hàng (*)", "Tên hàng", "Kho", "Hàng hóa giữ hộ/bán hộ", "TK kho (*)", "TK công nợ/TK tiền (*)", "ĐVT", "Số lượng", "Đơn giá", "Thành tiền", "Thành tiền quy đổi", "Tỷ lệ CK", "Tiền chiết khấu", "Tiền chiết khấu quy đổi", "Phí hàng về kho/Chi phí mua hàng", "% thuế GTGT", "Tiền thuế GTGT", "Tiền thuế GTGT quy đổi", "TKĐƯ thuế GTGT", "TK thuế GTGT", "Nhóm HHDV mua vào", "Phí trước hải quan", "Giá tính thuế NK", "% thuế NK", "Tiền thuế NK", "TK thuế NK", "% thuế TTĐB", "Tiền thuế TTĐB", "TK thuế TTĐB");
    static final List<String> PUR_NOWH_HEAD = List.of("Hiển thị trên sổ", "Hình thức mua hàng", "Phương thức thanh toán", "Nhận kèm hóa đơn", "Ngày hạch toán (*)", "Ngày chứng từ (*)", "Số chứng từ (*)", "Mẫu số HĐ", "Ký hiệu HĐ", "Số hóa đơn", "Ngày hóa đơn", "Mã nhà cung cấp", "Tên nhà cung cấp", "Diễn giải", "NV mua hàng", "Loại tiền", "Tỷ giá", "Mã hàng (*)", "Tên hàng", "TK chi phí (*)", "TK công nợ/TK tiền (*)", "ĐVT", "Số lượng", "Đơn giá", "Thành tiền", "Thành tiền quy đổi", "Tỷ lệ CK", "Tiền chiết khấu", "Tiền chiết khấu quy đổi", "Chi phí mua hàng", "% thuế GTGT", "Tiền thuế GTGT", "Tiền thuế GTGT quy đổi", "TKĐƯ thuế GTGT", "TK thuế GTGT", "Nhóm HHDV mua vào", "Giá tính thuế NK", "% thuế NK", "Tiền thuế NK", "TK thuế NK", "% thuế TTĐB", "Tiền thuế TTĐB", "TK thuế TTĐB");
    static final List<String> SERVICE_HEAD = List.of("Hiển thị trên sổ", "Phương thức thanh toán", "Nhận kèm hóa đơn", "Là CP mua hàng", "Ngày hạch toán (*)", "Ngày chứng từ (*)", "Số chứng từ (*)", "Mã nhà cung cấp", "Tên nhà cung cấp", "Địa chỉ", "Diễn giải/Lý do chi/Nội dung thanh toán", "NV mua hàng", "Loại tiền", "Tỷ giá", "Mã dịch vụ (*)", "Tên dịch vụ", "TK chi phí/TK kho (*)", "TK công nợ/TK tiền (*)", "Đối tượng", "ĐVT", "Số lượng", "Đơn giá", "Thành tiền", "Thành tiền quy đổi", "Tỷ lệ CK (%)", "Tiền chiết khấu", "Tiền chiết khấu quy đổi", "% thuế GTGT", "Tiền thuế GTGT", "Tiền thuế GTGT quy đổi", "TK thuế GTGT", "Mẫu số HĐ", "Ký hiệu HĐ", "Số hóa đơn", "Ngày hóa đơn", "Nhóm HHDV mua vào", "Mã NCC", "Tên NCC", "Mã số thuế NCC", "Địa chỉ NCC");

    /** MISA template of one posted line. */
    public enum MisaKind {
        SALES("MISA_1_Ban_hang.xlsx", "Export", SALES_HEAD, ""),
        PURCHASE_WH("MISA_2_Mua_hang_qua_kho.xlsx", "Type2", PUR_WH_HEAD, "-NK"),
        PURCHASE_NOWH("MISA_3_Mua_hang_khong_qua_kho.xlsx", "type1", PUR_NOWH_HEAD, "-HH"),
        SERVICE("MISA_4_Mua_dich_vu.xlsx", "Type3", SERVICE_HEAD, "-DV");

        final String file;
        final String sheet;
        final List<String> head;
        final String suffix;

        MisaKind(String file, String sheet, List<String> head, String suffix) {
            this.file = file;
            this.sheet = sheet;
            this.head = head;
            this.suffix = suffix;
        }
    }

    /**
     * One posted goods / service / discount / fee line ready for MISA: signed amounts (a purchase discount is negative),
     * VAT of the line in the invoice currency and in VND (the VND VAT of each VAT line spread over its lines, rounding
     * difference on the largest line), and the VAT account of its VAT line.
     */
    public record MisaLine(Entry e, String main, String counter, String vatAcc, BigDecimal fcy, BigDecimal vnd,
                           BigDecimal taxFc, BigDecimal taxVnd, boolean discount, boolean fee) {
    }

    /** Lines of one voucher for MISA. Sales discounts post Nợ 131 / Có 5211 with a negative amount. */
    public static List<MisaLine> misaLines(Doc d) {
        boolean buy = d.inv().purchase();
        Map<String, Entry> vatOf = new HashMap<>();
        for (Entry e : d.v().entries()) if (JournalModel.VAT.equals(e.line())) vatOf.put(e.id(), e);
        List<MisaLine> out = new ArrayList<>();
        Map<String, List<Integer>> byGroup = new LinkedHashMap<>();
        for (Entry e : d.v().entries()) {
            if (!e.posted()) continue;
            boolean item = JournalModel.ITEM.equals(e.line()) || JournalModel.MAIN.equals(e.line());
            boolean fee = JournalModel.FEE.equals(e.line());
            if (!item && !fee) continue;
            boolean disc = Integer.valueOf(3).equals(e.kind());
            String main = e.account(e.mainSide());
            String counter = e.account(DEBIT.equals(e.mainSide()) ? CREDIT : DEBIT);
            BigDecimal fcy = e.fcy() == null ? BigDecimal.ZERO : e.fcy();
            BigDecimal vnd = e.amount() == null ? BigDecimal.ZERO : e.amount();
            if (disc && !buy) {
                // stored as Nợ 5211 / Có 131 with the absolute amount → a negative sales line on 131 / 5211
                main = e.debit();
                counter = e.credit();
                fcy = fcy.abs().negate();
                vnd = vnd.abs().negate();
            }
            BigDecimal taxFc = e.vatAlloc() == null ? BigDecimal.ZERO : e.vatAlloc();
            if (disc && !buy) taxFc = taxFc.abs().negate();
            Entry v = e.vatGroup() == null ? null : vatOf.get(e.vatGroup());
            String vatAcc = v == null ? "" : nz(v.account(v.mainSide()));
            BigDecimal taxVnd = JournalEngine.vnd(taxFc, d.inv().currency(), d.rate());
            out.add(new MisaLine(e, main, counter, vatAcc, fcy, vnd, taxFc, taxVnd, disc, fee));
            if (v != null) byGroup.computeIfAbsent(v.id(), k -> new ArrayList<>()).add(out.size() - 1);
        }
        // VND VAT of each line sums to its VAT line (rounding difference on the largest line)
        for (var g : byGroup.entrySet()) {
            Entry v = vatOf.get(g.getKey());
            BigDecimal target = v.amount() == null ? BigDecimal.ZERO : v.amount();
            BigDecimal sum = BigDecimal.ZERO;
            int largest = -1;
            for (int i : g.getValue()) {
                sum = sum.add(out.get(i).taxVnd());
                if (largest < 0 || out.get(i).taxVnd().abs().compareTo(out.get(largest).taxVnd().abs()) > 0) largest = i;
            }
            BigDecimal diff = target.subtract(sum);
            if (diff.signum() != 0 && largest >= 0) {
                MisaLine l = out.get(largest);
                out.set(largest, new MisaLine(l.e(), l.main(), l.counter(), l.vatAcc(), l.fcy(), l.vnd(), l.taxFc(),
                        l.taxVnd().add(diff), l.discount(), l.fee()));
            }
        }
        return out;
    }

    /** Template of a line: sales → Bán hàng; purchase service → Mua dịch vụ; 15x debit → qua kho; else không qua kho. */
    public static MisaKind kindOf(Doc d, MisaLine l) {
        if (!d.inv().purchase()) return MisaKind.SALES;
        if (l.fee() || JournalModel.SERVICE.equals(l.e().cls())) return MisaKind.SERVICE;
        return l.main() != null && l.main().startsWith("15") ? MisaKind.PURCHASE_WH : MisaKind.PURCHASE_NOWH;
    }

    /** ZIP with one file per MISA template that has rows, plus DOC_TRUOC.txt. */
    public static ExportFile misa(String mst, String period, List<Doc> docs) {
        Map<MisaKind, List<List<Object>>> rows = new LinkedHashMap<>();
        for (MisaKind k : MisaKind.values()) rows.put(k, new ArrayList<>());
        for (Doc d : docs) {
            List<MisaLine> lines = misaLines(d);
            Map<MisaKind, List<MisaLine>> split = new LinkedHashMap<>();
            for (MisaLine l : lines) split.computeIfAbsent(kindOf(d, l), k -> new ArrayList<>()).add(l);
            boolean mixed = split.size() > 1;
            for (var s : split.entrySet()) {
                String vno = voucherNo(d, mixed ? s.getKey().suffix : "");
                for (MisaLine l : s.getValue()) rows.get(s.getKey()).add(misaRow(s.getKey(), d, l, vno));
            }
        }
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        int files = 0;
        int total = 0;
        try (ZipOutputStream zip = new ZipOutputStream(bos, StandardCharsets.UTF_8)) {
            for (var r : rows.entrySet()) {
                if (r.getValue().isEmpty()) continue;
                files++;
                total += r.getValue().size();
                MisaKind k = r.getKey();
                byte[] x = xlsx(List.of(new SheetData(k.sheet, List.of(), k.head, r.getValue(), null, moneyCols(k.head))));
                zip.putNextEntry(new ZipEntry(k.file));
                zip.write(x);
                zip.closeEntry();
            }
            zip.putNextEntry(new ZipEntry("DOC_TRUOC.txt"));
            zip.write(readme(mst, period, files, total).getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return new ExportFile("Nhap_MISA_" + mst + "_" + period + ".zip", bos.toByteArray());
    }

    private static String readme(String mst, String period, int files, int rows) {
        return """
                FILE NHẬP MISA — %s — %s
                %d file, %d dòng. Mỗi dòng = 1 dòng hàng của hoá đơn; tài khoản lấy từ chứng từ định khoản đã duyệt / sửa.

                1. MISA_1_Ban_hang.xlsx               → Bán hàng (sheet "Export")
                2. MISA_2_Mua_hang_qua_kho.xlsx       → Mua hàng qua kho (sheet "Type2") — TK Nợ là TK kho 15x
                3. MISA_3_Mua_hang_khong_qua_kho.xlsx → Mua hàng không qua kho (sheet "type1")
                4. MISA_4_Mua_dich_vu.xlsx            → Mua dịch vụ (sheet "Type3") — dòng phân loại Dịch vụ và phí / lệ phí

                Hoá đơn có cả hàng qua kho, không qua kho và dịch vụ được tách thành nhiều chứng từ, số chứng từ thêm
                đuôi -NK / -HH / -DV. Chiết khấu thương mại ghi số âm. "Mã hàng" lấy mã hàng của người bán; dòng không có
                mã ghi "KHAC" — sửa theo danh mục VTHH trong MISA trước khi nhập. Các cột lựa chọn (hình thức, phương
                thức thanh toán, kho…) để trống để MISA dùng giá trị mặc định.
                Kiểm tra kỹ trước khi ghi sổ: định khoản là ĐỀ XUẤT tự động.
                """.formatted(mst, period.replace("_", " → "), files, rows);
    }

    private static List<Object> misaRow(MisaKind k, Doc d, MisaLine l, String vno) {
        Inv inv = d.inv();
        Map<String, Object> m = new HashMap<>();
        LocalDate dt = date(inv.date());
        Entry e = l.e();
        String code = e.code() == null || e.code().isBlank() ? "KHAC" : e.code().trim();
        String name = nz(e.name());
        boolean fc = VatReconciler.scale(inv.currency()) != 0;
        Object qty = l.discount() || l.fee() || e.qty() == null ? "" : e.qty();
        Object price = l.discount() || l.fee() || e.price() == null ? "" : e.price();
        Object rate = vatCell(e.rate());
        m.put("Ngày hạch toán (*)", dt);
        m.put("Ngày chứng từ (*)", dt);
        m.put("Mẫu số HĐ", nz(inv.templateNo()));
        m.put("Ký hiệu HĐ", nz(inv.symbol()));
        m.put("Số hóa đơn", nz(inv.number()));
        m.put("Ngày hóa đơn", dt);
        m.put("Loại tiền", nz(inv.currency()));
        m.put("Tỷ giá", fc && d.rate() != null ? d.rate() : "");
        m.put("ĐVT", l.fee() ? "" : nz(e.unit()));
        m.put("Số lượng", qty);
        m.put("Đơn giá", price);
        m.put("Thành tiền", l.fcy());
        m.put("Thành tiền quy đổi", l.vnd());
        m.put("% thuế GTGT", rate);
        m.put("Tiền thuế GTGT", l.taxFc());
        m.put("Tiền thuế GTGT quy đổi", l.taxVnd());
        m.put("TK thuế GTGT", l.vatAcc());
        String desc = nz(e.desc());
        switch (k) {
            case SALES -> {
                m.put("Số chứng từ (*)", vno);
                m.put("Mã khách hàng", nz(inv.partnerMst()));
                m.put("Tên khách hàng", nz(inv.partnerName()));
                m.put("Mã số thuế", nz(inv.partnerMst()));
                m.put("Diễn giải", desc);
                m.put("Mã hàng (*)", code);
                m.put("Tên hàng", name);
                m.put("TK Tiền/Chi phí/Nợ (*)", nz(l.counter()));
                m.put("TK Doanh thu/Có (*)", nz(l.main()));
                if (l.discount()) m.put("TK chiết khấu", nz(l.main()));
            }
            case PURCHASE_WH -> {
                m.put("Số phiếu nhập (*)", vno);
                m.put("Mã nhà cung cấp", nz(inv.partnerMst()));
                m.put("Tên nhà cung cấp", nz(inv.partnerName()));
                m.put("Diễn giải", desc);
                m.put("Mã hàng (*)", code);
                m.put("Tên hàng", name);
                m.put("TK kho (*)", nz(l.main()));
                m.put("TK công nợ/TK tiền (*)", nz(l.counter()));
                m.put("TKĐƯ thuế GTGT", nz(l.counter()));
            }
            case PURCHASE_NOWH -> {
                m.put("Số chứng từ (*)", vno);
                m.put("Mã nhà cung cấp", nz(inv.partnerMst()));
                m.put("Tên nhà cung cấp", nz(inv.partnerName()));
                m.put("Diễn giải", desc);
                m.put("Mã hàng (*)", code);
                m.put("Tên hàng", name);
                m.put("TK chi phí (*)", nz(l.main()));
                m.put("TK công nợ/TK tiền (*)", nz(l.counter()));
                m.put("TKĐƯ thuế GTGT", nz(l.counter()));
            }
            case SERVICE -> {
                m.put("Số chứng từ (*)", vno);
                m.put("Mã nhà cung cấp", nz(inv.partnerMst()));
                m.put("Tên nhà cung cấp", nz(inv.partnerName()));
                m.put("Diễn giải/Lý do chi/Nội dung thanh toán", desc);
                m.put("Mã dịch vụ (*)", code);
                m.put("Tên dịch vụ", name);
                m.put("TK chi phí/TK kho (*)", nz(l.main()));
                m.put("TK công nợ/TK tiền (*)", nz(l.counter()));
                m.put("Mã NCC", nz(inv.partnerMst()));
                m.put("Tên NCC", nz(inv.partnerName()));
                m.put("Mã số thuế NCC", nz(inv.partnerMst()));
            }
        }
        List<Object> row = new ArrayList<>(k.head.size());
        for (String h : k.head) row.add(m.getOrDefault(h, ""));
        return row;
    }

    /**
     * Saved voucher number + split suffix within MISA's 20 characters. Kept as saved when it fits (an exported voucher
     * keeps its number); otherwise rebuilt by {@link JournalEngine#voucherNo(Inv, String)}, which keeps the
     * {@code MV}/{@code BR} prefix, the invoice number and the suffix.
     */
    static String voucherNo(Doc d, String suffix) {
        String s = nz(d.v().vno()) + suffix;
        return s.length() <= 20 ? s : JournalEngine.voucherNo(d.inv(), suffix);
    }

    /** % thuế GTGT cell: 10 / 8 / 5 / 0 as numbers, KCT / KKKNT as text. */
    static Object vatCell(String rateKey) {
        if (rateKey == null || rateKey.isEmpty()) return "";
        BigDecimal p = VatReconciler.pct(rateKey);
        return p == null ? rateKey : p.stripTrailingZeros();
    }

    private static Set<Integer> moneyCols(List<String> head) {
        Set<String> money = Set.of("Số lượng", "Đơn giá", "Thành tiền", "Thành tiền quy đổi", "Tiền thuế GTGT",
                "Tiền thuế GTGT quy đổi", "Tỷ giá");
        Set<Integer> out = new LinkedHashSet<>();
        for (int i = 0; i < head.size(); i++) if (money.contains(head.get(i))) out.add(i);
        return out;
    }

    // ================================================================== shared

    /** Row text of an entry, as the import file and listing show it. */
    static String description(Doc d, Entry e) {
        String rel = "";
        if (e.fromOrig() && d.inv().related() != null) {
            rel = "Điều chỉnh cho HĐ " + nz(d.inv().related().symbol()) + "-" + nz(d.inv().related().number()) + ": ";
        }
        if (JournalModel.ITEM.equals(e.line())) {
            return rel + (Integer.valueOf(3).equals(e.kind()) ? "Chiết khấu: " : "") + nz(e.name());
        }
        if (JournalModel.FEE.equals(e.line())) return "Phí (không chịu thuế): " + nz(e.name());
        if (JournalModel.VAT.equals(e.line())) {
            return "Thuế GTGT" + (e.rate() == null || e.rate().isEmpty() ? "" : " " + e.rate()) + " - HĐ "
                    + JournalEngine.stripZeros(d.inv().number());
        }
        return rel + nz(e.desc());
    }

    private static boolean hasRule(Voucher v) {
        return v.entries().stream().anyMatch(e -> e.posted() && e.ruleId() != null);
    }

    private static boolean edited(Voucher v) {
        return v.edits() != null && v.edits().sides() != null && !v.edits().sides().isEmpty();
    }

    private static LocalDate date(String iso) {
        try {
            return iso == null ? null : LocalDate.parse(iso.length() > 10 ? iso.substring(0, 10) : iso);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    /** Sheet content: optional title rows (merged across), header, body; {@code money} = 0-based numeric columns. */
    record SheetData(String name, List<String> titles, List<String> head, List<List<Object>> body, int[] widths,
                     Set<Integer> money) {
    }

    static byte[] xlsx(List<SheetData> sheets) {
        try (SXSSFWorkbook wb = new SXSSFWorkbook(200); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Font bold = wb.createFont();
            bold.setBold(true);
            CellStyle head = wb.createCellStyle();
            head.setFont(bold);
            CellStyle title = wb.createCellStyle();
            title.setFont(bold);
            CellStyle dateStyle = wb.createCellStyle();
            dateStyle.setDataFormat(wb.createDataFormat().getFormat("dd/mm/yyyy"));
            CellStyle money = wb.createCellStyle();
            money.setDataFormat(wb.createDataFormat().getFormat("#,##0.##"));
            for (SheetData s : sheets) {
                Sheet sh = wb.createSheet(s.name());
                int r = 0;
                for (String t : s.titles()) {
                    Row row = sh.createRow(r);
                    Cell c = row.createCell(0);
                    c.setCellValue(t);
                    if (r == 0) c.setCellStyle(title);
                    if (s.head().size() > 1) sh.addMergedRegion(new CellRangeAddress(r, r, 0, s.head().size() - 1));
                    r++;
                }
                Row hr = sh.createRow(r++);
                for (int i = 0; i < s.head().size(); i++) {
                    Cell c = hr.createCell(i);
                    c.setCellValue(s.head().get(i));
                    c.setCellStyle(head);
                }
                for (List<Object> line : s.body()) {
                    Row row = sh.createRow(r++);
                    for (int i = 0; i < line.size(); i++) {
                        Object v = line.get(i);
                        if (v == null || "".equals(v)) continue;
                        Cell c = row.createCell(i);
                        if (v instanceof LocalDate dt) {
                            c.setCellValue(dt);
                            c.setCellStyle(dateStyle);
                        } else if (v instanceof BigDecimal b) {
                            c.setCellValue(b.setScale(Math.max(0, Math.min(6, b.scale())), RoundingMode.HALF_UP).doubleValue());
                            c.setCellStyle(money);
                        } else if (v instanceof Number n) {
                            c.setCellValue(n.doubleValue());
                        } else {
                            c.setCellValue(String.valueOf(v));
                        }
                    }
                }
                if (s.widths() != null) {
                    for (int i = 0; i < s.widths().length; i++) sh.setColumnWidth(i, s.widths()[i] * 256);
                } else {
                    for (int i = 0; i < s.head().size(); i++) sh.setColumnWidth(i, Math.min(40, s.head().get(i).length() + 4) * 256);
                }
            }
            wb.write(out);
            wb.dispose();
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
