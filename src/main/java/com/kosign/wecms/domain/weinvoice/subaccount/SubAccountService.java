package com.kosign.wecms.domain.weinvoice.subaccount;

import com.kosign.wecms.common.exception.BusinessException;
import com.kosign.wecms.common.security.TokenRevocationService;
import com.kosign.wecms.common.tenant.TenantContext;
import com.kosign.wecms.domain.auth.dto.LoginResponse;
import com.kosign.wecms.domain.weinvoice.account.AccountDtos.InviteAcceptRequest;
import com.kosign.wecms.domain.weinvoice.account.AccountDtos.InviteInfo;
import com.kosign.wecms.domain.weinvoice.account.AccountDtos.MailStatus;
import com.kosign.wecms.domain.weinvoice.account.AccountHistoryRepository;
import com.kosign.wecms.domain.weinvoice.account.AccountRules;
import com.kosign.wecms.domain.weinvoice.account.AuthCodes;
import com.kosign.wecms.domain.weinvoice.account.AuthTokenRepository;
import com.kosign.wecms.domain.weinvoice.account.AuthTokenRepository.AuthToken;
import com.kosign.wecms.domain.weinvoice.account.RequestInfo;
import com.kosign.wecms.domain.weinvoice.account.WeInvoiceAccount;
import com.kosign.wecms.domain.weinvoice.account.WeInvoiceAccountRepository;
import com.kosign.wecms.domain.weinvoice.account.WeInvoiceAccountRepository.NewAccount;
import com.kosign.wecms.domain.weinvoice.account.WeInvoiceAccountService;
import com.kosign.wecms.domain.weinvoice.account.mail.MailTemplates;
import com.kosign.wecms.domain.weinvoice.account.mail.WeInvoiceMailer;
import com.kosign.wecms.domain.weinvoice.account.mail.WeInvoiceMailer.MailResult;
import com.kosign.wecms.domain.weinvoice.common.AccountScope;
import com.kosign.wecms.domain.weinvoice.common.CompanyAccessGuard;
import com.kosign.wecms.domain.weinvoice.common.WeInvoiceTime;
import com.kosign.wecms.domain.weinvoice.config.WeInvoiceDb;
import com.kosign.wecms.domain.weinvoice.repository.CompanyConnectionRepository;
import com.kosign.wecms.domain.weinvoice.repository.CompanyConnectionRepository.CompanyRow;
import com.kosign.wecms.domain.weinvoice.subaccount.SubAccountDtos.SubAccountItem;
import com.kosign.wecms.domain.weinvoice.subaccount.SubAccountDtos.SubAccountRequest;
import com.kosign.wecms.domain.weinvoice.subaccount.SubAccountDtos.SubAccountResult;
import com.kosign.wecms.domain.weinvoice.subaccount.SubAccountRepository.SubRow;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Sub-accounts of an owner (UI Spec v1.4 §3.23, G5). The owner invites by e-mail (C7, link valid 72 hours); the
 * invitee chooses a login id and password on the invitation page and then works on the owner's data within the
 * MSTs and permissions given. Codes, links and the invitee's id never appear in a notice on screen.
 * docs/features/addon-service/weinvoice/weinvoice-account-system-2026-12-17.md
 */
@Slf4j
@Service
public class SubAccountService {

    static final String CODE_OWNER_ONLY = "WBE3066";
    static final String CODE_NOT_FOUND = "WBE3068";
    static final String CODE_INVITE_INVALID = "WBE3063";
    static final String CODE_NAME = "WBE3070";
    static final String CODE_MST = "WBE3071";
    static final String CODE_PERM = "WBE3072";
    static final String CODE_STATE = "WBE3073";

    /** Vietnamese permission labels used in the invitation e-mail (same as the screen's VI labels). */
    private static final Map<String, String> PERM_LABEL_VI = new LinkedHashMap<>();

    static {
        PERM_LABEL_VI.put("view", "Xem hoá đơn");
        PERM_LABEL_VI.put("download", "Tải XML/PDF");
        PERM_LABEL_VI.put("sync", "Đồng bộ");
        PERM_LABEL_VI.put("upload", "Tải lên");
        PERM_LABEL_VI.put("tag", "Gắn tag");
        PERM_LABEL_VI.put("check", "Kiểm tra");
        PERM_LABEL_VI.put("report", "Báo cáo");
        PERM_LABEL_VI.put("connect", "Kết nối");
    }

