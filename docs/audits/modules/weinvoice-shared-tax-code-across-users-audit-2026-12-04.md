# WeInvoice — Same Tax Code Connected by Two Users — Audit

**Date:** 2026-12-04
**Type:** AUDIT / INVESTIGATION
**Current Work Classification:** AUDIT
**Finding Classification:** NO DEFECT for the normal path; BUG (security) for the upload "adopt" path
**Status:** COMPLETE
**Repository:** wecms-api (with engine + web trace)
**Investigation Status:** COMPLETE
**Approval Status:** APPROVED (2026-12-04) — 1 and 2 approved; 3: keep current rule (any user who passes the GDT login may join, one shared copy, no consent step)
**Implementation Status:** COMPLETE (READY FOR MANUAL COMMIT) — [bug record](../../bugs/weinvoice-unverified-tax-code-access-fix-2026-12-04.md)

## Question (user, 2026-12-04)

User A already connected MST 1201496252. Can user B connect the same MST? Does the data stored on the
server get duplicated? Is there a problem with the user ↔ MST mapping?

## Scope

`POST /companies` (who may add an MST already owned by someone else), engine registration / login per MST,
invoice + file storage keys, per-user data (tags, uploads, journal, mailboxes), read access.

## Investigation Plan

1. `winv_cmpn_infm` keys and `CompanyService.create` duplicate checks.
2. Engine: `weinvoice_bridge` registration, which password wins, storage paths and invoice keys.
3. Per-user vs per-MST tables and `CompanyAccessGuard`.

## Findings

### 1. Can user B add MST 1201496252 that user A already has? — YES

- `winv_cmpn_infm` PK = `(owner_id, cmpn_mst)`; `CompanyService.create` rejects only when **the same user**
  already has the MST (`WBE3003`). Another user gets a second row.
- B must pass the GDT login test first (`requireAccepted` → engine `/internal/gdt/login-test`), i.e. B must know a
  working GDT login/password for that MST. Wrong → `WBE3027`, nothing saved.

### 2. Is stored data duplicated? — NO

| Data | Key | Shared between A and B? |
|---|---|---|
| Engine company | `companies.company_mst` (+ `gdt_username UNIQUE`); bridge inserts `DISTINCT ON (cmpn_mst)` `ON CONFLICT DO NOTHING` | one row per MST |
| Invoices, lines, XML/PDF rows | `invoices UNIQUE (company_mst, nbmst, khmshdon, khhdon, shdon)` | one copy |
| Files on disk | `output/{xml,pdf,temp,list}/<MST>/…` | one copy |
| Sync coverage | `winv_sync_cvrg PK (cmpn_mst, sub_type, prd_ym)` | shared |
| GDT jobs | one task queue per invoice | invoices fetched once |

Both users read the same invoices (invoice queries filter `i.company_mst = :mst` after checking the user has a
row for that MST).

### 3. Per-user data — separate, as designed

Tags (`winv_tag_infm`, `winv_invc_tag`), manual lookup codes (`winv_lkup_cd`), uploads, journal vouchers/rules
(`winv_jrnl_*`), ledger catalog, preferences, notifications read state, mailboxes are keyed by `owner_id`. A's
tags / journal are not visible to B and vice versa. Removing the MST (soft delete) affects only the user's own row;
the engine turns the MST off only when **every** user's row is deleted (`sync_removed_companies`).

### 4. RISK — upload "adopt" gives access without any GDT password (security)

- `CompanyAccessGuard.requireCompany` / `requireInvoice` / `activeMsts` accept **any non-deleted row**, whatever
  `conn_stts` — including `NEED_PASSWORD`.
- `UploadService.adopt` ("Thêm MST … và nhập", UI Spec 3.2) calls `addPending(mst)` → row `NEED_PASSWORD`, **no
  password, no login test**. The MST only has to appear as buyer or seller in an XML the user uploaded.
- So: user B uploads one invoice XML that A's company issued to B (or received from B) → clicks "Thêm MST
  1201496252 và nhập" → B gets a 1201496252 row → B can list / open / download **all** invoices of 1201496252
  that A's sync collected (all suppliers, all customers). Any business partner of A can do this.
- Not reproduced on a running system (code reading only); the path is direct.

### 5. Edge — two users with different GDT logins for one MST

Engine logs in with one login per MST (the first registered, e.g. `…-U002`). `password_for(mst, username)` prefers
the row with the same login, but falls back to the newest CONNECTED row of **another** login. If A's row turns
`ERROR` (A changed the password at GDT), the engine may try A's login `…-U002` with B's password (`…-U003`) →
rejected → recorded in `gdt_login_blocks`. The login guard stops repeated tries, so a lock-out is unlikely, but the
company stops syncing until someone re-enters A's password. Same login for both users → no issue.

## Answer (short)

- B can add the MST (after a successful GDT login). Data is **not** duplicated — one copy per MST, shared.
- Per-user things (tags, journal, uploads, mailboxes) stay separate.
- Real problem: access is granted by any row, so an MST added from an upload without a password (`NEED_PASSWORD`)
  already sees every invoice of that MST.

## Recommended Implementation (for approval)

1. **(Must)** Invoice/data access for an MST requires a row whose GDT login was verified: `conn_stts IN
   ('CONNECTED','ERROR','EXPIRED')` (verified once), not `PENDING`/`NEED_PASSWORD`. A `NEED_PASSWORD` row sees only
   invoices **it imported itself** (upload origin of the same owner), or nothing until the password is entered.
   Touches `CompanyAccessGuard` + list/detail/export queries. API only, no DB change.
2. **(Should)** `password_for`: use only rows whose login equals the engine's `gdt_username`; no cross-login fallback
   (engine). 
3. **(Decide, PO)** Whether a second user on the same MST needs the first user's consent / an invite. Today any
   holder of the GDT password can join — matches "proof by GDT login", but A is not told.

## Affected Repositories

wecms-api (1), engine `scan-captcha-project` (2). Web: none (or a message for `NEED_PASSWORD`). DB: NONE.

## Required Tests

API: user with `NEED_PASSWORD` row → invoice list/detail/file download of other origins → `WBE3002`/`WBE3005`;
`CONNECTED` → allowed; two owners same MST → both see the same invoices, tags separate.
Engine: `password_for` never returns another login's password.
