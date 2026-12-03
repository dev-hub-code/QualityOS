package com.qualityos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

/**
 * SLA automation: a ticket warns before it misses a target, a missed one is escalated, an escalation nobody sees goes
 * a level up, and a task reminds whoever has it before it is due.
 */
class ControlCenterSlaAutomationIT extends AbstractIntegrationTest {

    private static final String CC = "/api/v1/control-center";
    private static final String DESK = CC + "/support";

    private Session root;
    private Session customer;
    private Session engineer;
    private Session lead;
    private Session head;

    @BeforeEach
    void setUp() throws Exception {
        // Each test starts from the default thresholds, whatever another changed.
        asDatabaseSuperuser().update("UPDATE control_center.sla_policies SET warn_percent = 75, escalate_after_minutes = 0, "
                + "escalate_again_hours = 24");
        root = operator("SUPER_ADMIN");
        customer = register();
        engineer = operator("SUPPORT_ENGINEER");
        lead = operator("SUPPORT_MANAGER");
        head = operator("SUPPORT_MANAGER");
        // engineer reports to lead, who reports to head.
        asDatabaseSuperuser().update("UPDATE control_center.employees SET manager_id = ?::uuid WHERE id = ?::uuid",
                employeeOf(lead), employeeOf(engineer));
        asDatabaseSuperuser().update("UPDATE control_center.employees SET manager_id = ?::uuid WHERE id = ?::uuid",
                employeeOf(head), employeeOf(lead));
    }