    private final WeInvoiceDb db;
    private final SubAccountRepository subs;
    private final WeInvoiceAccountRepository accounts;
    private final WeInvoiceAccountService accountService;
    private final AccountHistoryRepository history;
    private final AuthCodes codes;
    private final AuthTokenRepository tokens;
    private final WeInvoiceMailer mailer;
    private final CompanyAccessGuard guard;
    private final CompanyConnectionRepository companies;
    private final TokenRevocationService revocation;

    public SubAccountService(WeInvoiceDb db, SubAccountRepository subs, WeInvoiceAccountRepository accounts,
                             WeInvoiceAccountService accountService, AccountHistoryRepository history, AuthCodes codes,
                             AuthTokenRepository tokens, WeInvoiceMailer mailer, CompanyAccessGuard guard,
                             CompanyConnectionRepository companies, TokenRevocationService revocation) {
        this.db = db;
        this.subs = subs;
        this.accounts = accounts;
        this.accountService = accountService;
        this.history = history;
        this.codes = codes;
        this.tokens = tokens;
        this.mailer = mailer;
        this.guard = guard;
        this.companies = companies;
        this.revocation = revocation;
    }

    // ------------------------------------------------------------------ owner side

    public List<SubAccountItem> list() {
        String owner = owner();
        String now = WeInvoiceTime.nowDtm();
        return subs.list(owner).stream().map(r -> toItem(r, now)).toList();
    }

    /** Creates an INVITED sub-account and e-mails the invitation (C7). */
    public SubAccountResult create(SubAccountRequest req) {
        String owner = owner();
        String name = requireName(req.name());
        String email = req.email() == null ? "" : req.email().trim();
        if (!AccountRules.validEmail(email)) throw new BusinessException(WeInvoiceAccountService.CODE_BAD_EMAIL);
        List<String> msts = requireMsts(owner, req.taxIds());
        List<String> perms = requirePerms(req.perms());
        String subId = UUID.randomUUID().toString();
        db.tx().executeWithoutResult(st -> {
            subs.insert(subId, owner, name, email, perms, guard.userId());
            subs.replaceMsts(subId, msts);
        });
        SubRow row = subs.find(owner, subId).orElseThrow();
        MailResult mail = sendInvite(row);
        log.info("WeInvoice sub-account invited by {}", owner);
        return new SubAccountResult(toItem(row, WeInvoiceTime.nowDtm()), MailStatus.of(mail));
    }

    /** Name, MSTs and permissions; the e-mail is fixed once invited (§3.23). */
    public SubAccountItem update(String subId, SubAccountRequest req) {
        String owner = owner();
        SubRow row = require(owner, subId);
        String name = requireName(req.name());
        List<String> msts = requireMsts(owner, req.taxIds());
        List<String> perms = requirePerms(req.perms());
        db.tx().executeWithoutResult(st -> {
            subs.update(row.subId(), name, perms);
            subs.replaceMsts(row.subId(), msts);
        });
        return toItem(subs.find(owner, subId).orElseThrow(), WeInvoiceTime.nowDtm());
    }

    public MailStatus resendInvite(String subId) {
        SubRow row = require(owner(), subId);
        if (!SubAccountRepository.INVITED.equals(row.status())) throw new BusinessException(CODE_STATE);
        return MailStatus.of(sendInvite(row));
    }

    /** "Gửi email đặt lại mật khẩu" — the code goes to the sub-account's own e-mail (C4). */
    public MailStatus sendReset(String subId) {
        SubRow row = require(owner(), subId);
        WeInvoiceAccount a = linkedAccount(row).orElseThrow(() -> new BusinessException(CODE_STATE));
        return MailStatus.of(accountService.sendReset(a));
    }

    /** Locks the sub-account: its login stops and its open sessions end. */
    public SubAccountItem lock(String subId) {
        String owner = owner();
        SubRow row = require(owner, subId);
        if (!SubAccountRepository.ACTIVE.equals(row.status())) throw new BusinessException(CODE_STATE);
        subs.setStatus(row.subId(), SubAccountRepository.LOCKED);
        linkedAccount(row).ifPresent(a -> {
            accounts.setStatus(a.userId(), WeInvoiceAccount.STOPPED);
            revocation.revokeAllForUser(a.userId(), Instant.now());
        });
        return toItem(subs.find(owner, subId).orElseThrow(), WeInvoiceTime.nowDtm());
    }

