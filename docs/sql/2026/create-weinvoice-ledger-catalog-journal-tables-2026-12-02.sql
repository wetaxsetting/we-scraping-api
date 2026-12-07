-- WeCMS Manual Database Change
-- Date: 2026-12-02
-- Related records:
--   docs/features/addon-service/weinvoice/weinvoice-ledger-catalog-v1-2-2026-12-02.md   (V5 — chart of accounts, catalogue)
--   docs/features/addon-service/weinvoice/weinvoice-auto-journal-v1-2-2026-12-02.md     (V6 — auto journal)
-- Type: DDL (new tables, sequences, indexes; no data, no change to existing tables)
-- Execution: MANUAL. Any client (psql, DBeaver, pgAdmin) — run the WHOLE file as one script:
--   psql -v ON_ERROR_STOP=1 -d <weinvoice database> -f create-weinvoice-ledger-catalog-journal-tables-2026-12-02.sql
-- Target: the WeInvoice database (the we-scraping engine database, the one WECMS_WEINVOICE_DB_URL points at),
--         schema `weinvoice`. NOT the WeCMS database.
-- Target environments: LOCAL, SIT (.13) — every environment where WeInvoice is enabled.
-- Executor: DBA TEAM (or DEV TEAM on LOCAL)
-- Run as: the role that owns schema `weinvoice` (the one that ran V1–V4), so the new tables have the same owner.
-- Transaction requirement: one transaction (BEGIN ... COMMIT in section 2). Any error, or a failed check
--   inside section 2, rolls everything back — nothing is half-created.
-- Re-run: safe (CREATE ... IF NOT EXISTS); the check in section 2 still verifies every table.
-- Rollback: section 4 — DESTRUCTIVE / DATA-RISK CHANGE — DBA REVIEW REQUIRED once users have entered data.
--
-- Content: sections 2a / 2b are exact copies of the schema-of-record files
--   src/main/resources/db/weinvoice/V5__winv_ledger_catalog.sql
--   src/main/resources/db/weinvoice/V6__winv_journal.sql
-- (comments of the file headers removed), so the DBA can run one file outside the repository, in one
-- transaction, with checks. Order: V5 before V6. Prerequisite: V1–V4 already applied.
--
-- After this script: deploy / restart nothing — the backend already on SIT starts using the tables at once
-- (screens Hệ thống tài khoản, VTHH, Nhóm VTHH, Đơn vị tính, Tự động hạch toán). Standard data (233 TT99
-- accounts, 45 units, 5 item groups, 10 posting defaults) is copied by the backend the first time each MST
-- opens the screen — not by this script.

-- ===========================================================================
-- 1. PRE-CHECK  (read only)
-- ===========================================================================
-- 1.1 Expected: weinvoice_schema_owner = the role you are logged in as (or a role it belongs to),
--     v1_applied = t.
SELECT current_database()                                                         AS database,
       current_user                                                               AS run_as,
       (SELECT nspowner::regrole::text FROM pg_namespace WHERE nspname = 'weinvoice') AS weinvoice_schema_owner,
       to_regclass('weinvoice.winv_cmpn_infm') IS NOT NULL                        AS v1_applied;

-- 1.2 Expected on a first run: 0 rows (none of the new tables / sequences exist yet).
SELECT 'table' AS kind, table_name AS name
  FROM information_schema.tables
 WHERE table_schema = 'weinvoice' AND table_name IN ('winv_ctlg_init', 'winv_acnt_subj', 'winv_acnt_dflt', 'winv_item_grp', 'winv_unit', 'winv_item', 'winv_item_conv', 'winv_item_his', 'winv_jrnl_rule', 'winv_jrnl_vchr')
UNION ALL
SELECT 'sequence', sequence_name
  FROM information_schema.sequences
 WHERE sequence_schema = 'weinvoice' AND sequence_name IN ('sq_winv_unit_seq', 'sq_winv_item_seq', 'sq_winv_item_his_seq', 'sq_winv_jrnl_rule_seq');

-- ===========================================================================
-- 2. CHANGE  (one transaction)
-- ===========================================================================
BEGIN;

-- Guard: stop (and roll back) when V1 was not applied to this database.
DO $guard$
BEGIN
	IF to_regclass('weinvoice.winv_cmpn_infm') IS NULL THEN
		RAISE EXCEPTION 'weinvoice.winv_cmpn_infm not found: wrong database, or V1__winv_schema.sql not applied';
	END IF;
END
$guard$;

