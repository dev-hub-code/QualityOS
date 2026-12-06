package com.qualityos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

/** A privileged role is given only once a second Super Admin approves, and lasts 90 days at a time. */
class ControlCenterPrivilegedRolesIT extends AbstractIntegrationTest {

    private static final String CC = "/api/v1/control-center";

    private Session operator(String role) throws Exception {
        Session session = register();
        makeOperator(session, role);
        return session;
    }

    private static String text(Object value) {
        return new tools.jackson.databind.json.JsonMapper().writeValueAsString(value);
    }

    private ResultActions giveRoles(Session by, Session to, List<String> roles) throws Exception {
        return as(by, put("/api/v1/platform/operators/" + to.userId()).contentType("application/json").content(text(
                Map.of("roles", roles, "active", true, "reason", "Covers billing"))));
    }

    private ResultActions decide(Session by, String request, String decision) throws Exception {
        return as(by, postJson(CC + "/approvals/" + request + "/decision", Map.of("decision", decision,
                "note", "Checked with their manager")));
    }

    private List<String> held(Session session) {
        return asDatabaseSuperuser().queryForList("SELECT r.code FROM control_center.employee_roles er "
                + "JOIN control_center.employees e ON e.id = er.employee_id JOIN control_center.roles r ON r.id = er.role_id "
                + "WHERE e.user_id = ? AND er.ended_at IS NULL ORDER BY r.code", String.class, session.userId());
    }

    private String waitingRequest(Session session) {
        return asDatabaseSuperuser().queryForObject("SELECT g.request_id::text FROM control_center.role_grants g "
                + "JOIN control_center.employees e ON e.id = g.employee_id WHERE e.user_id = ? AND g.resolved_at IS NULL",
                String.class, session.userId());
    }

    private OffsetDateTime expires(Session session, String role) {
        return asDatabaseSuperuser().queryForObject("SELECT er.expires_at FROM control_center.employee_roles er "
                + "JOIN control_center.employees e ON e.id = er.employee_id JOIN control_center.roles r ON r.id = er.role_id "
                + "WHERE e.user_id = ? AND r.code = ? AND er.ended_at IS NULL", OffsetDateTime.class, session.userId(), role);
    }

    @Test
    void aPrivilegedRoleWaitsForASecondSuperAdmin() throws Exception {
        Session first = operator("SUPER_ADMIN");
        Session second = operator("SUPER_ADMIN");
        Session target = operator("SUPPORT_ENGINEER");

        giveRoles(first, target, List.of("SUPPORT_ENGINEER", "BILLING_ADMIN")).andExpect(status().isNoContent());
        assertThat(held(target)).containsExactly("SUPPORT_ENGINEER");
        String request = waitingRequest(target);
        // Saving again asks nothing more.
        giveRoles(first, target, List.of("SUPPORT_ENGINEER", "BILLING_ADMIN")).andExpect(status().isNoContent());
        assertThat(waitingRequest(target)).isEqualTo(request);

        // Neither whoever gave it, nor whoever it is for, decides; the other Super Admin is asked.
        decide(first, request, "APPROVED").andExpect(status().is4xxClientError());
        decide(target, request, "APPROVED").andExpect(status().is4xxClientError());
        assertThat(asDatabaseSuperuser().queryForList("SELECT e.user_id FROM control_center.employees e "
                + "WHERE e.id = ANY (control_center.deciders_of(?::uuid))", java.util.UUID.class, request))
                .contains(second.userId()).doesNotContain(first.userId(), target.userId());

        // A role carrying the approving permission does not make its holder a Super Admin.
        String approving = "APPROVER_" + java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 10).toUpperCase();
        as(first, postJson(CC + "/roles", Map.of("code", approving, "name", "Role " + approving, "permissions",
                List.of("CC_PRIVILEGED_ROLE_APPROVE", "CC_APPROVAL_VIEW"), "reason", "Trying"))).andExpect(status().isCreated());
        Session holder = operator(approving);
        decide(holder, request, "APPROVED").andExpect(status().is4xxClientError());
        assertThat(asDatabaseSuperuser().queryForList("SELECT e.user_id FROM control_center.employees e "
                + "WHERE e.id = ANY (control_center.deciders_of(?::uuid))", java.util.UUID.class, request))
                .doesNotContain(holder.userId());

