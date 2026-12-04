package com.kosign.wecms.domain.weinvoice.controller;

import com.kosign.wecms.common.response.ApiResponse;
import com.kosign.wecms.domain.weinvoice.journal.JournalApi.BulkAccountRequest;
import com.kosign.wecms.domain.weinvoice.journal.JournalApi.ClassRequest;
import com.kosign.wecms.domain.weinvoice.journal.JournalApi.Count;
import com.kosign.wecms.domain.weinvoice.journal.JournalApi.EditSideRequest;
import com.kosign.wecms.domain.weinvoice.journal.JournalApi.EnabledRequest;
import com.kosign.wecms.domain.weinvoice.journal.JournalApi.ExportRequest;
import com.kosign.wecms.domain.weinvoice.journal.JournalApi.JournalView;
import com.kosign.wecms.domain.weinvoice.journal.JournalApi.MoveRequest;
import com.kosign.wecms.domain.weinvoice.journal.JournalApi.PeriodRequest;
import com.kosign.wecms.domain.weinvoice.journal.JournalApi.RateRequest;
import com.kosign.wecms.domain.weinvoice.journal.JournalApi.ReprocessRequest;
import com.kosign.wecms.domain.weinvoice.journal.JournalApi.RuleRequest;
import com.kosign.wecms.domain.weinvoice.journal.JournalApi.RuleView;
import com.kosign.wecms.domain.weinvoice.journal.JournalApi.StatusRequest;
import com.kosign.wecms.domain.weinvoice.journal.JournalApi.VatSrcRequest;
import com.kosign.wecms.domain.weinvoice.journal.JournalApi.VoucherView;
import com.kosign.wecms.domain.weinvoice.catalog.CatalogWorkbook.ExportFile;
import com.kosign.wecms.domain.weinvoice.journal.JournalWorkbook;
import com.kosign.wecms.domain.weinvoice.service.JournalService;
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
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * WeInvoice Tự động hạch toán of one managed MST (UI Spec v1.2 §3.9, §3.13–3.15): saved vouchers, posting rules and the
 * listing / import files. The MST must be one of the signed-in user's active tax codes ({@code WBE3002}).
 *
 * <p>Record: docs/features/addon-service/weinvoice/weinvoice-auto-journal-v1-2-2026-12-02.md.
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/weinvoice/companies/{mst}/journal")
public class WeInvoiceJournalController {

    private final JournalService journal;

    /** Saved vouchers of the period; invoices without one get a Nháp voucher first. */
    @PostMapping("/open")
    public ApiResponse<JournalView> open(@PathVariable("mst") String mst, @RequestBody PeriodRequest request) {
        return ApiResponse.ok(journal.open(mst, request));
    }

    @PostMapping("/reprocess")
    public ApiResponse<Count> reprocess(@PathVariable("mst") String mst, @RequestBody ReprocessRequest request) {
        return ApiResponse.ok(new Count(journal.reprocess(mst, request)));
    }

    /* ------------------------------------------------------------ vouchers */

    @PutMapping("/vouchers/{invId}/entries/{entryId}")
    public ApiResponse<VoucherView> editSide(@PathVariable("mst") String mst, @PathVariable("invId") long invId,
                                             @PathVariable("entryId") String entryId,
                                             @RequestBody EditSideRequest request) {
        return ApiResponse.ok(journal.editSide(mst, invId, entryId, request.side(), request.account()));
    }

    @PutMapping("/vouchers/{invId}/entries/{entryId}/class")
    public ApiResponse<VoucherView> setClass(@PathVariable("mst") String mst, @PathVariable("invId") long invId,
                                             @PathVariable("entryId") String entryId,
                                             @RequestBody ClassRequest request) {
        return ApiResponse.ok(journal.setClass(mst, invId, entryId, request.cls()));
    }

    @PutMapping("/vouchers/{invId}/rate")
    public ApiResponse<VoucherView> setRate(@PathVariable("mst") String mst, @PathVariable("invId") long invId,
                                            @RequestBody RateRequest request) {
        return ApiResponse.ok(journal.setRate(mst, invId, request.rate()));
    }

