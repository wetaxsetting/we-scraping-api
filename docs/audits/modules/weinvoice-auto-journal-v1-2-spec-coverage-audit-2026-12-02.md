# WeInvoice — Auto Journal v1.2: Spec Coverage Check — Audit

**Date:** 2026-12-02
**Status:** COMPLETE (audit only — nothing fixed)
**Type:** AUDIT / INVESTIGATION
**Current Work Classification:** AUDIT
**Finding Classification:** NO DEFECT for the built scope — 2 known gaps (need a data source / standard chart), 2 minor items (UNRESOLVED, need PO / accountant input)
**Investigation Status:** COMPLETE
**Approval Status:** APPROVED for M1 only (user, 2026-12-02: "Sửa M1"); M2 / TT133 / MST status still PENDING
**Implementation Status:** M1 COMPLETE (READY FOR MANUAL COMMIT) — [bug record](../../bugs/weinvoice-misa-voucher-number-prefix-fix-2026-12-02.md)
**Repository:** we-scraping-api (covers the web side too)

Request (user, 2026-12-02): "check giúp t phần 'Tự động hoạch toán' trong version 1.2 này k?" — check the auto-journal
part of UI Spec v1.2 against what was built.

## Scope

- Spec: engine repo `docs/WeInvoice_UI_Spec_v1.2/02_Yeu_cau_nghiep_vu.md` §3.9 (Tự động hạch toán), §3.13 (ngoại tệ),
  §3.14 (phí / đối chiếu GTGT), §3.15 (thay thế / điều chỉnh), §3.18 (file MISA); `00_THAY_DOI_v1.1_v1.2.md` §E;
  `01_Dac_ta_UI.html` journal screen.
- Built: API `domain/weinvoice/journal/*`, `JournalService`, `WeInvoiceJournalController` (commit `b765240`); web
  `components/tax/JournalPage.tsx`, `lib/api/weinvoice/journal.ts` (commit `20642bc`).
- Implementation records: [API](../../features/addon-service/weinvoice/weinvoice-auto-journal-v1-2-2026-12-02.md),
  web `we-scraping-web/docs/features/weinvoice/weinvoice-auto-journal-v1-2-2026-12-02.md`.

## Investigation Plan

1. List every rule of §3.9 / §3.13–3.15 / §3.18 and the UI items of the journal screen.
2. For each, find where the code implements it (or not).
3. Classify: covered · partly · missing · intentionally out of scope (already in Known Limitations).

## Findings

Method: every rule of spec `02` §3.9 a–e, §3.13 (journal part), §3.14, §3.15 (journal part), §3.18 was looked up in
the built code (API `journal/*`, `JournalService`, `JournalRepository`; web `components/tax/JournalPage.tsx`,
`lib/weinvoice/format.ts`). Read-only; no test was run for this audit (the implementation's own test results are in
the linked records).

Result: **54 rules checked — 50 covered, 2 partly, 2 missing.** Both missing ones were already listed as Known
Limitations of the implementation record.

### §3.9a Vouchers & lifecycle — 9 / 10

| Rule | Where | Result |
|---|---|---|
| 1 invoice = 1 voucher, auto-proposed and saved as Draft on open | `JournalService` open → `JournalRepository` upsert | Covered |
| Draft → Approved → Exported; edits / approval saved at once | `POST /vouchers/status`, `PUT …/entries/…` | Covered |
| Exported locks editing; Unlock | `WBE3047`, `POST …/unlock`; `setStatus` skips `EXPORTED` | Covered |
| "Gồm cả CT đã xuất" · "Chỉ xuất hoá đơn đã duyệt" | `JournalPage` `withExported`, `onlyApproved` (lines 337, 492) | Covered |
| Xử lý lại ▾ 3 modes (new · unedited · selected with confirm) | `POST /reprocess`; `JournalPage` 288, 695 | Covered |
| Per-voucher "Đề xuất lại" | `JournalPage` 1193, 1618 | Covered |
| "n chứng từ có thể thay đổi → Áp dụng" after a rule / default change | `outdated` flag; banner `jn-outdated` (467–471) | Covered |
| Skip cancelled / replaced; cash register optional; source changed later → flag, delete, not exported | `skipped` counts (537), `include_mtt` (686), `srcChanged` + `DELETE /vouchers/{inv_id}`, export filter (337) | Covered |
| Voucher no. `MV`/`BR` + template + symbol + `-` + number without leading zeros, ≤ 20 chars, kept once exported | `JournalEngine.voucherNo` (69); exported vouchers cannot be re-proposed and the number is deterministic | Covered (see M1 for the MISA suffix) |
| Regime TT99 / TT133 | TT99 only (`LedgerStandard`) | **Missing — known limitation** |

### §3.9b Posting per item line — 9 / 9

Item line → 1 Nợ/Có pair by rule, else default by Goods / Service class (editable per line, `PUT …/class`) · VAT grouped
by (rate, VAT account, counter account) · discount `TChat = 3` (purchase: negative on the line above; sales: Nợ 5211 /
Có 1311, `JournalEngine` 269) · promotion / note / zero line shown, not posted (`posted=false`) · fees (§3.14) · invoice
without XML → 1 pair · 6 default accounts per MST (`winv_acnt_dflt`) · only active leaf accounts; invalid → red +
"TK chưa hợp lệ" (`postable`, filter `invalid`). **All covered.**

### §3.9c Rules — 6 / 6

Conditions (direction, partner, item name contains / starts / equals with `;` and item code, line class, VAT rate) ·
main / counter / optional VAT account · first match wins, new rule inserted by specificity, ↑↓, on/off, duplicate,
source Tự tạo / Học từ sửa, match count + "Khớp kỳ này" filter (`ruleF`) · form preview (n lines / n invoices, now →
after) + duplicate / shadowed warnings (`RuleModal` 899–912) · "Lưu thành quy tắc" after an edit (`LearnBar`) · bulk
"Đổi TK n dòng hàng khớp tìm kiếm" (`jn-bulk-kw`). **All covered.**

