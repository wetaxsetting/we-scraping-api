package com.kosign.wecms.domain.weinvoice.account;

import com.kosign.wecms.common.exception.RateLimitExceededException;
import com.kosign.wecms.common.response.ApiResponse;
import com.kosign.wecms.common.web.RateLimiter;
import com.kosign.wecms.domain.auth.controller.AuthController;
import com.kosign.wecms.domain.auth.dto.LoginResponse;
import com.kosign.wecms.domain.weinvoice.account.AccountDtos.FindIdRequest;
import com.kosign.wecms.domain.weinvoice.account.AccountDtos.FindIdResponse;
import com.kosign.wecms.domain.weinvoice.account.AccountDtos.IdCheckResponse;
import com.kosign.wecms.domain.weinvoice.account.AccountDtos.InviteAcceptRequest;
import com.kosign.wecms.domain.weinvoice.account.AccountDtos.InviteInfo;
import com.kosign.wecms.domain.weinvoice.account.AccountDtos.MailStatus;
import com.kosign.wecms.domain.weinvoice.account.AccountDtos.ResetConfirmRequest;
import com.kosign.wecms.domain.weinvoice.account.AccountDtos.ResetRequest;
import com.kosign.wecms.domain.weinvoice.account.AccountDtos.SignupResponse;
import com.kosign.wecms.domain.weinvoice.account.AccountDtos.UserIdRequest;
import com.kosign.wecms.domain.weinvoice.account.AccountDtos.VerifyRequest;
import com.kosign.wecms.domain.weinvoice.subaccount.SubAccountService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Public (no token) account flows of WeInvoice — UI Spec v1.4 §3.23: sign-up with an e-mail code, find id,
 * reset password, accept an invitation. Every endpoint is throttled per source IP; answers never reveal whether
 * an account exists beyond what the spec shows (masked ids for "Quên ID", always "sent" for reset).
 * docs/features/addon-service/weinvoice/weinvoice-account-system-2026-12-17.md
 */
@RestController
@RequestMapping("/api/v1/auth")
public class WeInvoiceAuthController {

    /** Paths opened in {@code SecurityConfig} (permitAll). */
    public static final String[] PUBLIC_PATHS = {
            "/api/v1/auth/signup", "/api/v1/auth/signup/verify", "/api/v1/auth/signup/resend",
            "/api/v1/auth/id-check", "/api/v1/auth/find-id",
            "/api/v1/auth/password-reset/request", "/api/v1/auth/password-reset/check",
            "/api/v1/auth/password-reset/confirm",
            "/api/v1/auth/invite", "/api/v1/auth/invite/accept"};

    private static final int TEN_MIN = 600;

    private final WeInvoiceAccountService accounts;
    private final SubAccountService subAccounts;
    private final RateLimiter rateLimiter;

    public WeInvoiceAuthController(WeInvoiceAccountService accounts, SubAccountService subAccounts, RateLimiter rateLimiter) {
        this.accounts = accounts;
        this.subAccounts = subAccounts;
        this.rateLimiter = rateLimiter;
    }

    @GetMapping("/id-check")
    public ApiResponse<IdCheckResponse> idCheck(@RequestParam("id") String id, HttpServletRequest http) {
        throttle("winv-idcheck", http, 30, 60);
        return ApiResponse.ok(accounts.idCheck(id));
    }

    /** Creates a pending account and e-mails a 6-digit code. Not signed in until {@code /signup/verify}. */
    @PostMapping("/signup")
    public ApiResponse<SignupResponse> signup(@Valid @RequestBody SignupRequest req,
                                              @RequestHeader(value = "Accept-Language", required = false) String lang,
                                              HttpServletRequest http) {
        throttle("signup", http, 5, TEN_MIN);
        return ApiResponse.ok(accounts.signup(req, AuthController.resolveLangCd(lang)));
    }

    @PostMapping("/signup/verify")
    public ApiResponse<LoginResponse> verify(@Valid @RequestBody VerifyRequest req,
                                             @RequestHeader(value = "Accept-Language", required = false) String lang,
                                             HttpServletRequest http) {
        throttle("winv-verify", http, 20, TEN_MIN);
        return ApiResponse.ok(accounts.verify(req.userId(), req.code(), AuthController.resolveLangCd(lang)));
    }

    @PostMapping("/signup/resend")
    public ApiResponse<MailStatus> resend(@Valid @RequestBody UserIdRequest req, HttpServletRequest http) {
        throttle("winv-resend", http, 5, TEN_MIN);
        return ApiResponse.ok(accounts.resendVerify(req.userId()));
    }

    @PostMapping("/find-id")
    public ApiResponse<FindIdResponse> findId(@Valid @RequestBody FindIdRequest req, HttpServletRequest http) {
        throttle("winv-findid", http, 5, TEN_MIN);
        return ApiResponse.ok(accounts.findId(req.phone()));
    }

    /** Always answers OK (no account enumeration). */
    @PostMapping("/password-reset/request")
    public ApiResponse<Void> requestReset(@Valid @RequestBody ResetRequest req, HttpServletRequest http) {
        throttle("winv-reset", http, 5, TEN_MIN);
        accounts.requestReset(req.userId(), req.email());
        return ApiResponse.ok(null);
    }

    @PostMapping("/password-reset/check")
    public ApiResponse<Void> checkReset(@Valid @RequestBody VerifyRequest req, HttpServletRequest http) {
        throttle("winv-reset-code", http, 20, TEN_MIN);
        accounts.checkReset(req.userId(), req.code());
        return ApiResponse.ok(null);
    }

    @PostMapping("/password-reset/confirm")
    public ApiResponse<Void> confirmReset(@Valid @RequestBody ResetConfirmRequest req, HttpServletRequest http) {
        throttle("winv-reset-code", http, 20, TEN_MIN);
        accounts.confirmReset(req.userId(), req.code(), req.newPw());
        return ApiResponse.ok(null);
    }

    @GetMapping("/invite")
    public ApiResponse<InviteInfo> invite(@RequestParam("t") String token, HttpServletRequest http) {
        throttle("winv-invite", http, 30, TEN_MIN);
        return ApiResponse.ok(subAccounts.inviteInfo(token));
    }

    @PostMapping("/invite/accept")
    public ApiResponse<LoginResponse> acceptInvite(@Valid @RequestBody InviteAcceptRequest req,
                                                   @RequestHeader(value = "Accept-Language", required = false) String lang,
                                                   HttpServletRequest http) {
        throttle("winv-invite-accept", http, 10, TEN_MIN);
        return ApiResponse.ok(subAccounts.acceptInvite(req, AuthController.resolveLangCd(lang)));
    }

    private void throttle(String key, HttpServletRequest http, int max, int windowSec) {
        if (!rateLimiter.tryAcquire(key + ":" + AuthController.clientIp(http), max, windowSec)) {
            throw new RateLimitExceededException("WBE_TOO_MANY_REQUESTS");
        }
    }
}
