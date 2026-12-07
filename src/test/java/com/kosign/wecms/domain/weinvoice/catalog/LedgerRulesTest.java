package com.kosign.wecms.domain.weinvoice.catalog;

import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.Account;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.Conv;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.FieldError;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.Group;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.Item;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.Unit;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** UI Spec v1.2 §3.16 / §3.17 validation rules (record weinvoice-ledger-catalog-v1-2-2026-12-02). */
class LedgerRulesTest {

    private static Account acc(String no, String parent, boolean active) {
        return new Account(no, "TK " + no, parent, "D", "", false, "", false, "", "", active, true);
    }

    private static final List<Account> CHART = List.of(
            acc("131", null, true), acc("1311", "131", true), acc("156", null, true), acc("642", null, true),
            acc("6427", "642", true), acc("6428", "642", false));

    @Test
    void standardChartHas233AccountsWithValidParentsAndAllDefaultAccountsAreLeaves() {
        List<Account> std = LedgerStandard.chart();
        assertThat(std).hasSize(233);
        for (Account a : std) {
            assertThat(a.no()).matches("[0-9]{3,10}");
            if (a.parent() != null) assertThat(a.no()).startsWith(a.parent());
        }
        LedgerStandard.DEFAULTS.toMap().values()
                .forEach(no -> assertThat(LedgerRules.postable(std, no)).as(no).isEqualTo("ok"));
        LedgerStandard.TYPE_DEFAULTS.values().forEach(list -> list.stream().filter(s -> !s.isEmpty())
                .forEach(no -> assertThat(LedgerRules.postable(std, no)).as(no).isEqualTo("ok")));
    }

    @Test
    void postableRejectsMissingInactiveAndParentAccounts() {
        assertThat(LedgerRules.postable(CHART, "6427")).isEqualTo("ok");
        assertThat(LedgerRules.postable(CHART, "999")).isEqualTo("missing");
        assertThat(LedgerRules.postable(CHART, "6428")).isEqualTo("inactive");
        assertThat(LedgerRules.postable(CHART, "642")).isEqualTo("parent");
    }

    @Test
    void accountValidationFollowsThePrototypeErrorKeys() {
        assertThat(LedgerRules.validateAccount(CHART, acc("", null, true), null)).isEqualTo("no_required");
        assertThat(LedgerRules.validateAccount(CHART, new Account("1312", " ", "131", "D", "", false, "", false, "", "", true, false), null))
                .isEqualTo("name_required");
        assertThat(LedgerRules.validateAccount(CHART, acc("13A", null, true), null)).isEqualTo("no_format");
        assertThat(LedgerRules.validateAccount(CHART, acc("1311", "131", true), null)).isEqualTo("duplicate");
        assertThat(LedgerRules.validateAccount(CHART, acc("1311", "131", true), "1311")).isNull();
        assertThat(LedgerRules.validateAccount(CHART, acc("1312", "133", true), null)).isEqualTo("parent_missing");
        assertThat(LedgerRules.validateAccount(CHART, acc("1561", "131", true), null)).isEqualTo("parent_prefix");
        assertThat(LedgerRules.validateAccount(CHART, acc("1312", "1312", true), null)).isEqualTo("parent_self");
        assertThat(LedgerRules.validateAccount(CHART, acc("1312", "131", true), null)).isNull();
        // renumbering an account that has children would orphan them
        assertThat(LedgerRules.validateAccount(CHART, acc("132", null, true), "131")).isEqualTo("has_children");
    }

    @Test
    void subtreeCollectsAllDescendants() {
        assertThat(LedgerRules.subtree(CHART, "642")).containsExactly("642", "6427", "6428");
    }

