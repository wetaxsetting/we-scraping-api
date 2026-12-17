package com.kosign.wecms.domain.weinvoice.account.mail;

import com.kosign.wecms.domain.weinvoice.common.WeInvoiceTime;
import com.kosign.wecms.domain.weinvoice.config.WeInvoiceDb;
import com.kosign.wecms.domain.weinvoice.config.WeInvoiceMailProperties;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Properties;

/**
 * Sends WeInvoice system e-mail through SMTP from the server (UI Spec v1.4 §3.24): one recipient per message,
 * HTML + plain text, per-recipient rate limit, every attempt logged to {@code winv_mail_send_log} (template code,
 * recipient, result — never the body or a code).
 *
 * <p>Never throws: the caller gets a {@link MailResult} and the screen says "Chưa gửi được email: …" when it failed.
 */
@Slf4j
@Service
public class WeInvoiceMailer {

    /** At most this many system e-mails to one address per {@link #WINDOW_MINUTES}. */
    static final int MAX_PER_WINDOW = 10;
    static final int WINDOW_MINUTES = 60;
    private static final DateTimeFormatter DTM_14 = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private final WeInvoiceMailProperties props;
    private final WeInvoiceDb db;
    private volatile JavaMailSenderImpl sender;

    public WeInvoiceMailer(WeInvoiceMailProperties props, WeInvoiceDb db) {
        this.props = props;
        this.db = db;
    }

    /** Outcome of one send. {@code error}: {@code not_configured}, {@code rate_limited} or a short SMTP reason. */
    public record MailResult(boolean sent, String error) {
        public static MailResult ok() {
            return new MailResult(true, null);
        }

        public static MailResult failed(String error) {
            return new MailResult(false, error);
        }
    }

    public boolean configured() {
        return props.configured();
    }

    public MailResult send(String to, String userId, MailTemplate template) {
        if (!props.configured()) {
            log(to, template.code(), userId, false, "not_configured");
            return MailResult.failed("not_configured");
        }
        if (to == null || to.isBlank()) return MailResult.failed("no_recipient");
        if (recentCount(to) >= MAX_PER_WINDOW) {
            log.warn("WeInvoice mail {} to a recipient skipped: rate limit", template.code());
            log(to, template.code(), userId, false, "rate_limited");
            return MailResult.failed("rate_limited");
        }
        MailRenderer.Rendered r = MailRenderer.render(template, props.supportEmail(), props.hotline());
        try {
            JavaMailSenderImpl s = sender();
            MimeMessage msg = s.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(msg, true, StandardCharsets.UTF_8.name());
            helper.setFrom(new InternetAddress(props.from()));
            helper.setTo(to.trim());
            helper.setSubject(r.subject());
            helper.setText(r.text(), r.html());
            s.send(msg);
            log(to, template.code(), userId, true, null);
            return MailResult.ok();
        } catch (MessagingException | MailException e) {
            String reason = shortReason(e);
            log.warn("WeInvoice mail {} failed: {}", template.code(), reason);
            log(to, template.code(), userId, false, reason);
            return MailResult.failed(reason);
        }
    }

    /** True when a {@code tmplCd} e-mail was already sent successfully to {@code userId} (trial reminder: once). */
    public boolean alreadySent(String tmplCd, String userId) {
        Integer n = db.jdbc().queryForObject(db.sql("""
                        SELECT count(*) FROM {app}.winv_mail_send_log WHERE tmpl_cd = :t AND user_id = :u AND ok_yn = 'Y'
                        """), new MapSqlParameterSource("t", tmplCd).addValue("u", userId), Integer.class);
        return n != null && n > 0;
    }

    private int recentCount(String to) {
        String since = OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(WINDOW_MINUTES).format(DTM_14);
        Integer n = db.jdbc().queryForObject(db.sql("""
                        SELECT count(*) FROM {app}.winv_mail_send_log
                         WHERE lower(rcpt_eml) = lower(:to) AND send_dtm >= :since AND ok_yn = 'Y'
                        """), new MapSqlParameterSource("to", to.trim()).addValue("since", since), Integer.class);
        return n == null ? 0 : n;
    }

    private void log(String to, String tmpl, String userId, boolean ok, String err) {
        if (to == null || to.isBlank()) return;
        try {
            db.jdbc().update(db.sql("""
                            INSERT INTO {app}.winv_mail_send_log (rcpt_eml, tmpl_cd, user_id, ok_yn, err_msg, send_dtm)
                            VALUES (:to, :t, :u, :ok, :err, :now)
                            """),
                    new MapSqlParameterSource("to", to.trim()).addValue("t", tmpl).addValue("u", userId)
                            .addValue("ok", ok ? "Y" : "N").addValue("err", err == null ? null : truncate(err, 300))
                            .addValue("now", WeInvoiceTime.nowDtm()));
        } catch (DataAccessException e) {
            log.warn("winv_mail_send_log write failed: {}", e.getMostSpecificCause().getMessage());
        }
    }

    private JavaMailSenderImpl sender() {
        JavaMailSenderImpl s = sender;
        if (s != null) return s;
        synchronized (this) {
            if (sender == null) {
                JavaMailSenderImpl n = new JavaMailSenderImpl();
                n.setHost(props.host());
                n.setPort(props.port() == null ? (props.starttls() ? 587 : 25) : props.port());
                n.setDefaultEncoding(StandardCharsets.UTF_8.name());
                if (props.username() != null) {
                    n.setUsername(props.username());
                    n.setPassword(props.password());
                }
                Properties p = n.getJavaMailProperties();
                p.put("mail.smtp.auth", String.valueOf(props.username() != null));
                p.put("mail.smtp.starttls.enable", String.valueOf(props.starttls()));
                p.put("mail.smtp.starttls.required", String.valueOf(props.starttls()));
                if (Integer.valueOf(465).equals(props.port())) p.put("mail.smtp.ssl.enable", "true");
                p.put("mail.smtp.connectiontimeout", "10000");
                p.put("mail.smtp.timeout", "15000");
                p.put("mail.smtp.writetimeout", "15000");
                sender = n;
            }
            return sender;
        }
    }

    /** A short reason for the screen: exception class + first line, never a stack trace or a credential. */
    static String shortReason(Exception e) {
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) root = root.getCause();
        String m = root.getMessage();
        String first = m == null ? root.getClass().getSimpleName() : m.lines().findFirst().orElse("").trim();
        return truncate(first.isEmpty() ? root.getClass().getSimpleName() : first, 160);
    }

    private static String truncate(String s, int n) {
        return s.length() <= n ? s : s.substring(0, n);
    }
}
