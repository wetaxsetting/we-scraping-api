package com.kosign.wecms.domain.weinvoice.repository;

import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.Conv;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.Group;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.HistoryEntry;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.Item;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.Unit;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.UnitSuggestion;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerStandard;
import com.kosign.wecms.domain.weinvoice.common.WeInvoiceTime;
import com.kosign.wecms.domain.weinvoice.config.WeInvoiceDb;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static com.kosign.wecms.domain.weinvoice.repository.LedgerRepository.key;

/**
 * {@code winv_item_grp} / {@code winv_unit} / {@code winv_item} / {@code winv_item_conv} / {@code winv_item_his} —
 * item catalogue of one (owner, MST) (UI Spec v1.2 §3.17). Multi-statement writes run in one {@link WeInvoiceDb#tx()}.
 */
@Repository
public class ItemCatalogRepository {

    private final WeInvoiceDb db;

    public ItemCatalogRepository(WeInvoiceDb db) {
        this.db = db;
    }

    /* ------------------------------------------------------------ seed */

    /** Copies the 5 standard groups + 45 units once per MST ({@code winv_ctlg_init} ITEM). */
    public void seed(String ownerId, String mst, String userId) {
        db.tx().executeWithoutResult(s -> {
            String dtm = WeInvoiceTime.nowDtm();
            int marked = db.jdbc().update(db.sql("""
                    INSERT INTO {app}.winv_ctlg_init (owner_id, cmpn_mst, ctlg_cd, init_dtm)
                    VALUES (:ownerId, :mst, :ctlg, :dtm)
                    ON CONFLICT (owner_id, cmpn_mst, ctlg_cd) DO NOTHING
                    """), key(ownerId, mst).addValue("ctlg", LedgerRepository.CTLG_ITEMS).addValue("dtm", dtm));
            if (marked == 0) return;
            db.jdbc().batchUpdate(db.sql("""
                    INSERT INTO {app}.winv_item_grp (owner_id, cmpn_mst, grp_cd, grp_nm, code_prfx, std_yn, use_yn, reg_id, reg_dtm)
                    VALUES (:ownerId, :mst, :code, :name, :prefix, 'Y', 'Y', :userId, :dtm)
                    ON CONFLICT DO NOTHING
                    """), LedgerStandard.GROUPS.stream().map(g -> key(ownerId, mst)
                    .addValue("code", g.code()).addValue("name", g.name()).addValue("prefix", g.prefix())
                    .addValue("userId", userId).addValue("dtm", dtm)).toArray(SqlParameterSource[]::new));
            db.jdbc().batchUpdate(db.sql("""
                    INSERT INTO {app}.winv_unit (unit_seq, owner_id, cmpn_mst, unit_nm, unit_desc, alias_txt, use_yn, reg_id, reg_dtm)
                    VALUES (nextval('{app}.sq_winv_unit_seq'), :ownerId, :mst, :name, :desc, :aliases, 'Y', :userId, :dtm)
                    ON CONFLICT DO NOTHING
                    """), LedgerStandard.UNITS.stream().map(u -> key(ownerId, mst)
                    .addValue("name", u[0]).addValue("desc", emptyToNull(u[1])).addValue("aliases", emptyToNull(u[2]))
                    .addValue("userId", userId).addValue("dtm", dtm)).toArray(SqlParameterSource[]::new));
        });
    }

    /* ------------------------------------------------------------ groups */

    public List<Group> groups(String ownerId, String mst) {
        return db.jdbc().query(db.sql("""
                        SELECT g.grp_cd, g.grp_nm, g.code_prfx, g.use_yn, g.std_yn,
                               (SELECT count(*) FROM {app}.winv_item i
                                 WHERE i.owner_id = g.owner_id AND i.cmpn_mst = g.cmpn_mst AND i.grp_cd = g.grp_cd) AS cnt
                          FROM {app}.winv_item_grp g
                         WHERE g.owner_id = :ownerId AND g.cmpn_mst = :mst
                         ORDER BY g.grp_cd
                        """), key(ownerId, mst),
                (rs, n) -> new Group(rs.getString("grp_cd"), rs.getString("grp_nm"), rs.getString("code_prfx"),
                        "Y".equals(rs.getString("use_yn")), "Y".equals(rs.getString("std_yn")), rs.getInt("cnt")));
    }

