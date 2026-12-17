package com.kosign.wecms.domain.weinvoice.account;

import com.kosign.wecms.common.exception.BusinessException;
import com.kosign.wecms.domain.weinvoice.account.AuthTokenRepository.AuthToken;
import com.kosign.wecms.domain.weinvoice.common.WeInvoiceTime;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** One-time codes of UI Spec v1.4 §3.23: 6 digits, single use, 5 wrong entries void it, only a hash stored. */
class AuthCodesTest {

    private final AuthTokenRepository repo = mock(AuthTokenRepository.class);
    private final AuthCodes codes = new AuthCodes(repo);

    private AuthToken issued(String code, String exp, int tries, boolean used) {
        return new AuthToken("t1", AuthTokenRepository.RESET, "u", null, AuthCodes.hash("t1:" + code), exp, tries, used,
                WeInvoiceTime.nowDtm());
    }

    @Test
    void issue_storesOnlyAHash_ofASixDigitCode() {
        String code = codes.issueCode(AuthTokenRepository.VERIFY, "u", 10);
        assertThat(code).matches("\\d{6}");
        ArgumentCaptor<String> id = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> hash = ArgumentCaptor.forClass(String.class);
        verify(repo).issue(id.capture(), eq(AuthTokenRepository.VERIFY), eq("u"), eq(null), hash.capture(), anyString());
        assertThat(hash.getValue()).isEqualTo(AuthCodes.hash(id.getValue() + ":" + code)).doesNotContain(code);
    }

    @Test
    void check_rightCode_passes_wrongCodeIsCounted_fifthVoids() {
        when(repo.latest(AuthTokenRepository.RESET, "u")).thenReturn(Optional.of(issued("123456", "29991231000000", 0, false)));
        assertThat(codes.check(AuthTokenRepository.RESET, "u", " 123456 ").tknId()).isEqualTo("t1");

        when(repo.countWrong("t1", 5)).thenReturn(1, 5);
        assertThatThrownBy(() -> codes.check(AuthTokenRepository.RESET, "u", "000000"))
                .satisfies(t -> assertThat(((BusinessException) t).getCode()).isEqualTo("WBE3060"));
        assertThatThrownBy(() -> codes.check(AuthTokenRepository.RESET, "u", "000000"))
                .satisfies(t -> assertThat(((BusinessException) t).getCode()).isEqualTo("WBE3062"));
    }

    @Test
    void check_expiredOrUsed_isExpired_withoutCounting() {
        when(repo.latest(AuthTokenRepository.RESET, "u")).thenReturn(Optional.of(issued("123456", "20200101000000", 0, false)));
        assertThatThrownBy(() -> codes.check(AuthTokenRepository.RESET, "u", "123456"))
                .satisfies(t -> assertThat(((BusinessException) t).getCode()).isEqualTo("WBE3061"));
        when(repo.latest(AuthTokenRepository.RESET, "u")).thenReturn(Optional.of(issued("123456", "29991231000000", 0, true)));
        assertThatThrownBy(() -> codes.check(AuthTokenRepository.RESET, "u", "123456"))
                .satisfies(t -> assertThat(((BusinessException) t).getCode()).isEqualTo("WBE3061"));
        verify(repo, never()).countWrong(any(), org.mockito.ArgumentMatchers.anyInt());
    }

    @Test
    void resend_within60Seconds_isRefused() {
        when(repo.latest(AuthTokenRepository.VERIFY, "u")).thenReturn(Optional.of(issued("1", "29991231000000", 0, false)));
        assertThatThrownBy(() -> codes.requireResendAllowed(AuthTokenRepository.VERIFY, "u"))
                .satisfies(t -> assertThat(((BusinessException) t).getCode()).isEqualTo("WBE3064"));
    }

    @Test
    void invite_tokenIsLongAndLookedUpByHash() {
        String token = codes.issueInvite("sub1", AuthCodes.INVITE_MINUTES);
        assertThat(token.length()).isGreaterThanOrEqualTo(40);
        when(repo.byHash(AuthTokenRepository.INVITE, AuthCodes.hash(token))).thenReturn(Optional.of(
                new AuthToken("t2", AuthTokenRepository.INVITE, null, "sub1", AuthCodes.hash(token), "29991231000000", 0, false, "x")));
        assertThat(codes.openInvite(token)).map(AuthToken::subId).contains("sub1");
        assertThat(codes.openInvite("forged")).isEmpty();
    }
}
