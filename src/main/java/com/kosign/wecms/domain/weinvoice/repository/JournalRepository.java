package com.kosign.wecms.domain.weinvoice.repository;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.kosign.wecms.domain.weinvoice.common.InvoiceCodes;
import com.kosign.wecms.domain.weinvoice.common.InvoiceExtraSql;
import com.kosign.wecms.domain.weinvoice.common.WeInvoiceJson;
import com.kosign.wecms.domain.weinvoice.common.WeInvoiceTime;
import com.kosign.wecms.domain.weinvoice.config.WeInvoiceDb;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.Edits;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.Entry;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.Fee;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.Inv;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.Line;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.RateSum;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.Related;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.Rule;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.Voucher;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Auto-journal data (UI Spec v1.2 §3.9): invoices + lines of a period read from the engine tables (read only), and the
 * rules / saved vouchers of one (owner, MST) in {@code winv_jrnl_rule} / {@code winv_jrnl_vchr} (script V6).
 * Record: docs/features/addon-service/weinvoice/weinvoice-auto-journal-v1-2-2026-12-02.md.
 */
@Repository
public class JournalRepository {

    private static final TypeReference<List<Entry>> ENTRIES = new TypeReference<>() {
    };
    private static final TypeReference<Map<String, List<String>>> SIDES = new TypeReference<>() {
    };
    private static final TypeReference<Map<String, String>> CLS = new TypeReference<>() {
    };

    private static final int CHUNK = 1000;

    private static final String NUM_RATE = InvoiceExtraSql.num("x.parsed->'thong_tin_chung'->>'ty_gia'");
    private static final String NUM_TGIA = InvoiceExtraSql.num("i.list_raw->>'tgia'");

    private static final String SQL_INVOICES = """
            SELECT i.id, i.direction, to_char(i.ngay_lap, 'YYYY-MM-DD') AS dt, i.khmshdon::text AS tpl, i.khhdon,
                   i.shdon::text AS no,
                   CASE WHEN i.direction = 'ban' THEN i.nmmst ELSE i.nbmst END AS ptnr_mst,
                   CASE WHEN i.direction = 'ban' THEN i.nmten ELSE i.nbten END AS ptnr_nm,
                   %s AS tthai,
                   COALESCE(NULLIF(btrim(x.parsed->'thong_tin_chung'->>'don_vi_tt'), ''), i.list_raw->>'dvtte') AS ccy,
                   COALESCE(CASE WHEN %s > 0 THEN %s END, CASE WHEN %s > 0 THEN %s END) AS xml_rate,
                   i.tien_chua_thue, i.tien_thue, i.tong_tien,
                   %s AS total_xml,
                   (x.invoice_id IS NOT NULL) AS has_xml,
                   x.parsed->'thanh_toan'->'theo_thue_suat' AS sums,
                   x.parsed->'thanh_toan'->'phi' AS fees,
                   x.parsed->'thong_tin_chung'->'hoa_don_lien_quan' AS rel,
                   i.list_raw->>'khmshdgoc' AS raw_tpl, i.list_raw->>'khhdgoc' AS raw_sym, i.list_raw->>'shdgoc' AS raw_no,
                   NULLIF(btrim(x.parsed->'thong_tin_chung'->>'so_bang_ke'), '') AS list_no,
                   %s AS non_taxable, %s AS other_red
              FROM {eng}.invoices i
              LEFT JOIN {eng}.invoice_xml x ON x.invoice_id = i.id
             WHERE i.company_mst = :mst
               AND %s
             ORDER BY i.ngay_lap, i.khhdon, i.shdon, i.id
            """.formatted(InvoiceCodes.SQL_TTHAI_EFF, NUM_RATE, NUM_RATE, NUM_TGIA, NUM_TGIA,
            InvoiceExtraSql.num("x.parsed->'thanh_toan'->>'tong_tien_tt'"),
            InvoiceExtraSql.num("x.parsed->'thanh_toan'->>'giam_tru_khong_chiu_thue'"),
            InvoiceExtraSql.num("x.parsed->'thanh_toan'->>'giam_tru_khac'"), "%s");

    private final WeInvoiceDb db;
    private final WeInvoiceJson json;
    private final ObjectMapper mapper;

