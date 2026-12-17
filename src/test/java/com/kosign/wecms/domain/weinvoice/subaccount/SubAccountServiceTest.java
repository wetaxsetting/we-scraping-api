package com.kosign.wecms.domain.weinvoice.subaccount;

import com.kosign.wecms.common.exception.BusinessException;
import com.kosign.wecms.common.security.TokenRevocationService;
import com.kosign.wecms.domain.auth.dto.LoginResponse;
import com.kosign.wecms.domain.weinvoice.account.AccountDtos.InviteAcceptRequest;
import com.kosign.wecms.domain.weinvoice.account.AccountHistoryRepository;
import com.kosign.wecms.domain.weinvoice.account.AuthCodes;
import com.kosign.wecms.domain.weinvoice.account.AuthTokenRepository;
import com.kosign.wecms.domain.weinvoice.account.AuthTokenRepository.AuthToken;
import com.kosign.wecms.domain.weinvoice.account.WeInvoiceAccount;
import com.kosign.wecms.domain.weinvoice.account.WeInvoiceAccountRepository;
import com.kosign.wecms.domain.weinvoice.account.WeInvoiceAccountRepository.NewAccount;
import com.kosign.wecms.domain.weinvoice.account.WeInvoiceAccountService;
import com.kosign.wecms.domain.weinvoice.account.mail.MailTemplate;
import com.kosign.wecms.domain.weinvoice.account.mail.MailTemplates;
import com.kosign.wecms.domain.weinvoice.account.mail.WeInvoiceMailer;
import com.kosign.wecms.domain.weinvoice.account.mail.WeInvoiceMailer.MailResult;
import com.kosign.wecms.domain.weinvoice.common.CompanyAccessGuard;
import com.kosign.wecms.domain.weinvoice.config.WeInvoiceDb;
import com.kosign.wecms.domain.weinvoice.repository.CompanyConnectionRepository;
import com.kosign.wecms.domain.weinvoice.subaccount.SubAccountDtos.SubAccountRequest;
import com.kosign.wecms.domain.weinvoice.subaccount.SubAccountRepository.SubRow;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** G5 sub-accounts (UI Spec v1.4 §3.23, C7): owner side + invitation acceptance. */
class SubAccountServiceTest {

    private static final String OWNER = "owner@example.com";
    private static final String SUB_EMAIL = "ketoan@example.com";

    private final WeInvoiceDb db = mock(WeInvoiceDb.class);
    private final SubAccountRepository subs = mock(SubAccountRepository.class);
    private final WeInvoiceAccountRepository accounts = mock(WeInvoiceAccountRepository.class);
    private final WeInvoiceAccountService accountService = mock(WeInvoiceAccountService.class);
    private final AccountHistoryRepository history = mock(AccountHistoryRepository.class);
    private final AuthCodes codes = mock(AuthCodes.class);
    private final AuthTokenRepository tokens = mock(AuthTokenRepository.class);
    private final WeInvoiceMailer mailer = mock(WeInvoiceMailer.class);
    private final CompanyAccessGuard guard = mock(CompanyAccessGuard.class);
    private final CompanyConnectionRepository companies = mock(CompanyConnectionRepository.class);
    private final TokenRevocationService revocation = mock(TokenRevocationService.class);
    private final TransactionTemplate tx = mock(TransactionTemplate.class);
    private final TransactionStatus status = mock(TransactionStatus.class);

