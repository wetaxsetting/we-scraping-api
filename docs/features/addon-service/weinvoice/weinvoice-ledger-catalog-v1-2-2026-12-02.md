# WeInvoice — Chart of Accounts and Item Catalogue per UI Spec v1.2 (parts F–G) — API

**Date:** 2026-12-02
**Type:** FEATURE
**Current Work Classification:** FEATURE
**Status:** READY FOR DBA
**Repository:** we-scraping-api
**Approval Status:** NOT REQUIRED (user, 2026-12-02: "vậy dev phần này giúp t" + PO mail: "4. New Catalog screens: Chart of Accounts · Items · Item Groups · Units")
**Implementation Status:** COMPLETE
**Test Status:** PASS (unit / service) — DB-backed checks BLOCKED on the DBA script

Web counterpart: `we-scraping-web/docs/features/weinvoice/weinvoice-ledger-catalog-v1-2-2026-12-02.md`.
Source: UI Spec v1.2 (PO, 27/11/2026) — engine repo `docs/WeInvoice_UI_Spec_v1.2/00_THAY_DOI_v1.1_v1.2.md` §F–G and
`02_Yeu_cau_nghiep_vu.md` §3.16 (Hệ thống tài khoản), §3.17 (VTHH · Nhóm VTHH · Đơn vị tính). Reference DB proposal
`tham_khao/WeInvoice_DB_De_xuat.sql` (PO: "for reference only"). Part E (auto-journal rebuild) has its own record and
depends on this one (it posts to the chart and the posting defaults stored here).

## Purpose

v1.2 adds four catalogue screens that are MVP (P1), not roadmap pages: Hệ thống tài khoản, Vật tư hàng hoá dịch vụ,
Nhóm VTHH, Đơn vị tính. Each managed MST owns its own chart and catalogue. The prototype keeps them in browser state;
production needs them stored per (user, MST).

## Requirement (backend share)

| Spec | Backend need |
|---|---|
| §3.16 one chart per MST, seeded with 233 TT99 accounts (VI / EN / KO names) | table + lazy seed on first open; "restore standard chart" |
| §3.16 add / edit (number*, name*, parent, nature*, description, FX, track object / bank, EN / KO) | save with validation: number 3–10 digits, unique, child starts with parent number, parent exists, not own parent |
| §3.16 stop / resume (with children), delete | cascade on stop / resume; delete refused when the account has children or is in use (posting defaults, items; journal rules / vouchers once part E lands) |
| §3.16 import from Excel (add / update) | parsing stays in the browser (as the prototype); server applies rows with the same validation and returns added / updated / skipped / errors |
| §3.16 only active leaf accounts can be posted / chosen as posting default | posting-defaults save validates every key |
| §3.17 groups: code, name, code prefix; 5 standard groups; no delete while items use it; renaming the code moves the items | group CRUD |
| §3.17 units: name (unique, case-insensitive), description, aliases (unique across units), status; 45 standard units; no delete while used; "suggestions from invoices" | unit CRUD + suggestions from `invoice_details.don_vi_tinh` of the MST |
| §3.17 items: code = prefix + 5 digits (editable, ≤ 25 chars, no space, unique case-insensitive), name*, type, group, main unit, VAT rate, tax reduction, 6 default accounts by type (hand-edited kept on type change), conversions, history | item CRUD, bulk edit, stop / resume, delete, batch import, history |

## Current System Behavior (verified 2026-12-02)

- No chart / catalogue storage anywhere: `winv_*` (V1–V4) has none; the engine has none.
- Web: the four routes render `ComingSoon` and the nav marks them P5 (wrong — v1.2 makes them MVP).
- The VAT declaration and journal modules do not read any chart today.

## Target Behavior

