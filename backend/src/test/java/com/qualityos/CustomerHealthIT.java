package com.qualityos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.qualityos.controlcenter.service.CustomerHealthService;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

/** Slice 6d: each paying organisation's health from named reasons, followed up, and in the Usage dataset. */
class CustomerHealthIT extends AbstractIntegrationTest {

    private static final String HEALTH = "/api/v1/platform/customer-health";

    @Autowired
    private CustomerHealthService health;

    private Session root;
    private Session manager;
    private Session finance;

    @BeforeEach
    void setUp() throws Exception {
        root = register();
        makeOperator(root, "SUPER_ADMIN");
        manager = register();
        makeOperator(manager, "SUPPORT_MANAGER");
        finance = register();
        makeOperator(finance, "BILLING_ADMIN");
    }

    private String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString();
    }

    /** Paying, on a plan with no seat limit unless one is named. */
    private Session paying(String plan) throws Exception {
        Session owner = register();
        asDatabaseSuperuser().update("""
                UPDATE subscriptions SET status = 'ACTIVE',
                       plan_id = (SELECT id FROM subscription_plans WHERE code = ?)
                WHERE tenant_id = ?""", plan, owner.tenantId());
        return owner;
    }

    private ResultActions of(Session owner) throws Exception {
        return as(root, get(HEALTH + "/" + owner.tenantId()));
    }

    private String employee(Session session) {
        return asDatabaseSuperuser().queryForObject(
                "SELECT id::text FROM control_center.employees WHERE user_id = ?", String.class, session.userId());
    }

    private int notices(Session to, String type, Session about) {
        return asDatabaseSuperuser().queryForObject("""
                SELECT count(*)::int FROM control_center.notifications n
                JOIN control_center.employees e ON e.id = n.employee_id
                WHERE e.user_id = ? AND n.type = ? AND n.link = ?""", Integer.class, to.userId(), type,
                "/platform/organisations/" + about.tenantId());
    }

    private ResultActions followUp(Session by, Session owner, String employee, String note) throws Exception {
        long version = ((Number) JsonPath.read(body(of(owner)), "$.data.version")).longValue();
        Map<String, Object> request = new HashMap<>();
        request.put("employeeId", employee);
        request.put("note", note);
        request.put("version", version);
        return as(by, put(HEALTH + "/" + owner.tenantId() + "/follow-up").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(request)));
    }

    @Test
    void eachReasonIsNamedAndOneSeriousOrTwoMinorMakeItAtRisk() throws Exception {
        Session healthy = paying("ENTERPRISE");
        Session seats = paying("GROWTH");
        Session overdue = paying("ENTERPRISE");
        Session unused = paying("ENTERPRISE");
        Session cancelling = paying("ENTERPRISE");
        Session quieter = paying("GROWTH");
        Session trial = register();

        asDatabaseSuperuser().update("""
                INSERT INTO subscription_invoices (id, tenant_id, subscription_id, invoice_number, plan_id, plan_name,
                    billing_cycle, amount, tax_percent, tax_amount, total, status, buyer_name, issued_on, due_on)
                SELECT gen_random_uuid(), s.tenant_id, s.id, 'TEST-' || gen_random_uuid(), s.plan_id, 'Enterprise',
                    'MONTHLY', 100, 18, 18, 118, 'ISSUED', 'Acme', current_date - 40, current_date - 10
                FROM subscriptions s WHERE s.tenant_id = ?""", overdue.tenantId());
        asDatabaseSuperuser().update("UPDATE tenants SET created_at = now() - interval '60 days' WHERE id = ?",
                unused.tenantId());
        asDatabaseSuperuser().update("UPDATE refresh_tokens SET created_at = now() - interval '20 days' WHERE tenant_id = ?",
                unused.tenantId());
        asDatabaseSuperuser().update("""
                UPDATE subscriptions SET cancelled_at = now(), current_period_ends_at = now() + interval '10 days'
                WHERE tenant_id = ?""", cancelling.tenantId());
        // Activity: 30 entries in the 30 days before, against the few of signing up. Under a quarter of seats too.
        asDatabaseSuperuser().update("""
                INSERT INTO audit_logs (id, tenant_id, action, entity_type, occurred_at)
                SELECT gen_random_uuid(), ?, 'TEST', 'Test', now() - interval '45 days' FROM generate_series(1, 30)""",
                quieter.tenantId());

        health.assess();

        of(healthy).andExpect(status().isOk()).andExpect(jsonPath("$.data.level").value("HEALTHY"))
                .andExpect(jsonPath("$.data.reasons.length()").value(0));
        of(seats).andExpect(jsonPath("$.data.level").value("WATCH"))
                .andExpect(jsonPath("$.data.reasons[*].code").value(contains("FEW_SEATS")))
                .andExpect(jsonPath("$.data.reasons[0].label").value("Under a quarter of its seats used"));
        of(overdue).andExpect(jsonPath("$.data.level").value("AT_RISK"))
                .andExpect(jsonPath("$.data.reasons[*].code").value(contains("OVERDUE")));
        of(unused).andExpect(jsonPath("$.data.level").value("AT_RISK"))
                .andExpect(jsonPath("$.data.reasons[*].code").value(contains("NOT_USED")));
        of(cancelling).andExpect(jsonPath("$.data.reasons[*].code").value(contains("CANCELLING")));
        of(quieter).andExpect(jsonPath("$.data.level").value("AT_RISK"))
                .andExpect(jsonPath("$.data.reasons[*].code").value(contains("ACTIVITY_DOWN", "FEW_SEATS")));
        // A trial is not assessed.
        of(trial).andExpect(status().isNotFound());

        // A ticket past its target is a minor reason.
        String ticket = JsonPath.read(body(as(healthy, postJson("/api/v1/support/tickets",
                Map.of("subject", "Import fails", "message", "The upload stops halfway.")))
                .andExpect(status().isCreated())), "$.data.id");
        asDatabaseSuperuser().update(
                "UPDATE control_center.ticket_sla SET first_response_breached_at = now() WHERE ticket_id = ?::uuid", ticket);
        health.assess();
        of(healthy).andExpect(jsonPath("$.data.level").value("WATCH"))
                .andExpect(jsonPath("$.data.reasons[*].code").value(contains("TICKET_LATE")));
    }

    @Test
    void customerManagersAreToldOnceAndOneOfThemFollowsItUpUntilItIsHealthy() throws Exception {
        Session owner = paying("ENTERPRISE");
        asDatabaseSuperuser().update("""
                UPDATE subscriptions SET cancelled_at = now(), current_period_ends_at = now() + interval '10 days'
                WHERE tenant_id = ?""", owner.tenantId());
        health.assess();
        health.assess();
        assertThat(notices(manager, "CUSTOMER_AT_RISK", owner)).isEqualTo(1);
        assertThat(notices(finance, "CUSTOMER_AT_RISK", owner)).isZero();

        // Only customer managers name who follows up, and only someone who may see customers.
        followUp(finance, owner, employee(manager), "Call them").andExpect(status().isForbidden());
        followUp(root, owner, employee(finance), "Call them").andExpect(status().isOk());
        Session analyst = register();
        makeOperator(analyst, "SENIOR_DATA_SCIENTIST");
        String outsider = employee(analyst);
        followUp(root, owner, outsider, "Call them").andExpect(status().isUnprocessableContent());
        followUp(root, owner, employee(manager), "Call them about renewing").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.followUp.name").isNotEmpty())
                .andExpect(jsonPath("$.data.followUp.note").value("Call them about renewing"));
        assertThat(notices(manager, "CUSTOMER_FOLLOW_UP", owner)).isEqualTo(1);
        // A stale version is refused rather than overwriting.
        as(root, put(HEALTH + "/" + owner.tenantId() + "/follow-up").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("employeeId", employee(root), "version", 0))))
                .andExpect(status().isConflict());

        as(manager, get(HEALTH + "?followUp=MINE&size=100"))
                .andExpect(jsonPath("$.data.items[*].tenantId", hasItem(owner.tenantId().toString())));
        as(root, get(HEALTH + "?level=HEALTHY&size=100"))
                .andExpect(jsonPath("$.data.items[*].tenantId", not(hasItem(owner.tenantId().toString()))))
                .andExpect(jsonPath("$.data.counts.atRisk").isNumber());
        as(root, get(HEALTH + "?level=WRONG")).andExpect(status().isUnprocessableContent());
        assertThat(asDatabaseSuperuser().queryForObject(
                "SELECT count(*)::int FROM control_center.audit_events WHERE action = 'CUSTOMER_FOLLOW_UP_SET' AND entity_id = ?",
                Integer.class, owner.tenantId().toString())).isEqualTo(2);

        // Healthy again: the follow-up ends, and nobody is named for a healthy organisation.
        asDatabaseSuperuser().update("UPDATE subscriptions SET cancelled_at = NULL WHERE tenant_id = ?", owner.tenantId());
        health.assess();
        of(owner).andExpect(jsonPath("$.data.level").value("HEALTHY")).andExpect(jsonPath("$.data.followUp").isEmpty());
        followUp(root, owner, employee(manager), "Again").andExpect(status().isUnprocessableContent());
    }

    @Test
    void theUsageDatasetCarriesHealthAsItStoodAtTheMonthsEnd() throws Exception {
        Session owner = paying("GROWTH");
        asDatabaseSuperuser().queryForObject("SELECT record_usage_snapshots()", Integer.class);
        health.assess();
        LocalDate today = LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"));
        Map<String, Object> row = asDatabaseSuperuser().queryForMap("""
                SELECT r ->> 'health' AS health, r ->> 'healthReasons' AS reasons
                FROM control_center.ds_usage(?, ?) r WHERE r ->> '_org' = ?""", today, today,
                owner.tenantId().toString());
        assertThat(row).containsEntry("health", "Watch").containsEntry("reasons", "Under a quarter of its seats used");
        assertThat(asDatabaseSuperuser().queryForList(
                "SELECT name FROM control_center.dataset_columns WHERE dataset_code = 'USAGE' ORDER BY position",
                String.class)).endsWith("health", "healthReasons");
    }
}
