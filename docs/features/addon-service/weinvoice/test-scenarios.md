# WeInvoice — Test Scenarios

Permanent scenarios for the WeInvoice API ([interface-specification.md](interface-specification.md)).
Evidence of a given run lives in `docs/testing/results/`, not here. "Unit" = covered by the unit tests
under `src/test/java/com/kosign/wecms/domain/weinvoice/`; "DB" = needs the WeInvoice database
(schema applied, engine data present).

## Tenant and access

| # | Scenario | Expected | Level |
|---|---|---|---|
| T1 | Call with a malformed `company_mst` | `WBE3001`, no database call | Unit |
| T2 | `company_mst` not connected to the signed-in user, or soft-deleted | `WBE3002` | Unit |
| T3 | Invoice id of an MST the user does not manage | `WBE3005` (not "forbidden") | DB |
| T4 | Two users of the same WeCMS company: each sees and manages only their own tax codes; any signed-in user (no admin role) adds / changes / removes their own | separate lists; `WBE3002` for the other user's MST | Unit |
| T5 | `WECMS_WEINVOICE_ENABLED=false`, any endpoint | `WBE3000`; no connection attempted | Unit |
| T6 | Every `WECMS_WEINVOICE_*` key present but blank (host `.env` copied from the keys-only template) | Application binds; module off (`enabled=false`, `test_data_enabled=false`, quota 5); no connection; `WBE3000` | Unit |

## Connections (screen 06)

| # | Scenario | Expected | Level |
|---|---|---|---|
| C1 | Add MST with a password GDT accepts | engine login-test first; row `CONNECTED`, password stored as `v1:…`, `CompanyItem` returned in the same call | Unit + live engine |
| C1b | Add MST with a password GDT rejects | `WBE3027` with the portal's message; nothing stored | Unit + live engine (fake account) |
| C1c | Engine down / not configured / timeout | `WBE3028`; nothing stored; the screen stops waiting | Unit |
| C2 | Add an MST already connected | `WBE3003` | Unit |
| C3 | Add when the quota is reached | `WBE3004` | Unit |
| C4 | Re-add a removed MST | verified again, row revived, new password, `CONNECTED` | Unit |
| C5 | Any response, any log line | never contains the password or its ciphertext | Unit |
| C6 | (2026-12-04) MST row added from an upload without password (`NEED_PASSWORD` / `PENDING`): list, detail, files, exports, dashboard, mailbox ONE scope | `WBE3049` "chưa kết nối Cục Thuế"; invoice ids answer `WBE3005`; row still editable (enter password, label, delete) | Unit |
| C7 | (2026-12-04) Same row after the password is accepted (`CONNECTED`), and later `ERROR` / `EXPIRED` | data visible again; the stored invoices are the one shared copy, nothing re-downloaded | Unit |
| C8 | (2026-12-04, engine) Two users hold the same MST with different GDT logins | engine uses only the password stored for the same login, never another login's | Unit (engine) |

## Mailbox connections (screen 08, 2026-11-12)

| # | Scenario | Expected | Level |
|---|---|---|---|
| M1 | Connect Gmail with an app password (spaces allowed) | spaces dropped; engine `mail/login-test` with `imap.gmail.com:993 SSL`; row `CONNECTED`, secret `v1:…`; `MailboxItem` in the same call | Unit + live engine |
| M2 | Gmail with a normal password / wrong length | `WBE3033`; engine not called | Unit |
| M3 | Company IMAP without host | `WBE3034`; engine not called; with host: port 993 / `SSL` by default | Unit |
| M4 | `company_mst` not one of the user's MSTs, or missing for `ONE` | `WBE3002` / `WBE_VALIDATION`; engine not called | Unit |
| M5 | Mail server refuses / engine down / folder missing | `WBE3029` (server text) / `WBE3030` / `WBE3036`; nothing stored | Unit + live engine |
| M6 | Same address connected again | the existing row is updated (no duplicate) | DB (manual) |
| M7 | Edit with blank password | stored secret decrypted for the re-test and kept | Unit |
| M8 | Scan now | engine request `MAIL_SCAN {mailbox_id}`, `RequestAccepted` | Unit + live engine |
| M9 | Microsoft authorize when not configured | `WBE3032` | Unit |
| M10 | Microsoft callback: cancelled / forged or expired state / exchange refused / login refused | 302 `?ms=error&reason=denied · state · exchange · refused`; nothing stored | Unit |
| M11 | Microsoft callback success | refresh token stored encrypted, kind `MICROSOFT`, 302 `?ms=ok`; no code / token in the URL | Unit + live Microsoft (manual) |
| M12 | Any response, any log line | never contains a password, app password, refresh token or its ciphertext | Unit |

