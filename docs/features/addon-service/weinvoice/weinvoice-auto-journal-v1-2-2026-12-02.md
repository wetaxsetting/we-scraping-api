# WeInvoice — Auto Journal rebuilt per UI Spec v1.2 (part E) — API

**Date:** 2026-12-02
**Type:** FEATURE
**Current Work Classification:** FEATURE
**Status:** READY FOR DBA
**Repository:** we-scraping-api
**Approval Status:** NOT REQUIRED (user, 2026-12-02: "vậy dev phần này giúp t" + PO mail: "3. Auto Journal (rebuilt): saved vouchers, item-level posting & rules, VAT reconciliation, MISA import files")
**Implementation Status:** COMPLETE
**Test Status:** PASS (unit / service) — DB-backed checks BLOCKED on the DBA script

Web counterpart: `we-scraping-web/docs/features/weinvoice/weinvoice-auto-journal-v1-2-2026-12-02.md`.
Depends on: [weinvoice-ledger-catalog-v1-2-2026-12-02.md](weinvoice-ledger-catalog-v1-2-2026-12-02.md) (chart of accounts +
posting defaults per MST — the journal only posts to active leaf accounts of that chart).
Source: UI Spec v1.2 (PO, 27/11/2026) — engine repo `docs/WeInvoice_UI_Spec_v1.2/00_THAY_DOI_v1.1_v1.2.md` §E,
`02_Yeu_cau_nghiep_vu.md` §3.9 (Tự động hạch toán, replaces v1.1), §3.13 (ngoại tệ), §3.14 (phí / đối chiếu thuế GTGT),
§3.15 (HĐ thay thế / điều chỉnh), §3.18 (file nhập MISA). The reference UI source (`lib/api/journal.ts`, `lib/vat.ts`,
`lib/accounting/misaImport.ts`) is a **stub** — PO removed the simulation logic on purpose; only types, signatures and
the MISA column headers are kept. The business logic is written here from file 02.

## Purpose

The v1.0/v1.1 auto-journal screen of the web is a mock that proposes one Nợ/Có pair per invoice and keeps nothing. v1.2
rebuilds it: one **saved voucher per invoice** (Nháp → Đã duyệt → Đã xuất), **item-level** double-entry posting driven by
user **rules** and the MST's posting defaults, **VAT reconciliation** per line, and import files for accounting software
(general format, MISA).

## Requirement (backend share)

| Spec | Backend |
|---|---|
| §3.9a one voucher per invoice per MST; opening a period auto-proposes + saves drafts; Nháp / Đã duyệt / Đã xuất; editing an exported voucher needs Unlock; reprocess (new only · unedited cells · full re-propose); per-voucher re-propose; cancelled / replaced invoices skipped, cash-register optional; source changed after voucher → flag, deletable, not exported | voucher store + `JournalService.view` / reprocess / status |
| §3.9a voucher number `MV`/`BR` + template + symbol + `-` + number without leading zeros, ≤ 20 chars, kept once exported | `JournalEngine.voucherNo` |
| §3.9b one Nợ/Có pair per goods/service line; account by first matching rule, else default by line class (goods / service, guessed from the name, user can switch); VAT grouped by (rate, VAT account, counter account); discount line (`TChat`=3): purchase → negative on the account of the line above, sales → Nợ 5211 / Có 1311; promotion / note / zero lines shown, not posted; fees (`DSLPhi`) own line, no VAT; invoice without XML → one pair; only active leaf accounts are valid, otherwise "TK chưa hợp lệ" | `JournalEngine.propose` |
| §3.9c rules: conditions direction · partner · item name contains / starts / equals (`;` keywords, also item code) · line kind · VAT rate; posting main · counter · VAT account; first match wins; new rules inserted by specificity; enable / disable, duplicate, move ↑↓, source manual / learned; match count in period; preview + duplicate / shadowed warning | rules CRUD + `JournalEngine.matches` / `specificity` + preview |
| §3.9d KPIs, filters (status flags) | flags computed per voucher in the view |
| §3.9e Bảng kê (sheet per account), general format file, MISA ZIP, FAST (= general for now); vouchers missing an exchange rate are not exported (count reported) | `JournalExport` |
| §3.13 currency + rate, VND = round(fcy × rate), missing rate flag, user-entered rate kept | voucher `fx` |
| §3.14 line VAT: XML line tax when complete and consistent, else calculated tax allocated per rate by largest remainder; status match / round / abnormal; source XML (default) or calc on abnormal; total-payment mismatch flag | `VatReconciler` |
| §3.15 adjustment / replacement: accounts taken from the original's voucher, label, "original already exported" flag | `JournalEngine` + service |
| §3.18 MISA ZIP: up to 4 files with MISA's import headers (Bán hàng · Mua hàng qua kho · Mua hàng không qua kho · Mua dịch vụ) + `DOC_TRUOC.txt`; one row per item line; mixed invoice split into `-NK` / `-HH` / `-DV` vouchers | `MisaWorkbook` |

