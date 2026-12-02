package com.qualityos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Slice 3d: incidents anyone reports, vulnerabilities with deadlines and accepted risk, and access reviews. */
class ControlCenterSecurityIT extends AbstractIntegrationTest {

    private static final String SECURITY = "/api/v1/control-center/security";
    private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Kolkata"));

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

    private int notices(String type, String link) {
        return asDatabaseSuperuser().queryForObject(
                "SELECT count(*) FROM control_center.notifications WHERE type = ? AND link = ?", Integer.class, type, link);
    }

    private int noticesTo(Session person, String type, String link) {
        return asDatabaseSuperuser().queryForObject("SELECT count(*) FROM control_center.notifications "
                + "WHERE type = ? AND link = ? AND employee_id = ?::uuid", Integer.class, type, link, employeeOf(person));
    }

    private int sweep() {
        return asDatabaseSuperuser().queryForObject("SELECT control_center.vulnerability_sweep()", Integer.class);
    }

    private Map<String, Object> vulnerability(Session by, String id) throws Exception {
        return JsonPath.read(body(as(by, get(SECURITY + "/vulnerabilities/" + id)).andExpect(status().isOk())),
                "$.data.vulnerability");
    }

    @Test
    void anyoneReportsAnIncidentAndOnlySecurityWorksAndClosesIt() throws Exception {
        Session reporter = operator("SUPPORT_ENGINEER");
        Session colleague = operator("SUPPORT_ENGINEER");
        Session engineer = operator("SECURITY_ENGINEER");
        Session senior = operator("SENIOR_SECURITY_ENGINEER");
        Session auditor = operator("READ_ONLY_AUDITOR");

        Map<String, Object> reported = JsonPath.read(body(as(reporter, postJson(SECURITY + "/incidents", Map.of(
                "title", "Laptop left on a train", "description", "Work laptop with the support console signed in.",
                "category", "LOST_DEVICE", "severity", "SEV2"))).andExpect(status().isCreated())), "$.data.incident");
        String id = (String) reported.get("id");
        String path = SECURITY + "/incidents/" + id;
        assertThat((String) reported.get("number")).startsWith("SI-");
        assertThat(notices("INCIDENT_REPORTED", "/platform/security/incidents/" + id)).isPositive();

        as(reporter, get(path)).andExpect(status().isOk()).andExpect(jsonPath("$.data.activity[0].kind").value("REPORTED"))
                .andExpect(jsonPath("$.data.mine").value(true));
        as(reporter, get(SECURITY + "/incidents?view=MINE")).andExpect(jsonPath("$.data.items[*].id", Matchers.hasItem(id)));
        as(colleague, get(path)).andExpect(status().isNotFound());
        as(colleague, get(SECURITY + "/incidents?view=ALL"))
                .andExpect(jsonPath("$.data.items[*].id", Matchers.not(Matchers.hasItem(id))));
        as(auditor, get(path)).andExpect(status().isOk()).andExpect(jsonPath("$.data.mine").value(false));

        as(reporter, postJson(path + "/notes", Map.of("body", "It had disk encryption on."))).andExpect(status().isOk());
        as(colleague, postJson(path + "/notes", Map.of("body", "Me too"))).andExpect(status().isNotFound());
        as(auditor, postJson(path + "/notes", Map.of("body", "Reading"))).andExpect(status().isForbidden());
        Map<String, Object> change = new HashMap<>(Map.of("version", 0, "severity", "SEV2", "status", "INVESTIGATING"));
        putJson(reporter, path, change).andExpect(status().isForbidden());

        putJson(engineer, path, change).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.incident.ownerId").value(employeeOf(engineer)));
        change.putAll(Map.of("version", 1, "status", "CLOSED", "rootCause", "Left behind"));
        putJson(engineer, path, change).andExpect(status().isForbidden());
        putJson(senior, path, Map.of("version", 1, "severity", "SEV3", "status", "CLOSED"))
                .andExpect(status().isUnprocessableEntity());
        putJson(senior, path, change).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.incident.status").value("CLOSED"))
                .andExpect(jsonPath("$.data.incident.containedAt").isNotEmpty());
        change.put("version", 2);
        putJson(senior, path, change).andExpect(status().isUnprocessableEntity());

        // Only someone in security can have one.
        String other = (String) JsonPath.read(body(as(reporter, postJson(SECURITY + "/incidents", Map.of(
                "title", "Odd email", "description", "Asked for my password", "category", "PHISHING", "severity", "SEV4")))),
                "$.data.incident.id");
        putJson(engineer, SECURITY + "/incidents/" + other + "/owner", Map.of("ownerId", employeeOf(engineer)))
                .andExpect(status().isOk());
        putJson(engineer, SECURITY + "/incidents/" + other + "/owner", Map.of("ownerId", employeeOf(senior)))
                .andExpect(status().isForbidden());
        putJson(senior, SECURITY + "/incidents/" + other + "/owner", Map.of("ownerId", employeeOf(reporter)))
                .andExpect(status().isUnprocessableEntity());
        putJson(senior, SECURITY + "/incidents/" + other + "/owner", new HashMap<>()).andExpect(status().isOk());
        putJson(senior, SECURITY + "/incidents/" + other + "/owner", Map.of("ownerId", employeeOf(engineer)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.incident.ownerId").value(employeeOf(engineer)));
        // Told when someone else gives it, not when taking it oneself.
        assertThat(noticesTo(engineer, "SECURITY_ASSIGNED", "/platform/security/incidents/" + other)).isEqualTo(1);
    }

    @Test
    void aVulnerabilityIsDueBySeverityAndItsMissIsToldOnce() throws Exception {
        Session engineer = operator("SECURITY_ENGINEER");
        Session manager = operator("SECURITY_MANAGER");
        Session support = operator("SUPPORT_ENGINEER");
        Session auditor = operator("READ_ONLY_AUDITOR");
        LocalDate found = TODAY.minusDays(40);

        Map<String, Object> recorded = JsonPath.read(body(as(engineer, postJson(SECURITY + "/vulnerabilities", Map.of(
                "title", "Outdated TLS library", "severity", "HIGH", "asset", "api.qualityos", "source", "SCAN",
                "cvss", 7.5, "foundOn", found.toString()))).andExpect(status().isCreated())), "$.data.vulnerability");
        String id = (String) recorded.get("id");
        assertThat(recorded.get("dueOn")).isEqualTo(found.plusDays(30).toString());
        assertThat(recorded.get("overdue")).isEqualTo(true);

        as(support, get(SECURITY + "/vulnerabilities")).andExpect(status().isForbidden());
        as(support, get(SECURITY + "/vulnerabilities/" + id)).andExpect(status().isForbidden());
        as(auditor, get(SECURITY + "/vulnerabilities?view=OVERDUE"))
                .andExpect(jsonPath("$.data.items[*].id", Matchers.hasItem(id)));
        putJson(auditor, SECURITY + "/vulnerabilities/" + id, Map.of("version", 0, "severity", "LOW", "status", "OPEN"))
                .andExpect(status().isForbidden());

        String link = "/platform/security/vulnerabilities/" + id;
        sweep();
        sweep();
        assertThat(noticesTo(manager, "VULNERABILITY_OVERDUE", link)).isEqualTo(1);

        // Graver now: today's deadline for critical, counted from when it was found, and told again.
        putJson(engineer, SECURITY + "/vulnerabilities/" + id, Map.of("version", 0, "severity", "CRITICAL",
                "status", "IN_PROGRESS")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.vulnerability.dueOn").value(found.plusDays(7).toString()))
                .andExpect(jsonPath("$.data.vulnerability.ownerId").value(employeeOf(engineer)));
        sweep();
        assertThat(noticesTo(manager, "VULNERABILITY_OVERDUE", link)).isEqualTo(2);
        assertThat(noticesTo(engineer, "VULNERABILITY_OVERDUE", link)).isEqualTo(1);
        putJson(engineer, SECURITY + "/vulnerabilities/" + id, Map.of("version", 1, "severity", "CRITICAL",
                "status", "FIXED")).andExpect(status().isUnprocessableEntity());
        putJson(engineer, SECURITY + "/vulnerabilities/" + id, Map.of("version", 1, "severity", "CRITICAL",
                "status", "ACCEPTED", "note", "Fine")).andExpect(status().isUnprocessableEntity());
        putJson(engineer, SECURITY + "/vulnerabilities/" + id, Map.of("version", 1, "severity", "CRITICAL",
                "status", "FIXED", "note", "Upgraded to 3.4")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.vulnerability.overdue").value(false))
                .andExpect(jsonPath("$.data.vulnerability.fixedAt").isNotEmpty());

        // The deadlines: the manager's, in order of severity, with the password again.
        List<Map<String, Object>> policies = JsonPath.read(body(as(auditor, get(SECURITY + "/policies"))), "$.data");
        Map<String, Object> medium = policies.stream().filter(policy -> "MEDIUM".equals(policy.get("severity")))
                .findFirst().orElseThrow();
        putJson(engineer, SECURITY + "/policies/MEDIUM", Map.of("version", medium.get("version"), "fixDays", 60,
                "reason", "Faster")).andExpect(status().isForbidden());
        putJson(manager, SECURITY + "/policies/MEDIUM", Map.of("version", medium.get("version"), "fixDays", 200,
                "reason", "Slower")).andExpect(status().isUnprocessableEntity());
        putJson(manager, SECURITY + "/policies/MEDIUM", Map.of("version", medium.get("version"),
                "fixDays", medium.get("fixDays"), "reason", "Confirmed")).andExpect(status().isOk());
    }

    @Test
    void acceptingARiskIsTheManagersDecisionAndLapsesOnItsDate() throws Exception {
        Session engineer = operator("SECURITY_ENGINEER");
        Session manager = operator("SECURITY_MANAGER");
        String id = (String) JsonPath.read(body(as(engineer, postJson(SECURITY + "/vulnerabilities", Map.of(
                "title", "Verbose server header", "severity", "LOW", "asset", "www", "source", "PENTEST")))),
                "$.data.vulnerability.id");
        String path = SECURITY + "/vulnerabilities/" + id + "/risk-exception";

        as(engineer, postJson(path, Map.of("expiresOn", TODAY.minusDays(1).toString(), "reason", "Low risk")))
                .andExpect(status().isUnprocessableEntity());
        String request = (String) JsonPath.read(body(as(engineer, postJson(path, Map.of(
                "expiresOn", TODAY.plusDays(30).toString(), "reason", "Behind the CDN, fixed in the next release")))
                .andExpect(status().isCreated())), "$.data.approvalRequestId");
        as(engineer, postJson(path, Map.of("expiresOn", TODAY.plusDays(30).toString(), "reason", "Again")))
                .andExpect(status().isConflict());
        assertThat(notices("APPROVAL_REQUESTED", "/platform/approvals/" + request)).isPositive();

        as(engineer, postJson("/api/v1/control-center/approvals/" + request + "/decision",
                Map.of("decision", "APPROVED"))).andExpect(status().is4xxClientError());
        as(manager, postJson("/api/v1/control-center/approvals/" + request + "/decision",
                Map.of("decision", "APPROVED", "note", "Until the release"))).andExpect(status().isOk());
        Map<String, Object> accepted = vulnerability(engineer, id);
        assertThat(accepted.get("status")).isEqualTo("ACCEPTED");
        assertThat(accepted.get("exceptionStatus")).isEqualTo("APPROVED");

        asDatabaseSuperuser().update("UPDATE control_center.risk_exceptions SET expires_on = ?::date - 1 "
                + "WHERE vulnerability_id = ?::uuid", TODAY.toString(), id);
        sweep();
        Map<String, Object> lapsed = vulnerability(engineer, id);
        assertThat(lapsed.get("status")).isEqualTo("OPEN");
        assertThat(lapsed.get("exceptionStatus")).isEqualTo("EXPIRED");
    }

    @Test
    void anAccessReviewIsDecidedByOthersAndRevokingEndsTheRole() throws Exception {
        asDatabaseSuperuser().update("UPDATE control_center.access_reviews SET status = 'CLOSED', closed_at = now() "
                + "WHERE status = 'OPEN'");
        Session manager = operator("SECURITY_MANAGER");
        Session senior = operator("SENIOR_SECURITY_ENGINEER");
        Session engineer = operator("SECURITY_ENGINEER");
        Session support = operator("SUPPORT_ENGINEER");

        as(senior, postJson(SECURITY + "/access-reviews", Map.of("name", "Q4 2026"))).andExpect(status().isForbidden());
        String review = (String) JsonPath.read(body(as(manager, postJson(SECURITY + "/access-reviews",
                Map.of("name", "Q4 2026", "dueOn", TODAY.plusDays(14).toString()))).andExpect(status().isCreated())),
                "$.data.review.id");
        as(manager, postJson(SECURITY + "/access-reviews", Map.of("name", "Another"))).andExpect(status().isConflict());
        as(support, get(SECURITY + "/access-reviews")).andExpect(status().isForbidden());
        assertThat(notices("ACCESS_REVIEW_STARTED", "/platform/access-reviews/" + review)).isPositive();

        List<Map<String, Object>> items = JsonPath.read(body(as(senior, get(SECURITY + "/access-reviews/" + review))),
                "$.data.items");
        Map<String, Object> own = line(items, senior, "SENIOR_SECURITY_ENGINEER");
        Map<String, Object> theEngineer = line(items, engineer, "SECURITY_ENGINEER");
        Map<String, Object> theSupport = line(items, support, "SUPPORT_ENGINEER");
        assertThat(own.get("decidable")).isEqualTo(false);
        assertThat(theSupport.get("revocable")).isEqualTo(false);

        as(senior, decision(own, "KEEP", null)).andExpect(status().isForbidden());
        as(senior, decision(theSupport, "REVOKE", "Moved team")).andExpect(status().isForbidden());
        as(manager, decision(theEngineer, "REVOKE", null)).andExpect(status().isUnprocessableEntity());
        as(manager, decision(theEngineer, "REVOKE", "Left the security team")).andExpect(status().isNoContent());
        as(senior, decision(theEngineer, "KEEP", null)).andExpect(status().isUnprocessableEntity());
        as(senior, decision(theSupport, "KEEP", null)).andExpect(status().isNoContent());

        assertThat(asDatabaseSuperuser().queryForObject("SELECT count(*) FROM control_center.employee_roles er "
                + "JOIN control_center.roles r ON r.id = er.role_id WHERE er.employee_id = ?::uuid "
                + "AND r.code = 'SECURITY_ENGINEER' AND er.ended_at IS NULL", Integer.class, employeeOf(engineer)))
                .isZero();
        as(engineer, get(SECURITY + "/vulnerabilities")).andExpect(status().isForbidden());
        assertThat(asDatabaseSuperuser().queryForObject("SELECT reason FROM control_center.audit_events "
                + "WHERE action = 'ACCESS_REVOKED' AND entity_id = ?", String.class, employeeOf(engineer)))
                .isEqualTo("Left the security team");
        assertThatThrownBy(() -> asDatabaseSuperuser().update("UPDATE control_center.access_review_items "
                + "SET decision = 'KEEP', decided_by = employee_id, decided_at = now() WHERE id = ?::uuid", own.get("id")))
                .hasMessageContaining("ck_cc_access_review_items_self");

        as(manager, postJson(SECURITY + "/access-reviews/" + review + "/close", Map.of()))
                .andExpect(status().isUnprocessableEntity());
        asDatabaseSuperuser().update("UPDATE control_center.access_review_items SET decision = 'KEEP', decided_at = now(), "
                + "decided_by = CASE WHEN employee_id = ?::uuid THEN ?::uuid ELSE ?::uuid END "
                + "WHERE review_id = ?::uuid AND decision IS NULL", employeeOf(manager), employeeOf(senior),
                employeeOf(manager), review);
        as(manager, postJson(SECURITY + "/access-reviews/" + review + "/close", Map.of())).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.review.status").value("CLOSED"))
                .andExpect(jsonPath("$.data.review.revoked").value(1));
    }

    private Map<String, Object> line(List<Map<String, Object>> items, Session person, String role) {
        String employee = employeeOf(person);
        return items.stream().filter(item -> employee.equals(item.get("employeeId")) && role.equals(item.get("roleCode")))
                .findFirst().orElseThrow();
    }

    private MockHttpServletRequestBuilder decision(Map<String, Object> item, String decision,
            String note) {
        Map<String, Object> request = new HashMap<>(Map.of("decision", decision));
        if (note != null) {
            request.put("note", note);
        }
        return postJson(SECURITY + "/access-reviews/items/" + item.get("id") + "/decision", request);
    }
}
