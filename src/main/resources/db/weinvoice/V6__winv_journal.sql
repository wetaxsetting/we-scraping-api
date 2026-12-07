-- ============================================================================
-- V6__winv_journal.sql — auto-journal rules and saved vouchers of each managed
-- MST (new tables)
--
-- TARGET DATABASE: the WeInvoice database (the PostgreSQL database the
-- we-scraping engine writes), reached by the backend through
-- WECMS_WEINVOICE_DB_URL. NOT the WeCMS database.
--
-- Execution: MANUAL (DBA), like V1–V5 — spring.flyway.enabled=false and
-- nothing applies DDL at startup. Run AFTER V5__winv_ledger_catalog.sql. The
-- schema name `weinvoice` is the default of WECMS_WEINVOICE_APP_SCHEMA; replace
-- it if an environment uses another name. Must be applied BEFORE the backend
-- that serves /companies/{mst}/journal* is deployed (without it those endpoints
-- answer WBE_DB; every other screen is unaffected — the chart of accounts only
-- counts rule references when this table exists).
--
-- UI Spec v1.2 §3.9 (Tự động hạch toán), §3.13–3.15. Design based on the PO
-- proposal tham_khao/WeInvoice_DB_De_xuat.sql (jrnl_rule, jrnl_vchr_mstr,
-- jrnl_vchr_detl), adapted: rows belong to (owner_id, cmpn_mst) like every other
-- WeInvoice table, and the voucher lines are one jsonb column — a voucher is
-- always written and read as a whole (re-propose rewrites every line), and a
-- stopped account must stay in a saved voucher (flagged by the backend), so
-- no FK to the chart.
--
-- No data is inserted. No existing table is changed.
--
-- Related record:
--   docs/features/addon-service/weinvoice/weinvoice-auto-journal-v1-2-2026-12-02.md
--
-- Privileges: when the backend and the engine use different roles (see
-- docs/sql/2026/grant-weinvoice-schema-access-2026-11-02.sql), after this file:
--   GRANT SELECT, INSERT, UPDATE, DELETE ON weinvoice.winv_jrnl_rule, weinvoice.winv_jrnl_vchr TO <app_role>;
--   GRANT USAGE ON SEQUENCE weinvoice.sq_winv_jrnl_rule_seq TO <app_role>;
-- The engine never reads or writes them. Skip on a single-role setup.
--
-- Rollback (DESTRUCTIVE / DATA-RISK CHANGE — DBA REVIEW REQUIRED once users
-- have saved vouchers or rules):
--   DROP TABLE weinvoice.winv_jrnl_vchr; DROP TABLE weinvoice.winv_jrnl_rule;
--   DROP SEQUENCE weinvoice.sq_winv_jrnl_rule_seq;
-- ============================================================================

-- 1. PRE-CHECK — expected: 0 rows (the tables do not exist yet)
-- SELECT table_name FROM information_schema.tables
--  WHERE table_schema = 'weinvoice' AND table_name IN ('winv_jrnl_rule', 'winv_jrnl_vchr');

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

-- 3. POST-CHECK — expected: 2 rows, and 1 row for the sequence
-- SELECT table_name FROM information_schema.tables
--  WHERE table_schema = 'weinvoice' AND table_name IN ('winv_jrnl_rule', 'winv_jrnl_vchr');
-- SELECT sequence_name FROM information_schema.sequences
--  WHERE sequence_schema = 'weinvoice' AND sequence_name = 'sq_winv_jrnl_rule_seq';
