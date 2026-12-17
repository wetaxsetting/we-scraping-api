package com.kosign.wecms.domain.weinvoice.account.mail;

import com.kosign.wecms.domain.weinvoice.account.mail.MailTemplate.ButtonLink;
import com.kosign.wecms.domain.weinvoice.account.mail.MailTemplate.Code;
import com.kosign.wecms.domain.weinvoice.account.mail.MailTemplate.Items;
import com.kosign.wecms.domain.weinvoice.account.mail.MailTemplate.KeyValue;
import com.kosign.wecms.domain.weinvoice.account.mail.MailTemplate.KeyValues;
import com.kosign.wecms.domain.weinvoice.account.mail.MailTemplate.Note;
import com.kosign.wecms.domain.weinvoice.account.mail.MailTemplate.Para;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

import static com.kosign.wecms.domain.weinvoice.account.mail.MailTemplate.b;

/**
 * The 8 system e-mails of UI Spec v1.4 §3.24 (C1–C8). Wording follows the spec's {@code authAccounts.ts › T};
 * links point at the web app ({@code wecms.weinvoice.web-base-url}). Codes and links appear only here — never on
 * a screen or in a log.
 */
public final class MailTemplates {

    public static final String VERIFY = "VERIFY";
    public static final String WELCOME = "WELCOME";
    public static final String FORGOT_ID = "FORGOT_ID";
    public static final String RESET = "RESET";
    public static final String CHANGED = "PW_CHANGED";
    public static final String LOCKED = "LOCKED";
    public static final String INVITE = "INVITE";
    public static final String TRIAL = "TRIAL_ENDING";

