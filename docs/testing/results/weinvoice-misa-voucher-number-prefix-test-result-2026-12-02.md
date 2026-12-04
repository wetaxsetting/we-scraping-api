# WeInvoice — MISA Voucher Number Prefix Fix — Test Result

**Date:** 2026-12-02
**Type:** TEST RESULT
**Status:** PASS
**Repository:** we-scraping-api
**Related Record:** [MISA Voucher Number Loses the MV / BR Prefix — Fix](../../bugs/weinvoice-misa-voucher-number-prefix-fix-2026-12-02.md)

## Scope

`JournalEngine.voucherNo(Inv, String)` (new suffix-aware variant, prefix-preserving shortening) and
`JournalWorkbook.voucherNo(Doc, String)` used for the MISA split vouchers `-NK` / `-HH` / `-DV`.

## Environment

LOCAL (developer laptop), Java 21 (Gradle JDK `eclipse_adoptium-21`), Gradle `--offline`. No database needed.

## Code / Build Under Test

Branch: `sit` · Base commit: `9133e59` · Commit: NOT COMMITTED.

## Automated Tests

| Test / Command | Result | Evidence |
|---|---|---|
| `JournalEngineTest` on the **old** code (fix reverted, test adapted to the old signature) | FAIL (expected) | 14 tests, 1 failed: `misaSplitVoucherNumberKeepsPrefixNumberAndSuffix` |
| `JournalEngineTest` with the fix | PASS | 14 / 14 |
| `./gradlew test --offline --tests "com.kosign.wecms.domain.weinvoice.*"` | PASS | 306 tests, 0 failures (305 before + 1 new) |

Full suite (3,106+ tests) not re-run: the change is two pure static functions in `weinvoice.journal`, reached only from
`JournalService` export and `JournalWorkbook.misa`, both inside the WeInvoice package run above.

## Regression Tests

Did a regression test cover the original defect? **YES**

- Test file: `src/test/java/com/kosign/wecms/domain/weinvoice/journal/JournalEngineTest.java`
- Test case: `misaSplitVoucherNumberKeepsPrefixNumberAndSuffix`
- Original failure reproduced: purchase, template `1`, symbol `C26TCP`, number `12345678`, suffix `-NK` → old code
  `V1C26TCP-12345678-NK`; fixed `MVC26TCP-12345678-NK` (20 chars).
- Also pinned: a number that fits keeps the saved form (`BR1C26TCP-1234-DV`); no suffix → unchanged saved number;
  a 12-digit number keeps `MV` + number + suffix within 20; the existing 14-digit case now also asserts the `MV` prefix.
- Result: PASS

## Test Scenarios

| Scenario | Expected | Actual | Result |
|---|---|---|---|
| Split invoice, 8-digit number | prefix kept, template dropped, ≤ 20 | `MVC26TCP-12345678-NK` | PASS |
| Split invoice, short number | saved number + suffix | `BR1C26TCP-1234-DV` | PASS |
| Not split | saved number unchanged | `MV1C26TCP-12345678` | PASS |
| 12-digit number + suffix | `MV` + right of symbol/number + suffix, 20 chars | 20 chars, starts `MV`, ends `123456789012-HH` | PASS |

## API Verification

NOT APPLICABLE — no endpoint or contract change (only the voucher numbers inside the MISA files).

## Database Verification

NOT APPLICABLE — no DB change.

## Existing Failures

None in the WeInvoice package.

## New Failures

None.

## Not Tested

Importing a generated MISA ZIP into MISA (no MISA instance — unchanged limitation of the auto-journal record).

## Final Result

PASS

## Recommendation

READY FOR MANUAL COMMIT (the auto-journal itself still waits for the V5 / V6 DBA script on LOCAL / SIT).
