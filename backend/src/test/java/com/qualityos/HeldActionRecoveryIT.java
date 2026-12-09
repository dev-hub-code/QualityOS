package com.qualityos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.qualityos.subscription.service.HeldActions;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;

/**
 * An approved refund, credit note or plan change is carried out even when the application stops between the approval
 * and the action, or part-way through it, and it is never carried out twice (independent audit, QOS-001 and QOS-012).
 * Stopping is played by approving in the database, where the application never hears of it, and by putting an action
 * back as it would be had the application stopped before marking it done.
 */
class HeldActionRecoveryIT extends AbstractIntegrationTest {

    private static final String PLATFORM = "/api/v1/platform";

    @Autowired
    private HeldActions held;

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
        asDatabaseSuperuser().update("UPDATE control_center.money_approval_settings SET refund_limit = 500");
    }

    @AfterEach
    void restoreTheLimit() {
        asDatabaseSuperuser().update("UPDATE control_center.money_approval_settings SET refund_limit = 25000");
    }

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString();
    }

    private String organisation() {
        return PLATFORM + "/organisations/" + owner.tenantId();
    }

    private static String bank() {
        return "BANK-" + UUID.randomUUID().toString().substring(0, 8);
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

    /** Approved, and the application stops before it hears of it. */
    private void approveAndStop(Session by, String approval) {
        String outcome = inTransactionAs(by.tenantId(), by.userId(), () -> jdbc.queryForObject(
                "SELECT control_center.approval_decide(?::uuid, 'APPROVED', 'Checked')", String.class, approval));
        assertThat(outcome).isNotBlank();
    }

    private Map<String, Object> action(String approval) {
        return asDatabaseSuperuser().queryForMap("SELECT id, status, result, attempts, done_ref "
                + "FROM control_center.held_actions WHERE request_id = ?::uuid", approval);
    }

    /** As it is left when the application stops after the action made its change, before it was marked done. */
    private void stoppedPartWay(String approval) {
        asDatabaseSuperuser().update("UPDATE control_center.held_actions SET status = 'WAITING', result = NULL, "
                + "resolved_at = NULL, claimed_until = now() - interval '1 minute' WHERE request_id = ?::uuid", approval);
    }

    private int creditNotes() {
        return asDatabaseSuperuser().queryForObject("SELECT count(*)::int FROM credit_notes WHERE tenant_id = ?",
                Integer.class, owner.tenantId());
    }

    @Test
    void aCreditNoteApprovedJustBeforeAStopIsIssuedByTheJobAndOnlyOnce() throws Exception {
        String invoice = paidInvoice();
        String approval = JsonPath.read(body(as(billing, postJson(organisation() + "/invoices/" + invoice
                + "/credit-notes", Map.of("amount", "600", "reason", "Charged twice", "refundBy", "BANK",
                "reference", bank(), "refundedOn", LocalDate.now().minusDays(1).toString(), "endAccess", false)))
                .andExpect(status().isAccepted())), "$.data.approvalId");

        approveAndStop(root, approval);
        assertThat(creditNotes()).isZero();
        assertThat(action(approval)).containsEntry("status", "WAITING");

        held.carryOutDue();
        assertThat(creditNotes()).isEqualTo(1);
        Map<String, Object> done = action(approval);
        assertThat(done).containsEntry("status", "DONE").containsEntry("attempts", 1);
        assertThat((String) done.get("result")).startsWith("Issued credit note CN-");

        // Stopped after the credit note was made, before it was marked done: taken up again, and not made twice.
        stoppedPartWay(approval);
        held.carryOutDue();
        assertThat(creditNotes()).isEqualTo(1);
        assertThat(action(approval)).containsEntry("status", "DONE").containsEntry("result", done.get("result"))
                .containsEntry("attempts", 2);

        // While another runner has it, nobody else takes it.
        asDatabaseSuperuser().update("UPDATE control_center.held_actions SET status = 'WAITING', result = NULL, "
                + "resolved_at = NULL, claimed_until = now() + interval '5 minutes' WHERE request_id = ?::uuid", approval);
        held.carryOutDue();
        assertThat(action(approval)).containsEntry("status", "WAITING").containsEntry("attempts", 2);
        asDatabaseSuperuser().update("UPDATE control_center.held_actions SET status = 'DONE', resolved_at = now(), "
                + "claimed_until = NULL WHERE request_id = ?::uuid", approval);
    }

    @Test
    void aPlanChangeTakenUpAgainIsNotRefusedAsStale() throws Exception {
        String id = asDatabaseSuperuser().queryForObject("SELECT plan_id::text FROM subscriptions WHERE tenant_id = ?",
                String.class, owner.tenantId());
        asDatabaseSuperuser().update("UPDATE control_center.held_actions SET status = 'WITHDRAWN', resolved_at = now() "
                + "WHERE subject_id = ?::uuid AND status = 'WAITING'", id);
        Map<String, Object> edit = new HashMap<>(JsonPath.<List<Map<String, Object>>>read(
                body(as(root, get(PLATFORM + "/plans"))), "$.data[?(@.id == '" + id + "')]").getFirst());
        String description = "Recovered " + UUID.randomUUID();
        edit.put("description", description);
        edit.put("reason", "Annual review");
        String approval = JsonPath.read(body(as(billing, put(PLATFORM + "/plans/" + id).contentType("application/json")
                .content(json.writeValueAsString(edit))).andExpect(status().isAccepted())), "$.data.approvalId");

        approveAndStop(root, approval);
        held.carryOutDue();
        long version = asDatabaseSuperuser().queryForObject("SELECT version FROM subscription_plans WHERE id = ?::uuid",
                Long.class, id);
        assertThat(action(approval)).containsEntry("status", "DONE").containsEntry("done_ref", id);

        // Its version has moved on because of this very change; run again, it is done, not stale.
        stoppedPartWay(approval);
        held.carryOutDue();
        assertThat(action(approval)).containsEntry("status", "DONE");
        assertThat(asDatabaseSuperuser().queryForObject("SELECT version FROM subscription_plans WHERE id = ?::uuid",
                Long.class, id)).isEqualTo(version);
        assertThat(asDatabaseSuperuser().queryForObject("SELECT description FROM subscription_plans WHERE id = ?::uuid",
                String.class, id)).isEqualTo(description);
    }

    @Test
    void oneThatKeepsStoppingIsGivenUpAndWhoeverAskedIsTold() throws Exception {
        String invoice = paidInvoice();
        String approval = JsonPath.read(body(as(billing, postJson(organisation() + "/invoices/" + invoice
                + "/credit-notes", Map.of("amount", "700", "reason", "Charged twice", "refundBy", "BANK",
                "reference", bank(), "refundedOn", LocalDate.now().minusDays(1).toString(), "endAccess", false)))
                .andExpect(status().isAccepted())), "$.data.approvalId");
        approveAndStop(root, approval);
        asDatabaseSuperuser().update("UPDATE control_center.held_actions SET attempts = 3, "
                + "claimed_until = now() - interval '1 minute' WHERE request_id = ?::uuid", approval);

        held.carryOutDue();
        assertThat(creditNotes()).isZero();
        assertThat(action(approval)).containsEntry("status", "FAILED")
                .containsEntry("result", "Stopped part-way 3 times. Nothing was changed.");
        assertThat(asDatabaseSuperuser().queryForList("SELECT n.title FROM control_center.notifications n "
                + "JOIN control_center.employees e ON e.id = n.employee_id WHERE e.user_id = ? "
                + "AND n.type = 'HELD_ACTION_FAILED'", String.class, billing.userId()))
                .singleElement().asString().startsWith("Approved, but not done: Credit note of 700");
        assertThat(asDatabaseSuperuser().queryForObject("SELECT actor_id::text FROM control_center.audit_events "
                + "WHERE action = 'HELD_ACTION_FAILED' AND entity_id = ?", String.class,
                action(approval).get("id").toString())).isEqualTo("00000000-0000-0000-0000-000000000000");
    }
}
