package com.kosign.wecms.domain.weinvoice.common;

import com.kosign.wecms.common.exception.BusinessException;
import com.kosign.wecms.common.tenant.TenantContext;
import com.kosign.wecms.domain.weinvoice.config.WeInvoiceDb;
import com.kosign.wecms.domain.weinvoice.repository.CompanyConnectionRepository;
import com.kosign.wecms.domain.weinvoice.repository.CompanyConnectionRepository.CompanyRow;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import java.util.List;

/**
 * Ownership scope of WeInvoice (UI Spec 02 §3.1).
 *
 * <p>The owner is the signed-in user (JWT user id); the request never carries it. Engine rows have
 * no owner column — they belong to a tax code — so access is granted through the user's
 * active rows in {@code winv_cmpn_infm}: a working MST must be one of them, and an invoice is
 * visible when its {@code company_mst} is one of them. A foreign invoice answers "not found"
 * rather than "forbidden", so ids cannot be probed.
 */
@Component
public class CompanyAccessGuard {

    private final WeInvoiceDb db;
    private final CompanyConnectionRepository companies;

    public CompanyAccessGuard(WeInvoiceDb db, CompanyConnectionRepository companies) {
        this.db = db;
        this.companies = companies;
    }

    /**
     * Owner of every WeInvoice row: the signed-in WeCMS user ({@code USER_INFM.USER_ID}), not the
     * WeCMS tenant. One account manages its own tax codes, possibly of several companies (UI Spec 02,
     * "Một tài khoản quản lý nhiều MST"); linking tax codes to a WeCMS BIZ_KEY is WeCMS's concern.
     */
    public String ownerId() {
        return scope().ownerId();
    }

    /** Request attribute caching the resolved {@link AccountScope}. */
    private static final String SCOPE_ATTR = CompanyAccessGuard.class.getName() + ".scope";
    /** Placeholder for an empty {@code IN (:msts)} list (no MST matches it). */
    private static final List<String> NO_MST = List.of("#none");

    /**
     * Whose data the request works on (G5). A WeInvoice sub-account (token {@code bizKey = WEINVOICE} with an ACTIVE
     * {@code winv_sub_acnt} row) works on its owner's rows within its MSTs and permissions; everyone else is an owner.
     * Resolved once per request.
     */
    public AccountScope scope() {
        String userId = TenantContext.currentUserId();
        if (userId == null || userId.isBlank()) {
            throw new AccessDeniedException("No user bound to the request");
        }
        RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
        if (attrs != null && attrs.getAttribute(SCOPE_ATTR, RequestAttributes.SCOPE_REQUEST) instanceof AccountScope s
                && s.userId().equals(userId)) {
            return s;
        }
        AccountScope s = resolve(userId);
        if (attrs != null) attrs.setAttribute(SCOPE_ATTR, s, RequestAttributes.SCOPE_REQUEST);
        return s;
    }

    private AccountScope resolve(String userId) {
        if (!"WEINVOICE".equals(TenantContext.currentBizKey()) || !db.enabled()) {
            return AccountScope.owner(userId);
        }
        List<AccountScope> rows = db.jdbc().query(db.sql("""
                        SELECT s.sub_id, s.owner_id, s.perm_list, s.stts,
                               (SELECT string_agg(m.cmpn_mst, ',') FROM {app}.winv_sub_acnt_mst m WHERE m.sub_id = s.sub_id) AS msts
                          FROM {app}.winv_sub_acnt s
                         WHERE lower(s.user_id) = lower(:u) AND s.del_yn = 'N'
                        """),
                new MapSqlParameterSource("u", userId),
                (rs, n) -> "ACTIVE".equals(rs.getString("stts"))
                        ? new AccountScope(userId, rs.getString("owner_id"), true, csv(rs.getString("msts")),
                                csv(rs.getString("perm_list")))
                        : null);
        if (rows.isEmpty()) return AccountScope.owner(userId);
        // A locked sub-account must never fall back to "owner of its own empty data" (it could add tax codes).
        if (rows.get(0) == null) throw new AccessDeniedException("Sub-account is not active");
        return rows.get(0);
    }

    private static Set<String> csv(String v) {
        if (v == null || v.isBlank()) return Set.of();
        return new HashSet<>(Arrays.stream(v.split(",")).map(String::trim).filter(x -> !x.isEmpty()).toList());
    }

    /** {@code WBE3067} when a sub-account lacks {@code perm} (owners have every permission). */
    public void requirePerm(String perm) {
        if (!scope().has(perm)) {
            throw new BusinessException("WBE3067");
        }
    }

    /** {@code WBE3066} for a sub-account: owner-only actions (sub-accounts, adding an MST). */
    public void requireOwner() {
        if (scope().sub()) {
            throw new BusinessException("WBE3066");
        }
    }

