# Test Result: WeInvoice Posting Rule Validity and Default Versions (UI Spec v1.4 F4–F8, D4)

**Date:** 2026-12-16
**Implementation record:** [weinvoice-posting-rule-validity-2026-12-16.md](../../features/addon-service/weinvoice/weinvoice-posting-rule-validity-2026-12-16.md)
**Final Result:** PASS (unit) · DB script not executed · manual not run

## Scope

Rule validity, "apply from" split, default-account versions, D4 seeding, journal proposal by issue date.

## Environment

Local Windows, JDK 21, `./gradlew test --offline`. No PostgreSQL.

## Automated Tests

- Full suite: 3 150 tests, 1 failed (pre-existing), 21 skipped.
- New: `PostingRuleValidityTest` 8/8, `RuleValidityMatchTest` 1/1.

## Existing Failures

`VatDeclarationLifecycleTest` › "sync accepts a period whose adjustments exceed its revenue" — fails on clean `origin/sit` too.

## New Failures

None.

## Database Verification

Not run — `docs/sql/2026/add-weinvoice-posting-rule-validity-2026-12-16.sql` not executed anywhere yet. SQL of
`usedRuleIds`, `defaultVersions`, `saveDefaultVersions` not executed against PostgreSQL.

## Not Tested

Live DB, SIT, browser.

## Recommendation

DBA runs the script on SIT, then deploy; check on SIT: edit a used rule → apply from a date; add a default version; open a
month before / after the split and compare proposals.