Endpoints under `/api/v1/weinvoice/companies/{mst}` (MST must be one of the user's active tax codes, `WBE3002`):

| Method / path | Purpose |
|---|---|
| `GET /ledger/accounts` | whole chart (seeded on first call) + `customized` + posting defaults + `usage` counts |
| `POST /ledger/accounts` | save one account `{account, original}` (create when `original` empty) |
| `DELETE /ledger/accounts/{no}` | delete |
| `PUT /ledger/accounts/{no}/active` | stop / resume, cascades to children |
| `POST /ledger/accounts/import` | `{rows[], mode: add\|update}` |
| `POST /ledger/accounts/reset` | restore the standard chart + standard posting defaults |
| `PUT /ledger/posting-defaults` · `POST /ledger/posting-defaults/reset` | save / restore the 10 posting defaults |
| `GET /catalog` | groups + units + items (+ usage counts) in one payload (seeded on first call) |
| `POST /catalog/groups` · `PUT /catalog/groups/{code}/active` · `DELETE /catalog/groups/{code}` | groups |
| `POST /catalog/units` · `PUT /catalog/units/active` · `DELETE /catalog/units/{id}` · `GET /catalog/units/suggestions` | units |
| `POST /catalog/items` · `POST /catalog/items/batch` · `PUT /catalog/items/active` · `POST /catalog/items/delete` · `POST /catalog/items/bulk` · `GET /catalog/items/{id}/history` | items |

Validation outcomes the user can fix (duplicate number, parent prefix, in use…) come back as **200 with a result
object** `{ ok, error, params, errors[] }` whose `error` / `errors[].key` are the prototype's i18n keys
(`acc.err.*`, `cat.err.*`), so the screen shows its own message next to the field. Malformed requests and access
errors keep the standard `WBExxxx` envelope.

## Scope

Backend for F–G above; DB script V5; record + interface spec. Web port is in the web record.

## Out of Scope

- Linking invoice lines to items, stock (spec: later release).
- Journal rules / vouchers (part E record) — the `usage` count gains rules / vouchers there.
- Server-side Excel parsing (the browser parses, as the prototype does; the server validates what it receives).

## Proposed Implementation

- `weinvoice/catalog/LedgerStandard` — TT99 chart (resource `weinvoice/tt99-accounts.tsv`, generated from the prototype
  seed), standard posting defaults, groups, units, type defaults.
- `repository/LedgerRepository`, `repository/ItemCatalogRepository` — JDBC on `{app}` via `WeInvoiceDb`.
- `service/LedgerService`, `service/ItemCatalogService` — validation and seeding, writes in `db.tx()`.
- `controller/WeInvoiceLedgerController` — the endpoints above; WeInvoice stays in the
  `EndpointAuthorizationCoverageTest` allow-list like the other WeInvoice controllers.

## API Impact

New endpoints only (above); existing endpoints unchanged. `interface-specification.md` gains a section.

## UI Impact

Web record.

## Database Impact

**FLYWAY MIGRATION** (team vocabulary — new tables, applied **manually by the DBA**; WeInvoice scripts live in
`src/main/resources/db/weinvoice/` like V1–V4):
[`V5__winv_ledger_catalog.sql`](../../../../src/main/resources/db/weinvoice/V5__winv_ledger_catalog.sql) — new tables
`winv_ctlg_init`, `winv_acnt_subj`, `winv_acnt_dflt`, `winv_item_grp`, `winv_unit`, `winv_item`, `winv_item_conv`,
`winv_item_his` + sequences `sq_winv_unit_seq`, `sq_winv_item_seq`, `sq_winv_item_his_seq`. No change to existing tables,
no data change (standard rows are copied by the backend on first open). Rollback: `DROP` the new tables / sequences
(DESTRUCTIVE — only before users have entered data; DBA review).

DBA runner (2026-12-02): [`docs/sql/2026/create-weinvoice-ledger-catalog-journal-tables-2026-12-02.sql`](../../../sql/2026/create-weinvoice-ledger-catalog-journal-tables-2026-12-02.sql) — V5 + V6 in one transaction (exact copies of the two files), pre-check, in-transaction shape check (rolls back on mismatch), post-check, optional grants, rollback notes. Parsed with the PostgreSQL parser (`pglast`); **not executed on any database**.

### Database Execution Status

| Environment | Required | Executor | Status | Executed Date | Verification |
|---|---|---|---|---|---|
| LOCAL (engine DB) | Yes | DEV TEAM | PENDING | - | - |
| SIT (.13 engine DB) | Yes | DBA OR DEV TEAM | PENDING | - | - |

## Integration Impact

None with the engine (it never reads these tables). Reads `{eng}.invoice_details` / `{eng}.invoices` for unit
suggestions only.

## Validation / Business Rules

As §3.16 / §3.17, listed in the Requirement table.

## Testing Plan

Unit tests of the services with mocked repositories (validation, seeding, cascade, usage, code generation, type
change keeping hand-edited accounts); controller contract via the existing WeInvoice test style. No DB test (no
embedded DB in this repo); manual check on LOCAL after V5 is applied.

## Implementation

- `catalog/LedgerStandard` — TT99 chart from `src/main/resources/weinvoice/tt99-accounts.tsv` (233 accounts, VI / EN / KO),
  standard posting defaults (10 keys), 5 groups, 45 units, item-type default accounts.
- `catalog/LedgerRules` — pure validation (number 3–10 digits, unique, child starts with parent, parent exists, not own
  parent, leaf-only posting defaults, item code prefix + 5 digits ≤ 25 chars, unit name / alias uniqueness).
- `catalog/LedgerModel` — records; `catalog/CatalogWorkbook` — XLSX for chart / items / units (template or data).
- `repository/LedgerRepository`, `repository/ItemCatalogRepository` — JDBC on `{app}` via `WeInvoiceDb`; unit suggestions
  read `{eng}.invoice_details.don_vi_tinh` of the MST (read only).
- `service/LedgerService`, `service/ItemCatalogService` — lazy seed on first open (`winv_ctlg_init`), cascade stop / resume,
  usage counts (posting defaults, items, journal rules / vouchers), history rows on item change; writes in `db.tx()`.
- `controller/WeInvoiceLedgerController` — endpoints as `interface-specification.md` §"Chart of accounts and catalogue";
  validation outcomes return `Result { ok, error, params }`, missing entry / incomplete request → `WBE3045`.
- `messages*.properties` (EN / VI / KO): `WBE3045`. `EndpointAuthorizationCoverageTest`: controller added to the WeInvoice allow-list.

Actual vs plan: the import mode `add|update` became one call that adds new numbers and updates existing ones (as the
prototype); export endpoints (chart, items, units) were added for the screens' Excel buttons.

## Verification

### Automated Tests

- Test: `LedgerRulesTest` 9, `LedgerCatalogServiceTest` 15, `CatalogWorkbookTest` 3; `./gradlew test --offline --tests "com.kosign.wecms.domain.weinvoice.*"` → 305 / 305; full suite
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

- The DBA must run `V5__winv_ledger_catalog.sql` (then `V6` of the journal record) on LOCAL / SIT; nothing was executed by tooling.
- TT133 chart not seeded (TT99 only).
- Linking invoice lines to items / stock: later release (spec).