    /** Active connections the user may see: all of the owner's for an owner, the allowed ones for a sub-account. */
    public List<CompanyRow> visibleCompanies() {
        AccountScope s = scope();
        List<CompanyRow> rows = companies.listActive(s.ownerId());
        return s.sub() ? rows.stream().filter(r -> s.allowsMst(r.mst())).toList() : rows;
    }

    /** SQL fragment parameters limiting {@code company_mst} for a sub-account. */
    private MapSqlParameterSource scopeParams(MapSqlParameterSource p) {
        AccountScope s = scope();
        p.addValue("ownerId", s.ownerId()).addValue("allMst", !s.sub());
        List<String> allowed = s.sub() && s.perms().contains("view") ? List.copyOf(s.msts()) : List.of();
        return p.addValue("scopeMsts", allowed.isEmpty() ? NO_MST : allowed);
    }

    public String userId() {
        String userId = TenantContext.currentUserId();
        return userId == null ? "SYSTEM" : userId;
    }

    /**
     * The user's own row for {@code mst}, verified or not — only for managing the row itself (enter the password,
     * label, delete). {@code WBE3001} malformed, {@code WBE3002} not managed. Never use it to read the MST's data.
     */
    public CompanyRow requireOwnRow(String mst) {
        String taxId = WeInvoiceIds.requireTaxId(mst);
        AccountScope s = scope();
        return companies.find(s.ownerId(), taxId)
                .filter(c -> !c.deleted() && s.allowsMst(c.mst()))
                .orElseThrow(() -> new BusinessException("WBE3002", taxId));
    }

    /**
     * The user's connection for {@code mst} whose GDT login was verified — the gate for every read or action on the
     * MST's data. {@code WBE3002} not managed; {@code WBE3049} added without a password (upload "Thêm MST … và nhập")
     * and never logged in. A partner holding one invoice of the company must not see its whole register
     * (docs/bugs/weinvoice-unverified-tax-code-access-fix-2026-12-04.md).
     */
    public CompanyRow requireCompany(String mst) {
        CompanyRow row = requireOwnRow(mst);
        if (!row.verified()) {
            throw new BusinessException("WBE3049", row.mst());
        }
        return row;
    }

    /** Verified tax codes of the user (may be empty) — the MSTs whose data the user may read. */
    public List<String> ownedMsts() {
        AccountScope s = scope();
        return s.filter(companies.verifiedMsts(s.ownerId()));
    }

    /**
     * Resolves an invoice the user may see.
     *
     * @return the invoice's {@code company_mst}
     * @throws BusinessException {@code WBE3005} when the id does not exist or belongs to a tax
     *                           code the user does not manage
     */
    public InvoiceRef requireInvoice(long invoiceId) {
        List<InvoiceRef> rows = db.jdbc().query(db.sql("""
                        SELECT i.id, i.company_mst, i.direction, i.nbmst, i.khmshdon, i.khhdon, i.shdon
                          FROM {eng}.invoices i
                         WHERE i.id = :id
                           AND EXISTS (SELECT 1 FROM {app}.winv_cmpn_infm c
                                        WHERE c.owner_id = :ownerId AND c.cmpn_mst = i.company_mst AND c.del_yn = 'N'
                                          AND c.conn_stts IN ('CONNECTED', 'ERROR', 'EXPIRED'))
                           AND (:allMst OR i.company_mst IN (:scopeMsts))
                        """),
                scopeParams(new MapSqlParameterSource("id", invoiceId)),
                (rs, n) -> new InvoiceRef(
                        rs.getLong("id"),
                        rs.getString("company_mst"),
                        rs.getString("direction"),
                        rs.getString("nbmst"),
                        rs.getInt("khmshdon"),
                        rs.getString("khhdon"),
                        rs.getLong("shdon")));
        if (rows.isEmpty()) {
            throw new BusinessException("WBE3005");
        }
        return rows.get(0);
    }

    /** Keeps only the ids of invoices the user may see. */
    public List<Long> visibleInvoiceIds(List<Long> ids) {
        if (ids == null || ids.isEmpty()) return List.of();
        return db.jdbc().queryForList(db.sql("""
                        SELECT i.id FROM {eng}.invoices i
                         WHERE i.id IN (:ids)
                           AND EXISTS (SELECT 1 FROM {app}.winv_cmpn_infm c
                                        WHERE c.owner_id = :ownerId AND c.cmpn_mst = i.company_mst AND c.del_yn = 'N'
                                          AND c.conn_stts IN ('CONNECTED', 'ERROR', 'EXPIRED'))
                           AND (:allMst OR i.company_mst IN (:scopeMsts))
                        """),
                scopeParams(new MapSqlParameterSource("ids", ids)), Long.class);
    }

    /** Identity of an engine invoice: owner MST + the GDT key (seller MST, template, symbol, number). */
    public record InvoiceRef(long id, String companyMst, String direction, String sellerTaxId,
                             int templateNo, String symbol, long number) {
    }
}