-- ---------------------------------------------------------------------------
-- 2a. V5__winv_ledger_catalog.sql — chart of accounts, posting defaults, item catalogue
-- ---------------------------------------------------------------------------
-- ---------------------------------------------------------------------------
-- WINV_CTLG_INIT — which standard data has been copied into an MST
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS weinvoice.winv_ctlg_init (
	owner_id  varchar(100) NOT NULL,
	cmpn_mst  varchar(14)  NOT NULL,
	ctlg_cd   varchar(10)  NOT NULL,
	init_dtm  varchar(14)  NOT NULL,
	CONSTRAINT winv_ctlg_init_pk  PRIMARY KEY (owner_id, cmpn_mst, ctlg_cd),
	CONSTRAINT winv_ctlg_init_ck1 CHECK (ctlg_cd IN ('ACNT', 'ITEM'))
);

COMMENT ON TABLE  weinvoice.winv_ctlg_init IS 'Standard data copied into an MST: ACNT = TT99 chart + posting defaults, ITEM = 5 item groups + 45 units. Present = never copy again (the user owns the rows from then on).';
COMMENT ON COLUMN weinvoice.winv_ctlg_init.owner_id IS 'WeCMS USER_ID (same owner as winv_cmpn_infm).';
COMMENT ON COLUMN weinvoice.winv_ctlg_init.init_dtm IS 'When the copy (or the last "restore standard chart") ran, yyyyMMddHHmmss UTC.';

-- ---------------------------------------------------------------------------
-- WINV_ACNT_SUBJ — chart of accounts of an MST (§3.16)
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS weinvoice.winv_acnt_subj (
	owner_id      varchar(100)  NOT NULL,
	cmpn_mst      varchar(14)   NOT NULL,
	acnt_cd       varchar(10)   NOT NULL,
	acnt_nm       varchar(300)  NOT NULL,
	acnt_enm      varchar(300)  NULL,
	acnt_knm      varchar(300)  NULL,
	upr_acnt_cd   varchar(10)   NULL,
	bal_type_cd   bpchar(1)     NOT NULL,
	acnt_desc     varchar(1000) NULL,
	fcy_yn        bpchar(1)     NOT NULL DEFAULT 'N',
	trac_objt_cd  varchar(4)    NULL,
	trac_bank_yn  bpchar(1)     NOT NULL DEFAULT 'N',
	std_yn        bpchar(1)     NOT NULL DEFAULT 'N',
	use_yn        bpchar(1)     NOT NULL DEFAULT 'Y',
	reg_id        varchar(100)  NOT NULL,
	reg_dtm       varchar(14)   NOT NULL,
	mod_id        varchar(100)  NULL,
	mod_dtm       varchar(14)   NULL,
	CONSTRAINT winv_acnt_subj_pk  PRIMARY KEY (owner_id, cmpn_mst, acnt_cd),
	CONSTRAINT winv_acnt_subj_ck1 CHECK (acnt_cd ~ '^[0-9]{3,10}$'),
	CONSTRAINT winv_acnt_subj_ck2 CHECK (upr_acnt_cd IS NULL
		OR (acnt_cd LIKE upr_acnt_cd || '%' AND length(acnt_cd) > length(upr_acnt_cd))),
	CONSTRAINT winv_acnt_subj_ck3 CHECK (bal_type_cd IN ('D', 'C', 'B', 'N')),
	CONSTRAINT winv_acnt_subj_ck4 CHECK (trac_objt_cd IS NULL OR trac_objt_cd IN ('CUST', 'SUPP', 'EMPL', 'ALL')),
	CONSTRAINT winv_acnt_subj_ck5 CHECK (fcy_yn IN ('Y', 'N') AND trac_bank_yn IN ('Y', 'N') AND std_yn IN ('Y', 'N') AND use_yn IN ('Y', 'N'))
);

CREATE INDEX IF NOT EXISTS winv_acnt_subj_ix01
	ON weinvoice.winv_acnt_subj (owner_id, cmpn_mst, upr_acnt_cd);