    public JournalRepository(WeInvoiceDb db, WeInvoiceJson json, ObjectMapper mapper) {
        this.db = db;
        this.json = json;
        this.mapper = mapper;
    }

    // ------------------------------------------------------------------ engine (read only)

    /** Invoices dated in [from, to] (both directions), every status, with their lines. */
    public List<Inv> invoices(String mst, LocalDate from, LocalDate to) {
        return load(SQL_INVOICES.formatted("i.ngay_lap BETWEEN :fromDt AND :toDt"),
                new MapSqlParameterSource("mst", mst).addValue("fromDt", from).addValue("toDt", to));
    }

    /** Invoices of the MST by engine id (any date), with their lines. */
    public List<Inv> invoicesById(String mst, Collection<Long> ids) {
        if (ids.isEmpty()) return List.of();
        return load(SQL_INVOICES.formatted("i.id IN (:ids)"),
                new MapSqlParameterSource("mst", mst).addValue("ids", ids));
    }

    private List<Inv> load(String sql, MapSqlParameterSource p) {
        db.requireEnabled();
        List<Object[]> heads = new ArrayList<>();
        db.jdbc().query(db.sql(sql), p, rs -> {
            heads.add(new Object[]{rs.getLong("id"), head(rs)});
        });
        List<Long> ids = new ArrayList<>();
        for (Object[] h : heads) ids.add((Long) h[0]);
        Map<Long, List<Line>> lines = lines(ids);
        List<Inv> out = new ArrayList<>(heads.size());
        for (Object[] h : heads) {
            Head x = (Head) h[1];
            out.add(x.toInv(lines.getOrDefault((Long) h[0], List.of())));
        }
        return out;
    }

    private Head head(ResultSet rs) throws SQLException {
        int tthai = rs.getInt("tthai");
        JsonNode rel = json.tree(rs.getString("rel"));
        Related related = null;
        String sym = WeInvoiceJson.text(rel, "ky_hieu");
        String tpl = WeInvoiceJson.text(rel, "ky_hieu_mau");
        String no = WeInvoiceJson.text(rel, "so_hd");
        Integer kind = WeInvoiceJson.integer(rel, "tinh_chat");
        if (sym == null) {
            sym = rs.getString("raw_sym");
            tpl = rs.getString("raw_tpl");
            no = rs.getString("raw_no");
        }
        // No ternary here: `tthai == 2 ? 1 : tthai == 3 ? 2 : null` is typed int and unboxes the null (NPE on every
        // ordinary invoice — SIT WBE9999, docs/bugs/weinvoice-auto-journal-open-npe-fix-2026-12-02.md).
        if (kind == null) {
            if (tthai == 2) kind = 1;
            else if (tthai == 3) kind = 2;
        }
        if (sym != null && no != null && kind != null && (kind == 1 || kind == 2)) {
            if (sym.matches("^[0-9][A-Za-z0-9]{6}$")) {
                if (tpl == null) tpl = sym.substring(0, 1);
                sym = sym.substring(1);
            }
            related = new Related(kind, tpl, sym.toUpperCase(), no.replaceAll("\\D", "").replaceFirst("^0+(?=.)", ""));
        }
        List<RateSum> sums = new ArrayList<>();
        for (JsonNode t : json.tree(rs.getString("sums"))) {
            sums.add(new RateSum(WeInvoiceJson.text(t, "thue_suat"), WeInvoiceJson.decimal(t, "thanh_tien"),
                    WeInvoiceJson.decimal(t, "tien_thue")));
        }
        List<Fee> fees = new ArrayList<>();
        for (JsonNode f : json.tree(rs.getString("fees"))) {
            BigDecimal v = WeInvoiceJson.decimal(f, "tien");
            if (v != null) fees.add(new Fee(WeInvoiceJson.text(f, "ten"), v));
        }
        String symbol = rs.getString("khhdon");
        return new Head(rs.getLong("id"), InvoiceCodes.direction(rs.getString("direction")), rs.getString("dt"),
                rs.getString("tpl"), symbol, rs.getString("no"), rs.getString("ptnr_mst"), rs.getString("ptnr_nm"),
                tthai, "cash_register".equals(InvoiceCodes.kind(symbol)), InvoiceCodes.currency(rs.getString("ccy")),
                rs.getBigDecimal("xml_rate"), rs.getBigDecimal("tien_chua_thue"), rs.getBigDecimal("tien_thue"),
                rs.getBigDecimal("tong_tien"), rs.getBigDecimal("total_xml"), rs.getBoolean("has_xml"), sums, fees,
                related, rs.getString("list_no"), rs.getBigDecimal("non_taxable"), rs.getBigDecimal("other_red"));
    }

