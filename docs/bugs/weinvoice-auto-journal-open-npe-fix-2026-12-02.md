# WeInvoice — Auto-Journal Open Fails on Ordinary Invoices (NPE) — Fix

**Date:** 2026-12-02
**Type:** BUG FIX
**Current Work Classification:** BUG
**Status:** READY FOR MANUAL COMMIT
**Repository:** we-scraping-api
**Approval Status:** APPROVED (user, 2026-12-02: "Sửa đi")
**Implementation Status:** COMPLETE
**Test Status:** PASS

Evidence: audit
[SIT Auto-Journal Screen Fails With WBE9999](../audits/modules/weinvoice-sit-auto-journal-wbe9999-audit-2026-12-02.md)
(root cause, read-only replay, DB evidence).

## Problem

SIT, Tự động hạch toán: `POST /api/v1/weinvoice/companies/{mst}/journal/open` answers WBE9999 for any period that
contains an ordinary invoice.

## Current Behavior

`JournalRepository.head` (line 139) throws `NullPointerException` (unboxing of the nested conditional
`tthai == 2 ? 1 : tthai == 3 ? 2 : null`) for every invoice that is neither a replacement nor an adjustment and whose
XML has no `tinh_chat`.

## Expected Behavior

Ordinary invoices load with no related invoice; replacement (tthai 2) / adjustment (tthai 3) without `tinh_chat` keep
related kind 1 / 2.

## Scope

`JournalRepository.head` only + a regression test.

## Out of Scope

Web (unchanged); deployment to SIT (manual).

## Proposed Implementation Plan

Assign `kind` without unboxing (`if / else if`).

## Testing Plan

New `JournalRepositoryInvoiceLoadTest` driving `invoices()` with a mocked `WeInvoiceDb` / `ResultSet`; must fail on the
current code. Then `./gradlew test --offline --tests "com.kosign.wecms.domain.weinvoice.*"` and the read-only replay of
1201496252 / 11-2026.

## Root Cause

Verified in the audit: Java types `cond ? 1 : (cond2 ? 2 : null)` as `int`; the inner `null` is unboxed.

## Implementation

`JournalRepository.head`: `kind` is assigned with `if (tthai == 2) kind = 1; else if (tthai == 3) kind = 2;`
(no conditional expression, so no unboxing); comment points to this record. As planned.

## Files Changed

- `src/main/java/com/kosign/wecms/domain/weinvoice/repository/JournalRepository.java`
- `src/test/java/com/kosign/wecms/domain/weinvoice/repository/JournalRepositoryInvoiceLoadTest.java` (new)

Not part of this fix (other uncommitted work in the tree): `CompanyService`, `WeInvoiceProperties`,
`CompanyListResponse`, `MeResponse`, their tests, interface-spec quota lines.

## API Impact

None to the contract; `/journal/open`, `/reprocess` stop failing.

## UI Impact

None (web unchanged).

## Database Impact

NONE.

## Integration Impact

None.

## Verification

### Automated Tests

- Test: `./gradlew cleanTest test --offline --tests "com.kosign.wecms.domain.weinvoice.*"`
- Result: PASS — 331 / 331 (329 existing + 2 new)

### Regression Test

Test file:          `src/test/java/com/kosign/wecms/domain/weinvoice/repository/JournalRepositoryInvoiceLoadTest.java`
Test case:          `ordinaryInvoiceWithoutTinhChatLoadsWithNoRelatedInvoice`, `replacementAndAdjustmentWithoutTinhChatTakeTheirKindFromTheStatus`
Behavior protected: an ordinary invoice loads with no related invoice; tthai 2 / 3 without `tinh_chat` → kind 1 / 2.
Both failed on the unfixed code with the SIT NPE (`JournalRepository.java:139`), pass after.

### Regression Review

- Areas checked: `head` is the only mapper for `invoices` / `invoicesById` (open, reprocess, originals); `kind`
  semantics unchanged (1 / 2 / null); grep — no other nested `? n : … : null` in WeInvoice main code.
- Result: no other caller affected.

### Manual Verification

- Environment: LOCAL, read-only replay against the shared engine DB (1201496252, 11-2026)
- Steps: `JournalService.open` with the fixed repository, session `default_transaction_read_only=on`
- Result: PASS — 51 invoices loaded, proposal reached the first voucher INSERT (refused only by the read-only session)
- SIT: NOT RUN — deployment is manual

## Test Evidence

Test result:
[Auto-Journal Open NPE Fix — Test Result](../testing/results/weinvoice-auto-journal-open-npe-test-result-2026-12-02.md)

Final test result:    PASS
Regression coverage:  PASS

## Result

Fixed in code; READY FOR MANUAL COMMIT. SIT needs the API redeployed, then Tự động hạch toán 11-2026 re-opened.

## Known Limitations / Follow-up

- The voucher write path was not exercised on a real DB (replay is read-only).
- After the SIT deploy the first open creates the Nháp vouchers of the period.