COMMENT ON TABLE  weinvoice.winv_acnt_subj IS 'Chart of accounts of one MST (UI Spec v1.2 §3.16). Seeded from the 233 TT99 accounts on first open; the user adds, edits, stops and deletes rows. Only active leaf accounts (no child) can be posted to.';
COMMENT ON COLUMN weinvoice.winv_acnt_subj.acnt_cd IS 'Account number, 3–10 digits, unique per MST.';
COMMENT ON COLUMN weinvoice.winv_acnt_subj.upr_acnt_cd IS 'Parent (summary) account; a child number starts with its parent number. NULL = level 1.';
COMMENT ON COLUMN weinvoice.winv_acnt_subj.bal_type_cd IS 'D = Dư Nợ · C = Dư Có · B = Lưỡng tính · N = Không có số dư.';
COMMENT ON COLUMN weinvoice.winv_acnt_subj.trac_objt_cd IS 'Detail tracking by object: CUST customer · SUPP supplier · EMPL employee · ALL; NULL = none.';
COMMENT ON COLUMN weinvoice.winv_acnt_subj.std_yn IS 'Y = copied from the standard chart, N = created by the user.';
COMMENT ON COLUMN weinvoice.winv_acnt_subj.use_yn IS 'N = stopped (Ngừng sử dụng); stopping a parent stops its children.';

-- ---------------------------------------------------------------------------
-- WINV_ACNT_DFLT — posting defaults of an MST (auto journal, §3.9)
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS weinvoice.winv_acnt_dflt (
	owner_id  varchar(100) NOT NULL,
	cmpn_mst  varchar(14)  NOT NULL,
	dflt_key  varchar(20)  NOT NULL,
	acnt_cd   varchar(10)  NOT NULL,
	reg_id    varchar(100) NOT NULL,
	reg_dtm   varchar(14)  NOT NULL,
	mod_id    varchar(100) NULL,
	mod_dtm   varchar(14)  NULL,
	CONSTRAINT winv_acnt_dflt_pk  PRIMARY KEY (owner_id, cmpn_mst, dflt_key),
	CONSTRAINT winv_acnt_dflt_ck1 CHECK (dflt_key IN ('SERVICE', 'GOODS', 'VAT_IN', 'PAYABLE', 'RECEIVABLE', 'REVENUE', 'REVENUE_SVC', 'SALES_DISC', 'VAT_OUT', 'FEE_OUT'))
);

COMMENT ON TABLE  weinvoice.winv_acnt_dflt IS 'Posting defaults of one MST (Tài khoản ngầm định). Standard: SERVICE 6427 · GOODS 156 · VAT_IN 1331 · PAYABLE 3311 · RECEIVABLE 1311 · REVENUE 5111 · REVENUE_SVC 5113 · SALES_DISC 5211 · VAT_OUT 33311 · FEE_OUT 3388. Must be active leaf accounts of winv_acnt_subj (checked by the backend).';

-- ---------------------------------------------------------------------------
-- WINV_ITEM_GRP — item groups (§3.17)
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS weinvoice.winv_item_grp (
	owner_id   varchar(100) NOT NULL,
	cmpn_mst   varchar(14)  NOT NULL,
	grp_cd     varchar(20)  NOT NULL,
	grp_nm     varchar(200) NOT NULL,
	code_prfx  varchar(10)  NOT NULL,
	std_yn     bpchar(1)    NOT NULL DEFAULT 'N',
	use_yn     bpchar(1)    NOT NULL DEFAULT 'Y',
	reg_id     varchar(100) NOT NULL,
	reg_dtm    varchar(14)  NOT NULL,
	mod_id     varchar(100) NULL,
	mod_dtm    varchar(14)  NULL,
	CONSTRAINT winv_item_grp_pk  PRIMARY KEY (owner_id, cmpn_mst, grp_cd),
	CONSTRAINT winv_item_grp_ck1 CHECK (std_yn IN ('Y', 'N') AND use_yn IN ('Y', 'N'))
);

CREATE UNIQUE INDEX IF NOT EXISTS winv_item_grp_uk01
	ON weinvoice.winv_item_grp (owner_id, cmpn_mst, upper(code_prfx));

COMMENT ON TABLE  weinvoice.winv_item_grp IS 'Item groups of one MST. Standard: CCDC · DV · HH · NVL · TP. Every item belongs to one group; its code prefix seeds new item codes (HH00001).';

-- ---------------------------------------------------------------------------
-- WINV_UNIT — units of measure (§3.17)
-- ---------------------------------------------------------------------------
CREATE SEQUENCE IF NOT EXISTS weinvoice.sq_winv_unit_seq
	INCREMENT BY 1 MINVALUE 1 MAXVALUE 9223372036854775807 START 1 CACHE 1 NO CYCLE;

