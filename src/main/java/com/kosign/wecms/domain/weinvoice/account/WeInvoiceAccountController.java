package com.kosign.wecms.domain.weinvoice.account;

import com.kosign.wecms.common.response.ApiResponse;
import com.kosign.wecms.domain.weinvoice.account.AccountDtos.ChangePasswordRequest;
import com.kosign.wecms.domain.weinvoice.account.AccountDtos.LoginHistoryItem;
import com.kosign.wecms.domain.weinvoice.account.AccountDtos.ProfileResponse;
import com.kosign.wecms.domain.weinvoice.account.AccountDtos.ProfileUpdateRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * "Hồ sơ cá nhân" of a WeInvoice account (UI Spec v1.4 B2/B3): profile, change password, last 10 logins.
 * A WeCMS token (not a WeInvoice account) gets {@code WBE1401}; WeCMS users change their password through
 * {@code /api/v1/auth/change-password}.
 */
@RestController
@RequestMapping("/api/v1/weinvoice/account")
public class WeInvoiceAccountController {

    private final WeInvoiceAccountService service;

    public WeInvoiceAccountController(WeInvoiceAccountService service) {
        this.service = service;
    }

    @GetMapping("/profile")
    public ApiResponse<ProfileResponse> profile() {
        return ApiResponse.ok(service.profile());
    }

    @PutMapping("/profile")
    public ApiResponse<ProfileResponse> updateProfile(@Valid @RequestBody ProfileUpdateRequest req) {
        return ApiResponse.ok(service.updateProfile(req));
    }

    @PostMapping("/password")
    public ApiResponse<AccountDtos.PasswordChangeResponse> changePassword(@Valid @RequestBody ChangePasswordRequest req) {
        return ApiResponse.ok(service.changePassword(req));
    }

    @GetMapping("/login-history")
    public ApiResponse<List<LoginHistoryItem>> loginHistory() {
        return ApiResponse.ok(service.loginHistory());
    }
}
