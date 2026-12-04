package com.kosign.wecms.domain.weinvoice.repository;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.kosign.wecms.domain.weinvoice.common.WeInvoiceJson;
import com.kosign.wecms.domain.weinvoice.config.WeInvoiceDb;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.Inv;
import com.kosign.wecms.domain.weinvoice.journal.JournalModel.Related;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

import java.sql.ResultSet;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Loading the invoices of a journal period (no database): an ordinary invoice — not a replacement / adjustment, no
 * {@code tinh_chat} in its XML — must load without a related invoice. Regression for SIT WBE9999 on
 * {@code POST /journal/open} (NPE from unboxing at {@code JournalRepository.head}); record
 * docs/bugs/weinvoice-auto-journal-open-npe-fix-2026-12-02.md.
 */
class JournalRepositoryInvoiceLoadTest {

    private static Map<String, Object> row(long id, int tthai, String rel, String rawSym, String rawNo) {
        Map<String, Object> r = new HashMap<>();
        r.put("id", id);
        r.put("tthai", tthai);
        r.put("direction", "mua");
        r.put("dt", "2026-11-05");
        r.put("tpl", "1");
        r.put("khhdon", "C26TAA");
        r.put("no", String.valueOf(id));
        r.put("ptnr_mst", "0101243150");
        r.put("ptnr_nm", "Công ty A");
        r.put("ccy", "VND");
        r.put("rel", rel);
        r.put("raw_sym", rawSym);
        r.put("raw_no", rawNo);
        return r;
    }

    private static ResultSet rs(Map<String, Object> r) throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getLong(anyString())).thenAnswer(i -> ((Number) r.getOrDefault(i.getArgument(0), 0L)).longValue());
        when(rs.getInt(anyString())).thenAnswer(i -> ((Number) r.getOrDefault(i.getArgument(0), 0)).intValue());
        when(rs.getString(anyString())).thenAnswer(i -> (String) r.get(i.<String>getArgument(0)));
        return rs;
    }

    private static List<Inv> load(List<Map<String, Object>> rows) {
        WeInvoiceDb db = mock(WeInvoiceDb.class);
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(db.jdbc()).thenReturn(jdbc);
        when(db.sql(anyString())).thenAnswer(i -> i.getArgument(0));
        doAnswer(i -> {
            String sql = i.getArgument(0);
            if (!sql.contains("invoice_details")) {
                RowCallbackHandler h = i.getArgument(2);
                for (Map<String, Object> r : rows) h.processRow(rs(r));
            }
            return null;
        }).when(jdbc).query(anyString(), any(SqlParameterSource.class), any(RowCallbackHandler.class));
        ObjectMapper mapper = new ObjectMapper();
        return new JournalRepository(db, new WeInvoiceJson(mapper), mapper)
                .invoices("1201496252", LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30));
    }

    @Test
    void ordinaryInvoiceWithoutTinhChatLoadsWithNoRelatedInvoice() {
        List<Inv> out = load(List.of(row(1, 1, null, null, null)));

        assertThat(out).hasSize(1);
        assertThat(out.get(0).related()).isNull();
    }

    @Test
    void replacementAndAdjustmentWithoutTinhChatTakeTheirKindFromTheStatus() {
        List<Inv> out = load(List.of(
                row(2, 2, null, "1C26TBB", "007"),
                row(3, 3, "{\"ky_hieu\":\"C26TCC\",\"ky_hieu_mau\":\"1\",\"so_hd\":\"12\"}", null, null),
                row(4, 1, null, null, null)));

        assertThat(out).extracting(Inv::related).containsExactly(
                new Related(1, "1", "C26TBB", "7"),
                new Related(2, "1", "C26TCC", "12"),
                null);
    }
}
