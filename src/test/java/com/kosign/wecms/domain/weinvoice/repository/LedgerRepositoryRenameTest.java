package com.kosign.wecms.domain.weinvoice.repository;

import com.kosign.wecms.domain.weinvoice.catalog.LedgerModel.Account;
import com.kosign.wecms.domain.weinvoice.config.WeInvoiceDb;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Query contract of renaming an account number (no database): every reference follows — posting defaults, item
 * accounts, journal rules and the lines of vouchers that are not exported yet; the journal part is skipped when V6
 * is not installed.
 */
class LedgerRepositoryRenameTest {

    private final WeInvoiceDb db = mock(WeInvoiceDb.class);
    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final TransactionTemplate tx = mock(TransactionTemplate.class);
    private final ArgumentCaptor<String> updates = ArgumentCaptor.forClass(String.class);
    private LedgerRepository repo;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        when(db.jdbc()).thenReturn(jdbc);
        when(db.sql(anyString())).thenAnswer(inv -> inv.getArgument(0));
        when(db.tx()).thenReturn(tx);
        doAnswer(inv -> {
            ((Consumer<TransactionStatus>) inv.getArgument(0)).accept(null);
            return null;
        }).when(tx).executeWithoutResult(any());
        when(jdbc.update(updates.capture(), any(SqlParameterSource.class))).thenReturn(1);
        repo = new LedgerRepository(db);
    }

    private static Account acc(String no) {
        return new Account(no, "Phí ngân hàng", "642", "D", "", false, "", false, "", "", true, false);
    }

    @Test
    void renameMovesJournalRulesAndUnexportedVoucherLines() {
        when(jdbc.queryForObject(eq("SELECT to_regclass(:t) IS NOT NULL"), any(SqlParameterSource.class), eq(Boolean.class)))
                .thenReturn(true);
        repo.saveAccount("o", "0318793907", acc("64288"), "6428", "u");
        List<String> sql = updates.getAllValues();
        assertThat(sql).anyMatch(s -> s.contains("UPDATE {app}.winv_acnt_dflt SET acnt_cd = :new"));
        assertThat(sql).anyMatch(s -> s.contains("UPDATE {app}.winv_item SET rtn_acnt_cd = :new"));
        for (String col : List.of("main_acnt_cd", "cntr_acnt_cd", "vat_acnt_cd")) {
            assertThat(sql).anyMatch(s -> s.startsWith("UPDATE {app}.winv_jrnl_rule SET " + col + " = :new")
                    && s.contains("AND " + col + " = :old"));
        }
        String vchr = sql.stream().filter(s -> s.contains("winv_jrnl_vchr")).findFirst().orElseThrow();
        assertThat(vchr).contains("v.stat_cd <> 'EXPORTED'", "t.e->>'debit' = :old", "t.e->>'credit' = :old",
                "jsonb_build_object('debit', CAST(:new AS text))", "ORDER BY t.ord", "WITH ORDINALITY");
    }

    @Test
    void renameSkipsJournalTablesWhenV6IsNotInstalled() {
        when(jdbc.queryForObject(eq("SELECT to_regclass(:t) IS NOT NULL"), any(SqlParameterSource.class), eq(Boolean.class)))
                .thenReturn(false);
        repo.saveAccount("o", "0318793907", acc("64288"), "6428", "u");
        assertThat(updates.getAllValues()).noneMatch(s -> s.contains("winv_jrnl_"));
        assertThat(updates.getAllValues()).anyMatch(s -> s.contains("UPDATE {app}.winv_item SET inv_acnt_cd = :new"));
    }

    @Test
    void savingWithoutRenameTouchesNoReference() {
        repo.saveAccount("o", "0318793907", acc("6428"), "6428", "u");
        assertThat(updates.getAllValues()).isEmpty();
    }
}
