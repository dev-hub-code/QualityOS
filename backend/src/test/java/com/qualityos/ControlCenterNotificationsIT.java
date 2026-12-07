package com.qualityos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.qualityos.common.mail.MailMessage;
import com.qualityos.controlcenter.service.DecisionService;
import com.qualityos.controlcenter.service.InboxEmailService;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;

/** Slice 2c: every kind of Control Center notification that has a source, in the inbox and by email. */
class ControlCenterNotificationsIT extends AbstractIntegrationTest {

    private static final String CC = "/api/v1/control-center";
    private static final String PLATFORM = "/api/v1/platform";
    private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Kolkata"));

    @Autowired
    private DecisionService decisions;

    @Autowired
    private InboxEmailService emails;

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

    private ResultActions putJson(Session by, String path, Object request) throws Exception {
        return as(by, put(path).contentType("application/json").content(text(request)));
    }

    private String role(String... permissions) throws Exception {
        String code = "R" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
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

    /** What has come to someone, of one kind, newest first. */
    private List<Map<String, Object>> told(Session session, String type) throws Exception {
        return JsonPath.read(body(as(session, get(CC + "/notifications?size=100")).andExpect(status().isOk())),
                "$.data.items[?(@.type=='" + type + "')]");
    }

    private String task(Session by, Object... pairs) throws Exception {
        Map<String, Object> fields = new HashMap<>(Map.of("title", "Task " + UUID.randomUUID()));
        for (int i = 0; i < pairs.length; i += 2) {
            fields.put((String) pairs[i], pairs[i + 1]);
        }
        return JsonPath.read(body(as(by, postJson(CC + "/tasks", fields)).andExpect(status().isCreated())), "$.data.id");
    }

    /** Sends every email that is due, in as many batches as it takes. */
    private void sendAll() {
        while (emails.deliverDue() > 0) {
            // Next batch.
        }
    }

    @Test
    void peopleOnATaskAreToldWhatOthersDoToItAndNeverAboutTheirOwn() throws Exception {
        Session starter = operator(role("CC_TASK_CREATE"));
        Session given = operator(role());
        String id = task(starter, "assigneeIds", List.of(employeeOf(given)));
        String number = JsonPath.read(body(as(starter, get(CC + "/tasks/" + id))), "$.data.number");

        assertThat(told(given, "TASK_ASSIGNED")).singleElement().satisfies(notice -> {
            assertThat(notice.get("title")).isEqualTo(number + " was given to you");
            assertThat(notice.get("link")).isEqualTo("/platform/tasks/" + id);
            assertThat(notice.get("read")).isEqualTo(false);
        });
        as(given, postJson(CC + "/tasks/" + id + "/comments", Map.of("body", "On it"))).andExpect(status().isCreated());
        assertThat(told(starter, "TASK_COMMENTED")).singleElement()
                .satisfies(notice -> assertThat(notice.get("body")).isEqualTo("On it"));
        assertThat(told(given, "TASK_COMMENTED")).isEmpty();

        Map<String, Object> seen = JsonPath.read(body(as(given, get(CC + "/tasks/" + id))), "$.data");
        String next = JsonPath.<List<String>>read(seen, "$.nextStates[?(@.name=='In progress')].id").getFirst();
        as(given, postJson(CC + "/tasks/" + id + "/move", Map.of("version", seen.get("version"), "stateId", next)))
                .andExpect(status().isOk());
        assertThat(told(starter, "TASK_MOVED")).singleElement()
                .satisfies(notice -> assertThat(notice.get("title")).isEqualTo(number + " moved to In progress"));
        assertThat(told(given, "TASK_MOVED")).isEmpty();
        assertThat(told(starter, "TASK_ASSIGNED")).isEmpty();
    }

    @Test
    void whoeverMayDecideIsAskedAndWhoeverAskedIsToldTheOutcome() throws Exception {
        String ours = JsonPath.read(body(as(root, postJson(CC + "/departments", Map.of("code",
                "D" + UUID.randomUUID().toString().replace("-", "").substring(0, 10).toUpperCase(), "name",
                "Dept " + UUID.randomUUID(), "reason", "New")))), "$.data.id");
        Session asker = operator(role("CC_APPROVAL_REQUEST"));
        Session approver = operator(role("CC_APPROVE"));
        Session elsewhere = operator(role());
        putJson(root, PLATFORM + "/operators/" + elsewhere.userId(), Map.of("roles", List.of("DEPARTMENT_LEAD"),
                "scopes", Map.of("DEPARTMENT_LEAD", "DEPARTMENT"), "active", true, "reason", "Lead"));
        String general = asDatabaseSuperuser().queryForObject(
                "SELECT id::text FROM control_center.approval_rules WHERE code = 'GENERAL'", String.class);
        String request = JsonPath.read(body(as(asker, postJson(CC + "/approvals", Map.of("ruleId", general,
                "title", "A new monitor", "departmentId", ours))).andExpect(status().isCreated())), "$.data.id");

        assertThat(told(approver, "APPROVAL_REQUESTED")).anySatisfy(notice -> {
            assertThat(notice.get("body")).isEqualTo("A new monitor");
            assertThat(notice.get("link")).isEqualTo("/platform/approvals/" + request);
        });
        // Not whoever asked; not a lead of another department; not Super Admin, who holds everything.
        assertThat(told(asker, "APPROVAL_REQUESTED")).isEmpty();
        assertThat(told(elsewhere, "APPROVAL_REQUESTED")).isEmpty();
        assertThat(told(root, "APPROVAL_REQUESTED")).noneMatch(notice -> request.equals(
                ((String) notice.get("link")).substring("/platform/approvals/".length())));

        as(approver, postJson(CC + "/approvals/" + request + "/decision", Map.of("decision", "REJECTED", "note", "Not now")))
                .andExpect(status().isOk());
        assertThat(told(asker, "APPROVAL_DECIDED")).singleElement().satisfies(notice -> {
            assertThat((String) notice.get("title")).endsWith(" was rejected");
            assertThat(notice.get("body")).isEqualTo("A new monitor: Not now");
        });
        assertThat(told(approver, "APPROVAL_DECIDED")).isEmpty();
    }

    @Test
    void whoeverSomethingIsEscalatedToIsTold() throws Exception {
        Session manager = operator(role());
        Session holder = operator(role());
        String employee = employeeOf(holder);
        Map<String, Object> request = new HashMap<>(JsonPath.<Map<String, Object>>read(
                body(as(root, get(CC + "/employees/" + employee))), "$.data"));
        request.keySet().retainAll(List.of("version", "fullName", "email", "designation", "status", "departmentId"));
        request.putAll(Map.of("managerId", employeeOf(manager), "effectiveOn", TODAY.toString(), "reason", "Placed"));
        putJson(root, CC + "/employees/" + employee, request).andExpect(status().isOk());
        String late = task(root, "dueOn", TODAY.minusDays(3).toString(), "assigneeIds", List.of(employee));

        decisions.escalateDue();
        assertThat(told(manager, "ESCALATED")).anySatisfy(notice -> {
            assertThat((String) notice.get("title")).startsWith("Escalated to you: ").contains(" is late: ");
            assertThat(notice.get("link")).isEqualTo("/platform/tasks/" + late);
        });
    }

    @Test
    void someoneWhoseRolesChangeIsToldOnceForEachChange() throws Exception {
        Session person = operator(role());
        int before = told(person, "ROLES_CHANGED").size();
        putJson(root, PLATFORM + "/operators/" + person.userId(), Map.of("roles",
                List.of("SUPPORT_ENGINEER", "SALES_EXECUTIVE"), "active", true, "reason", "Moved"))
                .andExpect(status().isNoContent());
        List<Map<String, Object>> notices = told(person, "ROLES_CHANGED");
        assertThat(notices).hasSize(before + 1);
        assertThat((String) notices.getFirst().get("body")).contains("Sales Executive").contains("Support Engineer");
    }

    @Test
    void anInboxIsOnlyEverItsOwners() throws Exception {
        Session starter = operator(role("CC_TASK_CREATE"));
        Session given = operator(role());
        Session other = operator(role());
        task(starter, "assigneeIds", List.of(employeeOf(given)));
        task(starter, "assigneeIds", List.of(employeeOf(given)));
        String notice = (String) told(given, "TASK_ASSIGNED").getFirst().get("id");

        as(other, postJson(CC + "/notifications/" + notice + "/read", Map.of())).andExpect(status().isNotFound());
        long unread = ((Number) JsonPath.read(body(as(given, get(CC + "/notifications/unread-count"))), "$.data.count"))
                .longValue();
        as(given, postJson(CC + "/notifications/" + notice + "/read", Map.of())).andExpect(status().isNoContent());
        as(given, get(CC + "/notifications/unread-count")).andExpect(jsonPath("$.data.count").value(unread - 1));
        as(given, postJson(CC + "/notifications/read-all", Map.of())).andExpect(status().isNoContent());
        as(given, get(CC + "/notifications/unread-count")).andExpect(jsonPath("$.data.count").value(0));
        as(given, get(CC + "/notifications?unread=true")).andExpect(jsonPath("$.data.totalItems").value(0));
        assertThat(told(other, "TASK_ASSIGNED")).isEmpty();
        Session customer = register();
        as(customer, get(CC + "/notifications")).andExpect(status().isForbidden());
    }

    @Test
    void eachPersonChoosesWhatIsEmailedAndEmailsAreRetried() throws Exception {
        Session starter = operator(role("CC_TASK_CREATE"));
        Session wants = operator(role());
        Session doesNot = operator(role());
        putJson(doesNot, CC + "/notifications/preferences/TASK_ASSIGNED", Map.of("emailEnabled", false))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.type=='TASK_ASSIGNED')].emailEnabled").value(false));
        putJson(doesNot, CC + "/notifications/preferences/NOT_A_TYPE", Map.of("emailEnabled", false))
                .andExpect(status().isUnprocessableContent());
        sendAll();
        task(starter, "title", "Rotate the keys", "assigneeIds", List.of(employeeOf(wants), employeeOf(doesNot)));
        // Both see it in the app.
        assertThat(told(doesNot, "TASK_ASSIGNED")).hasSize(1);

