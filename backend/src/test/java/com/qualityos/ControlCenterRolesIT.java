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
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * Slice 1c: the default roles, the role editor's rules and the first page, tested against the API itself, so that a
 * screen hiding a button is never what keeps someone out.
 */
class ControlCenterRolesIT extends AbstractIntegrationTest {

    private static final String PLATFORM = "/api/v1/platform";
    private static final String CC = "/api/v1/control-center";
    private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Kolkata"));
    private static final List<String> DEFAULTS = List.of("SUPPORT_ENGINEER", "SENIOR_SUPPORT_ENGINEER",
            "SUPPORT_MANAGER", "SALES_EXECUTIVE", "SENIOR_SALES_EXECUTIVE", "SALES_MANAGER", "HR_MANAGER", "SENIOR_HR",
            "RECRUITING_MANAGER", "RECRUITER", "SECURITY_ENGINEER", "SENIOR_SECURITY_ENGINEER", "SECURITY_MANAGER",
            "DATA_SCIENTIST", "SENIOR_DATA_SCIENTIST", "BUSINESS_ADMINISTRATOR");
    private static final List<String> SECTIONS =
            List.of("customers", "billing", "support", "people", "organisation", "access", "security");

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping mappings;

    private Session root;

    @BeforeEach
    void setUp() throws Exception {
        root = register();
        makeOperator(root, "SUPER_ADMIN");
    }

