-- ============================================================================
-- V8__winv_account_system.sql — WeInvoice account system (new tables)
--
-- UI Spec v1.4 §3.23 / §3.24: sign-up with an e-mail code, forgot ID, forgot
-- password, login history, sub-accounts by e-mail invitation, system e-mail.
--
-- TARGET DATABASE: the WeInvoice database (WECMS_WEINVOICE_DB_URL), NOT WeCMS.
-- Execution: MANUAL (DBA), like V1–V7 — spring.flyway.enabled=false. Run AFTER
-- V4__winv_user.sql and TOGETHER WITH the companion ALTER script
--   docs/sql/2026/add-weinvoice-account-system-2026-12-17.sql
-- (new columns on winv_user_infm). Both must be applied BEFORE the backend that
-- serves /api/v1/auth/signup/verify and /api/v1/weinvoice/sub-accounts is
-- deployed. The schema name `weinvoice` is the default of
-- WECMS_WEINVOICE_APP_SCHEMA; replace it if an environment uses another name.
--
-- Related record:
--   docs/features/addon-service/weinvoice/weinvoice-account-system-2026-12-17.md
--
-- Privileges (two-role setup only, see grant-weinvoice-schema-access-2026-11-02.sql):
--   GRANT SELECT, INSERT, UPDATE, DELETE ON weinvoice.winv_auth_tkn, weinvoice.winv_user_pw_his,
--         weinvoice.winv_lgn_his, weinvoice.winv_mail_send_log, weinvoice.winv_sub_acnt,
--         weinvoice.winv_sub_acnt_mst TO <app_role>;
--   GRANT USAGE ON ALL SEQUENCES IN SCHEMA weinvoice TO <app_role>;
-- The engine never reads or writes these tables.
-- ============================================================================

-- ---------------------------------------------------------------------------
-- WINV_AUTH_TKN — one-time codes (sign-up 10 min, reset 15 min) and invite links (72 h)
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS weinvoice.winv_auth_tkn (
	tkn_id     varchar(40)   NOT NULL,
	tkn_knd    varchar(10)   NOT NULL,
	user_id    varchar(100),
	sub_id     varchar(40),
	code_hash  varchar(100)  NOT NULL,
	exp_dtm    varchar(14)   NOT NULL,
	try_cnt    integer       NOT NULL DEFAULT 0,
	used_yn    char(1)       NOT NULL DEFAULT 'N',
	reg_dtm    varchar(14)   NOT NULL,
	CONSTRAINT winv_auth_tkn_pk PRIMARY KEY (tkn_id),
	CONSTRAINT winv_auth_tkn_knd_ck CHECK (tkn_knd IN ('VERIFY', 'RESET', 'INVITE')),
	CONSTRAINT winv_auth_tkn_used_ck CHECK (used_yn IN ('Y', 'N'))
);
CREATE INDEX IF NOT EXISTS winv_auth_tkn_user_ix ON weinvoice.winv_auth_tkn (lower(user_id), tkn_knd, reg_dtm);
CREATE INDEX IF NOT EXISTS winv_auth_tkn_hash_ix ON weinvoice.winv_auth_tkn (code_hash);

COMMENT ON TABLE  weinvoice.winv_auth_tkn IS 'One-time codes and invite links. Only a hash is stored; the code / link travels by e-mail only (UI Spec v1.4 §3.23).';
COMMENT ON COLUMN weinvoice.winv_auth_tkn.code_hash IS 'SHA-256 hex of tkn_id:code (6-digit code) or of the invite token. Never the code itself.';
COMMENT ON COLUMN weinvoice.winv_auth_tkn.try_cnt IS 'Wrong entries; the 5th voids the code.';
COMMENT ON COLUMN weinvoice.winv_auth_tkn.sub_id IS 'INVITE only: the winv_sub_acnt row the link activates.';

-- ---------------------------------------------------------------------------
-- WINV_USER_PW_HIS — last passwords (hash), so a new password cannot repeat the last 3
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS weinvoice.winv_user_pw_his (
	his_seq   bigserial     NOT NULL,
	user_id   varchar(100)  NOT NULL,
	user_pw   varchar(100)  NOT NULL,
	reg_dtm   varchar(14)   NOT NULL,
	CONSTRAINT winv_user_pw_his_pk PRIMARY KEY (his_seq)
);
CREATE INDEX IF NOT EXISTS winv_user_pw_his_user_ix ON weinvoice.winv_user_pw_his (lower(user_id), his_seq DESC);

