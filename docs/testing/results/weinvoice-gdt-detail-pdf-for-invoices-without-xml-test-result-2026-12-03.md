# WeInvoice GDT Copy PDF for Invoices Without XML — Test Result

**Date:** 2026-12-03
**Type:** TEST RESULT
**Status:** PASS
**Repository:** wecms-api
**Related Record:** [weinvoice-gdt-detail-pdf-for-invoices-without-xml-2026-12-03.md](../../issues/weinvoice-gdt-detail-pdf-for-invoices-without-xml-2026-12-03.md)

## Scope

`InvoiceDetailRepository.find` and `PackRepository.packRows` read the GDT copy path as
`COALESCE(x.gdt_pdf_path, i.gdt_pdf_path)`.

## Environment

LOCAL (developer laptop), shared engine DB read only for the SQL check. No SIT / UAT run.

## Code / Build Under Test

Branch: `sit` (working tree) · Commit: NOT COMMITTED · Build: `./gradlew test --offline`, JDK 21.

## Automated Tests

| Test / Command | Result | Evidence |
|---|---|---|
| `JAVA_HOME=…/eclipse_adoptium-21… ./gradlew test --offline --tests "com.kosign.wecms.domain.weinvoice.*"` | PASS | BUILD SUCCESSFUL; `build/test-results/test/*.xml`: 333 tests, 0 failures, 0 errors, 0 skipped |
| `GdtCopyPathQueryContractTest` (new, 2 tests) | PASS | detail query and pack query both carry `COALESCE(x.gdt_pdf_path, i.gdt_pdf_path) AS gdt_pdf_path` over `{eng}.invoices i LEFT JOIN {eng}.invoice_xml x` |

## Database Verification

Read-only, shared engine DB, after engine `init-db` (column added) and the engine's real `gdt-detail` run:

```sql
SELECT i.khhdon, i.shdon, COALESCE(x.gdt_pdf_path, i.gdt_pdf_path), p.invoice_id IS NOT NULL
  FROM invoices i LEFT JOIN invoice_xml x ON x.invoice_id = i.id LEFT JOIN invoice_pdf p ON p.invoice_id = i.id
 WHERE i.gdt_pdf_path IS NOT NULL
```

8 rows (company 3700860461-002), each with a `pdf_gdt/…` path and no provider original — the 5 of the manual
run plus 3 written by a running engine worker. The coalesced expression is valid against the real schema.

## Not Tested

- Viewer / ZIP pack end-to-end in a browser: NOT RUN (no local backend + web session started).
- SIT: NOT RUN — manual commit / deployment has not happened.
- `InvoiceFileService` listing / download: unchanged code, covered by the existing `InvoiceFileServiceTest` (in the 333).

## Existing Failures

None in the WeInvoice package.

## New Failures

None.

## Final Result

PASS

## Recommendation

READY FOR MANUAL COMMIT
