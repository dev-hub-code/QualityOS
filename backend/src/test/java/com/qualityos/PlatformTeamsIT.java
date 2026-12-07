package com.qualityos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.qualityos.common.tenant.TenantContext;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.dao.DataAccessException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/** Each of the platform's teams reads only its own area, in the application and in the database. */
class PlatformTeamsIT extends AbstractIntegrationTest {

    private static final String PLATFORM = "/api/v1/platform";
    private static final String ROOT = "SUPER_ADMIN";
    private static final String SUPPORT = "SUPPORT_MANAGER";
    private static final String SALES = "SALES_MANAGER";
    private static final String FINANCE = "BILLING_ADMIN";
    private static final String AUDIT = "READ_ONLY_AUDITOR";
    private static final String SECURITY = "SECURITY_MANAGER";
    private static final String ANALYTICS = "SENIOR_DATA_SCIENTIST";

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping mappings;

    private final Map<String, Session> teams = new HashMap<>();
    private Session customer;

    @BeforeEach
    void setUp() throws Exception {
        customer = register();
        for (String role : Set.of(ROOT, SUPPORT, SALES, FINANCE, AUDIT, SECURITY, ANALYTICS)) {
            Session session = register();
            makeOperator(session, role);
            teams.put(role, session);
        }
    }

    /** Every read in the Control Center, and who may make it. Writes are left to the tests of each. */
    private Map<String, Set<String>> reads() {
        String organisation = "/organisations/" + customer.tenantId();
        Map<String, Set<String>> reads = new HashMap<>();
        Set<String> customers = Set.of(ROOT, SUPPORT, SALES, FINANCE, AUDIT);
        for (String path : Set.of("/organisations", "/organisations/export", organisation, "/trials/summary",
                "/customer-health")) {
            reads.put(path, customers);
        }
        reads.put("/customer-health/follow-up-choices", Set.of(ROOT, SUPPORT));
        for (String path : Set.of("/plans", "/features", "/features/REPORTS/organisations")) {
            reads.put(path, Set.of(ROOT, SALES, FINANCE, AUDIT));
        }
        for (String path : Set.of("/invoices", "/invoices/export", "/payments", "/unapplied-payments", "/notifications",
                organisation + "/credit-notes", "/held-actions", "/refund-limit", "/invoices/gst-return?month=2026-11")) {
            reads.put(path, Set.of(ROOT, FINANCE, AUDIT));
        }
        for (String path : Set.of("/usage", "/usage/export", organisation + "/usage/history")) {
            reads.put(path, Set.of(ROOT, SUPPORT, SALES, AUDIT));
        }
        for (String path : Set.of("/dashboard", "/analytics", "/analytics/export", "/usage/totals")) {
            reads.put(path, Set.of(ROOT, ANALYTICS, AUDIT));
        }
        for (String path : Set.of("/support/tickets", "/announcements", "/email-logs", organisation + "/support-access",
                "/support" + organisation + "/errors")) {
            reads.put(path, Set.of(ROOT, SUPPORT, AUDIT));
        }
        for (String path : Set.of("/settings", "/jobs")) {
            reads.put(path, Set.of(ROOT, AUDIT));
        }
        for (String path : Set.of("/operators", "/audit-logs", "/audit-logs/export")) {
            reads.put(path, Set.of(ROOT, SECURITY, AUDIT));
        }
        reads.put("/invitations", Set.of(ROOT, SECURITY, AUDIT));
        return reads;
    }

    @Test
    void eachTeamReadsItsOwnAreaAndNothingElse() throws Exception {
        for (Map.Entry<String, Set<String>> read : reads().entrySet()) {
            for (Map.Entry<String, Session> team : teams.entrySet()) {
                int answer = as(team.getValue(), get(PLATFORM + read.getKey())).andReturn().getResponse().getStatus();
                assertThat(answer).as("%s reading %s", team.getKey(), read.getKey())
                        .isEqualTo(read.getValue().contains(team.getKey()) ? 200 : 403);
            }
            as(customer, get(PLATFORM + read.getKey())).andExpect(status().isForbidden());
        }
    }