        mail.failNext(1);
        emails.deliverDue();
        String failed = (String) told(wants, "TASK_ASSIGNED").getFirst().get("id");
        assertThat(asDatabaseSuperuser().queryForMap("SELECT email_status, email_attempts FROM control_center.notifications "
                + "WHERE id = ?::uuid", failed)).containsEntry("email_status", "PENDING").containsEntry("email_attempts", 1);
        asDatabaseSuperuser().update("UPDATE control_center.notifications SET email_next_attempt_at = now() WHERE id = ?::uuid",
                failed);
        sendAll();

        List<MailMessage> sent = mail.to(wants.email());
        assertThat(sent).anySatisfy(message -> {
            assertThat(message.subject()).contains(" was given to you");
            assertThat(message.text()).contains("Rotate the keys").contains("/platform/tasks/");
        });
        assertThat(mail.to(doesNot.email())).noneMatch(message -> message.subject().contains(" was given to you"));
        assertThat(asDatabaseSuperuser().queryForObject("SELECT email_status FROM control_center.notifications WHERE id = ?::uuid",
                String.class, failed)).isEqualTo("SENT");

        // Someone who no longer has access is not emailed.
        Session gone = operator(role());
        task(starter, "assigneeIds", List.of(employeeOf(gone)));
        putJson(root, PLATFORM + "/operators/" + gone.userId(), Map.of("roles", List.of("SUPPORT_ENGINEER"), "active", false,
                "reason", "Left")).andExpect(status().isNoContent());
        sendAll();
        assertThat(mail.to(gone.email())).noneMatch(message -> message.subject().contains(" was given to you"));
        assertThat(asDatabaseSuperuser().queryForList("SELECT n.email_status FROM control_center.notifications n "
                + "JOIN control_center.employees e ON e.id = n.employee_id WHERE e.user_id = ? AND n.type = 'TASK_ASSIGNED'",
                String.class, gone.userId())).containsOnly("SKIPPED");
    }
}
