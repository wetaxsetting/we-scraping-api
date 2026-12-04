package com.kosign.wecms.domain.weinvoice.service;

import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.Account;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.AccountImportRequest;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.AccountSaveRequest;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.BulkPatch;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.ChartResponse;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.Group;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.GroupSaveRequest;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.ImportRow;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.ImportSummary;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.Item;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.PostingDefaults;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.Result;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.Unit;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.UnitSuggestion;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerRules;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerStandard;
import com.kosign.wecms.domain.weinvoice.common.CompanyAccessGuard;
import com.kosign.wecms.domain.weinvoice.repository.CompanyConnectionRepository.CompanyRow;
import com.kosign.wecms.domain.weinvoice.repository.ItemCatalogRepository;
import com.kosign.wecms.domain.weinvoice.repository.LedgerRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Services of the chart of accounts and the item catalogue (record weinvoice-ledger-catalog-v1-2-2026-12-02). */
class LedgerCatalogServiceTest {

    private static final String OWNER = "lamine@gmail.com";
    private static final String MST = "0318793907";

    private final LedgerRepository ledgerRepo = mock(LedgerRepository.class);
    private final ItemCatalogRepository itemRepo = mock(ItemCatalogRepository.class);
    private final CompanyAccessGuard guard = mock(CompanyAccessGuard.class);
    private LedgerService ledger;
    private ItemCatalogService catalog;

    @BeforeEach
    void setUp() {
        when(guard.ownerId()).thenReturn(OWNER);
        when(guard.userId()).thenReturn(OWNER);
        when(guard.requireCompany(anyString()))
                .thenReturn(new CompanyRow(OWNER, MST, null, null, MST, true, "CONNECTED", null, null, false, false, null, null));
        when(ledgerRepo.initialized(OWNER, MST, LedgerRepository.CTLG_ACCOUNTS)).thenReturn(true);
        when(ledgerRepo.initialized(OWNER, MST, LedgerRepository.CTLG_ITEMS)).thenReturn(true);
        when(ledgerRepo.accounts(OWNER, MST)).thenReturn(LedgerStandard.chart());
        when(ledgerRepo.defaults(OWNER, MST)).thenReturn(LedgerStandard.DEFAULTS.toMap());
        when(ledgerRepo.usage(OWNER, MST)).thenReturn(Map.of("6427", 2));
        when(itemRepo.groups(OWNER, MST)).thenReturn(LedgerStandard.GROUPS);
        when(itemRepo.units(OWNER, MST)).thenReturn(List.of(new Unit("1", "Cái", "", "Pcs; EA", true, 3), new Unit("2", "Hộp", "", "", true, 0)));
        when(itemRepo.items(OWNER, MST)).thenReturn(List.of());
        ledger = new LedgerService(ledgerRepo, guard);
        catalog = new ItemCatalogService(itemRepo, ledgerRepo, ledger, guard);
    }

    @Test
    void firstOpenCopiesTheStandardChartOnce() {
        when(ledgerRepo.initialized(OWNER, MST, LedgerRepository.CTLG_ACCOUNTS)).thenReturn(false);
        ledger.chart(MST);
        verify(ledgerRepo).seedChart(eq(OWNER), eq(MST), eq(LedgerStandard.chart()), eq(LedgerStandard.DEFAULTS.toMap()), eq(OWNER), eq(true));
    }

    @Test
    void untouchedStandardChartIsNotCustomized() {
        ChartResponse r = ledger.chart(MST);
        assertThat(r.customized()).isFalse();
        assertThat(r.accounts()).hasSize(233);
        assertThat(r.defaults().vatIn()).isEqualTo("1331");
        assertThat(r.usage()).singleElement().satisfies(u -> assertThat(u.count()).isEqualTo(2));

        List<Account> changed = new ArrayList<>(LedgerStandard.chart());
        changed.add(new Account("64271", "Phí ngân hàng", "6427", "D", "", false, "", false, "", "", true, false));
        when(ledgerRepo.accounts(OWNER, MST)).thenReturn(changed);
        assertThat(ledger.chart(MST).customized()).isTrue();
    }

