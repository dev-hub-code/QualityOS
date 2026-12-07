package com.qualityos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.qualityos.controlcenter.service.SupportDeskService;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;

/** Slice 3a: the support desk beside customers' tickets, its clocks in business time, and who may do what. */
class ControlCenterSupportIT extends AbstractIntegrationTest {

    private static final String DESK = "/api/v1/control-center/support";
    private static final String CONSOLE = "/api/v1/platform/support/tickets";
    private static final String CUSTOMER = "/api/v1/support/tickets";

    @Autowired
    private SupportDeskService desk;

    private Session root;
    private Session customer;

    @BeforeEach
    void setUp() throws Exception {
        root = register();
        makeOperator(root, "SUPER_ADMIN");
        customer = register();
    }

    private static String text(Object value) {
        return new tools.jackson.databind.json.JsonMapper().writeValueAsString(value);
    }

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString();
    }

    private ResultActions putJson(Session by, String path, Object request) throws Exception {
        return as(by, put(path).contentType("application/json").content(text(request)));
    }

    private Session operator(String role) throws Exception {
        Session session = register();
        makeOperator(session, role);
        return session;
    }

    private String employeeOf(Session session) {
        return asDatabaseSuperuser().queryForObject(
                "SELECT id::text FROM control_center.employees WHERE user_id = ?", String.class, session.userId());
    }

    private String raise(String subject) throws Exception {
        return JsonPath.read(body(as(customer, postJson(CUSTOMER, Map.of("subject", subject, "message", "Please help.")))
                .andExpect(status().isCreated())), "$.data.id");
    }

    private Map<String, Object> ticket(Session by, String id) throws Exception {
        return JsonPath.read(body(as(by, get(DESK + "/tickets/" + id)).andExpect(status().isOk())), "$.data");
    }

    private Map<String, Object> clock(String id) {
        return asDatabaseSuperuser().queryForMap("SELECT * FROM control_center.ticket_sla WHERE ticket_id = ?::uuid", id);
    }

    /** What the database says p_minutes of working time after a moment is. */
    private Instant after(Object from, int minutes) {
        return asDatabaseSuperuser().queryForObject("SELECT control_center.business_add(?, ?)", Timestamp.class, from,
                minutes).toInstant();
    }

    private List<Map<String, Object>> told(Session session, String type) throws Exception {
        return JsonPath.read(body(as(session, get("/api/v1/control-center/notifications?size=100"))),
                "$.data.items[?(@.type=='" + type + "')]");
    }

    @Test
    void businessTimeSkipsEveningsWeekendsAndHolidays() {
        // Thursday 1 October 2026, 5 pm in India. Friday is Gandhi Jayanti, then a weekend: two working hours end at
        // 10 am on Monday.
        assertThat(asDatabaseSuperuser().queryForObject(
                "SELECT control_center.business_add(TIMESTAMPTZ '2026-10-01 17:00+05:30', 120)", Timestamp.class).toInstant())
                .isEqualTo(Instant.parse("2026-10-05T04:30:00Z"));
        // Started at night, it counts from the next morning.
        assertThat(asDatabaseSuperuser().queryForObject(
                "SELECT control_center.business_add(TIMESTAMPTZ '2026-10-05 22:00+05:30', 30)", Timestamp.class).toInstant())
                .isEqualTo(Instant.parse("2026-10-06T04:00:00Z"));
        assertThat(asDatabaseSuperuser().queryForObject("SELECT control_center.business_minutes("
                + "TIMESTAMPTZ '2026-10-01 17:00+05:30', TIMESTAMPTZ '2026-10-05 10:00+05:30')", Integer.class)).isEqualTo(120);
    }

    @Test
    void everyTicketGetsANumberAndClocksThatCustomersNeverSee() throws Exception {
        Session engineer = operator("SUPPORT_ENGINEER");
        String id = raise("Labels print blank " + UUID.randomUUID());
        Map<String, Object> seen = ticket(engineer, id);
        assertThat((String) seen.get("number")).matches("TK-\\d{6}");
        assertThat(seen).containsEntry("priority", "MEDIUM").containsEntry("category", "GENERAL").containsEntry("triaged", false);
        Map<String, Object> clock = clock(id);
        assertThat(Instant.parse((String) JsonPath.read(seen, "$.sla.firstResponseDue")))
                .isEqualTo(after(clock.get("started_at"), 540));
        assertThat(Instant.parse((String) JsonPath.read(seen, "$.sla.resolutionDue")))
                .isEqualTo(after(clock.get("started_at"), 2700));

        // The customer's own view is as it was.
        String theirs = body(as(customer, get(CUSTOMER + "/" + id)).andExpect(status().isOk()));
        assertThat(theirs).doesNotContain("TK-").doesNotContain("priority").doesNotContain("MEDIUM");

        // An internal note does not answer the customer; a reply does.
        as(engineer, postJson(CONSOLE + "/" + id + "/notes", Map.of("body", "Looking"))).andExpect(status().isNoContent());
        assertThat(clock(id).get("first_responded_at")).isNull();
        as(engineer, postJson(CONSOLE + "/" + id + "/notes", Map.of("body", "Which printer?", "toCustomer", true)))
                .andExpect(status().isNoContent());
        assertThat(clock(id).get("first_responded_at")).isNotNull();

        // One support opens has nobody to answer, so no first response clock.
        String subject = "Check their usage " + UUID.randomUUID();
        as(engineer, postJson(CONSOLE, Map.of("tenantId", customer.tenantId(), "subject", subject, "note", "Odd spike")))
                .andExpect(status().isNoContent());
        String internal = JsonPath.<List<String>>read(body(as(engineer, get(DESK + "/tickets").param("search", subject))),
                "$.data.items[*].id").getFirst();
        assertThat(JsonPath.<Object>read(ticket(engineer, internal), "$.sla.firstResponseDue")).isNull();

        Session nobody = operator("RECRUITER");
        as(nobody, get(DESK + "/tickets/" + id)).andExpect(status().isForbidden());
        as(customer, get(DESK + "/tickets")).andExpect(status().isForbidden());
    }

    @Test
    void triageSetsThePriorityAndThePriorityMovesTheTargets() throws Exception {
        Session engineer = operator("SUPPORT_ENGINEER");
        String id = raise("Everything is down " + UUID.randomUUID());
        Map<String, Object> request = Map.of("version", 0, "category", "BUG", "priority", "URGENT", "severity", "BLOCKER");
        putJson(engineer, DESK + "/tickets/" + id + "/triage", request).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.priority").value("URGENT"))
                .andExpect(jsonPath("$.data.categoryName").value("Something is broken"))
                .andExpect(jsonPath("$.data.triaged").value(true));
        Map<String, Object> clock = clock(id);
        assertThat(((Timestamp) clock.get("first_response_due")).toInstant()).isEqualTo(after(clock.get("started_at"), 60));
        assertThat(((Timestamp) clock.get("resolution_due")).toInstant()).isEqualTo(after(clock.get("started_at"), 540));

        putJson(engineer, DESK + "/tickets/" + id + "/triage", request).andExpect(status().isConflict());
        putJson(engineer, DESK + "/tickets/" + id + "/triage", Map.of("version", 1, "category", "NOPE", "priority", "LOW",
                "severity", "MINOR")).andExpect(status().isUnprocessableContent());
        putJson(engineer, DESK + "/tickets/" + id + "/triage", Map.of("version", 1, "category", "BUG", "priority", "SOON",
                "severity", "MINOR")).andExpect(status().isBadRequest());
        as(engineer, get(DESK + "/tickets/" + id + "/activity"))
                .andExpect(jsonPath("$.data[0].kind").value("TRIAGED"))
                .andExpect(jsonPath("$.data[0].detail.after.priority").value("URGENT"))
                .andExpect(jsonPath("$.data[0].detail.before.priority").value("MEDIUM"));
        Session auditor = operator("READ_ONLY_AUDITOR");
        putJson(auditor, DESK + "/tickets/" + id + "/triage", Map.of("version", 1, "category", "BUG", "priority", "LOW",
                "severity", "MINOR")).andExpect(status().isForbidden());
    }

    @Test
    void waitingForTheCustomerStopsTheResolutionClockUntilTheyReply() throws Exception {
        Session engineer = operator("SUPPORT_ENGINEER");
        String id = raise("Import fails " + UUID.randomUUID());
        Instant due = ((Timestamp) clock(id).get("resolution_due")).toInstant();
        putJson(engineer, CONSOLE + "/" + id + "/status", Map.of("status", "WAITING_FOR_CUSTOMER", "version", 0))
                .andExpect(status().isNoContent());
        assertThat(JsonPath.<Boolean>read(ticket(engineer, id), "$.sla.paused")).isTrue();

        // A week passes while it waits: about five working days, less any holiday.
        asDatabaseSuperuser().update("UPDATE control_center.ticket_sla SET paused_since = paused_since - INTERVAL '7 days' "
                + "WHERE ticket_id = ?::uuid", id);
        as(customer, postJson(CUSTOMER + "/" + id + "/replies", Map.of("body", "Here is the file."))).andExpect(status().isNoContent());
        Map<String, Object> clock = clock(id);
        assertThat(clock.get("paused_since")).isNull();
        assertThat((Integer) clock.get("paused_minutes")).isGreaterThanOrEqualTo(4 * 540 - 540);
        assertThat(((Timestamp) clock.get("resolution_due")).toInstant()).isAfter(due)
                .isEqualTo(after(clock.get("started_at"), 2700 + (Integer) clock.get("paused_minutes")));

        putJson(engineer, CONSOLE + "/" + id + "/status", Map.of("status", "RESOLVED", "version", 2))
                .andExpect(status().isNoContent());
        assertThat(clock(id).get("resolved_at")).isNotNull();
    }

    @Test
    void engineersTakeFreeTicketsAndLeadsGiveThemOut() throws Exception {
        Session first = operator("SUPPORT_ENGINEER");
        Session second = operator("SUPPORT_ENGINEER");
        Session lead = operator("SENIOR_SUPPORT_ENGINEER");
        Session recruiter = operator("RECRUITER");
        String id = raise("Cannot sign in " + UUID.randomUUID());
        String path = DESK + "/tickets/" + id + "/assignee";

        putJson(first, path, Map.of("employeeId", employeeOf(first))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.assigneeId").value(employeeOf(first)));
        putJson(second, path, Map.of("employeeId", employeeOf(second))).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.message").value(org.hamcrest.Matchers.containsString("support leads")));
        as(first, get(DESK + "/tickets?view=MINE")).andExpect(jsonPath("$.data.items[?(@.id=='" + id + "')]").isNotEmpty());
        as(second, get(DESK + "/tickets?view=MINE")).andExpect(jsonPath("$.data.items[?(@.id=='" + id + "')]").isEmpty());

        putJson(lead, path, Map.of("employeeId", employeeOf(recruiter))).andExpect(status().isUnprocessableContent());
        putJson(lead, path, Map.of("employeeId", employeeOf(second))).andExpect(status().isOk());
        assertThat(told(second, "TICKET_ASSIGNED")).singleElement()
                .satisfies(notice -> assertThat(notice.get("link")).isEqualTo("/platform/support/tickets/" + id));
        assertThat(told(first, "TICKET_ASSIGNED")).isEmpty();
        as(lead, get(DESK + "/assignees")).andExpect(jsonPath("$.data[?(@.id=='" + employeeOf(second) + "')].openTickets")
                .value(org.hamcrest.Matchers.contains(1)));

        as(customer, postJson(CUSTOMER + "/" + id + "/replies", Map.of("body", "Still locked out."))).andExpect(status().isNoContent());
        assertThat(told(second, "TICKET_REPLIED")).singleElement();
        putJson(second, path, Map.of()).andExpect(status().isOk()).andExpect(jsonPath("$.data.assigneeId").isEmpty());
        as(second, get(DESK + "/tickets/" + id + "/activity"))
                .andExpect(jsonPath("$.data[*].kind").value(org.hamcrest.Matchers.contains("ASSIGNED", "ASSIGNED", "UNASSIGNED")));
    }

    @Test
    void aMissedTargetIsRecordedOnceAndTellsWhoeverHasItAndTheLeads() throws Exception {
        Session engineer = operator("SUPPORT_ENGINEER");
        Session lead = operator("SENIOR_SUPPORT_ENGINEER");
        String id = raise("Reports are slow " + UUID.randomUUID());
        putJson(engineer, DESK + "/tickets/" + id + "/assignee", Map.of("employeeId", employeeOf(engineer)))
                .andExpect(status().isOk());
        asDatabaseSuperuser().update("UPDATE control_center.ticket_sla SET first_response_due = now() - INTERVAL '1 minute' "
                + "WHERE ticket_id = ?::uuid", id);
        as(engineer, get(DESK + "/tickets/" + id)).andExpect(jsonPath("$.data.sla.firstResponseBreached").value(true));

        assertThat(desk.recordBreaches()).isPositive();
        desk.recordBreaches();
        assertThat(told(engineer, "TICKET_SLA_BREACHED")).singleElement()
                .satisfies(notice -> assertThat((String) notice.get("title")).endsWith(" missed its first response time"));
        assertThat(told(lead, "TICKET_SLA_BREACHED")).anySatisfy(notice ->
                assertThat(notice.get("link")).isEqualTo("/platform/support/tickets/" + id));
        as(engineer, get(DESK + "/tickets?breached=true&size=100"))
                .andExpect(jsonPath("$.data.items[?(@.id=='" + id + "')]").isNotEmpty());
        as(engineer, get(DESK + "/tickets/" + id + "/activity"))
                .andExpect(jsonPath("$.data[*].kind").value(org.hamcrest.Matchers.hasItem("FIRST_RESPONSE_BREACHED")));
    }

    @Test
    void onlyTheSupportManagerChangesServiceLevelsHoursAndHolidays() throws Exception {
        Session manager = operator("SUPPORT_MANAGER");
        Session lead = operator("SENIOR_SUPPORT_ENGINEER");
        Map<String, Object> low = JsonPath.<List<Map<String, Object>>>read(body(as(lead, get(DESK + "/sla-policies"))),
                "$.data[?(@.priority=='LOW')]").getFirst();
        int version = (Integer) low.get("version");
        putJson(lead, DESK + "/sla-policies/LOW", Map.of("version", version, "firstResponseMinutes", 600,
                "resolutionMinutes", 6000, "warnPercent", 75, "reason", "Slower")).andExpect(status().isForbidden());
        putJson(manager, DESK + "/sla-policies/LOW", Map.of("version", version, "firstResponseMinutes", 6000,
                "resolutionMinutes", 600, "warnPercent", 75, "reason", "Backwards")).andExpect(status().isUnprocessableContent());
        putJson(manager, DESK + "/sla-policies/LOW", Map.of("version", version, "firstResponseMinutes", 1200,
                "resolutionMinutes", 5400, "warnPercent", 75, "reason", "Slower start")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.priority=='LOW')].firstResponseMinutes").value(org.hamcrest.Matchers.contains(1200)));
        putJson(manager, DESK + "/sla-policies/LOW", Map.of("version", version, "firstResponseMinutes", 1080,
                "resolutionMinutes", 5400, "warnPercent", 75, "reason", "Again")).andExpect(status().isConflict());
        putJson(manager, DESK + "/sla-policies/LOW", Map.of("version", version + 1, "firstResponseMinutes", 1080,
                "resolutionMinutes", 5400, "warnPercent", 75, "reason", "Back")).andExpect(status().isOk());
        assertThat(asDatabaseSuperuser().queryForObject("SELECT count(*) FROM control_center.audit_events WHERE action = 'SLA_POLICY_CHANGED' "
                + "AND actor_id = ?", Long.class, manager.userId())).isEqualTo(2);

        String day = "2031-03-14";
        as(manager, postJson(DESK + "/holidays", Map.of("date", day, "name", "Holi", "reason", "Office closed")))
                .andExpect(status().isCreated());
        as(manager, postJson(DESK + "/holidays", Map.of("date", day, "name", "Holi", "reason", "Twice")))
                .andExpect(status().isConflict());
        as(lead, delete(DESK + "/holidays/" + day).param("reason", "Mine")).andExpect(status().isForbidden());
        as(manager, delete(DESK + "/holidays/" + day).param("reason", "Moved")).andExpect(status().isNoContent());
        as(manager, delete(DESK + "/holidays/" + day).param("reason", "Moved")).andExpect(status().isNotFound());

        List<Map<String, Object>> week = JsonPath.read(body(as(lead, get(DESK + "/hours"))), "$.data");
        assertThat(week).hasSize(5);
        putJson(manager, DESK + "/hours", Map.of("days", List.of(), "reason", "None")).andExpect(status().isBadRequest());
        putJson(manager, DESK + "/hours", Map.of("days", List.of(Map.of("weekday", 1, "opens", "18:00", "closes", "09:00")),
                "reason", "Backwards")).andExpect(status().isUnprocessableContent());
        putJson(manager, DESK + "/hours", Map.of("days", week, "reason", "Unchanged")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(5));
        // Every change reads back in the audit log.
        as(root, get("/api/v1/control-center/audit-logs").param("size", "5")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].action").value("SUPPORT_HOURS_CHANGED"))
                .andExpect(jsonPath("$.data.items[0].after.days.length()").value(5));
    }
}
