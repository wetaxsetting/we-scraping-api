# WeInvoice — UI Spec v1.2 Gaps Found Against the Prototype — Fix (API)

**Date:** 2026-12-02
**Type:** BUG FIX
**Current Work Classification:** BUG
**Status:** READY FOR MANUAL COMMIT
**Repository:** we-scraping-api
**Approval Status:** APPROVED (user, 2026-12-02: "Sửa F1, F3, F4", then "sửa tất cả phù hợp vs prototype")
**Implementation Status:** COMPLETE
**Test Status:** PASS

Evidence: audit
[v1.2 full re-check against the prototype](../audits/modules/weinvoice-v1-2-full-recheck-against-prototype-audit-2026-12-02.md).
Web side: `we-scraping-web/docs/bugs/weinvoice-v1-2-prototype-gaps-fix-2026-12-02.md`.

## Problem

The audit found 17 places where the built WeInvoice differs from UI Spec v1.2 / its prototype (items D1–D5, J1–J5,
F1–F7). The user approved fixing them to match the prototype.

## Scope (API side)

| Item | Planned change |
|---|---|
| F1 | Account import "update": keep the stored nature when the file has no valid Tính chất; a new account takes its parent's nature (`LedgerService`, `LedgerRules.normalize`) |
| F2 | Return item change history so the Items screen footer can show it (`LedgerModel.Item` / detail endpoint) |
| F5 | Unit name/alias uniqueness checked only for names/aliases that changed, both directions (unit name vs other aliases, alias vs other names/aliases) — so the standard "Cái" (alias "Chiếc", same as the prototype seed) stays editable |
| F6 | Renaming an account number also moves it in journal rules and saved vouchers (not exported); restore-standard must not leave items / defaults / rules pointing at deleted accounts |
| D2, D3, J4, J5 | One reconciled line-tax source (§3.14, `VatReconciler`) for the invoice detail API, the Excel "Chi tiết" sheet and the journal recon; detail API returns `TLCKhau` %, per-rate XML-tax self check (XML tax vs base × rate) and the LTSuat sum flag |
| D3 | Excel "Chi tiết": one fee line per `LPhi`; Đơn giá up to 6 decimals |
| D4 | Foreign-currency invoice with no rate: not counted 1:1 in VND totals / KPIs; flagged |
| D5 | Server-rendered invoice copy (`RenderedInvoicePdf`, `_BAN-THE-HIEN`): fee table, CK total, "Thay thế / Điều chỉnh cho" line, like the web copy |

## Out of Scope (needs a decision — not in the prototype as working code)

- **J1 TT133 regime:** the prototype selector calls a stub; v1.2 F ships only the TT99 chart (233 accounts) and TT133
  postings (6421 / 6422) do not exist in it → needs a TT133 chart decision from PO.
- **J2 MST status at invoice date:** the prototype shows **simulated** data (`jn.mst.sim`); real data needs a lookup
  source (tracuunnt.gdt.gov.vn) → separate task.
- **M2:** importing the MISA file into MISA (no MISA instance).
- M1 (already fixed, uncommitted) is not touched.

## Testing Plan

Regression tests per item in `src/test/java/com/kosign/wecms/domain/weinvoice/**`; run
`./gradlew test --offline --tests "com.kosign.wecms.domain.weinvoice.*"`.

## Root Cause (verified)

| Item | Cause |
|---|---|
| F1 | Import passed `r.nature()` straight through; `LedgerRules.normalize` turned null into "D" |
| F5 | `validateUnit` rechecked every alias on each save (seed "Cái" has alias "Chiếc", also a unit); a new unit name was never checked against other units' aliases |
| F6 | Rename updated only posting defaults and items; restore-standard ignored references |
| D2 | Detail `items[].tax_amount` = raw XML line tax; no reconcile verdict; `TLCKhau` not returned |
| D3 | Excel line tax = XML value; fees always one row from the total; Đơn giá `#,##0.00` |
| D4 | Conversion `COALESCE(NULLIF(raw_rate,0),1)` counted a foreign amount without a rate 1:1 |
| D5 | `RenderedInvoicePdf` never received fee lines, CK total or the related invoice |
| J4/J5 | `VatReconciler` produced no per-rate XML self check and no LTSuat sum flag |