## Notifications (header bell, 2026-11-12)

| # | Scenario | Expected | Level |
|---|---|---|---|
| N1 | List without `filter` and without `company_mst` | `WBE3037`; nothing queried | Unit |
| N2 | `filter=mst` with an MST the user does not manage / unknown `filter` | `WBE3002` / HTTP 400 `WBE_VALIDATION`; nothing queried | Unit |
| N3 | `filter=all` / `filter=action` | every active MST of the user; `action` only the two error types, engine tables not queried | Unit |
| N4 | New invoices, XML and PDFs in one hour | one item per (type, MST, direction, UTC hour); `at` = latest event; `months` newest first, ≤ 3 | Unit (SQL contract) + DB |
| N5 | Uploaded / test-data invoices and uploaded PDFs | no `NEW_INVOICES` / `XML_READY` for invoices created by an upload; PDFs with `source_id` `upload` / `test_data` not counted | Unit (SQL contract) + DB |
| N6 | PDFs from mail and from the provider in the same hour | one `PDF_READY` with `from_email` + `from_provider` = `count` | Unit |
| N7 | GDT password refused / mailbox login refused | `GDT_LOGIN_ERROR` / `MAILBOX_ERROR` with `action=true`, `status`, `message`; a later failure → new id, unread | Unit |
| N8 | V2 (`winv_mlbx_infm`) not installed | no `MAILBOX_ERROR`, no SQL error; picked up within 5 min of installing | Unit |
| N9 | "Read all" of one MST, then a new event in an already listed hour | items of that MST up to the marker read, other MSTs unchanged; the bucket with the new event unread again | Unit |
| N10 | Item marked read by id, more events in the same hour | stays read | Unit |
| N11 | `POST /read` with markers, malformed ids, another user's MST, > 100 ids | first three ignored (204); > 100 → `WBE_VALIDATION` | Unit |
| N12 | `GET /unread-count` after "read all" | only events newer than the marker are scanned; same count as the list's read rule | Unit (+ DB for timing) |
| N13 | Paging | newest first, stable order for equal times, `size` default 20, max 100 | Unit |
| N14 | `POST /read`, `POST /read-all` | HTTP 204, no body | Unit |

## Invoices (screens 04, 05)

| # | Scenario | Expected | Level |
|---|---|---|---|
| I1 | List with filters | filters bound as parameters; keyword `%` / `_` escaped; unknown sort → newest first | Unit |
| I2 | KPIs with USD / KRW invoices | totals in VND (× `TGia`); cancelled and replaced left out of amounts | DB |
| I3 | Invoice with `tthai` NULL and Excel text "Hóa đơn đã bị xóa bỏ/hủy bỏ" | status `cancelled` | Unit |
| I4 | Provider added to the catalogue | old invoices show the new name (read-time join) | DB |
| I5 | Coded invoice without XML in a selection, "fetch missing XML" | queued; invoices `K…` counted in `skipped_no_code` | DB |
| I6 | Replacement invoice | `related.relation = replaces`, `related_id` set when the original is stored | DB |
| I7 | Cash-register invoice (no `<MSTTCGP>`), PDF fetched by an adapter / seller with other invoices | provider = adapter's provider, else seller's usual one; `needs_lookup_code` not raised (2026-11-26) | Unit + DB |

