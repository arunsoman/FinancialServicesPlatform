package com.fsp.gateway;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * #21 Phase 3: which paths belong to the Back Office is fixed in the gateway, not taken from a
 * catalog. Inside the family only core-backoffice's catalog routes; outside it, never.
 */
class BackOfficeRouteFamilyTest {

    @Test
    void moneyRoutesAreTheBackOfficesOwn() {
        String t = "/v1/tenants/00000000-0000-0000-0000-000000000001";
        for (String p : new String[] {
                t + "/books", t + "/books/b1/gl-accounts", t + "/books/b1/gl-accounts/g1/balance",
                t + "/journal-entries", t + "/journal-entries/e1/approve", t + "/journal/intents",
                t + "/bank-accounts", t + "/invoices", t + "/invoices/i1/payments/p1/confirm",
                t + "/sku-orders/o1/confirm", "/v1/backoffice/approvals", "/v1/backoffice/approvals/a1/approve",
                "/v1/backoffice/tenants/x/audit"}) {
            assertThat(CatalogRouteTable.inBackOfficeFamily(p)).as(p).isTrue();
        }
    }

    @Test
    void engagementRoutesNeverGoToTheBackOffice() {
        String t = "/v1/tenants/00000000-0000-0000-0000-000000000001";
        for (String p : new String[] {
                "/v1/approvals", "/v1/approvals/a1/approve", t + "/audit", t + "/users", t + "/children",
                t + "/bookshelf", t + "/invoices-export", "/v1/plugins/inventory/stock", "/v1/emi/wallets",
                "/v1/backoffice", t, "/v1/me/permissions"}) {
            assertThat(CatalogRouteTable.inBackOfficeFamily(p)).as(p).isFalse();
        }
    }
}
