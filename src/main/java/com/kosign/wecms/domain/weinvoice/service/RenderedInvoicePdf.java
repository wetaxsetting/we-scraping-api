package com.kosign.wecms.domain.weinvoice.service;

import com.kosign.wecms.domain.weinvoice.repository.InvoiceDetailRepository.ItemRow;
import com.kosign.wecms.domain.weinvoice.repository.PackRepository.PackRow;
import com.kosign.wecms.domain.weinvoice.repository.PackRepository.RenderExtra;
import com.lowagie.text.Chunk;
import com.lowagie.text.Document;
import com.lowagie.text.DocumentException;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.Rectangle;
import com.lowagie.text.pdf.BaseFont;
import com.lowagie.text.pdf.PdfContentByte;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfPageEventHelper;
import com.lowagie.text.pdf.PdfWriter;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.List;

/**
 * "Bản thể hiện" of an invoice without an original PDF (UI Spec v1.1 §3.12): one common template built from the GDT
 * data WeInvoice holds (list row + XML lines when the XML is there), with a bronze double frame. Used when the engine
 * has no GDT print of the invoice ({@code invoice_xml.gdt_pdf_path}, which carries the GDT QR) — typically invoices
 * without code that GDT keeps no XML for. No QR code: the build has no QR library (record: Known Limitations).
 */
public final class RenderedInvoicePdf {

    private static final List<String> FONT_CANDIDATES = List.of(
            "C:/Windows/Fonts/times.ttf",
            "C:/Windows/Fonts/arial.ttf",
            "C:/Windows/Fonts/segoeui.ttf",
            "/usr/share/fonts/truetype/dejavu/DejaVuSerif.ttf",
            "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf");
    private static final Color BRONZE = new Color(0xA0, 0x7A, 0x3F);
    private static final Color HEAD_BG = new Color(0xF4, 0xEC, 0xDD);
    /** Web copy: {@code border-yellow-400 bg-yellow-100}. */
    private static final Color YELLOW_BG = new Color(0xFE, 0xF9, 0xC3);
    private static final Color YELLOW_BORDER = new Color(0xFA, 0xCC, 0x15);
    private static volatile BaseFont cachedFont;

    private RenderedInvoicePdf() {
    }

    public static byte[] render(PackRow r, List<ItemRow> items) {
        return render(r, items, RenderExtra.NONE);
    }

