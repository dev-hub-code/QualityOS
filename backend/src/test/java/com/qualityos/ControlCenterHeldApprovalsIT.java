package com.qualityos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

/** Refunds above a limit, and changes to a plan organisations are on, wait for a second person, then happen. */
class ControlCenterHeldApprovalsIT extends AbstractIntegrationTest {

    private static final String PLATFORM = "/api/v1/platform";
    private static final String CC = "/api/v1/control-center";

    private Session root;
    private Session billing;
    private Session owner;

    @BeforeEach
    void setUp() throws Exception {
        root = register();
        makeOperator(root, "SUPER_ADMIN");
        billing = register();
        makeOperator(billing, "BILLING_ADMIN");
        owner = register();
    }

    @AfterEach
    void restoreTheLimit() {
        asDatabaseSuperuser().update("UPDATE control_center.money_approval_settings SET refund_limit = 25000");
    }

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString();
    }

    private static String text(Object value) {
        return new tools.jackson.databind.json.JsonMapper().writeValueAsString(value);
    }

    private String organisation() {
        return PLATFORM + "/organisations/" + owner.tenantId();
    }

    private String paidInvoice() throws Exception {
        String plan = asDatabaseSuperuser().queryForObject("SELECT id::text FROM subscription_plans WHERE code = 'GROWTH'",
                String.class);
        String invoice = JsonPath.read(body(as(root, postJson(organisation() + "/invoices", Map.of("planId", plan,
                "cycle", "MONTHLY", "amount", "1000", "reason", "Annual terms"))).andExpect(status().isCreated())),
                "$.data.id");
        as(root, postJson(organisation() + "/invoices/" + invoice + "/payments", Map.of("reference", bank(),
                "amount", "1180.00", "failed", false, "method", "UPI", "paidOn", LocalDate.now().toString(),
                "notes", "Checked"))).andExpect(status().isCreated());
        return invoice;
    }

    private static String bank() {
        return "BANK-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private ResultActions credit(Session by, String invoice, String amount) throws Exception {
        return as(by, postJson(organisation() + "/invoices/" + invoice + "/credit-notes", Map.of("amount", amount,
                "reason", "Charged twice", "refundBy", "BANK", "reference", bank(),
                "refundedOn", LocalDate.now().minusDays(1).toString(), "endAccess", false)));
    }

    private ResultActions decide(Session by, String approval, String decision) throws Exception {
        return as(by, postJson(CC + "/approvals/" + approval + "/decision", Map.of("decision", decision,
                "note", "Checked the statement")));
    }

    private int creditNotes() throws Exception {
        return JsonPath.read(body(as(root, get(organisation() + "/credit-notes"))), "$.data.length()");
    }

    private void setLimit(Session by, String amount, int expected) throws Exception {
        long version = ((Number) JsonPath.read(body(as(root, get(PLATFORM + "/refund-limit"))), "$.data.version"))
                .longValue();
        as(by, put(PLATFORM + "/refund-limit").contentType("application/json").content(text(Map.of("version", version,
                "amount", amount, "reason", "Finance policy")))).andExpect(status().is(expected));
    }

    @Test
    void aCreditNoteAboveTheLimitWaitsForAnotherBillingAdmin() throws Exception {
        setLimit(billing, "500", 403);
        setLimit(root, "500", 200);
        as(billing, get(PLATFORM + "/refund-limit")).andExpect(jsonPath("$.data.amount").value(500.0));
        String invoice = paidInvoice();

        // Within the limit: at once.
        credit(billing, invoice, "100").andExpect(status().isCreated());
        // Above it: held, one at a time.
        String held = body(credit(billing, invoice, "600").andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.approval").value(Matchers.startsWith("A-")))
                .andExpect(jsonPath("$.data.summary").value(Matchers.startsWith("Credit note of 600"))));
        String approval = JsonPath.read(held, "$.data.approvalId");
        credit(billing, invoice, "700").andExpect(status().isConflict());
        assertThat(creditNotes()).isEqualTo(1);
        as(billing, get(PLATFORM + "/held-actions?tenantId=" + owner.tenantId())).andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].status").value("WAITING"))
                .andExpect(jsonPath("$.data[0].approval").value(JsonPath.<String>read(held, "$.data.approval")));

        // Not for whoever asked; done as soon as someone else approves.
        decide(billing, approval, "APPROVED").andExpect(status().isForbidden());
        decide(root, approval, "APPROVED").andExpect(status().isOk());
        assertThat(creditNotes()).isEqualTo(2);
        as(billing, get(PLATFORM + "/held-actions?tenantId=" + owner.tenantId()))
                .andExpect(jsonPath("$.data[0].status").value("DONE"))
                .andExpect(jsonPath("$.data[0].result").value(Matchers.startsWith("Issued credit note CN-")));

        // Refused: nothing happens.
        String again = JsonPath.read(body(credit(billing, invoice, "550").andExpect(status().isAccepted())),
                "$.data.approvalId");
        decide(root, again, "REJECTED").andExpect(status().isOk());
        assertThat(creditNotes()).isEqualTo(2);
        as(billing, get(PLATFORM + "/held-actions?tenantId=" + owner.tenantId()))
                .andExpect(jsonPath("$.data[0].status").value("REFUSED"));
    }

    @Test
    void aChangeToAPlanInUseWaitsAndIsToldWhenItCanNoLongerBeDone() throws Exception {
        String id = asDatabaseSuperuser().queryForObject("SELECT plan_id::text FROM subscriptions WHERE tenant_id = ?",
                String.class, owner.tenantId());
        // New organisations share this plan, so a change another test left waiting is set aside.
        asDatabaseSuperuser().update("UPDATE control_center.held_actions SET status = 'WITHDRAWN', resolved_at = now() "
                + "WHERE subject_id = ?::uuid AND status = 'WAITING'", id);
        Map<String, Object> edit = new HashMap<>(JsonPath.<List<Map<String, Object>>>read(
                body(as(root, get(PLATFORM + "/plans"))), "$.data[?(@.id == '" + id + "')]").getFirst());
        String was = (String) edit.get("description");
        edit.put("description", "Reviewed " + UUID.randomUUID());
        edit.put("reason", "Annual review");
        String held = body(as(billing, put(PLATFORM + "/plans/" + id).contentType("application/json")
                .content(text(edit))).andExpect(status().isAccepted()));
        assertThat(asDatabaseSuperuser().queryForObject("SELECT description FROM subscription_plans WHERE id = ?::uuid",
                String.class, id)).isEqualTo(was);
        decide(root, JsonPath.read(held, "$.data.approvalId"), "APPROVED").andExpect(status().isOk());
        assertThat(asDatabaseSuperuser().queryForObject("SELECT description FROM subscription_plans WHERE id = ?::uuid",
                String.class, id)).isEqualTo(edit.get("description"));

        // Approved after the plan changed meanwhile: not done, and whoever asked is told.
        edit.put("description", "Stale " + UUID.randomUUID());
        edit.put("version", asDatabaseSuperuser().queryForObject("SELECT version FROM subscription_plans WHERE id = ?::uuid",
                Long.class, id));
        String stale = body(as(billing, put(PLATFORM + "/plans/" + id).contentType("application/json")
                .content(text(edit))).andExpect(status().isAccepted()));
        asDatabaseSuperuser().update("UPDATE subscription_plans SET version = version + 1 WHERE id = ?::uuid", id);
        decide(root, JsonPath.read(stale, "$.data.approvalId"), "APPROVED").andExpect(status().isOk());
        as(billing, get(PLATFORM + "/held-actions")).andExpect(jsonPath("$.data[0].status").value("FAILED"));
        assertThat(asDatabaseSuperuser().queryForList("SELECT n.type FROM control_center.notifications n "
                + "JOIN control_center.employees e ON e.id = n.employee_id WHERE e.user_id = ? "
                + "AND n.type = 'HELD_ACTION_FAILED'", String.class, billing.userId())).hasSize(1);
    }
}
