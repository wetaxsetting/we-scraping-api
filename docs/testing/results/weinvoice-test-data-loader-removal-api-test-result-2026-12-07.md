# WeInvoice — Remove the Test-Data Loader (API) — Test Result

**Date:** 2026-12-07
**Type:** TEST RESULT
**Status:** PASS
**Repository:** wecms-api (+ engine `scan-captcha-project`)
**Related Record:** [WeInvoice — Remove the Test-Data Loader (API)](../../issues/weinvoice-test-data-loader-removal-2026-12-07.md)

## Scope

`POST /test-data/load`, `UploadService.loadTestData`, `WeInvoiceProperties.testDataEnabled`,
`MeResponse.testDataEnabled`, `EngineRequestService.TEST_DATA`, `WBE3018`, the `application.yml` / `.env*.example`
key removed; engine `TEST_DATA` handler removed.

## Environment

LOCAL only (unit tests, no DB, no engine run, no browser).

## Code / Build Under Test

API branch: `sit` · Commit: NOT COMMITTED. Engine branch: `main` · Commit: NOT COMMITTED.

## Automated Tests

| Test / Command | Result | Evidence |
|---|---|---|
| `./gradlew test --offline --tests "com.kosign.wecms.domain.weinvoice.*" --tests "…EndpointAuthorizationCoverageTest"` (JDK 21) | PASS | 342 tests, 0 failed |
| `./gradlew test --offline` (full suite) | 1 FAIL, pre-existing | 3,141 tests, 1 failed, 21 skipped |
| `python -X utf8 -m pytest tests -q -k "invoice or weinvoice or gdt_login or worker"` (engine) | PASS | 593 passed, 16 skipped |

## Regression Tests

Not a bug fix. `WeInvoicePropertiesTest.blankEnvValuesBindToDisabledModule` still binds a blank host `.env`
(the removed key no longer listed); `EndpointAuthorizationCoverageTest` passes without the endpoint. Reading
`nguon = 'test_data'` is unchanged and still covered by `InvoiceCodesTest` and `WeInvoiceNotificationRepositoryTest`.

## Existing Failures

`VatDeclarationLifecycleTest > create — required fields > sync accepts a period whose adjustments exceed its
revenue` — fails on clean `origin/sit` too (recorded in earlier WeInvoice test results).

## New Failures

None.

## Not Tested

- App start with a host `.env` that still has `WECMS_WEINVOICE_TEST_DATA_ENABLED`: NOT RUN (an unbound extra
  environment variable is ignored by Spring; no test).
- SIT / engine / browser: NOT RUN (deployment is manual).

## Final Result

PASS

## Recommendation

READY FOR MANUAL COMMIT