    /**
     * {@code extra} (UI Spec v1.2 C3, same as the web copy {@code InvoiceSheet}): the yellow "Thay thế / Điều chỉnh cho
     * hoá đơn …" line, the fee table ({@code DSLPhi}), "Tổng tiền phí" and "Tổng tiền chiết khấu thương mại" totals.
     * {@code null} = none.
     */
    public static byte[] render(PackRow r, List<ItemRow> items, RenderExtra extra) {
        RenderExtra x = extra == null ? RenderExtra.NONE : extra;
        BaseFont base = font();
        Font title = new Font(base, 15, Font.BOLD, BRONZE);
        Font h = new Font(base, 9.5f, Font.BOLD);
        Font n = new Font(base, 9.5f, Font.NORMAL);
        Font small = new Font(base, 8, Font.ITALIC, Color.DARK_GRAY);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document doc = new Document(PageSize.A4, 48, 48, 52, 52);
        try {
            PdfWriter w = PdfWriter.getInstance(doc, out);
            w.setPageEvent(new Frame());
            doc.addTitle(r.templateNo() + r.symbol() + " " + r.number());
            doc.addCreator("WeInvoice");
            doc.open();

            Paragraph t = new Paragraph(r.templateNo() == 2 ? "HOÁ ĐƠN BÁN HÀNG" : "HOÁ ĐƠN GIÁ TRỊ GIA TĂNG", title);
            t.setAlignment(Element.ALIGN_CENTER);
            doc.add(t);
            Paragraph sub = new Paragraph("BẢN THỂ HIỆN — không phải PDF gốc của bên phát hành", small);
            sub.setAlignment(Element.ALIGN_CENTER);
            doc.add(sub);
            Paragraph meta = new Paragraph();
            meta.setAlignment(Element.ALIGN_CENTER);
            meta.add(new Chunk("Ký hiệu mẫu số: ", h));
            meta.add(new Chunk(String.valueOf(r.templateNo()), n));
            meta.add(new Chunk("    Ký hiệu: ", h));
            meta.add(new Chunk(nz(r.symbol()), n));
            meta.add(new Chunk("    Số: ", h));
            meta.add(new Chunk(String.valueOf(r.number()), n));
            meta.add(new Chunk("    Ngày lập: ", h));
            meta.add(new Chunk(PdfPackNames.dmy(r.issueDate()).replace('-', '/'), n));
            meta.setSpacingBefore(6);
            doc.add(meta);
            if (r.cqtCode() != null && !r.cqtCode().isBlank()) {
                Paragraph cqt = new Paragraph();
                cqt.setAlignment(Element.ALIGN_CENTER);
                cqt.add(new Chunk("Mã của cơ quan thuế: ", h));
                cqt.add(new Chunk(r.cqtCode(), n));
                doc.add(cqt);
            }
            String rel = relatedLine(x.related());
            if (rel != null) {
                PdfPTable box = new PdfPTable(1);
                box.setWidthPercentage(100);
                box.setSpacingBefore(6);
                PdfPCell c = new PdfPCell(new Phrase(rel, n));
                c.setHorizontalAlignment(Element.ALIGN_CENTER);
                c.setBackgroundColor(YELLOW_BG);
                c.setBorderColor(YELLOW_BORDER);
                c.setPadding(4);
                box.addCell(c);
                doc.add(box);
            }

            PdfPTable parties = new PdfPTable(1);
            parties.setWidthPercentage(100);
            parties.setSpacingBefore(10);
            parties.addCell(party("Đơn vị bán hàng", r.sellerName(), r.sellerTaxId(), r.sellerAddress(), h, n));
            parties.addCell(party("Người mua hàng", r.buyerName(), r.buyerTaxId(), r.buyerAddress(), h, n));
            doc.add(parties);

            PdfPTable table = new PdfPTable(new float[]{5, 40, 9, 10, 14, 16, 9});
            table.setWidthPercentage(100);
            table.setSpacingBefore(10);
            table.setHeaderRows(1);
            for (String head : List.of("STT", "Tên hàng hoá, dịch vụ", "ĐVT", "Số lượng", "Đơn giá", "Thành tiền", "Thuế suất")) {
                PdfPCell c = new PdfPCell(new Phrase(head, h));
                c.setHorizontalAlignment(Element.ALIGN_CENTER);
                c.setBackgroundColor(HEAD_BG);
                c.setPadding(4);
                table.addCell(c);
            }
            if (items == null || items.isEmpty()) {
                PdfPCell c = new PdfPCell(new Phrase(InvoiceWorkbook.NO_LINES, small));
                c.setColspan(7);
                c.setPadding(6);
                c.setHorizontalAlignment(Element.ALIGN_CENTER);
                table.addCell(c);
            } else {
                int i = 0;
                for (ItemRow it : items) {
                    boolean discount = it.lineKind() != null && it.lineKind() == 3;
                    table.addCell(cell(String.valueOf(++i), n, Element.ALIGN_CENTER));
                    table.addCell(cell(nz(it.name()) + (discount ? " (chiết khấu)" : ""), n, Element.ALIGN_LEFT));
                    table.addCell(cell(nz(it.unit()), n, Element.ALIGN_CENTER));
                    table.addCell(cell(decimal6(it.qty()), n, Element.ALIGN_RIGHT));
                    table.addCell(cell(decimal6(it.price()), n, Element.ALIGN_RIGHT));
                    BigDecimal amount = it.amount() == null ? null : discount ? it.amount().abs().negate() : it.amount();
                    table.addCell(cell(money(amount), n, Element.ALIGN_RIGHT));
                    table.addCell(cell(InvoiceWorkbook.rateLabel(it.vatRate()), n, Element.ALIGN_CENTER));
                }
            }
            doc.add(table);

            if (!x.fees().isEmpty()) {
                PdfPTable fees = new PdfPTable(new float[]{10, 60, 30});
                fees.setWidthPercentage(62);
                fees.setHorizontalAlignment(Element.ALIGN_RIGHT);
                fees.setSpacingBefore(6);
                for (String head : List.of("STT", "Tên loại phí", "Tiền phí")) {
                    PdfPCell c = new PdfPCell(new Phrase(head, h));
                    c.setHorizontalAlignment(Element.ALIGN_CENTER);
                    c.setBackgroundColor(HEAD_BG);
                    c.setPadding(4);
                    fees.addCell(c);
                }
                int i = 0;
                for (RenderExtra.Fee f : x.fees()) {
                    fees.addCell(cell(String.valueOf(++i), n, Element.ALIGN_CENTER));
                    fees.addCell(cell(nz(f.name()), n, Element.ALIGN_LEFT));
                    fees.addCell(cell(money(f.amount()), n, Element.ALIGN_RIGHT));
                }
                doc.add(fees);
            }

            PdfPTable totals = new PdfPTable(new float[]{70, 30});
            totals.setWidthPercentage(100);
            totals.setSpacingBefore(6);
            totalRow(totals, "Cộng tiền hàng (" + r.currency() + "):", r.preTax(), h, n);
            totalRow(totals, "Tiền thuế GTGT:", r.tax(), h, n);
            BigDecimal fee = feeOf(x);
            if (nonZero(fee)) totalRow(totals, "Tổng tiền phí:", fee, h, n);
            if (nonZero(x.tradeDiscount())) totalRow(totals, "Tổng tiền chiết khấu thương mại:", x.tradeDiscount(), h, n);
            totalRow(totals, "Tổng tiền thanh toán:", r.total(), h, h);
            doc.add(totals);

            Paragraph foot = new Paragraph();
            foot.setSpacingBefore(14);
            foot.add(new Chunk("Bản thể hiện do WeInvoice dựng từ dữ liệu hoá đơn điện tử của Cục Thuế để tra cứu, lưu trữ "
                    + "và đối chiếu; không thay thế hoá đơn gốc của bên phát hành.", small));
            if (r.providerName() != null || r.lookupUrl() != null || r.lookupCode() != null) {
                foot.add(Chunk.NEWLINE);
                StringBuilder s = new StringBuilder("Tra cứu bản gốc");
                if (r.providerName() != null) s.append(" — ").append(r.providerName());
                if (r.lookupUrl() != null) s.append(": ").append(r.lookupUrl());
                if (r.lookupCode() != null) s.append("  Mã tra cứu: ").append(r.lookupCode());
                foot.add(new Chunk(s.toString(), small));
            }
            doc.add(foot);
            doc.close();
        } catch (DocumentException e) {
            throw new IllegalStateException("rendered invoice PDF: " + e.getMessage(), e);
        }
        return out.toByteArray();
    }

