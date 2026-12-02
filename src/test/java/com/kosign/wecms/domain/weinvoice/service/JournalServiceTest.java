package com.kosign.wecms.domain.weinvoice.service;

import com.kosign.wecms.common.exception.BusinessException;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerStandard;
import com.kosign.wecms.domain.weinvoice.common.CompanyAccessGuard;
import com.kosign.wecms.domain.weinvoice.journal.JournalApi.BulkAccountRequest;
import com.kosign.wecms.domain.weinvoice.journal.JournalApi.ExportRequest;
import com.kosign.wecms.domain.weinvoice.journal.JournalApi.JournalView;
import com.kosign.wecms.domain.weinvoice.journal.JournalApi.PeriodRequest;
import com.kosign.wecms.domain.weinvoice.journal.JournalApi.ReprocessRequest;
import com.kosign.wecms.domain.weinvoice.journal.JournalApi.RuleRequest;
import com.kosign.wecms.domain.weinvoice.journal.JournalApi.Target;
import com.kosign.wecms.domain.weinvoice.journal.JournalApi.VoucherView;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.Entry;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.Inv;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.Line;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.Related;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.Rule;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.Voucher;
import com.kosign.wecms.domain.weinvoice.journal.JournalWorkbook;
import com.kosign.wecms.domain.weinvoice.repository.CompanyConnectionRepository.CompanyRow;
import com.kosign.wecms.domain.weinvoice.repository.JournalRepository;
import com.kosign.wecms.domain.weinvoice.repository.LedgerRepository;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Auto-journal service with an in-memory voucher store (record weinvoice-auto-journal-v1-2-2026-12-02). */
class JournalServiceTest {

    private static final String OWNER = "lamine@gmail.com";
    private static final String MST = "0318793907";
    private static final PeriodRequest OCT = new PeriodRequest("2026-10-01", "2026-10-31", false);

    private final JournalRepository repo = mock(JournalRepository.class);
    private final LedgerRepository ledgerRepo = mock(LedgerRepository.class);
    private final CompanyAccessGuard guard = mock(CompanyAccessGuard.class);
    private final Map<Long, Voucher> store = new LinkedHashMap<>();
    private final List<Inv> invoices = new ArrayList<>();
    private final List<Rule> rules = new ArrayList<>();
    private JournalService service;

    @BeforeEach
    void setUp() {
        when(guard.ownerId()).thenReturn(OWNER);
        when(guard.userId()).thenReturn(OWNER);
        when(guard.requireCompany(anyString()))
                .thenReturn(new CompanyRow(OWNER, MST, null, null, "Công ty Mình", true, "CONNECTED", null, null, false, false, null, null));
        when(ledgerRepo.initialized(OWNER, MST, LedgerRepository.CTLG_ACCOUNTS)).thenReturn(true);
        when(ledgerRepo.accounts(OWNER, MST)).thenReturn(LedgerStandard.chart());
        when(ledgerRepo.defaults(OWNER, MST)).thenReturn(LedgerStandard.DEFAULTS.toMap());
        when(repo.rules(OWNER, MST)).thenAnswer(a -> List.copyOf(rules));
        when(repo.invoices(eq(MST), any(LocalDate.class), any(LocalDate.class))).thenAnswer(a -> List.copyOf(invoices));
        when(repo.invoicesById(eq(MST), anyCollection())).thenAnswer(a -> {
            Collection<Long> ids = a.getArgument(1);
            return invoices.stream().filter(i -> ids.contains(i.id())).toList();
        });
        when(repo.vouchers(eq(OWNER), eq(MST), anyCollection())).thenAnswer(a -> {
            Collection<Long> ids = a.getArgument(2);
            Map<Long, Voucher> out = new LinkedHashMap<>();
            for (Long id : ids) if (id != null && store.containsKey(id)) out.put(id, store.get(id));
            return out;
        });
        doAnswer(a -> {
            List<Voucher> list = a.getArgument(2);
            for (Voucher v : list) store.put(v.invId(), v);
            return null;
        }).when(repo).saveVouchers(eq(OWNER), eq(MST), anyList(), anyString());
        when(repo.markExported(eq(OWNER), eq(MST), anyCollection(), anyString(), anyString())).thenAnswer(a -> {
            Collection<Long> ids = a.getArgument(2);
            for (Long id : ids) store.computeIfPresent(id, (k, v) -> v.with(v.entries(), v.edits(), v.rate(),
                    v.rateEdited(), v.vatSrc(), JournalModel.EXPORTED));
            return ids.size();
        });
        LedgerService ledger = new LedgerService(ledgerRepo, guard);
        service = new JournalService(repo, ledgerRepo, ledger, guard);
    }

