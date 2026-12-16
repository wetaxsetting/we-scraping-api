package com.kosign.wecms.domain.weinvoice.service;

import com.kosign.wecms.common.exception.BusinessException;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.DefaultVersion;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.DefaultVersionRequest;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.DefaultVersionsResponse;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.PostingDefaults;
import com.kosign.wecms.domain.weinvoice.catalog.LedgerStandard;
import com.kosign.wecms.domain.weinvoice.common.CompanyAccessGuard;
import com.kosign.wecms.domain.weinvoice.journal.JournalApi.RuleRequest;
import com.kosign.wecms.domain.weinvoice.journal.JournalApi.RuleView;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.Rule;
import com.kosign.wecms.domain.weinvoice.repository.CompanyConnectionRepository.CompanyRow;
import com.kosign.wecms.domain.weinvoice.repository.JournalRepository;
import com.kosign.wecms.domain.weinvoice.repository.LedgerRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * UI Spec v1.4 §3.25 — rule validity, "apply from" split, posting-default versions
 * (record weinvoice-posting-rule-validity-2026-12-16).
 */
class PostingRuleValidityTest {

    private static final String OWNER = "lamine@gmail.com";
    private static final String MST = "0318793907";

    private final JournalRepository repo = mock(JournalRepository.class);
    private final LedgerRepository ledgerRepo = mock(LedgerRepository.class);
    private final CompanyAccessGuard guard = mock(CompanyAccessGuard.class);
    private final List<Rule> rules = new ArrayList<>();
    private JournalService journal;
    private LedgerService ledger;

    @BeforeEach
    void setUp() {
        when(guard.ownerId()).thenReturn(OWNER);
        when(guard.userId()).thenReturn(OWNER);
        when(guard.requireCompany(anyString()))
                .thenReturn(new CompanyRow(OWNER, MST, null, null, "Công ty", true, "CONNECTED", null, null, false, false, null, null));
        when(ledgerRepo.initialized(OWNER, MST, LedgerRepository.CTLG_ACCOUNTS)).thenReturn(true);
        when(ledgerRepo.accounts(OWNER, MST)).thenReturn(LedgerStandard.chart());
        when(ledgerRepo.defaults(OWNER, MST)).thenReturn(LedgerStandard.DEFAULTS.toMap());
        when(repo.rules(OWNER, MST)).thenReturn(rules);
        when(repo.usedRuleIds(OWNER, MST)).thenReturn(Set.of(5L));
        ledger = new LedgerService(ledgerRepo, guard);
        journal = new JournalService(repo, ledgerRepo, ledger, guard);
    }

    private static Rule rule(long id, String from, String to) {
        return new Rule(id, "purchase", null, null, "internet", "contains", null, null, "6427", "3311", null, true,
                "manual", 10, null, from, to);
    }

    private static RuleRequest edit(long id, String main, String from, String to, String applyFrom) {
        return new RuleRequest(id, "purchase", null, null, "internet", "contains", null, null, main, "3311", null, true,
                "manual", from, to, applyFrom);
    }

    // ------------------------------------------------------------------ rules

    @Test
    void ruleIsValidOnlyInsideItsPeriod_blankMeansAllTime() {
        Rule r = rule(1, "2026-11-01", "2026-11-30");
        assertThat(r.validOn("2026-10-31")).isFalse();
        assertThat(r.validOn("2026-11-01")).isTrue();
        assertThat(r.validOn("2026-11-30")).isTrue();
        assertThat(r.validOn("2026-12-01")).isFalse();
        assertThat(rule(1, null, null).validOn("2001-01-01")).isTrue();
        assertThat(rule(1, "2026-11-01", null).validOn("2030-01-01")).isTrue();
    }

    @Test
    void rulesCarryValidityAndUsedFlag() {
        rules.add(rule(5, "2026-01-01", null));
        rules.add(rule(6, null, null));
        List<RuleView> v = journal.rules(MST);
        assertThat(v).extracting(RuleView::validFrom).containsExactly("2026-01-01", null);
        assertThat(v).extracting(RuleView::used).containsExactly(true, false);
    }

    @Test
    void applyFromEndsTheOldRuleTheDayBeforeAndAddsTheEditUnderIt() {
        rules.add(rule(5, "2026-01-01", null));
        rules.add(rule(6, null, null));
        journal.saveRule(MST, edit(5, "6428", null, null, "2026-11-01"));
        ArgumentCaptor<Rule> ended = ArgumentCaptor.forClass(Rule.class);
        ArgumentCaptor<Rule> started = ArgumentCaptor.forClass(Rule.class);
        verify(repo).splitRule(eq(OWNER), eq(MST), ended.capture(), started.capture(), eq(List.of(5L, 6L)), eq(OWNER));
        assertThat(ended.getValue().id()).isEqualTo(5);
        assertThat(ended.getValue().main()).as("old content kept").isEqualTo("6427");
        assertThat(ended.getValue().validFrom()).isEqualTo("2026-01-01");
        assertThat(ended.getValue().validTo()).isEqualTo("2026-10-31");
        assertThat(started.getValue().id()).as("new rule").isZero();
        assertThat(started.getValue().main()).isEqualTo("6428");
        assertThat(started.getValue().validFrom()).isEqualTo("2026-11-01");
        assertThat(started.getValue().validTo()).isNull();
    }

