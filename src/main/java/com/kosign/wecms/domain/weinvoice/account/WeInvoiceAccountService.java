package com.kosign.wecms.domain.weinvoice.account;

import com.kosign.wecms.common.exception.BusinessException;
import com.kosign.wecms.common.security.JwtTokenProvider;
import com.kosign.wecms.common.security.TokenRevocationService;
import com.kosign.wecms.common.tenant.TenantContext;
import com.kosign.wecms.domain.auth.dto.LoginResponse;
import com.kosign.wecms.domain.auth.dto.MeResponse;
import com.kosign.wecms.domain.auth.repository.UserInfmRepository;
import com.kosign.wecms.domain.weinvoice.account.AccountDtos.ChangePasswordRequest;
import com.kosign.wecms.domain.weinvoice.account.AccountDtos.FindIdResponse;
import com.kosign.wecms.domain.weinvoice.account.AccountDtos.IdCheckResponse;
import com.kosign.wecms.domain.weinvoice.account.AccountDtos.LoginHistoryItem;
import com.kosign.wecms.domain.weinvoice.account.AccountDtos.MailStatus;
import com.kosign.wecms.domain.weinvoice.account.AccountDtos.MaskedAccount;
import com.kosign.wecms.domain.weinvoice.account.AccountDtos.PasswordChangeResponse;
import com.kosign.wecms.domain.weinvoice.account.AccountDtos.ProfileResponse;
import com.kosign.wecms.domain.weinvoice.account.AccountDtos.ProfileUpdateRequest;
import com.kosign.wecms.domain.weinvoice.account.AccountDtos.SignupResponse;
import com.kosign.wecms.domain.weinvoice.account.WeInvoiceAccountRepository.NewAccount;
import com.kosign.wecms.domain.weinvoice.account.mail.MailTemplates;
import com.kosign.wecms.domain.weinvoice.account.mail.WeInvoiceMailer;
import com.kosign.wecms.domain.weinvoice.account.mail.WeInvoiceMailer.MailResult;
import com.kosign.wecms.domain.weinvoice.common.WeInvoiceTime;
import com.kosign.wecms.domain.weinvoice.config.WeInvoiceDb;
import com.kosign.wecms.domain.weinvoice.config.WeInvoiceProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * WeInvoice-owned accounts ({@code winv_user_infm}) — UI Spec v1.4 §3.23 / §3.24
 * (docs/features/addon-service/weinvoice/weinvoice-account-system-2026-12-17.md; first version:
 * weinvoice-self-signup-2026-11-13.md).
 *
 * <p>A token issued here carries {@code bizKey = }{@value #BIZ_KEY} — not a WeCMS company — so {@code AuthService}
 * can route {@code /me} and logout back here. WeInvoice endpoints read the subject; a sub-account's data owner is
 * resolved by {@code CompanyAccessGuard}.
 */
@Slf4j
@Service
public class WeInvoiceAccountService {

    /** JWT {@code bizKey} claim of a WeInvoice account. Never a real BIZ_KEY (those are {@code VN_…_000001}). */
    public static final String BIZ_KEY = "WEINVOICE";
    /** Trial length started at e-mail verification (§3.23). */
    public static final int TRIAL_DAYS = 14;
    static final int HISTORY_ROWS = 10;

    public static final String CODE_BAD_CREDENTIALS = "WBE1009";
    public static final String CODE_STOPPED         = "WBE3074";
    public static final String CODE_DELETED         = "WBE1128";
    public static final String CODE_UNAUTHENTICATED = "WBE1401";
    public static final String CODE_BAD_EMAIL       = "WBE3038";
    public static final String CODE_TAKEN           = "WBE3040";
    public static final String CODE_UNAVAILABLE     = "WBE3041";
    public static final String CODE_PENDING         = "WBE3052";
    public static final String CODE_LOCKED          = "WBE3053";
    public static final String CODE_BAD_ID          = "WBE3054";
    public static final String CODE_BAD_PHONE       = "WBE3055";
    public static final String CODE_PW_RULE         = "WBE3056";
    public static final String CODE_PW_REUSED       = "WBE3057";
    public static final String CODE_PW_CURRENT      = "WBE3058";
    public static final String CODE_BAD_MST         = "WBE3059";
    public static final String CODE_NOTHING_PENDING = "WBE3065";
    public static final String CODE_AGREE           = "WBE3069";

    private static final DateTimeFormatter DTM_14 = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static final DateTimeFormatter YMD = DateTimeFormatter.BASIC_ISO_DATE;

    private final WeInvoiceDb db;
    private final WeInvoiceAccountRepository accounts;
    private final AccountHistoryRepository history;
    private final AuthCodes codes;
    private final WeInvoiceMailer mailer;
    private final UserInfmRepository wecmsUsers;
    private final PasswordEncoder verifier;
    private final JwtTokenProvider tokens;
    private final TokenRevocationService revocation;
    private final WeInvoiceProperties props;
    private final BCryptPasswordEncoder bcrypt = new BCryptPasswordEncoder(10);

    public WeInvoiceAccountService(WeInvoiceDb db, WeInvoiceAccountRepository accounts, AccountHistoryRepository history,
                                   AuthCodes codes, WeInvoiceMailer mailer, UserInfmRepository wecmsUsers,
                                   PasswordEncoder verifier, JwtTokenProvider tokens, TokenRevocationService revocation,
                                   WeInvoiceProperties props) {
        this.db = db;
        this.accounts = accounts;
        this.history = history;
        this.codes = codes;
        this.mailer = mailer;
        this.wecmsUsers = wecmsUsers;
        this.verifier = verifier;
        this.tokens = tokens;
        this.revocation = revocation;
        this.props = props;
    }

    public static boolean isWeInvoiceToken(String bizKey) {
        return BIZ_KEY.equals(bizKey);
    }

    // ------------------------------------------------------------------ login

    /**
     * Login against {@code winv_user_infm}. Empty when WeInvoice is disabled or the id is not a WeInvoice account —
     * the caller then runs the WeCMS login unchanged.
     *
     * <p>Order (§3.23): deleted → 30-minute lock (refused without checking the password, so guessing stops) →
     * password (5th consecutive wrong one locks + e-mail C6) → pending / stopped get their own message, but only
     * after a correct password so the status of an account is not revealed to someone who does not know it.
     */
    public Optional<LoginResponse> login(String userId, String password, String langCd) {
        if (!db.enabled() || userId == null || userId.isBlank()) return Optional.empty();
        Optional<WeInvoiceAccount> found;
        try {
            found = accounts.find(userId.trim());
        } catch (DataAccessException e) {
            // Table not created yet or the WeInvoice DB is down: WeCMS logins must keep working.
            log.warn("WeInvoice account lookup failed, falling back to the WeCMS login: {}", e.getMostSpecificCause().getMessage());
            return Optional.empty();
        }
        if (found.isEmpty()) return Optional.empty();
        WeInvoiceAccount a = found.get();
        String agent = RequestInfo.userAgent();
        String ip = RequestInfo.ip();
        if (a.deleted()) {
            history.recordLogin(a.userId(), false, "not_found", agent, ip);
            throw new BusinessException(CODE_BAD_CREDENTIALS);
        }
        String now = WeInvoiceTime.nowDtm();
        if (a.lockedAt(now)) {
            history.recordLogin(a.userId(), false, "locked", agent, ip);
            throw new BusinessException(CODE_LOCKED, minutesLeft(a.lockUntilDtm()));
        }
        if (!verifier.matches(password, a.userPw())) {
            String until = plusMinutesDtm(WeInvoiceAccountRepository.LOCK_MINUTES);
            if (accounts.recordFailure(a.userId(), until)) {
                log.warn("WeInvoice account {} locked for {} minutes after {} wrong passwords", a.userId(),
                        WeInvoiceAccountRepository.LOCK_MINUTES, WeInvoiceAccountRepository.LOCK_THRESHOLD);
                history.recordLogin(a.userId(), false, "locked_now", agent, ip);
                if (!a.pending()) {
                    mailer.send(a.eml(), a.userId(), MailTemplates.locked(base(), a.userNm(), a.userId(), toInstant(until),
                            RequestInfo.browserName(agent), WeInvoiceAccountRepository.LOCK_THRESHOLD));
                }
                throw new BusinessException(CODE_LOCKED, WeInvoiceAccountRepository.LOCK_MINUTES);
            }
            history.recordLogin(a.userId(), false, "bad_pw", agent, ip);
            throw new BusinessException(CODE_BAD_CREDENTIALS);
        }
        if (a.pending()) {
            history.recordLogin(a.userId(), false, "pending", agent, ip);
            throw new BusinessException(CODE_PENDING);
        }
        if (a.stopped()) {
            history.recordLogin(a.userId(), false, "stopped", agent, ip);
            throw new BusinessException(CODE_STOPPED);
        }
        accounts.recordSuccess(a.userId());
        history.recordLogin(a.userId(), true, null, agent, ip);
        return Optional.of(issue(a, langCd));
    }

    // ------------------------------------------------------------------ sign-up

    /** §3.23 id rule + uniqueness (WeInvoice and WeCMS ids), with free suggestions when taken. */
    public IdCheckResponse idCheck(String id) {
        requireEnabled();
        String v = id == null ? "" : id.trim();
        if (!AccountRules.validId(v)) return new IdCheckResponse(false, false, List.of());
        if (!taken(v)) return new IdCheckResponse(true, true, List.of());
        return new IdCheckResponse(true, false, suggestions(v));
    }

    /** Up to 3 free ids derived from {@code wanted}. */
    public List<String> suggestions(String wanted) {
        List<String> out = new ArrayList<>();
        for (String c : AccountRules.idCandidates(wanted)) {
            if (out.size() >= 3) break;
            if (!taken(c)) out.add(c);
        }
        return out;
    }

    /** Id used by a WeInvoice account (deleted included) or a WeCMS user. */
    public boolean taken(String id) {
        // A WeInvoice account is checked before WeCMS at login, so one with a WeCMS user's id would hijack that login.
        return accounts.exists(id) || wecmsUsers.existsByUserIdIgnoreCase(id);
    }

    /** Creates a PENDING account and e-mails the 6-digit code (C1). The account works only after {@link #verify}. */
    public SignupResponse signup(SignupRequest req, String langCd) {
        requireEnabled();
        if (!Boolean.TRUE.equals(req.agree())) throw new BusinessException(CODE_AGREE);
        String email = req.email().trim();
        if (!AccountRules.validEmail(email)) throw new BusinessException(CODE_BAD_EMAIL);
        String userId = req.userId() == null || req.userId().isBlank() ? email : req.userId().trim();
        if (!AccountRules.validId(userId)) throw new BusinessException(CODE_BAD_ID);
        if (!AccountRules.validPhone(req.clphNo())) throw new BusinessException(CODE_BAD_PHONE);
        if (!AccountRules.validTaxId(req.cmpnMst())) throw new BusinessException(CODE_BAD_MST);
        if (!AccountRules.passwordOk(req.userPw(), userId, email)) throw new BusinessException(CODE_PW_RULE);
        if (taken(userId)) throw new BusinessException(CODE_TAKEN, userId);
        String hash = bcrypt.encode(req.userPw());
        boolean created = accounts.insert(new NewAccount(userId, req.userNm().trim(), email, AccountRules.normPhone(req.clphNo()),
                blankToNull(req.cmpnNm()), blankToNull(req.cmpnMst()), hash, langCd, WeInvoiceAccount.PENDING,
                WeInvoiceAccount.OWNER, null, "SIGNUP"));
        if (!created) throw new BusinessException(CODE_TAKEN, userId);   // lost a race with the same id
        history.addPassword(userId, hash);
        log.info("WeInvoice sign-up (pending verification): {}", userId);
        MailResult mail = sendVerify(userId, req.userNm().trim(), email);
        return new SignupResponse(userId, AccountRules.maskEmail(email), MailStatus.of(mail));
    }

    /** "Gửi lại mã" — only a PENDING account, at most once per 60 seconds. */
    public MailStatus resendVerify(String userId) {
        requireEnabled();
        WeInvoiceAccount a = accounts.find(userId.trim()).filter(x -> !x.deleted() && x.pending())
                .orElseThrow(() -> new BusinessException(CODE_NOTHING_PENDING));
        codes.requireResendAllowed(AuthTokenRepository.VERIFY, a.userId());
        return MailStatus.of(sendVerify(a.userId(), a.userNm(), a.eml()));
    }

    private MailResult sendVerify(String userId, String name, String email) {
        String code = codes.issueCode(AuthTokenRepository.VERIFY, userId, AuthCodes.VERIFY_MINUTES);
        return mailer.send(email, userId, MailTemplates.verify(base(), name, userId, code, AuthCodes.VERIFY_MINUTES));
    }

    /** Code from e-mail C1 → ACTIVE, 14-day trial, welcome e-mail C2, signed in. */
    public LoginResponse verify(String userId, String code, String langCd) {
        requireEnabled();
        WeInvoiceAccount a = accounts.find(userId.trim()).filter(x -> !x.deleted() && x.pending())
                .orElseThrow(() -> new BusinessException(CODE_NOTHING_PENDING));
        codes.consume(AuthTokenRepository.VERIFY, a.userId(), code);
        LocalDate trialEnd = LocalDate.now(ZoneOffset.UTC).plusDays(TRIAL_DAYS - 1L);
        accounts.activate(a.userId(), trialEnd.format(YMD));
        accounts.recordSuccess(a.userId());
        history.recordLogin(a.userId(), true, "signup", RequestInfo.userAgent(), RequestInfo.ip());
        mailer.send(a.eml(), a.userId(), MailTemplates.welcome(base(), a.userNm(), a.userId(), AccountRules.maskEmail(a.eml()),
                trialEnd, props.maxCompanies()));
        log.info("WeInvoice account verified: {}", a.userId());
        return issue(accounts.find(a.userId()).orElse(a), langCd);
    }

    // ------------------------------------------------------------------ forgot id / password

    /**
     * Forgot ID by phone: the screen gets masked ids / e-mails; each e-mail receives the full ids of that phone that
     * use it (C3). Unknown phone → empty list (the screen says nothing was found).
     */
    public FindIdResponse findId(String phone) {
        requireEnabled();
        if (!AccountRules.validPhone(phone)) throw new BusinessException(CODE_BAD_PHONE);
        String digits = AccountRules.normPhone(phone);
        List<WeInvoiceAccount> found = accounts.findByPhone(digits);
        Map<String, List<WeInvoiceAccount>> byEmail = new LinkedHashMap<>();
        for (WeInvoiceAccount a : found) byEmail.computeIfAbsent(a.eml().toLowerCase(Locale.ROOT), k -> new ArrayList<>()).add(a);
        MailResult last = null;
        for (List<WeInvoiceAccount> group : byEmail.values()) {
            List<MailTemplates.IdLine> lines = group.stream()
                    .map(a -> new MailTemplates.IdLine(a.userId(), a.sub(), a.regDtm())).toList();
            MailResult r = mailer.send(group.get(0).eml(), group.get(0).userId(), MailTemplates.forgotId(base(), digits, lines));
            if (last == null || !r.sent()) last = r;
        }
        List<MaskedAccount> masked = found.stream()
                .map(a -> new MaskedAccount(AccountRules.maskId(a.userId()), AccountRules.maskEmail(a.eml()))).toList();
        return new FindIdResponse(masked, MailStatus.of(last));
    }

    /**
     * Forgot password step 1: id + e-mail must match an account; the answer is the same whether they do or not
     * (§3.23 "luôn báo đã gửi"), so nothing about the account leaks.
     */
    public void requestReset(String userId, String email) {
        requireEnabled();
        Optional<WeInvoiceAccount> a = accounts.find(userId.trim())
                .filter(x -> !x.deleted() && !x.stopped() && x.eml().equalsIgnoreCase(email.trim()));
        if (a.isEmpty()) {
            log.info("WeInvoice reset request without a matching account");
            return;
        }
        sendReset(a.get());
    }

    /** Sends a reset code (C4) to the account's e-mail — also used by the owner for a sub-account. */
    public MailResult sendReset(WeInvoiceAccount a) {
        String code = codes.issueCode(AuthTokenRepository.RESET, a.userId(), AuthCodes.RESET_MINUTES);
        return mailer.send(a.eml(), a.userId(), MailTemplates.reset(a.userNm(), a.userId(), code, AuthCodes.RESET_MINUTES,
                AuthCodes.MAX_TRIES));
    }

    /** Step 2: the code is right (counts wrong entries, does not consume). */
    public void checkReset(String userId, String code) {
        requireEnabled();
        WeInvoiceAccount a = resettable(userId);
        codes.check(AuthTokenRepository.RESET, a.userId(), code);
    }

    /**
     * Step 3: new password → unlock, sign out every other session, e-mail C5. Rule checked before the code is
     * consumed so a rejected password does not burn the code.
     */
    public void confirmReset(String userId, String code, String newPw) {
        requireEnabled();
        WeInvoiceAccount a = resettable(userId);
        codes.check(AuthTokenRepository.RESET, a.userId(), code);
        requireNewPassword(a, newPw);
        codes.consume(AuthTokenRepository.RESET, a.userId(), code);
        setPassword(a.userId(), newPw);
        accounts.clearLock(a.userId());
        revocation.revokeAllForUser(a.userId(), Instant.now());
        mailer.send(a.eml(), a.userId(), MailTemplates.changed(base(), a.userNm(), a.userId(), RequestInfo.browserName(), true));
        log.info("WeInvoice password reset: {}", a.userId());
    }

    private WeInvoiceAccount resettable(String userId) {
        return accounts.find(userId.trim()).filter(x -> !x.deleted() && !x.stopped())
                .orElseThrow(() -> new BusinessException(AuthCodes.CODE_EXPIRED));
    }

    // ------------------------------------------------------------------ signed in: password, profile, history

    /**
     * §3.23 order: (confirm match — screen) → current password → rule → not one of the last 3. Every other session is
     * signed out; the caller gets a fresh token to keep working (B3 "Các phiên đăng nhập khác đã bị đăng xuất").
     * E-mail C5.
     */
    public PasswordChangeResponse changePassword(ChangePasswordRequest req) {
        WeInvoiceAccount a = signedIn();
        if (!verifier.matches(req.currentPw(), a.userPw())) throw new BusinessException(CODE_PW_CURRENT);
        requireNewPassword(a, req.newPw());
        setPassword(a.userId(), req.newPw());
        // JWT iat has second precision: a cutoff on the second keeps the token issued just below.
        revocation.revokeAllForUser(a.userId(), Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS));
        String lang = TenantContext.currentLangCd() == null ? a.langCd() : TenantContext.currentLangCd().name();
        LoginResponse session = issue(a, lang);
        MailResult mail = mailer.send(a.eml(), a.userId(),
                MailTemplates.changed(base(), a.userNm(), a.userId(), RequestInfo.browserName(), false));
        return new PasswordChangeResponse(session, MailStatus.of(mail));
    }

    public ProfileResponse profile() {
        WeInvoiceAccount a = signedIn();
        String trial = a.trialEndDt() == null ? null
                : LocalDate.parse(a.trialEndDt(), YMD).toString();
        return new ProfileResponse(a.userId(), a.userNm(), a.eml(), a.clphNo(), a.cmpnNm(), a.cmpnMst(),
                a.sub() ? "sub" : "owner", trial);
    }

    public ProfileResponse updateProfile(ProfileUpdateRequest req) {
        WeInvoiceAccount a = signedIn();
        if (!AccountRules.validPhone(req.clphNo())) throw new BusinessException(CODE_BAD_PHONE);
        accounts.updateProfile(a.userId(), req.userNm().trim(), AccountRules.normPhone(req.clphNo()));
        return profile();
    }

    public List<LoginHistoryItem> loginHistory() {
        WeInvoiceAccount a = signedIn();
        return history.recentLogins(a.userId(), HISTORY_ROWS).stream()
                .map(h -> new LoginHistoryItem(h.at(), RequestInfo.browserName(h.agent()), h.ok(), h.reason())).toList();
    }

    /** {@code /me} for a WeInvoice token: the account must still be usable. */
    public MeResponse me(TenantContext.Principal principal) {
        WeInvoiceAccount a = db.enabled() ? accounts.find(principal.userId()).orElse(null) : null;
        if (a == null || !a.usable()) {
            log.warn("/auth/me rejected: WeInvoice account {} no longer eligible", principal.userId());
            throw new BusinessException(CODE_UNAUTHENTICATED);
        }
        String lang = principal.langCd() != null ? principal.langCd().name() : "EN";
        return new MeResponse(a.userId(), a.userNm(), BIZ_KEY, lang, nullToEmpty(a.cmpnNm()),
                TenantContext.AUTH_GR_USER, null, null, true, List.of());
    }

    // ------------------------------------------------------------------ shared

    /** Rule + last-3 check of a new password ({@code WBE3056} / {@code WBE3057}). */
    void requireNewPassword(WeInvoiceAccount a, String newPw) {
        if (!AccountRules.passwordOk(newPw, a.userId(), a.eml())) throw new BusinessException(CODE_PW_RULE);
        List<String> last = new ArrayList<>(history.lastPasswords(a.userId(), AccountRules.PW_HISTORY));
        if (last.isEmpty()) last.add(a.userPw());
        for (String old : last) {
            if (old != null && verifier.matches(newPw, old)) throw new BusinessException(CODE_PW_REUSED, AccountRules.PW_HISTORY);
        }
    }

    void setPassword(String userId, String pw) {
        String hash = bcrypt.encode(pw);
        accounts.updatePassword(userId, hash);
        history.addPassword(userId, hash);
    }

    public String encode(String pw) {
        return bcrypt.encode(pw);
    }

    WeInvoiceAccount signedIn() {
        requireEnabled();
        String id = TenantContext.currentUserId();
        return accounts.find(id == null ? "" : id).filter(WeInvoiceAccount::usable)
                .orElseThrow(() -> new BusinessException(CODE_UNAUTHENTICATED));
    }

    public LoginResponse issue(WeInvoiceAccount a, String langCd) {
        String token = tokens.issue(a.userId(), a.userNm(), BIZ_KEY, langCd, TenantContext.AUTH_GR_USER, null);
        return LoginResponse.authenticated(token, "Bearer", tokens.expiresInSeconds(), a.userId(), a.userNm(), BIZ_KEY,
                langCd, nullToEmpty(a.cmpnNm()), TenantContext.AUTH_GR_USER, null, null);
    }

    public String base() {
        String b = props.webBase();
        return b == null ? "" : b;
    }

    private void requireEnabled() {
        if (!db.enabled()) throw new BusinessException(CODE_UNAVAILABLE);
    }

    private static String plusMinutesDtm(int minutes) {
        return LocalDateTime.now(ZoneOffset.UTC).plusMinutes(minutes).format(DTM_14);
    }

    private static Instant toInstant(String dtm) {
        return LocalDateTime.parse(dtm, DTM_14).toInstant(ZoneOffset.UTC);
    }

    static long minutesLeft(String untilDtm) {
        long s = java.time.Duration.between(Instant.now(), toInstant(untilDtm)).getSeconds();
        return Math.max(1, (s + 59) / 60);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