## Implementation

Paths under `src/main/java/com/kosign/wecms/domain/weinvoice/`.

- **F1** `catalog/LedgerRules.natureCode()` (D/C/B/N or null); `service/LedgerService.importAccounts`: missing / invalid
  nature keeps the stored one; a new account takes its parent's nature ("D" only without a parent); blank name / parent
  keep the stored value.
- **F5** `LedgerRules.validateUnit`: names always unique; a new or renamed name must not equal another unit's alias;
  aliases the unit already had are not re-checked, new ones are cross-checked as before. Seed unchanged (same as prototype).
- **F6** `repository/LedgerRepository`: rename also updates `winv_jrnl_rule` (`main_acnt_cd`, `cntr_acnt_cd`,
  `vat_acnt_cd`) and `line_data` debit/credit of vouchers with `stat_cd <> 'EXPORTED'`; both skipped when the V6 tables do
  not exist (`to_regclass`). `LedgerService.reset`: refused with **WBE3048** (new; `messages.properties`, `_ko`, `_vi`)
  listing accounts outside the standard chart that are still referenced.
- **D2** `dto/InvoiceDetail`: `vat` (`VatReconciler.Result`), `items[].tax_xml`, `items[].discount_rate`;
  `service/InvoiceQueryService` runs `VatReconciler.check(inv, SRC_XML)` (new dependency `JournalRepository`) and sets
  `items[].tax_amount` to the reconciled allocation (0 for untaxed lines).
- **D3** `service/InvoiceWorkbook`: line tax = reconciled allocation; one fee row per `LPhi`; Đơn giá up to 6 decimals
  (`#,##0.######`); `InvoiceExportService` loads the reconciler input in chunks of 5,000.
- **D4** `repository/InvoiceQueryRepository`: `vnd_rate` NULL for a foreign invoice without a rate (left out of VND
  sums); per-currency `missing_rate` count; detail `total_vnd` null in that case.
- **D5** `repository/PackRepository.renderExtras` (fees, fee total, trade discount, related invoice — same rules as
  `InvoiceQueryService.related`); `service/RenderedInvoicePdf`: yellow "Thay thế cho / Điều chỉnh cho" line, fee table,
  fee and CK totals, price / quantity up to 6 decimals; `PdfPackJobService` passes the extras.
- **J4/J5** `journal/VatReconciler`: `RateCheck.taxPct` (XML base × rate) and `Totals.okSum` (Σ per-rate XML totals =
  invoice totals; null without per-rate totals).

Actual vs plan: as planned; F7 and D1 needed no API change (D1 loads lines lazily from the existing detail endpoint).

## Files Changed

Main: `catalog/LedgerRules.java`, `service/LedgerService.java`, `repository/LedgerRepository.java`,
`dto/InvoiceDetail.java`, `dto/InvoiceKpis.java`, `service/InvoiceQueryService.java`, `service/InvoiceExportService.java`,
`service/InvoiceWorkbook.java`, `repository/InvoiceQueryRepository.java`, `journal/VatReconciler.java`,
`repository/PackRepository.java`, `service/RenderedInvoicePdf.java`, `service/PdfPackJobService.java`,
`resources/messages.properties`, `messages_ko.properties`, `messages_vi.properties`.

Tests: `LedgerRulesTest`, `LedgerCatalogServiceTest`, new `LedgerRepositoryRenameTest`, `VatReconcilerTest`,
`InvoiceQueryRepositoryTest`, `InvoiceListServerPagingTest` (constructor), `InvoiceWorkbookTest`, new
`InvoiceDetailItemsReconcileTest`, new `RenderedInvoicePdfTest`, new `PackRepositoryRenderExtraTest`.

