package com.kosign.wecms.domain.weinvoice.account.mail;

import java.util.List;

/**
 * One system e-mail before rendering (UI Spec v1.4 §3.24, wording from the spec's {@code authAccounts.ts › T}).
 * Text in blocks is plain text: the renderer escapes it. {@link Bold} marks the parts the spec prints in bold.
 *
 * @param code     template code written to {@code winv_mail_send_log.tmpl_cd} (never the body)
 * @param subject  starts with {@code [WeInvoice]}
 */
public record MailTemplate(String code, String subject, String greeting, List<Block> blocks) {

    /** A piece of a paragraph: plain or bold. */
    public sealed interface Span permits Plain, Bold {
        String text();
    }

    public record Plain(String text) implements Span {
    }

    public record Bold(String text) implements Span {
    }

    public sealed interface Block permits Para, Code, KeyValues, Items, ButtonLink, Note {
    }

    /** Paragraph made of spans; an optional trailing link (text, href) for "Quên mật khẩu"-style inline links. */
    public record Para(List<Span> spans) implements Block {
        public static Para of(Object... parts) {
            return new Para(java.util.Arrays.stream(parts)
                    .map(p -> p instanceof Span s ? s : new Plain(String.valueOf(p))).toList());
        }
    }

    /** The big 6-digit code. */
    public record Code(String code) implements Block {
    }

    /** Two-column table; a value may be bold. */
    public record KeyValues(List<KeyValue> rows) implements Block {
    }

    public record KeyValue(String key, String value, boolean bold) {
    }

    public record Items(List<String> items, boolean ordered) implements Block {
    }

    public record ButtonLink(String label, String href) implements Block {
    }

    /** Grey small text. */
    public record Note(String text) implements Block {
    }

    public static Bold b(String text) {
        return new Bold(text);
    }
}
