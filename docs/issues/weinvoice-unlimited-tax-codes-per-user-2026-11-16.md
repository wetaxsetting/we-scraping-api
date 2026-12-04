# WeInvoice: No Limit on Tax Codes per User by Default

**Date:** 2026-11-16
**Type:** ISSUE
**Current Work Classification:** ISSUE (business-rule change requested by the developer)
**Status:** READY FOR MANUAL COMMIT
**Approval Status:** NOT REQUIRED (developer request 2026-11-16: "bỏ giúp t giới hạn 5 MST cho 1 user chỗ nào?")
**Implementation Status:** COMPLETE · **Test Status:** PASS (unit)
**Repository:** wecms-api (`we-scraping-api`)
**Frontend record:** `we-scraping-web/docs/issues/weinvoice-unlimited-tax-codes-per-user-2026-11-16.md` (web repository)

## Problem

A user can connect at most 5 tax codes: `POST /companies` answers `WBE3004` at the 6th. The developer wants the limit
removed.

## Current Behavior

- `WeInvoiceProperties.maxCompanies` ← `wecms.weinvoice.max-companies` ← env `WECMS_WEINVOICE_MAX_COMPANIES`; blank or
  ≤ 0 falls back to `DEFAULT_MAX_COMPANIES = 5`.
- `CompanyService.create` (line ~130): `activeMsts(owner).size() >= maxCompanies` → `WBE3004`.
- `GET /companies` → `quota { used, max }`; `GET /me` → `max_companies`. The web shows "Đã dùng n/5 MST" and blocks
  the add button.
- Spec v1.0 `02` §3.1: "prototype: tối đa 5 — con số thương mại, cần chốt" (not a fixed rule).

## Expected Behavior

- Blank / ≤ 0 `WECMS_WEINVOICE_MAX_COMPANIES` = **no limit** (the new default). A positive value still caps.
- Unlimited: no `WBE3004`; `quota.max` and `max_companies` are `null` (the web reads null as "no limit").

## Scope

`WeInvoiceProperties`, `CompanyService`, `CompanyListResponse`, weinvoice `MeResponse`, tests, interface spec.

## Database Impact

NONE.

## Implementation

- `WeInvoiceProperties`: `DEFAULT_MAX_COMPANIES = 5` removed; `maxCompanies` blank / ≤ 0 → `null` (no limit), a positive
  value is kept.
- `CompanyService.requireQuota`: returns at once when `maxCompanies` is null (no `WBE3004`, no count query).
- `CompanyListResponse.Quota.max` and weinvoice `MeResponse.maxCompanies`: `Integer`, `null` = no limit.
- Interface spec: `quota.max` / `max_companies` nullable.
- LOCAL `.env.local` (gitignored, developer machine): `WECMS_WEINVOICE_MAX_COMPANIES=5` → blank, so this laptop
  follows the new default. Committed `.env.*.example` files were already keys-only (blank).

## Files Changed

`config/WeInvoiceProperties.java`, `service/CompanyService.java`, `dto/CompanyListResponse.java`, `dto/MeResponse.java`,
tests `WeInvoicePropertiesTest`, `CompanyServiceTest`, `WeInvoiceTestProps`, `interface-specification.md`, this record.

## API Impact

`GET /companies` `quota.max` and `GET /me` `max_companies` may be `null` (= no limit). `POST /companies` no longer
answers `WBE3004` unless a maximum is configured. Consumer: the web (frontend record above) reads null as no limit.

## Verification

### Automated Tests

- `./gradlew test --offline --tests "com.kosign.wecms.domain.weinvoice.*"` — PASS (25 classes, 202 tests).
  New: `CompanyServiceTest.noConfiguredMaximum_aUserWithManyTaxCodesCanStillAddOne_andTheQuotaHasNoMax` (20 active
  MSTs, a 21st is saved, `quota.max` null, no count query); `WeInvoicePropertiesTest.maxCompanies_blankOrNotPositiveMeansNoLimit_positiveIsKept`.
  The capped path keeps `quotaIsWbe3004WithoutCallingGdt` (max 2).

### Manual Verification

- `bootRun` + adding a 6th MST: NOT RUN — the backend was not running on this machine (2026-11-16); needs a restart to
  pick up the code and the cleared `.env.local` value.

## Known Limitations / Follow-up

- Servers whose environment sets `WECMS_WEINVOICE_MAX_COMPANIES` to a positive number keep that cap — clear it there.
- Spec v1.0 §3.1 called 5 a commercial figure to be decided; a per-plan limit would need its own design.
