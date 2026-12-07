package com.kosign.wecms.domain.weinvoice.repository;

import com.kosign.wecms.domain.weinvoice.config.WeInvoiceDb;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Query contract (no database): the GDT copy of the invoice PDF comes from the ZIP-based print
 * ({@code invoice_xml.gdt_pdf_path}) when there is one, otherwise from the engine's print of the GDT
 * "view invoice" JSON for invoices GDT has no XML for ({@code invoices.gdt_pdf_path}, engine 2026-12-03).
 */
class GdtCopyPathQueryContractTest {

    private static final String COALESCED = "COALESCE(x.gdt_pdf_path, i.gdt_pdf_path) AS gdt_pdf_path";

    private final WeInvoiceDb db = mock(WeInvoiceDb.class);
    private final NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
    private final List<String> sql = new ArrayList<>();

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        when(db.jdbc()).thenReturn(jdbc);
        when(db.sql(anyString())).thenAnswer(inv -> {
            sql.add(inv.getArgument(0));
            return inv.getArgument(0);
        });
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class))).thenReturn(List.of());
    }

    @Test
    void invoiceDetailFallsBackToTheInvoiceLevelGdtCopy() {
        new InvoiceDetailRepository(db).find("owner", 1L);
        assertThat(sql.get(0)).contains(COALESCED)
                .contains("FROM {eng}.invoices i")
                .contains("LEFT JOIN {eng}.invoice_xml x ON x.invoice_id = i.id");
    }

    @Test
    void pdfPackFallsBackToTheInvoiceLevelGdtCopy() {
        new PackRepository(db).packRows("owner", "0100686209", List.of(1L));
        assertThat(sql).anySatisfy(s -> assertThat(s).contains(COALESCED)
                .contains("FROM {eng}.invoices i")
                .contains("LEFT JOIN {eng}.invoice_xml x ON x.invoice_id = i.id"));
    }
}