    // ------------------------------------------------------------------ fixtures

    private static BigDecimal bd(String s) {
        return new BigDecimal(s);
    }

    private static Line line(int seq, Integer kind, String name, String amount, String rate) {
        return new Line(seq, kind, null, name, "cái", bd("1"), bd(amount), bd(amount), rate, null);
    }

    private static Inv inv(long id, String dir, String symbol, String no, int tthai, List<Line> lines, String preTax,
                           String tax, String currency, BigDecimal rate, Related rel) {
        BigDecimal p = bd(preTax);
        BigDecimal t = bd(tax);
        return new Inv(id, dir, "2026-10-05", "1", symbol, no, "0101234567", "Công ty A", tthai,
                symbol.length() > 3 && symbol.charAt(3) == 'M', currency, rate, p, t, p.add(t), p.add(t),
                !lines.isEmpty(), lines, List.of(), List.of(), rel, null, null, null);
    }

    private static Inv purchase(long id, int tthai) {
        return inv(id, "purchase", "C26TAA", String.valueOf(id), tthai,
                List.of(line(1, 1, "Văn phòng phẩm", "1000", "10%"), line(2, 1, "Cước dịch vụ internet", "500", "10%")),
                "1500", "150", "VND", null, null);
    }

    private static Entry byId(Voucher v, String id) {
        return v.entries().stream().filter(e -> e.id().equals(id)).findFirst().orElseThrow();
    }

    // ------------------------------------------------------------------ open

    @Test
    void openCreatesDraftsOnlyForInvoicesThatNeedOne() {
        invoices.add(purchase(1, 1));
        invoices.add(purchase(2, 6));                       // cancelled
        invoices.add(purchase(3, 4));                       // replaced
        invoices.add(inv(4, "purchase", "C26MAA", "4", 1, List.of(line(1, 1, "Cơm", "100", "8%")), "100", "8",
                "VND", null, null));                        // cash register

        JournalView v = service.open(MST, OCT);

        assertThat(v.created()).isEqualTo(1);
        assertThat(store).containsOnlyKeys(1L);
        assertThat(store.get(1L).status()).isEqualTo(JournalModel.DRAFT);
        assertThat(store.get(1L).vno()).isEqualTo("MV1C26TAA-1");
        assertThat(v.skipped().cancelled()).isEqualTo(1);
        assertThat(v.skipped().replaced()).isEqualTo(1);
        assertThat(v.skipped().cashRegister()).isEqualTo(1);
        // goods → 156, "cước dịch vụ" → 6427, VAT grouped on 1331 / 3311
        Voucher saved = store.get(1L);
        assertThat(byId(saved, "i1").debit()).isEqualTo("156");
        assertThat(byId(saved, "i2").debit()).isEqualTo("6427");
        assertThat(saved.entries().stream().filter(e -> JournalModel.VAT.equals(e.line())).toList()).hasSize(1);

        JournalView again = service.open(MST, OCT);
        assertThat(again.created()).isZero();
        assertThat(again.vouchers().get(0).flags().outdated()).isFalse();
    }

    @Test
    void newRuleMakesUneditedVoucherOutdatedAndReprocessAppliesIt() {
        invoices.add(purchase(1, 1));
        service.open(MST, OCT);
        rules.add(new Rule(7, "purchase", null, null, "văn phòng phẩm", "contains", null, null, "6423", null, null,
                true, "manual", 10, null));

        JournalView v = service.open(MST, OCT);
        assertThat(v.vouchers().get(0).flags().outdated()).isTrue();

        int n = service.reprocess(MST, new ReprocessRequest("2026-10-01", "2026-10-31", false, "unedited", null));
        assertThat(n).isEqualTo(1);
        assertThat(byId(store.get(1L), "i1").debit()).isEqualTo("6423");
        assertThat(byId(store.get(1L), "i1").ruleId()).isEqualTo(7L);
        assertThat(service.open(MST, OCT).vouchers().get(0).flags().outdated()).isFalse();
    }