    @Test
    void saveRejectsDuplicateAndStoresValidAccount() {
        Account dup = new Account("1311", "Phải thu", "131", "D", "", false, "", false, "", "", true, false);
        assertThat(ledger.save(MST, new AccountSaveRequest(dup, null)).error()).isEqualTo("duplicate");
        verify(ledgerRepo, never()).saveAccount(anyString(), anyString(), any(), any(), anyString());

        Account ok = new Account("13111", " KH A ", "1311", null, null, false, null, false, null, null, true, true);
        Result r = ledger.save(MST, new AccountSaveRequest(ok, ""));
        assertThat(r.ok()).isTrue();
        ArgumentCaptor<Account> saved = ArgumentCaptor.forClass(Account.class);
        verify(ledgerRepo).saveAccount(eq(OWNER), eq(MST), saved.capture(), isNull(), eq(OWNER));
        assertThat(saved.getValue().name()).isEqualTo("KH A");
        assertThat(saved.getValue().nature()).isEqualTo("D");
        assertThat(saved.getValue().std()).as("user-created").isFalse();
    }

    @Test
    void deleteIsRefusedForParentsAndAccountsInUse() {
        assertThat(ledger.delete(MST, "642").error()).isEqualTo("has_children");
        Result inUse = ledger.delete(MST, "6427");
        assertThat(inUse.error()).isEqualTo("in_use");
        assertThat(inUse.params()).containsEntry("u", "2");
        assertThat(ledger.delete(MST, "6428").ok()).isTrue();
        verify(ledgerRepo).deleteAccount(OWNER, MST, "6428");
    }

    @SuppressWarnings("unchecked")
    @Test
    void stoppingAParentStopsItsChildren() {
        ledger.setActive(MST, "642", false);
        ArgumentCaptor<List<String>> nos = ArgumentCaptor.forClass(List.class);
        verify(ledgerRepo).setActive(eq(OWNER), eq(MST), nos.capture(), eq(false), eq(OWNER));
        assertThat(nos.getValue()).contains("642", "6421", "6427", "6428").allMatch(n -> n.startsWith("642"));
    }

    @Test
    void importAddsNewSkipsExistingAndInfersParent() {
        ImportSummary s = ledger.importAccounts(MST, new AccountImportRequest(List.of(
                new ImportRow("13111", "KH A", "D", null, null, null, null, null),
                new ImportRow("1311", "Phải thu KH", "D", null, null, null, null, null),
                new ImportRow("9X", "Sai", "D", null, null, null, null, null)), "add"));
        assertThat(s.added()).isEqualTo(1);
        assertThat(s.skipped()).isEqualTo(1);
        assertThat(s.errors()).singleElement().satisfies(e -> assertThat(e.err()).isEqualTo("no_format"));
        verify(ledgerRepo).upsertAccounts(eq(OWNER), eq(MST),
                eq(List.of(new Account("13111", "KH A", "1311", "D", "", false, "", false, "", "", true, false))), eq(OWNER));
    }

    /** F1: "update" without a (valid) Tính chất keeps the stored nature; a new account takes its parent's. */
    @SuppressWarnings("unchecked")
    @Test
    void importUpdateWithoutNatureKeepsStoredNatureAndNewAccountTakesParents() {
        // 3341 (salaries payable) is "C" in the standard chart; 1121 is "D"
        assertThat(LedgerRules.find(LedgerStandard.chart(), "3341").nature()).isEqualTo("C");
        assertThat(LedgerRules.find(LedgerStandard.chart(), "1121").nature()).isEqualTo("D");
        ImportSummary s = ledger.importAccounts(MST, new AccountImportRequest(List.of(
                new ImportRow("3341", "Phải trả CNV", null, null, null, null, null, null),
                new ImportRow("1121", "Tiền VND", "Dư Có", null, null, null, null, null),
                new ImportRow("33411", "Lương", null, null, null, null, null, null),
                new ImportRow("33412", "Thưởng", "b", null, null, null, null, null)), "update"));
        assertThat(s.updated()).isEqualTo(2);
        assertThat(s.added()).isEqualTo(2);
        ArgumentCaptor<List<Account>> written = ArgumentCaptor.forClass(List.class);
        verify(ledgerRepo).upsertAccounts(eq(OWNER), eq(MST), written.capture(), eq(OWNER));
        Map<String, String> nature = new java.util.HashMap<>();
        written.getValue().forEach(a -> nature.put(a.no(), a.nature()));
        assertThat(nature).containsEntry("3341", "C").containsEntry("1121", "D")
                .containsEntry("33411", "C").containsEntry("33412", "B");
        Account a3341 = written.getValue().stream().filter(a -> a.no().equals("3341")).findFirst().orElseThrow();
        assertThat(a3341.parent()).isEqualTo("334");
    }