-- ---------------------------------------------------------------------------
-- WINV_LGN_HIS — login history (time, browser, result); Profile shows the last 10
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS weinvoice.winv_lgn_his (
	his_seq    bigserial     NOT NULL,
	user_id    varchar(100)  NOT NULL,
	ok_yn      char(1)       NOT NULL,
	rsn_cd     varchar(20),
	user_agnt  varchar(300),
	ip_addr    varchar(64),
	lgn_dtm    varchar(14)   NOT NULL,
	CONSTRAINT winv_lgn_his_pk PRIMARY KEY (his_seq),
	CONSTRAINT winv_lgn_his_ok_ck CHECK (ok_yn IN ('Y', 'N'))
);
CREATE INDEX IF NOT EXISTS winv_lgn_his_user_ix ON weinvoice.winv_lgn_his (lower(user_id), lgn_dtm DESC);

COMMENT ON COLUMN weinvoice.winv_lgn_his.rsn_cd IS 'Failure / event: not_found, bad_pw, locked, locked_now, stopped, pending, signup, invite.';

-- ---------------------------------------------------------------------------
-- WINV_MAIL_SEND_LOG — every system e-mail attempt; drives the per-recipient rate limit
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS weinvoice.winv_mail_send_log (
	log_seq    bigserial     NOT NULL,
	rcpt_eml   varchar(200)  NOT NULL,
	tmpl_cd    varchar(20)   NOT NULL,
	user_id    varchar(100),
	ok_yn      char(1)       NOT NULL,
	err_msg    varchar(300),
	send_dtm   varchar(14)   NOT NULL,
	CONSTRAINT winv_mail_send_log_pk PRIMARY KEY (log_seq),
	CONSTRAINT winv_mail_send_log_ok_ck CHECK (ok_yn IN ('Y', 'N'))
);
CREATE INDEX IF NOT EXISTS winv_mail_send_log_rcpt_ix ON weinvoice.winv_mail_send_log (lower(rcpt_eml), send_dtm);
CREATE INDEX IF NOT EXISTS winv_mail_send_log_tmpl_ix ON weinvoice.winv_mail_send_log (tmpl_cd, user_id);

COMMENT ON TABLE weinvoice.winv_mail_send_log IS 'System e-mail attempts (template code, recipient, result). No body, no code.';

-- ---------------------------------------------------------------------------
-- WINV_SUB_ACNT — sub-accounts of an owner (invitation → active account)
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS weinvoice.winv_sub_acnt (
	sub_id     varchar(40)   NOT NULL,
	owner_id   varchar(100)  NOT NULL,
	sub_nm     varchar(100)  NOT NULL,
	eml        varchar(200)  NOT NULL,
	user_id    varchar(100),
	perm_list  varchar(200)  NOT NULL,
	stts       varchar(10)   NOT NULL DEFAULT 'INVITED',
	del_yn     char(1)       NOT NULL DEFAULT 'N',
	reg_usr    varchar(100)  NOT NULL,
	reg_dtm    varchar(14)   NOT NULL,
	mod_dtm    varchar(14)   NOT NULL,
	CONSTRAINT winv_sub_acnt_pk PRIMARY KEY (sub_id),
	CONSTRAINT winv_sub_acnt_stts_ck CHECK (stts IN ('INVITED', 'ACTIVE', 'LOCKED')),
	CONSTRAINT winv_sub_acnt_del_ck CHECK (del_yn IN ('Y', 'N'))
);
CREATE INDEX IF NOT EXISTS winv_sub_acnt_owner_ix ON weinvoice.winv_sub_acnt (owner_id, del_yn);
CREATE UNIQUE INDEX IF NOT EXISTS winv_sub_acnt_user_uk ON weinvoice.winv_sub_acnt (lower(user_id)) WHERE user_id IS NOT NULL;

COMMENT ON TABLE  weinvoice.winv_sub_acnt IS 'Sub-accounts (UI Spec v1.4 §3.23 / G5). user_id is set when the invitation is accepted; the sub then works on owner_id''s data, limited to winv_sub_acnt_mst and perm_list.';
COMMENT ON COLUMN weinvoice.winv_sub_acnt.perm_list IS 'Comma-separated: view, download, sync, upload, tag, check, report, connect.';

CREATE TABLE IF NOT EXISTS weinvoice.winv_sub_acnt_mst (
	sub_id    varchar(40)  NOT NULL,
	cmpn_mst  varchar(14)  NOT NULL,
	CONSTRAINT winv_sub_acnt_mst_pk PRIMARY KEY (sub_id, cmpn_mst)
);

COMMENT ON TABLE weinvoice.winv_sub_acnt_mst IS 'Tax codes a sub-account may work on (subset of the owner''s connected MSTs).';