    // ------------------------------------------------------------------ edits

    @Test
    void handEditIsKeptThroughReprocessAndBlankDropsIt() {
        invoices.add(purchase(1, 1));
        service.open(MST, OCT);

        VoucherView v = service.editSide(MST, 1, "i1", "debit", "153");
        assertThat(v.edited()).containsEntry("i1", List.of("debit"));
        assertThat(byId(store.get(1L), "i1").debit()).isEqualTo("153");
        // 153 is a valid leaf of the standard chart → no invalid flag
        assertThat(v.flags().invalidAccounts()).isEmpty();

        rules.add(new Rule(7, "purchase", null, null, "văn phòng", "contains", null, null, "6423", null, null, true,
                "manual", 10, null));
        service.reprocess(MST, new ReprocessRequest("2026-10-01", "2026-10-31", false, "unedited", null));
        assertThat(byId(store.get(1L), "i1").debit()).isEqualTo("153");

        VoucherView back = service.editSide(MST, 1, "i1", "debit", "");
        assertThat(back.edited()).doesNotContainKey("i1");
        assertThat(byId(store.get(1L), "i1").debit()).isEqualTo("6423");
    }

    @Test
    void unknownAccountIsSavedButFlagged() {
        invoices.add(purchase(1, 1));
        service.open(MST, OCT);
        VoucherView v = service.editSide(MST, 1, "i2", "debit", "9999");
        assertThat(v.flags().invalidAccounts()).containsExactly("9999");
    }