    /** Being an operator opens nothing by itself, so a new endpoint must say whose area it is in. */
    @Test
    void everyControlCenterEndpointNamesItsArea() {
        Set<String> open = new TreeSet<>();
        Set<String> reads = new TreeSet<>();
        mappings.getHandlerMethods().forEach((info, handler) -> {
            String path = info.getPatternValues().iterator().next();
            if (!path.startsWith(PLATFORM + "/")) {
                return;
            }
            String method = info.getMethodsCondition().getMethods().iterator().next().name();
            PreAuthorize rule = AnnotatedElementUtils.findMergedAnnotation(handler.getMethod(), PreAuthorize.class);
            if (rule == null || rule.value().contains("'PLATFORM_ADMIN'")) {
                open.add(method + " " + path.substring(PLATFORM.length()));
            }
            if (method.equals("GET")) {
                reads.add(path.substring(PLATFORM.length()));
            }
        });
        assertThat(open).containsExactly("POST /reauthenticate");

        // Those whose address needs a record are under the same annotations as the lists they belong to.
        Set<String> covered = new TreeSet<>(Set.of("/plans/{id}/impact", "/plans/{id}/versions", "/jobs/{job}/runs",
                "/organisations/{tenantId}/invoice-preview", "/organisations/{tenantId}/invoices/{invoiceId}",
                "/organisations/{tenantId}/invoices/{invoiceId}/pdf", "/support/tickets/{id}/notes",
                "/organisations/{tenantId}/invoices/{invoiceId}/creditable",
                "/organisations/{tenantId}/credit-notes/{id}/pdf", "/invoices/gst-return", "/customer-health/{tenantId}"));
        reads().keySet().forEach(path -> covered.add(path.replace(customer.tenantId().toString(), "{tenantId}")
                .replace("/features/REPORTS/", "/features/{code}/")));
        assertThat(covered).containsAll(reads);
    }

