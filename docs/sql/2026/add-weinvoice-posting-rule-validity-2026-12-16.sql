-- WeCMS Manual Database Change
-- Date: 2026-12-16
-- Related record:
--   docs/features/addon-service/weinvoice/weinvoice-posting-rule-validity-2026-12-16.md
-- Type: DDL on existing tables (new columns, primary key of winv_acnt_dflt widened). No data removed.
-- Execution: MANUAL. Any client (psql, DBeaver, pgAdmin) — run the WHOLE file as one script:
--   psql -v ON_ERROR_STOP=1 -d <weinvoice database> -f add-weinvoice-posting-rule-validity-2026-12-16.sql
-- Target: the WeInvoice database (the one WECMS_WEINVOICE_DB_URL points at), schema `weinvoice`. NOT the WeCMS database.
-- Target environments: LOCAL, SIT (.13) — every environment where WeInvoice is enabled.
-- Executor: DBA TEAM (or DEV TEAM on LOCAL)
-- Run as: the role that owns schema `weinvoice` (the one that ran V1–V6).
-- Transaction requirement: one transaction (section 2). Any error rolls everything back.
-- Re-run: safe (ADD COLUMN IF NOT EXISTS; the primary key is dropped and re-created with the same definition).
-- Rollback: section 4 — DATA-RISK once users have saved posting-default versions — DBA REVIEW REQUIRED.
--
-- Content: section 2 is an exact copy of the schema-of-record file
--   src/main/resources/db/weinvoice/V7__winv_journal_validity.sql
-- Prerequisite: V5 and V6 applied (docs/sql/2026/create-weinvoice-ledger-catalog-journal-tables-2026-12-02.sql).
--
-- Order with the backend: run this script FIRST, then deploy the backend of the same record. The old backend keeps
-- working after this script (new columns are nullable / defaulted) EXCEPT "save posting defaults", which inserts
-- without eff_from_dt and gets the default '00000000' — still correct.

-- ===========================================================================
-- 1. PRE-CHECK  (read only)
-- ===========================================================================
-- 1.1 Expected: v6_applied = t, rule_cols = 0 on a first run, dflt_rows = number of MSTs × 10 (or 0).
SELECT current_database()                                                     AS database,
       current_user                                                           AS run_as,
       to_regclass('weinvoice.winv_jrnl_rule') IS NOT NULL                    AS v6_applied,
       (SELECT count(*) FROM information_schema.columns
         WHERE table_schema = 'weinvoice' AND table_name = 'winv_jrnl_rule'
           AND column_name IN ('eff_from_dt', 'eff_to_dt'))                   AS rule_cols,
       (SELECT count(*) FROM weinvoice.winv_acnt_dflt)                        AS dflt_rows;

-- ===========================================================================
-- 2. CHANGE  (one transaction)
-- ===========================================================================
BEGIN;

ALTER TABLE weinvoice.winv_jrnl_rule ADD COLUMN IF NOT EXISTS eff_from_dt varchar(8) NULL;
ALTER TABLE weinvoice.winv_jrnl_rule ADD COLUMN IF NOT EXISTS eff_to_dt   varchar(8) NULL;

COMMENT ON COLUMN weinvoice.winv_jrnl_rule.eff_from_dt IS 'Valid from (yyyyMMdd, invoice issue date); NULL = from the beginning.';
COMMENT ON COLUMN weinvoice.winv_jrnl_rule.eff_to_dt   IS 'Valid to (yyyyMMdd, inclusive); NULL = no end. "Áp dụng từ ngày X" ends the old rule at X − 1 and adds a new rule from X.';

ALTER TABLE weinvoice.winv_acnt_dflt ADD COLUMN IF NOT EXISTS eff_from_dt varchar(8) NOT NULL DEFAULT '00000000';
ALTER TABLE weinvoice.winv_acnt_dflt ADD COLUMN IF NOT EXISTS eff_to_dt   varchar(8) NULL;

ALTER TABLE weinvoice.winv_acnt_dflt DROP CONSTRAINT IF EXISTS winv_acnt_dflt_pk;
ALTER TABLE weinvoice.winv_acnt_dflt ADD CONSTRAINT winv_acnt_dflt_pk PRIMARY KEY (owner_id, cmpn_mst, eff_from_dt, dflt_key);

COMMENT ON COLUMN weinvoice.winv_acnt_dflt.eff_from_dt IS 'Version start (yyyyMMdd, invoice issue date); ''00000000'' = from the beginning. Versions of an MST do not overlap.';
COMMENT ON COLUMN weinvoice.winv_acnt_dflt.eff_to_dt   IS 'Version end (yyyyMMdd, inclusive); NULL = no end.';

COMMIT;

-- ===========================================================================
-- 3. POST-CHECK  (read only)
-- ===========================================================================
-- 3.1 Expected: 4 rows (2 per table).
SELECT table_name, column_name, is_nullable, column_default
  FROM information_schema.columns
 WHERE table_schema = 'weinvoice' AND table_name IN ('winv_jrnl_rule', 'winv_acnt_dflt')
   AND column_name IN ('eff_from_dt', 'eff_to_dt')
 ORDER BY table_name, column_name;

-- 3.2 Expected: pk_columns = owner_id, cmpn_mst, eff_from_dt, dflt_key
SELECT string_agg(a.attname, ', ' ORDER BY k.ord) AS pk_columns
  FROM pg_constraint c
  CROSS JOIN LATERAL unnest(c.conkey) WITH ORDINALITY AS k(attnum, ord)
  JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = k.attnum
 WHERE c.conname = 'winv_acnt_dflt_pk';

-- 3.3 Expected: every existing default row is the standard version (one value '00000000').
SELECT eff_from_dt, count(*) FROM weinvoice.winv_acnt_dflt GROUP BY eff_from_dt;

-- ===========================================================================
-- 4. ROLLBACK  (DATA-RISK — run only after DBA review; versions other than '00000000' are deleted)
-- ===========================================================================
-- BEGIN;
-- DELETE FROM weinvoice.winv_acnt_dflt WHERE eff_from_dt <> '00000000';
-- ALTER TABLE weinvoice.winv_acnt_dflt DROP CONSTRAINT winv_acnt_dflt_pk;
-- ALTER TABLE weinvoice.winv_acnt_dflt ADD CONSTRAINT winv_acnt_dflt_pk PRIMARY KEY (owner_id, cmpn_mst, dflt_key);
-- ALTER TABLE weinvoice.winv_acnt_dflt DROP COLUMN eff_to_dt, DROP COLUMN eff_from_dt;
-- ALTER TABLE weinvoice.winv_jrnl_rule DROP COLUMN eff_to_dt, DROP COLUMN eff_from_dt;
-- COMMIT;
