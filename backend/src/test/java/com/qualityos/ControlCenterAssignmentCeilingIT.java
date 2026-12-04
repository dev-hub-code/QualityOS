package com.qualityos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Access rule 3's ceiling: only a Super Admin gives, takes away or changes a privileged role. Someone a Super Admin
 * trusted with giving roles still gives every other role whose permissions they hold.
 */
class ControlCenterAssignmentCeilingIT extends AbstractIntegrationTest {

    private static final String CC = "/api/v1/control-center";
    private static final String PLATFORM = "/api/v1/platform";

    private Session root;
    private Session delegate;

    @BeforeEach
    void setUp() throws Exception {
        root = register();
        makeOperator(root, "SUPER_ADMIN");
        // Holds everything Billing Admin and Support Engineer hold, and may give roles: but is not a Super Admin.
        List<String> permissions = new java.util.ArrayList<>(asDatabaseSuperuser().queryForList("""
                SELECT DISTINCT rp.permission_code FROM control_center.role_permissions rp
                JOIN control_center.roles r ON r.id = rp.role_id
                WHERE r.code IN ('BILLING_ADMIN', 'SUPPORT_ENGINEER')
                """, String.class));
        permissions.addAll(List.of("PLATFORM_OPERATOR_MANAGE", "CC_ROLE_MANAGE", "CC_ROLE_VIEW"));
        String code = unique("DELEGATE");
        createRole(root, code, permissions).andExpect(status().isCreated());
        delegate = register();
        makeOperator(delegate, "SUPPORT_ENGINEER");
        give(root, delegate.userId(), code).andExpect(status().isNoContent());
        approveWaitingRoles();
    }