CREATE TABLE IF NOT EXISTS weinvoice.winv_unit (
	unit_seq   numeric(18)  NOT NULL,
	owner_id   varchar(100) NOT NULL,
	cmpn_mst   varchar(14)  NOT NULL,
	unit_nm    varchar(50)  NOT NULL,
	unit_desc  varchar(200) NULL,
	alias_txt  varchar(500) NULL,
	use_yn     bpchar(1)    NOT NULL DEFAULT 'Y',
	reg_id     varchar(100) NOT NULL,
	reg_dtm    varchar(14)  NOT NULL,
	mod_id     varchar(100) NULL,
	mod_dtm    varchar(14)  NULL,
	CONSTRAINT winv_unit_pk  PRIMARY KEY (unit_seq),
	CONSTRAINT winv_unit_ck1 CHECK (use_yn IN ('Y', 'N'))
);

CREATE UNIQUE INDEX IF NOT EXISTS winv_unit_uk01
	ON weinvoice.winv_unit (owner_id, cmpn_mst, lower(btrim(unit_nm)));

COMMENT ON TABLE  weinvoice.winv_unit IS 'Units of measure of one MST (45 standard units on first open).';
COMMENT ON COLUMN weinvoice.winv_unit.alias_txt IS 'Other spellings seen on invoices, separated by ";" (Pcs; EA). Unique across the MST''s units (checked by the backend).';

-- ---------------------------------------------------------------------------
-- WINV_ITEM / WINV_ITEM_CONV / WINV_ITEM_HIS — items (VTHH) (§3.17)
-- ---------------------------------------------------------------------------
CREATE SEQUENCE IF NOT EXISTS weinvoice.sq_winv_item_seq
	INCREMENT BY 1 MINVALUE 1 MAXVALUE 9223372036854775807 START 1 CACHE 1 NO CYCLE;

CREATE TABLE IF NOT EXISTS weinvoice.winv_item (
	item_seq       numeric(18)   NOT NULL,
	owner_id       varchar(100)  NOT NULL,
	cmpn_mst       varchar(14)   NOT NULL,
	item_cd        varchar(25)   NOT NULL,
	item_nm        varchar(255)  NOT NULL,
	item_type_cd   varchar(10)   NOT NULL,
	grp_cd         varchar(20)   NULL,
	unit_seq       numeric(18)   NULL,
	vat_rt_cd      varchar(5)    NULL,
	tax_rdc_cd     varchar(10)   NOT NULL DEFAULT 'UNKNOWN',
	inv_acnt_cd    varchar(10)   NULL,
	exp_acnt_cd    varchar(10)   NULL,
	rev_acnt_cd    varchar(10)   NULL,
	disc_acnt_cd   varchar(10)   NULL,
	allow_acnt_cd  varchar(10)   NULL,
	rtn_acnt_cd    varchar(10)   NULL,
	acnt_edit_txt  varchar(100)  NULL,
	buy_desc       varchar(500)  NULL,
	sell_desc      varchar(500)  NULL,
	item_desc      varchar(1000) NULL,
	sct_grp_cd     varchar(20)   NULL,
	use_yn         bpchar(1)     NOT NULL DEFAULT 'Y',
	reg_id         varchar(100)  NOT NULL,
	reg_dtm        varchar(14)   NOT NULL,
	mod_id         varchar(100)  NULL,
	mod_dtm        varchar(14)   NULL,
	CONSTRAINT winv_item_pk  PRIMARY KEY (item_seq),
	CONSTRAINT winv_item_ck1 CHECK (item_type_cd IN ('GOODS', 'SERVICE', 'MATERIAL', 'PRODUCT', 'TOOL')),
	CONSTRAINT winv_item_ck2 CHECK (tax_rdc_cd IN ('UNKNOWN', 'YES', 'NO')),
	CONSTRAINT winv_item_ck3 CHECK (vat_rt_cd IS NULL OR vat_rt_cd IN ('0', '5', '8', '10', 'KCT', 'KKKNT')),
	CONSTRAINT winv_item_ck4 CHECK (item_cd !~ '\s'),
	CONSTRAINT winv_item_ck5 CHECK (use_yn IN ('Y', 'N')),
	CONSTRAINT winv_item_fk01 FOREIGN KEY (unit_seq) REFERENCES weinvoice.winv_unit (unit_seq)
);

CREATE UNIQUE INDEX IF NOT EXISTS winv_item_uk01
	ON weinvoice.winv_item (owner_id, cmpn_mst, lower(item_cd));
CREATE INDEX IF NOT EXISTS winv_item_ix01
	ON weinvoice.winv_item (owner_id, cmpn_mst, grp_cd);