Not part of this fix (uncommitted work already in the tree): the M1 fix (`JournalEngine`, `JournalWorkbook`,
`JournalEngineTest`) and someone else's `CompanyService`, `WeInvoiceProperties`, `CompanyListResponse`, `MeResponse`,
their tests, interface-spec quota lines.

## API Impact

Additive JSON fields: `vat`, `items[].tax_xml`, `items[].discount_rate`, `kpis.by_currency[].missing_rate`,
journal `vat.rates[].tax_pct`, `vat.totals.ok_sum`. Changed values: `items[].tax_amount` now the reconciled tax;
`total_vnd` / `vnd_rate` null for a foreign invoice without a rate (was converted 1:1). New error **WBE3048** on
restore-standard. Unit save may return `cat.err.alias_dup` on `name`.

## UI Impact

Web record.

## Integration Impact

None outside WeInvoice.

## Database Impact

NONE — no schema change, no SQL script. Behaviour: renaming an account now also UPDATEs `winv_jrnl_rule` and
non-exported `winv_jrnl_vchr.line_data` (skipped when V6 is not installed).

## Verification

### Automated Tests

- `./gradlew cleanTest test --offline` (full suite) → 3,130 tests, 1 failed (pre-existing
  `VatDeclarationLifecycleTest` "sync accepts a period whose adjustments exceed its revenue" — fails on `origin/sit` too),
  21 skipped. WeInvoice package: 329 / 329 PASS.
- Result: PASS (no new failure)

### Regression Test

Test files: `catalog/LedgerRulesTest`, `service/LedgerCatalogServiceTest`, `repository/LedgerRepositoryRenameTest`,
`journal/VatReconcilerTest`, `repository/InvoiceQueryRepositoryTest`, `service/InvoiceWorkbookTest`,
`service/InvoiceDetailItemsReconcileTest`, `service/RenderedInvoicePdfTest`, `repository/PackRepositoryRenderExtraTest`.
Behavior protected: import keeps stored nature / new account takes parent's; seed "Cái" saves, new name vs alias
refused; rename moves rules + unexported vouchers, reset refused while referenced; reconciled line tax in detail and
Excel, one fee row per LPhi, 6-decimal price; no 1:1 conversion without a rate; server copy shows related line, fees,
CK; `tax_pct` / `ok_sum`. `RenderedInvoicePdfTest` was run against a pass-through version (3 / 4 failed); the others fail
by construction on the old code (new methods / fields, old SQL) — not executed against it (shared working tree).

### Regression Review

- Areas checked: every caller of `InvoiceQueryRepository` CONV (list, KPIs, dashboard, VAT declaration sources) — a
  foreign invoice without a rate now drops out of VND sums; `RenderedInvoicePdf.render(r, items)` kept for old callers;
  `InvoiceQueryService` / `InvoiceExportService` single constructor each (Spring wiring unchanged in kind);
  M1 voucher-number code untouched.
- Result: full suite green apart from the pre-existing failure.

### Manual Verification

- Environment: LOCAL — NOT RUN (needs V5 / V6 applied and the engine DB).

## Test Evidence

Test result:
[v1.2 Prototype Gaps Fix — API Test Result](../testing/results/weinvoice-v1-2-prototype-gaps-api-test-result-2026-12-02.md)

Final test result:    PASS
Regression coverage:  PASS

## Result

Fixed in code; READY FOR MANUAL COMMIT (behaviour against a real DB not yet checked).

## Known Limitations / Follow-up

- J1 (TT133 regime — needs a TT133 chart decision), J2 (MST status at invoice date — prototype data is simulated; needs
  a lookup source), M2 (MISA import check) not done.
- `PackRepository.renderExtras` and the rename SQL are tested offline only (no DB).
- Fee / CK amounts on the server copy use 2 decimals (no per-currency minimum digits like the web).
