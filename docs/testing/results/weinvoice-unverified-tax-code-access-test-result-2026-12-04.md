# WeInvoice — Invoice Access Requires a Verified GDT Login — Test Result

**Date:** 2026-12-04
**Type:** TEST RESULT
**Status:** PASS
**Repository:** we-scraping-api (+ engine `scan-captcha-project`)
**Related Record:** [WeInvoice — Invoice Access Requires a Verified GDT Login](../../bugs/weinvoice-unverified-tax-code-access-fix-2026-12-04.md)

## Scope

- API: `CompanyAccessGuard.requireCompany` / `ownedMsts` / `requireInvoice` / `visibleInvoiceIds` accept only a
  verified row (`CONNECTED` / `ERROR` / `EXPIRED`); new `requireOwnRow` for managing the row; `WBE3049`;
  `MailboxService` ONE scope.
- Engine: `weinvoice_bridge.password_for` filters on the same GDT login.

## Environment

LOCAL only (unit tests, no DB, no engine, no browser).

## Code / Build Under Test

API branch: `sit` · Commit: NOT COMMITTED. Engine branch: `main` · Commit: NOT COMMITTED.

## Automated Tests

| Test / Command | Result | Evidence |
|---|---|---|
| `./gradlew test --offline --tests "com.kosign.wecms.domain.weinvoice.*"` (JDK 21) | PASS | 340 tests, 0 failed, 0 skipped |
| `./gradlew test --offline` (full suite) | 1 FAIL, pre-existing | 3,141 tests, 1 failed, 21 skipped — see Existing Failures |
| `python -X utf8 -m pytest tests/test_weinvoice_bridge.py -q` (engine) | PASS | 17 passed |
| `python -X utf8 -m pytest tests -q -k "invoice or weinvoice or gdt_login or worker"` (engine) | PASS | 593 passed, 16 skipped |

## Regression Tests

**Did a regression test cover the original defect? YES**

| Defect | Test file | Test case | Result |
|---|---|---|---|
| Upload-added `NEED_PASSWORD` row opened the MST's data | `src/test/java/com/kosign/wecms/domain/weinvoice/common/CompanyAccessGuardTest.java` | `rowAddedFromAnUploadWithoutPasswordGivesNoDataAccess`, `rowsThatLoggedInOnceKeepAccessPendingDoesNot`, `ownedMstsAreOnlyVerifiedOnes`, `invoiceChecksRequireAVerifiedRowInSql`, `verifiedFlagMatchesTheSqlFilter` | PASS |
| Mailbox scoped to an unverified MST | `src/test/java/com/kosign/wecms/domain/weinvoice/service/MailboxServiceTest.java` | `mailboxForAnUnverifiedTaxCodeIsRefused` | PASS |
| Entering the password must still work on a `NEED_PASSWORD` row | `src/test/java/com/kosign/wecms/domain/weinvoice/service/CompanyServiceTest.java` | `passwordCanBeEnteredForARowAddedWithoutPassword` | PASS |
| Engine took another GDT login's password | `tests/test_weinvoice_bridge.py` (engine) | `test_password_for_never_takes_another_logins_password`, `test_password_for_blank_login_means_the_mst` | PASS; the first one fails on the old code (checked) |

The guard tests cannot fail-before in the usual way: the old `CompanyAccessGuard` has no `requireOwnRow` and no
status check, so the new `WBE3049` assertions have nothing to pass against on the old code.

## Test Scenarios

Scenarios C6–C8 in [test-scenarios.md](../../features/addon-service/weinvoice/test-scenarios.md), covered by the
unit tests above.

## Security / Permission Verification

- Only SQL text of `requireInvoice` / `visibleInvoiceIds` is asserted (query-contract style); the filter was not
  run against PostgreSQL.
- Partner API (`/api/partner/v1`) unchanged by decision (server-to-server API key, no per-user row).

## Existing Failures

`VatDeclarationLifecycleTest > create — required fields > sync accepts a period whose adjustments exceed its
revenue` — fails on clean `origin/sit` too (recorded in earlier WeInvoice test results). Not caused by this change.

## New Failures

None.

## Not Tested

- Real DB / engine / browser: NOT RUN (deployment is manual).
- Web: no code change; the screen shows the `WBE3049` message from the API envelope — NOT RUN in a browser.

## Final Result

PASS

## Recommendation

READY FOR MANUAL COMMIT
