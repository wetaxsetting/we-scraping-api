# WeInvoice — SIT Auto-Journal Screen Fails With WBE9999 — Audit

**Date:** 2026-12-02
**Type:** AUDIT / INVESTIGATION
**Current Work Classification:** AUDIT
**Finding Classification:** BUG
**Status:** COMPLETE (investigation)
**Repository:** we-scraping-api
**Investigation Status:** COMPLETE
**Approval Status:** APPROVED (user, 2026-12-02: "Sửa đi")
**Implementation Status:** COMPLETE (READY FOR MANUAL COMMIT) — [fix record](../../bugs/weinvoice-auto-journal-open-npe-fix-2026-12-02.md)

## Observed Behavior

SIT, `https://we-scraping.wetax.com.vn/tax/journal`, MST 1201496252, period "Theo tháng · Tháng 11 · Năm 2026".
Opening the screen shows "Không tải / lưu được danh mục. Vui lòng thử lại." with code **WBE9999** (unexpected server
error) and a "Thử lại" button. Reported by the user 2026-12-02 with a screenshot.

## Expected Behavior

The screen lists the auto-journal vouchers of the period (UI Spec v1.2 §3.18), or an empty state when there are none.

## Scope

Why the SIT backend answers WBE9999 when the Auto-journal screen opens.

## Initial Evidence

- WBE9999 is the catch-all handler code (unexpected exception), not a business error.
- The message text is the catalogue (ledger) load / save error of the web.
- The auto-journal and catalogue tables come from V5 / V6 (`src/main/resources/db/weinvoice/`), prepared as a manual
  DBA script (`9133e59`); whether it was applied on the SIT database is unknown.
- SIT received commits `fe544ba`, `fff7ada` on `sit` today; whether SIT is redeployed is unknown.

## Investigation Plan

1. Web: which endpoints the screen calls when it opens, and which one raises this message.
2. API: what those endpoints read (tables, schema) and what can throw.
3. Database (read-only): do the V5 / V6 objects exist in the schema the SIT backend uses.
4. Server log of SIT for the trace id, if available.

## Findings So Far (2026-12-02)

### Frontend Trace

`components/tax/JournalPage.tsx:379` shows `cat.load_failed` ("Không tải / lưu được danh mục…") when **either** the
journal load (`jr.error`) **or** the ledger load (`ledger.error`) fails — the message does not say which. On open the
screen calls the ledger (`GET /companies/{mst}/ledger/accounts`, posting defaults) and the journal
(`POST /companies/{mst}/journal/open`, `WeInvoiceJournalController:54`).

### Backend Trace

`JournalService.open` → `loadPeriod` (invoices, vouchers, originals of the period) → `ensure` (creates Nháp vouchers for
invoices without one — **writes** `winv_jrnl_vchr`) → `view`. Any runtime exception in these (SQL, NPE, arithmetic in
`JournalEngine` / `VatReconciler`) surfaces as WBE9999. `JournalRepository` does not use the conversion SQL changed by
D4 (`InvoiceQueryRepository` CONV) — that change is not on this path.

### Database Trace (read-only, shared engine DB `wetax_scraping`, schema `weinvoice`)

| Check | Result |
|---|---|
| V5 / V6 tables (`winv_ctlg_init`, `winv_acnt_subj`, `winv_acnt_dflt`, `winv_item_grp`, `winv_unit`, `winv_item`, `winv_item_conv`, `winv_item_his`, `winv_jrnl_rule`, `winv_jrnl_vchr`) | all EXIST |
| Columns vs V5 / V6 DDL | match on all 10 tables |
| Owner / grants | same owner and default ACL as the working `winv_cmpn_infm`, `winv_sync_cvrg` |
| Sequences (`sq_winv_item_seq`, `sq_winv_unit_seq`, `sq_winv_jrnl_rule_seq`, `sq_winv_item_his_seq`) | exist |
| Data | `winv_ctlg_init` 3 rows, `winv_acnt_subj` 466 rows (chart initialised for some MST) |

So "V5 / V6 not applied" is **ruled out** for this database. Assumption: the SIT backend uses this same database
(`WECMS_WEINVOICE_DB_*` on the SIT host — not verified from here).

### Not Done (needs the user / SIT access)

- The failing request is not identified: the error body carries `path` and `trace_id`; the SIT server log has the stack
  trace for that trace id. No SIT log access from this machine.
