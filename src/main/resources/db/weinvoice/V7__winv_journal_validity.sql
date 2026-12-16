-- ============================================================================
-- V7__winv_journal_validity.sql — validity periods of posting rules and
-- versions of the posting defaults (UI Spec v1.4 §3.25, F4–F8, D4)
--
-- TARGET DATABASE: the WeInvoice database (WECMS_WEINVOICE_DB_URL), schema
-- `weinvoice` (default of WECMS_WEINVOICE_APP_SCHEMA). NOT the WeCMS database.
--
-- Execution: MANUAL (DBA), like V1–V6 — spring.flyway.enabled=false. Run AFTER
-- V6__winv_journal.sql. Must be applied BEFORE the backend that reads
-- eff_from_dt / eff_to_dt is deployed (that backend answers WBE_DB on the
-- auto-journal, chart-of-accounts and posting-default screens without it).
--
-- Changes existing tables (no data is removed):
--   winv_jrnl_rule  + eff_from_dt, eff_to_dt (NULL = unbounded → existing rules
--                     stay valid for all time, proposals unchanged)
--   winv_acnt_dflt  + eff_from_dt ('00000000' = from the beginning, the value
--                     every existing row gets), eff_to_dt (NULL = unbounded);
--                     primary key (owner_id, cmpn_mst, dflt_key) becomes
--                     (owner_id, cmpn_mst, eff_from_dt, dflt_key) — the current
--                     defaults of each MST become its one standard version.
--
-- Related record:
--   docs/features/addon-service/weinvoice/weinvoice-posting-rule-validity-2026-12-16.md
--
-- Rollback (DATA-RISK once users made versions — only the version starting
-- '00000000' can be kept):
--   DELETE FROM weinvoice.winv_acnt_dflt WHERE eff_from_dt <> '00000000';
--   ALTER TABLE weinvoice.winv_acnt_dflt DROP CONSTRAINT winv_acnt_dflt_pk;
--   ALTER TABLE weinvoice.winv_acnt_dflt ADD CONSTRAINT winv_acnt_dflt_pk PRIMARY KEY (owner_id, cmpn_mst, dflt_key);
--   ALTER TABLE weinvoice.winv_acnt_dflt DROP COLUMN eff_to_dt, DROP COLUMN eff_from_dt;
--   ALTER TABLE weinvoice.winv_jrnl_rule DROP COLUMN eff_to_dt, DROP COLUMN eff_from_dt;
-- ============================================================================

-- WINV_JRNL_RULE — validity of each rule, judged on the invoice issue date
ALTER TABLE weinvoice.winv_jrnl_rule ADD COLUMN IF NOT EXISTS eff_from_dt varchar(8) NULL;
ALTER TABLE weinvoice.winv_jrnl_rule ADD COLUMN IF NOT EXISTS eff_to_dt   varchar(8) NULL;

COMMENT ON COLUMN weinvoice.winv_jrnl_rule.eff_from_dt IS 'Valid from (yyyyMMdd, invoice issue date); NULL = from the beginning.';
COMMENT ON COLUMN weinvoice.winv_jrnl_rule.eff_to_dt   IS 'Valid to (yyyyMMdd, inclusive); NULL = no end. "Áp dụng từ ngày X" ends the old rule at X − 1 and adds a new rule from X.';

-- WINV_ACNT_DFLT — one row per (version, key)
ALTER TABLE weinvoice.winv_acnt_dflt ADD COLUMN IF NOT EXISTS eff_from_dt varchar(8) NOT NULL DEFAULT '00000000';
ALTER TABLE weinvoice.winv_acnt_dflt ADD COLUMN IF NOT EXISTS eff_to_dt   varchar(8) NULL;

ALTER TABLE weinvoice.winv_acnt_dflt DROP CONSTRAINT IF EXISTS winv_acnt_dflt_pk;
ALTER TABLE weinvoice.winv_acnt_dflt ADD CONSTRAINT winv_acnt_dflt_pk PRIMARY KEY (owner_id, cmpn_mst, eff_from_dt, dflt_key);

COMMENT ON COLUMN weinvoice.winv_acnt_dflt.eff_from_dt IS 'Version start (yyyyMMdd, invoice issue date); ''00000000'' = from the beginning. Versions of an MST do not overlap.';
COMMENT ON COLUMN weinvoice.winv_acnt_dflt.eff_to_dt   IS 'Version end (yyyyMMdd, inclusive); NULL = no end.';
