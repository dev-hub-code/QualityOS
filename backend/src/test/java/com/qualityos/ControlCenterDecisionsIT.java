package com.qualityos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.qualityos.controlcenter.service.DecisionService;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.test.web.servlet.ResultActions;

/** Slice 2b: approvals that someone other than whoever asked gives, and escalation of what waits too long. */
class ControlCenterDecisionsIT extends AbstractIntegrationTest {

    private static final String CC = "/api/v1/control-center";
    private static final String PLATFORM = "/api/v1/platform";
    private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Kolkata"));

    @Autowired
    private DecisionService decisions;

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

    private ResultActions putJson(Session by, String path, Object request) throws Exception {
        return as(by, put(path).contentType("application/json").content(text(request)));
    }

    private int answer(Session by, String path) throws Exception {
        return as(by, get(path)).andReturn().getResponse().getStatus();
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

    private String employeeOf(Session session) {
        return asDatabaseSuperuser().queryForObject(
                "SELECT id::text FROM control_center.employees WHERE user_id = ?", String.class, session.userId());
    }

    private String department() throws Exception {
        String code = unique("D");
        return JsonPath.read(body(as(root, postJson(CC + "/departments",
                Map.of("code", code, "name", "Dept " + code, "reason", "New"))).andExpect(status().isCreated())),
                "$.data.id");
    }

    /** Moves someone, and gives them a manager, as an HR change would. */
    private void position(Session session, String department, Session manager) throws Exception {
        String employee = employeeOf(session);
        Map<String, Object> request = new HashMap<>(JsonPath.<Map<String, Object>>read(
                body(as(root, get(CC + "/employees/" + employee))), "$.data"));
        request.keySet().retainAll(List.of("version", "fullName", "email", "designation", "managerId", "status",
                "departmentId"));
        if (department != null) {
            request.put("departmentId", department);
        }
        if (manager != null) {
            request.put("managerId", employeeOf(manager));
        }
        request.putAll(Map.of("effectiveOn", TODAY.toString(), "reason", "Placed"));
        putJson(root, CC + "/employees/" + employee, request).andExpect(status().isOk());
    }

    private void giveScoped(Session session, String role, String scope) throws Exception {
        putJson(root, PLATFORM + "/operators/" + session.userId(), Map.of("roles", List.of(role),
                "scopes", Map.of(role, scope), "active", true, "reason", "Scoped")).andExpect(status().isNoContent());
    }

    private String rule(int needed, boolean self, Object... more) throws Exception {
        Map<String, Object> request = new HashMap<>(Map.of("code", unique("AR"), "name", "Rule " + UUID.randomUUID(),
                "approverPermission", "CC_APPROVE", "approvalsNeeded", needed, "selfApproval", self, "reason", "Needed"));
        for (int i = 0; i < more.length; i += 2) {
            request.put((String) more[i], more[i + 1]);
        }
        return JsonPath.read(body(as(root, postJson(CC + "/approval-rules", request)).andExpect(status().isCreated())),
                "$.data.id");
    }

    private String ask(Session by, String rule, Object... more) throws Exception {
        Map<String, Object> request = new HashMap<>(Map.of("ruleId", rule, "title", "Buy " + UUID.randomUUID()));
        for (int i = 0; i < more.length; i += 2) {
            request.put((String) more[i], more[i + 1]);
        }
        return JsonPath.read(body(as(by, postJson(CC + "/approvals", request)).andExpect(status().isCreated())), "$.data.id");
    }

    private ResultActions decide(Session by, String request, String decision, String note) throws Exception {
        Map<String, Object> body = new HashMap<>(Map.of("decision", decision));
        if (note != null) {
            body.put("note", note);
        }
        return as(by, postJson(CC + "/approvals/" + request + "/decision", body));
    }

    private Map<String, Object> read(Session by, String request) throws Exception {
        return JsonPath.read(body(as(by, get(CC + "/approvals/" + request)).andExpect(status().isOk())), "$.data");
    }

    private void waited(String request, int hours) {
        asDatabaseSuperuser().update("UPDATE control_center.approval_requests SET created_at = now() - make_interval(hours => ?) "
                + "WHERE id = ?::uuid", hours, request);
    }

    private List<Map<String, Object>> escalationsOf(String column, String id) {
        return asDatabaseSuperuser().queryForList("SELECT escalated_to::text AS escalated_to, waiting_on::text AS waiting_on "
                + "FROM control_center.escalations WHERE " + column + " = ?::uuid", id);
    }

    /** The slice is done when self-approval is refused by the database. */
    @Test
    void whoeverAskedCannotApproveItEvenWritingToTheDatabaseDirectly() throws Exception {
        Session asker = operator(role("CC_APPROVAL_REQUEST", "CC_APPROVE"));
        String request = ask(asker, rule(1, false));
        Map<String, Object> seen = read(asker, request);
        assertThat(seen.get("access")).isEqualTo("ASKED");
        assertThat(seen.get("mayDecide")).isEqualTo(false);
        assertThat(seen.get("mayWithdraw")).isEqualTo(true);

        decide(asker, request, "APPROVED", null).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.message").value("You asked for this, so someone else must decide it."));
        // Nothing the application does could get round it: the table refuses the row itself, from anyone.
        String me = employeeOf(asker);
        assertThatThrownBy(() -> asDatabaseSuperuser().update("INSERT INTO control_center.approval_actions "
                + "(request_id, actor_id, action) VALUES (?::uuid, ?::uuid, 'APPROVED')", request, me))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("cannot decide it");
        assertThat(read(asker, request).get("status")).isEqualTo("PENDING");

        // Someone else decides it, and what was decided is never changed or removed.
        Session approver = operator(role("CC_APPROVE"));
        decide(approver, request, "APPROVED", "Fine").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("APPROVED"))
                .andExpect(jsonPath("$.data.actions[0].actor").isNotEmpty());
        assertThatThrownBy(() -> asDatabaseSuperuser().update(
                "UPDATE control_center.approval_actions SET action = 'REJECTED', note = 'No' WHERE request_id = ?::uuid", request))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> asDatabaseSuperuser().update(
                "DELETE FROM control_center.approval_actions WHERE request_id = ?::uuid", request))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> asDatabaseSuperuser().update(
                "UPDATE control_center.approval_requests SET status = 'REJECTED' WHERE id = ?::uuid", request))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> asDatabaseSuperuser().update("INSERT INTO control_center.approval_actions "
                + "(request_id, actor_id, action, note) VALUES (?::uuid, ?::uuid, 'REJECTED', 'Late')", request,
                employeeOf(root))).isInstanceOf(DataAccessException.class).hasMessageContaining("already approved");
    }

    @Test
    void aRuleCanLetWhoeverAskedApproveTheirOwn() throws Exception {
        Session asker = operator(role("CC_APPROVAL_REQUEST", "CC_APPROVE"));
        String request = ask(asker, rule(1, true));
        assertThat(read(asker, request).get("mayDecide")).isEqualTo(true);
        decide(asker, request, "APPROVED", null).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("APPROVED"));
    }

    @Test
    void aRequestNeedingTwoIsApprovedByTwoDifferentPeople() throws Exception {
        Session asker = operator(role("CC_APPROVAL_REQUEST"));
        String approve = role("CC_APPROVE");
        Session first = operator(approve);
        Session second = operator(approve);
        String rule = rule(2, false);
        String request = ask(asker, rule);

        as(first, get(CC + "/approvals?view=DECIDE&q=" + read(asker, request).get("number")))
                .andExpect(jsonPath("$.data.totalItems").value(1));
        decide(first, request, "APPROVED", null).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PENDING"));
        // One person counts once.
        decide(first, request, "APPROVED", null).andExpect(status().isConflict());
        as(first, get(CC + "/approvals?view=DECIDE&q=" + read(asker, request).get("number")))
                .andExpect(jsonPath("$.data.totalItems").value(0));
        decide(second, request, "APPROVED", null).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("APPROVED"))
                .andExpect(jsonPath("$.data.actions.length()").value(2));
        decide(operator(approve), request, "REJECTED", "Too late").andExpect(status().isConflict());

        // A change to the rule is for requests made after it.
        Map<String, Object> listed = JsonPath.<List<Map<String, Object>>>read(
                body(as(root, get(CC + "/approval-rules"))), "$.data[?(@.id=='" + rule + "')]").getFirst();
        putJson(root, CC + "/approval-rules/" + rule, Map.of("version", listed.get("version"), "name", listed.get("name"),
                "approverPermission", "CC_APPROVE", "approvalsNeeded", 1, "selfApproval", false, "active", true,
                "reason", "One is enough")).andExpect(status().isOk());
        String earlier = ask(asker, rule);
        assertThat(read(asker, request).get("approvalsNeeded")).isEqualTo(2);
        assertThat(read(asker, earlier).get("approvalsNeeded")).isEqualTo(1);
        as(root, get(CC + "/audit-logs")).andExpect(jsonPath("$.data.items[0].action").value("APPROVAL_RULE_CHANGED"));
    }

    @Test
    void twoApproversAtOnceBothCount() throws Exception {
        Session asker = operator(role("CC_APPROVAL_REQUEST"));
        String approve = role("CC_APPROVE");
        List<Session> approvers = List.of(operator(approve), operator(approve));
        String request = ask(asker, rule(2, false));
        CountDownLatch go = new CountDownLatch(1);
        List<CompletableFuture<Integer>> answers = new ArrayList<>();
        for (Session by : approvers) {
            answers.add(CompletableFuture.supplyAsync(() -> {
                try {
                    go.await();
                    return decide(by, request, "APPROVED", null).andReturn().getResponse().getStatus();
                } catch (Exception ex) {
                    throw new IllegalStateException(ex);
                }
            }));
        }
        go.countDown();
        assertThat(answers.stream().map(CompletableFuture::join).toList()).containsOnly(200);
        assertThat(read(asker, request).get("status")).isEqualTo("APPROVED");
    }

    @Test
    void aRejectionSaysWhyAndDecidesAndOnlyWhoeverAskedWithdraws() throws Exception {
        Session asker = operator(role("CC_APPROVAL_REQUEST"));
        Session approver = operator(role("CC_APPROVE"));
        String rule = rule(2, false);
        String rejected = ask(asker, rule);
        decide(approver, rejected, "REJECTED", null).andExpect(status().isUnprocessableContent());
        decide(approver, rejected, "REJECTED", "Over budget").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("REJECTED"))
                .andExpect(jsonPath("$.data.actions[0].note").value("Over budget"));

        String withdrawn = ask(asker, rule);
        as(approver, postJson(CC + "/approvals/" + withdrawn + "/withdraw", Map.of())).andExpect(status().isForbidden());
        as(asker, postJson(CC + "/approvals/" + withdrawn + "/withdraw", Map.of("note", "Not needed")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("WITHDRAWN"));
        decide(approver, withdrawn, "APPROVED", null).andExpect(status().isConflict());
    }

    @Test
    void requestsOpenOnlyAsFarAsTheReadersRolesReach() throws Exception {
        String ours = department();
        String theirs = department();
        Session lead = operator(role());
        position(lead, ours, null);
        giveScoped(lead, "DEPARTMENT_LEAD", "DEPARTMENT");
        Session asker = operator(role("CC_APPROVAL_REQUEST"));
        String general = asDatabaseSuperuser().queryForObject(
                "SELECT id::text FROM control_center.approval_rules WHERE code = 'GENERAL'", String.class);
        String inside = ask(asker, general, "departmentId", ours);
        String outside = ask(asker, general, "departmentId", theirs);

        assertThat(read(lead, inside).get("mayDecide")).isEqualTo(true);
        decide(lead, inside, "APPROVED", null).andExpect(status().isOk());
        assertThat(answer(lead, CC + "/approvals/" + outside)).isEqualTo(404);
        decide(lead, outside, "APPROVED", null).andExpect(status().isNotFound());

        // Audit reads every request and decides none.
        Session auditor = operator("READ_ONLY_AUDITOR");
        assertThat(read(auditor, outside).get("access")).isEqualTo("VIEW");
        decide(auditor, outside, "APPROVED", null).andExpect(status().isForbidden());
        // Someone with no role in it does not know it is there.
        Session stranger = operator(role());
        assertThat(answer(stranger, CC + "/approvals/" + outside)).isEqualTo(404);
        as(stranger, postJson(CC + "/approvals", Map.of("ruleId", general, "title", "Mine"))).andExpect(status().isForbidden());
        assertThat(answer(register(), CC + "/approvals/" + outside)).isEqualTo(403);

        // A rule for one department is for its requests only.
        String theirsOnly = rule(1, false, "departmentId", theirs);
        as(asker, postJson(CC + "/approvals", Map.of("ruleId", theirsOnly, "title", "Wrong place", "departmentId", ours)))
                .andExpect(status().isUnprocessableContent());
    }

    @Test
    void onlyWhoeverManagesRulesChangesThem() throws Exception {
        Session approver = operator(role("CC_APPROVE", "CC_APPROVAL_REQUEST"));
        as(approver, postJson(CC + "/approval-rules", Map.of("code", unique("AR"), "name", "Mine", "approverPermission",
                "CC_APPROVE", "approvalsNeeded", 1, "reason", "Mine"))).andExpect(status().isForbidden());
        assertThat(answer(approver, CC + "/escalation-rules")).isEqualTo(403);
        assertThat(answer(approver, CC + "/escalations?view=ALL")).isEqualTo(403);
        as(root, postJson(CC + "/approval-rules", Map.of("code", unique("AR"), "name", "Bad", "approverPermission",
                "NOT_A_PERMISSION", "approvalsNeeded", 1, "reason", "Bad"))).andExpect(status().isUnprocessableContent());
    }

    @Test
    void anApprovalWaitingTooLongGoesToTheAskersManagerOnce() throws Exception {
        Session manager = operator(role());
        Session asker = operator(role("CC_APPROVAL_REQUEST"));
        position(asker, null, manager);
        String request = ask(asker, rule(1, false));
        assertThat(answer(manager, CC + "/approvals/" + request)).isEqualTo(404);

        waited(request, 47);
        decisions.escalateDue();
        assertThat(escalationsOf("request_id", request)).isEmpty();
        waited(request, 49);
        decisions.escalateDue();
        decisions.escalateDue();
        List<Map<String, Object>> escalated = escalationsOf("request_id", request);
        assertThat(escalated).hasSize(1);
        assertThat(escalated.getFirst().get("escalated_to")).isEqualTo(employeeOf(manager));

        // The manager now sees it, and that it is with them, but cannot decide it without the permission.
        Map<String, Object> seen = read(manager, request);
        assertThat(seen.get("access")).isEqualTo("VIEW");
        assertThat(JsonPath.<List<Object>>read(seen, "$.escalations")).hasSize(1);
        String escalation = JsonPath.<List<String>>read(body(as(manager, get(CC + "/escalations?open=true"))),
                "$.data.items[?(@.requestId=='" + request + "')].id").getFirst();
        as(asker, postJson(CC + "/escalations/" + escalation + "/acknowledge", Map.of())).andExpect(status().isNotFound());
        as(manager, postJson(CC + "/escalations/" + escalation + "/acknowledge", Map.of())).andExpect(status().isNoContent());
        as(manager, get(CC + "/escalations?open=true"))
                .andExpect(jsonPath("$.data.items[?(@.requestId=='" + request + "')]").isEmpty());
        // A decided request no longer waits, and cannot be changed to look as if it had.
        String decided = ask(asker, rule(1, false));
        decide(root, decided, "APPROVED", null).andExpect(status().isOk());
        assertThatThrownBy(() -> waited(decided, 100)).isInstanceOf(DataAccessException.class);
    }

    @Test
    void aLateTaskGoesToTheManagerOfWhoeverHasItOrTheDepartmentsHead() throws Exception {
        String place = department();
        Session head = operator(role());
        Session manager = operator(role());
        Session holder = operator(role());
        position(holder, place, manager);
        position(head, place, null);
        Map<String, Object> dept = JsonPath.<List<Map<String, Object>>>read(
                body(as(root, get(CC + "/departments"))), "$.data[?(@.id=='" + place + "')]").getFirst();
        putJson(root, CC + "/departments/" + place, Map.of("version", dept.get("version"), "name", dept.get("name"),
                "headId", employeeOf(head), "active", true, "reason", "Head")).andExpect(status().isOk());

        String late = JsonPath.read(body(as(root, postJson(CC + "/tasks", Map.of("title", "Late", "departmentId", place,
                "dueOn", TODAY.minusDays(3).toString(), "assigneeIds", List.of(employeeOf(holder)))))
                .andExpect(status().isCreated())), "$.data.id");
        String nobodys = JsonPath.read(body(as(root, postJson(CC + "/tasks", Map.of("title", "Nobody's", "departmentId", place,
                "dueOn", TODAY.minusDays(3).toString())))), "$.data.id");
        String onTime = JsonPath.read(body(as(root, postJson(CC + "/tasks", Map.of("title", "On time", "departmentId", place,
                "dueOn", TODAY.toString(), "assigneeIds", List.of(employeeOf(holder)))))), "$.data.id");
        assertThat(answer(manager, CC + "/tasks/" + late)).isEqualTo(404);

        decisions.escalateDue();
        assertThat(escalationsOf("task_id", late)).singleElement()
                .satisfies(row -> assertThat(row.get("escalated_to")).isEqualTo(employeeOf(manager)));
        // Nobody has it, and whoever started it has no manager: the department's head.
        assertThat(escalationsOf("task_id", nobodys)).singleElement()
                .satisfies(row -> assertThat(row.get("escalated_to")).isEqualTo(employeeOf(head)));
        assertThat(escalationsOf("task_id", onTime)).isEmpty();
        // Whoever it went to may read it, and its escalation shows on it.
        assertThat(answer(manager, CC + "/tasks/" + late)).isEqualTo(200);
        as(manager, get(CC + "/tasks/" + late + "/escalations")).andExpect(jsonPath("$.data.length()").value(1));
        assertThat(answer(operator(role()), CC + "/tasks/" + late + "/escalations")).isEqualTo(404);
    }

    @Test
    void aDepartmentsOwnEscalationRuleOverridesTheGeneralOne() throws Exception {
        String place = department();
        Session manager = operator(role());
        Session asker = operator(role("CC_APPROVAL_REQUEST"));
        position(asker, place, manager);
        String faster = JsonPath.read(body(as(root, postJson(CC + "/escalation-rules", Map.of("subject", "APPROVAL",
                "departmentId", place, "afterHours", 2, "reason", "Faster here"))).andExpect(status().isCreated())), "$.data.id");
        as(root, postJson(CC + "/escalation-rules", Map.of("subject", "APPROVAL", "departmentId", place, "afterHours", 5,
                "reason", "Again"))).andExpect(status().isConflict());
        String request = ask(asker, rule(1, false), "departmentId", place);
        waited(request, 3);
        decisions.escalateDue();
        assertThat(escalationsOf("request_id", request)).hasSize(1);

        // Switched off, it escalates nothing more, and does not fall back to the general rule.
        Map<String, Object> listed = JsonPath.<List<Map<String, Object>>>read(body(as(root, get(CC + "/escalation-rules"))),
                "$.data[?(@.id=='" + faster + "')]").getFirst();
        putJson(root, CC + "/escalation-rules/" + faster, Map.of("version", listed.get("version"), "afterHours", 2,
                "active", false, "reason", "Off")).andExpect(status().isOk());
        String later = ask(asker, rule(1, false), "departmentId", place);
        waited(later, 100);
        decisions.escalateDue();
        assertThat(escalationsOf("request_id", later)).isEmpty();
    }
}