## Current System Behavior (verified 2026-12-02)

- No journal code in the API (only the chart / defaults of parts F–G). The web journal screen is the v1.0 mock
  (`lib/api/weinvoice/journal.ts`, in-memory).
- Invoice data available read-only from the engine: `{eng}.invoices` (header, `list_raw`, `tthai`), `{eng}.invoice_details`
  (lines: `tinh_chat`, `ma_hhdv`, `ten_hhdv`, `so_luong`, `don_gia`, `thanh_tien`, `thue_suat`, `tien_thue`), XML-parsed
  taxes per rate and fees used by the invoice detail (`InvoiceDetail.taxes` / `fees`).

## Target Behavior / Scope

As the Requirement table. Exposed under `/api/v1/weinvoice/companies/{mst}/journal/*`:

| Method + path | Purpose |
|---|---|
| `GET /journal?from&to&direction&include_cash_register` | ensure drafts for the period, return vouchers (header, lines, flags) + KPIs + skipped counts |
| `PUT /journal/vouchers/{invId}/accounts` | set accounts of lines (one or many, side main / counter / vat) |
| `POST /journal/accounts` | bulk: same change on several vouchers (search "Đổi TK n dòng") |
| `POST /journal/status` | approve / back to draft (`inv_ids`) |
| `PUT /journal/vouchers/{invId}/line-class` · `/rate` · `/vat-source` | line goods/service, exchange rate, VAT source |
| `POST /journal/vouchers/{invId}/unlock` · `DELETE /journal/vouchers/{invId}` | unlock exported, delete (source changed only) |
| `POST /journal/reprocess` | `new` · `unedited` · `selected` (`inv_ids`) |
| `GET/POST /journal/rules`, `PUT/DELETE /journal/rules/{id}`, `POST /journal/rules/{id}/move`, `/duplicate`, `POST /journal/rules/preview` | rules |
| `POST /journal/export` | `format` = `sheet` (Bảng kê) · `general` · `misa` · `fast`; marks exported (not for `sheet`) |

## Out of Scope

- **MST status at invoice date** (§3.9d "trạng thái MST tại ngày HĐ") — the spec leaves the source to Dev & PO; no source
  with status-change dates exists today. The column is returned empty; follow-up.
- **TT133 regime** — the MST chart is TT99 (parts F–G seed TT99 only). TT133 needs its own standard chart; follow-up.
- FAST template (spec: waiting for the template — same as general format).
- Cost of goods / inventory (spec: not computed).

## Proposed Implementation

- `weinvoice/journal/` (pure, unit-tested): `JournalModel` (records), `VatReconciler` (§3.14), `JournalEngine`
  (voucher number, line class, rule match / specificity, proposal per invoice, merge keeping hand-edited cells),
  `JournalWorkbook` (sheet / general), `MisaWorkbook` (§3.18 headers from the reference UI source).
- `repository/JournalRepository` — vouchers + rules on `{app}`; invoice + line loader for a period on `{eng}` (read only).
- `service/JournalService` — orchestration, writes in `db.tx()`.
- `controller/WeInvoiceJournalController`.

## API Impact

New endpoints only (above). `interface-specification.md` gains a section.

## UI Impact

Web record (journal screen rebuilt).

## Database Impact

**FLYWAY MIGRATION** (team vocabulary — new tables, applied **manually by the DBA**, like V1–V5):
`src/main/resources/db/weinvoice/V6__winv_journal.sql` — new tables `winv_jrnl_rule` (rules per MST) and `winv_jrnl_vchr`
(one row per (owner, MST, invoice); lines, hand-edit marks and line classes as `jsonb`) + sequence `sq_winv_jrnl_rule_seq`.
No change to existing tables, no data change. Run after V5. Rollback: `DROP` the new tables / sequence (DESTRUCTIVE —
only before users have saved vouchers; DBA review).

Design note: the PO reference proposal splits lines into `jrnl_vchr_detl`. Lines are written and read only as a whole
voucher (re-propose / merge rewrites them all), so one `jsonb` column keeps the voucher atomic and avoids a second table;
account validity is checked against the chart in code, not by FK (a stopped account must stay in a saved voucher and be
flagged, not rejected by the DB).

DBA runner (2026-12-02): [`docs/sql/2026/create-weinvoice-ledger-catalog-journal-tables-2026-12-02.sql`](../../../sql/2026/create-weinvoice-ledger-catalog-journal-tables-2026-12-02.sql) — V5 + V6 in one transaction (exact copies of the two files), pre-check, in-transaction shape check (rolls back on mismatch), post-check, optional grants, rollback notes. Parsed with the PostgreSQL parser (`pglast`); **not executed on any database**.