    private static String unique(String prefix) {
        return prefix + UUID.randomUUID().toString().replace("-", "").substring(0, 10).toUpperCase();
    }

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString();
    }

    private ResultActions createRole(Session by, String code, List<String> permissions) throws Exception {
        return as(by, postJson(CC + "/roles",
                Map.of("code", code, "name", "Role " + code, "permissions", permissions, "reason", "Needed")));
    }

    private ResultActions give(Session by, UUID user, String... roles) throws Exception {
        return as(by, put(PLATFORM + "/operators/" + user).contentType("application/json").content(json.writeValueAsString(
                Map.of("active", true, "reason", "Moved", "roles", List.of(roles)))));
    }

    private Map<String, Object> role(Session by, String code) throws Exception {
        return JsonPath.<List<Map<String, Object>>>read(body(as(by, get(CC + "/roles"))),
                "$.data[?(@.code=='" + code + "')]").getFirst();
    }

    private ResultActions changeRole(Session by, String code, List<String> permissions) throws Exception {
        Map<String, Object> role = role(root, code);
        return as(by, put(CC + "/roles/" + role.get("id")).contentType("application/json").content(json.writeValueAsString(
                Map.of("version", role.get("version"), "name", role.get("name"), "active", true,
                        "permissions", permissions, "reason", "Changed"))));
    }

    private ResultActions mark(Session by, String code, boolean privileged) throws Exception {
        Map<String, Object> role = role(root, code);
        return as(by, put(CC + "/roles/" + role.get("id") + "/privileged").contentType("application/json")
                .content(json.writeValueAsString(Map.of("version", role.get("version"), "privileged", privileged,
                        "reason", "Gives access to billing"))));
    }

    private Session operator(String role) throws Exception {
        Session session = register();
        makeOperator(session, role);
        return session;
    }

    @Test
    void onlyASuperAdminGivesOrTakesAwayAPrivilegedRole() throws Exception {
        Session target = operator("SUPPORT_ENGINEER");

        assertThat(role(delegate, "BILLING_ADMIN")).containsEntry("privileged", true).containsEntry("assignable", false);
        assertThat(role(delegate, "SUPPORT_ENGINEER")).containsEntry("privileged", false).containsEntry("assignable", true);
        assertThat(role(delegate, "SUPER_ADMIN")).containsEntry("privileged", true);

        // Holding every permission of Billing Admin is not enough: it is privileged.
        give(delegate, target.userId(), "BILLING_ADMIN").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error.message", Matchers.containsString("privileged")));
        String desk = unique("DESK");
        createRole(root, desk, List.of("PLATFORM_SUPPORT_VIEW")).andExpect(status().isCreated());
        give(delegate, target.userId(), "SUPPORT_ENGINEER", desk).andExpect(status().isNoContent());

        give(root, target.userId(), "SUPPORT_ENGINEER", "BILLING_ADMIN").andExpect(status().isNoContent());
        approveWaitingRoles();
        // Nor is it the delegate's to take away, or to change anything else of someone who holds it.
        give(delegate, target.userId(), "SUPPORT_ENGINEER").andExpect(status().isUnprocessableContent());
        give(root, target.userId(), "SUPPORT_ENGINEER").andExpect(status().isNoContent());

        // An invitation into a privileged role is a Super Admin's too.
        as(delegate, postJson(PLATFORM + "/invitations", Map.of("email", unique("inv") .toLowerCase() + "@example.com",
                "role", "BILLING_ADMIN", "reason", "Joining"))).andExpect(status().isUnprocessableContent());
    }

    @Test
    void onlyASuperAdminChangesAPrivilegedRoleOrMakesOne() throws Exception {
        createRole(delegate, unique("BILL"), List.of("PLATFORM_BILLING_VIEW", "PLATFORM_BILLING_MANAGE"))
                .andExpect(status().isForbidden());
        String plain = unique("PLAIN");
        createRole(delegate, plain, List.of("PLATFORM_BILLING_VIEW")).andExpect(status().isCreated());
        changeRole(delegate, plain, List.of("PLATFORM_BILLING_VIEW", "PLATFORM_BILLING_MANAGE"))
                .andExpect(status().isForbidden());
        changeRole(delegate, "BILLING_ADMIN", role(root, "BILLING_ADMIN").get("permissions") instanceof List<?> held
                ? held.stream().map(String::valueOf).toList() : List.of()).andExpect(status().isForbidden());

        mark(delegate, plain, true).andExpect(status().isForbidden());
        mark(root, plain, true).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.privileged").value(true))
                .andExpect(jsonPath("$.data.markedPrivileged").value(true));
        changeRole(delegate, plain, List.of("PLATFORM_BILLING_VIEW")).andExpect(status().isForbidden());

        as(delegate, get(CC + "/permissions")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.code=='CC_ROLE_MANAGE')].privileged", Matchers.contains(true)))
                .andExpect(jsonPath("$.data[?(@.code=='PLATFORM_BILLING_VIEW')].privileged", Matchers.contains(false)));
    }

    @Test
    void aRoleMadePrivilegedListsWhomItWasGivenByOthersForASuperAdmin() throws Exception {
        Session target = operator("SUPPORT_ENGINEER");
        String plain = unique("DESK");
        createRole(root, plain, List.of("PLATFORM_SUPPORT_VIEW")).andExpect(status().isCreated());
        give(delegate, target.userId(), "SUPPORT_ENGINEER", plain).andExpect(status().isNoContent());

        mark(root, plain, true).andExpect(status().isOk());
        // Nobody lost it.
        assertThat(asDatabaseSuperuser().queryForObject("""
                SELECT count(*) FROM control_center.employee_roles er JOIN control_center.employees e ON e.id = er.employee_id
                JOIN control_center.roles r ON r.id = er.role_id WHERE e.user_id = ? AND r.code = ? AND er.ended_at IS NULL
                """, Integer.class, target.userId(), plain)).isOne();

        as(delegate, get(CC + "/roles/ceiling-review")).andExpect(status().isOk()).andExpect(jsonPath("$.data").isEmpty());
        String listed = body(as(root, get(CC + "/roles/ceiling-review")).andExpect(status().isOk()));
        List<Map<String, Object>> items = JsonPath.read(listed, "$.data[?(@.roleCode=='" + plain + "')]");
        assertThat(items).hasSize(1);
        String assignment = (String) items.getFirst().get("id");

        as(delegate, postJson(CC + "/roles/ceiling-review/" + assignment, Map.of("decision", "KEEP", "reason", "Fine")))
                .andExpect(status().isForbidden());
        as(root, postJson(CC + "/roles/ceiling-review/" + assignment, Map.of("decision", "KEEP", "reason", "Needed on the desk")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.roleCode=='" + plain + "')]").isEmpty());
        as(root, postJson(CC + "/roles/ceiling-review/" + assignment, Map.of("decision", "REMOVE", "reason", "Changed my mind")))
                .andExpect(status().isConflict());

        // Removing one instead ends it.
        Session other = operator("SUPPORT_ENGINEER");
        String second = unique("DESK");
        createRole(root, second, List.of("PLATFORM_SUPPORT_VIEW")).andExpect(status().isCreated());
        give(delegate, other.userId(), "SUPPORT_ENGINEER", second).andExpect(status().isNoContent());
        mark(root, second, true).andExpect(status().isOk());
        String removed = JsonPath.<List<String>>read(body(as(root, get(CC + "/roles/ceiling-review"))),
                "$.data[?(@.roleCode=='" + second + "')].id").getFirst();
        as(root, postJson(CC + "/roles/ceiling-review/" + removed, Map.of("decision", "REMOVE", "reason", "Not needed")))
                .andExpect(status().isOk());
        assertThat(asDatabaseSuperuser().queryForObject(
                "SELECT ended_at IS NOT NULL FROM control_center.employee_roles WHERE id = ?::uuid", Boolean.class, removed))
                .isTrue();
    }

    @Test
    void anAccessReviewStillTakesAwayAPrivilegedRole() throws Exception {
        asDatabaseSuperuser().update("UPDATE control_center.access_reviews SET status = 'CLOSED', closed_at = now() "
                + "WHERE status = 'OPEN'");
        Session manager = operator("SECURITY_MANAGER");
        Session colleague = operator("SECURITY_MANAGER");
        Session leaving = operator("SECURITY_MANAGER");
        assertThat(role(manager, "SECURITY_MANAGER")).containsEntry("privileged", true);

        String review = JsonPath.read(body(as(manager, postJson(CC + "/security/access-reviews", Map.of("name",
                "Ceiling " + UUID.randomUUID(), "dueOn", java.time.LocalDate.now().plusDays(7).toString())))
                .andExpect(status().isCreated())), "$.data.review.id");
        String item = asDatabaseSuperuser().queryForObject("""
                SELECT i.id::text FROM control_center.access_review_items i
                JOIN control_center.employees e ON e.id = i.employee_id JOIN control_center.roles r ON r.id = i.role_id
                WHERE i.review_id = ?::uuid AND e.user_id = ? AND r.code = 'SECURITY_MANAGER'
                """, String.class, review, leaving.userId());
        // A Security Manager may not give the role, being no Super Admin, but may still take it away in a review.
        as(colleague, postJson(CC + "/security/access-reviews/items/" + item + "/decision",
                Map.of("decision", "REVOKE", "note", "Left the security team"))).andExpect(status().isNoContent());
        assertThat(asDatabaseSuperuser().queryForObject("""
                SELECT count(*) FROM control_center.employee_roles er JOIN control_center.employees e ON e.id = er.employee_id
                JOIN control_center.roles r ON r.id = er.role_id
                WHERE e.user_id = ? AND r.code = 'SECURITY_MANAGER' AND er.ended_at IS NULL
                """, Integer.class, leaving.userId())).isZero();
    }
}
