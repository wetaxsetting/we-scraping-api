# WeInvoice — Chart of Accounts, Catalogue and Auto Journal v1.2 (API) — Test Result

**Date:** 2026-12-02
**Type:** TEST RESULT
**Status:** PARTIAL
**Repository:** we-scraping-api
**Related Record:** [Chart of Accounts and Item Catalogue (parts F–G)](../../features/addon-service/weinvoice/weinvoice-ledger-catalog-v1-2-2026-12-02.md) ·
[Auto Journal rebuilt (part E)](../../features/addon-service/weinvoice/weinvoice-auto-journal-v1-2-2026-12-02.md)

Web counterparts: `we-scraping-web/docs/testing/results/weinvoice-ledger-catalog-v1-2-web-test-result-2026-12-02.md`,
`we-scraping-web/docs/testing/results/weinvoice-auto-journal-v1-2-web-test-result-2026-12-02.md`.

## Scope

New packages `weinvoice/catalog/` and `weinvoice/journal/`, repositories `LedgerRepository`, `ItemCatalogRepository`,
`JournalRepository`, services `LedgerService`, `ItemCatalogService`, `JournalService`, controllers
`WeInvoiceLedgerController`, `WeInvoiceJournalController`, messages `WBE3045`–`WBE3047`, scripts `V5__winv_ledger_catalog.sql`,
`V6__winv_journal.sql`.

## Environment

LOCAL (developer laptop), Java 21 (Gradle JDK `eclipse_adoptium-21`), Gradle `--offline`. No database.

## Code / Build Under Test

Branch: `sit` · Base commit: `b97c8dc` · Commit: NOT COMMITTED.

## Automated Tests

| Test / Command | Result | Evidence |
|---|---|---|
| `JournalEngineTest` (voucher no, line class, rule match + specificity, proposal: goods / service / discount / fee / promotion / no-XML / adjustment, merge keeping hand edits) | PASS | 13 / 13 |
| `VatReconcilerTest` (match / round / abnormal, largest-remainder allocation, total mismatch) | PASS | 8 / 8 |
| `JournalServiceTest` (open creates drafts, status, exported lock + unlock, reprocess modes, bulk account, rule order, export marks exported, unknown voucher → WBE3046) | PASS | 14 / 14 |
| `LedgerRulesTest` (number / parent / prefix validation, cascade stop, leaf-only defaults) | PASS | 9 / 9 |
| `LedgerCatalogServiceTest` (seed on first open, delete in use refused, import add / update, groups / units / items, code generation, type change keeps hand-edited accounts) | PASS | 15 / 15 |
| `CatalogWorkbookTest` (chart / items / units XLSX) | PASS | 3 / 3 |
| `./gradlew test --offline --tests "com.kosign.wecms.domain.weinvoice.*"` | PASS | 40 classes, 305 tests, 0 failures |
| `EndpointAuthorizationCoverageTest` (both new controllers on the WeInvoice allow-list) | PASS | part of the full run |
| `./gradlew test --offline` (full suite) | 1 FAIL (pre-existing) | 3,106 tests, 1 failure: `VatDeclarationLifecycleTest$Create` |

## API Verification

| Check | Result |
|---|---|
| Endpoints, request / response shapes, error codes documented in `interface-specification.md` | PASS (doc review against the controllers) |
| Wire casing (global SNAKE_CASE, no `@JsonProperty`) | PASS (code review) |
| Web client against these paths | PASS — `we-scraping-web` `journal.api.test.ts` 11 / 11 (mocked transport) |
| Calls against a running API | NOT RUN — needs V5 / V6 on a DB |

## Database Verification

| Check | Result |
|---|---|
| `V5__winv_ledger_catalog.sql`, `V6__winv_journal.sql` executed on LOCAL / SIT | NOT RUN — manual DBA step, not run by tooling |
| Repository SQL against real tables | BLOCKED — depends on V5 / V6 |
| DBA runner `docs/sql/2026/create-weinvoice-ledger-catalog-journal-tables-2026-12-02.sql` parses (PostgreSQL grammar via `pglast` 8.4: 67 statements; both `DO` blocks as PL/pgSQL); every V5 / V6 statement present verbatim; expected column counts read from the DDL | PASS (static only) |

## Security / Permission Verification

Every handler resolves `{mst}` through `CompanyAccessGuard` (owner + active tax code) before any read / write, like the
other WeInvoice controllers (service tests run with the guard mocked). Engine tables are read only.

## Existing Failures

`VatDeclarationLifecycleTest$Create` — fails on the unmodified base too (already recorded in earlier WeInvoice test-result
records); unrelated to this change.

## New Failures

None.

## Not Tested

- Any run against PostgreSQL (V5 / V6 not applied) and any end-to-end UI run.
- Importing the generated MISA ZIP into MISA itself (no MISA instance).

## Final Result

PARTIAL — unit / service tests PASS; DB-backed and end-to-end checks blocked on V5 / V6.

## Recommendation

READY FOR DBA (V5 then V6) → manual check on LOCAL / SIT → READY FOR MANUAL COMMIT.
