# WeInvoice: Account System — Sign-up, Find ID, Reset Password, Invitation, Session Timeout (UI Spec v1.4 A2–A7)

**Date:** 2026-12-17
**Type:** FEATURE
**Current Work Classification:** FEATURE
**Status:** READY FOR DBA
**Approval Status:** NOT REQUIRED (user, 2026-12-17: "làm tiếp phần hệ thống tài khoản A2–A7", then "làm tất cả … những gì
cần của version 1.4 này" — implementation requested; scope widened to B1–B3, C1–C8, G5)
**Investigation Status:** COMPLETE · **Implementation Status:** COMPLETE · **Test Status:** PASS (1 pre-existing failure)
**Repository:** wecms-api (`we-scraping-api`) — frontend counterpart: `wecms-web` record
`docs/features/weinvoice/weinvoice-account-system-2026-12-17.md` (web repository)
**Builds on:** [weinvoice-self-signup-2026-11-13.md](weinvoice-self-signup-2026-11-13.md) (table `winv_user_infm`, `POST /auth/signup`)

## Requirement

UI Spec v1.4 (`docs/WeInvoice_UI_Spec_v1.4/` of the scraping project) `00_THAY_DOI_v1.3_v1.4.md` §A2–A7, file 02 §3.23
(accounts) and the parts of §3.24 (system email) A2–A7 depend on:

- **A2** sign-up in 3 steps: email → ID (default = email, availability check + suggestion), name, phone, company / MST
  (optional), password + confirm (rules), terms → 6-digit code by email (10 min, resend after 60 s) → done: trial 14
  days, 5 MST.
- **A3** find ID by phone → masked ID / email on screen; full IDs by email.
- **A4** reset password: ID + email → code 15 min → new password; always "sent"; unlocks + signs out other sessions.
- **A5** accept invitation `/invite/?t=` (link 72 h): ID (default = invited email), phone, password; existing accounts of
  that email shown masked.
- **A6** 60 min idle → re-enter password popup (web) — backend: re-authenticate the current user.
- **A7** email link "Xác thực email" → `/signup/?verify=<ID>&code=<code>` (pre-filled, no new code).
- Rules (§3.23): ID 4–64 `A–Z a–z 0–9 . _ @ -`, unique case-insensitive, immutable; email shared by several accounts;
  password 8–64, 3 of 4 classes, not containing the ID / email local part, not one of the last 3; salted hash; code
  single-use, 5 wrong tries → void; login 5 failures → 30-minute lock + email; pending / stopped accounts get their own
  message; login history.

## Current System Behavior (before)

`winv_user_infm` (V4) with the e-mail as login id; `POST /api/v1/auth/signup` (in `AuthController`) signed the user in
at once with no e-mail check; 5 failures locked the account with no auto-unlock; no password reset, no invitation, no
sub-accounts (the web showed "not on the server"); the API had **no e-mail sender** (no `spring-boot-starter-mail`).

## Scope (final)

A2–A7 backend, B (profile, change password, last logins), C1–C8 server e-mails over SMTP, G5 real sub-accounts
(owner invites, sets MST + permissions, locks, deletes; every WeInvoice service enforces them), and the `fallback`
count of the bulk-PDF job used by G12.

## Out of Scope

Plans / payment, the DEMO frame of the prototype (spec §3.23: no on-screen codes, no demo inbox), MST limit (stays
unlimited — decision of 16/11).

## Database Impact

**BOTH** — new tables in `src/main/resources/db/weinvoice/V8__winv_account_system.sql`: `winv_auth_tkn` (codes /
invitation tokens, hashed), `winv_user_pw_his` (last passwords), `winv_lgn_his` (login history), `winv_mail_send_log`
(per-recipient rate limit), `winv_sub_acnt`, `winv_sub_acnt_mst`. Existing table `winv_user_infm` gets 8 columns
(`acnt_stts`, `lock_until_dtm`, `role_cd`, `ownr_user_id`, `cmpn_mst`, `trial_end_dt`, `vrfy_dtm`, `pw_chg_dtm`) +
a one-time unlock of old permanent locks in
[add-weinvoice-account-system-2026-12-17.sql](../../../sql/2026/add-weinvoice-account-system-2026-12-17.sql).
Order: V8 → the manual script → deploy the backend.

## Database Execution Status

| Environment | Required | Executor | Status | Executed Date | Verification |
|---|---|---|---|---|---|
| LOCAL | Yes | DEV TEAM | NOT STARTED | - | - |
| SIT | Yes | DBA OR DEV TEAM | PENDING | - | - |
| UAT | Yes | DBA TEAM | PENDING | - | - |
| PROD | Yes | DBA TEAM | NOT STARTED | - | - |

## Implementation

Package `domain/weinvoice/account/` (+ `mail/`, `subaccount/`):

| Piece | What it does |
|---|---|
| `AccountRules` | ID 4–64 `[A-Za-z0-9._@-]`; password 8–64, 3 of 4 classes, not containing the ID / e-mail local part (≥ 3 chars), not one of the last 3; e-mail masking |
| `AuthCodes` + `AuthTokenRepository` | 6-digit codes, stored hashed: verify 10 min, reset 15 min, invite 72 h; single use; 5 wrong tries → void; resend after 60 s |
| `WeInvoiceAuthController` (`/api/v1/auth`, public) | `id-check`, `signup`, `signup/verify`, `signup/resend`, `find-id`, `password-reset/request\|check\|confirm`, `invite`, `invite/accept` |
| `WeInvoiceAccountController` (`/api/v1/weinvoice/account`) | `GET/PUT profile`, `POST password` (revokes every other session, returns a new session), `GET login-history` (last 10) |
| `WeInvoiceSubAccountController` (`/api/v1/weinvoice/sub-accounts`, owner only) | list, create (invitation e-mail), update, resend-invite, send-reset, lock, unlock, delete |
| `AccountScope` + `CompanyAccessGuard` | a sub-account works on its owner's rows, only for the MST and permissions it was given; locked sub → refused |
| `requirePerm` in Sync / Upload / InvoiceAction / InvoiceFile / InvoiceExport / PdfPackJob / Mailbox / Catalog / Company services | permission per action (view, download, sync, upload, tag, check, report, connect); add / delete MST = owner only |
| `WeInvoiceMailer`, `MailTemplates` (C1–C8, VI/EN/KO), `MailRenderer` | SMTP via `spring-boot-starter-mail`; not configured → `mail.sent=false, error=not_configured` in the response, nothing thrown |
| `TrialReminderJob` (C8) | daily 09:00 Asia/Ho_Chi_Minh, ShedLock `WEINVOICE_TRIAL_REMINDER`; 3 days and 1 day before the trial ends |
| Login | 5 failures → 30-minute lock + e-mail C6; pending (WBE3052), locked (WBE3053), stopped (WBE3074) get their own message; every attempt goes to `winv_lgn_his` |
| `/me` | adds `role` (owner / sub) and `perms` |
| Removed | `POST /api/v1/auth/signup` in `AuthController` (replaced by the flow above) |

Error codes WBE3052–WBE3074 added to `messages*.properties` (EN/VI/KO); WBE3040 reworded. Configuration:
`WECMS_WEINVOICE_SMTP_*`, `WECMS_WEINVOICE_MAIL_FROM`, `WECMS_WEINVOICE_MAIL_DOMAIN` (blank keys in the five
`.env*.example`; values go on each host).

## API Impact

New public endpoints under `/api/v1/auth/*` and authenticated ones under `/api/v1/weinvoice/account/*`,
`/api/v1/weinvoice/sub-accounts/*` (allow-listed in `EndpointAuthorizationCoverageTest`, like the rest of WeInvoice).
`POST /api/v1/auth/signup` changed contract: it no longer signs in; the session comes from `signup/verify`.

## Security

Codes and invitation tokens hashed; responses never return a code, link or sub-account password (§3.23); find ID /
reset answer the same whether the account exists or not; reset and password change revoke the other sessions; per-
recipient e-mail rate limit; brute-force lock as above.

## Verification

### Automated Tests

- Test: full suite `./gradlew test --offline` (JDK 21) — 3,193 tests, 1 failed, 21 skipped.
- Failure: `VatDeclarationLifecycleTest > sync accepts a period whose adjustments exceed its revenue` — pre-existing
  (fails on `origin/sit` too, recorded since 05/11). Result: **PASS** for this change.
- New: `WeInvoiceAccountServiceTest`, `AccountRulesTest`, `AuthCodesTest`, `MailTemplatesTest`, `SubAccountServiceTest`;
  updated `CompanyAccessGuardTest` (+4 G5 cases), `CompanyServiceTest`, `EndpointAuthorizationCoverageTest`.

### Manual Verification

- Environment: none — **NOT RUN**: no WeInvoice DB with V8 and no SMTP server on this machine. To do on SIT after the DBA
  runs the scripts: sign up → code e-mail → verify; find ID; reset; invite a sub-account and accept; 5 wrong logins.

## Test Evidence

[weinvoice-account-system-api-test-result-2026-12-17.md](../../../testing/results/weinvoice-account-system-api-test-result-2026-12-17.md)
— final result PASS (1 pre-existing failure). Web side: `wecms-web/docs/testing/results/weinvoice-account-system-web-test-result-2026-12-17.md`.

## Result

Code + tests complete. Overall **READY FOR DBA**: V8 + the manual script must run on each WeInvoice database before this
backend is deployed, and the SMTP keys must be set on each host (without them every flow still works but no e-mail is
sent, so sign-up cannot be verified).

## Known Limitations / Follow-up

- Not run against a real database or SMTP server.
- Sessions revoked by a reset use the existing in-memory revocation store (single instance — see the PROD blockers).
- Accounts created before V8 are treated as owners with status ACTIVE.
