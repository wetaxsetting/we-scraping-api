# WeInvoice — Remove the Test-Data Loader (API)

**Date:** 2026-12-07
**Type:** ISSUE
**Current Work Classification:** ISSUE
**Status:** READY FOR MANUAL COMMIT
**Repository:** wecms-api (+ engine `scan-captcha-project`)
**Approval Status:** APPROVED (user, 2026-12-07: "Xoá code test")
**Implementation Status:** COMPLETE
**Test Status:** PASS
**Evidence:** [web audit](../../../we-scraping-web/docs/audits/weinvoice-test-only-ui-removal-audit-2026-12-07.md) ·
[web record](../../../we-scraping-web/docs/issues/weinvoice-test-data-loader-removal-2026-12-07.md)

## Problem

The PO-prototype "Nạp bộ dữ liệu test" path (load the server's TestData folder) is still in the product. Real users
on `we-scraping.wetax.com.vn` see it because the host enables `WECMS_WEINVOICE_TEST_DATA_ENABLED`.

## Current Behavior

`POST /api/v1/weinvoice/test-data/load?company_mst=` queues an engine `TEST_DATA` request when
`WeInvoiceProperties.testDataEnabled` is true (`WBE3018` otherwise); `GET /me` returns `test_data_enabled`.

## Expected Behavior

No test-data endpoint, flag or `/me` field. Invoices already loaded that way (`list_raw.nguon = 'test_data'`,
`invoice_pdf.source_id = 'test_data'`) keep being treated as uploads (label, notifications, Bảng kê gốc).

## Scope

API: endpoint, `UploadService.loadTestData`, `WeInvoiceProperties.testDataEnabled`, `application.yml` key,
`.env*.example` key, `MeResponse.testDataEnabled`, `EngineRequestService.TEST_DATA`, `WBE3018` messages, docs.
Engine: `TEST_DATA` request handler + `WEINVOICE_TEST_DATA_DIR`.

## Out of Scope

Simulated (mock) screens; deleting invoices already loaded from TestData; the `winv_engn_rqst_chk01` CHECK
(still allows `TEST_DATA`, harmless, old rows keep it).

## Database Impact

NONE.

## Root Cause

A prototype acceptance tool (M14) shipped behind an environment flag that is on for the server.

## Implementation

- `WeInvoiceMailUploadController`: `POST /test-data/load` removed.
- `UploadService`: `loadTestData` removed, plus the now-unused `WeInvoiceProperties` dependency.
- `WeInvoiceProperties.testDataEnabled`, `application.yml` `test-data-enabled`, `WECMS_WEINVOICE_TEST_DATA_ENABLED`
  in the 5 `.env*.example` removed. A host `.env` that still sets it is harmless (nothing binds it).
- `MeResponse.testDataEnabled` / `MeService`: `/me` no longer returns `test_data_enabled`.
- `EngineRequestService.TEST_DATA` removed; `EngineRequestResponse` javadoc.
- `WBE3018` removed from `messages{,_ko,_vi}.properties`; marked retired (not reused) in the interface spec.
- Kept: `list_raw.nguon = 'test_data'` / `source_id = 'test_data'` handling (`InvoiceCodes`, `PackRepository`,
  `WeInvoiceNotificationRepository`) and the `winv_engn_rqst_chk01` CHECK.
- Engine `web/weinvoice_worker.py`: `TEST_DATA` dropped from `TYPES` and handlers; `do_test_data`, `_safe_import`,
  `_apply_codes`, `test_data_dir()` and the unused `csv` import removed; `.env.example` `WEINVOICE_TEST_DATA_DIR`,
  `scripts/register_queue_tasks.ps1` comment and `CLAUDE.md` updated. A `TEST_DATA` row still queued would no
  longer be claimed (none can be queued now).
- Docs: module `README.md`, `interface-specification.md`, `test-scenarios.md` T6.

## Files Changed

API: the 9 main files above, `application.yml`, 3 `messages*.properties`, 5 `.env*.example`, tests
`WeInvoicePropertiesTest`, `WeInvoiceTestProps`, `StoredFilesInvoiceLayoutTest`, `PartnerApiKeyFilterTest`,
`ScrapingClientTest`, `EndpointAuthorizationCoverageTest` (constructor arity / comment), docs.
Engine: `web/weinvoice_worker.py`, `.env.example`, `scripts/register_queue_tasks.ps1`, `CLAUDE.md`.

## API Impact

`POST /test-data/load` gone (404); `/me` without `test_data_enabled`. Only consumer was the web panel (removed).

## UI Impact

See the web record.

## Verification

API WeInvoice + authorization coverage: 342 tests PASS. Full suite: 3,141 tests, 1 pre-existing failure
(`VatDeclarationLifecycleTest`). Engine: 593 passed, 16 skipped.

## Test Evidence

Test result:
[WeInvoice — Remove the Test-Data Loader (API) — Test Result](../testing/results/weinvoice-test-data-loader-removal-api-test-result-2026-12-07.md)

Final test result: PASS

## Known Limitations / Follow-up

- SIT host `.env` may keep `WECMS_WEINVOICE_TEST_DATA_ENABLED`; it can be deleted any time (no effect).
- Invoices already loaded from TestData stay in the DB (separate decision).
