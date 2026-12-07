# WeInvoice — v1.2 Prototype Gaps Fix — API Test Result

**Date:** 2026-12-02
**Type:** TEST RESULT
**Status:** PASS
**Repository:** we-scraping-api
**Related Record:** [UI Spec v1.2 Gaps Found Against the Prototype — Fix (API)](../../bugs/weinvoice-v1-2-prototype-gaps-fix-2026-12-02.md)

## Scope

F1, F5, F6, D2, D3, D4, D5, J4, J5 on the API side.

## Environment

LOCAL (developer laptop), Java 21 (Gradle JDK `eclipse_adoptium-21`), Gradle `--offline`. No database.

## Code / Build Under Test

Branch: `sit` · Base commit: `9133e59` · Commit: NOT COMMITTED.

## Automated Tests

| Test / Command | Result | Evidence |
|---|---|---|
| `./gradlew cleanTest test --offline` | 1 pre-existing failure | 3,130 tests, 1 failed, 21 skipped |
| WeInvoice package (from the same run) | PASS | 329 / 329 |

## Regression Tests

Did a regression test cover the original defect? **YES**

| Item | Test | Fail before |
|---|---|---|
| F1 | `LedgerCatalogServiceTest.importUpdateWithoutNatureKeepsStoredNatureAndNewAccountTakesParents`, `importUpdateWithoutNameKeepsStoredName`, `LedgerRulesTest.natureCodeRecognisesOnlyTheFourCodes` | by construction |
| F5 | `LedgerRulesTest.unchangedAliasIsNotRecheckedSoTheStandardCaiCanBeSaved`, `newOrRenamedUnitNameMustNotEqualAnotherUnitsAlias` | by construction |
| F6 | `LedgerRepositoryRenameTest` (3), `LedgerCatalogServiceTest.resetIsRefusedWhileRemovedAccountsAreStillReferenced` | by construction |
| D2 | `InvoiceDetailItemsReconcileTest` (2) | by construction |
| D3 | `InvoiceWorkbookTest.excel_v12_reconciledTaxFeePerLphiAndPriceDecimals` | by construction |
| D4 | `InvoiceQueryRepositoryTest.missingExchangeRateGivesNullVndRateNotOne` | by construction |
| D5 | `RenderedInvoicePdfTest` (4), `PackRepositoryRenderExtraTest` (4) | YES — 3 / 4 failed on a pass-through renderer |
| J4/J5 | `VatReconcilerTest.taxPctIsXmlBaseTimesRateAndFlagsSelfInconsistentXml`, `okSumComparesPerRateTotalsWithInvoiceTotals` | by construction |

"By construction": the test asserts a value the old code cannot produce (old SQL, old format, missing method / field);
not executed against the old code because the working tree was shared by parallel edits.

## Database Verification

NOT RUN — no database; SQL (rename of journal rules / voucher lines, render extras, missing-rate count) verified by
query-contract / mocked tests only.

## Existing Failures

`VatDeclarationLifecycleTest` "create — required fields › sync accepts a period whose adjustments exceed its revenue" —
recorded as failing on clean `origin/sit` before this work.

## New Failures

None.

## Not Tested

Real DB, running API, MISA import.

## Final Result

PASS

## Recommendation

READY FOR MANUAL COMMIT.