    /** Unlocks: an owner lock and the 30-minute wrong-password lock alike. */
    public SubAccountItem unlock(String subId) {
        String owner = owner();
        SubRow row = require(owner, subId);
        if (SubAccountRepository.INVITED.equals(row.status())) throw new BusinessException(CODE_STATE);
        subs.setStatus(row.subId(), SubAccountRepository.ACTIVE);
        linkedAccount(row).ifPresent(a -> {
            accounts.setStatus(a.userId(), WeInvoiceAccount.ACTIVE);
            accounts.clearLock(a.userId());
        });
        return toItem(subs.find(owner, subId).orElseThrow(), WeInvoiceTime.nowDtm());
    }

    /** Removes the sub-account: open invitation voided, login deleted, sessions ended. The id is never reused. */
    public void delete(String subId) {
        SubRow row = require(owner(), subId);
        subs.softDelete(row.subId());
        tokens.latestForSub(AuthTokenRepository.INVITE, row.subId()).ifPresent(t -> codes.consumeToken(t.tknId()));
        linkedAccount(row).ifPresent(a -> {
            accounts.softDelete(a.userId());
            revocation.revokeAllForUser(a.userId(), Instant.now());
        });
        log.info("WeInvoice sub-account removed by {}", row.ownerId());
    }

    // ------------------------------------------------------------------ invitee side (public)

    /** Invitation page: who invited, the invitee's e-mail, a free default id, ids already using that e-mail (masked). */
    public InviteInfo inviteInfo(String token) {
        Invite inv = openInvite(token);
        List<String> existing = accounts.findByEmail(inv.row().email()).stream()
                .map(a -> AccountRules.maskId(a.userId())).toList();
        String wanted = inv.row().email();
        String suggested = accountService.taken(wanted) ? accountService.suggestions(wanted).stream().findFirst().orElse(null) : wanted;
        return new InviteInfo(inv.row().email(), inv.row().name(), inv.company(), inv.inviter(), suggested, existing);
    }

    /** Creates the sub-account's login (role SUB, ACTIVE), links it, and signs it in. */
    public LoginResponse acceptInvite(InviteAcceptRequest req, String langCd) {
        Invite inv = openInvite(req.token());
        if (!Boolean.TRUE.equals(req.agree())) throw new BusinessException(WeInvoiceAccountService.CODE_AGREE);
        SubRow row = inv.row();
        String userId = req.userId() == null || req.userId().isBlank() ? row.email() : req.userId().trim();
        if (!AccountRules.validId(userId)) throw new BusinessException(WeInvoiceAccountService.CODE_BAD_ID);
        if (!AccountRules.validPhone(req.clphNo())) throw new BusinessException(WeInvoiceAccountService.CODE_BAD_PHONE);
        if (!AccountRules.passwordOk(req.userPw(), userId, row.email())) throw new BusinessException(WeInvoiceAccountService.CODE_PW_RULE);
        if (accountService.taken(userId)) throw new BusinessException(WeInvoiceAccountService.CODE_TAKEN, userId);
        String name = req.userNm() == null || req.userNm().isBlank() ? row.name() : req.userNm().trim();
        String hash = accountService.encode(req.userPw());
        Boolean ok = db.tx().execute(st -> {
            if (!codes.consumeToken(inv.token().tknId())) return false;
            if (!accounts.insert(new NewAccount(userId, name, row.email(), AccountRules.normPhone(req.clphNo()), null, null,
                    hash, langCd, WeInvoiceAccount.ACTIVE, WeInvoiceAccount.SUB, row.ownerId(), "INVITE"))) {
                st.setRollbackOnly();
                return null;
            }
            if (!subs.activate(row.subId(), userId)) {
                st.setRollbackOnly();
                return false;
            }
            history.addPassword(userId, hash);
            return true;
        });
        if (ok == null) throw new BusinessException(WeInvoiceAccountService.CODE_TAKEN, userId);
        if (!ok) throw new BusinessException(CODE_INVITE_INVALID);
        accounts.recordSuccess(userId);
        history.recordLogin(userId, true, "invite", RequestInfo.userAgent(), RequestInfo.ip());
        log.info("WeInvoice invitation accepted for owner {}", row.ownerId());
        return accountService.issue(accounts.find(userId).orElseThrow(), langCd);
    }