## Files (UI Spec 3.5)

| # | Scenario | Expected | Level |
|---|---|---|---|
| F1 | Upload a non-PDF as `pdf` | `WBE3008` | Unit |
| F2 | PDF named after the invoice | `ok`, stored as `u<n>` | Unit |
| F3 | Unproven PDF on a record that has a PDF | `needs_confirm` [`pdf_exists`, `pdf_not_matched`], nothing stored | Unit |
| F4 | Same with `confirm=replace&confirm=attach_anyway` | stored, flagged confirmed, earlier upload retired | Unit |
| F5 | XML of another invoice | `needs_confirm` [`xml_key_mismatch`] | Unit |
| F6 | Matching XML | stored, `IMPORT` queued with `{invoice_id, file_id}` | Unit |
| F7 | XML with an external entity (XXE) | `WBE3009`, entity not resolved | Unit |
| F8 | Delete `xml` / `pdf` | `WBE3007`; delete `u<n>` soft-deletes | Unit |
| F9 | Stored path containing `../` | refused (`WBE3010`) | Unit (guard) |

## Sync, mail, uploads

| # | Scenario | Expected | Level |
|---|---|---|---|
| S1 | Sync two MSTs | one `SYNC` request each, ids `R<n>` | DB |
| S2 | Period longer than 36 months / ending in the future | `WBE3023` / `WBE3016` | DB |
| S3 | Cancel a queued run / a finished run | `cancelled` / `WBE3012` | DB |
| S4 | History | requested runs and engine-scheduled runs (`J<n>`, trigger `schedule`), an engine run serving a request shown once | DB |
| M1 | Mail of another MST | not listed | DB |
| U1 | Upload `.exe` | `WBE3025` | DB |
| U2 | Adopt a foreign MST | MST added `need_password`, `IMPORT` queued for its files only | DB |

## Partner API

| # | Scenario | Expected | Level |
|---|---|---|---|
| P1 | Missing / wrong `X-Api-Key`, or no key configured | HTTP 401, `WBE3019` | Unit |
| P2 | Valid key | passes to the controller | Unit |
| P3 | Row of an Excel-imported cancelled invoice without code | `invoice_status` "Hóa đơn đã bị hủy", `check_result` "Cục thuế đã nhận không mã", `einv_test_results` "1", `currency_cd` "VND" | Unit |
| P4 | Detail row with a 2 100-character address | clipped to 2 000; whole row passes Bean Validation of the WeCMS record | Unit |
| P5 | WeCMS posts the rows to its own `scrape-results` | accepted, no row skipped for its check-result phrase | DB (WeCMS) |

## VAT declaration (2026-11-25)

| # | Scenario | Expected | Level |
|---|---|---|---|
| V1 | Create M10/2026 for an owned MST | row keyed `WI:` + 17 hex of (user, MST); `tp_tax_code` = MST, `tp_name` = company name; [26]/[29]–[33]/[32a] and [23]/[24] filled from the engine invoices | Unit + DB |
| V2 | Same MST, another user | separate book; the first user's `sid` answers `WBE_VAT_DECL_NOT_FOUND` | Unit |
| V3 | MST not managed by the user | `WBE3002` | Unit (guard) |
| V4 | Lock / unlock a book declaration | engine rows untouched; annex rows report processed = locked | Unit |
| V5 | Period with a USD invoice | amounts × `ty_gia` (VND) | DB |
| V6 | Sales invoice with an unmapped rate (`KHAC:x%`, blank) | sync refused `WBE_VAT_DECL_UNKNOWN_TAX_RATE` naming the rate | DB |
| V7 | Old `/api/v1/addon/vat-declarations` (WeCMS tenant) | unchanged, WeCMS e-invoice tables | Unit (lifecycle test) |
