package com.kosign.wecms.domain.weinvoice;

import com.kosign.wecms.domain.weinvoice.config.WeInvoiceProperties;

import java.util.Base64;

/** {@link WeInvoiceProperties} fixtures for unit tests (nothing connects: the pool is never used). */
public final class WeInvoiceTestProps {

    public static final String KEY_B64 = Base64.getEncoder().encodeToString(new byte[32]);

    private WeInvoiceTestProps() {
    }

    /** {@code maxCompanies} null = no limit. */
    public static WeInvoiceProperties enabled(String partnerKeys, Integer maxCompanies) {
        return new WeInvoiceProperties(true,
                new WeInvoiceProperties.Db("jdbc:postgresql://localhost:5432/weinvoice", "u", "p", 1),
                "public", "weinvoice", "build/tmp/engine-out", "build/tmp/weinvoice-store", KEY_B64,
                partnerKeys, "invoice.example.vn", maxCompanies, false,
                new WeInvoiceProperties.Scraping("http://127.0.0.1:1", "scrape-key"),
                new WeInvoiceProperties.Microsoft("ms-client", "ms-secret", "https://api.example.vn/api/v1/weinvoice/mailboxes/microsoft/callback"),
                "https://invoice.example.vn/");
    }

    public static WeInvoiceProperties disabled() {
        return new WeInvoiceProperties(false, null, "${X}", "${Y}", "", "", "", "", "", 5, false, null, null, null);
    }
}
