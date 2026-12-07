# WeInvoice — Invoice Access Requires a Verified GDT Login

**Date:** 2026-12-04
**Type:** BUG FIX (security)
**Current Work Classification:** BUG
**Status:** READY FOR MANUAL COMMIT
**Repository:** wecms-api (+ engine `scan-captcha-project/weinvoice_bridge.py`)
**Approval Status:** APPROVED — audit [weinvoice-shared-tax-code-across-users-audit-2026-12-04](../audits/modules/weinvoice-shared-tax-code-across-users-audit-2026-12-04.md)
**Implementation Status:** COMPLETE
**Test Status:** PASS

## Problem

Invoice access for an MST was granted by any non-deleted `winv_cmpn_infm` row of the user, whatever its status.
"Thêm MST … và nhập" (upload adopt) creates a `NEED_PASSWORD` row with no GDT login, so any partner holding one
invoice of company A could read every invoice A had synced.

Second (engine): `password_for(mst, login)` fell back to the password of **another** GDT login of the same MST.

## Expected Behavior

1. Data of an MST (invoices, files, exports, dashboard, journal, ledger, VAT, sync, uploads, notifications per MST)
   only for a row whose GDT login has succeeded at least once: `conn_stts IN ('CONNECTED','ERROR','EXPIRED')`.
   A `NEED_PASSWORD` row may still be managed (enter password, label, delete) but sees no data until the password
   is accepted.
2. Engine uses only the password stored for the same GDT login.
3. Unchanged by decision: several users may hold the same MST after passing the GDT login; one shared copy.

## Scope

`CompanyAccessGuard` (+ callers that manage the row itself), `CompanyConnectionRepository`, new error code;
`weinvoice_bridge.password_for`.

## Out of Scope

Partner API (`/api/partner/v1`, server-to-server API key — no per-user row). Web: no change needed.

## Database Impact

NONE.

## Root Cause

Verified (audit, Findings): `CompanyAccessGuard.requireCompany` / `ownedMsts` and the `EXISTS` sub-queries of
`requireInvoice` / `visibleInvoiceIds` tested only `owner_id` + `del_yn = 'N'`. `UploadService.adopt` →
`CompanyService.addPending` writes such a row (`NEED_PASSWORD`) with no GDT login. Engine: `password_for` used
the login only to sort, so it returned another login's password when the matching one was absent.

## Implementation

API:
- `CompanyConnectionRepository`: `VERIFIED_SQL` = `c.conn_stts IN ('CONNECTED', 'ERROR', 'EXPIRED')`,
  `verifiedMsts(ownerId)`, `CompanyRow.verified()`. ERROR / EXPIRED stay verified: the engine sets them only on a
  row that was CONNECTED, and the user must still see the data while fixing the password.
- `CompanyAccessGuard`: new `requireOwnRow` (old behaviour, for managing the row only); `requireCompany` adds
  `WBE3049` when not verified; `ownedMsts` → `verifiedMsts`; both invoice-id SQLs carry the status filter, so a
  foreign or unverified invoice keeps answering `WBE3005`.
- `CompanyService.changePassword` / `patch` / `delete` → `requireOwnRow` (entering the password is how a
  `NEED_PASSWORD` row becomes verified).
- `MailboxService` ONE scope → `WBE3049` for an unverified MST.
- `WBE3049` in `messages.properties` (EN), `_vi`, `_ko`.

Engine (`scan-captcha-project/weinvoice_bridge.py`): `password_for` filters
`COALESCE(c.gdt_user_id, c.cmpn_mst) = %s`; no fallback to another login.

## Files Changed

- `src/main/java/com/kosign/wecms/domain/weinvoice/common/CompanyAccessGuard.java`
- `src/main/java/com/kosign/wecms/domain/weinvoice/repository/CompanyConnectionRepository.java`
- `src/main/java/com/kosign/wecms/domain/weinvoice/service/CompanyService.java`
- `src/main/java/com/kosign/wecms/domain/weinvoice/service/MailboxService.java`
- `src/main/resources/messages.properties`, `messages_vi.properties`, `messages_ko.properties`
- Tests: `CompanyAccessGuardTest`, `CompanyServiceTest`, `MailboxServiceTest`
- Docs: this record, the audit, [test-scenarios.md](../features/addon-service/weinvoice/test-scenarios.md) C6–C8,
  the test result
- Engine repo: `weinvoice_bridge.py`, `tests/test_weinvoice_bridge.py`

## API Impact

New error `WBE3049` (business error, HTTP 200 envelope) on every MST-scoped endpoint for a row that never logged
in. Response shapes unchanged. `GET /companies` still lists the row with status `need_password`.

## UI Impact

None in code. The web shows the `WBE3049` message from the envelope ("MST … chưa kết nối Cục Thuế. Nhập mật khẩu
Cục Thuế của MST này để xem hoá đơn.").

## Integration Impact

Engine picks the password of the exact GDT login; a login with no stored password now reports "thiếu mật khẩu"
instead of trying another login's password (which Thuế rejected and blocked).

## Verification

### Automated Tests

- Test: `./gradlew test --offline --tests "com.kosign.wecms.domain.weinvoice.*"` — Result: PASS (340/340)
- Test: `./gradlew test --offline` — Result: 3,141 run, 1 pre-existing failure (`VatDeclarationLifecycleTest`)
- Test: engine `pytest tests -k "invoice or weinvoice or gdt_login or worker"` — Result: PASS (593, 16 skipped)

### Regression Review

- Areas checked: every `guard.requireCompany` / `ownedMsts` caller (invoices, files, exports, dashboard, journal,
  ledger, VAT, sync, uploads, notifications); only the 3 row-management calls in `CompanyService` moved to
  `requireOwnRow`. Upload adopt still creates the row and imports the file — Result: unit tests green.

### Manual Verification

- Environment: none — NOT RUN (no SIT deployment yet).

## Test Evidence

Test result:
[WeInvoice — Invoice Access Requires a Verified GDT Login — Test Result](../testing/results/weinvoice-unverified-tax-code-access-test-result-2026-12-04.md)

Final test result: PASS
Regression coverage: PASS

## Result

Code + tests + docs done. Nothing committed.

## Known Limitations / Follow-up

- An invoice imported through upload adopt for an MST the user has not connected is hidden until the GDT password
  is entered (the user decided data access needs a verified login).
- Mailbox ALL scope and engine-side mail attachment matching unchanged.
- Partner API unchanged (server-to-server key).
- If the user's default MST is a `NEED_PASSWORD` row, MST-scoped screens show `WBE3049` until the password is set.
