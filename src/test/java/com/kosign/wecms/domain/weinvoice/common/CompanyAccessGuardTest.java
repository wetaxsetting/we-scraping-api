package com.kosign.wecms.domain.weinvoice.common;

import com.kosign.wecms.common.enums.LangCd;
import com.kosign.wecms.common.exception.BusinessException;
import com.kosign.wecms.common.tenant.TenantContext;
import com.kosign.wecms.domain.weinvoice.config.WeInvoiceDb;
import com.kosign.wecms.domain.weinvoice.repository.CompanyConnectionRepository;
import com.kosign.wecms.domain.weinvoice.repository.CompanyConnectionRepository.CompanyRow;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.security.access.AccessDeniedException;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Ownership scope: the working MST must be an active connection of the signed-in USER, not of the
 * WeCMS tenant (UI Spec 02: one account manages several MSTs, possibly of several companies).
 */
class CompanyAccessGuardTest {

    private static final String BIZ = "VN_VNM0004_000001";
    private static final String USER = "the.lai@webcashglobal.com";
    private static final String COLLEAGUE = "colleague@webcashglobal.com";

    private final CompanyConnectionRepository companies = mock(CompanyConnectionRepository.class);
    private final WeInvoiceDb db = mock(WeInvoiceDb.class);
    private final CompanyAccessGuard guard = new CompanyAccessGuard(db, companies);

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    private static CompanyRow row(String owner, String mst, boolean deleted) {
        return row(owner, mst, deleted, "CONNECTED");
    }

    private static CompanyRow row(String owner, String mst, boolean deleted, String status) {
        return new CompanyRow(owner, mst, "Webcash", null, mst, !"NEED_PASSWORD".equals(status), status, null, null,
                false, deleted, null, null);
    }

    @Test
    void malformedTaxIdIsWbe3001WithoutTouchingTheDb() {
        TenantContext.set(USER, BIZ, LangCd.VI);
        assertThatThrownBy(() -> guard.requireCompany("12345"))
                .isInstanceOf(BusinessException.class).hasMessage("WBE3001");
        verifyNoInteractions(companies);
    }

    @Test
    void foreignOrDeletedTaxIdIsWbe3002() {
        TenantContext.set(USER, BIZ, LangCd.VI);
        when(companies.find(USER, "0101243150")).thenReturn(Optional.empty());
        when(companies.find(USER, "1201496252")).thenReturn(Optional.of(row(USER, "1201496252", true)));
        assertThatThrownBy(() -> guard.requireCompany("0101243150")).hasMessage("WBE3002");
        assertThatThrownBy(() -> guard.requireCompany("1201496252")).hasMessage("WBE3002");
    }

    @Test
    void activeConnectionIsReturned() {
        TenantContext.set(USER, BIZ, LangCd.VI);
        when(companies.find(USER, "1201496252")).thenReturn(Optional.of(row(USER, "1201496252", false)));
        assertThat(guard.requireCompany(" 1201496252 ").mst()).isEqualTo("1201496252");
    }

    @Test
    void branchTaxIdFormatIsAccepted() {
        TenantContext.set(USER, BIZ, LangCd.VI);
        when(companies.find(USER, "0106026495-001")).thenReturn(Optional.of(row(USER, "0106026495-001", false)));
        assertThat(guard.requireCompany("0106026495-001").mst()).isEqualTo("0106026495-001");
    }

    /** Regression (docs/issues/weinvoice-company-ownership-by-user-2026-11-05.md): owner is the user id. */
    @Test
    void ownerIsTheSignedInUserNotTheTenant() {
        TenantContext.set(USER, BIZ, LangCd.VI);
        when(companies.find(anyString(), anyString())).thenReturn(Optional.empty());
        when(companies.find(USER, "1201496252")).thenReturn(Optional.of(row(USER, "1201496252", false)));

        assertThat(guard.ownerId()).isEqualTo(USER);
        assertThat(guard.requireCompany("1201496252").mst()).isEqualTo("1201496252");
        verify(companies, never()).find(BIZ, "1201496252");
        verify(companies, never()).activeMsts(BIZ);
    }

