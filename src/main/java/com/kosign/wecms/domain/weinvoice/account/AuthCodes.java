package com.kosign.wecms.domain.weinvoice.account;

import com.kosign.wecms.common.exception.BusinessException;
import com.kosign.wecms.domain.weinvoice.account.AuthTokenRepository.AuthToken;
import com.kosign.wecms.domain.weinvoice.common.WeInvoiceTime;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

/**
 * One-time codes of UI Spec v1.4 §3.23: 6 digits, single use, 5 wrong entries void the code; sign-up 10 minutes,
 * reset 15 minutes; invite links 72 hours. Only a SHA-256 of {@code tokenId:code} is stored, so a database read
 * does not reveal a usable code.
 */
@Component
public class AuthCodes {

    public static final int VERIFY_MINUTES = 10;
    public static final int RESET_MINUTES = 15;
    public static final int INVITE_MINUTES = 72 * 60;
    public static final int MAX_TRIES = 5;
    /** "Gửi lại mã" is allowed 60 seconds after the previous code. */
    public static final int RESEND_SECONDS = 60;

    public static final String CODE_INVALID = "WBE3060";
    public static final String CODE_EXPIRED = "WBE3061";
    public static final String CODE_TOO_MANY = "WBE3062";
    public static final String CODE_RESEND_WAIT = "WBE3064";

    private static final DateTimeFormatter DTM_14 = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private final SecureRandom random = new SecureRandom();
    private final AuthTokenRepository tokens;

    public AuthCodes(AuthTokenRepository tokens) {
        this.tokens = tokens;
    }

    /** Issues a 6-digit code for {@code userId}; returns the code (for the e-mail only). */
    public String issueCode(String kind, String userId, int minutes) {
        String code = String.format("%06d", random.nextInt(1_000_000));
        String id = UUID.randomUUID().toString();
        tokens.issue(id, kind, userId, null, hash(id + ":" + code), plusMinutes(minutes));
        return code;
    }

    /** Issues an invite link token for a sub-account row; returns the raw token (for the e-mail link only). */
    public String issueInvite(String subId, int minutes) {
        byte[] raw = new byte[32];
        random.nextBytes(raw);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        tokens.issue(UUID.randomUUID().toString(), AuthTokenRepository.INVITE, null, subId, hash(token), plusMinutes(minutes));
        return token;
    }

    /** 60-second rule of "Gửi lại mã": {@code WBE3064} with the seconds left. */
    public void requireResendAllowed(String kind, String userId) {
        Optional<AuthToken> last = tokens.latest(kind, userId);
        if (last.isEmpty()) return;
        long waited = secondsSince(last.get().regDtm());
        if (waited < RESEND_SECONDS) throw new BusinessException(CODE_RESEND_WAIT, RESEND_SECONDS - waited);
    }

    /**
     * Checks {@code code} against the newest open code of the kind. Wrong → counted ({@code WBE3060}, or
     * {@code WBE3062} when this was the 5th); expired / none → {@code WBE3061}. Does not consume.
     */
    public AuthToken check(String kind, String userId, String code) {
        AuthToken t = tokens.latest(kind, userId).orElseThrow(() -> new BusinessException(CODE_EXPIRED));
        if (t.used()) throw new BusinessException(t.tryCnt() >= MAX_TRIES ? CODE_TOO_MANY : CODE_EXPIRED);
        if (t.expiredAt(WeInvoiceTime.nowDtm())) throw new BusinessException(CODE_EXPIRED);
        String c = code == null ? "" : code.trim();
        if (!c.matches("\\d{6}") || !MessageDigest.isEqual(bytes(hash(t.tknId() + ":" + c)), bytes(t.codeHash()))) {
            int n = tokens.countWrong(t.tknId(), MAX_TRIES);
            throw new BusinessException(n >= MAX_TRIES ? CODE_TOO_MANY : CODE_INVALID);
        }
        return t;
    }

    /** {@link #check} then marks the code used. */
    public void consume(String kind, String userId, String code) {
        AuthToken t = check(kind, userId, code);
        if (!tokens.consume(t.tknId())) throw new BusinessException(CODE_EXPIRED);
    }

    /** Open, unexpired invite token, or empty. */
    public Optional<AuthToken> openInvite(String token) {
        if (token == null || token.isBlank() || token.length() > 100) return Optional.empty();
        return tokens.byHash(AuthTokenRepository.INVITE, hash(token.trim()))
                .filter(t -> !t.used() && !t.expiredAt(WeInvoiceTime.nowDtm()));
    }

    public boolean consumeToken(String tknId) {
        return tokens.consume(tknId);
    }

    static String hash(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.US_ASCII);
    }

    static String plusMinutes(int minutes) {
        return OffsetDateTime.now(ZoneOffset.UTC).plusMinutes(minutes).format(DTM_14);
    }

    private static long secondsSince(String dtm) {
        OffsetDateTime t = java.time.LocalDateTime.parse(dtm, DTM_14).atOffset(ZoneOffset.UTC);
        return java.time.Duration.between(t, OffsetDateTime.now(ZoneOffset.UTC)).getSeconds();
    }
}
