# WeInvoice: GDT Copy of the Invoice PDF for Invoices GDT Has No XML For

**Date:** 2026-12-03
**Type:** ISSUE
**Current Work Classification:** ISSUE
**Status:** READY FOR MANUAL COMMIT
**Investigation Status:** COMPLETE · **Approval Status:** NOT REQUIRED (developer 2026-12-03: "lấy làm file PDF từ Thuế mặc định … nếu sau này user update tay or trong mail lấy đc hd này thì có thể thay thế"; "Sửa backend") · **Implementation Status:** COMPLETE · **Test Status:** PASS
**Repository:** wecms-api (checked out as `we-scraping-api`); engine side in the we-scraping repository
**Related:** [weinvoice-gdt-pdf-fallback-2026-11-10.md](weinvoice-gdt-pdf-fallback-2026-11-10.md)

## Problem

When GDT `export-xml` returns 500 (e.g. "Không tồn tại hồ sơ gốc của hóa đơn.", or a no-code invoice sent by
summary table, `hthdon=2`) there is no ZIP, so the GDT copy PDF of 2026-11-10 (`invoice_xml.gdt_pdf_path`) is
never produced, and with no provider / mail / upload PDF the invoice has no PDF at all.

## Engine change (we-scraping, done 2026-12-03)

- On the first 500 the engine calls GDT "Xem hóa đơn" (`GET /query/invoices/detail`) once, stores the lines
  (`invoice_details.nguon='gdt_detail'`) and renders a GDT-style PDF from that JSON (same layout / CSS /
  background as the portal page; no QR, no signature box, footer says it is built from GDT lookup data).
- The path goes to a **new column `invoices.gdt_pdf_path`** (there is no `invoice_xml` row for these invoices).
  Applied to the shared engine DB by `invoice_job.py init-db` on 2026-12-03.
- Real run 2026-12-03 (company 3700860461-002): 5 / 5 invoices stored + rendered (2 coded `C…` with 500,
  3 summary-table `K…`).

## Expected Behavior (this repository)

- Wherever the backend reads the GDT copy, it reads `COALESCE(x.gdt_pdf_path, i.gdt_pdf_path)`: the ZIP-based
  copy wins when both exist; the detail-based copy is used when there is no XML.
- Everything else unchanged: the GDT copy is listed only while there is no provider original / uploaded PDF,
  never counts as `has_pdf`, an uploaded or mailed PDF replaces it.

## Scope

- `InvoiceDetailRepository` (detail query → `DetailRow.gdtPdfPath`).
- `PackRepository` (PDF pack / ZIP export rows → GDT copy fallback).

## Out of Scope

Web (`pdf_gdt` kind already handled); `RenderedInvoicePdf` (still the last fallback when no GDT copy exists).

## Database Impact

- This repository: NONE (read only).
- Engine schema: `ALTER TABLE invoices ADD COLUMN IF NOT EXISTS gdt_pdf_path TEXT` — additive, nullable.
  **Deploy order: engine `init-db` before this backend version** (the queries read the column).

## Database Execution Status

| Environment | Required | Executor | Status | Verification |
|---|---|---|---|---|
| shared engine DB (laptop + .13) | Yes — before this backend version starts | DEV TEAM (user approved 2026-12-03, "Chạy thử thật") | COMPLETE 2026-12-03 | `init-db` → "Đã tạo/cập nhật schema"; 5 rows written with `gdt_pdf_path` |

## Implementation

| File | Change |
|---|---|
| `repository/InvoiceDetailRepository.java` | `x.gdt_pdf_path` → `COALESCE(x.gdt_pdf_path, i.gdt_pdf_path) AS gdt_pdf_path` |
| `repository/PackRepository.java` | same, in the pack row query |
| `src/test/.../repository/GdtCopyPathQueryContractTest.java` (new) | query-contract test for both queries (no DB) |

`InvoiceFileService` (listing `pdf-gdt` only while no original exists, download from the engine output dir),
`RenderedInvoicePdf` and `has_pdf` / KPIs are unchanged: they already consume `DetailRow.gdtPdfPath` /
`PackRow`, which now also carry the invoice-level path.

## API Impact

None to the contract. `GET /invoices/{id}/files` now lists `pdf-gdt` for invoices without XML that the engine
printed from GDT detail; the PDF pack uses it instead of the server-rendered fallback.

## UI Impact

None in code; the viewer shows the existing "Bản của Thuế (PDF)" tab for more invoices.

## Verification

### Automated Tests

- Test: `./gradlew test --offline --tests "com.kosign.wecms.domain.weinvoice.*"` — Result: PASS (333 / 333)

### Regression Review

- Areas checked: ZIP-based copy still wins (`x` first in COALESCE); `has_pdf` / KPIs do not read the column;
  original PDF still hides the GDT copy (`InvoiceFileService`, unchanged, its tests in the run above).
- Result: PASS

### Manual Verification

- Environment: LOCAL, shared engine DB read only — coalesced query returns the 8 engine-printed paths.
- Browser check of the viewer: NOT RUN.

## Test Evidence

Test result:
[WeInvoice GDT Copy PDF for Invoices Without XML — Test Result](../testing/results/weinvoice-gdt-detail-pdf-for-invoices-without-xml-test-result-2026-12-03.md)

Final test result: PASS · Regression coverage: query-contract test (new) + existing `InvoiceFileServiceTest`

## Known Limitations / Follow-up

- Deploy order: engine `init-db` (done on the shared DB 2026-12-03) before this backend version.
- The detail-based copy has no QR / signature box (GDT has no signed XML for these invoices).
- Viewer / pack not yet checked in a browser or on SIT.
