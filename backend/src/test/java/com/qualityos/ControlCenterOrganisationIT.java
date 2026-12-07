package com.qualityos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.qualityos.common.tenant.TenantContext;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;

/** The company's departments, teams and people, and roles that reach only part of them. */
class ControlCenterOrganisationIT extends AbstractIntegrationTest {

    private static final String PLATFORM = "/api/v1/platform";
    private static final String CC = "/api/v1/control-center";
    private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Kolkata"));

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

    private ResultActions send(Session by, String path, Map<String, Object> request) throws Exception {
        return as(by, put(path).contentType("application/json").content(text(request)));
    }

    private String made(ResultActions result) throws Exception {
        return JsonPath.read(body(result.andExpect(status().isCreated())), "$.data.id");
    }

    private static String unique(String prefix) {
        return prefix + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
    }

    private String department() throws Exception {
        String code = unique("D");
        return made(as(root, postJson(CC + "/departments", Map.of("code", code, "name", "Dept " + code, "reason", "New"))));
    }

    private String team(String department) throws Exception {
        return made(as(root, postJson(CC + "/teams",
                Map.of("departmentId", department, "name", unique("Team "), "reason", "New"))));
    }

    private Map<String, Object> newEmployee(String department, String team) {
        Map<String, Object> request = new HashMap<>(Map.of("fullName", unique("Person "),
                "email", UUID.randomUUID() + "@example.com", "status", "ACTIVE",
                "joinedOn", TODAY.minusDays(30).toString(), "reason", "Hired"));
        request.put("departmentId", department);
        request.put("teamId", team);
        return request;
    }

    private String employee(String department, String team) throws Exception {
        return made(as(root, postJson(CC + "/employees", newEmployee(department, team))));
    }

    private String idOf(Session session) {
        return asDatabaseSuperuser().queryForObject(
                "SELECT id::text FROM control_center.employees WHERE user_id = ?", String.class, session.userId());
    }

    /** The employee as they stand, ready to be sent back with something changed. */
    private Map<String, Object> current(String id) throws Exception {
        Map<String, Object> request = new HashMap<>(JsonPath.<Map<String, Object>>read(
                body(as(root, get(CC + "/employees/" + id))), "$.data"));
        request.keySet().retainAll(List.of("version", "fullName", "email", "designation", "departmentId", "teamId",
                "managerId", "status"));
        request.put("effectiveOn", TODAY.toString());
        request.put("reason", "Changed");
        return request;
    }

    private ResultActions change(Session by, String id, Object... pairs) throws Exception {
        Map<String, Object> request = current(id);
        for (int i = 0; i < pairs.length; i += 2) {
            request.put((String) pairs[i], pairs[i + 1]);
        }
        return send(by, CC + "/employees/" + id, request);
    }

    private ResultActions changePlace(String kind, String id, Object... pairs) throws Exception {
        Map<String, Object> request = new HashMap<>(JsonPath.<List<Map<String, Object>>>read(
                body(as(root, get(CC + "/" + kind))), "$.data[?(@.id=='" + id + "')]").getFirst());
        request.keySet().retainAll(List.of("version", "name", "description", "headId", "leadId", "active"));
        request.put("reason", "Changed");
        for (int i = 0; i < pairs.length; i += 2) {
            request.put((String) pairs[i], pairs[i + 1]);
        }
        return send(root, CC + "/" + kind + "/" + id, request);
    }

    private String role(String... permissions) throws Exception {
        String code = unique("R");
        as(root, postJson(CC + "/roles", Map.of("code", code, "name", "Role " + code, "permissions", List.of(permissions),
                "reason", "Needed"))).andExpect(status().isCreated());
        return code;
    }

    private Session operator(String role) throws Exception {
        Session session = register();
        makeOperator(session, role);
        return session;
    }

    private ResultActions give(Session by, Session to, String role, String scope) throws Exception {
        return send(by, PLATFORM + "/operators/" + to.userId(),
                Map.of("roles", List.of(role), "scopes", Map.of(role, scope), "active", true, "reason", "Scoped"));
    }