    @Test
    void importUpdateWithoutNameKeepsStoredName() {
        ledger.importAccounts(MST, new AccountImportRequest(List.of(new ImportRow("1311", " ", null, null, null, null, null, null)), "update"));
        verify(ledgerRepo).upsertAccounts(eq(OWNER), eq(MST),
                org.mockito.ArgumentMatchers.argThat(l -> l.size() == 1
                        && l.get(0).name().equals(LedgerRules.find(LedgerStandard.chart(), "1311").name())), eq(OWNER));
    }

    /** F6: restoring the standard chart is refused while items / rules / vouchers use an account it would delete. */
    @Test
    void resetIsRefusedWhileRemovedAccountsAreStillReferenced() {
        List<Account> changed = new ArrayList<>(LedgerStandard.chart());
        changed.add(new Account("64271", "Phí ngân hàng", "6427", "D", "", false, "", false, "", "", true, false));
        when(ledgerRepo.accounts(OWNER, MST)).thenReturn(changed);
        when(ledgerRepo.referencesOutsideDefaults(OWNER, MST)).thenReturn(Map.of("64271", 3, "6427", 5, "99999", 1));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> ledger.reset(MST))
                .isInstanceOf(com.kosign.wecms.common.exception.BusinessException.class)
                .satisfies(e -> {
                    var be = (com.kosign.wecms.common.exception.BusinessException) e;
                    assertThat(be.getCode()).isEqualTo("WBE3048");
                    assertThat(be.getArgs()).containsExactly("64271 (3)");
                });
        verify(ledgerRepo, never()).seedChart(anyString(), anyString(), anyList(), anyMap(), anyString(), eq(false));

