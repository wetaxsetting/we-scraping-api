package com.kosign.wecms.domain.weinvoice.repository;

import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.Account;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.DefaultVersion;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.PostingDefaults;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerStandard;
import com.kosign.wecms.domain.weinvoice.common.WeInvoiceTime;
import com.kosign.wecms.domain.weinvoice.config.WeInvoiceDb;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code winv_acnt_subj} / {@code winv_acnt_dflt} / {@code winv_ctlg_init} — chart of accounts and posting defaults
 * of one (owner, MST) (UI Spec v1.2 §3.16). Multi-statement writes run in one {@link WeInvoiceDb#tx()}.
 */
@Repository
public class LedgerRepository {

    public static final String CTLG_ACCOUNTS = "ACNT";
    public static final String CTLG_ITEMS = "ITEM";

    private static final Map<String, String> TRACK_TO_DB = Map.of(
            "customer", "CUST", "supplier", "SUPP", "employee", "EMPL", "any", "ALL");
    private static final Map<String, String> TRACK_FROM_DB = Map.of(
            "CUST", "customer", "SUPP", "supplier", "EMPL", "employee", "ALL", "any");

    /** Account columns of {@code winv_jrnl_rule} (V6). */
    static final List<String> JOURNAL_RULE_ACCOUNT_COLUMNS = List.of("main_acnt_cd", "cntr_acnt_cd", "vat_acnt_cd");

    /**
     * Moves the {@code debit} / {@code credit} of every voucher line from {@code :old} to {@code :new}, keeping the
     * line order, for the MST's vouchers that are not exported ({@code stat_cd <> 'EXPORTED'}).
     */
    static final String RENAME_VOUCHER_LINES_SQL = """
            UPDATE {app}.winv_jrnl_vchr v
               SET line_data = (
                       SELECT jsonb_agg(
                                  CASE WHEN t.e->>'debit' = :old AND t.e->>'credit' = :old
                                            THEN t.e || jsonb_build_object('debit', CAST(:new AS text), 'credit', CAST(:new AS text))
                                       WHEN t.e->>'debit' = :old
                                            THEN t.e || jsonb_build_object('debit', CAST(:new AS text))
                                       WHEN t.e->>'credit' = :old
                                            THEN t.e || jsonb_build_object('credit', CAST(:new AS text))
                                       ELSE t.e END
                                  ORDER BY t.ord)
                         FROM jsonb_array_elements(v.line_data) WITH ORDINALITY AS t(e, ord)),
                   mod_id = :userId, mod_dtm = :dtm
             WHERE v.owner_id = :ownerId AND v.cmpn_mst = :mst AND v.stat_cd <> 'EXPORTED'
               AND EXISTS (SELECT 1 FROM jsonb_array_elements(v.line_data) x
                            WHERE x->>'debit' = :old OR x->>'credit' = :old)
            """;

    private final WeInvoiceDb db;

    public LedgerRepository(WeInvoiceDb db) {
        this.db = db;
    }

    public boolean initialized(String ownerId, String mst, String ctlg) {
        Integer n = db.jdbc().queryForObject(db.sql("""
                        SELECT count(*) FROM {app}.winv_ctlg_init
                         WHERE owner_id = :ownerId AND cmpn_mst = :mst AND ctlg_cd = :ctlg
                        """),
                new MapSqlParameterSource("ownerId", ownerId).addValue("mst", mst).addValue("ctlg", ctlg), Integer.class);
        return n != null && n > 0;
    }

    public List<Account> accounts(String ownerId, String mst) {
        return db.jdbc().query(db.sql("""
                        SELECT acnt_cd, acnt_nm, acnt_enm, acnt_knm, upr_acnt_cd, bal_type_cd, acnt_desc, fcy_yn,
                               trac_objt_cd, trac_bank_yn, std_yn, use_yn
                          FROM {app}.winv_acnt_subj
                         WHERE owner_id = :ownerId AND cmpn_mst = :mst
                         ORDER BY acnt_cd
                        """),
                key(ownerId, mst),
                (rs, n) -> new Account(
                        rs.getString("acnt_cd"),
                        rs.getString("acnt_nm"),
                        rs.getString("upr_acnt_cd"),
                        rs.getString("bal_type_cd"),
                        nz(rs.getString("acnt_desc")),
                        "Y".equals(rs.getString("fcy_yn")),
                        TRACK_FROM_DB.getOrDefault(nz(rs.getString("trac_objt_cd")), ""),
                        "Y".equals(rs.getString("trac_bank_yn")),
                        nz(rs.getString("acnt_enm")),
                        nz(rs.getString("acnt_knm")),
                        "Y".equals(rs.getString("use_yn")),
                        "Y".equals(rs.getString("std_yn"))));
    }

    /**
     * Posting key (prototype name, e.g. {@code vatIn}) → account, of the version valid today (or the last version when
     * none is — UI Spec v1.4 §3.25 keeps versions; the chart screen and its "customized" check use this one).
     */
    public Map<String, String> defaults(String ownerId, String mst) {
        List<DefaultVersion> versions = defaultVersions(ownerId, mst);
        if (versions.isEmpty()) {
            Map<String, String> out = new LinkedHashMap<>();
            LedgerStandard.DEFAULT_KEY_DB.keySet().forEach(k -> out.put(k, ""));
            return out;
        }
        String today = java.time.LocalDate.now().toString();
        DefaultVersion v = versions.stream().filter(x -> x.validOn(today)).findFirst()
                .orElse(versions.get(versions.size() - 1));
        return v.defaults().toMap();
    }

    /** Versions of the posting defaults, ordered by start ({@code eff_from_dt} '00000000' = from the beginning). */
    public List<DefaultVersion> defaultVersions(String ownerId, String mst) {
        Map<String, Map<String, String>> byFrom = new java.util.TreeMap<>();
        Map<String, String> toOf = new HashMap<>();
        db.jdbc().query(db.sql("""
                        SELECT eff_from_dt, eff_to_dt, dflt_key, acnt_cd FROM {app}.winv_acnt_dflt
                         WHERE owner_id = :ownerId AND cmpn_mst = :mst
                        """),
                key(ownerId, mst), rs -> {
                    String f = rs.getString("eff_from_dt");
                    byFrom.computeIfAbsent(f, k -> new HashMap<>()).put(rs.getString("dflt_key"), rs.getString("acnt_cd"));
                    if (rs.getString("eff_to_dt") != null) toOf.put(f, rs.getString("eff_to_dt"));
                });
        List<DefaultVersion> out = new ArrayList<>();
        byFrom.forEach((f, byDb) -> {
            Map<String, String> m = new LinkedHashMap<>();
            LedgerStandard.DEFAULT_KEY_DB.forEach((k, dbKey) -> m.put(k, nz(byDb.get(dbKey))));
            out.add(new DefaultVersion(START.equals(f) ? null : isoDay(f), isoDay(toOf.get(f)), PostingDefaults.fromMap(m)));
        });
        return out;
    }

    /** Replaces every version of the posting defaults (one transaction). */
    public void saveDefaultVersions(String ownerId, String mst, List<DefaultVersion> versions, String userId) {
        db.tx().executeWithoutResult(s -> {
            db.jdbc().update(db.sql("DELETE FROM {app}.winv_acnt_dflt WHERE owner_id = :ownerId AND cmpn_mst = :mst"), key(ownerId, mst));
            String dtm = WeInvoiceTime.nowDtm();
            for (DefaultVersion v : versions) {
                writeDefaults(ownerId, mst, v.defaults().toMap(), v.from(), v.to(), userId, dtm);
            }
        });
    }

    /** {@code eff_from_dt} of a version valid from the beginning. */
    static final String START = "00000000";

    private static String isoDay(String compact) {
        if (compact == null || compact.length() != 8 || START.equals(compact)) return null;
        return compact.substring(0, 4) + "-" + compact.substring(4, 6) + "-" + compact.substring(6, 8);
    }

    private static String compactDay(String iso) {
        return iso == null || iso.isBlank() ? null : iso.substring(0, 10).replace("-", "");
    }

    /**
     * Places each account is referenced by: posting defaults + the 6 accounts of every item. Part E adds journal
     * rules / vouchers here.
     */
    public Map<String, Integer> usage(String ownerId, String mst) {
        Map<String, Integer> out = new HashMap<>();
        db.jdbc().query(db.sql("""
                        SELECT acnt_cd AS acnt, count(*) AS cnt FROM {app}.winv_acnt_dflt
                         WHERE owner_id = :ownerId AND cmpn_mst = :mst AND acnt_cd IS NOT NULL AND acnt_cd <> ''
                         GROUP BY acnt_cd
                        """),
                key(ownerId, mst), rs -> {
                    out.put(rs.getString("acnt"), rs.getInt("cnt"));
                });
        referencesOutsideDefaults(ownerId, mst).forEach((k, v) -> out.merge(k, v, Integer::sum));
        return out;
    }

    /**
     * References that a reset of the posting defaults does not repair: the 6 accounts of every item, plus journal
     * rules / saved vouchers ({@link #journalUsage}). Used to refuse "restore standard chart" while any of them
     * points at an account the reset would delete.
     */
    public Map<String, Integer> referencesOutsideDefaults(String ownerId, String mst) {
        Map<String, Integer> out = new HashMap<>();
        db.jdbc().query(db.sql("""
                        SELECT acnt, count(*) AS cnt FROM (
                            SELECT unnest(ARRAY[inv_acnt_cd, exp_acnt_cd, rev_acnt_cd, disc_acnt_cd, allow_acnt_cd, rtn_acnt_cd]) AS acnt
                              FROM {app}.winv_item WHERE owner_id = :ownerId AND cmpn_mst = :mst
                        ) u
                         WHERE acnt IS NOT NULL AND acnt <> ''
                         GROUP BY acnt
                        """),
                key(ownerId, mst), rs -> {
                    out.put(rs.getString("acnt"), rs.getInt("cnt"));
                });
        journalUsage(ownerId, mst).forEach((k, v) -> out.merge(k, v, Integer::sum));
        return out;
    }

    /**
     * References from auto-journal rules and saved vouchers (script V6). Empty when V6 is not applied yet — the chart
     * keeps working on a V5-only database. Record: weinvoice-auto-journal-v1-2-2026-12-02.md.
     */
    Map<String, Integer> journalUsage(String ownerId, String mst) {
        Map<String, Integer> out = new HashMap<>();
        try {
            db.jdbc().query(db.sql("""
                            SELECT acnt, count(*) AS cnt FROM (
                                SELECT unnest(ARRAY[main_acnt_cd, cntr_acnt_cd, vat_acnt_cd]) AS acnt
                                  FROM {app}.winv_jrnl_rule WHERE owner_id = :ownerId AND cmpn_mst = :mst
                                UNION ALL
                                SELECT unnest(ARRAY[e->>'debit', e->>'credit'])
                                  FROM {app}.winv_jrnl_vchr v
                                  CROSS JOIN LATERAL jsonb_array_elements(v.line_data) e
                                 WHERE v.owner_id = :ownerId AND v.cmpn_mst = :mst
                            ) u
                             WHERE acnt IS NOT NULL AND acnt <> ''
                             GROUP BY acnt
                            """), key(ownerId, mst), rs -> {
                out.put(rs.getString("acnt"), rs.getInt("cnt"));
            });
        } catch (org.springframework.dao.DataAccessException e) {
            return Map.of();
        }
        return out;
    }

    /**
     * Replaces the whole chart + posting defaults with {@code chart} / {@code defaults} and records the copy in
     * {@code winv_ctlg_init}. With {@code onlyIfNew} it does nothing when the marker already exists (two first
     * opens at once → one copy).
     */
    public void seedChart(String ownerId, String mst, List<Account> chart, Map<String, String> defaults,
                          String userId, boolean onlyIfNew) {
        db.tx().executeWithoutResult(s -> {
            String dtm = WeInvoiceTime.nowDtm();
            int marked = db.jdbc().update(db.sql("""
                    INSERT INTO {app}.winv_ctlg_init (owner_id, cmpn_mst, ctlg_cd, init_dtm)
                    VALUES (:ownerId, :mst, :ctlg, :dtm)
                    ON CONFLICT (owner_id, cmpn_mst, ctlg_cd) DO UPDATE SET init_dtm = EXCLUDED.init_dtm
                     WHERE NOT :onlyIfNew
                    """), key(ownerId, mst).addValue("ctlg", CTLG_ACCOUNTS).addValue("dtm", dtm).addValue("onlyIfNew", onlyIfNew));
            if (marked == 0) return;
            db.jdbc().update(db.sql("DELETE FROM {app}.winv_acnt_dflt WHERE owner_id = :ownerId AND cmpn_mst = :mst"), key(ownerId, mst));
            db.jdbc().update(db.sql("DELETE FROM {app}.winv_acnt_subj WHERE owner_id = :ownerId AND cmpn_mst = :mst"), key(ownerId, mst));
            insertAccounts(ownerId, mst, chart, userId, dtm);
            writeDefaults(ownerId, mst, defaults, userId, dtm);
        });
    }

    /**
     * Inserts or overwrites one account. When {@code originalNo} differs from the new number the row is renamed and
     * every reference follows: posting defaults, item accounts, journal rules and the lines of saved vouchers that
     * are not exported yet (an exported voucher keeps the number it was exported with). The journal tables (V6) are
     * skipped on a database where they do not exist yet.
     */
    public void saveAccount(String ownerId, String mst, Account a, String originalNo, String userId) {
        db.tx().executeWithoutResult(s -> {
            String dtm = WeInvoiceTime.nowDtm();
            if (originalNo != null && !originalNo.equals(a.no())) {
                MapSqlParameterSource p = key(ownerId, mst).addValue("old", originalNo).addValue("new", a.no())
                        .addValue("userId", userId).addValue("dtm", dtm);
                db.jdbc().update(db.sql("""
                        UPDATE {app}.winv_acnt_subj SET acnt_cd = :new, mod_id = :userId, mod_dtm = :dtm
                         WHERE owner_id = :ownerId AND cmpn_mst = :mst AND acnt_cd = :old
                        """), p);
                db.jdbc().update(db.sql("""
                        UPDATE {app}.winv_acnt_dflt SET acnt_cd = :new, mod_id = :userId, mod_dtm = :dtm
                         WHERE owner_id = :ownerId AND cmpn_mst = :mst AND acnt_cd = :old
                        """), p);
                for (String col : List.of("inv_acnt_cd", "exp_acnt_cd", "rev_acnt_cd", "disc_acnt_cd", "allow_acnt_cd", "rtn_acnt_cd")) {
                    db.jdbc().update(db.sql("UPDATE {app}.winv_item SET " + col + " = :new"
                            + " WHERE owner_id = :ownerId AND cmpn_mst = :mst AND " + col + " = :old"), p);
                }
                if (tableExists("winv_jrnl_rule")) {
                    for (String col : JOURNAL_RULE_ACCOUNT_COLUMNS) {
                        db.jdbc().update(db.sql("UPDATE {app}.winv_jrnl_rule SET " + col + " = :new, mod_id = :userId, mod_dtm = :dtm"
                                + " WHERE owner_id = :ownerId AND cmpn_mst = :mst AND " + col + " = :old"), p);
                    }
                }
                if (tableExists("winv_jrnl_vchr")) {
                    db.jdbc().update(db.sql(RENAME_VOUCHER_LINES_SQL), p);
                }
            }
            upsertAccounts(ownerId, mst, List.of(a), userId, dtm);
        });
    }

    /** Insert-or-update by number (import "update" mode, single save). */
    public void upsertAccounts(String ownerId, String mst, List<Account> list, String userId) {
        if (list.isEmpty()) return;
        db.tx().executeWithoutResult(s -> upsertAccounts(ownerId, mst, list, userId, WeInvoiceTime.nowDtm()));
    }

    public int deleteAccount(String ownerId, String mst, String no) {
        return db.jdbc().update(db.sql("""
                DELETE FROM {app}.winv_acnt_subj WHERE owner_id = :ownerId AND cmpn_mst = :mst AND acnt_cd = :no
                """), key(ownerId, mst).addValue("no", no));
    }

    public int setActive(String ownerId, String mst, List<String> nos, boolean active, String userId) {
        if (nos.isEmpty()) return 0;
        return db.jdbc().update(db.sql("""
                UPDATE {app}.winv_acnt_subj SET use_yn = :yn, mod_id = :userId, mod_dtm = :dtm
                 WHERE owner_id = :ownerId AND cmpn_mst = :mst AND acnt_cd IN (:nos)
                """), key(ownerId, mst).addValue("nos", nos).addValue("yn", active ? "Y" : "N")
                .addValue("userId", userId).addValue("dtm", WeInvoiceTime.nowDtm()));
    }

    /** Replaces all posting defaults with one version valid for all time ("Khôi phục mặc định"). */
    public void saveDefaults(String ownerId, String mst, Map<String, String> defaults, String userId) {
        db.tx().executeWithoutResult(s -> {
            db.jdbc().update(db.sql("DELETE FROM {app}.winv_acnt_dflt WHERE owner_id = :ownerId AND cmpn_mst = :mst"), key(ownerId, mst));
            writeDefaults(ownerId, mst, defaults, null, null, userId, WeInvoiceTime.nowDtm());
        });
    }

    private void insertAccounts(String ownerId, String mst, List<Account> list, String userId, String dtm) {
        if (list.isEmpty()) return;
        db.jdbc().batchUpdate(db.sql("""
                INSERT INTO {app}.winv_acnt_subj (owner_id, cmpn_mst, acnt_cd, acnt_nm, acnt_enm, acnt_knm, upr_acnt_cd,
                       bal_type_cd, acnt_desc, fcy_yn, trac_objt_cd, trac_bank_yn, std_yn, use_yn, reg_id, reg_dtm)
                VALUES (:ownerId, :mst, :no, :name, :nameEn, :nameKo, :parent, :nature, :desc, :fx, :track, :trackBank,
                       :std, :active, :userId, :dtm)
                """), params(ownerId, mst, list, userId, dtm));
    }

    private void upsertAccounts(String ownerId, String mst, List<Account> list, String userId, String dtm) {
        db.jdbc().batchUpdate(db.sql("""
                INSERT INTO {app}.winv_acnt_subj (owner_id, cmpn_mst, acnt_cd, acnt_nm, acnt_enm, acnt_knm, upr_acnt_cd,
                       bal_type_cd, acnt_desc, fcy_yn, trac_objt_cd, trac_bank_yn, std_yn, use_yn, reg_id, reg_dtm)
                VALUES (:ownerId, :mst, :no, :name, :nameEn, :nameKo, :parent, :nature, :desc, :fx, :track, :trackBank,
                       :std, :active, :userId, :dtm)
                ON CONFLICT (owner_id, cmpn_mst, acnt_cd) DO UPDATE SET
                       acnt_nm = EXCLUDED.acnt_nm, acnt_enm = EXCLUDED.acnt_enm, acnt_knm = EXCLUDED.acnt_knm,
                       upr_acnt_cd = EXCLUDED.upr_acnt_cd, bal_type_cd = EXCLUDED.bal_type_cd,
                       acnt_desc = EXCLUDED.acnt_desc, fcy_yn = EXCLUDED.fcy_yn, trac_objt_cd = EXCLUDED.trac_objt_cd,
                       trac_bank_yn = EXCLUDED.trac_bank_yn, use_yn = EXCLUDED.use_yn,
                       mod_id = EXCLUDED.reg_id, mod_dtm = EXCLUDED.reg_dtm
                """), params(ownerId, mst, list, userId, dtm));
    }

    private void writeDefaults(String ownerId, String mst, Map<String, String> defaults, String userId, String dtm) {
        writeDefaults(ownerId, mst, defaults, null, null, userId, dtm);
    }

    /** One version: {@code from} / {@code to} ISO dates, null = unbounded (from = '00000000'). */
    private void writeDefaults(String ownerId, String mst, Map<String, String> defaults, String from, String to,
                               String userId, String dtm) {
        String effFrom = from == null ? START : compactDay(from);
        String effTo = compactDay(to);
        SqlParameterSource[] batch = defaults.entrySet().stream()
                .filter(e -> e.getValue() != null && !e.getValue().isBlank() && LedgerStandard.DEFAULT_KEY_DB.containsKey(e.getKey()))
                .map(e -> key(ownerId, mst)
                        .addValue("k", LedgerStandard.DEFAULT_KEY_DB.get(e.getKey()))
                        .addValue("acnt", e.getValue().trim())
                        .addValue("from", effFrom)
                        .addValue("to", effTo)
                        .addValue("userId", userId)
                        .addValue("dtm", dtm))
                .toArray(SqlParameterSource[]::new);
        if (batch.length == 0) return;
        db.jdbc().batchUpdate(db.sql("""
                INSERT INTO {app}.winv_acnt_dflt (owner_id, cmpn_mst, eff_from_dt, eff_to_dt, dflt_key, acnt_cd, reg_id, reg_dtm)
                VALUES (:ownerId, :mst, :from, :to, :k, :acnt, :userId, :dtm)
                """), batch);
    }

    private static SqlParameterSource[] params(String ownerId, String mst, List<Account> list, String userId, String dtm) {
        return list.stream().map(a -> key(ownerId, mst)
                        .addValue("no", a.no())
                        .addValue("name", a.name())
                        .addValue("nameEn", emptyToNull(a.nameEn()))
                        .addValue("nameKo", emptyToNull(a.nameKo()))
                        .addValue("parent", emptyToNull(a.parent()))
                        .addValue("nature", a.nature())
                        .addValue("desc", emptyToNull(a.desc()))
                        .addValue("fx", a.fx() ? "Y" : "N")
                        .addValue("track", TRACK_TO_DB.get(a.track() == null ? "" : a.track()))
                        .addValue("trackBank", a.trackBank() ? "Y" : "N")
                        .addValue("std", a.std() ? "Y" : "N")
                        .addValue("active", a.active() ? "Y" : "N")
                        .addValue("userId", userId)
                        .addValue("dtm", dtm))
                .toArray(SqlParameterSource[]::new);
    }

    /** The app-schema table exists (no error inside a transaction when V6 is not applied yet). */
    private boolean tableExists(String table) {
        Boolean exists = db.jdbc().queryForObject("SELECT to_regclass(:t) IS NOT NULL",
                new MapSqlParameterSource("t", db.sql("{app}." + table)), Boolean.class);
        return Boolean.TRUE.equals(exists);
    }

    static MapSqlParameterSource key(String ownerId, String mst) {
        return new MapSqlParameterSource("ownerId", ownerId).addValue("mst", mst);
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static String emptyToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
