# WeInvoice — UI Spec v1.2 Full Re-check Against the Running Prototype — Audit

**Date:** 2026-12-02
**Status:** COMPLETE
**Type:** AUDIT / INVESTIGATION
**Current Work Classification:** AUDIT
**Finding Classification:** BUG (several gaps) · FEATURE gaps (J1, J2)
**Investigation Status:** COMPLETE
**Approval Status:** APPROVED (user, 2026-12-02: "sửa tất cả phù hợp vs prototype") — except J1, J2, M2 (need a decision / data source)
**Implementation Status:** COMPLETE except J1, J2, M2 (READY FOR MANUAL COMMIT) — [bug record](../../bugs/weinvoice-v1-2-prototype-gaps-fix-2026-12-02.md)
**Repository:** we-scraping-api (covers the web side too)

Request (user, 2026-12-02): "t mới chạy phần chay_prototype.bat này đã tạo ra phần tự hoạch toán, bạn kiểm tra lại giúp
t và kiểm tra lại tất cả version 1.2 một lần nữa" — the user ran the v1.2 prototype (`chay_prototype.bat` →
`docs/WeInvoice_UI_Spec_v1.2/WeInvoice_Prototype/`, served at `http://localhost:3001`); re-check the auto-journal against
the running prototype, and re-check every part of v1.2 against what was built.

Earlier audit (spec text only, no prototype run):
[Auto Journal v1.2 spec coverage](weinvoice-auto-journal-v1-2-spec-coverage-audit-2026-12-02.md).

## Scope

- Reference: the running prototype v1.2 (`localhost:3001`, static build in `WeInvoice_Prototype/web/`), its UI source
  `WeInvoice_UI_Source_v1.2.zip`, `00_THAY_DOI_v1.1_v1.2.md` (parts A–G), `02_Yeu_cau_nghiep_vu.md`.
- Built: API `we-scraping-api` (branch `sit`), web `we-scraping-web` (branch `scraping-data`).

## Investigation Plan

1. List every change of `00_THAY_DOI_v1.1_v1.2.md` (A–G).
2. Auto-journal: walk the prototype screen (toolbar, filters, table, voucher popup, rules, files) and compare with
   `components/tax/JournalPage.tsx` + API.
3. Other parts: compare prototype UI source with the web code, and business rules with the API.
4. Classify each item: same · differs · missing · intentionally different (decided earlier).

## Findings

### 1. Auto-journal (E) — prototype screen vs `components/tax/JournalPage.tsx` + API

Method: opened `http://localhost:3001/tax/journal/` (demo account, MST 0109999001; the screen opens on the previous
month, 0 invoices), then compared the prototype source `components/tax/JournalPage.tsx` of `WeInvoice_UI_Source_v1.2.zip`
with ours by i18n key and by element.

**Same (present in both):** 3-step strip (`jn.step*`), period picker month / quarter / year, "saved n vouchers · auto
save" (`jn.saved_auto`), default-accounts table + edit + reset + link to `/tax/accounts` (`jn.go_accounts`), direction
tabs, sort by invoice date (`jn.sorted`), legend Auto / Check (`jn.tag_auto_hint`, `jn.tag_check_hint`), line class
chips HH / DV / CK (`jn.cls_short.*`, toggle goods ↔ service), rules panel (order, on/off, duplicate, preview),
learn-rule dialog, bulk account change, FX rate cell, unlock / remove, VAT reconcile per rate + totals (TgTCThue /
TgTThue / TgTTTBSo), source choice when abnormal, export listing / vouchers.

**Differs or missing in ours:**

| # | Prototype | Ours | Class |
|---|---|---|---|
| J1 | Regime selector TT99 / TT133 in the toolbar (`jn.regime`, `jn.tt99`, `jn.tt133`) | No selector; header comment says the account list decides what is postable | Missing — same as earlier audit item "TT133" (PENDING) |
| J2 | Partner cell shows the MST status at the invoice date (`jn.mst.at`, `later`, `changed`; prototype marks it `sim` = simulated, `gdt`) | Only the MST | Missing — same as earlier audit item "MST status" (PENDING); prototype itself only simulates it |
| J3 | Chip with the case kind on each voucher header (`jn.kind.<caseKey>`: goods / service / sales) | `caseKey` is used for the kind filter only; no chip | Missing (UI only, small) |
| J4 | Recon totals table has a 4th row "Sum of per-rate lines" (`jn.vat.t.sum`, LTSuat) with ✓ / ✗ | 3 rows (base, tax, total); API reconciles per rate (`VatReconciler`, basis `ltsuat`) but returns no sum flag | Missing (UI + API field) |
| J5 | ⚠ beside the XML tax of a rate when XML tax ≠ base × rate (`jn.vat.xml_self`) | No such warning; API has no `tax_pct` | Missing (UI + API field) |
| J6 | Export toast counts by format (`jn.exported`, `jn.exported_misa`) | `jn.exported_listing` / `jn.exported_vouchers` (+ `jn.err`, `jn.f.st.invalid`) | Same behaviour, different keys — no gap |

Earlier spec-text audit items still open: M2 (MISA template not verified against MISA), TT133 (= J1), MST status
(= J2). M1 fixed (READY FOR MANUAL COMMIT).

### 2. Parts A–D (common UI, invoice list, invoice detail, XML data)