    /** Insert ({@code original} null) or update; a changed code moves the group's items to the new code. */
    public void saveGroup(String ownerId, String mst, Group g, String original, String userId) {
        db.tx().executeWithoutResult(s -> {
            MapSqlParameterSource p = key(ownerId, mst).addValue("code", g.code()).addValue("name", g.name())
                    .addValue("prefix", g.prefix()).addValue("active", g.active() ? "Y" : "N")
                    .addValue("orig", original).addValue("userId", userId).addValue("dtm", WeInvoiceTime.nowDtm());
            if (original == null) {
                db.jdbc().update(db.sql("""
                        INSERT INTO {app}.winv_item_grp (owner_id, cmpn_mst, grp_cd, grp_nm, code_prfx, std_yn, use_yn, reg_id, reg_dtm)
                        VALUES (:ownerId, :mst, :code, :name, :prefix, 'N', :active, :userId, :dtm)
                        """), p);
                return;
            }
            db.jdbc().update(db.sql("""
                    UPDATE {app}.winv_item_grp
                       SET grp_cd = :code, grp_nm = :name, code_prfx = :prefix, use_yn = :active, mod_id = :userId, mod_dtm = :dtm
                     WHERE owner_id = :ownerId AND cmpn_mst = :mst AND grp_cd = :orig
                    """), p);
            if (!original.equals(g.code())) {
                db.jdbc().update(db.sql("""
                        UPDATE {app}.winv_item SET grp_cd = :code
                         WHERE owner_id = :ownerId AND cmpn_mst = :mst AND grp_cd = :orig
                        """), p);
            }
        });
    }

    public int setGroupActive(String ownerId, String mst, String code, boolean active, String userId) {
        return db.jdbc().update(db.sql("""
                UPDATE {app}.winv_item_grp SET use_yn = :yn, mod_id = :userId, mod_dtm = :dtm
                 WHERE owner_id = :ownerId AND cmpn_mst = :mst AND grp_cd = :code
                """), key(ownerId, mst).addValue("code", code).addValue("yn", active ? "Y" : "N")
                .addValue("userId", userId).addValue("dtm", WeInvoiceTime.nowDtm()));
    }

    public int deleteGroup(String ownerId, String mst, String code) {
        return db.jdbc().update(db.sql("""
                DELETE FROM {app}.winv_item_grp WHERE owner_id = :ownerId AND cmpn_mst = :mst AND grp_cd = :code
                """), key(ownerId, mst).addValue("code", code));
    }

    /* ------------------------------------------------------------ units */

    public List<Unit> units(String ownerId, String mst) {
        return db.jdbc().query(db.sql("""
                        SELECT u.unit_seq, u.unit_nm, u.unit_desc, u.alias_txt, u.use_yn,
                               (SELECT count(DISTINCT i.item_seq) FROM {app}.winv_item i
                                  LEFT JOIN {app}.winv_item_conv c ON c.item_seq = i.item_seq AND c.unit_seq = u.unit_seq
                                 WHERE i.owner_id = u.owner_id AND i.cmpn_mst = u.cmpn_mst
                                   AND (i.unit_seq = u.unit_seq OR c.unit_seq IS NOT NULL)) AS cnt
                          FROM {app}.winv_unit u
                         WHERE u.owner_id = :ownerId AND u.cmpn_mst = :mst
                         ORDER BY lower(u.unit_nm)
                        """), key(ownerId, mst),
                (rs, n) -> new Unit(String.valueOf(rs.getLong("unit_seq")), rs.getString("unit_nm"),
                        nz(rs.getString("unit_desc")), nz(rs.getString("alias_txt")),
                        "Y".equals(rs.getString("use_yn")), rs.getInt("cnt")));
    }