    @Test
    void groupRules() {
        List<Group> groups = LedgerStandard.GROUPS;
        assertThat(LedgerRules.validateGroup(groups, new Group("hh2", "x", "HH2", true, false, 0), null)).isEqualTo("cat.err.code_format");
        assertThat(LedgerRules.validateGroup(groups, new Group("HH", "x", "HX", true, false, 0), null)).isEqualTo("cat.err.code_dup");
        assertThat(LedgerRules.validateGroup(groups, new Group("HH2", "x", "hh", true, false, 0), null)).isEqualTo("cat.err.prefix_format");
        assertThat(LedgerRules.validateGroup(groups, new Group("HH2", "x", "HH", true, false, 0), null)).isEqualTo("cat.err.prefix_dup");
        assertThat(LedgerRules.validateGroup(groups, new Group("HH", "Hàng hoá", "HH", true, true, 0), "HH")).isNull();
        assertThat(LedgerRules.validateGroup(groups, new Group("HH2", "", "HH2", true, false, 0), null)).isEqualTo("cat.err.name_required");
    }

    @Test
    void unitNamesAndAliasesAreUniqueCaseInsensitive() {
        List<Unit> units = List.of(new Unit("1", "Cái", "", "Pcs; EA", true, 0), new Unit("2", "Kg", "", "KGM", true, 0));
        assertThat(LedgerRules.validateUnit(units, new Unit(null, "cái", "", "", true, 0))[0]).isEqualTo("cat.err.unit_dup");
        assertThat(LedgerRules.validateUnit(units, new Unit(null, "Hộp", "", "hộp", true, 0))).containsExactly("cat.err.alias_self", "hộp", null);
        assertThat(LedgerRules.validateUnit(units, new Unit(null, "Hộp", "", "Box; pcs", true, 0))).containsExactly("cat.err.alias_dup", "pcs", "Cái");
        assertThat(LedgerRules.validateUnit(units, new Unit("1", "Cái", "", "Pcs; EA; PC", true, 0))).isNull();
        assertThat(LedgerRules.validateUnit(units, new Unit(null, " ", "", "", true, 0))[0]).isEqualTo("cat.err.unit_required");
        assertThat(LedgerRules.findUnit(units, "ea").id()).isEqualTo("1");
        assertThat(LedgerRules.findUnit(units, "kgm").id()).isEqualTo("2");
    }

    /** F5: the standard "Cái" carries the alias "Chiếc" next to the unit "Chiếc" — saving "Cái" must still work. */
    @Test
    void unchangedAliasIsNotRecheckedSoTheStandardCaiCanBeSaved() {
        List<Unit> units = List.of(new Unit("1", "Cái", "", "Pcs; PC; EA; Chiếc", true, 0), new Unit("2", "Chiếc", "", "", true, 0));
        assertThat(LedgerRules.validateUnit(units, new Unit("1", "Cái", "Mô tả mới", "Pcs; PC; EA; Chiếc", true, 0))).isNull();
        assertThat(LedgerRules.validateUnit(units, new Unit("2", "Chiếc", "", "", true, 0))).isNull();
        // a NEW alias that clashes is still refused
        assertThat(LedgerRules.validateUnit(units, new Unit("2", "Chiếc", "", "pcs", true, 0)))
                .containsExactly("cat.err.alias_dup", "pcs", "Cái");
    }

    /** F5 reverse direction: a new / renamed unit must not be named like another unit's alias. */
    @Test
    void newOrRenamedUnitNameMustNotEqualAnotherUnitsAlias() {
        List<Unit> units = List.of(new Unit("1", "Cái", "", "Pcs; EA", true, 0), new Unit("2", "Hộp", "", "", true, 0));
        assertThat(LedgerRules.validateUnit(units, new Unit(null, "ea", "", "", true, 0)))
                .containsExactly("cat.err.alias_dup", "ea", "Cái");
        assertThat(LedgerRules.validateUnit(units, new Unit("2", "PCS", "", "", true, 0)))
                .containsExactly("cat.err.alias_dup", "PCS", "Cái");
    }

