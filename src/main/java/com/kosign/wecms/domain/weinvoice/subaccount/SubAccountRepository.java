package com.kosign.wecms.domain.weinvoice.subaccount;

import com.kosign.wecms.domain.weinvoice.common.WeInvoiceTime;
import com.kosign.wecms.domain.weinvoice.config.WeInvoiceDb;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.stereotype.Repository;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/** {@code winv_sub_acnt} + {@code winv_sub_acnt_mst} (V8__winv_account_system.sql). */
@Repository
public class SubAccountRepository {

    public static final String INVITED = "INVITED";
    public static final String ACTIVE = "ACTIVE";
    public static final String LOCKED = "LOCKED";

    private static final String SELECT = """
            SELECT s.sub_id, s.owner_id, s.sub_nm, s.eml, s.user_id, s.perm_list, s.stts, s.reg_dtm,
                   (SELECT string_agg(m.cmpn_mst, ',' ORDER BY m.cmpn_mst) FROM {app}.winv_sub_acnt_mst m WHERE m.sub_id = s.sub_id) AS msts
              FROM {app}.winv_sub_acnt s
            """;

    private static final RowMapper<SubRow> MAPPER = (rs, n) -> new SubRow(
            rs.getString("sub_id"), rs.getString("owner_id"), rs.getString("sub_nm"), rs.getString("eml"),
            rs.getString("user_id"), csv(rs.getString("msts")), csv(rs.getString("perm_list")), rs.getString("stts"),
            rs.getString("reg_dtm"));

    private final WeInvoiceDb db;

    public SubAccountRepository(WeInvoiceDb db) {
        this.db = db;
    }

    public record SubRow(String subId, String ownerId, String name, String email, String userId, List<String> msts,
                         List<String> perms, String status, String regDtm) {
    }

    public List<SubRow> list(String ownerId) {
        return db.jdbc().query(db.sql(SELECT + " WHERE s.owner_id = :o AND s.del_yn = 'N' ORDER BY s.reg_dtm, s.sub_id"),
                new MapSqlParameterSource("o", ownerId), MAPPER);
    }

    public Optional<SubRow> find(String ownerId, String subId) {
        return db.jdbc().query(db.sql(SELECT + " WHERE s.owner_id = :o AND s.sub_id = :id AND s.del_yn = 'N'"),
                new MapSqlParameterSource("o", ownerId).addValue("id", subId), MAPPER).stream().findFirst();
    }

    /** Any owner — the invitation link carries only the sub id (through the token). */
    public Optional<SubRow> findById(String subId) {
        return db.jdbc().query(db.sql(SELECT + " WHERE s.sub_id = :id AND s.del_yn = 'N'"),
                new MapSqlParameterSource("id", subId), MAPPER).stream().findFirst();
    }

    public void insert(String subId, String ownerId, String name, String email, List<String> perms, String regUsr) {
        String now = WeInvoiceTime.nowDtm();
        db.jdbc().update(db.sql("""
                        INSERT INTO {app}.winv_sub_acnt (sub_id, owner_id, sub_nm, eml, perm_list, stts, reg_usr, reg_dtm, mod_dtm)
                        VALUES (:id, :o, :nm, :eml, :perms, 'INVITED', :usr, :now, :now)
                        """),
                new MapSqlParameterSource("id", subId).addValue("o", ownerId).addValue("nm", name).addValue("eml", email)
                        .addValue("perms", String.join(",", perms)).addValue("usr", regUsr).addValue("now", now));
    }

    public void update(String subId, String name, List<String> perms) {
        db.jdbc().update(db.sql("""
                        UPDATE {app}.winv_sub_acnt SET sub_nm = :nm, perm_list = :perms, mod_dtm = :now WHERE sub_id = :id
                        """),
                new MapSqlParameterSource("id", subId).addValue("nm", name).addValue("perms", String.join(",", perms))
                        .addValue("now", WeInvoiceTime.nowDtm()));
    }

    public void replaceMsts(String subId, List<String> msts) {
        db.jdbc().update(db.sql("DELETE FROM {app}.winv_sub_acnt_mst WHERE sub_id = :id"), new MapSqlParameterSource("id", subId));
        for (String m : msts) {
            db.jdbc().update(db.sql("INSERT INTO {app}.winv_sub_acnt_mst (sub_id, cmpn_mst) VALUES (:id, :m) ON CONFLICT DO NOTHING"),
                    new MapSqlParameterSource("id", subId).addValue("m", m));
        }
    }

    public void setStatus(String subId, String status) {
        db.jdbc().update(db.sql("UPDATE {app}.winv_sub_acnt SET stts = :s, mod_dtm = :now WHERE sub_id = :id"),
                new MapSqlParameterSource("id", subId).addValue("s", status).addValue("now", WeInvoiceTime.nowDtm()));
    }

    /** Invitation accepted: links the login id; false when another request linked one first. */
    public boolean activate(String subId, String userId) {
        return db.jdbc().update(db.sql("""
                        UPDATE {app}.winv_sub_acnt SET user_id = :u, stts = 'ACTIVE', mod_dtm = :now
                         WHERE sub_id = :id AND stts = 'INVITED' AND user_id IS NULL AND del_yn = 'N'
                        """),
                new MapSqlParameterSource("id", subId).addValue("u", userId).addValue("now", WeInvoiceTime.nowDtm())) == 1;
    }

    public void softDelete(String subId) {
        db.jdbc().update(db.sql("UPDATE {app}.winv_sub_acnt SET del_yn = 'Y', mod_dtm = :now WHERE sub_id = :id"),
                new MapSqlParameterSource("id", subId).addValue("now", WeInvoiceTime.nowDtm()));
    }

    private static List<String> csv(String v) {
        if (v == null || v.isBlank()) return List.of();
        return Arrays.stream(v.split(",")).map(String::trim).filter(x -> !x.isEmpty()).toList();
    }
}