    @PutMapping("/vouchers/{invId}/vat-source")
    public ApiResponse<VoucherView> setVatSrc(@PathVariable("mst") String mst, @PathVariable("invId") long invId,
                                              @RequestBody VatSrcRequest request) {
        return ApiResponse.ok(journal.setVatSrc(mst, invId, request.src()));
    }

    @PostMapping("/vouchers/{invId}/unlock")
    public ApiResponse<VoucherView> unlock(@PathVariable("mst") String mst, @PathVariable("invId") long invId) {
        return ApiResponse.ok(journal.unlock(mst, invId));
    }

    @DeleteMapping("/vouchers/{invId}")
    public ApiResponse<Count> remove(@PathVariable("mst") String mst, @PathVariable("invId") long invId) {
        journal.remove(mst, invId);
        return ApiResponse.ok(new Count(1));
    }

    @PostMapping("/vouchers/status")
    public ApiResponse<Count> setStatus(@PathVariable("mst") String mst, @RequestBody StatusRequest request) {
        return ApiResponse.ok(new Count(journal.setStatus(mst, request.invIds(), request.status())));
    }

    @PostMapping("/vouchers/bulk-account")
    public ApiResponse<Count> bulkAccount(@PathVariable("mst") String mst, @RequestBody BulkAccountRequest request) {
        return ApiResponse.ok(new Count(journal.bulkAccount(mst, request)));
    }

    /* ------------------------------------------------------------ rules */

    @GetMapping("/rules")
    public ApiResponse<List<RuleView>> rules(@PathVariable("mst") String mst) {
        return ApiResponse.ok(journal.rules(mst));
    }

    @PostMapping("/rules")
    public ApiResponse<List<RuleView>> saveRule(@PathVariable("mst") String mst, @RequestBody RuleRequest request) {
        return ApiResponse.ok(journal.saveRule(mst, request));
    }

    @PutMapping("/rules/{id}/enabled")
    public ApiResponse<List<RuleView>> setRuleEnabled(@PathVariable("mst") String mst, @PathVariable("id") long id,
                                                      @RequestBody EnabledRequest request) {
        return ApiResponse.ok(journal.setRuleEnabled(mst, id, request != null && Boolean.TRUE.equals(request.enabled())));
    }

    @PostMapping("/rules/{id}/move")
    public ApiResponse<List<RuleView>> moveRule(@PathVariable("mst") String mst, @PathVariable("id") long id,
                                                @RequestBody MoveRequest request) {
        return ApiResponse.ok(journal.moveRule(mst, id, request == null || request.delta() == null ? 1 : request.delta()));
    }

    @PostMapping("/rules/{id}/duplicate")
    public ApiResponse<List<RuleView>> duplicateRule(@PathVariable("mst") String mst, @PathVariable("id") long id) {
        return ApiResponse.ok(journal.duplicateRule(mst, id));
    }

    @DeleteMapping("/rules/{id}")
    public ApiResponse<List<RuleView>> deleteRule(@PathVariable("mst") String mst, @PathVariable("id") long id) {
        return ApiResponse.ok(journal.deleteRule(mst, id));
    }

    /* ------------------------------------------------------------ files */

    /**
     * {@code format}: listing (Bảng kê, nothing marked) · general · fast (xlsx) · misa (zip). The import formats mark
     * the vouchers Đã xuất. {@code X-Voucher-Count} = vouchers in the file.
     */
    @PostMapping("/export")
    public ResponseEntity<byte[]> export(@PathVariable("mst") String mst, @RequestBody ExportRequest request) {
        JournalService.Export x = journal.export(mst, request);
        ExportFile file = x.file();
        ContentDisposition cd = ContentDisposition.builder("attachment")
                .filename(file.fileName(), StandardCharsets.UTF_8)
                .build();
        String type = file.fileName().endsWith(".zip") ? JournalWorkbook.ZIP_TYPE : ExportFile.MEDIA_TYPE;
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, cd.toString())
                .header("X-Voucher-Count", String.valueOf(x.vouchers()))
                .header("Access-Control-Expose-Headers", HttpHeaders.CONTENT_DISPOSITION + ", X-Voucher-Count")
                .contentType(MediaType.parseMediaType(type))
                .body(file.content());
    }
}