COMMENT ON TABLE  weinvoice.winv_item IS 'Items (Vật tư, hàng hoá, dịch vụ) of one MST. Catalogue only: not linked to invoice lines yet, no stock.';
COMMENT ON COLUMN weinvoice.winv_item.item_type_cd IS 'GOODS Hàng hoá · SERVICE Dịch vụ · MATERIAL Nguyên vật liệu · PRODUCT Thành phẩm · TOOL Công cụ dụng cụ.';
COMMENT ON COLUMN weinvoice.winv_item.vat_rt_cd IS '0 / 5 / 8 / 10 / KCT / KKKNT; NULL = not set.';
COMMENT ON COLUMN weinvoice.winv_item.tax_rdc_cd IS 'VAT reduction by regulation: UNKNOWN / YES / NO.';
COMMENT ON COLUMN weinvoice.winv_item.acnt_edit_txt IS 'Account fields the user set by hand, comma separated (INV,EXP,REV,DISC,ALLOW,RTN): kept when the item type changes.';

CREATE TABLE IF NOT EXISTS weinvoice.winv_item_conv (
	item_seq   numeric(18)   NOT NULL,
	unit_seq   numeric(18)   NOT NULL,
	conv_rate  numeric(20,6) NOT NULL,
	conv_op_cd varchar(3)    NOT NULL DEFAULT 'MUL',
	conv_desc  varchar(200)  NULL,
	sort_ord   integer       NOT NULL DEFAULT 0,
	CONSTRAINT winv_item_conv_pk   PRIMARY KEY (item_seq, unit_seq),
	CONSTRAINT winv_item_conv_ck1  CHECK (conv_rate > 0),
	CONSTRAINT winv_item_conv_ck2  CHECK (conv_op_cd IN ('MUL', 'DIV')),
	CONSTRAINT winv_item_conv_fk01 FOREIGN KEY (item_seq) REFERENCES weinvoice.winv_item (item_seq) ON DELETE CASCADE,
	CONSTRAINT winv_item_conv_fk02 FOREIGN KEY (unit_seq) REFERENCES weinvoice.winv_unit (unit_seq)
);

COMMENT ON TABLE  weinvoice.winv_item_conv IS 'Unit conversions of an item. MUL: 1 conversion unit = rate × main unit; DIV: 1 main unit = rate × conversion unit.';

CREATE SEQUENCE IF NOT EXISTS weinvoice.sq_winv_item_his_seq
	INCREMENT BY 1 MINVALUE 1 MAXVALUE 9223372036854775807 START 1 CACHE 1 NO CYCLE;

