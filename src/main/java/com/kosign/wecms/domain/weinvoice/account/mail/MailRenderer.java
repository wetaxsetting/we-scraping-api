package com.kosign.wecms.domain.weinvoice.account.mail;

import com.kosign.wecms.domain.weinvoice.account.mail.MailTemplate.Bold;
import com.kosign.wecms.domain.weinvoice.account.mail.MailTemplate.ButtonLink;
import com.kosign.wecms.domain.weinvoice.account.mail.MailTemplate.Code;
import com.kosign.wecms.domain.weinvoice.account.mail.MailTemplate.Items;
import com.kosign.wecms.domain.weinvoice.account.mail.MailTemplate.KeyValue;
import com.kosign.wecms.domain.weinvoice.account.mail.MailTemplate.KeyValues;
import com.kosign.wecms.domain.weinvoice.account.mail.MailTemplate.Note;
import com.kosign.wecms.domain.weinvoice.account.mail.MailTemplate.Para;
import com.kosign.wecms.domain.weinvoice.account.mail.MailTemplate.Span;
import org.springframework.web.util.HtmlUtils;

/**
 * Renders a {@link MailTemplate} to HTML and plain text (§3.24: both parts). Every text is escaped; the only
 * markup is the renderer's own. Footer: automatic e-mail notice · support e-mail / hotline when configured ·
 * Webcash ecosystem.
 */
public final class MailRenderer {

    private static final String BRAND = "#0060b9";

    private MailRenderer() {
    }

    public record Rendered(String subject, String html, String text) {
    }

    public static Rendered render(MailTemplate t, String supportEmail, String hotline) {
        StringBuilder h = new StringBuilder();
        StringBuilder x = new StringBuilder();
        h.append("<!DOCTYPE html><html><body style=\"margin:0;background:#f4f6f8;font-family:Arial,Helvetica,sans-serif;color:#1f2937\">")
                .append("<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\"><tr><td align=\"center\" style=\"padding:24px 12px\">")
                .append("<table role=\"presentation\" width=\"600\" cellpadding=\"0\" cellspacing=\"0\" style=\"max-width:600px;background:#ffffff;border-radius:8px\">")
                .append("<tr><td style=\"background:#0b2545;color:#ffffff;padding:16px 24px;font-size:18px;font-weight:bold;border-radius:8px 8px 0 0\">WeInvoice</td></tr>")
                .append("<tr><td style=\"padding:24px;font-size:14px;line-height:1.6\">");
        h.append("<p style=\"margin:0 0 12px\">").append(esc(t.greeting())).append("</p>");
        x.append(t.greeting()).append("\n\n");
        for (MailTemplate.Block b : t.blocks()) {
            switch (b) {
                case Para p -> {
                    h.append("<p style=\"margin:0 0 12px\">");
                    StringBuilder line = new StringBuilder();
                    for (Span s : p.spans()) {
                        if (s instanceof Bold) h.append("<b>").append(esc(s.text())).append("</b>");
                        else h.append(esc(s.text()));
                        line.append(s.text());
                    }
                    h.append("</p>");
                    x.append(line).append("\n\n");
                }
                case Code c -> {
                    h.append("<p style=\"margin:8px 0 16px;font-size:28px;font-weight:bold;letter-spacing:8px;color:").append(BRAND)
                            .append("\">").append(esc(c.code())).append("</p>");
                    x.append("    ").append(c.code()).append("\n\n");
                }
                case KeyValues kv -> {
                    h.append("<table role=\"presentation\" cellpadding=\"0\" cellspacing=\"0\" style=\"margin:0 0 12px;border-collapse:collapse\">");
                    for (KeyValue r : kv.rows()) {
                        h.append("<tr><td style=\"padding:4px 16px 4px 0;color:#6b7280;white-space:nowrap\">").append(esc(r.key()))
                                .append("</td><td style=\"padding:4px 0\">")
                                .append(r.bold() ? "<b>" + esc(r.value()) + "</b>" : esc(r.value())).append("</td></tr>");
                        x.append(r.key()).append(": ").append(r.value()).append('\n');
                    }
                    h.append("</table>");
                    x.append('\n');
                }
                case Items it -> {
                    String tag = it.ordered() ? "ol" : "ul";
                    h.append('<').append(tag).append(" style=\"margin:0 0 12px;padding-left:20px\">");
                    int n = 1;
                    for (String s : it.items()) {
                        h.append("<li>").append(esc(s)).append("</li>");
                        x.append(it.ordered() ? (n++) + ". " : "- ").append(s).append('\n');
                    }
                    h.append("</").append(tag).append('>');
                    x.append('\n');
                }
                case ButtonLink bl -> {
                    h.append("<p style=\"margin:8px 0 16px\"><a href=\"").append(esc(bl.href()))
                            .append("\" style=\"display:inline-block;background:").append(BRAND)
                            .append(";color:#ffffff;text-decoration:none;padding:10px 20px;border-radius:6px;font-weight:bold\">")
                            .append(esc(bl.label())).append("</a></p>");
                    x.append(bl.label()).append(": ").append(bl.href()).append("\n\n");
                }
                case Note nt -> {
                    h.append("<p style=\"margin:0 0 12px;color:#6b7280;font-size:12px\">").append(esc(nt.text())).append("</p>");
                    x.append(nt.text()).append("\n\n");
                }
            }
        }
        h.append("</td></tr><tr><td style=\"padding:16px 24px;border-top:1px solid #e5e7eb;color:#6b7280;font-size:12px;line-height:1.5\">");
        String auto = "Đây là email tự động, vui lòng không trả lời.";
        h.append(esc(auto)).append("<br>");
        x.append("--\n").append(auto).append('\n');
        String contact = contact(supportEmail, hotline);
        if (contact != null) {
            h.append(esc(contact)).append("<br>");
            x.append(contact).append('\n');
        }
        String eco = "WeInvoice · Hệ sinh thái Webcash";
        h.append(esc(eco)).append("</td></tr></table></td></tr></table></body></html>");
        x.append(eco).append('\n');
        return new Rendered(t.subject(), h.toString(), x.toString());
    }

    private static String contact(String supportEmail, String hotline) {
        if (supportEmail == null && hotline == null) return null;
        StringBuilder s = new StringBuilder("Hỗ trợ: ");
        if (supportEmail != null) s.append(supportEmail);
        if (supportEmail != null && hotline != null) s.append(" · ");
        if (hotline != null) s.append("Hotline ").append(hotline);
        return s.toString();
    }

    private static String esc(String s) {
        return s == null ? "" : HtmlUtils.htmlEscape(s, "UTF-8");
    }
}