    /** Two users of the same WeCMS company keep separate tax-code lists. */
    @Test
    void colleaguesOfOneCompanyHaveSeparateLists() {
        when(companies.verifiedMsts(USER)).thenReturn(List.of("1201496252", "0108515678-001"));
        when(companies.verifiedMsts(COLLEAGUE)).thenReturn(List.of("3600790154"));
        when(companies.find(COLLEAGUE, "1201496252")).thenReturn(Optional.empty());

        TenantContext.set(USER, BIZ, LangCd.VI);
        assertThat(guard.ownedMsts()).containsExactly("1201496252", "0108515678-001");

        TenantContext.set(COLLEAGUE, BIZ, LangCd.VI);
        assertThat(guard.ownedMsts()).containsExactly("3600790154");
        assertThatThrownBy(() -> guard.requireCompany("1201496252")).hasMessage("WBE3002");
    }

    // ---- docs/bugs/weinvoice-unverified-tax-code-access-fix-2026-12-04.md ----------------------------

    /**
     * Regression: an upload ("Thêm MST … và nhập") adds a NEED_PASSWORD row without any GDT login. Before the fix
     * that row opened the whole register of the MST, so a partner holding one invoice of a company saw all of it.
     */
    @Test
    void rowAddedFromAnUploadWithoutPasswordGivesNoDataAccess() {
        TenantContext.set(COLLEAGUE, BIZ, LangCd.VI);
        when(companies.find(COLLEAGUE, "1201496252"))
                .thenReturn(Optional.of(row(COLLEAGUE, "1201496252", false, "NEED_PASSWORD")));
        assertThatThrownBy(() -> guard.requireCompany("1201496252"))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getCode()).isEqualTo("WBE3049"));
        // the row itself stays manageable: enter the password, rename, delete
        assertThat(guard.requireOwnRow("1201496252").status()).isEqualTo("NEED_PASSWORD");
    }

    @Test
    void rowsThatLoggedInOnceKeepAccessPendingDoesNot() {
        TenantContext.set(USER, BIZ, LangCd.VI);
        for (String st : List.of("CONNECTED", "ERROR", "EXPIRED")) {
            when(companies.find(USER, "1201496252")).thenReturn(Optional.of(row(USER, "1201496252", false, st)));
            assertThat(guard.requireCompany("1201496252").status()).isEqualTo(st);
        }
        when(companies.find(USER, "1201496252")).thenReturn(Optional.of(row(USER, "1201496252", false, "PENDING")));
        assertThatThrownBy(() -> guard.requireCompany("1201496252")).hasMessage("WBE3049");
    }

    @Test
    void ownedMstsAreOnlyVerifiedOnes() {
        TenantContext.set(USER, BIZ, LangCd.VI);
        when(companies.verifiedMsts(USER)).thenReturn(List.of("1201496252"));
        when(companies.activeMsts(USER)).thenReturn(List.of("1201496252", "0318793907"));
        assertThat(guard.ownedMsts()).containsExactly("1201496252");
    }

    /** Invoice-id checks (detail, files, tags, bulk actions) carry the same status filter in their SQL. */
    @Test
    @SuppressWarnings("unchecked")
    void invoiceChecksRequireAVerifiedRowInSql() {
        TenantContext.set(USER, BIZ, LangCd.VI);
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(db.jdbc()).thenReturn(jdbc);
        when(db.sql(anyString())).thenAnswer(a -> a.getArgument(0));
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class))).thenReturn(List.of());
        when(jdbc.queryForList(anyString(), any(SqlParameterSource.class), eq(Long.class))).thenReturn(List.of());

        assertThatThrownBy(() -> guard.requireInvoice(7L)).hasMessage("WBE3005");
        guard.visibleInvoiceIds(List.of(7L));

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(db, times(2)).sql(sql.capture());
        assertThat(sql.getAllValues()).allSatisfy(q -> assertThat(q.replaceAll("\\s+", " "))
                .contains(CompanyConnectionRepository.VERIFIED_SQL));
    }

    @Test
    void verifiedFlagMatchesTheSqlFilter() {
        for (String st : List.of("CONNECTED", "ERROR", "EXPIRED")) {
            assertThat(row(USER, "1201496252", false, st).verified()).isTrue();
            assertThat(CompanyConnectionRepository.VERIFIED_SQL).contains("'" + st + "'");
        }
        for (String st : List.of("PENDING", "NEED_PASSWORD")) {
            assertThat(row(USER, "1201496252", false, st).verified()).isFalse();
            assertThat(CompanyConnectionRepository.VERIFIED_SQL).doesNotContain("'" + st + "'");
        }
        assertThat(new CompanyRow(USER, "1201496252", null, null, null, false, null, null, null, false, false, null,
                null).verified()).isFalse();
    }

    @Test
    void noUserIsAccessDenied() {
        assertThatThrownBy(guard::ownerId).isInstanceOf(AccessDeniedException.class);
    }

    // ---------------------------------------------------------------- G5 sub-accounts (2026-12-17)

    private static final String SUB = "ketoan01";

    @SuppressWarnings("unchecked")
    private void subRow(String owner, String msts, String perms, String status) throws Exception {
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(db.enabled()).thenReturn(true);
        when(db.jdbc()).thenReturn(jdbc);
        when(db.sql(anyString())).thenAnswer(i -> i.getArgument(0));
        java.sql.ResultSet rs = mock(java.sql.ResultSet.class);
        when(rs.getString("owner_id")).thenReturn(owner);
        when(rs.getString("msts")).thenReturn(msts);
        when(rs.getString("perm_list")).thenReturn(perms);
        when(rs.getString("stts")).thenReturn(status);
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class))).thenAnswer(i -> {
            Object mapped = ((RowMapper<?>) i.getArgument(2)).mapRow(rs, 0);
            return java.util.Collections.singletonList(mapped);
        });
    }

    @Test
    void weCmsTokenIsAlwaysAnOwner_withoutQueryingSubAccounts() {
        TenantContext.set(USER, BIZ, LangCd.VI);
        AccountScope s = guard.scope();
        assertThat(s.sub()).isFalse();
        assertThat(s.ownerId()).isEqualTo(USER);
        verify(db, never()).jdbc();
    }

    @Test
    void subAccountWorksOnItsOwnersRows_withinItsTaxCodesAndPermissions() throws Exception {
        TenantContext.set(SUB, "WEINVOICE", LangCd.VI);
        subRow(USER, "1201496252", "view,download", "ACTIVE");
        when(companies.listActive(USER)).thenReturn(List.of(row(USER, "1201496252", false), row(USER, "0101243150", false)));
        when(companies.find(USER, "0101243150")).thenReturn(Optional.of(row(USER, "0101243150", false)));

        assertThat(guard.ownerId()).isEqualTo(USER);
        assertThat(guard.visibleCompanies()).extracting(CompanyRow::mst).containsExactly("1201496252");
        assertThatThrownBy(() -> guard.requireCompany("0101243150")).hasMessage("WBE3002");
        guard.requirePerm("download");
        assertThatThrownBy(() -> guard.requirePerm("sync")).hasMessage("WBE3067");
        assertThatThrownBy(guard::requireOwner).hasMessage("WBE3066");
    }

    @Test
    void lockedSubAccountIsDenied_neverTreatedAsAnOwner() throws Exception {
        TenantContext.set(SUB, "WEINVOICE", LangCd.VI);
        subRow(USER, "1201496252", "view", "LOCKED");
        assertThatThrownBy(guard::scope).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void weInvoiceOwnerWithoutSubRow_hasEveryPermission() throws Exception {
        TenantContext.set(USER, "WEINVOICE", LangCd.VI);
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        when(db.enabled()).thenReturn(true);
        when(db.jdbc()).thenReturn(jdbc);
        when(db.sql(anyString())).thenAnswer(i -> i.getArgument(0));
        when(jdbc.query(anyString(), any(SqlParameterSource.class), any(RowMapper.class))).thenReturn(List.of());

        guard.requireOwner();
        for (String p : AccountScope.PERMS) guard.requirePerm(p);
        assertThat(guard.ownerId()).isEqualTo(USER);
    }
}
