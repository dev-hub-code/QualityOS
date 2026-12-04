package com.qualityos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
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
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;

/** Slice 2a: tasks, their comments, files and history, and the workflows they move through. */
class ControlCenterWorkIT extends AbstractIntegrationTest {

    private static final String CC = "/api/v1/control-center";
    private static final String PLATFORM = "/api/v1/platform";
    private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Kolkata"));
    private static final byte[] PDF = "%PDF-1.7\nA test file\n".getBytes(StandardCharsets.US_ASCII);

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

    private void place(Session session, String department) throws Exception {
        String employee = employeeOf(session);
        Map<String, Object> request = new HashMap<>(JsonPath.<Map<String, Object>>read(
                body(as(root, get(CC + "/employees/" + employee))), "$.data"));
        request.keySet().retainAll(List.of("version", "fullName", "email", "designation", "managerId", "status"));
        request.putAll(Map.of("departmentId", department, "effectiveOn", TODAY.toString(), "reason", "Placed"));
        putJson(root, CC + "/employees/" + employee, request).andExpect(status().isOk());
    }

    private void giveScoped(Session session, String role, String scope) throws Exception {
        putJson(root, PLATFORM + "/operators/" + session.userId(), Map.of("roles", List.of(role),
                "scopes", Map.of(role, scope), "active", true, "reason", "Scoped")).andExpect(status().isNoContent());
    }

    private ResultActions create(Session by, Map<String, Object> fields) throws Exception {
        Map<String, Object> request = new HashMap<>(Map.of("title", "Task " + UUID.randomUUID()));
        request.putAll(fields);
        return as(by, postJson(CC + "/tasks", request));
    }

