package com.kosign.wecms.domain.weinvoice.dto;

import java.util.List;

/** {@code GET /companies}: connections and the per-user quota; {@code quota.max} is null when there is no limit. */
public record CompanyListResponse(List<CompanyItem> companies, Quota quota) {

    public record Quota(int used, Integer max) {
    }
}