- Not reproduced locally: `POST /journal/open` writes vouchers into the shared database, so it was not run against it.

### Incident during the investigation

The first read-only check script printed the engine `DATABASE_URL` connection string (it is in key=value form, which
the script did not expect) into the local tool output, including the database password. Nothing was sent outside this
machine. Reported to the user; rotation of that password is the user's / DBA's decision.

### Failing request (user, 2026-12-02)

DevTools on SIT: `POST https://we-scraping.wetax.com.vn/api/v1/weinvoice/companies/1201496252/journal/open` fails.

### Reproduction (read-only)

`JournalService.open("1201496252", 2026-11-01 … 2026-11-30)` re-run from a throw-away worktree at `fff7ada` (current
`sit`) against the shared database, through a JDBC connection with
`options=-c default_transaction_read_only=on` (PostgreSQL refuses every write in that session), service wired as in
the application (`JournalRepository`, `LedgerRepository`, `LedgerService`, mocked `CompanyAccessGuard` returning the
MST's single owner). Result — the same unexpected exception the SIT handler turns into WBE9999:

```
java.lang.NullPointerException: Cannot invoke "java.lang.Integer.intValue()"
  at ...repository.JournalRepository.head(JournalRepository.java:139)
  at ...repository.JournalRepository.lambda$load$0(JournalRepository.java:113)
  at ...repository.JournalRepository.invoices(JournalRepository.java:98)
  at ...service.JournalService.loadPeriod(JournalService.java:114)
  at ...service.JournalService.open(JournalService.java:104)
```

The worktree and harness were removed afterwards; nothing was written to the database.

## Root Cause

`JournalRepository.java:139` (introduced in `b765240`, the v1.2 auto-journal commit):

```java
if (kind == null) kind = tthai == 2 ? 1 : tthai == 3 ? 2 : null;
```

Java types the nested conditional as `int` (outer branches `int` and `Integer` → binary numeric promotion), so the
inner `null` is **unboxed** and throws whenever the invoice is neither a replacement (2) nor an adjustment (3) and its
XML carries no `tinh_chat` — i.e. **every ordinary invoice**. Any period containing one ordinary invoice fails while the
invoices are being read, before a single voucher is proposed.

Evidence of scope: 51 invoices of 1201496252 dated November 2026; `winv_jrnl_vchr` holds **0 vouchers for every MST**
— the auto-journal has never opened a period successfully on this database. Not related to today's commits
(`fe544ba`, `fff7ada`) nor to V5 / V6 (applied).

**Finding Classification:** BUG (code defect, API).

### Why the tests did not catch it

`JournalServiceTest` mocks `JournalRepository`; nothing exercises `JournalRepository.head` with a `ResultSet` (no
query-contract / row-mapping test for the invoice loader). Grep of `domain/weinvoice` main code: this is the only
nested `? n : … ? n : null` conditional.

## Recommended Implementation

1. `JournalRepository.head`: assign without unboxing, e.g.
   `if (kind == null) kind = tthai == 2 ? Integer.valueOf(1) : tthai == 3 ? Integer.valueOf(2) : null;`
   (or an `if / else if`).
2. Regression test: drive `JournalRepository.invoices` with a mocked `WeInvoiceDb` whose row callback receives a mocked
   `ResultSet` for an ordinary invoice (`tthai` 1, no `rel`, no `raw_*`) — must load with `related == null`; plus
   `tthai` 2 / 3 without `tinh_chat` → related kind 1 / 2. Must fail on the current code (NPE).
3. Re-run the read-only replay for 1201496252 / 11-2026; expected result: the call reaches the first write
   (`saveVouchers`) and stops with PostgreSQL's read-only error — i.e. the whole read and proposal path passes.
4. Deploy to SIT, open Tự động hạch toán for 11-2026 (creates the Nháp vouchers).

| | |
|---|---|
| Affected repositories | we-scraping-api only (web unchanged) |
| DB impact | NONE |
| API impact | `POST /journal/open`, `/reprocess` and every journal call that loads invoices stop failing |
| Risk | low — one expression; `kind` semantics unchanged |

**Status:** investigation COMPLETE · Approval APPROVED (2026-12-02) · implemented in the
[fix record](../../bugs/weinvoice-auto-journal-open-npe-fix-2026-12-02.md).
