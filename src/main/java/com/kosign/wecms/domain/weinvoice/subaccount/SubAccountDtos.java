package com.kosign.wecms.domain.weinvoice.subaccount;

import com.kosign.wecms.domain.weinvoice.account.AccountDtos.MailStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

/** Wire records of {@code /api/v1/weinvoice/sub-accounts} (G5, screen "Tài khoản con"). */
public final class SubAccountDtos {

    private SubAccountDtos() {
    }

    /**
     * @param status    invited · active · locked
     * @param loginId   set once the invitation was accepted
     * @param autoLocked the account is in its 30-minute lock after 5 wrong passwords ("Mở khoá" clears it)
     */
    public record SubAccountItem(String id, String name, String email, List<String> taxIds, List<String> perms,
                                 String status, String loginId, boolean autoLocked, String createdAt) {
    }

    public record SubAccountRequest(@NotBlank @Size(max = 100) String name, @Size(max = 200) String email,
                                    List<String> taxIds, List<String> perms) {
    }

    public record SubAccountResult(SubAccountItem item, MailStatus mail) {
    }
}