    @Test
    void recordsInsideAnAreaAreClosedToOtherTeamsToo() throws Exception {
        String invoice = "/organisations/" + customer.tenantId() + "/invoices/" + UUID.randomUUID();
        for (String path : Set.of(invoice, invoice + "/pdf", invoice + "/creditable",
                "/organisations/" + customer.tenantId() + "/credit-notes/" + UUID.randomUUID() + "/pdf")) {
            for (String team : Set.of(SUPPORT, SALES, SECURITY, ANALYTICS)) {
                as(teams.get(team), get(PLATFORM + path)).andExpect(status().isForbidden());
            }
            as(teams.get(FINANCE), get(PLATFORM + path)).andExpect(status().isNotFound());
        }
        for (String team : Set.of(SALES, FINANCE, SECURITY, ANALYTICS)) {
            as(teams.get(team), get(PLATFORM + "/support/tickets/" + UUID.randomUUID() + "/notes"))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    void billingIsLeftOutOfThePagesOtherTeamsShare() throws Exception {
        as(teams.get(ROOT), postJson(PLATFORM + "/organisations/" + customer.tenantId() + "/invoices", Map.of(
                "planId", plan(), "cycle", "MONTHLY", "amount", 100, "reason", "Agreed"))).andExpect(status().isCreated());
        String detail = PLATFORM + "/organisations/" + customer.tenantId();
        String list = PLATFORM + "/organisations?q=" + customer.email().toLowerCase();
        as(teams.get(FINANCE), get(detail)).andExpect(jsonPath("$.data.invoices.length()").value(1))
                .andExpect(jsonPath("$.data.usage").isEmpty()).andExpect(jsonPath("$.data.activity.length()").value(0));
        as(teams.get(FINANCE), get(list)).andExpect(jsonPath("$.data.items[0].openInvoices.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].nextDue").isNotEmpty());
        for (String team : Set.of(SUPPORT, SALES)) {
            as(teams.get(team), get(detail)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.invoices.length()").value(0))
                    .andExpect(jsonPath("$.data.payments.length()").value(0))
                    .andExpect(jsonPath("$.data.usage").isNotEmpty());
            as(teams.get(team), get(list)).andExpect(jsonPath("$.data.total").value(1))
                    .andExpect(jsonPath("$.data.items[0].openInvoices.length()").value(0))
                    .andExpect(jsonPath("$.data.items[0].nextDue").isEmpty());
            // Asking who has not paid is refused, rather than answered.
            as(teams.get(team), get(PLATFORM + "/organisations?unpaid=true")).andExpect(status().isForbidden());
            assertThat(body(as(teams.get(team), get(PLATFORM + "/organisations/export"))))
                    .doesNotContain("Open invoices");
        }
        assertThat(body(as(teams.get(FINANCE), get(PLATFORM + "/organisations/export")))).contains("Open invoices");
        as(teams.get(SALES), get(detail)).andExpect(jsonPath("$.data.activity.length()").value(0));
    }

    @Test
    void totalsNameNoOrganisation() throws Exception {
        as(teams.get(ANALYTICS), get(PLATFORM + "/usage/totals"))
                .andExpect(jsonPath("$.data.organisations").isNumber())
                .andExpect(jsonPath("$.data.users").isNumber());
    }

    @Test
    void theDatabaseHoldsTheSameLine() {
        Map<String, Set<String>> calls = new HashMap<>();
        calls.put("SELECT count(*) FROM platform_invoice_page(NULL, NULL, false, NULL, NULL, NULL, NULL, 1, 0)",
                Set.of(ROOT, FINANCE, AUDIT));
        calls.put("SELECT count(*) FROM platform_unapplied_payments()",
                Set.of(ROOT, FINANCE, AUDIT));
        calls.put("SELECT count(*) FROM platform_feature_counts()",
                Set.of(ROOT, SALES, FINANCE, AUDIT));
        calls.put("SELECT count(*) FROM platform_usage_page(NULL, NULL, 1, 0)",
                Set.of(ROOT, SUPPORT, SALES, AUDIT));
        calls.put("SELECT platform_dashboard(now() - interval '1 day', now(), 'UTC')",
                Set.of(ROOT, ANALYTICS, AUDIT));
        calls.put("SELECT platform_analytics(now() - interval '1 day', now(), 'UTC')",
                Set.of(ROOT, ANALYTICS, AUDIT));
        calls.put("SELECT count(*) FROM platform_usage_totals()",
                Set.of(ROOT, ANALYTICS, AUDIT));
        calls.put("SELECT count(*) FROM platform_support_tickets(NULL, NULL, 1, 0)",
                Set.of(ROOT, SUPPORT, AUDIT));
        calls.put("SELECT count(*) FROM platform_operator_page(NULL, NULL, 1, 0)",
                Set.of(ROOT, SECURITY, AUDIT));
        calls.put("SELECT platform_trial_summary('UTC')",
                Set.of(ROOT, SUPPORT, SALES, FINANCE, AUDIT));
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        calls.forEach((call, allowed) -> teams.forEach((team, session) -> {
            Runnable ask = () -> TenantContext.runAs(session.tenantId(), session.userId(),
                    () -> tx.executeWithoutResult(status -> jdbc.queryForList(call)));
            if (allowed.contains(team)) {
                ask.run();
            } else {
                assertThatThrownBy(ask::run).as("%s: %s", team, call).isInstanceOf(DataAccessException.class)
                        .rootCause().hasMessageContaining("platform permission required");
            }
        }));
    }

    @Test
    void onlyASuperAdminAddsOrChangesATeamsUsers() throws Exception {
        Session joining = register();
        teams.forEach((team, session) -> {
            try {
                ResultActions answer = as(session, postJson(PLATFORM + "/operators",
                        Map.of("email", joining.email(), "role", SALES, "reason", "Joined")));
                answer.andExpect(team.equals(ROOT) ? status().isNoContent() : status().isForbidden());
            } catch (Exception failed) {
                throw new IllegalStateException(team, failed);
            }
        });
        as(joining, get(PLATFORM + "/plans")).andExpect(status().isOk());
        as(joining, get(PLATFORM + "/invoices")).andExpect(status().isForbidden());
        as(teams.get(ROOT), postJson(PLATFORM + "/operators",
                Map.of("email", customer.email(), "role", "JANITOR", "reason", "Joined")))
                .andExpect(status().isUnprocessableContent());
    }

    @Test
    void securityResetsAnyAuthenticatorButASuperAdminsOrTheirOwn() throws Exception {
        Session security = teams.get(SECURITY);
        Map<String, String> reason = Map.of("reason", "Lost phone");
        as(security, postJson(PLATFORM + "/operators/" + teams.get(SALES).userId() + "/second-factor/reset", reason))
                .andExpect(status().isNoContent());
        for (Session refused : Set.of(teams.get(ROOT), security)) {
            as(security, postJson(PLATFORM + "/operators/" + refused.userId() + "/second-factor/reset", reason))
                    .andExpect(status().isUnprocessableContent());
            as(security, postJson(PLATFORM + "/accounts/second-factor/reset",
                    Map.of("email", refused.email(), "reason", "Lost phone"))).andExpect(status().isUnprocessableContent());
            assertThat(enrolled(refused)).isTrue();
        }
        enrolSecondFactor(customer.userId());
        as(security, postJson(PLATFORM + "/accounts/second-factor/reset",
                Map.of("email", customer.email(), "reason", "Lost phone"))).andExpect(status().isNoContent());
        assertThat(enrolled(customer)).isFalse();
        for (String team : Set.of(SUPPORT, SALES, FINANCE, AUDIT, ANALYTICS)) {
            as(teams.get(team), postJson(PLATFORM + "/operators/" + security.userId() + "/second-factor/reset", reason))
                    .andExpect(status().isForbidden());
        }
        assertThat(enrolled(security)).isTrue();
    }

    private boolean enrolled(Session session) {
        return Boolean.TRUE.equals(asDatabaseSuperuser().queryForObject(
                "SELECT EXISTS (SELECT 1 FROM user_second_factors WHERE user_id = ?)", Boolean.class, session.userId()));
    }

    private String plan() {
        return asDatabaseSuperuser().queryForObject(
                "SELECT id::text FROM subscription_plans WHERE code = 'STARTER'", String.class);
    }

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString();
    }
}