        when(ledgerRepo.referencesOutsideDefaults(OWNER, MST)).thenReturn(Map.of("6427", 5));
        ledger.reset(MST);
        verify(ledgerRepo).seedChart(eq(OWNER), eq(MST), eq(LedgerStandard.chart()), eq(LedgerStandard.DEFAULTS.toMap()), eq(OWNER), eq(false));
    }

    @Test
    void postingDefaultsMustBeActiveLeafAccounts() {
        PostingDefaults bad = new PostingDefaults("642", "156", "1331", "3311", "1311", "5111", "5113", "5211", "33311", "3388");
        Result r = ledger.saveDefaults(MST, bad);
        assertThat(r.error()).isEqualTo("parent");
        assertThat(r.params()).containsEntry("key", "service");
        verify(ledgerRepo, never()).saveDefaults(anyString(), anyString(), anyMap(), anyString());
        assertThat(ledger.resetDefaults(MST).ok()).isTrue();
        verify(ledgerRepo).saveDefaults(OWNER, MST, LedgerStandard.DEFAULTS.toMap(), OWNER);
    }

    @Test
    void groupInUseCannotBeDeleted() {
        when(itemRepo.groups(OWNER, MST)).thenReturn(List.of(new Group("HH", "Hàng hoá", "HH", true, true, 4)));
        Result r = catalog.deleteGroup(MST, "HH");
        assertThat(r.error()).isEqualTo("cat.err.group_used");
        assertThat(r.params()).containsEntry("n", "4");
        verify(itemRepo, never()).deleteGroup(anyString(), anyString(), anyString());
    }

    @Test
    void renamingAGroupPassesTheOriginalCode() {
        Result r = catalog.saveGroup(MST, new GroupSaveRequest(new Group("HHX", "Hàng hoá", "HH", true, true, 0), "HH"));
        assertThat(r.ok()).isTrue();
        verify(itemRepo).saveGroup(OWNER, MST, new Group("HHX", "Hàng hoá", "HH", true, false, 0), "HH", OWNER);
    }

    @Test
    void unitInUseCannotBeDeletedAndAliasClashIsReported() {
        assertThat(catalog.deleteUnit(MST, "1").error()).isEqualTo("cat.err.unit_used");
        Result clash = catalog.saveUnit(MST, new Unit("", "Chiếc", "", "ea", true, 0));
        assertThat(clash.error()).isEqualTo("cat.err.alias_dup");
        assertThat(clash.params()).containsEntry("a", "ea").containsEntry("u", "Cái");
    }

    @Test
    void unitSuggestionsSkipKnownNamesAndAliases() {
        when(itemRepo.invoiceUnits(MST)).thenReturn(List.of(new UnitSuggestion("PCS", 40), new UnitSuggestion("Bịch", 12),
                new UnitSuggestion("bịch", 3), new UnitSuggestion("cái", 9)));
        assertThat(catalog.unitSuggestions(MST)).containsExactly(new UnitSuggestion("Bịch", 15));
    }

    private static Item item(String id, String code) {
        return new Item(id, code, "Bút bi", "goods", "HH", "1", "10", "unknown", "156", "6321", "5111", "5211", "5213", "5212",
                List.of(), "", "", "", "", List.of(), true, null, null);
    }

    @Test
    void saveItemReturnsFieldErrorsOrTheNewId() {
        Result bad = catalog.saveItem(MST, item(null, ""));
        assertThat(bad.ok()).isFalse();
        assertThat(bad.errors()).extracting(e -> e.field() + ":" + e.key()).containsExactly("code:cat.err.code_required");

        when(itemRepo.saveItem(eq(OWNER), eq(MST), any(), isNull(), eq("created"), eq(OWNER))).thenReturn(42L);
        Result ok = catalog.saveItem(MST, item(null, "HH00001"));
        assertThat(ok.id()).isEqualTo("42");
    }

    @Test
    void batchImportMatchesExistingCodesAndReportsBadRows() {
        when(itemRepo.items(OWNER, MST)).thenReturn(List.of(item("7", "HH00001")));
        when(itemRepo.saveItem(anyString(), anyString(), any(), any(), anyString(), anyString())).thenReturn(7L, 8L);
        var r = catalog.saveItems(MST, List.of(
                new Item(null, "hh00001", "Bút bi xanh", "goods", "HH", "1", "10", "unknown", "156", "6321", "5111", "5211", "5213", "5212",
                        List.of(), "", "", "", "", List.of(), true, null, null),
                item(null, "HH00002"),
                item(null, "HH 3")));
        assertThat(r.saved()).isEqualTo(2);
        verify(itemRepo).saveItem(eq(OWNER), eq(MST), any(), eq(7L), eq("import: changed: code, name"), eq(OWNER));
        assertThat(r.rows().get(2).errors()).extracting(e -> e.key()).containsExactly("cat.err.item_code_format");
    }

    @Test
    void bulkEditKeepsUntouchedFieldsAndSavesNothingWhenOneItemFails() {
        when(itemRepo.items(OWNER, MST)).thenReturn(List.of(item("7", "HH00001"), item("8", "HH00002")));
        Result bad = catalog.bulkUpdate(MST, List.of("7", "8"), new BulkPatch("NOPE", null, null, null, null, null, null, null, null, null));
        assertThat(bad.errors()).extracting(e -> e.key()).containsExactly("cat.err.group_required");
        verify(itemRepo, never()).saveItem(anyString(), anyString(), any(), any(), anyString(), anyString());

        Result ok = catalog.bulkUpdate(MST, List.of("7"), new BulkPatch(null, null, "8", null, null, null, null, null, null, null));
        assertThat(ok.ok()).isTrue();
        ArgumentCaptor<Item> saved = ArgumentCaptor.forClass(Item.class);
        verify(itemRepo).saveItem(eq(OWNER), eq(MST), saved.capture(), eq(7L), eq("bulk: changed: vatRate"), eq(OWNER));
        assertThat(saved.getValue().vatRate()).isEqualTo("8");
        assertThat(saved.getValue().group()).isEqualTo("HH");
    }

    @Test
    void itemCatalogueIsSeededOnFirstOpen() {
        when(ledgerRepo.initialized(OWNER, MST, LedgerRepository.CTLG_ITEMS)).thenReturn(false);
        catalog.catalog(MST);
        verify(itemRepo).seed(OWNER, MST, OWNER);
        verify(itemRepo, never()).setItemsActive(anyString(), anyString(), anyList(), anyBoolean(), anyString());
    }
}