    private record Head(long id, String direction, String date, String tpl, String symbol, String no, String ptnrMst,
                        String ptnrNm, int tthai, boolean cash, String ccy, BigDecimal xmlRate, BigDecimal preTax,
                        BigDecimal tax, BigDecimal total, BigDecimal totalXml, boolean hasXml, List<RateSum> sums,
                        List<Fee> fees, Related related, String listNo, BigDecimal nonTaxable, BigDecimal other) {
        Inv toInv(List<Line> lines) {
            return new Inv(id, direction, date, tpl, symbol, no, ptnrMst, ptnrNm, tthai, cash, ccy, xmlRate, preTax, tax,
                    total, totalXml, hasXml, lines, sums, fees, related, listNo, nonTaxable, other);
        }
    }

    private Map<Long, List<Line>> lines(List<Long> ids) {
        Map<Long, List<Line>> out = new HashMap<>();
        for (int from = 0; from < ids.size(); from += CHUNK) {
            List<Long> part = ids.subList(from, Math.min(ids.size(), from + CHUNK));
            db.jdbc().query(db.sql("""
                            SELECT d.invoice_id, d.line_no, d.tinh_chat, d.ma_hhdv, d.ten_hhdv, d.don_vi_tinh,
                                   d.so_luong, d.don_gia, d.thanh_tien, d.thue_suat, d.tien_thue
                              FROM {eng}.invoice_details d
                             WHERE d.invoice_id IN (:ids)
                             ORDER BY d.invoice_id, d.line_no
                            """), new MapSqlParameterSource("ids", part), rs -> {
                long inv = rs.getLong("invoice_id");
                List<Line> l = out.computeIfAbsent(inv, k -> new ArrayList<>());
                Integer lineNo = Rows.intOrNull(rs, "line_no");
                l.add(new Line(lineNo == null ? l.size() + 1 : lineNo, Rows.intOrNull(rs, "tinh_chat"),
                        rs.getString("ma_hhdv"), rs.getString("ten_hhdv"), rs.getString("don_vi_tinh"),
                        rs.getBigDecimal("so_luong"), rs.getBigDecimal("don_gia"), rs.getBigDecimal("thanh_tien"),
                        rs.getString("thue_suat"), rs.getBigDecimal("tien_thue")));
            });
        }
        return out;
    }

    /**
     * Engine id of the original invoice of a replacement / adjustment (same MST and direction; seller, template when
     * known, symbol, number without leading zeros). Null when it is not in the engine.
     */
    public Long originalId(String mst, String engineDir, String sellerMst, Related rel) {
        List<Long> ids = db.jdbc().queryForList(db.sql("""
                        SELECT i.id FROM {eng}.invoices i
                         WHERE i.company_mst = :mst AND i.direction = :dir AND i.nbmst = :seller
                           AND upper(i.khhdon) = :sym AND i.shdon = :no
                           AND (cast(:tpl AS text) IS NULL OR i.khmshdon::text = cast(:tpl AS text))
                         ORDER BY i.id LIMIT 1
                        """),
                new MapSqlParameterSource("mst", mst).addValue("dir", engineDir).addValue("seller", sellerMst)
                        .addValue("sym", rel.symbol()).addValue("no", parseNo(rel.number()))
                        .addValue("tpl", rel.templateNo()), Long.class);
        return ids.isEmpty() ? null : ids.get(0);
    }

