package com.kosign.wecms.domain.weinvoice.account;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Account rules of UI Spec v1.4 §3.23 that do not need the database: login-id shape, password policy, phone and
 * tax-code shape, masking. One place, so sign-up, reset, change-password and invite all apply the same rule.
 */
public final class AccountRules {

    /** 4–64 characters {@code A–Z a–z 0–9 . _ @ -}. */
    public static final Pattern ID = Pattern.compile("^[A-Za-z0-9._@-]{4,64}$");
    public static final Pattern EMAIL = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]{2,}$");
    /** 10 digits, or 10 digits + "-" + 3 digits (branch). */
    public static final Pattern TAX_ID = Pattern.compile("^\\d{10}(-\\d{3})?$");
    public static final int PW_MIN = 8;
    public static final int PW_MAX = 64;
    /** A new password must not equal one of the last {@value} passwords. */
    public static final int PW_HISTORY = 3;

    private AccountRules() {
    }

    public static boolean validId(String id) {
        return id != null && ID.matcher(id).matches();
    }

    public static boolean validEmail(String email) {
        return email != null && email.length() <= 200 && EMAIL.matcher(email.trim()).matches();
    }

    /** Digits only (spaces, dots, dashes, {@code +84} prefix dropped). */
    public static String normPhone(String phone) {
        if (phone == null) return "";
        String d = phone.replaceAll("\\D", "");
        if (d.startsWith("84") && d.length() >= 11) d = "0" + d.substring(2);
        return d;
    }

    public static boolean validPhone(String phone) {
        String d = normPhone(phone);
        return d.length() >= 9 && d.length() <= 15;
    }

    public static boolean validTaxId(String mst) {
        return mst == null || mst.isBlank() || TAX_ID.matcher(mst.trim()).matches();
    }

    /**
     * §3.23 password policy: 8–64 characters, at least 3 of 4 classes (upper, lower, digit, special), must not contain
     * the login id nor the part of the e-mail before {@code @} (case-insensitive; parts shorter than 3 ignored).
     */
    public static boolean passwordOk(String pw, String loginId, String email) {
        if (pw == null || pw.length() < PW_MIN || pw.length() > PW_MAX) return false;
        int kinds = 0;
        if (pw.chars().anyMatch(Character::isUpperCase)) kinds++;
        if (pw.chars().anyMatch(Character::isLowerCase)) kinds++;
        if (pw.chars().anyMatch(Character::isDigit)) kinds++;
        if (pw.chars().anyMatch(c -> !Character.isLetterOrDigit(c))) kinds++;
        if (kinds < 3) return false;
        String lower = pw.toLowerCase(Locale.ROOT);
        if (loginId != null && loginId.length() >= 3 && lower.contains(loginId.toLowerCase(Locale.ROOT))) return false;
        if (email != null) {
            int at = email.indexOf('@');
            String local = (at > 0 ? email.substring(0, at) : email).toLowerCase(Locale.ROOT);
            if (local.length() >= 3 && lower.contains(local)) return false;
        }
        return true;
    }

    /** {@code nguyen.van.a@example.com} → {@code ng*******a@ex*****.com}. */
    public static String maskEmail(String email) {
        if (email == null) return "";
        int at = email.indexOf('@');
        if (at <= 0) return maskId(email);
        String local = email.substring(0, at);
        String domain = email.substring(at + 1);
        int dot = domain.lastIndexOf('.');
        String host = dot > 0 ? domain.substring(0, dot) : domain;
        String tld = dot > 0 ? domain.substring(dot) : "";
        return maskPart(local) + "@" + maskPart(host) + tld;
    }

    /** Keeps the first 2 and the last character: {@code ketoan01} → {@code ke*****1}. */
    public static String maskId(String id) {
        return maskPart(id == null ? "" : id);
    }

    private static String maskPart(String s) {
        if (s.length() <= 2) return s.isEmpty() ? s : s.charAt(0) + "*";
        if (s.length() <= 4) return s.substring(0, 1) + "*".repeat(s.length() - 2) + s.charAt(s.length() - 1);
        return s.substring(0, 2) + "*".repeat(s.length() - 3) + s.charAt(s.length() - 1);
    }

    /**
     * Candidate ids when {@code wanted} is taken: the part before {@code @} (if any), then numbered variants. The
     * caller keeps the ones that are free.
     */
    public static List<String> idCandidates(String wanted) {
        String base = wanted == null ? "" : wanted.trim();
        int at = base.indexOf('@');
        String local = (at > 0 ? base.substring(0, at) : base).replaceAll("[^A-Za-z0-9._-]", "");
        if (local.length() < 4) local = (local + "user").substring(0, Math.max(4, local.length()));
        if (local.length() > 58) local = local.substring(0, 58);
        List<String> out = new ArrayList<>();
        if (at > 0) out.add(local);
        for (int i = 1; i <= 20; i++) out.add(local + i);
        for (int i = 1; i <= 5; i++) out.add(local + "." + (100 + (int) (Math.random() * 900)));
        return out.stream().filter(AccountRules::validId).distinct().toList();
    }
}
