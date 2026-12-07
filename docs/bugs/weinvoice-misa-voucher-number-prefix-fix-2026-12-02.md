# WeInvoice — MISA Voucher Number Loses the MV / BR Prefix — Fix

**Date:** 2026-12-02
**Type:** BUG FIX
**Current Work Classification:** BUG
**Status:** READY FOR MANUAL COMMIT
**Repository:** we-scraping-api
**Approval Status:** APPROVED (user, 2026-12-02: "Sửa M1")
**Implementation Status:** COMPLETE
**Test Status:** PASS

Evidence: audit [Auto Journal v1.2 spec coverage](../audits/modules/weinvoice-auto-journal-v1-2-spec-coverage-audit-2026-12-02.md),
item M1. Feature record: [Auto Journal v1.2](../features/addon-service/weinvoice/weinvoice-auto-journal-v1-2-2026-12-02.md).

## Problem

UI Spec v1.2 §3.9a: voucher number = `MV` (purchase) / `BR` (sales) + template + symbol + `-` + invoice number without
leading zeros, **at most 20 characters** (MISA limit). §3.18: a mixed invoice is split into vouchers ending `-NK` /
`-HH` / `-DV`.

`JournalWorkbook.voucherNo(vno, suffix)` appends the suffix to the saved number and, when the result is longer than 20,
keeps the **last** 20 characters — the `MV` / `BR` prefix is cut first. `JournalEngine.voucherNo` has the same last-resort
cut (only reached with invoice numbers of 12+ digits).

## Current Behavior

Purchase invoice, template `1`, symbol `C26TCP`, number `12345678`, mixed (stock + service):
saved number `MV1C26TCP-12345678` (18) → MISA `-NK` row gets `V1C26TCP-12345678-NK` (prefix broken).
Any split invoice with an 8-digit number (and a template digit) is affected.

## Expected Behavior

Within 20 characters, always keep the `MV` / `BR` prefix, the invoice number and the suffix. Shorten in the same order
the engine already uses: drop the template digit first; only if still too long, cut the left of the symbol.
Numbers that already fit stay exactly as saved (exported vouchers keep their number).

## Scope

`JournalEngine.voucherNo` (add a suffix-aware variant, prefix-preserving last resort) and `JournalWorkbook` MISA call site.

## Out of Scope

Other export formats (no suffix there), DB, web.

## Root Cause (verified)

`JournalWorkbook.voucherNo` (line 380) and `JournalEngine.voucherNo` (line 76) shorten with
`s.substring(s.length() - 20)`, which removes characters from the left — the prefix — instead of from the template /
symbol part.

## Proposed Implementation Plan

`JournalEngine.voucherNo(Inv, String suffix)`: try prefix + template + symbol + `-` + number + suffix; then without the
template; then prefix + right part of (symbol + `-` + number) + suffix. `voucherNo(Inv)` = `voucherNo(inv, "")`.
`JournalWorkbook`: use the saved number + suffix when it fits, else `JournalEngine.voucherNo(inv, suffix)`.

## Testing Plan

`JournalEngineTest`: 8-digit split case keeps `MV`, ≤ 20; 14-digit number keeps `MV`; existing cases unchanged.
Run `./gradlew test --offline --tests "com.kosign.wecms.domain.weinvoice.*"`.

## Implementation

- `JournalEngine.voucherNo(Inv, String suffix)` (new): prefix + template + symbol + `-` + number + suffix; over 20 →
  without the template; still over 20 → prefix + right part of (symbol + `-` + number) + suffix. `voucherNo(Inv)` now
  calls it with `""` — same result as before for every number of ≤ 11 digits (the old last-resort cut is the only change).
- `JournalWorkbook.voucherNo(Doc, String)` replaces `voucherNo(String, String)`: saved number + suffix when it fits
  (unchanged, so an exported voucher keeps its number), otherwise `JournalEngine.voucherNo(inv, suffix)`.
- `JournalWorkbook.misa` passes the `Doc`.

Actual vs plan: as planned.

## Files Changed

- `src/main/java/com/kosign/wecms/domain/weinvoice/journal/JournalEngine.java`
- `src/main/java/com/kosign/wecms/domain/weinvoice/journal/JournalWorkbook.java`
- `src/test/java/com/kosign/wecms/domain/weinvoice/journal/JournalEngineTest.java`

(Other modified files in the working tree — `CompanyService`, `WeInvoiceProperties`, `CompanyListResponse`, `MeResponse`,
their tests, `interface-specification.md` quota lines — are someone else's uncommitted work, not part of this fix.)

## API Impact

None (file content only).

## UI Impact

None.

## Database Impact

NONE.

## Integration Impact

MISA import files: voucher numbers of split invoices with long numbers change from the broken form to the correct one.

## Verification

### Automated Tests

- Test: `JournalEngineTest.misaSplitVoucherNumberKeepsPrefixNumberAndSuffix` — FAIL on the old code, PASS with the fix;
  `./gradlew test --offline --tests "com.kosign.wecms.domain.weinvoice.*"` → 306 / 306.
- Result: PASS

### Regression Test

Test file:          src/test/java/com/kosign/wecms/domain/weinvoice/journal/JournalEngineTest.java
Test case:          misaSplitVoucherNumberKeepsPrefixNumberAndSuffix
Behavior protected: a MISA split voucher number keeps `MV`/`BR`, the invoice number and the suffix within 20 characters;
                    numbers that fit stay as saved.

### Regression Review

- Areas checked: `JournalService` (saves `voucherNo(inv)` — unchanged output for ≤ 11-digit numbers), listing / general /
  FAST exports (use the saved number, no suffix — untouched), MISA rows (only caller of the changed workbook function).
- Result: no other caller.

### Manual Verification

- Environment: LOCAL
- Steps: none — needs V5 / V6 applied and MISA.
- Result: NOT RUN

## Test Evidence

Test result:
[MISA Voucher Number Prefix Fix — Test Result](../testing/results/weinvoice-misa-voucher-number-prefix-test-result-2026-12-02.md)

Final test result:    PASS
Regression coverage:  PASS

## Result

Fixed in code; READY FOR MANUAL COMMIT.

## Known Limitations / Follow-up

- A 12+ digit invoice number with a split still loses the left of the symbol (prefix, number, suffix are kept) — no real
  invoice numbers that long.
- MISA template itself still not verified (audit item M2).