    /** Insert ({@code id} null) or update; returns the unit id. */
    public long saveUnit(String ownerId, String mst, Unit u, Long id, String userId) {
        MapSqlParameterSource p = key(ownerId, mst).addValue("id", id).addValue("name", u.name())
                .addValue("desc", emptyToNull(u.desc())).addValue("aliases", emptyToNull(u.aliases()))
                .addValue("active", u.active() ? "Y" : "N").addValue("userId", userId).addValue("dtm", WeInvoiceTime.nowDtm());
        if (id == null) {
            Long newId = db.jdbc().queryForObject(db.sql("""
                    INSERT INTO {app}.winv_unit (unit_seq, owner_id, cmpn_mst, unit_nm, unit_desc, alias_txt, use_yn, reg_id, reg_dtm)
                    VALUES (nextval('{app}.sq_winv_unit_seq'), :ownerId, :mst, :name, :desc, :aliases, :active, :userId, :dtm)
                    RETURNING unit_seq
                    """), p, Long.class);
            return newId == null ? 0L : newId;
        }
        db.jdbc().update(db.sql("""
                UPDATE {app}.winv_unit SET unit_nm = :name, unit_desc = :desc, alias_txt = :aliases, use_yn = :active,
                       mod_id = :userId, mod_dtm = :dtm
                 WHERE owner_id = :ownerId AND cmpn_mst = :mst AND unit_seq = :id
                """), p);
        return id;
    }

    public int setUnitsActive(String ownerId, String mst, List<Long> ids, boolean active, String userId) {
        if (ids.isEmpty()) return 0;
        return db.jdbc().update(db.sql("""
                UPDATE {app}.winv_unit SET use_yn = :yn, mod_id = :userId, mod_dtm = :dtm
                 WHERE owner_id = :ownerId AND cmpn_mst = :mst AND unit_seq IN (:ids)
                """), key(ownerId, mst).addValue("ids", ids).addValue("yn", active ? "Y" : "N")
                .addValue("userId", userId).addValue("dtm", WeInvoiceTime.nowDtm()));
    }

    public int deleteUnit(String ownerId, String mst, long id) {
        return db.jdbc().update(db.sql("""
                DELETE FROM {app}.winv_unit WHERE owner_id = :ownerId AND cmpn_mst = :mst AND unit_seq = :id
                """), key(ownerId, mst).addValue("id", id));
    }

    /** Units written on the MST's invoice lines, with the number of lines (engine {@code invoice_details}). */
    public List<UnitSuggestion> invoiceUnits(String mst) {
        return db.jdbc().query(db.sql("""
                        SELECT btrim(d.don_vi_tinh) AS nm, count(*) AS cnt
                          FROM {eng}.invoice_details d
                          JOIN {eng}.invoices i ON i.id = d.invoice_id
                         WHERE i.company_mst = :mst AND btrim(coalesce(d.don_vi_tinh, '')) <> ''
                         GROUP BY btrim(d.don_vi_tinh)
                         ORDER BY count(*) DESC
                         LIMIT 500
                        """), new MapSqlParameterSource("mst", mst),
                (rs, n) -> new UnitSuggestion(rs.getString("nm"), rs.getLong("cnt")));
    }

    /* ------------------------------------------------------------ items */

