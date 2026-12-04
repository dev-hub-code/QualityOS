package com.qualityos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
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
}
