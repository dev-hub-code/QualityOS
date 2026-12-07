package com.qualityos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

/** Slice 6e: a customer rates a resolved request 1 to 5, Support sees it, and it counts in the dataset and measures. */
class TicketCsatIT extends AbstractIntegrationTest {

    private static final String CUSTOMER = "/api/v1/support/tickets";
    private static final String CONSOLE = "/api/v1/platform/support/tickets";
    private static final String DESK = "/api/v1/control-center/support/tickets";

    private Session customer;
    private Session engineer;
    private Session lead;
    private Session finance;

    @BeforeEach
    void setUp() throws Exception {
        customer = register();
        engineer = operator("SUPPORT_ENGINEER");
        lead = operator("SUPPORT_MANAGER");
        finance = operator("BILLING_ADMIN");
    }

    private Session operator(String role) throws Exception {
        Session session = register();
        makeOperator(session, role);
        return session;
    }

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString();
    }

    private String raise() throws Exception {
        return JsonPath.read(body(as(customer, postJson(CUSTOMER,
                Map.of("subject", "Export fails " + UUID.randomUUID(), "message", "Please help.")))
                .andExpect(status().isCreated())), "$.data.id");
    }

    private void take(String ticket) throws Exception {
        String employee = asDatabaseSuperuser().queryForObject(
                "SELECT id::text FROM control_center.employees WHERE user_id = ?", String.class, engineer.userId());
        as(engineer, put(DESK + "/" + ticket + "/assignee").contentType("application/json")
                .content(json.writeValueAsString(Map.of("employeeId", employee)))).andExpect(status().isOk());
    }

    private void resolve(String ticket) throws Exception {
        long version = ((Number) JsonPath.read(body(as(engineer, get(DESK + "/" + ticket))), "$.data.version")).longValue();
        as(engineer, put(CONSOLE + "/" + ticket + "/status").contentType("application/json")
                .content(json.writeValueAsString(Map.of("status", "RESOLVED", "version", version))))
                .andExpect(status().isNoContent());
    }

    private ResultActions rate(String ticket, int score, String comment) throws Exception {
        Map<String, Object> request = comment == null ? Map.of("score", score) : Map.of("score", score, "comment", comment);
        return as(customer, put(CUSTOMER + "/" + ticket + "/rating").contentType("application/json")
                .content(json.writeValueAsString(request)));
    }

    private int notices(Session to, String ticket) {
        return asDatabaseSuperuser().queryForObject("""
                SELECT count(*)::int FROM control_center.notifications n
                JOIN control_center.employees e ON e.id = n.employee_id
                WHERE e.user_id = ? AND n.type = 'TICKET_POOR_RATING' AND n.link = ?""", Integer.class, to.userId(),
                "/platform/support/tickets/" + ticket);
    }

    @Test
    void aResolvedRequestIsRatedAndAPoorRatingTellsWhoHadItAndTheLeads() throws Exception {
        String ticket = raise();
        take(ticket);
        // Not before it is resolved.
        as(customer, get(CUSTOMER + "/" + ticket + "/rating")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.canRate").value(false)).andExpect(jsonPath("$.data.score").isEmpty());
        rate(ticket, 4, null).andExpect(status().isUnprocessableContent());

        resolve(ticket);
        // The resolution notice asks for a rating.
        assertThat(asDatabaseSuperuser().queryForObject(
                "SELECT count(*)::int FROM notifications WHERE user_id = ? AND body LIKE '%Rate it from 1 to 5%'",
                Integer.class, customer.userId())).isEqualTo(1);
        rate(ticket, 0, null).andExpect(status().isBadRequest());
        rate(ticket, 2, "Took a week to answer").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.score").value(2)).andExpect(jsonPath("$.data.canRate").value(true))
                .andExpect(jsonPath("$.data.comment").value("Took a week to answer"));
        assertThat(notices(engineer, ticket)).isEqualTo(1);
        assertThat(notices(lead, ticket)).isEqualTo(1);
        assertThat(notices(finance, ticket)).isZero();
        // Still poor: nobody is told again.
        rate(ticket, 1, "Still unhappy").andExpect(status().isOk());
        assertThat(notices(lead, ticket)).isEqualTo(1);

        // Support sees it on the ticket; others who may not see Support do not.
        as(engineer, get(DESK + "/" + ticket + "/rating")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.score").value(1)).andExpect(jsonPath("$.data.comment").value("Still unhappy"));
        as(finance, get(DESK + "/" + ticket + "/rating")).andExpect(status().isForbidden());
        assertThat(asDatabaseSuperuser().queryForObject(
                "SELECT count(*)::int FROM audit_logs WHERE tenant_id = ? AND action = 'SUPPORT_TICKET_RATED'",
                Integer.class, customer.tenantId())).isEqualTo(2);

        // After 14 days it is kept as given.
        asDatabaseSuperuser().update("UPDATE control_center.ticket_sla SET resolved_at = now() - interval '15 days' "
                + "WHERE ticket_id = ?::uuid", ticket);
        as(customer, get(CUSTOMER + "/" + ticket + "/rating")).andExpect(jsonPath("$.data.canRate").value(false));
        rate(ticket, 5, null).andExpect(status().isUnprocessableContent());

        // Someone else's request is not found.
        Session stranger = register();
        as(stranger, get(CUSTOMER + "/" + ticket + "/rating")).andExpect(status().isNotFound());
    }

    @Test
    void ratingsCountInTheSupportDatasetAndSupportsPerformance() throws Exception {
        String good = raise();
        resolve(good);
        rate(good, 5, "Quick and clear").andExpect(status().isOk());
        assertThat(notices(lead, good)).isZero();

        LocalDate today = LocalDate.now(ZoneId.of("Asia/Kolkata"));
        String number = asDatabaseSuperuser().queryForObject(
                "SELECT number FROM control_center.ticket_details WHERE ticket_id = ?::uuid", String.class, good);
        Map<String, Object> row = asDatabaseSuperuser().queryForMap("""
                SELECT r ->> 'rating' AS rating, r ->> 'ratingComment' AS comment
                FROM control_center.ds_support(?, ?) r WHERE r ->> 'ticket' = ?""", today, today, number);
        assertThat(row).containsEntry("rating", "5").containsEntry("comment", "Quick and clear");

        Map<String, Object> expected = asDatabaseSuperuser().queryForMap("""
                SELECT count(*) AS n, round(100.0 * count(*) FILTER (WHERE score >= 4) / count(*), 1) AS share
                FROM control_center.ticket_ratings
                WHERE rated_at >= date_trunc('month', now() AT TIME ZONE 'Asia/Kolkata') AT TIME ZONE 'Asia/Kolkata'""");
        Map<String, Object> measured = asDatabaseSuperuser().queryForMap("""
                SELECT value, basis FROM control_center.performance_compute(?) WHERE measure_code = 'SATISFIED'""", today);
        assertThat((BigDecimal) measured.get("value")).isEqualByComparingTo((BigDecimal) expected.get("share"));
        assertThat(((Number) measured.get("basis")).longValue()).isEqualTo(((Number) expected.get("n")).longValue());
    }
}