    @Test
    void editForAllTimeUpdatesInPlace() {
        rules.add(rule(5, null, null));
        journal.saveRule(MST, edit(5, "6428", "2026-01-01", "2026-12-31", null));
        ArgumentCaptor<Rule> saved = ArgumentCaptor.forClass(Rule.class);
        verify(repo).saveRule(eq(OWNER), eq(MST), saved.capture(), anyList(), eq(-1), eq(OWNER));
        assertThat(saved.getValue().validFrom()).isEqualTo("2026-01-01");
        assertThat(saved.getValue().validTo()).isEqualTo("2026-12-31");
        verify(repo, never()).splitRule(anyString(), anyString(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), anyList(), anyString());
    }

    @Test
    void datesAreChecked() {
        rules.add(rule(5, "2026-06-01", "2026-12-31"));
        assertThatThrownBy(() -> journal.saveRule(MST, edit(0, "6428", "2026-12-01", "2026-11-01", null)))
                .isInstanceOf(BusinessException.class).hasFieldOrPropertyWithValue("code", "WBE3050");
        // apply-from not after the rule start / outside its period
        assertThatThrownBy(() -> journal.saveRule(MST, edit(5, "6428", null, null, "2026-06-01")))
                .isInstanceOf(BusinessException.class).hasFieldOrPropertyWithValue("code", "WBE3051");
        assertThatThrownBy(() -> journal.saveRule(MST, edit(5, "6428", null, null, "2027-01-01")))
                .isInstanceOf(BusinessException.class).hasFieldOrPropertyWithValue("code", "WBE3051");
    }

    // ------------------------------------------------------------------ posting-default versions

    private static PostingDefaults withService(String acc) {
        var m = LedgerStandard.DEFAULTS.toMap();
        m.put("service", acc);
        return PostingDefaults.fromMap(m);
    }

    @Test
    void defaultsApplyFromSplitsTheSelectedVersion() {
        when(ledgerRepo.defaultVersions(OWNER, MST))
                .thenReturn(List.of(new DefaultVersion(null, null, LedgerStandard.DEFAULTS)));
        DefaultVersionsResponse r = ledger.saveDefaultVersion(MST,
                new DefaultVersionRequest(null, "2026-11-01", withService("6428")));
        assertThat(r.result().ok()).isTrue();
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<DefaultVersion>> saved = ArgumentCaptor.forClass(List.class);
        verify(ledgerRepo).saveDefaultVersions(eq(OWNER), eq(MST), saved.capture(), eq(OWNER));
        assertThat(saved.getValue()).containsExactly(
                new DefaultVersion(null, "2026-10-31", LedgerStandard.DEFAULTS),
                new DefaultVersion("2026-11-01", null, withService("6428")));
    }

    @Test
    void defaultsEditInPlaceAndRefuseAnApplyDateOutsideTheVersion() {
        when(ledgerRepo.defaultVersions(OWNER, MST)).thenReturn(List.of(
                new DefaultVersion(null, "2026-10-31", LedgerStandard.DEFAULTS),
                new DefaultVersion("2026-11-01", null, withService("6428"))));
        ledger.saveDefaultVersion(MST, new DefaultVersionRequest("2026-11-01", null, withService("6421")));
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<DefaultVersion>> saved = ArgumentCaptor.forClass(List.class);
        verify(ledgerRepo).saveDefaultVersions(eq(OWNER), eq(MST), saved.capture(), eq(OWNER));
        assertThat(saved.getValue().get(1)).isEqualTo(new DefaultVersion("2026-11-01", null, withService("6421")));
        assertThat(saved.getValue().get(0).defaults()).isEqualTo(LedgerStandard.DEFAULTS);

        DefaultVersionsResponse bad = ledger.saveDefaultVersion(MST,
                new DefaultVersionRequest(null, "2026-11-15", withService("6421")));
        assertThat(bad.result().ok()).isFalse();
        assertThat(bad.result().error()).isEqualTo("apply_from");
    }

    @Test
    void journalUsesTheDefaultVersionValidOnTheIssueDate() {
        var ctx = new JournalService.Ctx(OWNER, MST, "C", OWNER, List.of(), LedgerStandard.DEFAULTS, List.of(),
                List.of(new DefaultVersion(null, "2026-10-31", LedgerStandard.DEFAULTS),
                        new DefaultVersion("2026-11-01", null, withService("6428"))));
        assertThat(ctx.defaultsAt("2026-10-15").service()).isEqualTo(LedgerStandard.DEFAULTS.service());
        assertThat(ctx.defaultsAt("2026-11-01").service()).isEqualTo("6428");
    }
}
