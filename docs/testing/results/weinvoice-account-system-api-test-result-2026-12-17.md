# WeInvoice Account System (UI Spec v1.4 A2–A7, B, C, G5) — API Test Result

**Date:** 2026-12-17
**Type:** TEST RESULT
**Status:** PASS
**Repository:** wecms-api
**Related Record:** [weinvoice-account-system-2026-12-17.md](../../features/addon-service/weinvoice/weinvoice-account-system-2026-12-17.md)

## Scope

Sign-up with e-mail code, find ID, password reset, invitation, profile / change password / login history, e-mails
C1–C8, sub-accounts with per-MST permissions, `/me` role + perms.

## Environment

LOCAL (Windows, JDK 21 `eclipse_adoptium-21`), no database, no SMTP.

## Code / Build Under Test

Branch: `sit` · Commit: NOT COMMITTED (working tree) · Build: `./gradlew test --offline`

## Automated Tests

| Test / Command | Result | Evidence |
|---|---|---|
| `./gradlew compileJava compileTestJava --offline` | PASS | BUILD SUCCESSFUL |
| `./gradlew test --offline` (full suite) | PASS* | 3,193 tests, 1 failed, 21 skipped (*the failure is pre-existing, below) |
| `WeInvoiceAccountServiceTest` — signup, verify, resend wait, login lock 5 → 30 min, pending / stopped messages, reset, password reuse, change password revokes sessions | PASS | in the full run |
| `AccountRulesTest` — ID / password rules, masking | PASS | in the full run |
| `AuthCodesTest` — expiry, single use, 5 wrong tries | PASS | in the full run |
| `MailTemplatesTest` — C1–C8 in VI/EN/KO, no unresolved placeholder | PASS | in the full run |
| `SubAccountServiceTest` — create / update / lock / resend / delete, owner only | PASS | in the full run |
| `CompanyAccessGuardTest` (+4 G5 cases), `CompanyServiceTest`, `EndpointAuthorizationCoverageTest` | PASS | in the full run |

## Regression Tests

Not a bug fix. Existing WeInvoice service tests still pass with the new `requirePerm` checks (owner path unchanged).

## Database Verification

NOT RUN — V8 + `docs/sql/2026/add-weinvoice-account-system-2026-12-17.sql` not executed anywhere yet.

## Existing Failures

`VatDeclarationLifecycleTest > create — required fields > sync accepts a period whose adjustments exceed its revenue` —
fails on `origin/sit` without this change (recorded since 2026-11-05). Not related.

## New Failures

None.

## Not Tested

Real SMTP delivery; end-to-end against PostgreSQL; the C8 scheduled job firing at 09:00.

## Final Result

PASS

## Recommendation

READY FOR DBA (V8 + manual script), then READY FOR MANUAL COMMIT.
