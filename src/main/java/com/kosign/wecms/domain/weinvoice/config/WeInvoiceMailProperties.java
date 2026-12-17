package com.kosign.wecms.domain.weinvoice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * System e-mail of WeInvoice (UI Spec v1.4 §3.24) — bound from {@code wecms.weinvoice.mail-sender.*}.
 *
 * <p><b>Optional.</b> Every value may be blank (keys-only {@code .env} templates); a blank / unresolved host or
 * sender address means "no e-mail is sent": the account flows still run and answer {@code mail.sent = false,
 * error = not_configured}, so the screen says the e-mail could not be sent. The SMTP password never leaves the
 * server and is never printed.
 */
@ConfigurationProperties(prefix = "wecms.weinvoice.mail-sender")
public record WeInvoiceMailProperties(
        String host,
        Integer port,
        String username,
        String password,
        Boolean starttls,
        /** Sender address, e.g. {@code WeInvoice <no-reply@example.vn>}. */
        String from,
        /** Shown in the e-mail footer; blank = not shown. */
        String supportEmail,
        /** Shown in the e-mail footer; blank = not shown. */
        String hotline) {

    public WeInvoiceMailProperties {
        host = clean(host);
        username = clean(username);
        password = clean(password);
        from = clean(from);
        supportEmail = clean(supportEmail);
        hotline = clean(hotline);
        if (port != null && port <= 0) port = null;
        starttls = Boolean.TRUE.equals(starttls);
    }

    /** SMTP host and sender are set. */
    public boolean configured() {
        return host != null && from != null;
    }

    /** Blank or an unresolved {@code ${VAR}} placeholder → null. */
    private static String clean(String v) {
        if (v == null || v.isBlank() || v.startsWith("${")) return null;
        return v.trim();
    }

    @Override
    public String toString() {
        return "WeInvoiceMailProperties[host=" + host + ", port=" + port + ", username=" + username
                + ", password=" + (password == null ? "<unset>" : "***") + ", starttls=" + starttls + ", from=" + from + "]";
    }
}
