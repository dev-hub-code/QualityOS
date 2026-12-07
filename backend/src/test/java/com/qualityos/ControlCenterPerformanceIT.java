package com.qualityos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

/** Department performance: who sees which department or team, and figures that stay as they were recorded. */
class ControlCenterPerformanceIT extends AbstractIntegrationTest {

    private static final String CC = "/api/v1/control-center";
    private static final String PERFORMANCE = CC + "/performance";

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString();
    }

    private Session operator(String role) throws Exception {
        Session session = register();
        makeOperator(session, role);
        return session;
    }

    private String department() {
        String code = "P" + UUID.randomUUID().toString().replace("-", "").substring(0, 10).toUpperCase();
        return asDatabaseSuperuser().queryForObject("INSERT INTO control_center.departments (code, name) VALUES (?, ?) "
                + "RETURNING id::text", String.class, code, "Performance " + code);
    }

    private String team(String department) {
        return asDatabaseSuperuser().queryForObject("INSERT INTO control_center.teams (department_id, name) "
                + "VALUES (?::uuid, ?) RETURNING id::text", String.class, department, "Team " + UUID.randomUUID());
    }

    private void placeIn(Session session, String department, String team) {
        asDatabaseSuperuser().update("UPDATE control_center.employees SET department_id = ?::uuid, team_id = ?::uuid "
                + "WHERE user_id = ?", department, team, session.userId());
    }

    private void scope(Session session, String scope) {
        asDatabaseSuperuser().update("UPDATE control_center.employee_roles er SET scope = ? FROM control_center.employees e "
                + "WHERE er.employee_id = e.id AND e.user_id = ? AND er.ended_at IS NULL", scope, session.userId());
    }

    /** A task in the department, finished now, due today or long ago. */
    private String finished(Session by, String department, String team, boolean onTime) throws Exception {
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Kolkata"));
        Map<String, Object> request = new HashMap<>(Map.of("title", "Task " + UUID.randomUUID(), "departmentId", department,
                "dueOn", (onTime ? today : today.minusDays(40)).toString()));
        if (team != null) {
            request.put("teamId", team);
        }
        String id = JsonPath.read(body(as(by, postJson(CC + "/tasks", request)).andExpect(status().isCreated())), "$.data.id");
        for (String to : List.of("In progress", "Done")) {
            Map<String, Object> task = JsonPath.read(body(as(by, get(CC + "/tasks/" + id))), "$.data");
            String state = JsonPath.<List<String>>read(task, "$.nextStates[?(@.name=='" + to + "')].id").getFirst();
            as(by, postJson(CC + "/tasks/" + id + "/move", Map.of("version", task.get("version"), "stateId", state)))
                    .andExpect(status().isOk());
        }
        return id;
    }

    private List<Map<String, Object>> figures(String scorecard, String measure) {
        return JsonPath.read(scorecard, "$.data.lines[?(@.measure.code=='" + measure + "')].figures[*]");
    }

    private Map<String, Object> soFar(String scorecard, String measure) {
        return figures(scorecard, measure).stream().filter(figure -> Boolean.TRUE.equals(figure.get("soFar")))
                .findFirst().orElseThrow();
    }

    @Test
    void eachReaderSeesOnlyTheDepartmentsAndTeamsTheirRolesReach() throws Exception {
        String department = department();
        String team = team(department);
        String other = department();

        Session administrator = operator("BUSINESS_ADMINISTRATOR");
        assertThat(JsonPath.<List<String>>read(body(as(administrator, get(PERFORMANCE)).andExpect(status().isOk())),
                "$.data.units[?(@.teamId == null)].departmentId")).contains(department, other);

        // A manager reads their own department, and its teams, only.
        Session manager = operator("SUPPORT_MANAGER");
        placeIn(manager, department, null);
        String units = body(as(manager, get(PERFORMANCE)).andExpect(status().isOk()));
        assertThat(JsonPath.<List<String>>read(units, "$.data.units[*].departmentId")).containsOnly(department);
        assertThat(JsonPath.<List<String>>read(units, "$.data.units[*].teamId")).contains(team);
        as(manager, get(PERFORMANCE + "/departments/" + department)).andExpect(status().isOk());
        as(manager, get(PERFORMANCE + "/departments/" + other)).andExpect(status().isNotFound());

        // A lead given over a team reads that team, not the department as a whole.
        Session lead = operator("DEPARTMENT_LEAD");
        placeIn(lead, department, team);
        scope(lead, "TEAM");
        as(lead, get(PERFORMANCE + "/departments/" + department + "?teamId=" + team)).andExpect(status().isOk());
        as(lead, get(PERFORMANCE + "/departments/" + department)).andExpect(status().isNotFound());

        // Someone with none of it sees nothing, and a team's scorecard has only the measures every team has.
        Session engineer = operator("SUPPORT_ENGINEER");
        placeIn(engineer, department, team);
        as(engineer, get(PERFORMANCE)).andExpect(jsonPath("$.data.units").isEmpty());
        as(engineer, get(PERFORMANCE + "/departments/" + department)).andExpect(status().isNotFound());
        as(register(), get(PERFORMANCE)).andExpect(status().isForbidden());
        String support = asDatabaseSuperuser().queryForObject(
                "SELECT id::text FROM control_center.departments WHERE code = 'SUPPORT'", String.class);
        assertThat(JsonPath.<List<String>>read(body(as(administrator, get(PERFORMANCE + "/departments/" + support))),
                "$.data.lines[*].measure.code")).contains("TASKS_FINISHED", "TICKETS_RESOLVED");
        assertThat(JsonPath.<List<String>>read(body(as(lead, get(PERFORMANCE + "/departments/" + department
                + "?teamId=" + team))), "$.data.lines[*].measure.code")).doesNotContain("TICKETS_RESOLVED")
                .contains("TASKS_FINISHED", "TASKS_ON_TIME", "TASKS_OVERDUE");
    }

    @Test
    void theCurrentMonthIsWorkedOutAndCompleteMonthsStayAsRecorded() throws Exception {
        String department = department();
        String team = team(department);
        Session administrator = operator("BUSINESS_ADMINISTRATOR");
        Session worker = operator("SUPPORT_ENGINEER");
        finished(worker, department, team, true);
        finished(worker, department, null, false);

        String path = PERFORMANCE + "/departments/" + department;
        String scorecard = body(as(administrator, get(path)).andExpect(status().isOk()));
        assertThat(soFar(scorecard, "TASKS_FINISHED").get("value")).isEqualTo(2);
        assertThat(soFar(scorecard, "TASKS_ON_TIME")).containsEntry("value", 50).containsEntry("basis", 2);
        assertThat(soFar(body(as(administrator, get(path + "?teamId=" + team))), "TASKS_FINISHED").get("value")).isEqualTo(1);

        // Last month: recorded once, as the records were, and not changed by a record changed later.
        String month = asDatabaseSuperuser().queryForObject(
                "SELECT to_char(date_trunc('month', now() AT TIME ZONE 'Asia/Kolkata') - interval '1 month', 'YYYY-MM-DD')",
                String.class);
        String moved = finished(worker, department, null, true);
        asDatabaseSuperuser().update("UPDATE control_center.tasks SET closed_at = ?::date + interval '10 days' "
                + "WHERE id = ?::uuid", month, moved);
        asDatabaseSuperuser().update("DELETE FROM control_center.performance_figures WHERE month = ?::date", month);
        assertThat(asDatabaseSuperuser().queryForObject("SELECT control_center.performance_record_due()", Integer.class))
                .isGreaterThanOrEqualTo(1);
        assertThat(asDatabaseSuperuser().queryForObject("SELECT control_center.performance_record_due()", Integer.class))
                .isZero();
        asDatabaseSuperuser().update("UPDATE control_center.tasks SET closed_at = ?::date + interval '11 days' "
                + "WHERE id = ?::uuid", month, finished(worker, department, null, true));
        String later = body(as(administrator, get(path)).andExpect(status().isOk()));
        Map<String, Object> lastMonth = figures(later, "TASKS_FINISHED").stream()
                .filter(figure -> figure.get("month").equals(month.substring(0, 7))).findFirst().orElseThrow();
        assertThat(lastMonth).containsEntry("value", 1).containsEntry("soFar", false);
        assertThat(soFar(later, "TASKS_FINISHED").get("value")).isEqualTo(2);
        assertThat(JsonPath.<List<String>>read(later, "$.data.months")).hasSize(13).last().isEqualTo(
                LocalDate.now(ZoneId.of("Asia/Kolkata")).toString().substring(0, 7));
    }

    private String employeeOf(Session session) {
        return asDatabaseSuperuser().queryForObject(
                "SELECT id::text FROM control_center.employees WHERE user_id = ?", String.class, session.userId());
    }

    private ResultActions target(Session by, String department, String measure, String comparison, Object value,
            String fromMonth) throws Exception {
        Map<String, Object> request = new HashMap<>(Map.of("measureCode", measure, "comparison", comparison,
                "fromMonth", fromMonth, "reason", "This quarter's aim"));
        request.put("value", value);
        return as(by, put(PERFORMANCE + "/departments/" + department + "/targets")
                .contentType("application/json").content(new tools.jackson.databind.json.JsonMapper()
                        .writeValueAsString(request)));
    }

    @Test
    void targetsAreSetFromOutsideTheDepartmentAndAMissReachesSomeoneOutsideIt() throws Exception {
        String department = department();
        Session administrator = operator("BUSINESS_ADMINISTRATOR");
        Session insider = operator("BUSINESS_ADMINISTRATOR");
        placeIn(insider, department, null);
        asDatabaseSuperuser().update("UPDATE control_center.departments SET head_id = ?::uuid WHERE id = ?::uuid",
                employeeOf(insider), department);
        Session manager = operator("SUPPORT_MANAGER");
        placeIn(manager, department, null);
        String thisMonth = LocalDate.now(ZoneId.of("Asia/Kolkata")).toString().substring(0, 7);
        String lastMonth = LocalDate.now(ZoneId.of("Asia/Kolkata")).minusMonths(1).toString().substring(0, 7);

        // Only someone who sets targets, outside the department, for its measures, from this month on.
        target(manager, department, "TASKS_OVERDUE", "AT_MOST", 0, thisMonth).andExpect(status().isForbidden());
        target(insider, department, "TASKS_OVERDUE", "AT_MOST", 0, thisMonth).andExpect(status().isUnprocessableContent());
        target(administrator, department, "TICKETS_RESOLVED", "AT_LEAST", 5, thisMonth)
                .andExpect(status().isUnprocessableContent());
        target(administrator, department, "TASKS_ON_TIME", "AT_LEAST", 120, thisMonth)
                .andExpect(status().isUnprocessableContent());
        target(administrator, department, "TASKS_OVERDUE", "AT_MOST", 0, lastMonth)
                .andExpect(status().isUnprocessableContent());
        target(administrator, department, "TASKS_OVERDUE", "AT_MOST", 0, thisMonth).andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].comparison").value("AT_MOST"));
        as(manager, get(PERFORMANCE + "/departments/" + department + "/targets"))
                .andExpect(jsonPath("$.data[0].measureCode").value("TASKS_OVERDUE"));
        String scorecard = body(as(manager, get(PERFORMANCE + "/departments/" + department)));
        assertThat(soFar(scorecard, "TASKS_OVERDUE")).containsEntry("targetComparison", "AT_MOST")
                .containsEntry("targetValue", 0).containsEntry("met", true);
        assertThat(asDatabaseSuperuser().queryForObject("SELECT count(*) FROM control_center.audit_events "
                + "WHERE action = 'PERFORMANCE_TARGET_SET' AND new_state ->> 'department' = ?", Integer.class,
                "Performance " + asDatabaseSuperuser().queryForObject(
                        "SELECT code FROM control_center.departments WHERE id = ?::uuid", String.class, department)))
                .isEqualTo(1);

        // Last month had a target of five finished tasks, set back then; one was finished. Recording it tells the head
        // and whoever sets targets outside the department.
        asDatabaseSuperuser().update("INSERT INTO control_center.performance_targets (department_id, measure_code, "
                + "from_month, comparison, value, reason, set_by) VALUES (?::uuid, 'TASKS_FINISHED', ?::date, 'AT_LEAST', 5, "
                + "'Earlier', ?::uuid)", department, lastMonth + "-01", employeeOf(administrator));
        String moved = finished(operator("SUPPORT_ENGINEER"), department, null, true);
        asDatabaseSuperuser().update("UPDATE control_center.tasks SET closed_at = ?::date + interval '10 days' "
                + "WHERE id = ?::uuid", lastMonth + "-01", moved);
        asDatabaseSuperuser().update("DELETE FROM control_center.performance_figures WHERE month = ?::date", lastMonth + "-01");
        asDatabaseSuperuser().queryForObject("SELECT control_center.performance_record_due()", Integer.class);
        Map<String, Object> recorded = figures(body(as(administrator, get(PERFORMANCE + "/departments/" + department))),
                "TASKS_FINISHED").stream().filter(figure -> figure.get("month").equals(lastMonth)).findFirst().orElseThrow();
        assertThat(recorded).containsEntry("value", 1).containsEntry("targetValue", 5).containsEntry("met", false);
        for (Session told : List.of(administrator, insider)) {
            assertThat(asDatabaseSuperuser().queryForList("SELECT title FROM control_center.notifications n "
                    + "JOIN control_center.employees e ON e.id = n.employee_id WHERE e.user_id = ? "
                    + "AND n.type = 'PERFORMANCE_TARGET_MISSED'", String.class, told.userId()))
                    .anyMatch(title -> title.contains("missed 1 target"));
        }
    }

    @Test
    void withNobodyOutsideWhoSetsTargetsTheSuperAdminsAreTold() throws Exception {
        String department = department();
        Session root = operator("SUPER_ADMIN");
        operator("BUSINESS_ADMINISTRATOR");
        // Everyone who sets targets in the department, for this check only.
        try (Connection connection = asDatabaseSuperuser().getDataSource().getConnection()) {
            connection.setAutoCommit(false);
            try (PreparedStatement move = connection.prepareStatement("UPDATE control_center.employees SET department_id = "
                    + "?::uuid WHERE id = ANY (control_center.holders_of('CC_PERFORMANCE_MANAGE'))")) {
                move.setString(1, department);
                assertThat(move.executeUpdate()).isPositive();
            }
            try (PreparedStatement ask = connection.prepareStatement(
                    "SELECT r::text FROM unnest(control_center.performance_miss_recipients(?::uuid)) r")) {
                ask.setString(1, department);
                List<String> told = new java.util.ArrayList<>();
                try (ResultSet rows = ask.executeQuery()) {
                    while (rows.next()) {
                        told.add(rows.getString(1));
                    }
                }
                assertThat(told).contains(employeeOf(root));
                try (PreparedStatement inside = connection.prepareStatement("SELECT count(*) FROM control_center.employees "
                        + "WHERE id::text = ANY (?) AND department_id IS DISTINCT FROM ?::uuid")) {
                    inside.setArray(1, connection.createArrayOf("text", told.toArray()));
                    inside.setString(2, department);
                    try (ResultSet rows = inside.executeQuery()) {
                        rows.next();
                        assertThat(rows.getInt(1)).as("told from outside the department").isPositive();
                    }
                }
            } finally {
                connection.rollback();
            }
        }
    }

    @Test
    void theDatasetHasCompleteMonthsAsRecorded() throws Exception {
        Session root = operator("SUPER_ADMIN");
        asDatabaseSuperuser().queryForObject("SELECT control_center.performance_record_due()", Integer.class);
        String preview = body(as(root, postJson(CC + "/analytics/preview", Map.of("datasetCode", "PERFORMANCE",
                "definition", Map.of()))).andExpect(status().isOk()));
        assertThat(JsonPath.<List<String>>read(preview, "$.data.columns[*].name")).contains("month", "department",
                "measure", "value", "target", "targetMet");
        assertThat(JsonPath.<List<Object>>read(preview, "$.data.rows")).isNotEmpty();
        as(operator("SUPPORT_MANAGER"), postJson(CC + "/analytics/preview", Map.of("datasetCode", "PERFORMANCE",
                "definition", Map.of()))).andExpect(status().isForbidden());
    }
}
