# WeInvoice: Posting Rule Validity and Versioned Default Accounts (UI Spec v1.4 F4–F8, D4)

**Date:** 2026-12-16
**Type:** FEATURE
**Current Work Classification:** FEATURE
**Status:** READY FOR DBA
**Approval Status:** APPROVED (user, 2026-12-16: chose "Quy tắc định khoản F4–F8" as the next v1.4 block)
**Implementation Status:** COMPLETE (API) · **Test Status:** PASS (unit; not run against a live DB) · **DB:** script prepared, NOT executed
**Repository:** wecms-api (`we-scraping-api`) — frontend counterpart: `wecms-web` record
`docs/features/weinvoice/weinvoice-posting-rule-validity-2026-12-16.md` (web repository)

## Purpose

UI Spec v1.4 (`docs/WeInvoice_UI_Spec_v1.4/` of the scraping project), `00_THAY_DOI_v1.3_v1.4.md` §F4–F8 and D4, file 02
§3.25 (and §3.9b/c): posting rules and default accounts get a **validity period**, judged on the **invoice issue date**.

## Requirement (spec §3.25)

1. Each rule has **valid from – valid to** (day; blank = unbounded). Proposal considers only rules valid on the invoice issue
   date, then the first matching rule by priority. Rules without dates = all time (old results unchanged).
2. To ≥ from ("Ngày kết thúc phải sau ngày bắt đầu").
3. Editing a rule **already used** (present in a saved voucher) that changes conditions or accounts → the client asks:
   **Apply from X** (old rule ends X − 1; a new rule with the edit starts X, placed right under the old one) or **Edit for all
   time** (edit in place). Changing only dates / enabled flag, or a rule never used → edit in place.
4. Duplicate warning only when conditions match **and** periods overlap.
5. Validity filter of the rule table, relative to the viewed period: **Đang áp dụng** (overlaps, default) · Sắp áp dụng
   (starts after) · Hết hiệu lực (ends before) · Mọi hiệu lực.
6. "Lưu thành quy tắc" from a manual edit: valid from the first day of the viewed period.
7. **Default accounts** (6 cases) are stored as **versions** per MST {from, to, 6 account pairs}. Adding an MST creates the
   standard version (unbounded) (D4). Proposal uses the version valid on the issue date. Editing → **Apply from X** (current
   version ends X − 1, new version from X; X after the version start and inside it) or **Edit the selected version**.
   *Khôi phục mặc định* → back to one standard version.
8. Exported vouchers never change; unexported ones update when the user presses "Áp dụng" (§3.9a).
9. Page `/tax/journal-rules/` and the panel on the auto-journal screen share the data; the page pages 20 rows (web).

## Current System Behavior

Rules (`winv_jrnl_rule`, V6) have no dates; the first enabled matching rule by `sort_ord` wins for every invoice. Posting
defaults (`winv_acnt_dflt`, V5) are one set of 10 keys per MST (PK owner, MST, key). The chart + defaults are copied from
the standard the first time the MST's chart is read (`LedgerService.loadChart`), not when the MST is added.

## Scope

API: rule validity fields + validation + "apply from" split, overlap-aware duplicate check, usage flag, validity filter by
period, default-account versions (CRUD, split, restore), proposal engine choosing by issue date, D4 creation on add-MST.

## Out of Scope

Posting date as the validity basis (spec §4 row 11, pending PO); account system (A–C, G5).

## Database Impact

**YES — DDL on existing tables, no data removed.**

| Table | Change |
|---|---|
| `winv_jrnl_rule` | + `eff_from_dt`, `eff_to_dt` varchar(8) NULL (yyyyMMdd; NULL = unbounded → existing rules stay all-time) |
| `winv_acnt_dflt` | + `eff_from_dt` varchar(8) NOT NULL DEFAULT '00000000' (= from the beginning), `eff_to_dt` varchar(8) NULL; PK (owner_id, cmpn_mst, dflt_key) → (owner_id, cmpn_mst, eff_from_dt, dflt_key). Existing rows become each MST's single standard version |

- Schema of record: `src/main/resources/db/weinvoice/V7__winv_journal_validity.sql`.
- Manual DBA script: [`docs/sql/2026/add-weinvoice-posting-rule-validity-2026-12-16.sql`](../../../sql/2026/add-weinvoice-posting-rule-validity-2026-12-16.sql)
  (pre-check, one transaction, post-check, data-risk rollback).
- **Order:** run the script BEFORE deploying this backend (the new backend selects / inserts the new columns → `WBE_DB` on
  the auto-journal, chart-of-accounts and default screens without it). The old backend keeps working after the script.

## Database Execution Status

| Environment | Status |
|---|---|
| LOCAL | NOT EXECUTED |
| SIT (.13) | NOT EXECUTED — DBA |

## Testing Plan

Unit tests for validity selection, the apply-from split, overlap duplicate check, filter by period, version split / restore,
D4 creation; existing journal tests stay green.

## Investigation