    @Test
    void exportedVoucherCannotBeEditedUntilUnlocked() {
        invoices.add(purchase(1, 1));
        service.open(MST, OCT);
        service.export(MST, new ExportRequest("2026-10-01", "2026-10-31", "general", List.of(1L)));
        assertThat(store.get(1L).status()).isEqualTo(JournalModel.EXPORTED);

        assertThatThrownBy(() -> service.editSide(MST, 1, "i1", "debit", "153"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("WBE3047");
        assertThatThrownBy(() -> service.remove(MST, 1))
                .isInstanceOf(BusinessException.class).hasMessageContaining("WBE3047");
        verify(repo, never()).deleteVoucher(anyString(), anyString(), anyLong());
    }

    @Test
    void classChangeMovesUneditedCellsToTheServiceAccount() {
        invoices.add(purchase(1, 1));
        service.open(MST, OCT);
        VoucherView v = service.setClass(MST, 1, "i1", "service");
        assertThat(v.cls()).containsEntry("i1", "service");
        assertThat(byId(store.get(1L), "i1").debit()).isEqualTo("6427");
    }

    @Test
    void bulkCounterAccountChangesEveryPostedLineAndRegroupsVat() {
        invoices.add(purchase(1, 1));
        service.open(MST, OCT);
        int cells = service.bulkAccount(MST, new BulkAccountRequest(List.of(new Target(1, null)), "counter", "111"));
        assertThat(cells).isEqualTo(2);
        Voucher v = store.get(1L);
        assertThat(byId(v, "i1").credit()).isEqualTo("111");
        assertThat(byId(v, "i2").credit()).isEqualTo("111");
        Entry vat = v.entries().stream().filter(e -> JournalModel.VAT.equals(e.line())).findFirst().orElseThrow();
        assertThat(vat.credit()).isEqualTo("111");
    }

    @Test
    void selectedReprocessDropsHandEditsAndGoesBackToDraft() {
        invoices.add(purchase(1, 1));
        service.open(MST, OCT);
        service.editSide(MST, 1, "i1", "debit", "153");
        when(repo.setStatus(eq(OWNER), eq(MST), anyCollection(), eq(JournalModel.APPROVED), anyString())).thenAnswer(a -> {
            store.computeIfPresent(1L, (k, v) -> v.with(v.entries(), v.edits(), v.rate(), v.rateEdited(), v.vatSrc(),
                    JournalModel.APPROVED));
            return 1;
        });
        service.setStatus(MST, List.of(1L), "approved");

        int n = service.reprocess(MST, new ReprocessRequest(null, null, false, "selected", List.of(1L)));
        assertThat(n).isEqualTo(1);
        assertThat(store.get(1L).status()).isEqualTo(JournalModel.DRAFT);
        assertThat(store.get(1L).edits().sides()).isEmpty();
        assertThat(byId(store.get(1L), "i1").debit()).isEqualTo("156");
    }

    // ------------------------------------------------------------------ exchange rate, related invoices

    @Test
    void foreignCurrencyWithoutRateIsFlaggedAndLeftOutOfExport() {
        invoices.add(inv(1, "purchase", "C26TAA", "1", 1, List.of(line(1, 1, "License", "100", "10%")), "100", "10",
                "USD", null, null));
        invoices.add(purchase(2, 1));
        JournalView v = service.open(MST, OCT);
        VoucherView usd = v.vouchers().stream().filter(x -> x.invId() == 1).findFirst().orElseThrow();
        assertThat(usd.flags().noRate()).isTrue();
        assertThat(byId(store.get(1L), "i1").amount()).isEqualByComparingTo("0");

        JournalService.Export x = service.export(MST, new ExportRequest("2026-10-01", "2026-10-31", "general", List.of(1L, 2L)));
        assertThat(x.vouchers()).isEqualTo(1);

        VoucherView fixed = service.setRate(MST, 1, bd("25000"));
        assertThat(fixed.flags().noRate()).isFalse();
        assertThat(fixed.rateEdited()).isTrue();
        assertThat(byId(store.get(1L), "i1").amount()).isEqualByComparingTo("2500000");
    }

    @Test
    void adjustmentFollowsTheOriginalVoucherAndReplacementWarnsWhenOriginalWasExported() {
        invoices.add(purchase(1, 5));                                  // adjusted original, still posted
        invoices.add(inv(2, "purchase", "C26TAA", "2", 3, List.of(line(1, 1, "Điều chỉnh giảm", "-100", "10%")),
                "-100", "-10", "VND", null, new Related(2, "1", "C26TAA", "1")));
        when(repo.originalId(eq(MST), eq("mua"), eq("0101234567"), any(Related.class))).thenReturn(1L);
        service.open(MST, OCT);
        service.editSide(MST, 1, "i1", "debit", "153");

        service.reprocess(MST, new ReprocessRequest(null, null, false, "selected", List.of(2L)));
        Entry adj = byId(store.get(2L), "i1");
        assertThat(adj.fromOrig()).isTrue();
        assertThat(adj.debit()).isEqualTo("153");

        invoices.add(inv(3, "purchase", "C26TAA", "3", 2, List.of(line(1, 1, "Thay thế", "1000", "10%")),
                "1000", "100", "VND", null, new Related(1, "1", "C26TAA", "1")));
        service.export(MST, new ExportRequest("2026-10-01", "2026-10-31", "general", List.of(1L)));
        VoucherView rep = service.open(MST, OCT).vouchers().stream().filter(x -> x.invId() == 3).findFirst().orElseThrow();
        assertThat(rep.flags().origExported()).isTrue();
        assertThat(rep.related().kind()).isEqualTo("replace");
    }

    // ------------------------------------------------------------------ export

    @Test
    void listingDoesNotMarkExportedAndMisaSplitsByTemplate() throws Exception {
        invoices.add(purchase(1, 1));
        invoices.add(inv(2, "sales", "C26TBB", "2", 1, List.of(line(1, 1, "Phần mềm", "2000", "10%")), "2000", "200",
                "VND", null, null));
        service.open(MST, OCT);

        JournalService.Export listing = service.export(MST, new ExportRequest("2026-10-01", "2026-10-31", "listing", List.of(1L, 2L)));
        assertThat(listing.file().fileName()).isEqualTo("Bang_ke_dinh_khoan_" + MST + "_2026-10-01_2026-10-31.xlsx");
        verify(repo, never()).markExported(anyString(), anyString(), anyCollection(), anyString(), anyString());
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(listing.file().content()))) {
            Sheet s = wb.getSheetAt(0);
            String last = s.getRow(s.getLastRowNum()).getCell(10).getStringCellValue();
            assertThat(last).isEqualTo("Cân");
        }

        // purchase invoice with goods (156 → không qua kho? no: 15x → qua kho) and a service line → 2 files + sales
        JournalService.Export misa = service.export(MST, new ExportRequest("2026-10-01", "2026-10-31", "misa", List.of(1L, 2L)));
        assertThat(misa.file().fileName()).endsWith(".zip");
        Map<String, byte[]> files = unzip(misa.file().content());
        assertThat(files).containsOnlyKeys("MISA_1_Ban_hang.xlsx", "MISA_2_Mua_hang_qua_kho.xlsx",
                "MISA_4_Mua_dich_vu.xlsx", "DOC_TRUOC.txt");
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(files.get("MISA_2_Mua_hang_qua_kho.xlsx")))) {
            Sheet s = wb.getSheet("Type2");
            assertThat(s).isNotNull();
            int col = JournalWorkbookHead.index(s, "Số phiếu nhập (*)");
            assertThat(s.getRow(1).getCell(col).getStringCellValue()).isEqualTo("MV1C26TAA-1-NK");
            int vat = JournalWorkbookHead.index(s, "Tiền thuế GTGT quy đổi");
            assertThat(s.getRow(1).getCell(vat).getNumericCellValue()).isEqualTo(100d);
        }
        assertThat(store.get(1L).status()).isEqualTo(JournalModel.EXPORTED);
        assertThat(store.get(2L).status()).isEqualTo(JournalModel.EXPORTED);
    }

    @Test
    void misaLineVatSumsToTheVatLine() {
        Inv i = inv(1, "purchase", "C26TAA", "1", 1, List.of(line(1, 1, "A", "333", "10%"), line(2, 1, "B", "333", "10%"),
                line(3, 1, "C", "334", "10%")), "1000", "100", "VND", null, null);
        invoices.add(i);
        service.open(MST, OCT);
        var lines = JournalWorkbook.misaLines(new JournalWorkbook.Doc(i, store.get(1L), null));
        BigDecimal sum = lines.stream().map(JournalWorkbook.MisaLine::taxVnd).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(sum).isEqualByComparingTo("100");
    }

    // ------------------------------------------------------------------ rules, period

    @Test
    void newSpecificRuleGoesBeforeGeneralOnes() {
        rules.add(new Rule(1, "purchase", null, null, null, "contains", "service", null, "6427", null, null, true,
                "manual", 10, null));
        when(repo.saveRule(eq(OWNER), eq(MST), any(Rule.class), anyList(), anyInt(), anyString())).thenReturn(2L);
        service.saveRule(MST, new RuleRequest(null, "purchase", "0101234567", null, "internet", null, null, null,
                "6428", null, null, null, null));
        verify(repo).saveRule(eq(OWNER), eq(MST), any(Rule.class), eq(List.of(1L)), eq(0), eq(OWNER));

        assertThatThrownBy(() -> service.saveRule(MST, new RuleRequest(null, "purchase", null, null, "x", null, null,
                null, " ", null, null, null, null))).isInstanceOf(BusinessException.class);
    }

    @Test
    void periodMustBeValidAndAtMostAYear() {
        assertThatThrownBy(() -> service.open(MST, new PeriodRequest("2026-10-31", "2026-10-01", false)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.open(MST, new PeriodRequest("2024-01-01", "2026-01-01", false)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.open(MST, new PeriodRequest("x", "2026-01-01", false)))
                .isInstanceOf(BusinessException.class);
    }

    // ------------------------------------------------------------------ helpers

    private static Map<String, byte[]> unzip(byte[] zip) throws Exception {
        Map<String, byte[]> out = new HashMap<>();
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(zip))) {
            ZipEntry e;
            while ((e = z.getNextEntry()) != null) out.put(e.getName(), z.readAllBytes());
        }
        return out;
    }

    /** Header lookup in the first row of a MISA sheet. */
    static final class JournalWorkbookHead {
        static int index(Sheet s, String name) {
            var r = s.getRow(0);
            for (int i = 0; i < r.getLastCellNum(); i++) {
                if (r.getCell(i) != null && name.equals(r.getCell(i).getStringCellValue())) return i;
            }
            throw new AssertionError("no column " + name);
        }
    }
}
