package com.kosign.wecms.domain.weinvoice.account;

import com.kosign.wecms.domain.weinvoice.common.WeInvoiceTime;
import com.kosign.wecms.domain.weinvoice.config.WeInvoiceDb;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/**
 * {@code winv_user_infm} on the WeInvoice database (V4__winv_user.sql + the 2026-12-17 account-system columns).
 * Login ids match case-insensitively.
 */
@Repository
public class WeInvoiceAccountRepository {

    /** Consecutive wrong passwords that lock the account for {@link #LOCK_MINUTES} (UI Spec v1.4 §3.23). */
    public static final int LOCK_THRESHOLD = 5;
    public static final int LOCK_MINUTES = 30;

    private static final String COLS = """
            user_id, user_nm, eml, clph_no, cmpn_nm, cmpn_mst, user_pw, lang_cd, actv_yn, acnt_stts, lock_until_dtm,
            role_cd, ownr_user_id, trial_end_dt, del_yn, fail_cnt, reg_dtm""";

    private static final RowMapper<WeInvoiceAccount> MAPPER = (rs, n) -> new WeInvoiceAccount(
            rs.getString("user_id"),
            rs.getString("user_nm"),
            rs.getString("eml"),
            rs.getString("clph_no"),
            rs.getString("cmpn_nm"),
            rs.getString("cmpn_mst"),
            rs.getString("user_pw"),
            rs.getString("lang_cd"),
            "Y".equals(rs.getString("actv_yn")),
            rs.getString("acnt_stts"),
            rs.getString("lock_until_dtm"),
            rs.getString("role_cd"),
            rs.getString("ownr_user_id"),
            rs.getString("trial_end_dt"),
            "Y".equals(rs.getString("del_yn")),
            rs.getInt("fail_cnt"),
            rs.getString("reg_dtm"));

    private final WeInvoiceDb db;

    public WeInvoiceAccountRepository(WeInvoiceDb db) {
        this.db = db;
    }

    public Optional<WeInvoiceAccount> find(String userId) {
        return db.jdbc().query(db.sql("SELECT " + COLS + " FROM {app}.winv_user_infm WHERE lower(user_id) = lower(:id)"),
                new MapSqlParameterSource("id", userId), MAPPER).stream().findFirst();
    }

    /** Any row with this id, deleted or not: ids are never reused. */
    public boolean exists(String userId) {
        Integer n = db.jdbc().queryForObject(db.sql("SELECT count(*) FROM {app}.winv_user_infm WHERE lower(user_id) = lower(:id)"),
                new MapSqlParameterSource("id", userId), Integer.class);
        return n != null && n > 0;
    }

    /** Usable or pending accounts whose phone has these digits (Forgot ID). */
    public List<WeInvoiceAccount> findByPhone(String digits) {
        return db.jdbc().query(db.sql("SELECT " + COLS + """
                         FROM {app}.winv_user_infm
                        WHERE del_yn = 'N' AND regexp_replace(coalesce(clph_no, ''), '\\D', '', 'g') = :d
                        ORDER BY reg_dtm
                        """),
                new MapSqlParameterSource("d", digits), MAPPER);
    }

    /** Non-deleted accounts created with this e-mail (invitation page shows them masked). */
    public List<WeInvoiceAccount> findByEmail(String email) {
        return db.jdbc().query(db.sql("SELECT " + COLS + """
                         FROM {app}.winv_user_infm WHERE del_yn = 'N' AND lower(eml) = lower(:e) ORDER BY reg_dtm
                        """),
                new MapSqlParameterSource("e", email.trim()), MAPPER);
    }

    /** New account; false when the id already exists (unique on lower(user_id)). */
    public boolean insert(NewAccount a) {
        String now = WeInvoiceTime.nowDtm();
        int rows = db.jdbc().update(db.sql("""
                        INSERT INTO {app}.winv_user_infm
                               (user_id, user_nm, eml, clph_no, cmpn_nm, cmpn_mst, user_pw, lang_cd, acnt_stts, role_cd,
                                ownr_user_id, reg_src, vrfy_dtm, pw_chg_dtm, reg_dtm, mod_dtm)
                        VALUES (:id, :nm, :eml, :clph, :cmpn, :mst, :pw, :lang, :stts, :role, :owner, :src,
                                CASE WHEN :stts = 'ACTIVE' THEN :now END, :now, :now, :now)
                        ON CONFLICT DO NOTHING
                        """),
                new MapSqlParameterSource("id", a.userId()).addValue("nm", a.userNm()).addValue("eml", a.eml())
                        .addValue("clph", a.clphNo()).addValue("cmpn", a.cmpnNm()).addValue("mst", a.cmpnMst())
                        .addValue("pw", a.pwHash()).addValue("lang", a.langCd()).addValue("stts", a.status())
                        .addValue("role", a.role()).addValue("owner", a.ownerUserId()).addValue("src", a.regSrc())
                        .addValue("now", now));
        return rows == 1;
    }