    private String task(Session by, Object... pairs) throws Exception {
        Map<String, Object> fields = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            fields.put((String) pairs[i], pairs[i + 1]);
        }
        return JsonPath.read(body(create(by, fields).andExpect(status().isCreated())), "$.data.id");
    }

    private Map<String, Object> read(Session by, String task) throws Exception {
        return JsonPath.read(body(as(by, get(CC + "/tasks/" + task)).andExpect(status().isOk())), "$.data");
    }

    private ResultActions change(Session by, String task, Map<String, Object> seen, Object... pairs) throws Exception {
        Map<String, Object> request = new HashMap<>(seen);
        request.keySet().retainAll(List.of("version", "title", "description", "priority", "departmentId", "teamId", "dueOn"));
        for (int i = 0; i < pairs.length; i += 2) {
            request.put((String) pairs[i], pairs[i + 1]);
        }
        return putJson(by, CC + "/tasks/" + task, request);
    }

    private String stateId(Map<String, Object> task, String name) {
        List<String> ids = JsonPath.read(task, "$.nextStates[?(@.name=='" + name + "')].id");
        assertThat(ids).as("a move to %s", name).hasSize(1);
        return ids.getFirst();
    }

    private ResultActions move(Session by, String task, Map<String, Object> seen, String to) throws Exception {
        return as(by, postJson(CC + "/tasks/" + task + "/move",
                Map.of("version", seen.get("version"), "stateId", stateId(seen, to))));
    }

    private ResultActions comment(Session by, String task, String words) throws Exception {
        return as(by, postJson(CC + "/tasks/" + task + "/comments", Map.of("body", words)));
    }

    private ResultActions upload(Session by, String task, String name, byte[] content) throws Exception {
        return mvc.perform(multipart(CC + "/tasks/" + task + "/files")
                .file(new MockMultipartFile("file", name, "application/octet-stream", content))
                .header(HttpHeaders.AUTHORIZATION, by.bearer()));
    }

    @Test
    void everyoneWorksOnTheTasksTheyStartedOrWereGivenWithNoPermission() throws Exception {
        Session starter = operator(role("CC_TASK_CREATE"));
        Session given = operator(role());
        Session stranger = operator(role());
        String id = task(starter, "assigneeIds", List.of(employeeOf(given)), "priority", "HIGH");

        as(given, get(CC + "/tasks?view=MINE")).andExpect(jsonPath("$.data.totalItems").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value(id));
        as(starter, get(CC + "/tasks?view=CREATED")).andExpect(jsonPath("$.data.items[0].id").value(id));
        Map<String, Object> seen = read(given, id);
        assertThat(seen.get("access")).isEqualTo("WORK");
        assertThat(seen.get("stateName")).isEqualTo("To do");
        assertThat(seen.get("mayAssign")).isEqualTo(false);
        move(given, id, seen, "In progress").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.stateName").value("In progress"));
        comment(given, id, "Started on it").andExpect(status().isCreated());

        // Someone else's task is not there at all, for them.
        assertThat(answer(stranger, CC + "/tasks/" + id)).isEqualTo(404);
        assertThat(answer(stranger, CC + "/tasks/" + id + "/comments")).isEqualTo(404);
        comment(stranger, id, "Hello").andExpect(status().isNotFound());
        as(stranger, get(CC + "/tasks")).andExpect(jsonPath("$.data.totalItems").value(0));
        // Nor can they start one, without the permission.
        create(given, Map.of()).andExpect(status().isForbidden());
        // Only whoever started it, or someone who manages it, changes who has it.
        putJson(given, CC + "/tasks/" + id + "/assignees", Map.of("version", read(given, id).get("version"),
                "assigneeIds", List.of())).andExpect(status().isForbidden());
        // A customer reaches none of it.
        Session customer = register();
        assertThat(answer(customer, CC + "/tasks")).isEqualTo(403);
        assertThat(answer(customer, CC + "/tasks/" + id)).isEqualTo(403);
    }

    /** The slice is done when two people changing one task: one is told, and nothing is lost. */
    @Test
    void twoPeopleChangingOneTaskOneIsToldAndNothingIsLost() throws Exception {
        Session first = operator(role("CC_TASK_CREATE"));
        Session second = operator(role());
        String id = task(first, "assigneeIds", List.of(employeeOf(second)), "priority", "MEDIUM");
        Map<String, Object> firstSaw = read(first, id);
        Map<String, Object> secondSaw = read(second, id);

        change(first, id, firstSaw, "title", "Renamed by the first").andExpect(status().isOk());
        // The second is told, in words, and what the first saved stays.
        change(second, id, secondSaw, "priority", "URGENT").andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.message").value(org.hamcrest.Matchers.containsString("Someone else changed")));
        move(second, id, secondSaw, "In progress").andExpect(status().isConflict());
        putJson(first, CC + "/tasks/" + id + "/assignees", Map.of("version", firstSaw.get("version"),
                "assigneeIds", List.of())).andExpect(status().isConflict());
        Map<String, Object> now = read(second, id);
        assertThat(now.get("title")).isEqualTo("Renamed by the first");
        assertThat(now.get("priority")).isEqualTo("MEDIUM");
        assertThat(now.get("stateName")).isEqualTo("To do");
        // Having reloaded, their change goes through on top of the first's.
        change(second, id, now, "priority", "URGENT").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.title").value("Renamed by the first"))
                .andExpect(jsonPath("$.data.priority").value("URGENT"));

        // Notes written at the same moment never collide: both are kept.
        CountDownLatch go = new CountDownLatch(1);
        List<CompletableFuture<Integer>> notes = new ArrayList<>();
        for (Session by : List.of(first, second, first, second)) {
            notes.add(CompletableFuture.supplyAsync(() -> {
                try {
                    go.await();
                    return comment(by, id, "Note from " + by.email()).andReturn().getResponse().getStatus();
                } catch (Exception ex) {
                    throw new IllegalStateException(ex);
                }
            }));
        }
        go.countDown();
        assertThat(notes.stream().map(CompletableFuture::join).toList()).containsOnly(201);
        as(first, get(CC + "/tasks/" + id + "/comments")).andExpect(jsonPath("$.data.length()").value(4));

        // Two changes sent at the same moment against one version: exactly one is saved.
        Map<String, Object> both = read(first, id);
        CountDownLatch together = new CountDownLatch(1);
        List<CompletableFuture<Integer>> changes = new ArrayList<>();
        for (Session by : List.of(first, second)) {
            changes.add(CompletableFuture.supplyAsync(() -> {
                try {
                    together.await();
                    return change(by, id, both, "title", "By " + by.email()).andReturn().getResponse().getStatus();
                } catch (Exception ex) {
                    throw new IllegalStateException(ex);
                }
            }));
        }
        together.countDown();
        assertThat(changes.stream().map(CompletableFuture::join).toList()).containsExactlyInAnyOrder(200, 409);
        assertThat(((Number) read(first, id).get("version")).longValue())
                .isEqualTo(((Number) both.get("version")).longValue() + 1);
    }

    @Test
    void aTasksWholeHistoryReadsBack() throws Exception {
        Session starter = operator(role("CC_TASK_CREATE"));
        Session given = operator(role());
        String id = task(starter, "title", "Write the runbook");
        change(starter, id, read(starter, id), "title", "Write the on-call runbook", "dueOn", TODAY.plusDays(3).toString())
                .andExpect(status().isOk());
        putJson(starter, CC + "/tasks/" + id + "/assignees", Map.of("version", read(starter, id).get("version"),
                "assigneeIds", List.of(employeeOf(given)))).andExpect(status().isOk());
        move(given, id, read(given, id), "In progress").andExpect(status().isOk());
        comment(given, id, "Draft is up").andExpect(status().isCreated());
        upload(given, id, "draft.pdf", PDF).andExpect(status().isCreated());

        List<Map<String, Object>> history = JsonPath.read(body(as(starter, get(CC + "/tasks/" + id + "/activity"))), "$.data");
        assertThat(history).extracting(entry -> entry.get("kind"))
                .containsExactly("CREATED", "CHANGED", "ASSIGNED", "MOVED", "COMMENTED", "FILE_ADDED");
        assertThat(JsonPath.<String>read(history.get(1), "$.before.title")).isEqualTo("Write the runbook");
        assertThat(JsonPath.<String>read(history.get(1), "$.after.title")).isEqualTo("Write the on-call runbook");
        assertThat(JsonPath.<List<String>>read(history.get(2), "$.after.assignees")).hasSize(1);
        assertThat(JsonPath.<String>read(history.get(3), "$.after.state")).isEqualTo("In progress");
    }

    @Test
    void otherPeoplesTasksOpenOnlyAsFarAsTheReadersRolesReach() throws Exception {
        String ours = department();
        String theirs = department();
        Session lead = operator(role());
        place(lead, ours);
        giveScoped(lead, "DEPARTMENT_LEAD", "DEPARTMENT");
        String inside = task(root, "departmentId", ours);
        String outside = task(root, "departmentId", theirs);
        String nowhere = task(root);

        Map<String, Object> seen = read(lead, inside);
        assertThat(seen.get("access")).isEqualTo("MANAGE");
        assertThat(seen.get("mayAssign")).isEqualTo(true);
        putJson(lead, CC + "/tasks/" + inside + "/assignees", Map.of("version", seen.get("version"),
                "assigneeIds", List.of(employeeOf(lead)))).andExpect(status().isOk());
        assertThat(answer(lead, CC + "/tasks/" + outside)).isEqualTo(404);
        assertThat(answer(lead, CC + "/tasks/" + nowhere)).isEqualTo(404);
        as(lead, get(CC + "/tasks?view=ALL")).andExpect(jsonPath("$.data.totalItems").value(1));

        // Audit reads every task and changes none.
        Session auditor = operator("READ_ONLY_AUDITOR");
        Map<String, Object> read = read(auditor, outside);
        assertThat(read.get("access")).isEqualTo("VIEW");
        change(auditor, outside, read, "title", "Not theirs").andExpect(status().isForbidden());
        comment(auditor, outside, "Hello").andExpect(status().isForbidden());
        upload(auditor, outside, "a.pdf", PDF).andExpect(status().isForbidden());
    }

    @Test
    void aTaskMovesOnlyAsItsWorkflowAllows() throws Exception {
        Session starter = operator(role("CC_TASK_CREATE"));
        String id = task(starter);
        Map<String, Object> seen = read(starter, id);
        assertThat(JsonPath.<List<String>>read(seen, "$.nextStates[*].name")).containsExactly("In progress", "Cancelled");
        String done = asDatabaseSuperuser().queryForObject("SELECT s.id::text FROM control_center.workflow_states s "
                + "JOIN control_center.workflows w ON w.id = s.workflow_id WHERE w.is_default AND s.code = 'DONE'",
                String.class);
        as(starter, postJson(CC + "/tasks/" + id + "/move", Map.of("version", seen.get("version"), "stateId", done)))
                .andExpect(status().isUnprocessableContent());
        move(starter, id, seen, "In progress").andExpect(status().isOk());
        move(starter, id, read(starter, id), "Done").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.closedAt").isNotEmpty());
        as(starter, get(CC + "/tasks?view=CREATED&category=UNFINISHED")).andExpect(jsonPath("$.data.totalItems").value(0));
    }

    private Map<String, Object> state(String code, String name, String category, boolean initial, String... next) {
        return Map.of("code", code, "name", name, "category", category, "initial", initial, "next", List.of(next));
    }

    @Test
    void workflowsAreDataThatWhoeverMayManageThemChanges() throws Exception {
        String code = unique("W");
        Map<String, Object> request = new HashMap<>(Map.of("code", code, "name", "Review " + code, "reason", "Reviews",
                "states", List.of(state("NEW", "New", "OPEN", true, "REVIEW"),
                        state("REVIEW", "In review", "ACTIVE", false, "APPROVED", "NEW"),
                        state("APPROVED", "Approved", "DONE", false))));
        String workflow = JsonPath.read(body(as(root, postJson(CC + "/workflows", request))
                .andExpect(status().isCreated())), "$.data.id");

        Session starter = operator(role("CC_TASK_CREATE"));
        String id = task(starter, "workflowId", workflow);
        Map<String, Object> seen = read(starter, id);
        assertThat(seen.get("stateName")).isEqualTo("New");
        move(starter, id, seen, "In review").andExpect(status().isOk());

        Map<String, Object> listed = JsonPath.<List<Map<String, Object>>>read(body(as(starter, get(CC + "/workflows"))),
                "$.data[?(@.id=='" + workflow + "')]").getFirst();
        Map<String, Object> changed = new HashMap<>(Map.of("version", listed.get("version"), "name", listed.get("name"),
                "active", true, "reason", "Simpler"));
        // A state with tasks in it cannot be taken away from under them.
        changed.put("states", List.of(state("NEW", "New", "OPEN", true, "APPROVED"),
                state("APPROVED", "Approved", "DONE", false)));
        putJson(root, CC + "/workflows/" + workflow, changed).andExpect(status().isUnprocessableContent());
        // Two states to start in, or none that finishes, is not a workflow.
        changed.put("states", List.of(state("NEW", "New", "OPEN", true), state("REVIEW", "In review", "ACTIVE", true),
                state("APPROVED", "Approved", "DONE", false)));
        putJson(root, CC + "/workflows/" + workflow, changed).andExpect(status().isUnprocessableContent());
        changed.put("states", List.of(state("NEW", "New", "OPEN", true, "REVIEW"), state("REVIEW", "In review", "ACTIVE", false)));
        putJson(root, CC + "/workflows/" + workflow, changed).andExpect(status().isUnprocessableContent());
        // Renaming one and adding another is fine.
        changed.put("states", List.of(state("NEW", "New", "OPEN", true, "REVIEW"),
                state("REVIEW", "Being reviewed", "ACTIVE", false, "APPROVED", "REJECTED"),
                state("APPROVED", "Approved", "DONE", false), state("REJECTED", "Rejected", "CANCELLED", false)));
        putJson(root, CC + "/workflows/" + workflow, changed).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.states.length()").value(4));
        assertThat(read(starter, id).get("stateName")).isEqualTo("Being reviewed");

        // The default is for every task.
        Map<String, Object> standard = JsonPath.<List<Map<String, Object>>>read(body(as(root, get(CC + "/workflows"))),
                "$.data[?(@.isDefault==true)]").getFirst();
        Map<String, Object> off = new HashMap<>(Map.of("version", standard.get("version"), "name", standard.get("name"),
                "active", false, "reason", "Off", "states", List.of(state("TODO", "To do", "OPEN", true, "DONE"),
                        state("DONE", "Done", "DONE", false))));
        putJson(root, CC + "/workflows/" + standard.get("id"), off).andExpect(status().isUnprocessableContent());

        // Only for whoever may manage workflows, and every change is in the audit log.
        as(starter, postJson(CC + "/workflows", request)).andExpect(status().isForbidden());
        as(root, get(CC + "/audit-logs")).andExpect(jsonPath("$.data.items[0].action").value("WORKFLOW_CHANGED"));
    }

    private String approvalRule(String department) throws Exception {
        Map<String, Object> request = new HashMap<>(Map.of("code", unique("AR"), "name", "Rule " + UUID.randomUUID(),
                "approverPermission", "CC_APPROVE", "approvalsNeeded", 1, "selfApproval", false, "reason", "Needed"));
        if (department != null) {
            request.put("departmentId", department);
        }
        return JsonPath.read(body(as(root, postJson(CC + "/approval-rules", request)).andExpect(status().isCreated())),
                "$.data.id");
    }

    private Map<String, Object> ruled(Map<String, Object> state, Object... rules) {
        Map<String, Object> withRules = new HashMap<>(state);
        withRules.put("rules", List.of(rules));
        return withRules;
    }

    private ResultActions move(Session by, String task, Map<String, Object> seen, String to, String note) throws Exception {
        return as(by, postJson(CC + "/tasks/" + task + "/move",
                Map.of("version", seen.get("version"), "stateId", stateId(seen, to), "note", note)));
    }

    private int notices(Session to, String type) {
        return asDatabaseSuperuser().queryForObject("SELECT count(*) FROM control_center.notifications n "
                + "JOIN control_center.employees e ON e.id = n.employee_id WHERE e.user_id = ? AND n.type = ?",
                Integer.class, to.userId(), type);
    }

    @Test
    void aMoveMayNeedAPermissionANoteOrAnApprovalAndOneStateTellsWhoLooksAfterIt() throws Exception {
        String ours = department();
        String rule = approvalRule(null);
        String code = unique("W");
        Map<String, Object> request = new HashMap<>(Map.of("code", code, "name", "Release " + code, "reason", "Releases",
                "departmentId", ours,
                "states", List.of(
                        ruled(state("NEW", "New", "OPEN", true, "BUILT", "DROPPED"),
                                Map.of("to", "BUILT", "noteRequired", true),
                                Map.of("to", "DROPPED", "permission", "CC_TASK_MANAGE")),
                        ruled(state("BUILT", "Built", "ACTIVE", false, "SHIPPED", "NEW"),
                                Map.of("to", "SHIPPED", "approvalRuleId", rule)),
                        Map.of("code", "SHIPPED", "name", "Shipped", "category", "DONE", "initial", false,
                                "next", List.of(), "notifyPermission", "CC_TASK_VIEW"),
                        state("DROPPED", "Dropped", "CANCELLED", false))));
        String workflow = JsonPath.read(body(as(root, postJson(CC + "/workflows", request))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.states[1].rules[0].approvalRuleId").value(rule))), "$.data.id");

        Session starter = operator(role("CC_TASK_CREATE"));
        place(starter, ours);
        Session watcher = operator(role("CC_TASK_VIEW"));
        place(watcher, ours);
        giveScoped(watcher, role("CC_TASK_VIEW"), "DEPARTMENT");
        Session approver = operator(role("CC_APPROVE"));
        String id = task(starter, "workflowId", workflow, "departmentId", ours);

        // A permission the starter lacks, and a note they did not give, are refused, and the task says so beforehand.
        Map<String, Object> seen = read(starter, id);
        assertThat(JsonPath.<List<Boolean>>read(seen, "$.nextStates[?(@.name=='Dropped')].allowed")).containsExactly(false);
        assertThat(JsonPath.<List<Boolean>>read(seen, "$.nextStates[?(@.name=='Built')].noteRequired")).containsExactly(true);
        move(starter, id, seen, "Dropped").andExpect(status().isForbidden());
        move(starter, id, seen, "Built").andExpect(status().isUnprocessableContent());
        move(starter, id, seen, "Built", "Built on the release branch").andExpect(status().isOk());

        // A move needing approval waits; meanwhile the task makes no other move.
        seen = read(starter, id);
        move(starter, id, seen, "Shipped", "Ready").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.stateName").value("Built"))
                .andExpect(jsonPath("$.data.pendingMove.stateName").value("Shipped"))
                .andExpect(jsonPath("$.data.pendingMove.mine").value(true));
        Map<String, Object> waiting = read(starter, id);
        String approval = JsonPath.read(waiting, "$.pendingMove.requestId");
        move(starter, id, waiting, "New").andExpect(status().isConflict());

        // A move waiting for approval cannot be taken out of the workflow.
        Map<String, Object> listed = JsonPath.<List<Map<String, Object>>>read(body(as(root, get(CC + "/workflows"))),
                "$.data[?(@.id=='" + workflow + "')]").getFirst();
        Map<String, Object> narrower = new HashMap<>(Map.of("version", listed.get("version"), "name", listed.get("name"),
                "departmentId", ours, "active", true, "reason", "No shipping from Built",
                "states", List.of(state("NEW", "New", "OPEN", true, "BUILT"), state("BUILT", "Built", "ACTIVE", false, "NEW"),
                        state("SHIPPED", "Shipped", "DONE", false), state("DROPPED", "Dropped", "CANCELLED", false))));
        putJson(root, CC + "/workflows/" + workflow, narrower).andExpect(status().isUnprocessableContent());

        // Whoever decides the approval reads the task; approved, the task moves, and the watcher is told it arrived.
        assertThat(read(approver, id).get("access")).isEqualTo("VIEW");
        assertThat(notices(watcher, "TASK_ARRIVED")).isZero();
        as(approver, postJson(CC + "/approvals/" + approval + "/decision", Map.of("decision", "APPROVED")))
                .andExpect(status().isOk());
        Map<String, Object> shipped = read(starter, id);
        assertThat(shipped.get("stateName")).isEqualTo("Shipped");
        assertThat(shipped.get("pendingMove")).isNull();
        assertThat(shipped.get("closedAt")).isNotNull();
        assertThat(notices(watcher, "TASK_ARRIVED")).isEqualTo(1);
        assertThat(JsonPath.<List<String>>read(body(as(starter, get(CC + "/tasks/" + id + "/activity"))), "$.data[*].kind"))
                .containsSubsequence("MOVED", "MOVE_REQUESTED", "MOVED");
    }

    @Test
    void aRefusedOrWithdrawnMoveLeavesTheTaskWhereItWas() throws Exception {
        String rule = approvalRule(null);
        String code = unique("W");
        String workflow = JsonPath.read(body(as(root, postJson(CC + "/workflows", Map.of("code", code,
                "name", "Gate " + code, "reason", "Gated", "states", List.of(
                        ruled(state("OPEN", "Open", "OPEN", true, "CLOSED"), Map.of("to", "CLOSED", "approvalRuleId", rule)),
                        state("CLOSED", "Closed", "DONE", false)))))
                .andExpect(status().isCreated())), "$.data.id");
        Session starter = operator(role("CC_TASK_CREATE"));
        Session approver = operator(role("CC_APPROVE"));
        String id = task(starter, "workflowId", workflow);

        move(starter, id, read(starter, id), "Closed").andExpect(status().isOk());
        String first = JsonPath.read(read(starter, id), "$.pendingMove.requestId");
        as(approver, postJson(CC + "/approvals/" + first + "/decision", Map.of("decision", "REJECTED", "note", "Not yet")))
                .andExpect(status().isOk());
        Map<String, Object> refused = read(starter, id);
        assertThat(refused.get("stateName")).isEqualTo("Open");
        assertThat(refused.get("pendingMove")).isNull();

        move(starter, id, refused, "Closed").andExpect(status().isOk());
        String second = JsonPath.read(read(starter, id), "$.pendingMove.requestId");
        as(starter, postJson(CC + "/approvals/" + second + "/withdraw", Map.of("note", "Wrong task")))
                .andExpect(status().isOk());
        assertThat(read(starter, id).get("pendingMove")).isNull();
        assertThat(JsonPath.<List<String>>read(body(as(starter, get(CC + "/tasks/" + id + "/activity"))), "$.data[*].kind"))
                .containsSubsequence("MOVE_REQUESTED", "MOVE_REFUSED", "MOVE_REQUESTED", "MOVE_WITHDRAWN");

        // A rule that is switched off stops the move rather than being skipped.
        Map<String, Object> listedRule = JsonPath.<List<Map<String, Object>>>read(
                body(as(root, get(CC + "/approval-rules"))), "$.data[?(@.id=='" + rule + "')]").getFirst();
        Map<String, Object> off = new HashMap<>(listedRule);
        off.keySet().retainAll(List.of("version", "name", "description", "departmentId", "approverPermission",
                "approvalsNeeded", "selfApproval"));
        off.putAll(Map.of("active", false, "reason", "Retired"));
        putJson(root, CC + "/approval-rules/" + rule, off).andExpect(status().isOk());
        move(starter, id, read(starter, id), "Closed").andExpect(status().isUnprocessableContent());
    }

    @Test
    void aBoardShowsOneWorkflowsTasksByState() throws Exception {
        Session starter = operator(role("CC_TASK_CREATE"));
        String id = task(starter, "title", "Board " + UUID.randomUUID());
        String standard = (String) read(starter, id).get("workflowId");
        String board = body(as(starter, get(CC + "/tasks/board?workflowId=" + standard + "&view=CREATED"))
                .andExpect(status().isOk()));
        assertThat(JsonPath.<List<String>>read(board, "$.data.cards[*].id")).containsExactly(id);
        assertThat(JsonPath.<String>read(board, "$.data.cards[0].stateId"))
                .isEqualTo(read(starter, id).get("stateId"));
        assertThat(JsonPath.<List<String>>read(board, "$.data.workflow.states[*].name")).contains("To do", "Done");
        // Another operator sees none of the starter's tasks there.
        Session other = operator(role("CC_TASK_CREATE"));
        as(other, get(CC + "/tasks/board?workflowId=" + standard)).andExpect(jsonPath("$.data.cards[?(@.id=='" + id + "')]").isEmpty());
    }

    @Test
    void aWorkflowForOneDepartmentIsOfferedOnlyForItsTasks() throws Exception {
        String ours = department();
        String code = unique("W");
        String workflow = JsonPath.read(body(as(root, postJson(CC + "/workflows", Map.of("code", code,
                "name", "Ours " + code, "departmentId", ours, "reason", "Ours",
                "states", List.of(state("OPEN", "Open", "OPEN", true, "CLOSED"), state("CLOSED", "Closed", "DONE", false)))))
                .andExpect(status().isCreated())), "$.data.id");
        create(root, Map.of("workflowId", workflow)).andExpect(status().isUnprocessableContent());
        String id = task(root, "workflowId", workflow, "departmentId", ours);
        change(root, id, read(root, id), "departmentId", department()).andExpect(status().isUnprocessableContent());
    }

    @Test
    void filesAreKeptApartFromCustomersAndOnlyForThoseOnTheTask() throws Exception {
        Session starter = operator(role("CC_TASK_CREATE"));
        Session given = operator(role());
        Session stranger = operator(role());
        String id = task(starter, "assigneeIds", List.of(employeeOf(given)));

        String file = JsonPath.read(body(upload(given, id, "../../evidence.pdf", PDF).andExpect(status().isCreated())),
                "$.data.id");
        as(starter, get(CC + "/tasks/" + id + "/files")).andExpect(jsonPath("$.data[0].fileName").value("evidence.pdf"))
                .andExpect(jsonPath("$.data[0].removable").value(false));
        as(starter, get(CC + "/task-files/" + file)).andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"));
        assertThat(asDatabaseSuperuser().queryForObject("SELECT storage_key FROM control_center.task_files WHERE id = ?::uuid",
                String.class, file)).startsWith("control-center/tasks/" + id + "/");
        assertThat(answer(stranger, CC + "/task-files/" + file)).isEqualTo(404);
        upload(stranger, id, "a.pdf", PDF).andExpect(status().isNotFound());
        upload(given, id, "run.sh", "#!/bin/sh\necho hi\n".getBytes(StandardCharsets.US_ASCII))
                .andExpect(status().isUnprocessableContent());

        // Whoever added it removes it, or someone who manages the task. It is hidden and kept.
        as(starter, delete(CC + "/task-files/" + file)).andExpect(status().isForbidden());
        as(given, delete(CC + "/task-files/" + file)).andExpect(status().isNoContent());
        assertThat(answer(starter, CC + "/task-files/" + file)).isEqualTo(404);
        assertThat(asDatabaseSuperuser().queryForObject(
                "SELECT removed_at IS NOT NULL FROM control_center.task_files WHERE id = ?::uuid", Boolean.class, file)).isTrue();
    }
}
