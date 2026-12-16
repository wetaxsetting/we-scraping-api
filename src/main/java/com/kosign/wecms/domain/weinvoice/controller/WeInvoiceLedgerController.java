package com.kosign.wecms.domain.weinvoice.controller;

import com.kosign.wecms.common.response.ApiResponse;
import com.kosign.wecms.domain.weinvoice.catalog.CatalogWorkbook.ExportFile;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.AccountImportRequest;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.AccountSaveRequest;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.ActiveRequest;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.BatchResult;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.BulkRequest;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.CatalogResponse;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.ChartResponse;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.GroupSaveRequest;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.HistoryEntry;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.IdsRequest;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.ImportSummary;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.Item;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.ItemBatchRequest;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.DefaultVersionRequest;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.DefaultVersionsResponse;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.PostingDefaults;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.Result;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.Unit;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.UnitSuggestion;
import com.kosign.wecms.domain.weinvoice.service.ItemCatalogService;
import com.kosign.wecms.domain.weinvoice.service.LedgerService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * WeInvoice Hệ thống tài khoản / Tài khoản ngầm định / VTHH · Nhóm VTHH · Đơn vị tính of one managed MST
 * (UI Spec v1.2 §3.16, §3.17). The MST must be one of the signed-in user's active tax codes ({@code WBE3002}).
 * Corrections the user can make (duplicate number, group in use …) come back as a {@link Result} with
 * {@code ok=false} and the prototype's i18n key, not as an error envelope.
 *
 * <p>Record: docs/features/addon-service/weinvoice/weinvoice-ledger-catalog-v1-2-2026-12-02.md.
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/weinvoice/companies/{mst}")
public class WeInvoiceLedgerController {

    private final LedgerService ledger;
    private final ItemCatalogService catalog;

    /* ------------------------------------------------------------ chart of accounts */

    @GetMapping("/ledger/accounts")
    public ApiResponse<ChartResponse> chart(@PathVariable("mst") String mst) {
        return ApiResponse.ok(ledger.chart(mst));
    }

    @PostMapping("/ledger/accounts")
    public ApiResponse<Result> saveAccount(@PathVariable("mst") String mst, @RequestBody AccountSaveRequest request) {
        return ApiResponse.ok(ledger.save(mst, request));
    }

    @DeleteMapping("/ledger/accounts/{no}")
    public ApiResponse<Result> deleteAccount(@PathVariable("mst") String mst, @PathVariable("no") String no) {
        return ApiResponse.ok(ledger.delete(mst, no));
    }

    @PutMapping("/ledger/accounts/{no}/active")
    public ApiResponse<Result> setAccountActive(@PathVariable("mst") String mst, @PathVariable("no") String no,
                                                @RequestBody ActiveRequest request) {
        return ApiResponse.ok(ledger.setActive(mst, no, request != null && request.active()));
    }

    @PostMapping("/ledger/accounts/import")
    public ApiResponse<ImportSummary> importAccounts(@PathVariable("mst") String mst,
                                                     @RequestBody AccountImportRequest request) {
        return ApiResponse.ok(ledger.importAccounts(mst, request));
    }

    @PostMapping("/ledger/accounts/reset")
    public ApiResponse<ChartResponse> resetChart(@PathVariable("mst") String mst) {
        return ApiResponse.ok(ledger.reset(mst));
    }

    @PutMapping("/ledger/posting-defaults")
    public ApiResponse<Result> saveDefaults(@PathVariable("mst") String mst, @RequestBody PostingDefaults request) {
        return ApiResponse.ok(ledger.saveDefaults(mst, request));
    }

    @PostMapping("/ledger/posting-defaults/reset")
    public ApiResponse<Result> resetDefaults(@PathVariable("mst") String mst) {
        return ApiResponse.ok(ledger.resetDefaults(mst));
    }

    /** Versions of the posting defaults (UI Spec v1.4 §3.25, F7). */
    @GetMapping("/ledger/posting-default-versions")
    public ApiResponse<DefaultVersionsResponse> defaultVersions(@PathVariable("mst") String mst) {
        return ApiResponse.ok(ledger.defaultVersions(mst));
    }

    /** Edits one version in place, or from a date (the version is split). */
    @PutMapping("/ledger/posting-default-versions")
    public ApiResponse<DefaultVersionsResponse> saveDefaultVersion(@PathVariable("mst") String mst,
                                                                   @RequestBody DefaultVersionRequest request) {
        return ApiResponse.ok(ledger.saveDefaultVersion(mst, request));
    }

    /* ------------------------------------------------------------ item catalogue */

    @GetMapping("/catalog")
    public ApiResponse<CatalogResponse> catalog(@PathVariable("mst") String mst) {
        return ApiResponse.ok(catalog.catalog(mst));
    }

    @PostMapping("/catalog/groups")
    public ApiResponse<Result> saveGroup(@PathVariable("mst") String mst, @RequestBody GroupSaveRequest request) {
        return ApiResponse.ok(catalog.saveGroup(mst, request));
    }