    public record NewAccount(String userId, String userNm, String eml, String clphNo, String cmpnNm, String cmpnMst,
                             String pwHash, String langCd, String status, String role, String ownerUserId, String regSrc) {
        @Override
        public String toString() {
            return "NewAccount[userId=" + userId + ", role=" + role + ", status=" + status + "]";
        }
    }

    /** PENDING → ACTIVE after the e-mail code; starts the trial. */
    public void activate(String userId, String trialEndDt) {
        String now = WeInvoiceTime.nowDtm();
        db.jdbc().update(db.sql("""
                        UPDATE {app}.winv_user_infm
                           SET acnt_stts = 'ACTIVE', vrfy_dtm = :now, trial_end_dt = :trial, mod_dtm = :now
                         WHERE user_id = :id AND acnt_stts = 'PENDING'
                        """),
                new MapSqlParameterSource("id", userId).addValue("trial", trialEndDt).addValue("now", now));
    }

    public void recordSuccess(String userId) {
        String now = WeInvoiceTime.nowDtm();
        db.jdbc().update(db.sql("""
                        UPDATE {app}.winv_user_infm SET fail_cnt = 0, lock_until_dtm = NULL, lst_lgn_dtm = :now, mod_dtm = :now
                         WHERE user_id = :id
                        """),
                new MapSqlParameterSource("id", userId).addValue("now", now));
    }

    /**
     * Counts a wrong password. The {@value #LOCK_THRESHOLD}th consecutive one sets {@code lock_until_dtm = until} and
     * restarts the counter; returns true when this attempt locked the account.
     */
    public boolean recordFailure(String userId, String untilDtm) {
        Boolean locked = db.jdbc().queryForObject(db.sql("""
                        UPDATE {app}.winv_user_infm
                           SET lock_until_dtm = CASE WHEN fail_cnt + 1 >= :limit THEN :until ELSE lock_until_dtm END,
                               fail_cnt       = CASE WHEN fail_cnt + 1 >= :limit THEN 0 ELSE fail_cnt + 1 END,
                               mod_dtm        = :now
                         WHERE user_id = :id
                        RETURNING lock_until_dtm IS NOT DISTINCT FROM :until AND fail_cnt = 0
                        """),
                new MapSqlParameterSource("id", userId).addValue("limit", LOCK_THRESHOLD).addValue("until", untilDtm)
                        .addValue("now", WeInvoiceTime.nowDtm()), Boolean.class);
        return Boolean.TRUE.equals(locked);
    }

    /** Opens the 30-minute lock (password reset, owner unlock). */
    public void clearLock(String userId) {
        db.jdbc().update(db.sql("""
                        UPDATE {app}.winv_user_infm SET fail_cnt = 0, lock_until_dtm = NULL, lock_yn = 'N', mod_dtm = :now
                         WHERE user_id = :id
                        """),
                new MapSqlParameterSource("id", userId).addValue("now", WeInvoiceTime.nowDtm()));
    }

    public void updatePassword(String userId, String pwHash) {
        String now = WeInvoiceTime.nowDtm();
        db.jdbc().update(db.sql("""
                        UPDATE {app}.winv_user_infm SET user_pw = :pw, pw_chg_dtm = :now, mod_dtm = :now WHERE user_id = :id
                        """),
                new MapSqlParameterSource("id", userId).addValue("pw", pwHash).addValue("now", now));
    }

    public void updateProfile(String userId, String userNm, String clphNo) {
        db.jdbc().update(db.sql("""
                        UPDATE {app}.winv_user_infm SET user_nm = :nm, clph_no = :clph, mod_dtm = :now WHERE user_id = :id
                        """),
                new MapSqlParameterSource("id", userId).addValue("nm", userNm).addValue("clph", clphNo)
                        .addValue("now", WeInvoiceTime.nowDtm()));
    }

    /** ACTIVE ↔ STOPPED (owner locks / unlocks a sub-account). Never touches PENDING. */
    public void setStatus(String userId, String status) {
        db.jdbc().update(db.sql("""
                        UPDATE {app}.winv_user_infm SET acnt_stts = :s, mod_dtm = :now WHERE user_id = :id AND acnt_stts <> 'PENDING'
                        """),
                new MapSqlParameterSource("id", userId).addValue("s", status).addValue("now", WeInvoiceTime.nowDtm()));
    }

    public void softDelete(String userId) {
        db.jdbc().update(db.sql("""
                        UPDATE {app}.winv_user_infm SET del_yn = 'Y', acnt_stts = 'STOPPED', mod_dtm = :now WHERE user_id = :id
                        """),
                new MapSqlParameterSource("id", userId).addValue("now", WeInvoiceTime.nowDtm()));
    }

    /** Active owners whose trial ends on {@code ymd} (C8 reminder). */
    public List<WeInvoiceAccount> trialEndingOn(String ymd) {
        return db.jdbc().query(db.sql("SELECT " + COLS + """
                         FROM {app}.winv_user_infm
                        WHERE del_yn = 'N' AND actv_yn = 'Y' AND acnt_stts = 'ACTIVE' AND role_cd = 'OWNER' AND trial_end_dt = :d
                        """),
                new MapSqlParameterSource("d", ymd), MAPPER);
    }
}