    @Test
    void natureCodeRecognisesOnlyTheFourCodes() {
        assertThat(LedgerRules.natureCode(" c ")).isEqualTo("C");
        assertThat(LedgerRules.natureCode(null)).isNull();
        assertThat(LedgerRules.natureCode("")).isNull();
        assertThat(LedgerRules.natureCode("Dư Nợ")).isNull();
    }

    @Test
    void nextCodeTakesTheLargestNumberOfThePrefix() {
        assertThat(LedgerRules.nextCode("HH", List.of())).isEqualTo("HH00001");
        assertThat(LedgerRules.nextCode("HH", List.of("HH00002", "hh00009", "HHX01", "DV00050"))).isEqualTo("HH00010");
    }

    private static Item item(String id, String code, String unitId, List<Conv> convs, String invAcc) {
        return new Item(id, code, "Bút bi", "goods", "HH", unitId, "10", "unknown", invAcc, "6321", "", "", "", "",
                List.of(), "", "", "", "", convs, true, null, null);
    }

    @Test
    void itemValidation() {
        List<Unit> units = List.of(new Unit("1", "Cái", "", "", true, 0), new Unit("2", "Hộp", "", "", true, 0));
        List<Account> chart = LedgerStandard.chart();
        List<Item> existing = List.of(item("7", "HH00001", "1", List.of(), "156"));

        assertThat(LedgerRules.validateItem(item(null, "HH00002", "1", List.of(), "156"), existing, LedgerStandard.GROUPS, units, chart)).isEmpty();
        assertThat(keys(LedgerRules.validateItem(item(null, "hh00001", "1", List.of(), "156"), existing, LedgerStandard.GROUPS, units, chart)))
                .containsExactly("code:cat.err.code_dup");
        assertThat(keys(LedgerRules.validateItem(item("7", "HH00001", "1", List.of(), "156"), existing, LedgerStandard.GROUPS, units, chart))).isEmpty();
        assertThat(keys(LedgerRules.validateItem(item(null, "HH 2", "1", List.of(), "15"), existing, LedgerStandard.GROUPS, units, chart)))
                .containsExactly("code:cat.err.item_code_format", "invAcc:jn.acc_missing");
        assertThat(keys(LedgerRules.validateItem(item(null, "HH00003", "1", List.of(), "642"), existing, LedgerStandard.GROUPS, units, chart)))
                .containsExactly("invAcc:jn.acc_parent");
        List<Conv> convs = List.of(new Conv("1", BigDecimal.ONE, "mul", ""), new Conv("2", BigDecimal.TEN, "mul", ""),
                new Conv("2", BigDecimal.ONE, "div", ""), new Conv("3", BigDecimal.ONE, "mul", ""));
        assertThat(keys(LedgerRules.validateItem(item(null, "HH00004", "1", convs, "156"), existing, LedgerStandard.GROUPS, units, chart)))
                .containsExactly("conv0:cat.err.conv_same", "conv2:cat.err.conv_dup", "conv3:cat.err.conv_unit");
        assertThat(keys(LedgerRules.validateItem(item(null, "HH00005", "", List.of(new Conv("2", BigDecimal.ONE, "mul", "")), "156"),
                existing, LedgerStandard.GROUPS, units, chart))).containsExactly("conv0:cat.err.conv_need_main");
        assertThat(keys(LedgerRules.validateItem(item(null, "HH00006", "1", List.of(new Conv("2", BigDecimal.ZERO, "mul", "")), "156"),
                existing, LedgerStandard.GROUPS, units, chart))).containsExactly("conv0:cat.err.conv_rate");
    }

    @Test
    void foldKeyDropsAccents() {
        assertThat(LedgerRules.foldKey("Công cụ  Dụng cụ Đ")).isEqualTo("cong cu dung cu d");
    }

    private static List<String> keys(List<FieldError> errs) {
        return errs.stream().map(e -> e.field() + ":" + e.key()).toList();
    }
}