    public List<Item> items(String ownerId, String mst) {
        Map<Long, List<Conv>> convs = new HashMap<>();
        db.jdbc().query(db.sql("""
                        SELECT c.item_seq, c.unit_seq, c.conv_rate, c.conv_op_cd, c.conv_desc
                          FROM {app}.winv_item_conv c
                          JOIN {app}.winv_item i ON i.item_seq = c.item_seq
                         WHERE i.owner_id = :ownerId AND i.cmpn_mst = :mst
                         ORDER BY c.item_seq, c.sort_ord
                        """), key(ownerId, mst), rs -> {
                    convs.computeIfAbsent(rs.getLong("item_seq"), k -> new ArrayList<>()).add(new Conv(
                            String.valueOf(rs.getLong("unit_seq")), rs.getBigDecimal("conv_rate").stripTrailingZeros(),
                            rs.getString("conv_op_cd").toLowerCase(Locale.ROOT), nz(rs.getString("conv_desc"))));
                });
        return db.jdbc().query(db.sql("""
                        SELECT item_seq, item_cd, item_nm, item_type_cd, grp_cd, unit_seq, vat_rt_cd, tax_rdc_cd,
                               inv_acnt_cd, exp_acnt_cd, rev_acnt_cd, disc_acnt_cd, allow_acnt_cd, rtn_acnt_cd, acnt_edit_txt,
                               buy_desc, sell_desc, item_desc, sct_grp_cd, use_yn, reg_dtm, mod_dtm
                          FROM {app}.winv_item
                         WHERE owner_id = :ownerId AND cmpn_mst = :mst
                         ORDER BY item_cd
                        """), key(ownerId, mst),
                (rs, n) -> {
                    long id = rs.getLong("item_seq");
                    long unit = rs.getLong("unit_seq");
                    String unitId = rs.wasNull() ? "" : String.valueOf(unit);
                    return new Item(String.valueOf(id), rs.getString("item_cd"), rs.getString("item_nm"),
                            rs.getString("item_type_cd").toLowerCase(Locale.ROOT), nz(rs.getString("grp_cd")), unitId,
                            nz(rs.getString("vat_rt_cd")), rs.getString("tax_rdc_cd").toLowerCase(Locale.ROOT),
                            nz(rs.getString("inv_acnt_cd")), nz(rs.getString("exp_acnt_cd")), nz(rs.getString("rev_acnt_cd")),
                            nz(rs.getString("disc_acnt_cd")), nz(rs.getString("allow_acnt_cd")), nz(rs.getString("rtn_acnt_cd")),
                            editedFromDb(rs.getString("acnt_edit_txt")), nz(rs.getString("buy_desc")),
                            nz(rs.getString("sell_desc")), nz(rs.getString("item_desc")), nz(rs.getString("sct_grp_cd")),
                            convs.getOrDefault(id, List.of()), "Y".equals(rs.getString("use_yn")),
                            WeInvoiceTime.dtmToIso(rs.getString("reg_dtm")),
                            WeInvoiceTime.dtmToIso(rs.getString("mod_dtm") == null ? rs.getString("reg_dtm") : rs.getString("mod_dtm")));
                });
    }