    private static long parseNo(String n) {
        try {
            return Long.parseLong(n == null || n.isEmpty() ? "-1" : n);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    // ------------------------------------------------------------------ vouchers

    public Map<Long, Voucher> vouchers(String ownerId, String mst, Collection<Long> invIds) {
        Map<Long, Voucher> out = new LinkedHashMap<>();
        List<Long> ids = new ArrayList<>(invIds);
        for (int from = 0; from < ids.size(); from += CHUNK) {
            List<Long> part = ids.subList(from, Math.min(ids.size(), from + CHUNK));
            db.jdbc().query(db.sql("""
                            SELECT inv_id, dir_cd, vchr_no, stat_cd, line_data::text AS line_data,
                                   edit_data::text AS edit_data, cls_data::text AS cls_data, crcy_cd, fx_rt, fx_edit_yn,
                                   vat_src_cd, exp_dtm, exp_fmt_cd, reg_dtm, mod_dtm
                              FROM {app}.winv_jrnl_vchr
                             WHERE owner_id = :ownerId AND cmpn_mst = :mst AND inv_id IN (:ids)
                            """), key(ownerId, mst).addValue("ids", part), rs -> {
                Voucher v = voucher(rs);
                out.put(v.invId(), v);
            });
        }
        return out;
    }

    private Voucher voucher(ResultSet rs) throws SQLException {
        return new Voucher(rs.getLong("inv_id"), "SALES".equals(rs.getString("dir_cd")) ? JournalModel.SALES
                : JournalModel.PURCHASE, rs.getString("vchr_no"), rs.getString("stat_cd").toLowerCase(),
                read(rs.getString("line_data"), ENTRIES, List.of()),
                new Edits(read(rs.getString("edit_data"), SIDES, Map.of()), read(rs.getString("cls_data"), CLS, Map.of())),
                rs.getString("crcy_cd"), rs.getBigDecimal("fx_rt"), "Y".equals(rs.getString("fx_edit_yn")),
                "CALC".equals(rs.getString("vat_src_cd")) ? "calc" : "xml",
                WeInvoiceTime.dtmToIso(rs.getString("exp_dtm")), lower(rs.getString("exp_fmt_cd")),
                WeInvoiceTime.dtmToIso(rs.getString("reg_dtm")), WeInvoiceTime.dtmToIso(rs.getString("mod_dtm")));
    }

    /** Inserts new vouchers or replaces stored ones (lines, edits, rate, VAT source, status, number). */
    public void saveVouchers(String ownerId, String mst, List<Voucher> list, String userId) {
        if (list.isEmpty()) return;
        String now = WeInvoiceTime.nowDtm();
        List<SqlParameterSource> batch = new ArrayList<>();
        for (Voucher v : list) {
            batch.add(key(ownerId, mst)
                    .addValue("invId", v.invId())
                    .addValue("dir", JournalModel.SALES.equals(v.direction()) ? "SALES" : "PURCHASE")
                    .addValue("vno", v.vno())
                    .addValue("stat", v.status().toUpperCase())
                    .addValue("lines", write(v.entries()))
                    .addValue("edits", write(v.edits() == null ? Map.of() : v.edits().sides()))
                    .addValue("cls", write(v.edits() == null ? Map.of() : v.edits().cls()))
                    .addValue("ccy", v.currency() == null ? "VND" : v.currency())
                    .addValue("rate", v.rate())
                    .addValue("rateEdit", v.rateEdited() ? "Y" : "N")
                    .addValue("vatSrc", "calc".equals(v.vatSrc()) ? "CALC" : "XML")
                    .addValue("user", userId)
                    .addValue("now", now));
        }
        db.tx().executeWithoutResult(s -> db.jdbc().batchUpdate(db.sql("""
                INSERT INTO {app}.winv_jrnl_vchr (owner_id, cmpn_mst, inv_id, dir_cd, vchr_no, stat_cd, line_data,
                       edit_data, cls_data, crcy_cd, fx_rt, fx_edit_yn, vat_src_cd, reg_id, reg_dtm)
                VALUES (:ownerId, :mst, :invId, :dir, :vno, :stat, cast(:lines AS jsonb), cast(:edits AS jsonb),
                        cast(:cls AS jsonb), :ccy, :rate, :rateEdit, :vatSrc, :user, :now)
                ON CONFLICT (owner_id, cmpn_mst, inv_id) DO UPDATE
                   SET vchr_no = EXCLUDED.vchr_no, stat_cd = EXCLUDED.stat_cd, line_data = EXCLUDED.line_data,
                       edit_data = EXCLUDED.edit_data, cls_data = EXCLUDED.cls_data, crcy_cd = EXCLUDED.crcy_cd,
                       fx_rt = EXCLUDED.fx_rt, fx_edit_yn = EXCLUDED.fx_edit_yn, vat_src_cd = EXCLUDED.vat_src_cd,
                       mod_id = :user, mod_dtm = :now
                """), batch.toArray(SqlParameterSource[]::new)));
    }

    /** Draft ↔ approved for the given vouchers that are not exported; returns rows changed. */
    public int setStatus(String ownerId, String mst, Collection<Long> invIds, String status, String userId) {
        if (invIds.isEmpty()) return 0;
        return db.jdbc().update(db.sql("""
                        UPDATE {app}.winv_jrnl_vchr SET stat_cd = :stat, mod_id = :user, mod_dtm = :now
                         WHERE owner_id = :ownerId AND cmpn_mst = :mst AND inv_id IN (:ids) AND stat_cd <> 'EXPORTED'
                        """),
                key(ownerId, mst).addValue("ids", invIds).addValue("stat", status.toUpperCase())
                        .addValue("user", userId).addValue("now", WeInvoiceTime.nowDtm()));
    }

    /** Exported voucher back to approved (Unlock) — editable again; the old voucher must be removed in the accounting software. */
    public int unlock(String ownerId, String mst, long invId, String userId) {
        return db.jdbc().update(db.sql("""
                        UPDATE {app}.winv_jrnl_vchr SET stat_cd = 'APPROVED', mod_id = :user, mod_dtm = :now
                         WHERE owner_id = :ownerId AND cmpn_mst = :mst AND inv_id = :id AND stat_cd = 'EXPORTED'
                        """),
                key(ownerId, mst).addValue("id", invId).addValue("user", userId).addValue("now", WeInvoiceTime.nowDtm()));
    }

    public int markExported(String ownerId, String mst, Collection<Long> invIds, String fmt, String userId) {
        if (invIds.isEmpty()) return 0;
        String now = WeInvoiceTime.nowDtm();
        return db.jdbc().update(db.sql("""
                        UPDATE {app}.winv_jrnl_vchr
                           SET stat_cd = 'EXPORTED', exp_dtm = :now, exp_fmt_cd = :fmt, mod_id = :user, mod_dtm = :now
                         WHERE owner_id = :ownerId AND cmpn_mst = :mst AND inv_id IN (:ids)
                        """),
                key(ownerId, mst).addValue("ids", invIds).addValue("fmt", fmt.toUpperCase())
                        .addValue("user", userId).addValue("now", now));
    }

    public int deleteVoucher(String ownerId, String mst, long invId) {
        return db.jdbc().update(db.sql("""
                        DELETE FROM {app}.winv_jrnl_vchr WHERE owner_id = :ownerId AND cmpn_mst = :mst AND inv_id = :id
                        """), key(ownerId, mst).addValue("id", invId));
    }

    // ------------------------------------------------------------------ rules

    public List<Rule> rules(String ownerId, String mst) {
        return db.jdbc().query(db.sql("""
                        SELECT rule_seq, dir_cd, ptnr_mst, ptnr_nm, kwd_txt, mtch_cd, line_knd_cd, vat_rt_cd,
                               main_acnt_cd, cntr_acnt_cd, vat_acnt_cd, use_yn, src_cd, sort_ord, reg_dtm,
                               eff_from_dt, eff_to_dt
                          FROM {app}.winv_jrnl_rule
                         WHERE owner_id = :ownerId AND cmpn_mst = :mst
                         ORDER BY sort_ord, rule_seq
                        """), key(ownerId, mst),
                (rs, n) -> new Rule(rs.getLong("rule_seq"),
                        "SALES".equals(rs.getString("dir_cd")) ? JournalModel.SALES : JournalModel.PURCHASE,
                        rs.getString("ptnr_mst"), rs.getString("ptnr_nm"), rs.getString("kwd_txt"),
                        lower(rs.getString("mtch_cd")), lower(rs.getString("line_knd_cd")), rs.getString("vat_rt_cd"),
                        rs.getString("main_acnt_cd"), rs.getString("cntr_acnt_cd"), rs.getString("vat_acnt_cd"),
                        "Y".equals(rs.getString("use_yn")), lower(rs.getString("src_cd")), rs.getInt("sort_ord"),
                        WeInvoiceTime.dtmToIso(rs.getString("reg_dtm")), isoDay(rs.getString("eff_from_dt")),
                        isoDay(rs.getString("eff_to_dt"))));
    }

    /**
     * Ids of the rules that posted at least one line of a saved voucher (UI Spec v1.4 §3.25: editing such a rule asks
     * "apply from …"). Entry key is {@code rule_id} (global snake_case mapper); {@code ruleId} read too.
     */
    public java.util.Set<Long> usedRuleIds(String ownerId, String mst) {
        java.util.Set<Long> out = new java.util.HashSet<>();
        db.jdbc().query(db.sql("""
                        SELECT DISTINCT COALESCE(e->>'rule_id', e->>'ruleId') AS rid
                          FROM {app}.winv_jrnl_vchr v
                          CROSS JOIN LATERAL jsonb_array_elements(v.line_data) e
                         WHERE v.owner_id = :ownerId AND v.cmpn_mst = :mst
                           AND COALESCE(e->>'rule_id', e->>'ruleId') IS NOT NULL
                        """), key(ownerId, mst), rs -> {
            String v = rs.getString("rid");
            if (v != null && v.matches("\\d+")) out.add(Long.parseLong(v));
        });
        return out;
    }

    /** Writes the given order (rule ids, first = highest priority) after inserting / updating {@code changed}. */
    public long saveRule(String ownerId, String mst, Rule r, List<Long> orderBefore, int insertAt, String userId) {
        return db.tx().execute(s -> {
            List<Long> order = new ArrayList<>(orderBefore);
            long id = writeRule(ownerId, mst, r, order, insertAt, userId);
            writeOrder(ownerId, mst, order);
            return id;
        });
    }

    /**
     * "Áp dụng từ ngày X" (UI Spec v1.4 §3.25) in one transaction: {@code ended} (the old rule, now ending X − 1) is
     * updated and {@code started} (the edited content, from X) is inserted right under it. Returns the new rule id.
     */
    public long splitRule(String ownerId, String mst, Rule ended, Rule started, List<Long> orderBefore, String userId) {
        return db.tx().execute(s -> {
            List<Long> order = new ArrayList<>(orderBefore);
            writeRule(ownerId, mst, ended, order, -1, userId);
            long id = writeRule(ownerId, mst, started, order, order.indexOf(ended.id()) + 1, userId);
            writeOrder(ownerId, mst, order);
            return id;
        });
    }

    /** Inserts ({@code id <= 0}, placed at {@code insertAt} of {@code order}) or updates one rule row. */
    private long writeRule(String ownerId, String mst, Rule r, List<Long> order, int insertAt, String userId) {
        {
            long id = r.id();
            String now = WeInvoiceTime.nowDtm();
            MapSqlParameterSource p = key(ownerId, mst)
                    .addValue("dir", JournalModel.SALES.equals(r.direction()) ? "SALES" : "PURCHASE")
                    .addValue("ptnrMst", blankToNull(r.partnerMst()))
                    .addValue("ptnrNm", blankToNull(r.partnerName()))
                    .addValue("kwd", blankToNull(r.keyword()))
                    .addValue("mtch", (r.match() == null ? "contains" : r.match()).toUpperCase())
                    .addValue("kind", r.lineKind() == null || r.lineKind().isBlank() ? null : r.lineKind().toUpperCase())
                    .addValue("rate", blankToNull(r.vatRate()))
                    .addValue("main", r.main())
                    .addValue("cntr", blankToNull(r.counter()))
                    .addValue("vat", blankToNull(r.vatAcc()))
                    .addValue("use", r.enabled() ? "Y" : "N")
                    .addValue("src", (r.src() == null ? "manual" : r.src()).toUpperCase())
                    .addValue("effFrom", compactDay(r.validFrom()))
                    .addValue("effTo", compactDay(r.validTo()))
                    .addValue("user", userId)
                    .addValue("now", now);
            if (id <= 0) {
                Long next = db.jdbc().queryForObject(db.sql("SELECT nextval('{app}.sq_winv_jrnl_rule_seq')"),
                        new MapSqlParameterSource(), Long.class);
                id = next == null ? 0 : next;
                db.jdbc().update(db.sql("""
                        INSERT INTO {app}.winv_jrnl_rule (rule_seq, owner_id, cmpn_mst, dir_cd, ptnr_mst, ptnr_nm, kwd_txt,
                               mtch_cd, line_knd_cd, vat_rt_cd, main_acnt_cd, cntr_acnt_cd, vat_acnt_cd, use_yn, src_cd,
                               sort_ord, eff_from_dt, eff_to_dt, reg_id, reg_dtm)
                        VALUES (:id, :ownerId, :mst, :dir, :ptnrMst, :ptnrNm, :kwd, :mtch, :kind, :rate, :main, :cntr,
                                :vat, :use, :src, 0, :effFrom, :effTo, :user, :now)
                        """), p.addValue("id", id));
                order.add(Math.max(0, Math.min(insertAt, order.size())), id);
            } else {
                db.jdbc().update(db.sql("""
                        UPDATE {app}.winv_jrnl_rule
                           SET dir_cd = :dir, ptnr_mst = :ptnrMst, ptnr_nm = :ptnrNm, kwd_txt = :kwd, mtch_cd = :mtch,
                               line_knd_cd = :kind, vat_rt_cd = :rate, main_acnt_cd = :main, cntr_acnt_cd = :cntr,
                               vat_acnt_cd = :vat, use_yn = :use, eff_from_dt = :effFrom, eff_to_dt = :effTo,
                               mod_id = :user, mod_dtm = :now
                         WHERE owner_id = :ownerId AND cmpn_mst = :mst AND rule_seq = :id
                        """), p.addValue("id", id));
            }
            return id;
        }
    }

    public void reorder(String ownerId, String mst, List<Long> order) {
        db.tx().executeWithoutResult(s -> writeOrder(ownerId, mst, order));
    }

    private void writeOrder(String ownerId, String mst, List<Long> order) {
        List<SqlParameterSource> batch = new ArrayList<>();
        for (int i = 0; i < order.size(); i++) {
            batch.add(key(ownerId, mst).addValue("id", order.get(i)).addValue("ord", (i + 1) * 10));
        }
        if (batch.isEmpty()) return;
        db.jdbc().batchUpdate(db.sql("""
                UPDATE {app}.winv_jrnl_rule SET sort_ord = :ord
                 WHERE owner_id = :ownerId AND cmpn_mst = :mst AND rule_seq = :id
                """), batch.toArray(SqlParameterSource[]::new));
    }

    public int setRuleEnabled(String ownerId, String mst, long id, boolean enabled, String userId) {
        return db.jdbc().update(db.sql("""
                        UPDATE {app}.winv_jrnl_rule SET use_yn = :use, mod_id = :user, mod_dtm = :now
                         WHERE owner_id = :ownerId AND cmpn_mst = :mst AND rule_seq = :id
                        """),
                key(ownerId, mst).addValue("id", id).addValue("use", enabled ? "Y" : "N").addValue("user", userId)
                        .addValue("now", WeInvoiceTime.nowDtm()));
    }

    public int deleteRule(String ownerId, String mst, long id) {
        return db.jdbc().update(db.sql("""
                        DELETE FROM {app}.winv_jrnl_rule WHERE owner_id = :ownerId AND cmpn_mst = :mst AND rule_seq = :id
                        """), key(ownerId, mst).addValue("id", id));
    }

    // ------------------------------------------------------------------ helpers

    private static MapSqlParameterSource key(String ownerId, String mst) {
        return new MapSqlParameterSource("ownerId", ownerId).addValue("mst", mst);
    }

    /** {@code yyyyMMdd} → ISO {@code yyyy-MM-dd}; blank → null. */
    static String isoDay(String compact) {
        if (compact == null || compact.length() != 8) return null;
        return compact.substring(0, 4) + "-" + compact.substring(4, 6) + "-" + compact.substring(6, 8);
    }

    /** ISO {@code yyyy-MM-dd} → {@code yyyyMMdd}; blank → null. */
    static String compactDay(String iso) {
        if (iso == null || iso.isBlank()) return null;
        return iso.trim().substring(0, 10).replace("-", "");
    }

    private static String lower(String s) {
        return s == null ? null : s.toLowerCase();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private String write(Object v) {
        try {
            return mapper.writeValueAsString(v);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialise journal voucher", e);
        }
    }

    private <T> T read(String s, TypeReference<T> type, T fallback) {
        if (s == null || s.isBlank()) return fallback;
        try {
            return mapper.readValue(s, type);
        } catch (JsonProcessingException e) {
            return fallback;
        }
    }
}
