# WeInvoice — Auto-Journal Open NPE Fix — Test Result

**Date:** 2026-12-02
**Type:** TEST RESULT
**Status:** PASS
**Repository:** we-scraping-api
**Related Record:** [Auto-Journal Open Fails on Ordinary Invoices (NPE) — Fix](../../bugs/weinvoice-auto-journal-open-npe-fix-2026-12-02.md)

## Scope

`JournalRepository.head` — related-invoice kind of an invoice without `tinh_chat`.

## Environment

LOCAL (developer laptop), Java 21 (Gradle JDK `eclipse_adoptium-21`), Gradle `--offline`. Replay against the shared
engine database through a **read-only** session (`default_transaction_read_only=on`).

## Code / Build Under Test

Branch: `sit` · Base commit: `fff7ada` · Commit: NOT COMMITTED. The working tree also holds someone else's uncommitted
unlimited-MST change (`CompanyService`, `WeInvoiceProperties`, …); the package run below includes it.

## Automated Tests

| Test / Command | Result | Evidence |
|---|---|---|
| `./gradlew test --offline --tests "*JournalRepositoryInvoiceLoadTest*"` on the **unfixed** code | FAIL (expected) | 2 / 2 failed, `NullPointerException` at `JournalRepository.head(JournalRepository.java:139)` — same stack as SIT |
| `./gradlew cleanTest test --offline --tests "com.kosign.wecms.domain.weinvoice.*"` after the fix | PASS | 331 tests, 0 failures, 0 errors, 0 skipped (329 existing + 2 new) |

## Regression Tests

Did a regression test cover the original defect? **YES**

- Test file: `src/test/java/com/kosign/wecms/domain/weinvoice/repository/JournalRepositoryInvoiceLoadTest.java`
- Test cases: `ordinaryInvoiceWithoutTinhChatLoadsWithNoRelatedInvoice`,
  `replacementAndAdjustmentWithoutTinhChatTakeTheirKindFromTheStatus`
- Original failure reproduced: yes (both failed with the SIT NPE before the fix); both pass after.

## Database Verification

Read-only replay of `JournalService.open("1201496252", 2026-11-01 … 2026-11-30)` with the fixed repository (throw-away
worktree, removed afterwards):

| Step | Before fix | After fix |
|---|---|---|
| Load invoices of the period | NPE at line 139 | 51 invoices loaded |
| Propose vouchers (`ensure`) | not reached | reached the first `INSERT INTO winv_jrnl_vchr` |
| Write | — | refused by PostgreSQL: "cannot execute INSERT in a read-only transaction" (expected; nothing written) |

## Not Tested

- Writing the vouchers and the rest of `open` (`view`) on a real DB — the replay is read-only by design.
- SIT: not deployed (manual); the screen must be re-checked after deployment.

## Existing Failures

None in the WeInvoice package.

## New Failures

None.

## Final Result

PASS

## Recommendation

READY FOR MANUAL COMMIT.
