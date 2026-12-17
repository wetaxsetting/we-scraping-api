package com.kosign.wecms.domain.weinvoice.subaccount;

import com.kosign.wecms.common.response.ApiResponse;
import com.kosign.wecms.domain.weinvoice.account.AccountDtos.MailStatus;
import com.kosign.wecms.domain.weinvoice.subaccount.SubAccountDtos.SubAccountItem;
import com.kosign.wecms.domain.weinvoice.subaccount.SubAccountDtos.SubAccountRequest;
import com.kosign.wecms.domain.weinvoice.subaccount.SubAccountDtos.SubAccountResult;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Screen "Tài khoản con" (G5): owner only — a sub-account gets {@code WBE3066}. */
@RestController
@RequestMapping("/api/v1/weinvoice/sub-accounts")
public class WeInvoiceSubAccountController {

    private final SubAccountService service;

    public WeInvoiceSubAccountController(SubAccountService service) {
        this.service = service;
    }

    @GetMapping
    public ApiResponse<List<SubAccountItem>> list() {
        return ApiResponse.ok(service.list());
    }

    @PostMapping
    public ApiResponse<SubAccountResult> create(@Valid @RequestBody SubAccountRequest req) {
        return ApiResponse.ok(service.create(req));
    }

    @PutMapping("/{id}")
    public ApiResponse<SubAccountItem> update(@PathVariable("id") String id, @Valid @RequestBody SubAccountRequest req) {
        return ApiResponse.ok(service.update(id, req));
    }

    @PostMapping("/{id}/resend-invite")
    public ApiResponse<MailStatus> resendInvite(@PathVariable("id") String id) {
        return ApiResponse.ok(service.resendInvite(id));
    }

    @PostMapping("/{id}/send-reset")
    public ApiResponse<MailStatus> sendReset(@PathVariable("id") String id) {
        return ApiResponse.ok(service.sendReset(id));
    }

    @PostMapping("/{id}/lock")
    public ApiResponse<SubAccountItem> lock(@PathVariable("id") String id) {
        return ApiResponse.ok(service.lock(id));
    }

    @PostMapping("/{id}/unlock")
    public ApiResponse<SubAccountItem> unlock(@PathVariable("id") String id) {
        return ApiResponse.ok(service.unlock(id));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable("id") String id) {
        service.delete(id);
        return ApiResponse.ok(null);
    }
}