    private SubAccountService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        service = new SubAccountService(db, subs, accounts, accountService, history, codes, tokens, mailer, guard, companies, revocation);
        when(db.enabled()).thenReturn(true);
        when(db.tx()).thenReturn(tx);
        doAnswer(i -> {
            ((Consumer<TransactionStatus>) i.getArgument(0)).accept(status);
            return null;
        }).when(tx).executeWithoutResult(any());
        when(tx.execute(any())).thenAnswer(i -> ((TransactionCallback<?>) i.getArgument(0)).doInTransaction(status));
        when(guard.ownerId()).thenReturn(OWNER);
        when(guard.userId()).thenReturn(OWNER);
        when(companies.verifiedMsts(OWNER)).thenReturn(List.of("1201496252", "0101243150"));
        when(accountService.base()).thenReturn("https://winv.example.vn");
        when(mailer.send(any(), any(), any())).thenReturn(MailResult.ok());
        when(codes.issueInvite(anyString(), eq(AuthCodes.INVITE_MINUTES))).thenReturn("tok");
    }

    private static SubRow row(String status, String userId) {
        return new SubRow("s1", OWNER, "Kế toán", SUB_EMAIL, userId, List.of("1201496252"), List.of("view", "download"),
                status, "20261217000000");
    }

    private static WeInvoiceAccount subAccount(String id) {
        return new WeInvoiceAccount(id, "Kế toán", SUB_EMAIL, "0901234567", null, null, "hash", "VI", true,
                WeInvoiceAccount.ACTIVE, null, WeInvoiceAccount.SUB, OWNER, null, false, 0, "20261217000000");
    }

    private static String code(Throwable t) {
        return ((BusinessException) t).getCode();
    }

    @Test
    void create_invitesByEmail_withAnInviteLink() {
        when(subs.find(eq(OWNER), anyString())).thenReturn(Optional.of(row(SubAccountRepository.INVITED, null)));

        var res = service.create(new SubAccountRequest("Kế toán", SUB_EMAIL, List.of("1201496252"), List.of("view", "download")));

        assertThat(res.mail().sent()).isTrue();
        assertThat(res.item().status()).isEqualTo("invited");
        verify(subs).insert(anyString(), eq(OWNER), eq("Kế toán"), eq(SUB_EMAIL), eq(List.of("view", "download")), eq(OWNER));
        verify(subs).replaceMsts(anyString(), eq(List.of("1201496252")));
        ArgumentCaptor<MailTemplate> mail = ArgumentCaptor.forClass(MailTemplate.class);
        verify(mailer).send(eq(SUB_EMAIL), isNull(), mail.capture());
        assertThat(mail.getValue().code()).isEqualTo(MailTemplates.INVITE);
    }

    @Test
    void create_onlyOwnersVerifiedTaxCodes_atLeastOnePermission() {
        assertThatThrownBy(() -> service.create(new SubAccountRequest("A", SUB_EMAIL, List.of("9999999999"), List.of("view"))))
                .satisfies(t -> assertThat(code(t)).isEqualTo("WBE3071"));
        assertThatThrownBy(() -> service.create(new SubAccountRequest("A", SUB_EMAIL, List.of(), List.of("view"))))
                .satisfies(t -> assertThat(code(t)).isEqualTo("WBE3071"));
        assertThatThrownBy(() -> service.create(new SubAccountRequest("A", SUB_EMAIL, List.of("1201496252"), List.of())))
                .satisfies(t -> assertThat(code(t)).isEqualTo("WBE3072"));
        assertThatThrownBy(() -> service.create(new SubAccountRequest("A", SUB_EMAIL, List.of("1201496252"), List.of("admin"))))
                .satisfies(t -> assertThat(code(t)).isEqualTo("WBE3072"));
        assertThatThrownBy(() -> service.create(new SubAccountRequest(" ", SUB_EMAIL, List.of("1201496252"), List.of("view"))))
                .satisfies(t -> assertThat(code(t)).isEqualTo("WBE3070"));
        verify(subs, never()).insert(any(), any(), any(), any(), any(), any());
    }

    @Test
    void subAccountCannotManageSubAccounts() {
        doThrow(new BusinessException("WBE3066")).when(guard).requireOwner();
        assertThatThrownBy(service::list).satisfies(t -> assertThat(code(t)).isEqualTo("WBE3066"));
    }

    @Test
    void lock_stopsTheLogin_andEndsItsSessions() {
        when(subs.find(OWNER, "s1")).thenReturn(Optional.of(row(SubAccountRepository.ACTIVE, "ketoan01")));
        when(accounts.find("ketoan01")).thenReturn(Optional.of(subAccount("ketoan01")));

        service.lock("s1");

        verify(subs).setStatus("s1", SubAccountRepository.LOCKED);
        verify(accounts).setStatus("ketoan01", WeInvoiceAccount.STOPPED);
        verify(revocation).revokeAllForUser(eq("ketoan01"), any(Instant.class));
    }

    @Test
    void lock_ofAnInvitation_isWrongState() {
        when(subs.find(OWNER, "s1")).thenReturn(Optional.of(row(SubAccountRepository.INVITED, null)));
        assertThatThrownBy(() -> service.lock("s1")).satisfies(t -> assertThat(code(t)).isEqualTo("WBE3073"));
    }

    @Test
    void foreignSubAccount_isNotFound() {
        when(subs.find(OWNER, "other")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.delete("other")).satisfies(t -> assertThat(code(t)).isEqualTo("WBE3068"));
    }

    @Test
    void delete_voidsTheInvitation_deletesTheLogin_andEndsSessions() {
        when(subs.find(OWNER, "s1")).thenReturn(Optional.of(row(SubAccountRepository.ACTIVE, "ketoan01")));
        when(accounts.find("ketoan01")).thenReturn(Optional.of(subAccount("ketoan01")));
        when(tokens.latestForSub(AuthTokenRepository.INVITE, "s1")).thenReturn(Optional.of(
                new AuthToken("t9", AuthTokenRepository.INVITE, null, "s1", "h", "29991231000000", 0, false, "x")));

        service.delete("s1");

        verify(subs).softDelete("s1");
        verify(codes).consumeToken("t9");
        verify(accounts).softDelete("ketoan01");
        verify(revocation).revokeAllForUser(eq("ketoan01"), any(Instant.class));
    }

    // ---------------------------------------------------------------- invitee

    private void openInvitation() {
        when(codes.openInvite("tok")).thenReturn(Optional.of(
                new AuthToken("t1", AuthTokenRepository.INVITE, null, "s1", "h", "29991231000000", 0, false, "x")));
        when(subs.findById("s1")).thenReturn(Optional.of(row(SubAccountRepository.INVITED, null)));
    }

    @Test
    void acceptInvite_createsAnActiveSubLogin_linksIt_andSignsIn() {
        openInvitation();
        when(accountService.encode(anyString())).thenReturn("bcrypt");
        when(codes.consumeToken("t1")).thenReturn(true);
        when(accounts.insert(any())).thenReturn(true);
        when(subs.activate("s1", "ketoan01")).thenReturn(true);
        when(accounts.find("ketoan01")).thenReturn(Optional.of(subAccount("ketoan01")));
        LoginResponse session = mock(LoginResponse.class);
        when(accountService.issue(any(), eq("VI"))).thenReturn(session);

        LoginResponse res = service.acceptInvite(
                new InviteAcceptRequest("tok", "ketoan01", "0901234567", null, "Hoadon#2026", true), "VI");

        assertThat(res).isSameAs(session);
        ArgumentCaptor<NewAccount> acc = ArgumentCaptor.forClass(NewAccount.class);
        verify(accounts).insert(acc.capture());
        assertThat(acc.getValue().role()).isEqualTo(WeInvoiceAccount.SUB);
        assertThat(acc.getValue().status()).isEqualTo(WeInvoiceAccount.ACTIVE);
        assertThat(acc.getValue().eml()).isEqualTo(SUB_EMAIL);
        verify(history).recordLogin(eq("ketoan01"), eq(true), eq("invite"), any(), any());
    }

    @Test
    void acceptInvite_usedOrExpiredLink_isInvalid() {
        when(codes.openInvite("tok")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.acceptInvite(
                new InviteAcceptRequest("tok", "ketoan01", "0901234567", null, "Hoadon#2026", true), "VI"))
                .satisfies(t -> assertThat(code(t)).isEqualTo("WBE3063"));

        openInvitation();
        when(accountService.encode(anyString())).thenReturn("bcrypt");
        when(codes.consumeToken("t1")).thenReturn(false);   // a parallel accept won the race
        assertThatThrownBy(() -> service.acceptInvite(
                new InviteAcceptRequest("tok", "ketoan01", "0901234567", null, "Hoadon#2026", true), "VI"))
                .satisfies(t -> assertThat(code(t)).isEqualTo("WBE3063"));
        verify(accounts, never()).insert(any());
    }

    @Test
    void acceptInvite_takenIdOrWeakPassword_isRejectedBeforeAnyWrite() {
        openInvitation();
        when(accountService.taken("ketoan01")).thenReturn(true);
        assertThatThrownBy(() -> service.acceptInvite(
                new InviteAcceptRequest("tok", "ketoan01", "0901234567", null, "Hoadon#2026", true), "VI"))
                .satisfies(t -> assertThat(code(t)).isEqualTo(WeInvoiceAccountService.CODE_TAKEN));
        assertThatThrownBy(() -> service.acceptInvite(
                new InviteAcceptRequest("tok", "ketoan02", "0901234567", null, "weak", true), "VI"))
                .satisfies(t -> assertThat(code(t)).isEqualTo(WeInvoiceAccountService.CODE_PW_RULE));
        verify(codes, never()).consumeToken(any());
    }
}