    static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm dd/MM/yyyy").withZone(VN);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private MailTemplates() {
    }

    /** One account line in "Quên ID": login id, owner/sub, creation day (UTC yyyyMMddHHmmss). */
    public record IdLine(String loginId, boolean sub, String regDtm) {
    }

    public static MailTemplate verify(String base, String name, String loginId, String code, int minutes) {
        return new MailTemplate(VERIFY, "[WeInvoice] Mã xác thực đăng ký tài khoản", "Chào " + name + ",", List.of(
                Para.of("Cảm ơn bạn đã đăng ký WeInvoice. Để kích hoạt tài khoản ", b(loginId),
                        ", vui lòng nhập mã xác thực dưới đây vào màn hình đăng ký:"),
                new Code(code),
                Para.of("Mã có hiệu lực trong ", b(minutes + " phút"),
                        " và chỉ dùng được một lần. Bạn cũng có thể bấm nút bên dưới để xác thực ngay:"),
                new ButtonLink("Xác thực email", base + "/signup/?verify=" + enc(loginId) + "&code=" + code),
                new Note("Nếu bạn không đăng ký WeInvoice, hãy bỏ qua email này. Tài khoản sẽ không được kích hoạt nếu chưa xác thực.")));
    }

    /**
     * @param trialEnd  last trial day, or null when the account is not on trial
     * @param maxMst    MST limit, or null = no limit (the user's 2026-11-16 decision; the spec prints 5)
     */
    public static MailTemplate welcome(String base, String name, String loginId, String maskedEmail,
                                       LocalDate trialEnd, Integer maxMst) {
        List<KeyValue> kv = new java.util.ArrayList<>(List.of(
                new KeyValue("ID đăng nhập", loginId, true),
                new KeyValue("Email", maskedEmail, false)));
        if (trialEnd != null) kv.add(new KeyValue("Gói dịch vụ", "Dùng thử 14 ngày (đến hết " + trialEnd.format(DAY) + ")", false));
        kv.add(new KeyValue("Số MST tối đa", maxMst == null ? "Không giới hạn" : String.valueOf(maxMst), false));
        return new MailTemplate(WELCOME, "[WeInvoice] Chào mừng bạn đến với WeInvoice", "Chào " + name + ",", List.of(
                Para.of("Tài khoản WeInvoice của bạn đã được kích hoạt thành công."),
                new KeyValues(kv),
                Para.of("Bắt đầu chỉ với 3 bước:"),
                new Items(List.of("Thêm MST và kết nối tài khoản Cục Thuế", "Đồng bộ hoá đơn mua vào, bán ra",
                        "Tải XML / PDF, xuất Excel cho kế toán"), true),
                new ButtonLink("Đăng nhập WeInvoice", base + "/login/?id=" + enc(loginId))));
    }

    public static MailTemplate forgotId(String base, String phone, List<IdLine> accounts) {
        List<KeyValue> kv = accounts.stream()
                .map(a -> new KeyValue(a.loginId(), (a.sub() ? "Tài khoản con" : "Chủ tài khoản") + " · tạo ngày " + day(a.regDtm()), false))
                .toList();
        return new MailTemplate(FORGOT_ID, "[WeInvoice] ID đăng nhập của bạn", "Chào bạn,", List.of(
                Para.of("Chúng tôi nhận được yêu cầu tìm ID đăng nhập cho số điện thoại ", b(maskPhone(phone)),
                        " lúc " + now() + ". Các ID dùng email này và số điện thoại trên:"),
                new KeyValues(kv),
                new ButtonLink("Đăng nhập", base + "/login/"),
                Para.of("Quên cả mật khẩu? Dùng Quên mật khẩu trên màn hình đăng nhập: " + base + "/reset-password/"),
                new Note("Nếu bạn không yêu cầu, hãy bỏ qua email này. ID và mật khẩu của bạn không thay đổi.")));
    }

    public static MailTemplate reset(String name, String loginId, String code, int minutes, int maxFail) {
        return new MailTemplate(RESET, "[WeInvoice] Mã đặt lại mật khẩu", "Chào " + name + ",", List.of(
                Para.of("Chúng tôi nhận được yêu cầu đặt lại mật khẩu cho tài khoản ", b(loginId), " lúc " + now() + ". Mã đặt lại của bạn:"),
                new Code(code),
                Para.of("Mã có hiệu lực trong ", b(minutes + " phút"), " và chỉ dùng được một lần. Nhập sai " + maxFail
                        + " lần, mã sẽ hết hiệu lực và bạn cần yêu cầu mã mới."),
                new Note("Không chia sẻ mã này cho bất kỳ ai, kể cả nhân viên WeInvoice. Nếu bạn không yêu cầu, hãy bỏ qua email này — mật khẩu hiện tại vẫn dùng được.")));
    }

    public static MailTemplate changed(String base, String name, String loginId, String browser, boolean viaReset) {
        return new MailTemplate(CHANGED, "[WeInvoice] Mật khẩu vừa được thay đổi", "Chào " + name + ",", List.of(
                Para.of("Mật khẩu tài khoản WeInvoice của bạn vừa được thay đổi."),
                new KeyValues(List.of(new KeyValue("Tài khoản", loginId, true), new KeyValue("Thời gian", now(), false),
                        new KeyValue("Trình duyệt", browser, false))),
                Para.of((viaReset ? "Các phiên đăng nhập khác đã được đăng xuất. " : "") + "Nếu đây là bạn, bạn không cần làm gì thêm."),
                Para.of("Nếu ", b("không phải bạn"), " thực hiện, hãy đặt lại mật khẩu ngay và liên hệ bộ phận hỗ trợ:"),
                new ButtonLink("Đặt lại mật khẩu", base + "/reset-password/")));
    }

    public static MailTemplate locked(String base, String name, String loginId, Instant until, String browser, int maxFail) {
        return new MailTemplate(LOCKED, "[WeInvoice] Tài khoản tạm khoá do đăng nhập sai nhiều lần", "Chào " + name + ",", List.of(
                Para.of("Tài khoản ", b(loginId), " đã bị tạm khoá vì nhập sai mật khẩu ", b(maxFail + " lần liên tiếp"), "."),
                new KeyValues(List.of(new KeyValue("Thời điểm khoá", now(), false), new KeyValue("Tự mở lại lúc", TIME.format(until), false),
                        new KeyValue("Trình duyệt", browser, false))),
                Para.of("Muốn đăng nhập ngay, hãy đặt lại mật khẩu — tài khoản sẽ được mở khoá ngay sau khi đặt mật khẩu mới."),
                new ButtonLink("Đặt lại mật khẩu", base + "/reset-password/"),
                new Note("Nếu không phải bạn đăng nhập, có thể ai đó đang thử mật khẩu của bạn. Hãy đặt lại mật khẩu mạnh hơn và không dùng chung mật khẩu với dịch vụ khác.")));
    }

    public static MailTemplate invite(String name, String inviter, String company, List<String> taxIds, List<String> perms, String link) {
        return new MailTemplate(INVITE, "[WeInvoice] " + company + " mời bạn tham gia WeInvoice", "Chào " + name + ",", List.of(
                Para.of(b(inviter), " (" + company + ") mời bạn sử dụng WeInvoice với vai trò tài khoản con."),
                new KeyValues(List.of(new KeyValue("Doanh nghiệp", company, false),
                        new KeyValue("MST được giao", taxIds.isEmpty() ? "—" : String.join(", ", taxIds), false),
                        new KeyValue("Quyền", perms.isEmpty() ? "—" : String.join(" · ", perms), false))),
                Para.of("Bấm nút bên dưới để nhận lời mời, sau đó đặt ID đăng nhập và mật khẩu của riêng bạn:"),
                new ButtonLink("Nhận lời mời", link),
                Para.of("Liên kết có hiệu lực trong ", b("72 giờ"), " và chỉ dùng được một lần. Hết hạn, vui lòng đề nghị người mời gửi lại."),
                new Note("Nếu bạn không biết người mời, hãy bỏ qua email này.")));
    }

    public static MailTemplate trialEnding(String base, String name, String loginId, LocalDate end, int days) {
        return new MailTemplate(TRIAL, "[WeInvoice] Gói dùng thử còn " + days + " ngày", "Chào " + name + ",", List.of(
                Para.of("Gói dùng thử của tài khoản ", b(loginId), " sẽ hết hạn vào ", b(end.format(DAY)), " (còn " + days + " ngày)."),
                Para.of("Sau ngày này:"),
                new Items(List.of("Bạn vẫn xem và tải được toàn bộ dữ liệu đã có",
                        "Đồng bộ hoá đơn mới từ Cục Thuế và email sẽ tạm dừng"), false),
                Para.of("Chọn gói dịch vụ phù hợp để tiếp tục sử dụng không gián đoạn:"),
                new ButtonLink("Xem các gói dịch vụ", base + "/settings/plan/")));
    }

    /** {@code 0901234567} → {@code 0901 xxx 567} (as the spec). */
    static String maskPhone(String phone) {
        return phone == null ? "" : phone.replaceAll("^(\\d{4})\\d+(\\d{3})$", "$1 xxx $2");
    }

    static String now() {
        return TIME.format(Instant.now());
    }

    private static String day(String dtm) {
        if (dtm == null || dtm.length() < 8) return "—";
        return dtm.substring(6, 8) + "/" + dtm.substring(4, 6) + "/" + dtm.substring(0, 4);
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