        decide(second, request, "APPROVED").andExpect(status().isOk());
        assertThat(held(target)).containsExactly("BILLING_ADMIN", "SUPPORT_ENGINEER");
        assertThat(Duration.between(OffsetDateTime.now(), expires(target, "BILLING_ADMIN")).toDays()).isBetween(89L, 90L);
        assertThat(expires(target, "SUPPORT_ENGINEER")).isNull();

        as(first, get(CC + "/roles/privileged-holders")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.employeeId=='" + employeeOf(target) + "')].roleCode")
                        .value(org.hamcrest.Matchers.contains("BILLING_ADMIN")));
        // Not for anyone but a Super Admin.
        as(target, get(CC + "/roles/privileged-holders")).andExpect(status().isForbidden());
    }

    @Test
    void aRefusedGrantIsNotGiven() throws Exception {
        Session first = operator("SUPER_ADMIN");
        Session second = operator("SUPER_ADMIN");
        Session target = operator("SUPPORT_ENGINEER");
        giveRoles(first, target, List.of("SUPPORT_ENGINEER", "SECURITY_MANAGER")).andExpect(status().isNoContent());
        String request = waitingRequest(target);
        decide(second, request, "REJECTED").andExpect(status().isOk());
        assertThat(held(target)).containsExactly("SUPPORT_ENGINEER");
        assertThat(asDatabaseSuperuser().queryForObject("SELECT outcome FROM control_center.role_grants "
                + "WHERE request_id = ?::uuid", String.class, request)).isEqualTo("REFUSED");
    }

    @Test
    void aRoleIsRenewedWithApprovalAndEndsWhenNot() throws Exception {
        Session first = operator("SUPER_ADMIN");
        Session second = operator("SUPER_ADMIN");
        Session holder = operator("BILLING_ADMIN");
        String assignment = asDatabaseSuperuser().queryForObject("SELECT er.id::text FROM control_center.employee_roles er "
                + "JOIN control_center.employees e ON e.id = er.employee_id WHERE e.user_id = ? AND er.ended_at IS NULL",
                String.class, holder.userId());
        String path = CC + "/roles/privileged-holders/" + assignment + "/renew";

        // Warned 3 days before; renewing starts another 90 days, once approved.
        asDatabaseSuperuser().update("UPDATE control_center.employee_roles SET expires_at = now() + interval '2 days' "
                + "WHERE id = ?::uuid", assignment);
        asDatabaseSuperuser().queryForObject("SELECT control_center.privileged_roles_due()", Integer.class);
        assertThat(asDatabaseSuperuser().queryForList("SELECT title FROM control_center.notifications "
                + "WHERE employee_id = ?::uuid AND type = 'ROLE_EXPIRING'", String.class, employeeOf(holder)))
                .singleElement().asString().endsWith("ends in 3 days");

        as(holder, postJson(path, Map.of("reason", "Mine"))).andExpect(status().isForbidden());
        as(first, postJson(path, Map.of("reason", "Still runs billing"))).andExpect(status().isOk());
        as(first, postJson(path, Map.of("reason", "Again"))).andExpect(status().isConflict());
        decide(second, waitingRequest(holder), "APPROVED").andExpect(status().isOk());
        assertThat(Duration.between(OffsetDateTime.now(), expires(holder, "BILLING_ADMIN")).toDays()).isBetween(89L, 90L);

        // Not renewed: taken away, and said so.
        asDatabaseSuperuser().update("UPDATE control_center.employee_roles SET expires_at = now() - interval '1 minute' "
                + "WHERE id = ?::uuid", assignment);
        assertThat(asDatabaseSuperuser().queryForObject("SELECT control_center.privileged_roles_due()", Integer.class))
                .isEqualTo(1);
        assertThat(held(holder)).isEmpty();
        assertThat(asDatabaseSuperuser().queryForObject("SELECT count(*) FROM control_center.audit_events "
                + "WHERE action = 'PRIVILEGED_ROLE_EXPIRED' AND entity_id = ?", Integer.class, employeeOf(holder)))
                .isEqualTo(1);
    }

    private String employeeOf(Session session) {
        return asDatabaseSuperuser().queryForObject(
                "SELECT id::text FROM control_center.employees WHERE user_id = ?", String.class, session.userId());
    }
}
