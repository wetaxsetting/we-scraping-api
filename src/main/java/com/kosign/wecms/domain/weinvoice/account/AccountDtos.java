package com.kosign.wecms.domain.weinvoice.account;

import com.kosign.wecms.domain.weinvoice.account.mail.WeInvoiceMailer.MailResult;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * Request / response records of the WeInvoice account endpoints (UI Spec v1.4 §3.23). Wire is snake_case through
 * the global Jackson strategy. Responses never carry a code, a token or a full sub-account id.
 */
public final class AccountDtos {

    private AccountDtos() {
    }

    /** Result of an e-mail send for the screen: {@code sent=false} → "Chưa gửi được email: {error}". */
    public record MailStatus(boolean sent, String error) {
        public static MailStatus of(MailResult r) {
            return r == null ? null : new MailStatus(r.sent(), r.error());
        }
    }

    public record IdCheckResponse(boolean valid, boolean available, List<String> suggestions) {
    }

    public record SignupResponse(String userId, String emailMasked, MailStatus mail) {
    }

    public record VerifyRequest(@NotBlank @Size(max = 64) String userId, @NotBlank @Size(max = 10) String code) {
    }

    public record UserIdRequest(@NotBlank @Size(max = 64) String userId) {
    }

    public record FindIdRequest(@NotBlank @Size(max = 30) String phone) {
    }

    public record MaskedAccount(String userId, String email) {
    }

    public record FindIdResponse(List<MaskedAccount> accounts, MailStatus mail) {
    }

    public record ResetRequest(@NotBlank @Size(max = 64) String userId, @NotBlank @Size(max = 200) String email) {
    }

    public record ResetConfirmRequest(@NotBlank @Size(max = 64) String userId, @NotBlank @Size(max = 10) String code,
                                      @Size(max = 100) String newPw) {
        @Override
        public String toString() {
            return "ResetConfirmRequest[userId=" + userId + "]";
        }
    }

    public record ChangePasswordRequest(@NotBlank @Size(max = 100) String currentPw, @NotBlank @Size(max = 100) String newPw) {
        @Override
        public String toString() {
            return "ChangePasswordRequest[***]";
        }
    }

    /** New token for the current browser (other sessions were signed out) + the C5 e-mail result. */
    public record PasswordChangeResponse(com.kosign.wecms.domain.auth.dto.LoginResponse session, MailStatus mail) {
    }

    public record ProfileResponse(String userId, String userNm, String email, String clphNo, String cmpnNm, String cmpnMst,
                                  String role, String trialEndDate) {
    }

    public record ProfileUpdateRequest(@NotBlank @Size(max = 100) String userNm, @NotBlank @Size(max = 30) String clphNo) {
    }

    /** {@code reason}: not_found · bad_pw · locked · locked_now · stopped · pending · signup · invite (null when ok). */
    public record LoginHistoryItem(String at, String agent, boolean ok, String reason) {
    }

    /** Invitation page: the invitee's own e-mail and name, and ids that already use that e-mail (masked). */
    public record InviteInfo(String email, String name, String company, String inviter, String suggestedUserId,
                             List<String> existingIds) {
    }

    public record InviteAcceptRequest(@NotBlank @Size(max = 200) String token, @Size(max = 64) String userId,
                                      @NotBlank @Size(max = 30) String clphNo, @Size(max = 100) String userNm,
                                      @NotBlank @Size(max = 100) String userPw, Boolean agree) {
        @Override
        public String toString() {
            return "InviteAcceptRequest[userId=" + userId + "]";
        }
    }
}
