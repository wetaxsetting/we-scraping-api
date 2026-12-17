package com.kosign.wecms.domain.weinvoice.account;

/**
 * One row of {@code winv_user_infm}: an account that signs in to WeInvoice without a WeCMS {@code USER_INFM} row
 * (docs/features/addon-service/weinvoice/weinvoice-self-signup-2026-11-13.md, account system of UI Spec v1.4 §3.23:
 * weinvoice-account-system-2026-12-17.md). {@code userPw} is the stored hash.
 *
 * @param acntStts      PENDING (e-mail not verified) · ACTIVE · STOPPED
 * @param lockUntilDtm  UTC yyyyMMddHHmmss until which login is refused (30-minute lock), or null
 * @param roleCd        OWNER · SUB
 * @param ownerUserId   SUB only: the owner whose data the account works on
 * @param trialEndDt    yyyyMMdd last trial day, or null
 */
public record WeInvoiceAccount(
        String userId,
        String userNm,
        String eml,
        String clphNo,
        String cmpnNm,
        String cmpnMst,
        String userPw,
        String langCd,
        boolean actvYn,
        String acntStts,
        String lockUntilDtm,
        String roleCd,
        String ownerUserId,
        String trialEndDt,
        boolean deleted,
        int failCnt,
        String regDtm) {

    public static final String PENDING = "PENDING";
    public static final String ACTIVE = "ACTIVE";
    public static final String STOPPED = "STOPPED";
    public static final String OWNER = "OWNER";
    public static final String SUB = "SUB";

    public boolean pending() {
        return PENDING.equals(acntStts);
    }

    public boolean stopped() {
        return !actvYn || STOPPED.equals(acntStts);
    }

    /** Usable for an authenticated request: not deleted, not stopped, verified. */
    public boolean usable() {
        return !deleted && !stopped() && !pending();
    }

    public boolean sub() {
        return SUB.equals(roleCd);
    }

    /** Login refused until {@link #lockUntilDtm} (compared as UTC yyyyMMddHHmmss strings). */
    public boolean lockedAt(String nowDtm) {
        return lockUntilDtm != null && lockUntilDtm.compareTo(nowDtm) > 0;
    }

    @Override
    public String toString() {
        // Never print the hash.
        return "WeInvoiceAccount[userId=" + userId + ", status=" + acntStts + ", role=" + roleCd + ", deleted=" + deleted + "]";
    }
}