### §3.9d Display & filters — 6 / 7

| Rule | Result |
|---|---|
| 2 views (by account · per line); edit in the voucher popup (lines, multi-select, whole invoice, prev / next, "Duyệt & mở HĐ tiếp") | Covered (`view`, `jd-prev` / `jd-next` / `jd-approve-next`) |
| Columns incl. currency, rate, FCY, VND | Covered |
| **Partner MST status at invoice date** (+ "đã đổi" tooltip) | **Missing — known limitation**: no source with status-change dates; the spec itself says "nguồn do Dev & PO chốt" |
| Search: invoice no., voucher no., symbol, MST, partner name without accents, item name / code, account, amount ≥ 3 digits | Covered (`fold`, line 258) |
| Filters: type · invoice status (6) · processing status (13) | Covered (`STATUS_F` 13 values + all, `INV_ST` 6) |
| Search / filter only for viewing — Approve all and export follow period + tab | Covered (`actionable`, `exportIds`) |
| KPI ×7 | Covered (476–483) |

### §3.9e Files — 4 / 4

Bảng kê 1 row / account + Cân / Lệch row (`JournalWorkbook.listing`, line 90) · general format · MISA (§3.18) · FAST =
general until the PO template (as the spec says) · vouchers missing a rate are not exported and the count is shown
(`JournalPage` 342, header `X-Voucher-Count`). **All covered.**

### §3.13 Currency (journal part) — 3 / 3

Posting in VND = round(FCY × rate) · rate editable, kept on reprocess (`PUT …/rate`, `fx_edit_yn`) · rounding remainder
to the largest line. **Covered.**

### §3.14 Fees & VAT reconciliation — 8 / 8

Fees: purchase → account of the largest line / 3311, sales → 1311 / 3388 (`JournalEngine` 378–394) · line VAT from XML
when complete and matching, else calculated + largest remainder per rate (with / without `LTSuat`) · status Khớp /
Lệch làm tròn (≤ ½ lines, min 1 — `VatReconciler` 245) / ⚠ Bất thường with source choice XML / calc
(`PUT …/vat-source`) · total-payment mismatch as a separate label (`total_bad`) · "Đối chiếu tổng" strip always shown,
full table auto-opens when abnormal (`VatStrip`, `VatRecon`) · ⚠ qty × price ≠ amount (`qtyWarn`) · up to 6 decimals
(`fmtQty`, `fmtPrice`) · warnings for `SBKe` and `TGTKCThue` / `TGTKhac` (`jd-ext-*`). **All covered.**

### §3.15 Replacement / adjustment (journal part) — 3 / 3

Adjustment takes the original voucher's accounts ("Theo chứng từ HĐ gốc", `OrigPosting`) with negative amounts · label
"ĐC → / TT →" + original voucher no. · "⚠ HĐ gốc đã xuất" (`origExported`). **Covered.**

### §3.18 MISA file — 2 / 4

| Rule | Result |
|---|---|
| ZIP ≤ 4 files + `DOC_TRUOC.txt`; file by sales / 15x debit / no stock / service; 1 row per item line; accounts from the voucher; customer / supplier code = MST; currency, rate, VND; line VAT §3.14; fee row: empty rate, 0 tax | Covered (`JournalWorkbook.MisaKind`, 234–238) |
| Split `-NK` / `-HH` / `-DV` | Covered (the split rule itself is "Chờ kế toán xác nhận" in the spec) |
| Column names / order / sheet names **exactly as MISA's import template** | **Partly** — headers copied from the PO prototype; never compared with MISA's own template nor imported into MISA (M2) |
| Voucher no. + suffix ≤ 20 characters | **Partly** — see M1 |

### Minor items

- **M1 — voucher no. + `-NK/-HH/-DV` over 20 characters.** `JournalEngine.voucherNo` already drops the template digit
  when > 20; `JournalWorkbook.voucherNo` (line 380) then cuts **from the left** when the suffix pushes it over 20,
  which eats the `MV` prefix. Happens only for an invoice that is split (mixed goods / stock / service) and has a
  long invoice number. *Corrected while fixing:* the threshold is an **8-digit** number with a template digit (`MV1C26TCP-12345678` = 18 + `-NK` = 21), not 9.
- **M2 — MISA template not verified.** Spec: "PO cung cấp mẫu khi cần". No real MISA import was done (already in the
  implementation record's Known Limitations).

## Evidence

- Spec: engine repo `docs/WeInvoice_UI_Spec_v1.2/02_Yeu_cau_nghiep_vu.md` lines 96–135, 167–195, 220–224.
- Code at API `b765240` / web `20642bc` (lines cited above).

## Affected Repositories

we-scraping-api (M1, TT133, MST-status source) · we-scraping-web (MST-status column, regime choice).

## DB Impact

NONE for M1 / M2. TT133: standard rows copied by the backend (no schema change). MST status: needs a data source —
UNRESOLVED.

## Recommended Implementation

Nothing is required for the built P1 scope. Options for a human decision:

1. M1 — keep the `MV`/`BR` prefix when adding the MISA suffix (shorten the symbol / number part instead); API only,
   plus a unit test with a long invoice number.
2. M2 — ask the PO for MISA's import template; compare headers; import one ZIP into MISA on SIT.
3. TT133 — needs the TT133 standard chart (accountant list) + a regime choice per MST.
4. MST status at invoice date — PO + Dev choose a source that has status-change dates (spec §3.9d).
