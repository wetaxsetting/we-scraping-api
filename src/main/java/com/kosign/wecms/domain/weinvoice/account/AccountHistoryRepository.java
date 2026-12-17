package com.kosign.wecms.domain.weinvoice.account;

import com.kosign.wecms.domain.weinvoice.common.WeInvoiceTime;
import com.kosign.wecms.domain.weinvoice.config.WeInvoiceDb;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.stereotype.Repository;

import java.util.List;

/** Login history ({@code winv_lgn_his}) and password history ({@code winv_user_pw_his}). */
@Slf4j
@Repository
public class AccountHistoryRepository {

    private final WeInvoiceDb db;

    public AccountHistoryRepository(WeInvoiceDb db) {
        this.db = db;
    }

    public record LoginEvent(String at, boolean ok, String reason, String agent) {
    }

    /** Best effort: a history write never fails a login. */
    public void recordLogin(String userId, boolean ok, String reason, String agent, String ip) {
        try {
            db.jdbc().update(db.sql("""
                            INSERT INTO {app}.winv_lgn_his (user_id, ok_yn, rsn_cd, user_agnt, ip_addr, lgn_dtm)
                            VALUES (:u, :ok, :r, :a, :ip, :now)
                            """),
                    new MapSqlParameterSource("u", userId).addValue("ok", ok ? "Y" : "N").addValue("r", reason)
                            .addValue("a", cut(agent, 300)).addValue("ip", cut(ip, 64)).addValue("now", WeInvoiceTime.nowDtm()));
        } catch (DataAccessException e) {
            log.warn("winv_lgn_his write failed: {}", e.getMostSpecificCause().getMessage());
        }
    }

    public List<LoginEvent> recentLogins(String userId, int limit) {
        return db.jdbc().query(db.sql("""
                        SELECT lgn_dtm, ok_yn, rsn_cd, user_agnt FROM {app}.winv_lgn_his
                         WHERE lower(user_id) = lower(:u) ORDER BY lgn_dtm DESC, his_seq DESC LIMIT :n
                        """),
                new MapSqlParameterSource("u", userId).addValue("n", limit),
                (rs, i) -> new LoginEvent(WeInvoiceTime.dtmToIso(rs.getString("lgn_dtm")), "Y".equals(rs.getString("ok_yn")),
                        rs.getString("rsn_cd"), rs.getString("user_agnt")));
    }

    public void addPassword(String userId, String pwHash) {
        db.jdbc().update(db.sql("""
                        INSERT INTO {app}.winv_user_pw_his (user_id, user_pw, reg_dtm) VALUES (:u, :pw, :now)
                        """),
                new MapSqlParameterSource("u", userId).addValue("pw", pwHash).addValue("now", WeInvoiceTime.nowDtm()));
    }

    /** Hashes of the last {@code n} passwords, newest first (the current one included). */
    public List<String> lastPasswords(String userId, int n) {
        return db.jdbc().queryForList(db.sql("""
                        SELECT user_pw FROM {app}.winv_user_pw_his WHERE lower(user_id) = lower(:u) ORDER BY his_seq DESC LIMIT :n
                        """),
                new MapSqlParameterSource("u", userId).addValue("n", n), String.class);
    }

    private static String cut(String s, int n) {
        return s == null ? null : (s.length() <= n ? s : s.substring(0, n));
    }
}