    @PutMapping("/catalog/groups/{code}/active")
    public ApiResponse<Result> setGroupActive(@PathVariable("mst") String mst, @PathVariable("code") String code,
                                              @RequestBody ActiveRequest request) {
        return ApiResponse.ok(catalog.setGroupActive(mst, code, request != null && request.active()));
    }

    @DeleteMapping("/catalog/groups/{code}")
    public ApiResponse<Result> deleteGroup(@PathVariable("mst") String mst, @PathVariable("code") String code) {
        return ApiResponse.ok(catalog.deleteGroup(mst, code));
    }

    @PostMapping("/catalog/units")
    public ApiResponse<Result> saveUnit(@PathVariable("mst") String mst, @RequestBody Unit request) {
        return ApiResponse.ok(catalog.saveUnit(mst, request));
    }

    @PutMapping("/catalog/units/active")
    public ApiResponse<Result> setUnitsActive(@PathVariable("mst") String mst, @RequestBody IdsRequest request) {
        return ApiResponse.ok(catalog.setUnitsActive(mst, request == null ? List.of() : request.ids(),
                request != null && Boolean.TRUE.equals(request.active())));
    }

    @DeleteMapping("/catalog/units/{id}")
    public ApiResponse<Result> deleteUnit(@PathVariable("mst") String mst, @PathVariable("id") String id) {
        return ApiResponse.ok(catalog.deleteUnit(mst, id));
    }

    @GetMapping("/catalog/units/suggestions")
    public ApiResponse<List<UnitSuggestion>> unitSuggestions(@PathVariable("mst") String mst) {
        return ApiResponse.ok(catalog.unitSuggestions(mst));
    }

    @PostMapping("/catalog/items")
    public ApiResponse<Result> saveItem(@PathVariable("mst") String mst, @RequestBody Item request) {
        return ApiResponse.ok(catalog.saveItem(mst, request));
    }

    @PostMapping("/catalog/items/batch")
    public ApiResponse<BatchResult> saveItems(@PathVariable("mst") String mst, @RequestBody ItemBatchRequest request) {
        return ApiResponse.ok(catalog.saveItems(mst, request == null ? List.of() : request.items()));
    }

    @PutMapping("/catalog/items/active")
    public ApiResponse<Result> setItemsActive(@PathVariable("mst") String mst, @RequestBody IdsRequest request) {
        return ApiResponse.ok(catalog.setItemsActive(mst, request == null ? List.of() : request.ids(),
                request != null && Boolean.TRUE.equals(request.active())));
    }

    @PostMapping("/catalog/items/delete")
    public ApiResponse<Result> deleteItems(@PathVariable("mst") String mst, @RequestBody IdsRequest request) {
        return ApiResponse.ok(catalog.deleteItems(mst, request == null ? List.of() : request.ids()));
    }

    @PostMapping("/catalog/items/bulk")
    public ApiResponse<Result> bulkUpdate(@PathVariable("mst") String mst, @RequestBody BulkRequest request) {
        return ApiResponse.ok(catalog.bulkUpdate(mst, request == null ? List.of() : request.ids(),
                request == null ? null : request.patch()));
    }

    /* ------------------------------------------------------------ Excel (lists + import templates) */

    /** Chart of accounts; {@code template=true} → the import template. */
    @GetMapping("/ledger/accounts/export")
    public ResponseEntity<byte[]> exportAccounts(@PathVariable("mst") String mst,
                                                 @RequestParam(value = "template", defaultValue = "false") boolean template) {
        return download(ledger.exportAccounts(mst, template));
    }

    /** Items shown by the screen ({@code ids}; empty = all); {@code template=true} → the import template. */
    @PostMapping("/catalog/items/export")
    public ResponseEntity<byte[]> exportItems(@PathVariable("mst") String mst,
                                              @RequestParam(value = "template", defaultValue = "false") boolean template,
                                              @RequestBody(required = false) IdsRequest request) {
        return download(catalog.exportItems(mst, request == null ? List.of() : request.ids(), template));
    }

    @GetMapping("/catalog/units/export")
    public ResponseEntity<byte[]> exportUnits(@PathVariable("mst") String mst) {
        return download(catalog.exportUnits(mst));
    }

    private static ResponseEntity<byte[]> download(ExportFile file) {
        ContentDisposition cd = ContentDisposition.builder("attachment")
                .filename(file.fileName(), StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, cd.toString())
                .header("Access-Control-Expose-Headers", HttpHeaders.CONTENT_DISPOSITION)
                .contentType(MediaType.parseMediaType(ExportFile.MEDIA_TYPE))
                .body(file.content());
    }

    @GetMapping("/catalog/items/{id}/history")
    public ApiResponse<List<HistoryEntry>> itemHistory(@PathVariable("mst") String mst, @PathVariable("id") String id) {
        return ApiResponse.ok(catalog.history(mst, id));
    }
}