    /** Someone placed there who holds this over only that part. */
    private Session scoped(String scope, String department, String team, String... permissions) throws Exception {
        String role = role(permissions);
        Session session = operator(role);
        change(root, idOf(session), "departmentId", department, "teamId", team).andExpect(status().isOk());
        give(root, session, role, scope).andExpect(status().isNoContent());
        return session;
    }

    private int reads(Session by, String path) throws Exception {
        return as(by, get(CC + path)).andReturn().getResponse().getStatus();
    }


    private void refused(ResultActions result, String why) throws Exception {
        result.andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error.message").value(containsString(why)));
    }

    @Test
    void startsWithTheFiveDepartments() throws Exception {
        assertThat(JsonPath.<List<String>>read(body(as(root, get(CC + "/departments"))), "$.data[*].code"))
                .contains("SUPPORT", "SALES", "HR", "SECURITY", "ANALYTICS");
    }

    @Test
    void anEmployeesWholeHistoryCanBeReadBack() throws Exception {
        String from = department();
        String to = department();
        String firstTeam = team(from);
        String secondTeam = team(to);
        String manager = employee(from, null);
        String id = employee(from, firstTeam);
        change(root, id, "designation", "Engineer", "effectiveOn", TODAY.minusDays(20).toString()).andExpect(status().isOk());
        change(root, id, "managerId", manager, "effectiveOn", TODAY.minusDays(15).toString()).andExpect(status().isOk());
        change(root, id, "departmentId", to, "teamId", secondTeam, "effectiveOn", TODAY.minusDays(10).toString(),
                "reason", "Reorganised").andExpect(status().isOk());
        change(root, id, "status", "ON_LEAVE", "effectiveOn", TODAY.minusDays(5).toString()).andExpect(status().isOk());
        change(root, id, "status", "EXITED", "effectiveOn", TODAY.minusDays(1).toString()).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.exitedOn").value(TODAY.minusDays(1).toString()));
        change(root, id, "status", "ACTIVE").andExpect(status().isOk()).andExpect(jsonPath("$.data.exitedOn").isEmpty());

        as(root, get(CC + "/employees/" + id + "/history")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].kind").value(contains("REJOINED", "EXITED", "STATUS_CHANGED", "TRANSFERRED",
                        "MANAGER_CHANGED", "DESIGNATION_CHANGED", "JOINED")))
                .andExpect(jsonPath("$.data[*].sequence").value(contains(7, 6, 5, 4, 3, 2, 1)))
                .andExpect(jsonPath("$.data[3].reason").value("Reorganised"))
                .andExpect(jsonPath("$.data[3].effectiveOn").value(TODAY.minusDays(10).toString()))
                .andExpect(jsonPath("$.data[3].changedBy").value("Test User"))
                .andExpect(jsonPath("$.data[3].designation").value("Engineer"));
        List<String> departments = JsonPath.read(body(as(root, get(CC + "/employees/" + id + "/history"))),
                "$.data[*].departmentName");
        assertThat(departments.get(6)).isNotEqualTo(departments.get(3));
        assertThat(departments.get(0)).isEqualTo(departments.get(3));
        // The audit names the department as well.
        as(root, get(CC + "/audit-logs").param("size", "100"))
                .andExpect(jsonPath("$.data.items[0].action").value("EMPLOYEE_CHANGED"))
                .andExpect(jsonPath("$.data.items[0].department").value(departments.getFirst()));
    }

    @Test
    void departmentsAndTeamsAreCreatedChangedAndClosed() throws Exception {
        String department = department();
        String other = department();
        String team = team(department);
        String person = employee(department, team);
        String outsider = employee(other, null);

        refused(changePlace("departments", department, "headId", outsider), "works there");
        refused(changePlace("teams", team, "leadId", outsider), "works there");
        changePlace("departments", department, "headId", person).andExpect(status().isOk());
        changePlace("teams", team, "leadId", person).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.employees").value(1));
        refused(changePlace("departments", department, "active", false), "first");
        refused(changePlace("teams", team, "active", false), "first");
        // Whoever leads is replaced before moving on.
        refused(change(root, person, "departmentId", other, "teamId", null), "head the department");
        refused(change(root, person, "teamId", null), "lead the team");
        refused(change(root, person, "status", "EXITED"), "head the department");
        changePlace("departments", department, "headId", null).andExpect(status().isOk());
        changePlace("teams", team, "leadId", null).andExpect(status().isOk());
        change(root, person, "departmentId", other, "teamId", null).andExpect(status().isOk());
        refused(changePlace("departments", department, "active", false), "first");
        changePlace("teams", team, "active", false).andExpect(status().isOk());
        changePlace("departments", department, "active", false).andExpect(status().isOk());
        refused(change(root, person, "departmentId", department), "active department");
        refused(changePlace("teams", team, "active", true), "active department");
        as(root, postJson(CC + "/teams", Map.of("departmentId", department, "name", "X", "reason", "x")))
                .andExpect(status().isUnprocessableContent());

        changePlace("departments", other, "version", 99).andExpect(status().isConflict());
        changePlace("departments", other, "name", "hUMAN resources").andExpect(status().isConflict());
        as(root, postJson(CC + "/departments", Map.of("code", "SUPPORT", "name", unique("x"), "reason", "x")))
                .andExpect(status().isConflict());
        send(root, CC + "/departments/" + UUID.randomUUID(),
                Map.of("version", 0, "name", "x", "active", true, "reason", "x")).andExpect(status().isNotFound());
    }

    @Test
    void refusesWhatMakesNoSense() throws Exception {
        String department = department();
        String team = team(department);
        String other = department();
        String boss = employee(department, null);
        String middle = employee(department, null);
        String junior = employee(department, null);
        change(root, middle, "managerId", boss).andExpect(status().isOk());
        change(root, junior, "managerId", middle).andExpect(status().isOk());
        refused(change(root, boss, "managerId", junior), "already reports");
        refused(change(root, boss, "managerId", boss), "already reports");
        refused(change(root, boss, "status", "EXITED"), "report to them");
        refused(change(root, junior, "departmentId", other, "teamId", team), "team");
        refused(change(root, junior, "departmentId", null, "teamId", team), "team");
        refused(change(root, junior, "managerId", UUID.randomUUID().toString()), "manager");
        refused(change(root, junior, "effectiveOn", TODAY.plusDays(1).toString()), "date");
        refused(change(root, junior, "effectiveOn", TODAY.minusDays(3).toString()), "date");
        change(root, junior, "status", "RETIRED").andExpect(status().isBadRequest());
        change(root, junior, "version", 77).andExpect(status().isConflict());
        Map<String, Object> again = newEmployee(department, null);
        again.put("email", ((String) current(junior).get("email")).toUpperCase());
        as(root, postJson(CC + "/employees", again)).andExpect(status().isConflict());
        Map<String, Object> future = newEmployee(department, null);
        future.put("joinedOn", TODAY.plusDays(1).toString());
        refused(as(root, postJson(CC + "/employees", future)), "date");
        refused(change(root, idOf(root), "designation", "Emperor"), "own record");
        change(root, junior, "status", "EXITED").andExpect(status().isOk());
        refused(change(root, middle, "managerId", junior), "manager");
        assertThat(reads(root, "/employees/" + UUID.randomUUID())).isEqualTo(404);
        assertThat(reads(root, "/employees/" + UUID.randomUUID() + "/history")).isEqualTo(404);
    }

    @Test
    void theListIsSearchedFilteredAndPaged() throws Exception {
        String department = department();
        String team = team(department);
        String first = employee(department, team);
        String second = employee(department, null);
        String name = (String) current(first).get("fullName");
        String list = CC + "/employees";
        as(root, get(list).param("q", name.toLowerCase())).andExpect(jsonPath("$.data.items[*].id").value(contains(first)));
        as(root, get(list).param("departmentId", department).param("size", "1"))
                .andExpect(jsonPath("$.data.totalItems").value(2)).andExpect(jsonPath("$.data.totalPages").value(2));
        as(root, get(list).param("teamId", team)).andExpect(jsonPath("$.data.items[*].id").value(contains(first)));
        as(root, get(list).param("q", "%")).andExpect(jsonPath("$.data.totalItems").value(0));
        change(root, second, "status", "EXITED").andExpect(status().isOk());
        as(root, get(list).param("departmentId", department)).andExpect(jsonPath("$.data.totalItems").value(1));
        as(root, get(list).param("departmentId", department).param("status", "ANY"))
                .andExpect(jsonPath("$.data.totalItems").value(2));
        as(root, get(list).param("departmentId", department).param("status", "EXITED"))
                .andExpect(jsonPath("$.data.items[*].id").value(contains(second)));
        as(root, get(list).param("status", "NONSENSE")).andExpect(status().isBadRequest());
        as(root, get(list).param("size", "101")).andExpect(status().isBadRequest());
        as(root, get(list).param("page", String.valueOf(Integer.MAX_VALUE))).andExpect(status().isOk());
    }

    @Test
    void aDepartmentManagerReachesTheirDepartmentAndNothingElse() throws Exception {
        String own = department();
        String ownTeam = team(own);
        String other = department();
        String mate = employee(own, null);
        String stranger = employee(other, null);
        String placeless = employee(null, null);
        Session manager = scoped("DEPARTMENT", own, null, "CC_EMPLOYEE_VIEW", "CC_EMPLOYEE_MANAGE");

        List<String> seen = JsonPath.read(body(as(manager, get(CC + "/employees").param("size", "100").param("status", "ANY"))),
                "$.data.items[*].id");
        assertThat(seen).containsExactlyInAnyOrder(mate, idOf(manager));
        assertThat(JsonPath.<List<String>>read(body(as(manager, get(CC + "/hierarchy"))), "$.data[*].id"))
                .containsExactlyInAnyOrder(mate, idOf(manager));
        as(manager, get(CC + "/employees").param("departmentId", other)).andExpect(jsonPath("$.data.totalItems").value(0));
        for (String hidden : List.of(stranger, placeless)) {
            assertThat(reads(manager, "/employees/" + hidden)).isEqualTo(404);
            assertThat(reads(manager, "/employees/" + hidden + "/history")).isEqualTo(404);
            change(manager, hidden, "designation", "Mine").andExpect(status().isNotFound());
        }
        change(manager, mate, "teamId", ownTeam, "designation", "Engineer").andExpect(status().isOk());
        refused(change(manager, mate, "departmentId", other, "teamId", null), "own department");
        refused(change(manager, mate, "departmentId", null, "teamId", null), "own department");
        as(manager, postJson(CC + "/employees", newEmployee(own, null))).andExpect(status().isCreated());
        refused(as(manager, postJson(CC + "/employees", newEmployee(other, null))), "own department");
        refused(as(manager, postJson(CC + "/employees", newEmployee(null, null))), "own department");
        refused(change(manager, idOf(manager), "designation", "Head"), "own record");
        assertThat(reads(manager, "/departments")).isEqualTo(200);
        as(manager, postJson(CC + "/departments", Map.of("code", "X1", "name", "x", "reason", "x"))).andExpect(status().isForbidden());

        // Moved away, they do not take it with them.
        change(root, idOf(manager), "departmentId", other, "teamId", null).andExpect(status().isOk());
        assertThat(reads(manager, "/employees")).isEqualTo(403);
        assertThat(asDatabaseSuperuser().queryForObject("SELECT count(*) FROM control_center.employee_roles "
                + "WHERE employee_id = ?::uuid AND ended_by = ? AND scope = 'DEPARTMENT'", Integer.class, idOf(manager),
                root.userId())).isEqualTo(1);
    }

    @Test
    void aTeamLeadReachesTheirTeamOnly() throws Exception {
        String department = department();
        String team = team(department);
        String otherTeam = team(department);
        String member = employee(department, team);
        String neighbour = employee(department, otherTeam);
        Session lead = scoped("TEAM", department, team, "CC_EMPLOYEE_VIEW");
        assertThat(reads(lead, "/employees/" + member)).isEqualTo(200);
        assertThat(reads(lead, "/employees/" + neighbour)).isEqualTo(404);
        // Reading is not changing.
        change(lead, member, "designation", "x").andExpect(status().isForbidden());
        as(lead, get(CC + "/employees/" + member)).andExpect(jsonPath("$.data.editable").value(false))
                .andExpect(jsonPath("$.data.roles").isEmpty());
        change(root, idOf(lead), "teamId", otherTeam).andExpect(status().isOk());
        assertThat(reads(lead, "/employees")).isEqualTo(403);
    }

    /** Managing reaches a department and reading the whole organisation: the one does not stretch to the other. */
    @Test
    void eachPermissionReachesOnlyAsFarAsItsOwnRole() throws Exception {
        String own = department();
        String other = department();
        String stranger = employee(other, null);
        String reading = role("CC_EMPLOYEE_VIEW");
        String managing = role("CC_EMPLOYEE_MANAGE");
        Session session = operator(reading);
        change(root, idOf(session), "departmentId", own).andExpect(status().isOk());
        send(root, PLATFORM + "/operators/" + session.userId(), Map.of("roles", List.of(reading, managing),
                "scopes", Map.of(managing, "DEPARTMENT"), "active", true, "reason", "x")).andExpect(status().isNoContent());
        as(session, get(CC + "/employees/" + stranger)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.editable").value(false));
        change(session, stranger, "designation", "x").andExpect(status().isNotFound());
        // Saying nothing about scope keeps it.
        send(root, PLATFORM + "/operators/" + session.userId(), Map.of("roles", List.of(reading, managing),
                "active", true, "reason", "x")).andExpect(status().isNoContent());
        change(session, stranger, "designation", "x").andExpect(status().isNotFound());
    }

    @Test
    void aLimitedRoleOpensNothingOrganisationWideAndCannotBePassedOn() throws Exception {
        String own = department();
        String role = role("CC_EMPLOYEE_VIEW", "CC_ORG_MANAGE", "PLATFORM_OPERATOR_MANAGE", "PLATFORM_PLAN_VIEW", "CC_ROLE_VIEW");
        Session session = operator(role);
        change(root, idOf(session), "departmentId", own).andExpect(status().isOk());
        give(root, session, role, "DEPARTMENT").andExpect(status().isNoContent());
        List<String> held = JsonPath.read(body(as(session, get("/api/v1/auth/me"))), "$.data.permissions");
        assertThat(held).contains("CC_EMPLOYEE_VIEW").doesNotContain("CC_ORG_MANAGE", "PLATFORM_OPERATOR_MANAGE",
                "PLATFORM_PLAN_VIEW", "CC_ROLE_VIEW");
        assertThatThrownBy(() -> inDatabase(session,
                "SELECT control_center.department_save(NULL, NULL, 'X9', 'x', NULL, NULL, true, 'r', NULL, NULL)"))
                .rootCause().hasMessageContaining("platform permission required");
        // Someone who gives roles, and holds this one only over their department.
        String giving = role("PLATFORM_OPERATOR_MANAGE");
        String viewing = role("CC_EMPLOYEE_VIEW");
        Session giver = operator(giving);
        change(root, idOf(giver), "departmentId", own).andExpect(status().isOk());
        send(root, PLATFORM + "/operators/" + giver.userId(), Map.of("roles", List.of(giving, viewing),
                "scopes", Map.of(viewing, "DEPARTMENT"), "active", true, "reason", "x")).andExpect(status().isNoContent());
        Session junior = operator(role("PLATFORM_OPERATOR_MANAGE"));
        give(giver, junior, viewing, "ORGANISATION").andExpect(status().isUnprocessableContent());
        change(root, idOf(junior), "departmentId", own).andExpect(status().isOk());
        give(giver, junior, viewing, "DEPARTMENT").andExpect(status().isUnprocessableContent());
    }

    @Test
    void aScopeMustMeanSomething() throws Exception {
        String viewing = role("CC_EMPLOYEE_VIEW");
        String plans = role("PLATFORM_PLAN_VIEW");
        Session session = operator(plans);
        refused(give(root, session, viewing, "DEPARTMENT"), "limited");
        change(root, idOf(session), "departmentId", department()).andExpect(status().isOk());
        refused(give(root, session, viewing, "TEAM"), "limited");
        refused(give(root, session, plans, "DEPARTMENT"), "limited");
        refused(give(root, session, "SUPER_ADMIN", "DEPARTMENT"), "limited");
        give(root, session, viewing, "GALAXY").andExpect(status().isBadRequest());
        give(root, session, viewing, "DEPARTMENT").andExpect(status().isNoContent());
        as(root, get(PLATFORM + "/operators?q=" + session.email()))
                .andExpect(jsonPath("$.data.items[?(@.userId=='" + session.userId() + "')].scopes[0]").value(contains("DEPARTMENT")));
        // Widening is a change, so it is not one's own to make.
        give(root, session, viewing, "ORGANISATION").andExpect(status().isNoContent());
        refused(give(root, root, "SUPER_ADMIN", "DEPARTMENT"), "own roles");
    }

    private ResultActions invite(String email, String role, String scope) throws Exception {
        return as(root, postJson(PLATFORM + "/invitations",
                Map.of("email", email, "role", role, "scope", scope, "reason", "Joining")));
    }

    private ResultActions accept(String email) throws Exception {
        return mvc.perform(postJson("/api/v1/auth/invitations/accept", Map.of("token", mail.awaitToken(email, "invited"),
                "password", "a-long-new-password-1", "fullName", "Invited Person")));
    }

    @Test
    void someoneInvitedKeepsTheRecordTheyAlreadyHad() throws Exception {
        String department = department();
        Map<String, Object> request = newEmployee(department, null);
        String email = (String) request.get("email");
        String viewing = role("CC_EMPLOYEE_VIEW");
        refused(invite(email, viewing, "DEPARTMENT"), "limited");
        String id = made(as(root, postJson(CC + "/employees", request)));
        invite(email, viewing, "DEPARTMENT").andExpect(status().isNoContent());
        accept(email).andExpect(status().isOk());
        as(root, get(CC + "/employees/" + id)).andExpect(jsonPath("$.data.linked").value(true))
                .andExpect(jsonPath("$.data.hasAccess").value(true))
                .andExpect(jsonPath("$.data.roles[0]").value(containsString("own department")));
        as(root, get(CC + "/employees").param("q", email)).andExpect(jsonPath("$.data.totalItems").value(1));
        refused(change(root, id, "email", "other-" + email), "sign in");
    }

    @Test
    void movingOrLeavingWithdrawsAnInvitationThatNoLongerFits() throws Exception {
        String department = department();
        String viewing = role("CC_EMPLOYEE_VIEW");
        Map<String, Object> request = newEmployee(department, null);
        String email = (String) request.get("email");
        String id = made(as(root, postJson(CC + "/employees", request)));
        invite(email, viewing, "DEPARTMENT").andExpect(status().isNoContent());
        change(root, id, "departmentId", department()).andExpect(status().isOk());
        assertThat(accept(email).andReturn().getResponse().getStatus()).isBetween(400, 499);

        Map<String, Object> second = newEmployee(department, null);
        String leaving = (String) second.get("email");
        String leaver = made(as(root, postJson(CC + "/employees", second)));
        invite(leaving, viewing, "ORGANISATION").andExpect(status().isNoContent());
        change(root, leaver, "status", "EXITED").andExpect(status().isOk());
        assertThat(accept(leaving).andReturn().getResponse().getStatus()).isBetween(400, 499);
        refused(invite(leaving, viewing, "ORGANISATION"), "left");
    }

    @Test
    void leavingNeedsAccessTakenAwayFirstAndComingBackGivesNone() throws Exception {
        String viewing = role("CC_EMPLOYEE_VIEW");
        Session session = operator(viewing);
        String id = idOf(session);
        refused(change(root, id, "status", "EXITED"), "Operators");
        send(root, PLATFORM + "/operators/" + session.userId(), Map.of("active", false, "reason", "Leaving"))
                .andExpect(status().isNoContent());
        change(root, id, "status", "EXITED").andExpect(status().isOk());
        refused(send(root, PLATFORM + "/operators/" + session.userId(), Map.of("active", true, "reason", "x")), "left");
        change(root, id, "status", "ACTIVE").andExpect(status().isOk());
        assertThat(reads(session, "/employees")).isEqualTo(403);
    }

    @Test
    void ofTwoChangesAtOnceOneIsToldAndTwoCannotMakeACircle() throws Exception {
        String department = department();
        String a = employee(department, null);
        String b = employee(department, null);
        Map<String, Object> same = current(a);
        assertThat(together(() -> send(root, CC + "/employees/" + a, same), () -> send(root, CC + "/employees/" + a, same)))
                .containsExactly(200, 409);
        Map<String, Object> first = current(a);
        first.put("managerId", b);
        Map<String, Object> second = current(b);
        second.put("managerId", a);
        assertThat(together(() -> send(root, CC + "/employees/" + a, first), () -> send(root, CC + "/employees/" + b, second)))
                .containsExactly(200, 422);
    }

    private interface Call {
        ResultActions run() throws Exception;
    }

    private static List<Integer> together(Call... calls) {
        return Stream.of(calls).map(call -> CompletableFuture.supplyAsync(() -> {
            try {
                return call.run().andReturn().getResponse().getStatus();
            } catch (Exception failed) {
                throw new IllegalStateException(failed);
            }
        })).toList().stream().map(CompletableFuture::join).sorted().toList();
    }

    @Test
    void changesNeedThePasswordAgain() throws Exception {
        String department = department();
        Map<String, Object> employee = newEmployee(department, null);
        asDatabaseSuperuser().update("UPDATE platform_admins SET reauthenticated_until = NULL WHERE user_id = ?", root.userId());
        for (ResultActions answer : List.of(as(root, postJson(CC + "/employees", employee)),
                as(root, postJson(CC + "/teams", Map.of("departmentId", department, "name", "x", "reason", "x"))),
                as(root, postJson(CC + "/departments", Map.of("code", "X2", "name", "x", "reason", "x"))))) {
            answer.andExpect(status().isForbidden()).andExpect(jsonPath("$.error.code").value("REAUTHENTICATION_REQUIRED"));
        }
    }

    private void inDatabase(Session session, String call) {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        TenantContext.runAs(session.tenantId(), session.userId(), () -> tx.executeWithoutResult(status -> jdbc.queryForList(call)));
    }

    /** At the database by itself, and whoever in a customer's organisation asks. */
    @Test
    void customersAndOtherTeamsReachNothing() throws Exception {
        Session customer = register();
        Session sales = operator("SALES_MANAGER");
        Session auditor = operator("READ_ONLY_AUDITOR");
        List<String> reads = List.of("/departments", "/teams", "/employees", "/employees/" + idOf(root),
                "/employees/" + idOf(root) + "/history", "/hierarchy");
        List<String> writes = List.of(
                "SELECT control_center.department_save(NULL, NULL, 'X3', 'x', NULL, NULL, true, 'r', NULL, NULL)",
                "SELECT control_center.team_save(NULL, NULL, gen_random_uuid(), 'x', NULL, NULL, true, 'r', NULL, NULL)",
                "SELECT control_center.employee_create('x', 'x@example.com', NULL, NULL, NULL, NULL, 'ACTIVE', current_date, 'r', NULL, NULL)",
                "SELECT control_center.employee_change(gen_random_uuid(), 0, 'x', 'x@example.com', NULL, NULL, NULL, NULL, 'ACTIVE', current_date, 'r', NULL, NULL)");
        List<String> queries = List.of("SELECT * FROM control_center.department_list()",
                "SELECT * FROM control_center.team_list()", "SELECT * FROM control_center.hierarchy()",
                "SELECT * FROM control_center.employee_page(NULL, NULL, NULL, NULL, NULL, 1, 0)",
                "SELECT * FROM control_center.employee_get(gen_random_uuid())",
                "SELECT * FROM control_center.employee_history_of(gen_random_uuid())");
        for (Session session : List.of(customer, sales)) {
            for (String path : reads) {
                assertThat(reads(session, path)).as(path).isEqualTo(403);
            }
            for (String call : Stream.concat(writes.stream(), queries.stream()).toList()) {
                assertThatThrownBy(() -> inDatabase(session, call)).as(call)
                        .rootCause().hasMessageContaining("platform permission required");
            }
        }
        for (String path : reads) {
            assertThat(reads(auditor, path)).as(path).isEqualTo(200);
        }
        for (String call : writes) {
            assertThatThrownBy(() -> inDatabase(auditor, call)).as(call)
                    .rootCause().hasMessageContaining("platform permission required");
        }
    }
}
