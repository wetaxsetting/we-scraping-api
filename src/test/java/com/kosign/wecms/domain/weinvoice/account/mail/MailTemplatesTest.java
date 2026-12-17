package com.kosign.wecms.domain.weinvoice.account.mail;

import com.kosign.wecms.domain.weinvoice.config.WeInvoiceDb;
import com.kosign.wecms.domain.weinvoice.config.WeInvoiceMailProperties;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

/** The 8 system e-mails of UI Spec v1.4 §3.24 and their rendering. */
class MailTemplatesTest {

    private static final String BASE = "https://winv.example.vn";

    @Test
    void everySubjectStartsWithTheBrand() {
        List<MailTemplate> all = List.of(
                MailTemplates.verify(BASE, "An", "ketoan01", "123456", 10),
                MailTemplates.welcome(BASE, "An", "ketoan01", "an***@ex.vn", LocalDate.of(2026, 12, 30), null),
                MailTemplates.forgotId(BASE, "0901234567", List.of(new MailTemplates.IdLine("ketoan01", false, "20261201000000"))),
                MailTemplates.reset("An", "ketoan01", "654321", 15, 5),
                MailTemplates.changed(BASE, "An", "ketoan01", "Chrome · Windows", true),
                MailTemplates.locked(BASE, "An", "ketoan01", Instant.now(), "Chrome", 5),
                MailTemplates.invite("Bình", "An", "Công ty A", List.of("0101243150"), List.of("Xem hoá đơn"), BASE + "/invite/?t=x"),
                MailTemplates.trialEnding(BASE, "An", "ketoan01", LocalDate.of(2026, 12, 30), 3));
        assertThat(all).allSatisfy(t -> assertThat(t.subject()).startsWith("[WeInvoice] "));
        assertThat(all).extracting(MailTemplate::code).doesNotHaveDuplicates().hasSize(8);
    }

    @Test
    void verify_carriesTheCodeAndTheVerifyLink() {
        MailRenderer.Rendered r = MailRenderer.render(MailTemplates.verify(BASE, "An", "ketoan01", "123456", 10), null, null);
        assertThat(r.html()).contains("123456").contains(BASE + "/signup/?verify=ketoan01&amp;code=123456");
        assertThat(r.text()).contains("123456").contains(BASE + "/signup/?verify=ketoan01&code=123456").contains("10 phút");
    }

    @Test
    void welcome_showsNoLimitWhenMaxMstIsUnset() {
        MailRenderer.Rendered r = MailRenderer.render(
                MailTemplates.welcome(BASE, "An", "ketoan01", "a*@b*.vn", LocalDate.of(2026, 12, 30), null), null, null);
        assertThat(r.text()).contains("Không giới hạn").contains("30/12/2026").contains(BASE + "/login/?id=ketoan01");
    }

    @Test
    void forgotId_masksThePhone_andListsTheIds() {
        MailRenderer.Rendered r = MailRenderer.render(MailTemplates.forgotId(BASE, "0901234567", List.of(
                new MailTemplates.IdLine("ketoan01", false, "20261201000000"),
                new MailTemplates.IdLine("ketoan02", true, "20261205000000"))), null, null);
        assertThat(r.text()).contains("0901 xxx 567").contains("ketoan01: Chủ tài khoản · tạo ngày 01/12/2026")
                .contains("ketoan02: Tài khoản con · tạo ngày 05/12/2026").doesNotContain("0901234567");
    }

    @Test
    void renderer_escapesUserText_andShowsTheFooter() {
        MailRenderer.Rendered r = MailRenderer.render(
                MailTemplates.reset("<script>x</script>", "ketoan01", "654321", 15, 5), "hotro@example.vn", "1900 0000");
        assertThat(r.html()).doesNotContain("<script>").contains("&lt;script&gt;");
        assertThat(r.text()).contains("Đây là email tự động").contains("hotro@example.vn").contains("Hotline 1900 0000")
                .contains("Hệ sinh thái Webcash");
        MailRenderer.Rendered noContact = MailRenderer.render(MailTemplates.reset("An", "k", "1", 15, 5), null, null);
        assertThat(noContact.text()).doesNotContain("Hỗ trợ:");
    }

    @Test
    void unconfiguredSmtp_answersNotConfigured_withoutSending() {
        WeInvoiceDb db = mock(WeInvoiceDb.class);
        WeInvoiceMailProperties props = new WeInvoiceMailProperties("${WECMS_WEINVOICE_SMTP_HOST}", null, "", "", null, "", "", "");
        WeInvoiceMailer mailer = new WeInvoiceMailer(props, db);

        assertThat(props.configured()).isFalse();
        WeInvoiceMailer.MailResult res = mailer.send(null, "u", MailTemplates.reset("An", "k", "1", 15, 5));
        assertThat(res.sent()).isFalse();
        assertThat(res.error()).isEqualTo("not_configured");
        verifyNoInteractions(db);   // no recipient → nothing logged either
    }

    @Test
    void mailPropertiesNeverPrintThePassword() {
        WeInvoiceMailProperties props = new WeInvoiceMailProperties("smtp.example.vn", 587, "u", "s3cret", true, "a@b.vn", null, null);
        assertThat(props.toString()).doesNotContain("s3cret");
        assertThat(props.configured()).isTrue();
    }
}