- Proposal: `JournalEngine.propose` ← `JournalService.fresh/repropose` with `Ctx.rules()` / `Ctx.d()`; `matches` decides per line.
- Invoice date on `Inv.date()` is ISO (`to_char(ngay_lap, 'YYYY-MM-DD')`) → the validity check compares ISO strings.
- Voucher lines (`line_data`) are written by the global snake_case mapper → a line's rule is `rule_id` → "used" = any saved
  voucher line with that `rule_id`.
- Defaults: `LedgerRepository.defaults/saveDefaults/writeDefaults`; `seedChart` (first read) and the account rename
  (`saveAccount` updates `winv_acnt_dflt.acnt_cd` for every row) also touch them — both keep working across versions.

## Implementation

| Part | What |
|---|---|
| Rule model | `JournalModel.Rule` + `validFrom`, `validTo` (+ 15-arg constructor = all time, `validOn`, `withValidity`) |
| Engine | `JournalEngine.matches` rejects a rule not valid on the issue date — first match by priority among valid rules (§3.25) |
| Rules API | `RuleRequest` + `validFrom`, `validTo`, `applyFrom`; `RuleView` + `validFrom`, `validTo`, `used`. `saveRule`: to ≥ from (`WBE3050`); with `applyFrom` X on an existing rule → `JournalRepository.splitRule` (one transaction): old rule ends X − 1 (content unchanged), new rule = the edit from X to the requested / old end, placed right under; X must be after the old start and inside its period (`WBE3051`). Without `applyFrom` → in place. Duplicate copies the validity. `usedRuleIds` query |
| Default versions | `LedgerModel.DefaultVersion` / `DefaultVersionRequest` / `DefaultVersionsResponse`; `LedgerRepository.defaultVersions`, `saveDefaultVersions`, `defaults()` = version valid today; `LedgerService.defaultVersions`, `saveDefaultVersion` (in place, or split at X; error `apply_from`), `resetDefaults` = one standard version, old `saveDefaults` = edit today's version. Endpoints `GET/PUT /companies/{mst}/ledger/posting-default-versions` |
| Journal | `JournalService.Ctx.versions` + `defaultsAt(issueDate)` used by `fresh` / `repropose` |
| D4 | `CompanyService.create` seeds the standard chart + default version right after the MST is saved (`LedgerService.loadChart`, optional setter injection; a failure is logged, never blocks adding the MST) |
| Errors | `WBE3050`, `WBE3051` (EN / VI / KO) |

The duplicate warning (overlap only), the validity filter by period, "Lưu thành quy tắc" from the period start and the
20-row page are web behaviour (web record).

## Files Changed

- `journal/JournalModel.java`, `journal/JournalEngine.java`, `journal/JournalApi.java`
- `repository/JournalRepository.java`, `repository/LedgerRepository.java`
- `service/JournalService.java`, `service/LedgerService.java`, `service/CompanyService.java`
- `catalog/LedgerModel.java`, `controller/WeInvoiceLedgerController.java`
- `messages.properties`, `messages_vi.properties`, `messages_ko.properties`
- `db/weinvoice/V7__winv_journal_validity.sql` (new), `docs/sql/2026/add-weinvoice-posting-rule-validity-2026-12-16.sql` (new)
- Tests: `service/PostingRuleValidityTest.java` (8), `journal/RuleValidityMatchTest.java` (1)
- Docs: `interface-specification.md` (rules, posting-default versions, WBE3050–3051)

## API Impact

`POST /rules` accepts `valid_from`, `valid_to`, `apply_from`; `RuleView` returns `valid_from`, `valid_to`, `used`. New
`GET/PUT /ledger/posting-default-versions`. `PUT /ledger/posting-defaults` now edits the version valid today; `/reset` returns
to one version. Old callers keep working (new fields optional).

## Verification

### Automated Tests

`./gradlew test --offline` (JDK 21): **3 150 tests, 1 failure** — `VatDeclarationLifecycleTest` "sync accepts a period whose
adjustments exceed its revenue" (pre-existing on clean `origin/sit`). New: `PostingRuleValidityTest` 8/8 (validity
boundaries, view carries validity + used, apply-from split content / dates / order, in-place edit, `WBE3050` / `WBE3051`,
default-version split and in-place edit, `apply_from` refusal, journal picks the version by issue date),
`RuleValidityMatchTest` 1/1 (first match skips rules not valid on the issue date). Existing journal / ledger / company tests
pass unchanged.

### Test Scenarios

Not added to `test-scenarios.md` yet — add after the SIT run.

### Regression Review

Rules / defaults without dates behave exactly as before (all time). `seedChart`, account rename, usage counts work on the
widened table. `CompanyServiceTest` builds the service without the ledger (setter not called) → unchanged.

### Manual Verification

**Not run** — the V7 script has not been executed on any database and no backend runs on this machine.

## Result

API complete, unit-tested. **READY FOR DBA** (V7 script), then READY FOR MANUAL COMMIT / deploy.

## Test Evidence

[weinvoice-posting-rule-validity-test-result-2026-12-16.md](../../../testing/results/weinvoice-posting-rule-validity-test-result-2026-12-16.md)

## Known Limitations / Follow-up

- Validity basis = invoice issue date only (spec §4 row 11: posting date pending PO).
- "Used" = present in any saved voucher of the MST (any period), not per period.
- Usage counts on the chart screen count each default version separately.