CREATE TABLE IF NOT EXISTS weinvoice.winv_item_his (
	his_seq   numeric(18)  NOT NULL,
	item_seq  numeric(18)  NOT NULL,
	chg_dtm   varchar(14)  NOT NULL,
	chg_id    varchar(100) NOT NULL,
	chg_desc  varchar(500) NOT NULL,
	CONSTRAINT winv_item_his_pk   PRIMARY KEY (his_seq),
	CONSTRAINT winv_item_his_fk01 FOREIGN KEY (item_seq) REFERENCES weinvoice.winv_item (item_seq) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS winv_item_his_ix01
	ON weinvoice.winv_item_his (item_seq, his_seq);

COMMENT ON TABLE  weinvoice.winv_item_his IS 'Change log of an item: create / import / bulk / the fields changed by an edit.';

-- ---------------------------------------------------------------------------
-- 2b. V6__winv_journal.sql — auto-journal rules and saved vouchers
-- ---------------------------------------------------------------------------
-- ---------------------------------------------------------------------------
-- WINV_JRNL_RULE — posting rules per item line (§3.9c)
-- ---------------------------------------------------------------------------
CREATE SEQUENCE IF NOT EXISTS weinvoice.sq_winv_jrnl_rule_seq
	INCREMENT BY 1 MINVALUE 1 MAXVALUE 9223372036854775807 START 1 CACHE 1 NO CYCLE;

CREATE TABLE IF NOT EXISTS weinvoice.winv_jrnl_rule (
	rule_seq      numeric(18)  NOT NULL,
	owner_id      varchar(100) NOT NULL,
	cmpn_mst      varchar(14)  NOT NULL,
	dir_cd        varchar(10)  NOT NULL,
	ptnr_mst      varchar(14)  NULL,
	ptnr_nm       varchar(400) NULL,
	kwd_txt       varchar(500) NULL,
	mtch_cd       varchar(10)  NOT NULL DEFAULT 'CONTAINS',
	line_knd_cd   varchar(10)  NULL,
	vat_rt_cd     varchar(10)  NULL,
	main_acnt_cd  varchar(10)  NOT NULL,
	cntr_acnt_cd  varchar(10)  NULL,
	vat_acnt_cd   varchar(10)  NULL,
	use_yn        bpchar(1)    NOT NULL DEFAULT 'Y',
	src_cd        varchar(10)  NOT NULL DEFAULT 'MANUAL',
	sort_ord      integer      NOT NULL DEFAULT 0,
	reg_id        varchar(100) NOT NULL,
	reg_dtm       varchar(14)  NOT NULL,
	mod_id        varchar(100) NULL,
	mod_dtm       varchar(14)  NULL,
	CONSTRAINT winv_jrnl_rule_pk  PRIMARY KEY (rule_seq),
	CONSTRAINT winv_jrnl_rule_ck1 CHECK (dir_cd IN ('PURCHASE', 'SALES')),
	CONSTRAINT winv_jrnl_rule_ck2 CHECK (mtch_cd IN ('CONTAINS', 'STARTS', 'EQUALS')),
	CONSTRAINT winv_jrnl_rule_ck3 CHECK (line_knd_cd IS NULL OR line_knd_cd IN ('GOODS', 'SERVICE', 'DISCOUNT')),
	CONSTRAINT winv_jrnl_rule_ck4 CHECK (use_yn IN ('Y', 'N')),
	CONSTRAINT winv_jrnl_rule_ck5 CHECK (src_cd IN ('MANUAL', 'LEARNED'))
);

CREATE INDEX IF NOT EXISTS winv_jrnl_rule_ix01
	ON weinvoice.winv_jrnl_rule (owner_id, cmpn_mst, sort_ord);

COMMENT ON TABLE  weinvoice.winv_jrnl_rule IS 'Auto-journal rules of one MST. The first enabled rule (sort_ord) whose conditions all match an item line gives its accounts.';
COMMENT ON COLUMN weinvoice.winv_jrnl_rule.kwd_txt IS 'Item name keywords separated by ";" (any one matches; accent / case insensitive; also tried on the seller item code). NULL = any name.';
COMMENT ON COLUMN weinvoice.winv_jrnl_rule.line_knd_cd IS 'GOODS / SERVICE / DISCOUNT; NULL = any line except trade discounts.';
COMMENT ON COLUMN weinvoice.winv_jrnl_rule.vat_rt_cd IS '0% / 5% / 8% / 10% / KCT / KKKNT / other percent; NULL = any rate.';
COMMENT ON COLUMN weinvoice.winv_jrnl_rule.main_acnt_cd IS 'Purchase: debit (cost / goods / asset). Sales: credit (revenue).';
COMMENT ON COLUMN weinvoice.winv_jrnl_rule.cntr_acnt_cd IS 'Purchase: credit (331 / 111 / 112). Sales: debit (131 / 111 / 112). NULL = posting default.';
COMMENT ON COLUMN weinvoice.winv_jrnl_rule.vat_acnt_cd IS 'VAT account (e.g. 1332 for fixed assets). NULL = posting default.';
COMMENT ON COLUMN weinvoice.winv_jrnl_rule.src_cd IS 'MANUAL = created on the rules panel · LEARNED = "save as rule" after a hand edit.';

-- ---------------------------------------------------------------------------
-- WINV_JRNL_VCHR — one saved voucher per invoice (§3.9a)
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS weinvoice.winv_jrnl_vchr (
	owner_id     varchar(100)  NOT NULL,
	cmpn_mst     varchar(14)   NOT NULL,
	inv_id       numeric(18)   NOT NULL,
	dir_cd       varchar(10)   NOT NULL,
	vchr_no      varchar(20)   NOT NULL,
	stat_cd      varchar(10)   NOT NULL DEFAULT 'DRAFT',
	line_data    jsonb         NOT NULL,
	edit_data    jsonb         NULL,
	cls_data     jsonb         NULL,
	crcy_cd      varchar(3)    NOT NULL DEFAULT 'VND',
	fx_rt        numeric(20,6) NULL,
	fx_edit_yn   bpchar(1)     NOT NULL DEFAULT 'N',
	vat_src_cd   varchar(5)    NOT NULL DEFAULT 'XML',
	exp_dtm      varchar(14)   NULL,
	exp_fmt_cd   varchar(10)   NULL,
	reg_id       varchar(100)  NOT NULL,
	reg_dtm      varchar(14)   NOT NULL,
	mod_id       varchar(100)  NULL,
	mod_dtm      varchar(14)   NULL,
	CONSTRAINT winv_jrnl_vchr_pk  PRIMARY KEY (owner_id, cmpn_mst, inv_id),
	CONSTRAINT winv_jrnl_vchr_ck1 CHECK (dir_cd IN ('PURCHASE', 'SALES')),
	CONSTRAINT winv_jrnl_vchr_ck2 CHECK (stat_cd IN ('DRAFT', 'APPROVED', 'EXPORTED')),
	CONSTRAINT winv_jrnl_vchr_ck3 CHECK (fx_edit_yn IN ('Y', 'N')),
	CONSTRAINT winv_jrnl_vchr_ck4 CHECK (vat_src_cd IN ('XML', 'CALC')),
	CONSTRAINT winv_jrnl_vchr_ck5 CHECK (jsonb_typeof(line_data) = 'array')
);

COMMENT ON TABLE  weinvoice.winv_jrnl_vchr IS 'Saved auto-journal voucher of one engine invoice (invoices.id) for one MST: Nháp (DRAFT) → Đã duyệt (APPROVED) → Đã xuất (EXPORTED).';
COMMENT ON COLUMN weinvoice.winv_jrnl_vchr.inv_id IS 'Engine invoices.id (read only for the backend; no FK across owners).';
COMMENT ON COLUMN weinvoice.winv_jrnl_vchr.vchr_no IS 'MV/BR + template + symbol + "-" + number without leading zeros; kept once exported.';
COMMENT ON COLUMN weinvoice.winv_jrnl_vchr.line_data IS 'Double-entry lines (item / vat / fee / main), each {id, debit, credit, amount, fcy, …}.';
COMMENT ON COLUMN weinvoice.winv_jrnl_vchr.edit_data IS 'Sides typed by hand per line id ({"i1": ["debit"]}) — kept when re-proposing.';
COMMENT ON COLUMN weinvoice.winv_jrnl_vchr.cls_data IS 'Line class chosen by hand per line id ({"i2": "service"}).';
COMMENT ON COLUMN weinvoice.winv_jrnl_vchr.fx_rt IS 'Exchange rate used (NULL = missing for a foreign-currency invoice → not exported). fx_edit_yn = typed by the user, kept on reprocess.';
COMMENT ON COLUMN weinvoice.winv_jrnl_vchr.exp_fmt_cd IS 'Format of the last export: GENERAL / MISA / FAST.';

-- ---------------------------------------------------------------------------
-- 2c. In-transaction check: every table exists with the expected number of columns (a table that already
--     existed with another shape is caught here) and every sequence exists. Fails → whole script rolls back.
-- ---------------------------------------------------------------------------
DO $check$
DECLARE
	bad text;
BEGIN
	SELECT string_agg(e.tbl || ' (expected ' || e.cols || ' columns, found ' || coalesce(a.cols, 0) || ')', '; ')
	  INTO bad
	  FROM (VALUES
		('winv_ctlg_init', 4),
		('winv_acnt_subj', 18),
		('winv_acnt_dflt', 8),
		('winv_item_grp', 11),
		('winv_unit', 11),
		('winv_item', 26),
		('winv_item_conv', 6),
		('winv_item_his', 5),
		('winv_jrnl_rule', 20),
		('winv_jrnl_vchr', 19)
	       ) AS e(tbl, cols)
	  LEFT JOIN (SELECT table_name AS tbl, count(*)::int AS cols
	               FROM information_schema.columns
	              WHERE table_schema = 'weinvoice'
	              GROUP BY table_name) a USING (tbl)
	 WHERE coalesce(a.cols, 0) <> e.cols;
	IF bad IS NOT NULL THEN
		RAISE EXCEPTION 'V5/V6 check failed: %', bad;
	END IF;

	SELECT string_agg(s, ', ') INTO bad
	  FROM unnest(ARRAY['sq_winv_unit_seq', 'sq_winv_item_seq', 'sq_winv_item_his_seq', 'sq_winv_jrnl_rule_seq']) AS s
	 WHERE to_regclass('weinvoice.' || s) IS NULL;
	IF bad IS NOT NULL THEN
		RAISE EXCEPTION 'V5/V6 check failed: missing sequence(s) %', bad;
	END IF;
END
$check$;

COMMIT;

-- ===========================================================================
-- 3. POST-CHECK  (read only)
-- ===========================================================================
-- 3.1 Expected: 10 rows, columns_found = columns_expected on every row, owner = weinvoice_schema_owner of 1.1.
SELECT e.tbl AS table_name, e.cols AS columns_expected, count(c.column_name) AS columns_found,
       (SELECT tableowner FROM pg_tables WHERE schemaname = 'weinvoice' AND tablename = e.tbl) AS owner
  FROM (VALUES
		('winv_ctlg_init', 4),
		('winv_acnt_subj', 18),
		('winv_acnt_dflt', 8),
		('winv_item_grp', 11),
		('winv_unit', 11),
		('winv_item', 26),
		('winv_item_conv', 6),
		('winv_item_his', 5),
		('winv_jrnl_rule', 20),
		('winv_jrnl_vchr', 19)
       ) AS e(tbl, cols)
  LEFT JOIN information_schema.columns c ON c.table_schema = 'weinvoice' AND c.table_name = e.tbl
 GROUP BY e.tbl, e.cols
 ORDER BY e.tbl;

-- 3.2 Expected: 4 rows.
SELECT sequence_name FROM information_schema.sequences
 WHERE sequence_schema = 'weinvoice' AND sequence_name IN ('sq_winv_unit_seq', 'sq_winv_item_seq', 'sq_winv_item_his_seq', 'sq_winv_jrnl_rule_seq')
 ORDER BY sequence_name;

-- 3.3 Expected: 0 rows in every new table (this script inserts no data).
SELECT (SELECT count(*) FROM weinvoice.winv_acnt_subj) AS accounts,
       (SELECT count(*) FROM weinvoice.winv_item)      AS items,
       (SELECT count(*) FROM weinvoice.winv_jrnl_vchr) AS vouchers;

-- 3.4 ONLY when the backend logs in with a role other than the owner (two-role setup, see
--     docs/sql/2026/grant-weinvoice-schema-access-2026-11-02.sql). Replace <app_role> and run;
--     skip on a single-role setup. The engine never reads or writes these tables.
-- GRANT SELECT, INSERT, UPDATE, DELETE ON
--       weinvoice.winv_ctlg_init, weinvoice.winv_acnt_subj, weinvoice.winv_acnt_dflt, weinvoice.winv_item_grp,
--       weinvoice.winv_unit, weinvoice.winv_item, weinvoice.winv_item_conv, weinvoice.winv_item_his,
--       weinvoice.winv_jrnl_rule, weinvoice.winv_jrnl_vchr TO <app_role>;
-- GRANT USAGE, SELECT ON SEQUENCE
--       weinvoice.sq_winv_unit_seq, weinvoice.sq_winv_item_seq, weinvoice.sq_winv_item_his_seq,
--       weinvoice.sq_winv_jrnl_rule_seq TO <app_role>;
-- Check (expected t, t):
-- SELECT has_table_privilege('<app_role>', 'weinvoice.winv_jrnl_vchr', 'INSERT'),
--        has_sequence_privilege('<app_role>', 'weinvoice.sq_winv_item_seq', 'USAGE');

-- ===========================================================================
-- 4. ROLLBACK / RECOVERY NOTES
-- ===========================================================================
-- DESTRUCTIVE / DATA-RISK CHANGE — DBA REVIEW REQUIRED.
-- Safe only while the tables are empty (3.3 returns 0) — e.g. right after a wrong run. Once users have saved
-- a chart, items, rules or vouchers, dropping loses that data: take a dump of the 10 tables first.
-- Drop V6 before V5 (winv_item_conv / winv_item_his reference winv_item and winv_unit).
-- BEGIN;
-- DROP TABLE IF EXISTS weinvoice.winv_jrnl_vchr, weinvoice.winv_jrnl_rule;
-- DROP SEQUENCE IF EXISTS weinvoice.sq_winv_jrnl_rule_seq;
-- DROP TABLE IF EXISTS weinvoice.winv_item_his, weinvoice.winv_item_conv, weinvoice.winv_item, weinvoice.winv_unit,
--                      weinvoice.winv_item_grp, weinvoice.winv_acnt_dflt, weinvoice.winv_acnt_subj, weinvoice.winv_ctlg_init;
-- DROP SEQUENCE IF EXISTS weinvoice.sq_winv_item_his_seq, weinvoice.sq_winv_item_seq, weinvoice.sq_winv_unit_seq;
-- COMMIT;
