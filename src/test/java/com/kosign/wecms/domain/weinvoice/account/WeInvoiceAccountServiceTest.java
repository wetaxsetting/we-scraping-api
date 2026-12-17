package com.kosign.wecms.domain.weinvoice.account;

import com.kosign.wecms.common.enums.LangCd;
import com.kosign.wecms.common.exception.BusinessException;
import com.kosign.wecms.common.security.JwtTokenProvider;
import com.kosign.wecms.common.security.TokenRevocationService;
import com.kosign.wecms.common.tenant.TenantContext;
import com.kosign.wecms.domain.auth.dto.LoginResponse;
import com.kosign.wecms.domain.auth.repository.UserInfmRepository;
import com.kosign.wecms.domain.weinvoice.account.AccountDtos.ChangePasswordRequest;
import com.kosign.wecms.domain.weinvoice.account.AccountDtos.SignupResponse;
import com.kosign.wecms.domain.weinvoice.account.WeInvoiceAccountRepository.NewAccount;
import com.kosign.wecms.domain.weinvoice.account.mail.MailTemplate;
import com.kosign.wecms.domain.weinvoice.account.mail.MailTemplates;
import com.kosign.wecms.domain.weinvoice.account.mail.WeInvoiceMailer;
import com.kosign.wecms.domain.weinvoice.account.mail.WeInvoiceMailer.MailResult;
import com.kosign.wecms.domain.weinvoice.config.WeInvoiceDb;
import com.kosign.wecms.domain.weinvoice.config.WeInvoiceProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Account rules of UI Spec v1.4 §3.23 (docs/features/addon-service/weinvoice/weinvoice-account-system-2026-12-17.md;
 * first version weinvoice-self-signup-2026-11-13.md).
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class WeInvoiceAccountServiceTest {

    @Mock WeInvoiceDb db;
    @Mock WeInvoiceAccountRepository accounts;
    @Mock AccountHistoryRepository history;
    @Mock AuthCodes codes;
    @Mock WeInvoiceMailer mailer;
    @Mock UserInfmRepository wecmsUsers;
    @Mock PasswordEncoder verifier;
    @Mock JwtTokenProvider tokens;
    @Mock TokenRevocationService revocation;
    @Mock WeInvoiceProperties props;

    WeInvoiceAccountService service;

    private static final String EMAIL = "new.user@example.com";
    private static final String GOOD_PW = "Hoadon#2026";

    @BeforeEach
    void setUp() {
        service = new WeInvoiceAccountService(db, accounts, history, codes, mailer, wecmsUsers, verifier, tokens, revocation, props);
        when(db.enabled()).thenReturn(true);
        when(props.webBase()).thenReturn("https://winv.example.vn");
        when(mailer.send(any(), any(), any())).thenReturn(MailResult.ok());
        when(tokens.issue(any(), any(), eq(WeInvoiceAccountService.BIZ_KEY), any(), eq(TenantContext.AUTH_GR_USER), eq(null)))
                .thenReturn("jwt");
    }

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    static WeInvoiceAccount account(String id, String status) {
        return account(id, status, null);
    }

    static WeInvoiceAccount account(String id, String status, String lockUntil) {
        return new WeInvoiceAccount(id, "Nguyễn Văn A", EMAIL, "0901234567", "Công ty A", null, "hash", "VI", true,
                status, lockUntil, WeInvoiceAccount.OWNER, null, null, false, 0, "20261201000000");
    }

    private static SignupRequest signup(String id, String email, String pw) {
        return new SignupRequest(id, email, "Nguyễn Văn A", pw, "0901 234 567", "Công ty A", null, true);
    }

    private static String code(Throwable t) {
        return ((BusinessException) t).getCode();
    }

    // ---------------------------------------------------------------- sign-up

    @Test
    void signup_createsAPendingAccountWithBcrypt_andMailsTheCode_withoutSigningIn() {
        when(codes.issueCode(AuthTokenRepository.VERIFY, EMAIL, AuthCodes.VERIFY_MINUTES)).thenReturn("123456");
        when(accounts.insert(any())).thenReturn(true);

        SignupResponse res = service.signup(signup(null, "  " + EMAIL + " ", GOOD_PW), "VI");

        assertThat(res.userId()).as("id defaults to the e-mail").isEqualTo(EMAIL);
        assertThat(res.mail().sent()).isTrue();
        ArgumentCaptor<NewAccount> row = ArgumentCaptor.forClass(NewAccount.class);
        verify(accounts).insert(row.capture());
        assertThat(row.getValue().status()).isEqualTo(WeInvoiceAccount.PENDING);
        assertThat(row.getValue().role()).isEqualTo(WeInvoiceAccount.OWNER);
        assertThat(row.getValue().clphNo()).isEqualTo("0901234567");
        assertThat(new BCryptPasswordEncoder().matches(GOOD_PW, row.getValue().pwHash())).isTrue();
        ArgumentCaptor<MailTemplate> mail = ArgumentCaptor.forClass(MailTemplate.class);
        verify(mailer).send(eq(EMAIL), eq(EMAIL), mail.capture());
        assertThat(mail.getValue().code()).isEqualTo(MailTemplates.VERIFY);
        verify(tokens, never()).issue(any(), any(), any(), any(), any(), any());
    }

    @Test
    void signup_mailFailure_isReportedNotThrown() {
        when(accounts.insert(any())).thenReturn(true);
        when(mailer.send(any(), any(), any())).thenReturn(MailResult.failed("not_configured"));

        SignupResponse res = service.signup(signup("ketoan01", EMAIL, GOOD_PW), "VI");

        assertThat(res.userId()).isEqualTo("ketoan01");
        assertThat(res.mail().sent()).isFalse();
        assertThat(res.mail().error()).isEqualTo("not_configured");
    }

    @Test
    void signup_takenIdAnywhere_isRejected() {
        when(accounts.exists("ketoan01")).thenReturn(true);
        when(wecmsUsers.existsByUserIdIgnoreCase("wecms.user")).thenReturn(true);

        assertThatThrownBy(() -> service.signup(signup("ketoan01", EMAIL, GOOD_PW), "VI"))
                .satisfies(t -> assertThat(code(t)).isEqualTo(WeInvoiceAccountService.CODE_TAKEN));
        assertThatThrownBy(() -> service.signup(signup("wecms.user", EMAIL, GOOD_PW), "VI"))
                .satisfies(t -> assertThat(code(t)).isEqualTo(WeInvoiceAccountService.CODE_TAKEN));
        verify(accounts, never()).insert(any());
    }

    @Test
    void signup_validatesEveryFieldWithItsOwnCode() {
        assertThatThrownBy(() -> service.signup(new SignupRequest(null, EMAIL, "A", GOOD_PW, "0901234567", null, null, false), "VI"))
                .satisfies(t -> assertThat(code(t)).isEqualTo(WeInvoiceAccountService.CODE_AGREE));
        assertThatThrownBy(() -> service.signup(signup(null, "not-an-email", GOOD_PW), "VI"))
                .satisfies(t -> assertThat(code(t)).isEqualTo(WeInvoiceAccountService.CODE_BAD_EMAIL));
        assertThatThrownBy(() -> service.signup(signup("a b", EMAIL, GOOD_PW), "VI"))
                .satisfies(t -> assertThat(code(t)).isEqualTo(WeInvoiceAccountService.CODE_BAD_ID));
        assertThatThrownBy(() -> service.signup(new SignupRequest(null, EMAIL, "A", GOOD_PW, "12", null, null, true), "VI"))
                .satisfies(t -> assertThat(code(t)).isEqualTo(WeInvoiceAccountService.CODE_BAD_PHONE));
        assertThatThrownBy(() -> service.signup(new SignupRequest(null, EMAIL, "A", GOOD_PW, "0901234567", null, "12345", true), "VI"))
                .satisfies(t -> assertThat(code(t)).isEqualTo(WeInvoiceAccountService.CODE_BAD_MST));
        for (String weak : new String[]{"abc12345", "Ab1!", "new.userAA11!"}) {
            assertThatThrownBy(() -> service.signup(signup(null, EMAIL, weak), "VI")).as(weak)
                    .satisfies(t -> assertThat(code(t)).isEqualTo(WeInvoiceAccountService.CODE_PW_RULE));
        }
        verify(accounts, never()).insert(any());
    }

    @Test
    void signup_whenWeInvoiceIsDisabled_isUnavailable() {
        when(db.enabled()).thenReturn(false);
        assertThatThrownBy(() -> service.signup(signup(null, EMAIL, GOOD_PW), "VI"))
                .satisfies(t -> assertThat(code(t)).isEqualTo(WeInvoiceAccountService.CODE_UNAVAILABLE));
    }

    @Test
    void idCheck_suggestsOnlyFreeIds() {
        when(accounts.exists(EMAIL)).thenReturn(true);
        when(accounts.exists("new.user")).thenReturn(true);

        var res = service.idCheck(EMAIL);

        assertThat(res.valid()).isTrue();
        assertThat(res.available()).isFalse();
        assertThat(res.suggestions()).hasSize(3).doesNotContain("new.user").contains("new.user1");
        assertThat(service.idCheck("a b").valid()).isFalse();
    }

    @Test
    void verify_activatesStartsTheTrial_mailsWelcome_andSignsIn() {
        WeInvoiceAccount pending = account(EMAIL, WeInvoiceAccount.PENDING);
        when(accounts.find(EMAIL)).thenReturn(Optional.of(pending), Optional.of(account(EMAIL, WeInvoiceAccount.ACTIVE)));

        LoginResponse res = service.verify(EMAIL, "123456", "VI");

        verify(codes).consume(AuthTokenRepository.VERIFY, EMAIL, "123456");
        verify(accounts).activate(eq(EMAIL), anyString());
        assertThat(res.accessToken()).isEqualTo("jwt");
        verify(history).recordLogin(eq(EMAIL), eq(true), eq("signup"), any(), any());
        ArgumentCaptor<MailTemplate> mail = ArgumentCaptor.forClass(MailTemplate.class);
        verify(mailer).send(eq(EMAIL), eq(EMAIL), mail.capture());
        assertThat(mail.getValue().code()).isEqualTo(MailTemplates.WELCOME);
    }

    @Test
    void verify_wrongCode_doesNotActivate() {
        when(accounts.find(EMAIL)).thenReturn(Optional.of(account(EMAIL, WeInvoiceAccount.PENDING)));
        org.mockito.Mockito.doThrow(new BusinessException("WBE3060")).when(codes).consume(any(), any(), any());

        assertThatThrownBy(() -> service.verify(EMAIL, "000000", "VI")).satisfies(t -> assertThat(code(t)).isEqualTo("WBE3060"));
        verify(accounts, never()).activate(any(), any());
    }

    // ---------------------------------------------------------------- login

    @Test
    void login_unknownId_fallsThrough() {
        when(accounts.find("someone")).thenReturn(Optional.empty());
        assertThat(service.login("someone", "pw", "EN")).isEmpty();
    }

    @Test
    void login_disabled_fallsThroughWithoutTouchingTheTable() {
        when(db.enabled()).thenReturn(false);
        assertThat(service.login("someone", "pw", "EN")).isEmpty();
        verify(accounts, never()).find(any());
    }

    @Test
    void login_tableMissingOrDbDown_fallsThroughSoWeCmsLoginsKeepWorking() {
        when(accounts.find("someone")).thenThrow(new BadSqlGrammarException("find", "SELECT …",
                new java.sql.SQLException("relation \"weinvoice.winv_user_infm\" does not exist")));
        assertThat(service.login("someone", "pw", "EN")).isEmpty();
    }

    @Test
    void login_wrongPassword_countsTheFailure_andAnswersBadCredentials() {
        when(accounts.find(EMAIL)).thenReturn(Optional.of(account(EMAIL, WeInvoiceAccount.ACTIVE)));
        when(verifier.matches("bad", "hash")).thenReturn(false);
        when(accounts.recordFailure(eq(EMAIL), anyString())).thenReturn(false);

        assertThatThrownBy(() -> service.login(EMAIL, "bad", "EN"))
                .satisfies(t -> assertThat(code(t)).isEqualTo(WeInvoiceAccountService.CODE_BAD_CREDENTIALS));
        verify(history).recordLogin(eq(EMAIL), eq(false), eq("bad_pw"), any(), any());
        verify(accounts, never()).recordSuccess(any());
    }

    @Test
    void login_fifthWrongPassword_locks30Minutes_andMailsC6() {
        when(accounts.find(EMAIL)).thenReturn(Optional.of(account(EMAIL, WeInvoiceAccount.ACTIVE)));
        when(verifier.matches("bad", "hash")).thenReturn(false);
        when(accounts.recordFailure(eq(EMAIL), anyString())).thenReturn(true);

        assertThatThrownBy(() -> service.login(EMAIL, "bad", "EN"))
                .isInstanceOf(BusinessException.class)
                .satisfies(t -> assertThat(code(t)).isEqualTo(WeInvoiceAccountService.CODE_LOCKED))
                .satisfies(t -> assertThat(((BusinessException) t).getArgs()).containsExactly(30));
        ArgumentCaptor<MailTemplate> mail = ArgumentCaptor.forClass(MailTemplate.class);
        verify(mailer).send(eq(EMAIL), eq(EMAIL), mail.capture());
        assertThat(mail.getValue().code()).isEqualTo(MailTemplates.LOCKED);
        verify(history).recordLogin(eq(EMAIL), eq(false), eq("locked_now"), any(), any());
    }

    @Test
    void login_whileLocked_isRefusedWithoutCheckingThePassword() {
        String until = java.time.LocalDateTime.now(java.time.ZoneOffset.UTC).plusMinutes(12)
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMddHHmmss"));
        when(accounts.find(EMAIL)).thenReturn(Optional.of(account(EMAIL, WeInvoiceAccount.ACTIVE, until)));

        assertThatThrownBy(() -> service.login(EMAIL, "whatever", "EN"))
                .satisfies(t -> assertThat(code(t)).isEqualTo(WeInvoiceAccountService.CODE_LOCKED));
        verify(verifier, never()).matches(any(), any());
    }

    @Test
    void login_expiredLock_opensByItself() {
        when(accounts.find(EMAIL)).thenReturn(Optional.of(account(EMAIL, WeInvoiceAccount.ACTIVE, "20200101000000")));
        when(verifier.matches(GOOD_PW, "hash")).thenReturn(true);

        assertThat(service.login(EMAIL, GOOD_PW, "EN")).isPresent();
        verify(accounts).recordSuccess(EMAIL);
    }

    @Test
    void login_pendingAndStopped_answerOnlyAfterTheRightPassword() {
        when(accounts.find("p")).thenReturn(Optional.of(account("p", WeInvoiceAccount.PENDING)));
        when(accounts.find("s")).thenReturn(Optional.of(account("s", WeInvoiceAccount.STOPPED)));
        when(verifier.matches("ok", "hash")).thenReturn(true);
        when(verifier.matches("bad", "hash")).thenReturn(false);

        assertThatThrownBy(() -> service.login("p", "ok", "EN")).satisfies(t -> assertThat(code(t)).isEqualTo("WBE3052"));
        assertThatThrownBy(() -> service.login("s", "ok", "EN")).satisfies(t -> assertThat(code(t)).isEqualTo("WBE3074"));
        assertThatThrownBy(() -> service.login("s", "bad", "EN")).satisfies(t -> assertThat(code(t)).isEqualTo("WBE1009"));
    }

    @Test
    void login_deleted_isBadCredentials() {
        WeInvoiceAccount gone = new WeInvoiceAccount("d", "A", EMAIL, null, null, null, "hash", "VI", true,
                WeInvoiceAccount.ACTIVE, null, WeInvoiceAccount.OWNER, null, null, true, 0, null);
        when(accounts.find("d")).thenReturn(Optional.of(gone));
        assertThatThrownBy(() -> service.login("d", "x", "EN")).satisfies(t -> assertThat(code(t)).isEqualTo("WBE1009"));
        verify(verifier, never()).matches(any(), any());
    }

    @Test
    void login_movedWeCmsAccount_keepsItsStoredIdAsSubject() {
        when(accounts.find("Lamine@Gmail.com")).thenReturn(Optional.of(account("lamine@gmail.com", WeInvoiceAccount.ACTIVE)));
        when(verifier.matches("pw1", "hash")).thenReturn(true);

        LoginResponse res = service.login("Lamine@Gmail.com", "pw1", "EN").orElseThrow();

        assertThat(res.userId()).isEqualTo("lamine@gmail.com");
        verify(accounts).recordSuccess("lamine@gmail.com");
        verify(history).recordLogin(eq("lamine@gmail.com"), eq(true), eq(null), any(), any());
    }

    // ---------------------------------------------------------------- forgot id / reset

    @Test
    void findId_masksOnScreen_andMailsFullIdsPerEmail() {
        WeInvoiceAccount a = account("ketoan01", WeInvoiceAccount.ACTIVE);
        WeInvoiceAccount b = account("ketoan02", WeInvoiceAccount.ACTIVE);
        when(accounts.findByPhone("0901234567")).thenReturn(List.of(a, b));

        var res = service.findId("0901 234 567");

        assertThat(res.accounts()).extracting(AccountDtos.MaskedAccount::userId).containsExactly("ke*****1", "ke*****2");
        verify(mailer).send(eq(EMAIL), eq("ketoan01"), any());   // one e-mail for both ids of that address
    }

    @Test
    void requestReset_sameAnswerWhetherOrNotTheAccountMatches() {
        when(accounts.find("ketoan01")).thenReturn(Optional.of(account("ketoan01", WeInvoiceAccount.ACTIVE)));

        service.requestReset("ketoan01", "other@example.com");
        verify(codes, never()).issueCode(any(), any(), anyInt());

        service.requestReset("ketoan01", EMAIL.toUpperCase());
        verify(codes).issueCode(AuthTokenRepository.RESET, "ketoan01", AuthCodes.RESET_MINUTES);
    }

    @Test
    void confirmReset_checksTheRuleBeforeBurningTheCode_thenUnlocksAndSignsOutEverywhere() {
        WeInvoiceAccount a = account("ketoan01", WeInvoiceAccount.ACTIVE);
        when(accounts.find("ketoan01")).thenReturn(Optional.of(a));
        when(history.lastPasswords("ketoan01", 3)).thenReturn(List.of("hash"));

        assertThatThrownBy(() -> service.confirmReset("ketoan01", "123456", "weak"))
                .satisfies(t -> assertThat(code(t)).isEqualTo(WeInvoiceAccountService.CODE_PW_RULE));
        verify(codes, never()).consume(any(), any(), any());

        service.confirmReset("ketoan01", "123456", GOOD_PW);
        verify(codes).consume(AuthTokenRepository.RESET, "ketoan01", "123456");
        verify(accounts).updatePassword(eq("ketoan01"), anyString());
        verify(accounts).clearLock("ketoan01");
        verify(revocation).revokeAllForUser(eq("ketoan01"), any(Instant.class));
    }

    // ---------------------------------------------------------------- change password / profile

    @Test
    void changePassword_order_currentThenRuleThenHistory() {
        TenantContext.set("ketoan01", WeInvoiceAccountService.BIZ_KEY, LangCd.VI);
        when(accounts.find("ketoan01")).thenReturn(Optional.of(account("ketoan01", WeInvoiceAccount.ACTIVE)));
        when(verifier.matches("cur", "hash")).thenReturn(true);
        when(verifier.matches("wrong", "hash")).thenReturn(false);
        when(history.lastPasswords("ketoan01", 3)).thenReturn(List.of("hash", "old1"));
        when(verifier.matches("Reused#2026", "old1")).thenReturn(true);

        assertThatThrownBy(() -> service.changePassword(new ChangePasswordRequest("wrong", "weak")))
                .satisfies(t -> assertThat(code(t)).isEqualTo(WeInvoiceAccountService.CODE_PW_CURRENT));
        assertThatThrownBy(() -> service.changePassword(new ChangePasswordRequest("cur", "weak")))
                .satisfies(t -> assertThat(code(t)).isEqualTo(WeInvoiceAccountService.CODE_PW_RULE));
        assertThatThrownBy(() -> service.changePassword(new ChangePasswordRequest("cur", "Reused#2026")))
                .satisfies(t -> assertThat(code(t)).isEqualTo(WeInvoiceAccountService.CODE_PW_REUSED));
        verify(accounts, never()).updatePassword(any(), any());

        var res = service.changePassword(new ChangePasswordRequest("cur", GOOD_PW));
        assertThat(res.session().accessToken()).isEqualTo("jwt");
        verify(revocation).revokeAllForUser(eq("ketoan01"), any(Instant.class));
        verify(history).addPassword(eq("ketoan01"), anyString());
    }

    @Test
    void weCmsTokenHasNoWeInvoiceProfile() {
        TenantContext.set("wecms.user", "VN_VNM0004_000001", LangCd.VI);
        when(accounts.find("wecms.user")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.profile()).satisfies(t -> assertThat(code(t)).isEqualTo("WBE1401"));
    }

    // ---------------------------------------------------------------- /me

    @Test
    void me_rejectsAStoppedOrPendingAccount() {
        TenantContext.Principal p = new TenantContext.Principal(EMAIL, "A", WeInvoiceAccountService.BIZ_KEY, LangCd.VI,
                TenantContext.AUTH_GR_USER, null);
        when(accounts.find(EMAIL)).thenReturn(Optional.of(account(EMAIL, WeInvoiceAccount.STOPPED)),
                Optional.of(account(EMAIL, WeInvoiceAccount.PENDING)));

        assertThatThrownBy(() -> service.me(p)).satisfies(t -> assertThat(code(t)).isEqualTo("WBE1401"));
        assertThatThrownBy(() -> service.me(p)).satisfies(t -> assertThat(code(t)).isEqualTo("WBE1401"));
    }

    @Test
    void me_returnsTheAccount() {
        when(accounts.find(EMAIL)).thenReturn(Optional.of(account(EMAIL, WeInvoiceAccount.ACTIVE)));
        TenantContext.Principal p = new TenantContext.Principal(EMAIL, "A", WeInvoiceAccountService.BIZ_KEY, LangCd.VI,
                TenantContext.AUTH_GR_USER, null);

        var me = service.me(p);
        assertThat(me.userId()).isEqualTo(EMAIL);
        assertThat(me.cmpnNm()).isEqualTo("Công ty A");
        assertThat(me.langCd()).isEqualTo("VI");
        assertThat(me.bizKey()).isEqualTo(WeInvoiceAccountService.BIZ_KEY);
    }
}