    private static PdfPCell party(String label, String name, String taxId, String address, Font h, Font n) {
        Paragraph p = new Paragraph();
        p.add(new Chunk(label + ": ", h));
        p.add(new Chunk(nz(name), n));
        p.add(Chunk.NEWLINE);
        p.add(new Chunk("Mã số thuế: ", h));
        p.add(new Chunk(nz(taxId), n));
        if (address != null && !address.isBlank()) {
            p.add(Chunk.NEWLINE);
            p.add(new Chunk("Địa chỉ: ", h));
            p.add(new Chunk(address, n));
        }
        PdfPCell c = new PdfPCell(p);
        c.setBorder(Rectangle.BOTTOM);
        c.setBorderColor(new Color(0xD8, 0xC8, 0xA8));
        c.setPaddingBottom(6);
        c.setPaddingTop(4);
        return c;
    }

    private static PdfPCell cell(String text, Font f, int align) {
        PdfPCell c = new PdfPCell(new Phrase(text, f));
        c.setHorizontalAlignment(align);
        c.setPadding(3);
        return c;
    }

    private static void totalRow(PdfPTable t, String label, BigDecimal value, Font h, Font v) {
        PdfPCell l = new PdfPCell(new Phrase(label, h));
        l.setBorder(Rectangle.NO_BORDER);
        l.setHorizontalAlignment(Element.ALIGN_RIGHT);
        PdfPCell r = new PdfPCell(new Phrase(money(value), v));
        r.setBorder(Rectangle.NO_BORDER);
        r.setHorizontalAlignment(Element.ALIGN_RIGHT);
        t.addCell(l);
        t.addCell(r);
    }