Method: read-only comparison of web, API and engine (`xml_parser.py`, `invoice_store.py`) against
`00_THAY_DOI_v1.1_v1.2.md` and the prototype source. 22 items: **19 same, 3 partly (B7, B8, B12), 0 missing.**
A1 currency code, A2 "Tất cả", A3 menu groups, B1–B6, B9–B11, B13, C1–C4 and the D parser items are in place.

| # | Item | Gap (verified in code) |
|---|---|---|
| D1 | B7 items hover list | Shows the first 3 names only (`InvoiceRow.ITEM_PREVIEW = 3`, `lib/api/weinvoice/invoices.ts`); spec: every line with i/n and line kind |
| D2 | B8 items popup | Line tax = raw `TThue` or amount × rate, not the §3.14 per-rate reconciled tax (`VatReconciler` is used only by the journal); no tax-mismatch warning; no CK % (`TLCKhau`) fallback — `tl_ck` is stored but not returned by the detail API |
| D3 | B12 Excel "Chi tiết" | One total fee line instead of one per `LPhi`; line tax not reconciled; Đơn giá format `#,##0.00` (2 decimals) instead of up to 6 (`InvoiceWorkbook.java:335`) |
| D4 | B10 KPIs / totals in VND | Foreign-currency invoice with no rate counted 1:1 (`InvoiceQueryRepository.java:93`, `COALESCE(NULLIF(raw_rate,0),1)`) — should be flagged or left out |
| D5 | C3 rendered copy (server PDF) | Web copy is complete; the server copy used for `_BAN-THE-HIEN` in the PDF pack (`RenderedInvoicePdf.java`) has no fee table, no CK total, no "Thay thế / Điều chỉnh cho" line |

### 3. Parts F–G (accounts chart, items, item groups, units)

Method: diff of the prototype pages with ours (`AccountsPage.tsx`, `ItemsPage.tsx`, `GroupsPage.tsx`, `UnitsPage.tsx`);
233 TT99 accounts and 263 i18n keys compared by script (0 differences). The prototype data layer is `TODO(dev)` stubs, so
rules are checked against the spec. 20 items: **17 same, 3 differ** (account import, item history, unit alias rule).

| # | Gap (verified in code) |
|---|---|
| F1 | Account import "update": a file without a valid Tính chất column resets every existing account's nature to "Dư Nợ"; new accounts get "D" instead of the parent's nature (`LedgerService.java:146` passes `r.nature()`; `LedgerRules.normalize` turns null into "D") |
| F2 | Item change history is stored and served (`GET /catalog/items/{id}/history`) but never shown — `Item` has no `history` field, the footer in `ItemsPage.tsx` never renders |
| F3 | Item import "update": missing Tính chất column → type becomes `goods`; missing VAT column → VAT rate blank (`ledger.ts`) |
| F4 | Item import: rows the server rejects disappear silently — `applyImport` returns only `saved`, per-row errors not shown |
| F5 | Unit "Cái" cannot be saved: its standard alias "Chiếc" is also a unit → `alias_dup` (`LedgerRules.java:143-152`); reverse check missing (a new unit named like another unit's alias is accepted) |
| F6 | Renaming an account number updates posting defaults and item accounts only; journal rules and vouchers keep the old number. Restore-standard can leave items pointing at deleted accounts |
| F7 | MISA file: "Vật tư hàng hoá" / "Chỉ là diễn giải" have no type mapping → `type_invalid` (same in the prototype) |

Minor: in mock mode the 4 catalog screens need the server (prototype works offline); export widths differ slightly.

### 4. Summary

| Part | Items | Same | Gaps |
|---|---|---|---|
| A–D | 22 | 19 | 5 (D1–D5) |
| E auto-journal | prototype walk | — | 5 (J1–J5) + M2 open; M1 fixed |
| F–G | 20 | 17 | 7 (F1–F7) |

Nothing was run against a database; V5 / V6 still wait for the DBA script.

## Recommended Implementation

Priority (data-risk first):

1. **F1, F3, F4** — imports that silently overwrite or drop data: keep the stored value when a column is absent or
   invalid; new account takes the parent's nature; show per-row server errors. API + web.
2. **D2, D3, J4, J5** — one reconciled line-tax source: expose `VatReconciler` per-rate result (sum flag, XML tax vs
   base × rate) to the detail API, items popup, Excel "Chi tiết" and the journal recon table; one fee line per `LPhi`;
   Đơn giá up to 6 decimals. API + web.
3. **D4** — no rate: flag the invoice and leave it out of VND totals (or show "thiếu tỷ giá"). API + web.
4. **F5, F6** — unit alias rule both ways and the "Cái"/"Chiếc" seed; account rename / restore also update rules and
   vouchers (or block). API (+ seed SQL if the standard alias is changed → MANUAL DBA SCRIPT).
5. **D1, D5, F2, J3** — UI completeness: full hover list, server PDF copy parity, item history footer, kind chip.
6. **J1 (TT133), J2 (MST status), F7, M2** — need a decision: TT133 chart data, an MST-status source (prototype only
   simulates), MISA type mapping, MISA template check.

Affected repositories: API and web. DB impact: NONE for 1–3 and 5; possible MANUAL DBA SCRIPT for 4 (seed).
Required tests: per item a regression test (API unit tests for import/reconcile/alias; web Vitest for popup, import
result, totals).

Approval (2026-12-02): APPROVED for all items except J1, J2, M2 — fixed in the bug record linked at the top.