    // ------------------------------------------------------------------ helpers

    private record Invite(AuthToken token, SubRow row, String inviter, String company) {
    }

    private Invite openInvite(String token) {
        if (!db.enabled()) throw new BusinessException("WBE3041");
        AuthToken t = codes.openInvite(token).orElseThrow(() -> new BusinessException(CODE_INVITE_INVALID));
        SubRow row = subs.findById(t.subId())
                .filter(r -> SubAccountRepository.INVITED.equals(r.status()))
                .orElseThrow(() -> new BusinessException(CODE_INVITE_INVALID));
        Optional<WeInvoiceAccount> owner = accounts.find(row.ownerId());
        String inviter = owner.map(WeInvoiceAccount::userNm).orElse(row.ownerId());
        return new Invite(t, row, inviter, companyName(row.ownerId(), owner));
    }

    private MailResult sendInvite(SubRow row) {
        String token = codes.issueInvite(row.subId(), AuthCodes.INVITE_MINUTES);
        Optional<WeInvoiceAccount> owner = accounts.find(row.ownerId());
        String inviter = owner.map(WeInvoiceAccount::userNm)
                .orElseGet(() -> TenantContext.currentUserNm() == null ? row.ownerId() : TenantContext.currentUserNm());
        List<String> permLabels = row.perms().stream().map(p -> PERM_LABEL_VI.getOrDefault(p, p)).toList();
        String link = accountService.base() + "/invite/?t=" + token;
        return mailer.send(row.email(), null,
                MailTemplates.invite(row.name(), inviter, companyName(row.ownerId(), owner), row.msts(), permLabels, link));
    }

    private String companyName(String ownerId, Optional<WeInvoiceAccount> owner) {
        String fromAccount = owner.map(WeInvoiceAccount::cmpnNm).filter(s -> !s.isBlank()).orElse(null);
        if (fromAccount != null) return fromAccount;
        return companies.listActive(ownerId).stream().map(CompanyRow::companyName)
                .filter(n -> n != null && !n.isBlank()).findFirst().orElse("WeInvoice");
    }

    private Optional<WeInvoiceAccount> linkedAccount(SubRow row) {
        return row.userId() == null ? Optional.empty() : accounts.find(row.userId()).filter(a -> !a.deleted());
    }

    private String owner() {
        guard.requireOwner();
        if (!db.enabled()) throw new BusinessException("WBE3041");
        return guard.ownerId();
    }

    private SubRow require(String owner, String subId) {
        return subs.find(owner, subId).orElseThrow(() -> new BusinessException(CODE_NOT_FOUND));
    }

    private static String requireName(String name) {
        if (name == null || name.isBlank()) throw new BusinessException(CODE_NAME);
        return name.trim();
    }

    /** At least one, each one of the owner's verified MSTs. */
    private List<String> requireMsts(String owner, List<String> taxIds) {
        List<String> wanted = taxIds == null ? List.of() : taxIds.stream().filter(t -> t != null && !t.isBlank())
                .map(String::trim).distinct().toList();
        List<String> owned = companies.verifiedMsts(owner);
        if (wanted.isEmpty() || !owned.containsAll(wanted)) throw new BusinessException(CODE_MST);
        return wanted;
    }

    private static List<String> requirePerms(List<String> perms) {
        List<String> wanted = perms == null ? List.of() : AccountScope.PERMS.stream().filter(perms::contains).toList();
        if (wanted.isEmpty()) throw new BusinessException(CODE_PERM);
        return wanted;
    }

    private SubAccountItem toItem(SubRow r, String now) {
        boolean autoLocked = linkedAccount(r).map(a -> a.lockedAt(now)).orElse(false);
        return new SubAccountItem(r.subId(), r.name(), r.email(), r.msts(), r.perms(),
                r.status().toLowerCase(java.util.Locale.ROOT), r.userId(), autoLocked, WeInvoiceTime.dtmToIso(r.regDtm()));
    }
}