    /**
     * Inserts ({@code id} null) or updates one item, replaces its conversions and appends {@code historyNote} to its
     * change log — one transaction. Returns the item id.
     */
    public long saveItem(String ownerId, String mst, Item it, Long id, String historyNote, String userId) {
        Long out = db.tx().execute(s -> {
            String dtm = WeInvoiceTime.nowDtm();
            MapSqlParameterSource p = itemParams(ownerId, mst, it, userId, dtm).addValue("id", id);
            long itemId;
            if (id == null) {
                Long newId = db.jdbc().queryForObject(db.sql("""
                        INSERT INTO {app}.winv_item (item_seq, owner_id, cmpn_mst, item_cd, item_nm, item_type_cd, grp_cd,
                               unit_seq, vat_rt_cd, tax_rdc_cd, inv_acnt_cd, exp_acnt_cd, rev_acnt_cd, disc_acnt_cd,
                               allow_acnt_cd, rtn_acnt_cd, acnt_edit_txt, buy_desc, sell_desc, item_desc, sct_grp_cd, use_yn,
                               reg_id, reg_dtm)
                        VALUES (nextval('{app}.sq_winv_item_seq'), :ownerId, :mst, :code, :name, :type, :group, :unit, :vat,
                               :rdc, :inv, :exp, :rev, :disc, :allow, :rtn, :edited, :buy, :sell, :desc, :sct, :active,
                               :userId, :dtm)
                        RETURNING item_seq
                        """), p, Long.class);
                itemId = newId == null ? 0L : newId;
            } else {
                db.jdbc().update(db.sql("""
                        UPDATE {app}.winv_item
                           SET item_cd = :code, item_nm = :name, item_type_cd = :type, grp_cd = :group, unit_seq = :unit,
                               vat_rt_cd = :vat, tax_rdc_cd = :rdc, inv_acnt_cd = :inv, exp_acnt_cd = :exp,
                               rev_acnt_cd = :rev, disc_acnt_cd = :disc, allow_acnt_cd = :allow, rtn_acnt_cd = :rtn,
                               acnt_edit_txt = :edited, buy_desc = :buy, sell_desc = :sell, item_desc = :desc,
                               sct_grp_cd = :sct, use_yn = :active, mod_id = :userId, mod_dtm = :dtm
                         WHERE owner_id = :ownerId AND cmpn_mst = :mst AND item_seq = :id
                        """), p);
                itemId = id;
                db.jdbc().update(db.sql("DELETE FROM {app}.winv_item_conv WHERE item_seq = :id"), new MapSqlParameterSource("id", itemId));
            }
            List<Conv> convs = it.convs() == null ? List.of() : it.convs();
            if (!convs.isEmpty()) {
                SqlParameterSource[] batch = new SqlParameterSource[convs.size()];
                for (int i = 0; i < convs.size(); i++) {
                    Conv c = convs.get(i);
                    batch[i] = new MapSqlParameterSource("id", itemId)
                            .addValue("unit", Long.parseLong(c.unitId()))
                            .addValue("rate", c.rate())
                            .addValue("op", "div".equals(c.op()) ? "DIV" : "MUL")
                            .addValue("desc", emptyToNull(c.desc()))
                            .addValue("ord", i);
                }
                db.jdbc().batchUpdate(db.sql("""
                        INSERT INTO {app}.winv_item_conv (item_seq, unit_seq, conv_rate, conv_op_cd, conv_desc, sort_ord)
                        VALUES (:id, :unit, :rate, :op, :desc, :ord)
                        """), batch);
            }
            if (historyNote != null) addHistory(List.of(itemId), historyNote, userId, dtm);
            return itemId;
        });
        return out == null ? 0L : out;
    }

    public int setItemsActive(String ownerId, String mst, List<Long> ids, boolean active, String userId) {
        if (ids.isEmpty()) return 0;
        Integer n = db.tx().execute(s -> {
            String dtm = WeInvoiceTime.nowDtm();
            int c = db.jdbc().update(db.sql("""
                    UPDATE {app}.winv_item SET use_yn = :yn, mod_id = :userId, mod_dtm = :dtm
                     WHERE owner_id = :ownerId AND cmpn_mst = :mst AND item_seq IN (:ids) AND use_yn <> :yn
                    """), key(ownerId, mst).addValue("ids", ids).addValue("yn", active ? "Y" : "N")
                    .addValue("userId", userId).addValue("dtm", dtm));
            addHistory(ids, active ? "active" : "inactive", userId, dtm);
            return c;
        });
        return n == null ? 0 : n;
    }

    public int deleteItems(String ownerId, String mst, List<Long> ids) {
        if (ids.isEmpty()) return 0;
        return db.jdbc().update(db.sql("""
                DELETE FROM {app}.winv_item WHERE owner_id = :ownerId AND cmpn_mst = :mst AND item_seq IN (:ids)
                """), key(ownerId, mst).addValue("ids", ids));
    }

