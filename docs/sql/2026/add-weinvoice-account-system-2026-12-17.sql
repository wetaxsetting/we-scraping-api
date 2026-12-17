-- WeCMS Manual Database Change
-- Date: 2026-12-17
-- Related record: docs/features/addon-service/weinvoice/weinvoice-account-system-2026-12-17.md
-- Type: DDL+DML
-- Execution: MANUAL
-- Target environments: LOCAL | SIT | UAT | PROD (every WeInvoice database)
-- Target database: the WeInvoice database (WECMS_WEINVOICE_DB_URL), schema weinvoice — NOT WeCMS
-- Executor: DBA OR DEV TEAM — environment dependent
-- Transaction requirement: run in one transaction (BEGIN … COMMIT below)
-- Order: run src/main/resources/db/weinvoice/V8__winv_account_system.sql first (new tables), then this file,
--        then deploy the backend.
-- Rollback: columns can be dropped (ALTER TABLE … DROP COLUMN …), but the DML step 2b (unlock) cannot be
--           undone automatically — ROLLBACK OF 2b REQUIRES DBA REVIEW (keep the pre-check output).

-- ---------------------------------------------------------------------------
-- 1. PRE-CHECK
-- ---------------------------------------------------------------------------
-- 1a. Columns that this script adds must not exist yet (expect 0 rows; re-running is safe, IF NOT EXISTS).
SELECT column_name FROM information_schema.columns
 WHERE table_schema = 'weinvoice' AND table_name = 'winv_user_infm'
   AND column_name IN ('acnt_stts', 'lock_until_dtm', 'role_cd', 'ownr_user_id', 'cmpn_mst', 'trial_end_dt', 'vrfy_dtm', 'pw_chg_dtm');
-- 1b. Accounts this script changes (keep the output: it is the only record of the old lock state).
SELECT user_id, actv_yn, lock_yn, fail_cnt FROM weinvoice.winv_user_infm WHERE actv_yn = 'N' OR lock_yn = 'Y';

BEGIN;

-- ---------------------------------------------------------------------------
-- 2. CHANGE
-- ---------------------------------------------------------------------------
ALTER TABLE weinvoice.winv_user_infm
	ADD COLUMN IF NOT EXISTS acnt_stts      varchar(10)  NOT NULL DEFAULT 'ACTIVE',
	ADD COLUMN IF NOT EXISTS lock_until_dtm varchar(14),
	ADD COLUMN IF NOT EXISTS role_cd        varchar(5)   NOT NULL DEFAULT 'OWNER',
	ADD COLUMN IF NOT EXISTS ownr_user_id   varchar(100),
	ADD COLUMN IF NOT EXISTS cmpn_mst       varchar(14),
	ADD COLUMN IF NOT EXISTS trial_end_dt   varchar(8),
	ADD COLUMN IF NOT EXISTS vrfy_dtm       varchar(14),
	ADD COLUMN IF NOT EXISTS pw_chg_dtm     varchar(14);

ALTER TABLE weinvoice.winv_user_infm DROP CONSTRAINT IF EXISTS winv_user_infm_stts_ck;
ALTER TABLE weinvoice.winv_user_infm ADD CONSTRAINT winv_user_infm_stts_ck CHECK (acnt_stts IN ('PENDING', 'ACTIVE', 'STOPPED'));
ALTER TABLE weinvoice.winv_user_infm DROP CONSTRAINT IF EXISTS winv_user_infm_role_ck;
ALTER TABLE weinvoice.winv_user_infm ADD CONSTRAINT winv_user_infm_role_ck CHECK (role_cd IN ('OWNER', 'SUB'));
-- Accounts created by accepting an invitation.
ALTER TABLE weinvoice.winv_user_infm DROP CONSTRAINT IF EXISTS winv_user_infm_src_ck;
ALTER TABLE weinvoice.winv_user_infm ADD CONSTRAINT winv_user_infm_src_ck CHECK (reg_src IN ('SIGNUP', 'WECMS', 'INVITE'));
-- e-mail is no longer the id: login id is free text (4–64), e-mail may be shared by several ids.
ALTER TABLE weinvoice.winv_user_infm ALTER COLUMN eml TYPE varchar(200);

CREATE INDEX IF NOT EXISTS winv_user_infm_eml_ix ON weinvoice.winv_user_infm (lower(eml));

COMMENT ON COLUMN weinvoice.winv_user_infm.acnt_stts IS 'PENDING = e-mail not verified; ACTIVE; STOPPED = deactivated (actv_yn N) or a sub-account locked by its owner.';
COMMENT ON COLUMN weinvoice.winv_user_infm.lock_until_dtm IS 'UTC yyyyMMddHHmmss until which login is refused after 5 wrong passwords (30 minutes). Replaces the permanent lock_yn.';
COMMENT ON COLUMN weinvoice.winv_user_infm.role_cd IS 'OWNER = own tax codes; SUB = invited sub-account of ownr_user_id (see winv_sub_acnt).';
COMMENT ON COLUMN weinvoice.winv_user_infm.trial_end_dt IS 'yyyyMMdd last day of the 14-day trial (set at e-mail verification). NULL = not on trial.';
COMMENT ON COLUMN weinvoice.winv_user_infm.clph_no IS 'Phone, digits only for new accounts (Forgot ID searches by it).';

-- 2a. Deactivated accounts keep refusing login under the new status column.
UPDATE weinvoice.winv_user_infm SET acnt_stts = 'STOPPED' WHERE actv_yn = 'N' AND acnt_stts <> 'STOPPED';

-- 2b. The permanent 5-failure lock becomes the 30-minute lock that opens by itself (UI Spec v1.4 §3.23):
--     accounts locked under the old rule are released. DATA CHANGE — see the pre-check output 1b.
UPDATE weinvoice.winv_user_infm SET lock_yn = 'N', fail_cnt = 0 WHERE lock_yn = 'Y';

COMMIT;

-- ---------------------------------------------------------------------------
-- 3. POST-CHECK
-- ---------------------------------------------------------------------------
-- 3a. Expect 8 rows.
SELECT column_name, data_type FROM information_schema.columns
 WHERE table_schema = 'weinvoice' AND table_name = 'winv_user_infm'
   AND column_name IN ('acnt_stts', 'lock_until_dtm', 'role_cd', 'ownr_user_id', 'cmpn_mst', 'trial_end_dt', 'vrfy_dtm', 'pw_chg_dtm');
-- 3b. Expect 0 rows (no account left on the old permanent lock; every deactivated account STOPPED).
SELECT user_id FROM weinvoice.winv_user_infm WHERE lock_yn = 'Y' OR (actv_yn = 'N' AND acnt_stts <> 'STOPPED');
-- 3c. The V8 tables exist (expect 6 rows).
SELECT table_name FROM information_schema.tables
 WHERE table_schema = 'weinvoice'
   AND table_name IN ('winv_auth_tkn', 'winv_user_pw_his', 'winv_lgn_his', 'winv_mail_send_log', 'winv_sub_acnt', 'winv_sub_acnt_mst');

-- ---------------------------------------------------------------------------
-- 4. ROLLBACK / RECOVERY NOTES
-- ---------------------------------------------------------------------------
-- Deploy the previous backend first, then:
--   ALTER TABLE weinvoice.winv_user_infm DROP CONSTRAINT IF EXISTS winv_user_infm_stts_ck,
--       DROP CONSTRAINT IF EXISTS winv_user_infm_role_ck, DROP COLUMN IF EXISTS acnt_stts, …;
-- Re-locking the accounts released by 2b REQUIRES DBA REVIEW (use the pre-check 1b output).