    private static String text(Object value) {
        return new tools.jackson.databind.json.JsonMapper().writeValueAsString(value);
    }

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString();
    }

    private static String unique(String prefix) {
        return prefix + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
    }

    private ResultActions createRole(Session by, String code, List<String> permissions) throws Exception {
        return as(by, postJson(CC + "/roles",
                Map.of("code", code, "name", "Role " + code, "permissions", permissions, "reason", "Needed")));
    }

    private String role(String... permissions) throws Exception {
        String code = unique("R");
        createRole(root, code, List.of(permissions)).andExpect(status().isCreated());
        return code;
    }

    private Session operator(String role) throws Exception {
        Session session = register();
        makeOperator(session, role);
        return session;
    }

    private Map<String, Object> roleAsSeenBy(Session by, String code) throws Exception {
        return JsonPath.<List<Map<String, Object>>>read(body(as(by, get(CC + "/roles"))),
                "$.data[?(@.code=='" + code + "')]").getFirst();
    }

    private ResultActions changeRole(Session by, String code, List<String> permissions, boolean active) throws Exception {
        Map<String, Object> role = roleAsSeenBy(root, code);
        Map<String, Object> request = new HashMap<>(Map.of("version", role.get("version"), "name", role.get("name"),
                "active", active, "permissions", permissions, "reason", "Changed"));
        return as(by, put(CC + "/roles/" + role.get("id")).contentType("application/json").content(text(request)));
    }

    private int answer(Session by, String path) throws Exception {
        return as(by, get(path)).andReturn().getResponse().getStatus();
    }

    private Map<String, Object> dashboard(Session by) throws Exception {
        return JsonPath.read(body(as(by, get(CC + "/dashboard")).andExpect(status().isOk())), "$.data");
    }

    private Set<String> sectionsFor(Session by) throws Exception {
        Map<String, Object> figures = dashboard(by);
        Set<String> shown = new TreeSet<>();
        SECTIONS.forEach(section -> {
            if (figures.get(section) != null) {
                shown.add(section);
            }
        });
        return shown;
    }

    @Test
    void theSixteenDefaultRolesAreThereWithWhatTheyAllow() throws Exception {
        List<Map<String, Object>> roles = JsonPath.read(body(as(root, get(CC + "/roles"))), "$.data");
        Map<String, Set<String>> allows = new HashMap<>();
        roles.forEach(role -> allows.put((String) role.get("code"),
                new TreeSet<>(JsonPath.<List<String>>read(role, "$.permissions"))));
        assertThat(allows.keySet()).containsAll(DEFAULTS)
                // Kept beside them, and Super Admin apart.
                .contains("BILLING_ADMIN", "READ_ONLY_AUDITOR", "SUPER_ADMIN");
        assertThat(allows.keySet()).doesNotContain("SUPPORT_ADMIN", "SALES", "SECURITY_ADMIN", "DATA_ANALYST");

        // The four that were renamed allow what they did before, since V22 and V23 starting tasks and asking for approvals,
        // and since V25 running the support desk.
        assertThat(allows.get("SUPPORT_MANAGER")).containsExactly("CC_APPROVAL_REQUEST", "CC_APPROVE", "CC_KB_PUBLISH",
                "CC_PERFORMANCE_OWN", "CC_SLA_MANAGE", "CC_TASK_CREATE", "CC_TICKET_ASSIGN", "PLATFORM_CUSTOMER_MANAGE", "PLATFORM_CUSTOMER_VIEW",
                "PLATFORM_SUPPORT_VIEW", "PLATFORM_SUPPORT_WORK", "PLATFORM_USAGE_VIEW");
        assertThat(allows.get("SALES_MANAGER"))
                .containsExactly("CC_APPROVAL_REQUEST", "CC_APPROVE", "CC_DISCOUNT_APPROVE", "CC_PERFORMANCE_OWN", "CC_PROMOTION_MANAGE",
                        "CC_SALES_MANAGE", "CC_SALES_VIEW_ALL", "CC_SALES_WORK", "CC_TASK_CREATE", "PLATFORM_CUSTOMER_VIEW", "PLATFORM_PLAN_VIEW",
                        "PLATFORM_USAGE_VIEW");
        // Since V26 the sales desk: executives their own, seniors read everyone's.
        assertThat(allows.get("SALES_EXECUTIVE")).contains("CC_SALES_WORK")
                .doesNotContain("CC_SALES_VIEW_ALL", "CC_SALES_MANAGE", "CC_DISCOUNT_APPROVE");
        assertThat(allows.get("SENIOR_SALES_EXECUTIVE")).contains("CC_SALES_WORK", "CC_SALES_VIEW_ALL")
                .doesNotContain("CC_SALES_MANAGE", "CC_DISCOUNT_APPROVE", "CC_PROMOTION_MANAGE");
        assertThat(allows.get("SECURITY_MANAGER"))
                .containsExactly("CC_ACCESS_REVIEW", "CC_ACCESS_REVIEW_MANAGE", "CC_ACCOUNT_SIGN_OUT", "CC_APPROVAL_REQUEST",
                        "CC_APPROVE", "CC_PERFORMANCE_OWN",
                        "CC_RISK_ACCEPT", "CC_ROLE_VIEW", "CC_SECURITY_MANAGE", "CC_SECURITY_POLICY_MANAGE",
                        "CC_SECURITY_VIEW", "CC_SECURITY_WORK", "CC_TASK_CREATE", "PLATFORM_AUDIT_VIEW",
                        "PLATFORM_SECOND_FACTOR_RESET");
        // Since V31: seniors publish knowledge base articles; engineers write them.
        assertThat(allows.get("SENIOR_SUPPORT_ENGINEER")).contains("CC_KB_PUBLISH", "PLATFORM_SUPPORT_WORK");
        assertThat(allows.get("SUPPORT_ENGINEER")).contains("PLATFORM_SUPPORT_WORK").doesNotContain("CC_KB_PUBLISH");
        // Since V28: engineers work incidents and vulnerabilities; accepting risk and the deadlines stay with the manager.
        assertThat(allows.get("SECURITY_ENGINEER")).contains("CC_SECURITY_VIEW", "CC_SECURITY_WORK")
                .doesNotContain("CC_SECURITY_MANAGE", "CC_RISK_ACCEPT", "CC_ACCESS_REVIEW");
        assertThat(allows.get("SENIOR_SECURITY_ENGINEER")).contains("CC_SECURITY_MANAGE", "CC_ACCESS_REVIEW")
                .doesNotContain("CC_RISK_ACCEPT", "CC_SECURITY_POLICY_MANAGE", "CC_ACCESS_REVIEW_MANAGE");
        assertThat(allows.get("READ_ONLY_AUDITOR")).contains("CC_SECURITY_VIEW").doesNotContain("CC_SECURITY_WORK");
        assertThat(allows.get("SENIOR_DATA_SCIENTIST"))
                .containsExactly("CC_APPROVAL_REQUEST", "CC_DATASET_REQUEST", "CC_TASK_CREATE", "PLATFORM_ANALYTICS_EXPORT",
                        "PLATFORM_ANALYTICS_VIEW");
        // Since V34 the data leads ask for datasets to be opened; analysts start with none (rule 7).
        assertThat(allows.get("BUSINESS_ADMINISTRATOR")).contains("CC_DATASET_REQUEST");

        assertThat(allows.get("HR_MANAGER"))
                .containsExactly("CC_APPROVAL_REQUEST", "CC_APPROVE", "CC_ATTENDANCE_MANAGE", "CC_EMPLOYEE_MANAGE",
                        "CC_EMPLOYEE_VIEW", "CC_HIRING_APPROVE", "CC_HR_PAY_MANAGE", "CC_HR_RECORD_MANAGE",
                        "CC_HR_RECORD_VIEW", "CC_HR_ROLE_ASSIGN", "CC_LEAVE_MANAGE", "CC_ORG_MANAGE", "CC_ORG_VIEW", "CC_PERFORMANCE_OWN",
                        "CC_RECRUIT_MANAGE", "CC_RECRUIT_SETTINGS", "CC_RECRUIT_WORK", "CC_TASK_CREATE");
        // Since V27 HR's own data: Senior HR keeps records, leave and attendance; pay and HR roles stay with the manager.
        assertThat(allows.get("SENIOR_HR")).contains("CC_HR_RECORD_VIEW", "CC_HR_RECORD_MANAGE", "CC_LEAVE_MANAGE",
                "CC_ATTENDANCE_MANAGE").doesNotContain("CC_HR_PAY_MANAGE", "CC_HR_ROLE_ASSIGN");
        // Personal data is HR's alone: Audit reads everything else, not this.
        assertThat(allows.get("READ_ONLY_AUDITOR")).doesNotContain("CC_HR_RECORD_VIEW", "CC_HR_PAY_MANAGE");
        // Since V29: recruiters work candidates; openings and offers are the Recruiting Manager's, approving them HR's.
        assertThat(allows.get("RECRUITER")).containsExactly("CC_APPROVAL_REQUEST", "CC_ORG_VIEW", "CC_RECRUIT_WORK",
                "CC_TASK_CREATE");
        assertThat(allows.get("RECRUITING_MANAGER")).contains("CC_RECRUIT_WORK", "CC_RECRUIT_MANAGE")
                .doesNotContain("CC_HIRING_APPROVE", "CC_RECRUIT_SETTINGS");
        assertThat(allows.get("DATA_SCIENTIST")).containsExactly("CC_APPROVAL_REQUEST", "CC_TASK_CREATE", "PLATFORM_ANALYTICS_VIEW");
        // No default role but Super Admin may change roles or who holds them.
        for (String code : DEFAULTS) {
            assertThat(allows.get(code)).as(code).doesNotContain("CC_ROLE_MANAGE", "PLATFORM_OPERATOR_MANAGE");
        }
    }

    @Test
    void aDefaultRoleWorksForWhoeverIsGivenIt() throws Exception {
        Session hr = operator("HR_MANAGER");
        assertThat(answer(hr, CC + "/employees")).isEqualTo(200);
        assertThat(answer(hr, CC + "/departments")).isEqualTo(200);
        assertThat(answer(hr, CC + "/roles")).isEqualTo(403);
        assertThat(answer(hr, PLATFORM + "/organisations")).isEqualTo(403);
    }

    @Test
    void aCopiedRoleCanBeChangedAndUsedWithNoRelease() throws Exception {
        String copy = role("PLATFORM_CUSTOMER_VIEW", "PLATFORM_USAGE_VIEW", "PLATFORM_SUPPORT_VIEW",
                "PLATFORM_SUPPORT_WORK");
        Session person = operator(copy);
        assertThat(answer(person, PLATFORM + "/support/tickets")).isEqualTo(200);
        assertThat(answer(person, PLATFORM + "/invoices")).isEqualTo(403);

        changeRole(root, copy, List.of("PLATFORM_SUPPORT_VIEW", "PLATFORM_BILLING_VIEW"), true)
                .andExpect(status().isOk());
        assertThat(answer(person, PLATFORM + "/invoices")).isEqualTo(200);
        assertThat(answer(person, PLATFORM + "/usage")).isEqualTo(403);

        changeRole(root, copy, List.of("PLATFORM_SUPPORT_VIEW", "PLATFORM_BILLING_VIEW"), false)
                .andExpect(status().isOk());
        assertThat(answer(person, PLATFORM + "/support/tickets")).isEqualTo(403);
        assertThat(answer(person, PLATFORM + "/invoices")).isEqualTo(403);
    }

    @Test
    @SuppressWarnings("unchecked")
    void aRoleSomeoneHoldsCannotBeMadePrivilegedWithoutASecondSuperAdmin() throws Exception {
        String code = role("PLATFORM_SUPPORT_VIEW");
        Session holder = operator(code);
        // More of what is not privileged: as before.
        changeRole(root, code, List.of("PLATFORM_SUPPORT_VIEW", "PLATFORM_PLAN_VIEW"), true).andExpect(status().isOk());
        // An access-control permission would reach its holder with nobody else approving: refused, even to a Super Admin.
        changeRole(root, code, List.of("PLATFORM_SUPPORT_VIEW", "PLATFORM_PLAN_VIEW", "CC_ROLE_MANAGE"), true)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error.message").value(org.hamcrest.Matchers.containsString("another Super Admin")));
        assertThat((List<String>) roleAsSeenBy(root, code).get("permissions"))
                .containsExactlyInAnyOrder("PLATFORM_PLAN_VIEW", "PLATFORM_SUPPORT_VIEW");
        assertThat(answer(holder, CC + "/roles")).isEqualTo(403);
        // Once nobody holds it, a Super Admin may; giving it then waits for another Super Admin.
        asDatabaseSuperuser().update("UPDATE control_center.employee_roles SET ended_at = now() WHERE ended_at IS NULL "
                + "AND role_id = (SELECT id FROM control_center.roles WHERE code = ?)", code);
        changeRole(root, code, List.of("PLATFORM_SUPPORT_VIEW", "CC_ROLE_MANAGE"), true).andExpect(status().isOk());
    }

    @Test
    void theRoleEditorsRulesHoldAgainstTheApi() throws Exception {
        String managers = role("CC_ROLE_VIEW", "CC_ROLE_MANAGE", "PLATFORM_SUPPORT_VIEW");
        Session manager = operator(managers);

        // Nobody gives what they do not hold, in a new role or a changed one.
        createRole(manager, unique("R"), List.of("PLATFORM_BILLING_VIEW")).andExpect(status().isUnprocessableContent());
        String theirs = unique("R");
        createRole(manager, theirs, List.of("PLATFORM_SUPPORT_VIEW")).andExpect(status().isCreated());
        changeRole(manager, theirs, List.of("PLATFORM_SUPPORT_VIEW", "PLATFORM_BILLING_VIEW"), true)
                .andExpect(status().isUnprocessableContent());
        changeRole(manager, theirs, List.of(), true).andExpect(status().isOk());
        // Nor takes away what they do not hold.
        changeRole(manager, "BILLING_ADMIN", List.of(), true).andExpect(status().isUnprocessableContent());

        // Nobody changes a role they hold, not even to narrow it.
        changeRole(manager, managers, List.of("CC_ROLE_VIEW", "CC_ROLE_MANAGE"), true)
                .andExpect(status().isUnprocessableContent());
        assertThat(roleAsSeenBy(manager, managers).get("held")).isEqualTo(true);
        assertThat(roleAsSeenBy(manager, theirs).get("held")).isEqualTo(false);

        // Super Admin is protected, from a Super Admin too.
        changeRole(root, "SUPER_ADMIN", List.of(), true).andExpect(status().isUnprocessableContent());

        // Two editors at once: the second is told, and nothing is lost.
        Map<String, Object> seen = roleAsSeenBy(root, theirs);
        changeRole(root, theirs, List.of("PLATFORM_SUPPORT_VIEW"), true).andExpect(status().isOk());
        as(root, put(CC + "/roles/" + seen.get("id")).contentType("application/json").content(text(Map.of(
                "version", seen.get("version"), "name", seen.get("name"), "active", true, "permissions", List.of(),
                "reason", "Late"))))
                .andExpect(status().isConflict());
        assertThat(roleAsSeenBy(root, theirs).get("permissions")).isEqualTo(List.of("PLATFORM_SUPPORT_VIEW"));

        // Reading roles is not changing them.
        Session reader = operator("SECURITY_MANAGER");
        createRole(reader, unique("R"), List.of()).andExpect(status().isForbidden());
        changeRole(reader, theirs, List.of(), true).andExpect(status().isForbidden());

        // Every change is in the audit log with its reason.
        as(root, get(CC + "/audit-logs")).andExpect(jsonPath("$.data.items[0].action").value("ROLE_CHANGED"))
                .andExpect(jsonPath("$.data.items[0].reason").value("Changed"));
    }

    @Test
    void aRoleHeldOverOnlyADepartmentOpensNothingHere() throws Exception {
        String code = unique("D");
        String department = JsonPath.read(body(as(root, postJson(CC + "/departments",
                Map.of("code", code, "name", "Dept " + code, "reason", "New"))).andExpect(status().isCreated())),
                "$.data.id");
        String role = role("CC_ROLE_VIEW", "CC_ROLE_MANAGE", "CC_EMPLOYEE_VIEW", "PLATFORM_AUDIT_VIEW");
        Session person = register();
        makeOperator(person, "READ_ONLY_AUDITOR");
        String employee = asDatabaseSuperuser().queryForObject(
                "SELECT id::text FROM control_center.employees WHERE user_id = ?", String.class, person.userId());
        Map<String, Object> place = new HashMap<>(JsonPath.<Map<String, Object>>read(
                body(as(root, get(CC + "/employees/" + employee))), "$.data"));
        place.keySet().retainAll(List.of("version", "fullName", "email", "designation", "managerId", "status"));
        place.putAll(Map.of("departmentId", department, "effectiveOn", TODAY.toString(), "reason", "Placed"));
        as(root, put(CC + "/employees/" + employee).contentType("application/json").content(text(place)))
                .andExpect(status().isOk());
        as(root, put(PLATFORM + "/operators/" + person.userId()).contentType("application/json").content(text(Map.of(
                "roles", List.of(role), "scopes", Map.of(role, "DEPARTMENT"), "active", true, "reason", "Scoped"))))
                .andExpect(status().isNoContent());

        assertThat(answer(person, CC + "/roles")).isEqualTo(403);
        createRole(person, unique("R"), List.of()).andExpect(status().isForbidden());
        assertThat(answer(person, PLATFORM + "/operators")).isEqualTo(403);
        assertThat(sectionsFor(person)).isEmpty();
    }

    /** Being an operator opens nothing by itself: every endpoint names a permission, but the first page. */
    @Test
    void everyControlCenterEndpointNamesAPermission() {
        Set<String> open = new TreeSet<>();
        mappings.getHandlerMethods().forEach((info, handler) -> {
            String path = info.getPatternValues().iterator().next();
            if (!path.startsWith(CC + "/")) {
                return;
            }
            String method = info.getMethodsCondition().getMethods().iterator().next().name();
            PreAuthorize rule = AnnotatedElementUtils.findMergedAnnotation(handler.getMethod(), PreAuthorize.class);
            if (rule == null || rule.value().contains("'PLATFORM_ADMIN'")) {
                open.add(method + " " + path.substring(CC.length()));
            }
        });
        // The first page, and the tasks someone started or was given, for which the database decides task by task.
        assertThat(open).containsExactly(
                "DELETE /task-files/{fileId}", "GET /approval-rules", "GET /approvals", "GET /approvals/{id}",
                "GET /dashboard", "GET /escalations", "GET /hr/attendance", "GET /hr/documents/{documentId}",
                "GET /hr/holidays", "GET /hr/leave", "GET /hr/leave-types", "GET /hr/leave/balances", "GET /hr/me",
                "GET /hr/records/{employeeId}", "GET /hr/records/{employeeId}/documents", "GET /notifications",
                "GET /notifications/preferences", "GET /notifications/unread-count", "GET /performance", "GET /performance/departments/{departmentId}", "GET /performance/departments/{departmentId}/targets",
                "GET /pipelines/{pipeline}/board",
                "GET /pipelines/{pipeline}/records/{id}", "GET /pipelines/{pipeline}/stages", "GET /recruitment/candidates",
                "GET /recruitment/candidates/{id}", "GET /recruitment/candidates/{id}/resume",
                "GET /recruitment/interviews/mine", "GET /recruitment/openings", "GET /recruitment/openings/{id}",
                "GET /security/incidents", "GET /security/incidents/{id}", "GET /task-files/{fileId}", "GET /tasks",
                "GET /tasks/board", "GET /tasks/{id}", "GET /tasks/{id}/activity", "GET /tasks/{id}/comments", "GET /tasks/{id}/escalations",
                "GET /tasks/{id}/files", "GET /workflows", "POST /approvals/{id}/decision",
                "POST /approvals/{id}/withdraw", "POST /escalations/{id}/acknowledge", "POST /hr/attendance/check-in",
                "POST /hr/attendance/check-out", "POST /hr/leave", "POST /hr/leave/{id}/cancel",
                "POST /hr/leave/{id}/decision", "POST /notifications/read-all", "POST /notifications/{id}/read",
                "POST /recruitment/interviews/{id}/scorecard", "POST /security/incidents",
                "POST /security/incidents/{id}/notes", "POST /tasks/{id}/comments", "POST /tasks/{id}/files",
                "POST /tasks/{id}/move", "PUT /notifications/preferences/{type}", "PUT /tasks/{id}",
                "PUT /tasks/{id}/assignees");
    }

    @Test
    void everyReadIsRefusedToAnOperatorWithNoPermissionAndToACustomer() throws Exception {
        Session nobody = operator(role());
        Session customer = register();
        Set<String> reads = new TreeSet<>();
        mappings.getHandlerMethods().forEach((info, handler) -> {
            String path = info.getPatternValues().iterator().next();
            if (path.startsWith(CC + "/") && info.getMethodsCondition().getMethods().iterator().next().name().equals("GET")) {
                reads.add(path.replaceAll("\\{[^}]+}", UUID.randomUUID().toString()));
            }
        });
        assertThat(reads).hasSizeGreaterThan(5);
        // Open to every operator, answering only with what is theirs: lists of nothing, and records that are not there.
        Set<String> ownOnly = Set.of(CC + "/dashboard", CC + "/tasks", CC + "/tasks/board", CC + "/workflows", CC + "/approvals",
                CC + "/approval-rules", CC + "/performance", CC + "/escalations", CC + "/notifications", CC + "/notifications/preferences",
                CC + "/notifications/unread-count", CC + "/hr/attendance", CC + "/hr/holidays", CC + "/hr/leave",
                CC + "/hr/leave-types", CC + "/hr/leave/balances", CC + "/hr/me", CC + "/security/incidents",
                CC + "/recruitment/openings", CC + "/recruitment/candidates", CC + "/recruitment/interviews/mine");
        for (String path : reads) {
            assertThat(answer(customer, path)).as("a customer reading %s", path).isEqualTo(403);
            int answer = answer(nobody, path);
            if (ownOnly.contains(path)) {
                assertThat(answer).as("an operator with no permission reading %s", path).isEqualTo(200);
            } else if (path.startsWith(CC + "/tasks/") || path.startsWith(CC + "/task-files/")
                    || path.startsWith(CC + "/approvals/") || path.startsWith(CC + "/hr/records/")
                    || path.startsWith(CC + "/hr/documents/") || path.startsWith(CC + "/security/incidents/")
                    || path.startsWith(CC + "/recruitment/openings/") || path.startsWith(CC + "/recruitment/candidates/")
                    || path.startsWith(CC + "/pipelines/") || path.startsWith(CC + "/performance/")) {
                assertThat(answer).as("an operator with no permission reading %s", path).isEqualTo(404);
            } else {
                assertThat(answer).as("an operator with no permission reading %s", path).isEqualTo(403);
            }
        }
        as(nobody, get(CC + "/tasks")).andExpect(jsonPath("$.data.totalItems").value(0));
        as(nobody, get(CC + "/approvals")).andExpect(jsonPath("$.data.totalItems").value(0));
        as(nobody, get(CC + "/escalations")).andExpect(jsonPath("$.data.totalItems").value(0));
        assertThat(sectionsFor(nobody)).isEmpty();
        assertThat(answer(customer, CC + "/dashboard")).isEqualTo(403);
    }

    @Test
    void theFirstPageShowsEachReaderOnlyWhatTheyMayRead() throws Exception {
        assertThat(sectionsFor(root)).containsExactlyInAnyOrderElementsOf(SECTIONS);
        assertThat(sectionsFor(operator("HR_MANAGER"))).containsExactly("organisation", "people");
        assertThat(sectionsFor(operator("RECRUITER"))).containsExactly("organisation");
        assertThat(sectionsFor(operator("SECURITY_MANAGER"))).containsExactly("access", "security");
        assertThat(sectionsFor(operator("SUPPORT_ENGINEER"))).containsExactly("customers", "support");
        assertThat(sectionsFor(operator("BILLING_ADMIN"))).containsExactly("billing", "customers");
        assertThat(sectionsFor(operator("DATA_SCIENTIST"))).isEmpty();
    }

    @Test
    void theFirstPagesFiguresAreCountedFromRecords() throws Exception {
        Map<String, Object> before = dashboard(root);
        String code = unique("D");
        String department = JsonPath.read(body(as(root, postJson(CC + "/departments",
                Map.of("code", code, "name", "Dept " + code, "reason", "New"))).andExpect(status().isCreated())),
                "$.data.id");
        as(root, postJson(CC + "/employees", Map.of("fullName", "Asha Rao", "email", uniqueEmail(),
                "status", "PROBATION", "joinedOn", TODAY.toString(), "departmentId", department, "reason", "Hired")))
                .andExpect(status().isCreated());
        as(root, postJson(CC + "/employees", Map.of("fullName", "Ravi Iyer", "email", uniqueEmail(),
                "status", "ACTIVE", "joinedOn", TODAY.minusYears(1).toString(), "reason", "Hired")))
                .andExpect(status().isCreated());
        String extra = role();

        Map<String, Object> after = dashboard(root);
        assertThat(grew(before, after, "people.employees")).isEqualTo(2);
        assertThat(grew(before, after, "people.onProbation")).isEqualTo(1);
        assertThat(grew(before, after, "people.joinedThisMonth")).isEqualTo(1);
        assertThat(grew(before, after, "people.unplaced")).isEqualTo(1);
        assertThat(grew(before, after, "organisation.departments")).isEqualTo(1);
        assertThat(grew(before, after, "organisation.departmentsWithoutHead")).isEqualTo(1);
        assertThat(grew(before, after, "access.roles")).isEqualTo(1);
        assertThat(grew(before, after, "access.unusedRoles")).isEqualTo(1);
        assertThat(JsonPath.<List<Integer>>read(after, "$.people.departments[?(@.id=='" + department + "')].count"))
                .containsExactly(1);
        assertThat(extra).isNotBlank();
    }

    private static long grew(Map<String, Object> before, Map<String, Object> after, String path) {
        return ((Number) JsonPath.read(after, "$." + path)).longValue()
                - ((Number) JsonPath.read(before, "$." + path)).longValue();
    }
}
