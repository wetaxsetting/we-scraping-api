package com.kosign.wecms.domain.weinvoice.account;

import com.kosign.wecms.domain.weinvoice.common.WeInvoiceTime;
import com.kosign.wecms.domain.weinvoice.config.WeInvoiceDb;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.stereotype.Repository;

import java.util.Optional;

/**
 * One-time codes and invite links ({@code winv_auth_tkn}). Only {@code code_hash} is stored; see
 * {@link AuthCodes} for how codes are made and compared.
 */
@Repository
public class AuthTokenRepository {

    public static final String VERIFY = "VERIFY";
    public static final String RESET = "RESET";
    public static final String INVITE = "INVITE";

    private static final RowMapper<AuthToken> MAPPER = (rs, n) -> new AuthToken(
            rs.getString("tkn_id"), rs.getString("tkn_knd"), rs.getString("user_id"), rs.getString("sub_id"),
            rs.getString("code_hash"), rs.getString("exp_dtm"), rs.getInt("try_cnt"), "Y".equals(rs.getString("used_yn")),
            rs.getString("reg_dtm"));

    private final WeInvoiceDb db;

    public AuthTokenRepository(WeInvoiceDb db) {
        this.db = db;
    }

    public record AuthToken(String tknId, String kind, String userId, String subId, String codeHash, String expDtm,
                            int tryCnt, boolean used, String regDtm) {
        public boolean expiredAt(String nowDtm) {
            return expDtm.compareTo(nowDtm) <= 0;
        }

        @Override
        public String toString() {
            return "AuthToken[" + kind + ", user=" + userId + ", used=" + used + "]";
        }
    }

    /** Voids the earlier open tokens of the same kind and target, then inserts this one. */
    public void issue(String tknId, String kind, String userId, String subId, String codeHash, String expDtm) {
        String now = WeInvoiceTime.nowDtm();
        if (subId != null) {
            db.jdbc().update(db.sql("UPDATE {app}.winv_auth_tkn SET used_yn = 'Y' WHERE tkn_knd = :k AND sub_id = :s AND used_yn = 'N'"),
                    new MapSqlParameterSource("k", kind).addValue("s", subId));
        } else {
            db.jdbc().update(db.sql("""
                            UPDATE {app}.winv_auth_tkn SET used_yn = 'Y' WHERE tkn_knd = :k AND lower(user_id) = lower(:u) AND used_yn = 'N'
                            """),
                    new MapSqlParameterSource("k", kind).addValue("u", userId));
        }
        db.jdbc().update(db.sql("""
                        INSERT INTO {app}.winv_auth_tkn (tkn_id, tkn_knd, user_id, sub_id, code_hash, exp_dtm, reg_dtm)
                        VALUES (:id, :k, :u, :s, :h, :exp, :now)
                        """),
                new MapSqlParameterSource("id", tknId).addValue("k", kind).addValue("u", userId).addValue("s", subId)
                        .addValue("h", codeHash).addValue("exp", expDtm).addValue("now", now));
    }

    /** Newest token of the kind for the account (open or not), for code checks and the 60-second resend rule. */
    public Optional<AuthToken> latest(String kind, String userId) {
        return db.jdbc().query(db.sql("""
                        SELECT * FROM {app}.winv_auth_tkn WHERE tkn_knd = :k AND lower(user_id) = lower(:u)
                         ORDER BY reg_dtm DESC, tkn_id DESC LIMIT 1
                        """),
                new MapSqlParameterSource("k", kind).addValue("u", userId), MAPPER).stream().findFirst();
    }

    public Optional<AuthToken> latestForSub(String kind, String subId) {
        return db.jdbc().query(db.sql("""
                        SELECT * FROM {app}.winv_auth_tkn WHERE tkn_knd = :k AND sub_id = :s ORDER BY reg_dtm DESC, tkn_id DESC LIMIT 1
                        """),
                new MapSqlParameterSource("k", kind).addValue("s", subId), MAPPER).stream().findFirst();
    }

    public Optional<AuthToken> byHash(String kind, String codeHash) {
        return db.jdbc().query(db.sql("SELECT * FROM {app}.winv_auth_tkn WHERE tkn_knd = :k AND code_hash = :h"),
                new MapSqlParameterSource("k", kind).addValue("h", codeHash), MAPPER).stream().findFirst();
    }

    /** Counts a wrong entry; the {@code maxTries}th voids the token. Returns the new count. */
    public int countWrong(String tknId, int maxTries) {
        Integer n = db.jdbc().queryForObject(db.sql("""
                        UPDATE {app}.winv_auth_tkn
                           SET try_cnt = try_cnt + 1, used_yn = CASE WHEN try_cnt + 1 >= :max THEN 'Y' ELSE used_yn END
                         WHERE tkn_id = :id RETURNING try_cnt
                        """),
                new MapSqlParameterSource("id", tknId).addValue("max", maxTries), Integer.class);
        return n == null ? maxTries : n;
    }

    /** Marks the token used; false when it was already used (lost a race). */
    public boolean consume(String tknId) {
        return db.jdbc().update(db.sql("UPDATE {app}.winv_auth_tkn SET used_yn = 'Y' WHERE tkn_id = :id AND used_yn = 'N'"),
                new MapSqlParameterSource("id", tknId)) == 1;
    }
}
