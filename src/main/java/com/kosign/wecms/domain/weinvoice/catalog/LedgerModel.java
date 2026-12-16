package com.kosign.wecms.domain.weinvoice.catalog;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Wire / domain records of the chart of accounts and the item catalogue of one MST
 * (UI Spec v1.2 §3.16, §3.17). Field names follow the prototype ({@code lib/api/accounts.ts},
 * {@code lib/api/catalog.ts}); the global SNAKE_CASE strategy turns them into snake_case on the wire.
 *
 * <p>Code values on the wire are the prototype's: nature {@code D|C|B|N}; track
 * {@code ""|customer|supplier|employee|any}; item type {@code goods|service|material|product|tool};
 * tax reduction {@code unknown|yes|no}; VAT rate {@code ""|0|5|8|10|KCT|KKKNT}; conversion {@code mul|div}.
 *
 * <p>Record: docs/features/addon-service/weinvoice/weinvoice-ledger-catalog-v1-2-2026-12-02.md.
 */
public final class LedgerModel {

    private LedgerModel() {
    }

    /* ------------------------------------------------------------ chart of accounts */

    public record Account(String no, String name, String parent, String nature, String desc, boolean fx,
                          String track, boolean trackBank, String nameEn, String nameKo, boolean active,
                          boolean std) {
    }

    /** Posting defaults (Tài khoản ngầm định) — prototype {@code PostingDefaults}. */
    public record PostingDefaults(String service, String goods, String vatIn, String payable, String receivable,
                                  String revenue, String revenueSvc, String salesDisc, String vatOut, String feeOut) {

        /** Prototype key → account, in the prototype's key order. */
        public Map<String, String> toMap() {
            Map<String, String> m = new LinkedHashMap<>();
            m.put("service", service);
            m.put("goods", goods);
            m.put("vatIn", vatIn);
            m.put("payable", payable);
            m.put("receivable", receivable);
            m.put("revenue", revenue);
            m.put("revenueSvc", revenueSvc);
            m.put("salesDisc", salesDisc);
            m.put("vatOut", vatOut);
            m.put("feeOut", feeOut);
            return m;
        }

        public static PostingDefaults fromMap(Map<String, String> m) {
            return new PostingDefaults(m.get("service"), m.get("goods"), m.get("vatIn"), m.get("payable"),
                    m.get("receivable"), m.get("revenue"), m.get("revenueSvc"), m.get("salesDisc"),
                    m.get("vatOut"), m.get("feeOut"));
        }
    }

    /**
     * One version of the posting defaults (UI Spec v1.4 §3.25): valid {@code from} – {@code to} (ISO dates, null =
     * unbounded), judged on the invoice issue date. Versions of an MST never overlap and are ordered by {@code from}.
     */
    public record DefaultVersion(String from, String to, PostingDefaults defaults) {

        public boolean validOn(String isoDate) {
            if (isoDate == null || isoDate.isBlank()) return to == null;
            String d = isoDate.length() > 10 ? isoDate.substring(0, 10) : isoDate;
            return (from == null || d.compareTo(from) >= 0) && (to == null || d.compareTo(to) <= 0);
        }
    }

    /**
     * Edit of one default version. {@code versionFrom}: start of the version being edited (null / blank = the first
     * version). {@code applyFrom} blank = "Sửa cho khoảng hiệu lực đang chọn" (edit in place); a date X = "Áp dụng từ ngày
     * X" — the version ends X − 1 and a new version with {@code defaults} runs from X to the version's old end.
     */
    public record DefaultVersionRequest(String versionFrom, String applyFrom, PostingDefaults defaults) {
    }

    /** {@code result} of the save + the versions after it. */
    public record DefaultVersionsResponse(Result result, List<DefaultVersion> versions) {
    }

    /** Number of places an account is referenced (posting defaults, items; journal rules / vouchers later). */
    public record Usage(String no, int count) {
    }