### Database Execution Status

| Environment | Required | Executor | Status | Executed Date | Verification |
|---|---|---|---|---|---|
| LOCAL (engine DB) | Yes | DEV TEAM | PENDING | - | - |
| SIT (.13 engine DB) | Yes | DBA OR DEV TEAM | PENDING | - | - |

## Integration Impact

Reads engine tables only (never writes). Uses the chart / defaults of parts F–G.

## Validation / Business Rules

As the Requirement table; account cells only accept active leaf accounts of the MST chart; Tổng Nợ = Tổng Có per voucher by
construction (every line is a pair).

## Testing Plan

Unit tests of `VatReconciler`, `JournalEngine` (voucher no, line class, rules, discount / fee / promotion / no-XML /
adjustment cases, merge keeping hand edits) and the workbooks; service tests with mocked repository for status, export
marking, unlock, reprocess modes. No DB test (no embedded DB); manual check after V6 on LOCAL.

## Implementation

- `journal/JournalModel` (records), `journal/VatReconciler` (§3.14), `journal/JournalEngine` (voucher number, line class,
  rule match / specificity / insert position, proposal per invoice incl. discount / fee / promotion / no-XML / adjustment,
  merge keeping hand-edited cells), `journal/JournalApi` (request / view records), `journal/JournalWorkbook` (Bảng kê with a
  sheet per account, general format, FAST = general, **MISA ZIP** with `MISA_1_Ban_hang`, `MISA_2_Mua_hang_qua_kho`,
  `MISA_3_Mua_hang_khong_qua_kho`, `MISA_4_Mua_dich_vu` + `DOC_TRUOC.txt`; mixed invoice split into `-NK` / `-HH` / `-DV`).
  The planned separate `MisaWorkbook` was folded into `JournalWorkbook`.
- `repository/JournalRepository` — vouchers + rules on `{app}`; invoices + lines of a period on `{eng}` (read only).
- `service/JournalService` — open (propose + save missing drafts), edits, status, unlock, delete (source changed only),
  reprocess `new` / `unedited` / `selected`, bulk account, rules, export (import formats mark `exported`); writes in `db.tx()`.
- `controller/WeInvoiceJournalController`; `WBE3046` (unknown voucher / bad period), `WBE3047` (exported, unlock first) in
  `messages*.properties` EN / VI / KO; controller on the `EndpointAuthorizationCoverageTest` allow-list.

Actual endpoints (they replace the planned table under Target Behavior; contract in `interface-specification.md`
§"Auto journal"): `POST /open`, `POST /reprocess`, `PUT /vouchers/{inv_id}/entries/{entry_id}`, `PUT …/class`,
`PUT /vouchers/{inv_id}/rate`, `PUT …/vat-source`, `POST …/unlock`, `DELETE /vouchers/{inv_id}`, `POST /vouchers/status`,
`POST /vouchers/bulk-account`, `GET|POST /rules`, `PUT /rules/{id}/enabled`, `POST /rules/{id}/move`, `POST /rules/{id}/duplicate`,
`DELETE /rules/{id}`, `POST /export` (`listing` · `general` · `fast` · `misa`, header `X-Voucher-Count`). Rule preview runs on
the screen with the same match logic, so `POST /rules/preview` was not added.

## Verification

### Automated Tests

- Test: `JournalEngineTest` 13, `VatReconcilerTest` 8, `JournalServiceTest` 14; `./gradlew test --offline --tests "com.kosign.wecms.domain.weinvoice.*"` → 305 / 305; full suite
  3,106 tests, 1 pre-existing failure (`VatDeclarationLifecycleTest$Create`).
- Result: PASS

### Manual Verification

- Environment: LOCAL
- Steps: none against a database — the DBA script is not applied.
- Result: BLOCKED

## Test Evidence

Test result:
[Chart of Accounts, Catalogue and Auto Journal v1.2 (API) — Test Result](../../../testing/results/weinvoice-ledger-catalog-auto-journal-v1-2-api-test-result-2026-12-02.md)

Final test result: PARTIAL (unit / service PASS; DB-backed BLOCKED)

## Result

Code, tests and docs complete. Waiting for the DBA script on LOCAL / SIT, then a manual check through the web screens.

## Known Limitations / Follow-up

- The DBA must run `V6__winv_journal.sql` after `V5` on LOCAL / SIT; nothing was executed by tooling.
- MST status at invoice date (§3.9d): no source with status-change dates — column empty.
- TT133 regime: needs its own standard chart.
- FAST: same file as the general format until PO sends the template.
- MISA ZIP not yet imported into a real MISA instance.
- Cost of goods / inventory: not computed (spec).