    private Session operator(String role) throws Exception {
        Session session = register();
        makeOperator(session, role);
        return session;
    }

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString();
    }

    private String employeeOf(Session session) {
        return asDatabaseSuperuser().queryForObject(
                "SELECT id::text FROM control_center.employees WHERE user_id = ?", String.class, session.userId());
    }

    private String raise() throws Exception {
        String id = JsonPath.read(body(as(customer, postJson("/api/v1/support/tickets",
                Map.of("subject", "Printer " + UUID.randomUUID(), "message", "Please help.")))
                .andExpect(status().isCreated())), "$.data.id");
        // Nothing owed from before this test: the clocks start now.
        asDatabaseSuperuser().update("UPDATE control_center.ticket_sla SET first_response_warned_at = NULL, "
                + "resolution_warned_at = now() WHERE ticket_id = ?::uuid", id);
        return id;
    }

    private void take(Session by, String ticket) throws Exception {
        as(by, put(DESK + "/tickets/" + ticket + "/assignee").contentType("application/json")
                .content(json.writeValueAsString(Map.of("employeeId", employeeOf(by))))).andExpect(status().isOk());
    }

    private int notices(Session to, String type, String link) {
        return asDatabaseSuperuser().queryForObject("""
                SELECT count(*) FROM control_center.notifications n JOIN control_center.employees e ON e.id = n.employee_id
                WHERE e.user_id = ? AND n.type = ? AND n.link LIKE ?
                """, Integer.class, to.userId(), type, "%" + link);
    }

    private List<Map<String, Object>> escalations(String ticket) {
        return asDatabaseSuperuser().queryForList("""
                SELECT x.id::text AS id, x.level, e.user_id AS to_user, x.previous_id
                FROM control_center.escalations x LEFT JOIN control_center.employees e ON e.id = x.escalated_to
                WHERE x.ticket_id = ?::uuid ORDER BY x.level
                """, ticket);
    }

    private void runJobs() {
        asDatabaseSuperuser().queryForObject("SELECT control_center.sla_breaches_due()", Integer.class);
        asDatabaseSuperuser().queryForObject("SELECT control_center.escalate_due()", Integer.class);
    }

    @Test
    void aTicketWarnsOnceBeforeItMissesItsFirstResponse() throws Exception {
        String ticket = raise();
        take(engineer, ticket);
        runJobs();
        assertThat(notices(engineer, "TICKET_SLA_AT_RISK", ticket)).isZero();

        // A few working minutes left of a target, well under a quarter of it.
        asDatabaseSuperuser().update("UPDATE control_center.ticket_sla SET first_response_due = "
                + "control_center.business_add(now(), 5) WHERE ticket_id = ?::uuid", ticket);
        runJobs();
        runJobs();
        assertThat(notices(engineer, "TICKET_SLA_AT_RISK", ticket)).isOne();
        assertThat(notices(lead, "TICKET_SLA_AT_RISK", ticket)).isZero();
        assertThat(asDatabaseSuperuser().queryForList(
                "SELECT kind FROM control_center.ticket_activity WHERE ticket_id = ?::uuid", String.class, ticket))
                .contains("FIRST_RESPONSE_AT_RISK");
    }

    @Test
    void aTicketNobodyHasWarnsWhoeverGivesTicketsOut() throws Exception {
        String ticket = raise();
        asDatabaseSuperuser().update("UPDATE control_center.ticket_sla SET first_response_due = "
                + "control_center.business_add(now(), 5) WHERE ticket_id = ?::uuid", ticket);
        runJobs();
        assertThat(notices(lead, "TICKET_SLA_AT_RISK", ticket)).isOne();
        assertThat(notices(engineer, "TICKET_SLA_AT_RISK", ticket)).isZero();
    }

    @Test
    void aMissedTicketIsEscalatedAndGoesALevelUpWhenNotSeen() throws Exception {
        String ticket = raise();
        take(engineer, ticket);
        asDatabaseSuperuser().update("UPDATE control_center.ticket_sla SET first_response_due = now() - interval '1 minute' "
                + "WHERE ticket_id = ?::uuid", ticket);
        runJobs();
        runJobs();

        List<Map<String, Object>> chain = escalations(ticket);
        assertThat(chain).hasSize(1);
        assertThat(chain.getFirst().get("to_user")).isEqualTo(lead.userId());
        assertThat(notices(lead, "ESCALATED", ticket)).isOne();
        as(lead, get(CC + "/escalations?view=MINE&open=true")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[?(@.ticketId=='" + ticket + "')].subject", Matchers.contains("TICKET")))
                .andExpect(jsonPath("$.data.items[?(@.ticketId=='" + ticket + "')].level", Matchers.contains(1)));

        // Not seen within the priority's hours: up to the lead's manager, once.
        asDatabaseSuperuser().update("UPDATE control_center.escalations SET escalated_at = now() - interval '25 hours' "
                + "WHERE ticket_id = ?::uuid", ticket);
        runJobs();
        runJobs();
        chain = escalations(ticket);
        assertThat(chain).hasSize(2);
        assertThat(chain.get(1)).containsEntry("level", 2).containsEntry("to_user", head.userId())
                .containsEntry("previous_id", UUID.fromString((String) chain.getFirst().get("id")));
        assertThat(asDatabaseSuperuser().queryForObject("""
                SELECT body FROM control_center.notifications n JOIN control_center.employees e ON e.id = n.employee_id
                WHERE e.user_id = ? AND n.type = 'ESCALATED' AND n.link LIKE ?
                """, String.class, head.userId(), "%" + ticket)).contains("did not mark it seen in time");

        // Seen, it stops; head has no manager anyway, so there is no third level.
        as(head, postJson(CC + "/escalations/" + chain.get(1).get("id") + "/acknowledge", Map.of()))
                .andExpect(status().is2xxSuccessful());
        asDatabaseSuperuser().update("UPDATE control_center.escalations SET escalated_at = now() - interval '50 hours' "
                + "WHERE ticket_id = ?::uuid", ticket);
        runJobs();
        assertThat(escalations(ticket)).hasSize(2);
    }

    @Test
    void aResolvedTicketIsNotEscalatedAndNeverIsWhenThePolicySaysSo() throws Exception {
        Map<String, Object> medium = asDatabaseSuperuser().queryForMap(
                "SELECT version, escalate_after_minutes FROM control_center.sla_policies WHERE priority = 'MEDIUM'");
        String ticket = raise();
        take(engineer, ticket);
        Map<String, Object> request = new HashMap<>(Map.of("version", medium.get("version"), "firstResponseMinutes", 540,
                "resolutionMinutes", 2700, "warnPercent", 75, "reason", "Never escalate medium"));
        as(lead, put(DESK + "/sla-policies/MEDIUM").contentType("application/json")
                .content(json.writeValueAsString(request))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.priority=='MEDIUM')].escalateAfterMinutes", Matchers.contains((Object) null)));
        try {
            asDatabaseSuperuser().update("UPDATE control_center.ticket_sla SET first_response_due = now() - interval '1 minute' "
                    + "WHERE ticket_id = ?::uuid", ticket);
            runJobs();
            assertThat(escalations(ticket)).isEmpty();
        } finally {
            asDatabaseSuperuser().update("UPDATE control_center.sla_policies SET escalate_after_minutes = 0 "
                    + "WHERE priority = 'MEDIUM'");
        }
        asDatabaseSuperuser().update("UPDATE support_tickets SET status = 'RESOLVED' WHERE id = ?::uuid", ticket);
        runJobs();
        assertThat(escalations(ticket)).isEmpty();
    }

    @Test
    void supportSetsItsThresholdsWithinBounds() throws Exception {
        long version = asDatabaseSuperuser().queryForObject(
                "SELECT version FROM control_center.sla_policies WHERE priority = 'LOW'", Long.class);
        Map<String, Object> request = new HashMap<>(Map.of("version", version, "firstResponseMinutes", 1080,
                "resolutionMinutes", 5400, "warnPercent", 40, "escalateAfterMinutes", 60, "escalateAgainHours", 8,
                "reason", "Tighter"));
        as(lead, put(DESK + "/sla-policies/LOW").contentType("application/json").content(json.writeValueAsString(request)))
                .andExpect(status().isBadRequest());
        request.put("warnPercent", 80);
        as(engineer, put(DESK + "/sla-policies/LOW").contentType("application/json").content(json.writeValueAsString(request)))
                .andExpect(status().isForbidden());
        as(lead, put(DESK + "/sla-policies/LOW").contentType("application/json").content(json.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.priority=='LOW')].warnPercent", Matchers.contains(80)))
                .andExpect(jsonPath("$.data[?(@.priority=='LOW')].escalateAgainHours", Matchers.contains(8)));
        assertThat(asDatabaseSuperuser().queryForObject("""
                SELECT new_state ->> 'warnPercent' FROM control_center.audit_events
                WHERE action = 'SLA_POLICY_CHANGED' AND entity_id = 'LOW' ORDER BY occurred_at DESC LIMIT 1
                """, String.class)).isEqualTo("80");
        asDatabaseSuperuser().update("UPDATE control_center.sla_policies SET warn_percent = 75, escalate_after_minutes = 0, "
                + "escalate_again_hours = 24 WHERE priority = 'LOW'");
    }

    @Test
    void anEscalationRuleCanSendItALevelUp() throws Exception {
        Map<String, Object> rule = asDatabaseSuperuser().queryForMap(
                "SELECT id::text AS id, version, after_hours FROM control_center.escalation_rules "
                        + "WHERE subject = 'TASK' AND department_id IS NULL");
        String path = CC + "/escalation-rules/" + rule.get("id");
        Map<String, Object> change = new HashMap<>(Map.of("version", rule.get("version"), "afterHours", rule.get("after_hours"),
                "againAfterHours", 900, "active", true, "reason", "Up a level"));
        as(root, put(path).contentType("application/json").content(json.writeValueAsString(change)))
                .andExpect(status().isBadRequest());
        change.put("againAfterHours", 12);
        try {
            as(root, put(path).contentType("application/json").content(json.writeValueAsString(change)))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.againAfterHours").value(12));
        } finally {
            asDatabaseSuperuser().update("UPDATE control_center.escalation_rules SET again_after_hours = NULL WHERE id = ?::uuid",
                    rule.get("id"));
        }
    }

    @Test
    void aTaskRemindsWhoeverHasItTheDayBeforeAndOnTheDay() throws Exception {
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Kolkata"));
        String task = JsonPath.read(body(as(lead, postJson(CC + "/tasks", Map.of("title", "Renew " + UUID.randomUUID(),
                "dueOn", today.plusDays(1).toString(), "assigneeIds", List.of(employeeOf(engineer)))))
                .andExpect(status().isCreated())), "$.data.id");
        String morning = "SELECT control_center.task_reminders_due("
                + "((now() AT TIME ZONE 'Asia/Kolkata')::date + time '%s') AT TIME ZONE 'Asia/Kolkata')";

        asDatabaseSuperuser().queryForObject(morning.formatted("08:30"), Integer.class);
        assertThat(notices(engineer, "TASK_DUE_SOON", task)).isZero();
        asDatabaseSuperuser().queryForObject(morning.formatted("09:05"), Integer.class);
        asDatabaseSuperuser().queryForObject(morning.formatted("15:00"), Integer.class);
        assertThat(notices(engineer, "TASK_DUE_SOON", task)).isOne();
        assertThat(notices(lead, "TASK_DUE_SOON", task)).isZero();

        // Due today now: reminded again, once.
        asDatabaseSuperuser().update("UPDATE control_center.tasks SET due_on = ? WHERE id = ?::uuid", today, task);
        asDatabaseSuperuser().queryForObject(morning.formatted("10:00"), Integer.class);
        asDatabaseSuperuser().queryForObject(morning.formatted("11:00"), Integer.class);
        assertThat(notices(engineer, "TASK_DUE_SOON", task)).isEqualTo(2);
        assertThat(asDatabaseSuperuser().queryForList(
                "SELECT kind FROM control_center.task_reminders WHERE task_id = ?::uuid ORDER BY kind", String.class, task))
                .containsExactly("DAY_BEFORE", "DUE_DAY");
    }
}