    public List<HistoryEntry> history(String ownerId, String mst, long itemId) {
        return db.jdbc().query(db.sql("""
                        SELECT h.chg_dtm, h.chg_id, h.chg_desc
                          FROM {app}.winv_item_his h
                          JOIN {app}.winv_item i ON i.item_seq = h.item_seq
                         WHERE i.owner_id = :ownerId AND i.cmpn_mst = :mst AND h.item_seq = :id
                         ORDER BY h.his_seq DESC
                        """), key(ownerId, mst).addValue("id", itemId),
                (rs, n) -> new HistoryEntry(WeInvoiceTime.dtmToIso(rs.getString("chg_dtm")), rs.getString("chg_id"),
                        rs.getString("chg_desc")));
    }

    private void addHistory(List<Long> ids, String note, String userId, String dtm) {
        String desc = note.length() > 500 ? note.substring(0, 500) : note;
        db.jdbc().batchUpdate(db.sql("""
                INSERT INTO {app}.winv_item_his (his_seq, item_seq, chg_dtm, chg_id, chg_desc)
                VALUES (nextval('{app}.sq_winv_item_his_seq'), :id, :dtm, :userId, :desc)
                """), ids.stream().map(id -> new MapSqlParameterSource("id", id).addValue("dtm", dtm)
                .addValue("userId", userId).addValue("desc", desc)).toArray(SqlParameterSource[]::new));
    }

    private static MapSqlParameterSource itemParams(String ownerId, String mst, Item it, String userId, String dtm) {
        String unit = it.unitId() == null || it.unitId().isBlank() ? null : it.unitId().trim();
        return key(ownerId, mst)
                .addValue("code", it.code().trim())
                .addValue("name", it.name().trim())
                .addValue("type", it.type().toUpperCase(Locale.ROOT))
                .addValue("group", emptyToNull(it.group()))
                .addValue("unit", unit == null ? null : Long.parseLong(unit))
                .addValue("vat", emptyToNull(it.vatRate()))
                .addValue("rdc", (it.taxRdc() == null ? "unknown" : it.taxRdc()).toUpperCase(Locale.ROOT))
                .addValue("inv", emptyToNull(it.invAcc()))
                .addValue("exp", emptyToNull(it.expAcc()))
                .addValue("rev", emptyToNull(it.revAcc()))
                .addValue("disc", emptyToNull(it.discAcc()))
                .addValue("allow", emptyToNull(it.allowAcc()))
                .addValue("rtn", emptyToNull(it.rtnAcc()))
                .addValue("edited", editedToDb(it.accEdited()))
                .addValue("buy", emptyToNull(it.buyDesc()))
                .addValue("sell", emptyToNull(it.sellDesc()))
                .addValue("desc", emptyToNull(it.desc()))
                .addValue("sct", emptyToNull(it.sctGroup()))
                .addValue("active", it.active() ? "Y" : "N")
                .addValue("userId", userId)
                .addValue("dtm", dtm);
    }

    private static final Map<String, String> EDIT_TO_DB = Map.of(
            "invAcc", "INV", "expAcc", "EXP", "revAcc", "REV", "discAcc", "DISC", "allowAcc", "ALLOW", "rtnAcc", "RTN");

    static String editedToDb(List<String> edited) {
        if (edited == null || edited.isEmpty()) return null;
        List<String> out = new ArrayList<>();
        for (String k : LedgerStandard.ACC_KEYS) if (edited.contains(k)) out.add(EDIT_TO_DB.get(k));
        return out.isEmpty() ? null : String.join(",", out);
    }

    static List<String> editedFromDb(String txt) {
        if (txt == null || txt.isBlank()) return List.of();
        List<String> parts = List.of(txt.split(","));
        List<String> out = new ArrayList<>();
        for (String k : LedgerStandard.ACC_KEYS) if (parts.contains(EDIT_TO_DB.get(k))) out.add(k);
        return out;
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static String emptyToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