    public record ChartResponse(List<Account> accounts, boolean customized, PostingDefaults defaults,
                                List<Usage> usage) {
    }

    /** {@code original} = account number being edited; empty / null = new account. */
    public record AccountSaveRequest(Account account, String original) {
    }

    public record ImportRow(String no, String name, String nature, String nameEn, String nameKo, String desc,
                            Boolean active, String parent) {
    }

    /** {@code mode}: {@code add} (new numbers only) or {@code update} (also overwrite existing numbers). */
    public record AccountImportRequest(List<ImportRow> rows, String mode) {
    }

    public record ImportError(String no, String err) {
    }

    public record ImportSummary(int added, int updated, int skipped, List<ImportError> errors) {
    }

    public record ActiveRequest(boolean active) {
    }

    /* ------------------------------------------------------------ item catalogue */

    /** {@code items} = number of items in the group (read only). */
    public record Group(String code, String name, String prefix, boolean active, boolean std, int items) {
    }

    public record GroupSaveRequest(Group group, String original) {
    }

    /** {@code items} = number of items using the unit as main or conversion unit (read only). */
    public record Unit(String id, String name, String desc, String aliases, boolean active, int items) {
    }

    public record Conv(String unitId, BigDecimal rate, String op, String desc) {
    }

    /** {@code accEdited}: account fields set by hand ({@code invAcc}, {@code expAcc} …), kept on type change. */
    public record Item(String id, String code, String name, String type, String group, String unitId,
                       String vatRate, String taxRdc, String invAcc, String expAcc, String revAcc, String discAcc,
                       String allowAcc, String rtnAcc, List<String> accEdited, String buyDesc, String sellDesc,
                       String desc, String sctGroup, List<Conv> convs, boolean active, String createdAt,
                       String updatedAt) {
    }

    public record CatalogResponse(List<Group> groups, List<Unit> units, List<Item> items) {
    }

    public record IdsRequest(List<String> ids, Boolean active) {
    }

    /** Bulk edit: a {@code null} field keeps the item's value. */
    public record BulkPatch(String group, String unitId, String vatRate, String taxRdc, String invAcc, String expAcc,
                            String revAcc, String discAcc, String allowAcc, String rtnAcc) {
    }

    public record BulkRequest(List<String> ids, BulkPatch patch) {
    }

    public record ItemBatchRequest(List<Item> items) {
    }

    public record BatchRowResult(int index, String id, String code, List<FieldError> errors) {
    }

    public record BatchResult(int saved, List<BatchRowResult> rows) {
    }

    public record HistoryEntry(String at, String by, String what) {
    }

    public record UnitSuggestion(String name, long count) {
    }

    /* ------------------------------------------------------------ outcomes */

    /** One validation problem: {@code key} is the prototype's i18n key (e.g. {@code cat.err.code_dup}). */
    public record FieldError(String field, String key, Map<String, String> params) {
        public static FieldError of(String field, String key) {
            return new FieldError(field, key, Map.of());
        }
    }

    /**
     * Outcome of a write the user can correct: {@code ok=false} with {@code error} (single message key,
     * e.g. {@code duplicate} / {@code cat.err.unit_dup}) and / or field {@code errors}. {@code id} = saved row.
     */
    public record Result(boolean ok, String error, Map<String, String> params, List<FieldError> errors, String id) {

        public static Result success() {
            return new Result(true, null, Map.of(), List.of(), null);
        }

        public static Result success(String id) {
            return new Result(true, null, Map.of(), List.of(), id);
        }

        public static Result fail(String error) {
            return new Result(false, error, Map.of(), List.of(), null);
        }

        public static Result fail(String error, Map<String, String> params) {
            return new Result(false, error, params, List.of(), null);
        }

        public static Result fields(List<FieldError> errors) {
            return new Result(false, null, Map.of(), errors, null);
        }
    }
}
