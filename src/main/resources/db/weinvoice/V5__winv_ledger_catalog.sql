-- ============================================================================
-- V5__winv_ledger_catalog.sql — chart of accounts, posting defaults and the
-- item catalogue (items, item groups, units) of each managed MST (new tables)
--
-- TARGET DATABASE: the WeInvoice database (the PostgreSQL database the
-- we-scraping engine writes), reached by the backend through
-- WECMS_WEINVOICE_DB_URL. NOT the WeCMS database.
--
-- Execution: MANUAL (DBA), like V1–V4 — spring.flyway.enabled=false and
-- nothing applies DDL at startup. Run AFTER V1__winv_schema.sql. The schema
-- name `weinvoice` is the default of WECMS_WEINVOICE_APP_SCHEMA; replace it if
-- an environment uses another name. Must be applied BEFORE the backend that
-- serves /companies/{mst}/accounts, /item-groups, /units, /items is deployed
-- (without it those endpoints answer WBE_DB; every other screen is unaffected).
--
-- UI Spec v1.2 §3.16 (Hệ thống tài khoản) and §3.17 (VTHH · Nhóm VTHH · Đơn vị
-- tính). Design based on the PO proposal tham_khao/WeInvoice_DB_De_xuat.sql,
-- adapted to this schema: rows belong to (owner_id, cmpn_mst) like every other
-- WeInvoice table (one account manages its own MSTs; BIZ_KEY is not used), and
-- surrogate keys come from sequences like winv_tag_infm.
--
-- Standard data (233 TT99 accounts, 10 posting defaults, 5 item groups,
-- 45 units) is NOT inserted here: the backend copies it into an MST the first
-- time that MST's chart / catalogue is opened and records that in
-- winv_ctlg_init, so a user who later deletes a standard unit does not get it
-- back.
--
-- Related record:
--   docs/features/addon-service/weinvoice/weinvoice-ledger-catalog-v1-2-2026-12-02.md
--
-- Privileges: when the backend and the engine use different roles (see
-- docs/sql/2026/grant-weinvoice-schema-access-2026-11-02.sql), after this file:
--   GRANT SELECT, INSERT, UPDATE, DELETE ON weinvoice.winv_ctlg_init, weinvoice.winv_acnt_subj,
--         weinvoice.winv_acnt_dflt, weinvoice.winv_item_grp, weinvoice.winv_unit, weinvoice.winv_item,
--         weinvoice.winv_item_conv, weinvoice.winv_item_his TO <app_role>;
--   GRANT USAGE ON SEQUENCE weinvoice.sq_winv_unit_seq, weinvoice.sq_winv_item_seq,
--         weinvoice.sq_winv_item_his_seq TO <app_role>;
-- The engine never reads or writes them. Skip on a single-role setup.
-- ============================================================================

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
