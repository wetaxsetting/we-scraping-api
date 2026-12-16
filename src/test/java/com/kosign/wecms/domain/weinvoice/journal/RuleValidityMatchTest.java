package com.kosign.wecms.domain.weinvoice.journal;

import com.kosign.wecms.domain.weinvoice.journal.JournalModel.Inv;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.Rule;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** UI Spec v1.4 §3.25: a rule only posts invoices issued inside its validity period. */
class RuleValidityMatchTest {

    @Test
    void firstMatchSkipsRulesNotValidOnTheIssueDate() {
        // invoice issued 2026-10-01, no lines → only rules without keyword / kind / rate apply
        Inv inv = JournalEngineTest.inv("purchase", List.of(), "100", "10", null, null, "VND", null, null);
        Rule novFirst = JournalEngineTest.rule(1, "purchase", null, null, null, null, null, "6428", null, null)
                .withValidity("2026-11-01", null);
        Rule always = JournalEngineTest.rule(2, "purchase", null, null, null, null, null, "6427", null, null);
        assertThat(JournalEngine.firstMatch(List.of(novFirst, always), inv, null, null).id()).isEqualTo(2);
        Rule octOnly = novFirst.withValidity("2026-10-01", "2026-10-31");
        assertThat(JournalEngine.firstMatch(List.of(octOnly, always), inv, null, null).id()).isEqualTo(1);
    }
}