    static String money(BigDecimal v) {
        return format(v, "#,##0.##");
    }

    /** Quantity / unit price as on the XML: up to 6 decimals (UI Spec v1.2 §3.14, web {@code fmtQty / fmtPrice}). */
    static String decimal6(BigDecimal v) {
        return format(v, "#,##0.######");
    }

    private static String format(BigDecimal v, String pattern) {
        if (v == null) return "";
        DecimalFormatSymbols sy = new DecimalFormatSymbols();
        sy.setGroupingSeparator('.');
        sy.setDecimalSeparator(',');
        return new DecimalFormat(pattern, sy).format(v);
    }

    /** Fee total: the loaded total (XML Σ DSLPhi, else GDT {@code tgtphi}), else Σ fee lines (web {@code feeOf}). */
    private static BigDecimal feeOf(RenderExtra x) {
        if (x.fee() != null) return x.fee();
        BigDecimal sum = null;
        for (RenderExtra.Fee f : x.fees()) {
            if (f.amount() != null) sum = sum == null ? f.amount() : sum.add(f.amount());
        }
        return sum;
    }

    private static boolean nonZero(BigDecimal v) {
        return v != null && v.signum() != 0;
    }

    /**
     * Yellow line of the copy (web {@code relatedLineText}): "Thay thế cho / Điều chỉnh cho hoá đơn Mẫu số … Ký hiệu …
     * Số … ngày dd/mm/yyyy" (+ " — note"). Kept in Vietnamese — it reproduces the legal document. Null when the invoice
     * names no original.
     */
    static String relatedLine(RenderExtra.Related rel) {
        if (rel == null || rel.relation() == null) return null;
        List<String> parts = new ArrayList<>();
        parts.add(("adjusts".equals(rel.relation()) ? "Điều chỉnh cho" : "Thay thế cho") + " hoá đơn");
        if (!blank(rel.templateNo())) parts.add("Mẫu số " + rel.templateNo().trim());
        if (!blank(rel.symbol())) parts.add("Ký hiệu " + rel.symbol().trim());
        if (!blank(rel.number())) parts.add("Số " + rel.number().trim());
        if (!blank(rel.issueDate())) parts.add("ngày " + dateVi(rel.issueDate().trim()));
        return String.join(" ", parts) + (blank(rel.note()) ? "" : " — " + rel.note().trim());
    }

    /** ISO date (or date-time) → dd/mm/yyyy; anything else as written. */
    private static String dateVi(String s) {
        return s.matches("\\d{4}-\\d{2}-\\d{2}.*") ? PdfPackNames.dmy(s).replace('-', '/') : s;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    /** Bronze double frame on every page. */
    private static final class Frame extends PdfPageEventHelper {
        @Override
        public void onEndPage(PdfWriter writer, Document document) {
            PdfContentByte cb = writer.getDirectContentUnder();
            Rectangle page = document.getPageSize();
            cb.saveState();
            cb.setColorStroke(BRONZE);
            cb.setLineWidth(1.6f);
            cb.rectangle(22, 22, page.getWidth() - 44, page.getHeight() - 44);
            cb.stroke();
            cb.setLineWidth(0.6f);
            cb.rectangle(27, 27, page.getWidth() - 54, page.getHeight() - 54);
            cb.stroke();
            cb.restoreState();
        }
    }

    private static BaseFont font() {
        BaseFont f = cachedFont;
        if (f != null) return f;
        synchronized (RenderedInvoicePdf.class) {
            if (cachedFont != null) return cachedFont;
            for (String path : FONT_CANDIDATES) {
                if (new File(path).isFile()) {
                    try {
                        cachedFont = BaseFont.createFont(path, BaseFont.IDENTITY_H, BaseFont.EMBEDDED);
                        return cachedFont;
                    } catch (Exception ignored) {
                        // try the next candidate
                    }
                }
            }
            try {
                cachedFont = BaseFont.createFont(BaseFont.HELVETICA, BaseFont.WINANSI, BaseFont.NOT_EMBEDDED);
            } catch (Exception e) {
                throw new IllegalStateException("no PDF font available", e);
            }
            return cachedFont;
        }
    }
}
