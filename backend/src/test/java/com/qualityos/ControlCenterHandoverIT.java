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
import java.util.UUID;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

/** A leaver's open work goes to someone else before they leave, and none of it is left with them. */
class ControlCenterHandoverIT extends AbstractIntegrationTest {

    private static final String CC = "/api/v1/control-center";

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString();
    }

    private static String text(Object value) {
        return new tools.jackson.databind.json.JsonMapper().writeValueAsString(value);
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

    private ResultActions leave(Session by, String employee) throws Exception {
        Map<String, Object> request = new HashMap<>(JsonPath.<Map<String, Object>>read(
                body(as(by, get(CC + "/employees/" + employee))), "$.data"));
        request.keySet().retainAll(List.of("version", "fullName", "email", "designation", "departmentId", "teamId",
                "managerId"));
        request.put("status", "EXITED");
        request.put("effectiveOn", LocalDate.now(ZoneId.of("Asia/Kolkata")).toString());
        request.put("reason", "Resigned");
        return as(by, put(CC + "/employees/" + employee).contentType("application/json").content(text(request)));
    }

    private ResultActions handOver(Session by, String employee, String kind, String to) throws Exception {
        return as(by, postJson(CC + "/employees/" + employee + "/hand-over",
                Map.of("kind", kind, "toEmployeeId", to, "reason", "Leaving at the end of the month")));
    }

    @Test
    void aLeaversWorkIsHandedOverBeforeTheyLeave() throws Exception {
        Session hr = operator("HR_MANAGER");
        Session leaver = operator("SALES_EXECUTIVE");
        Session successor = operator("SALES_EXECUTIVE");
        Session engineer = operator("SUPPORT_ENGINEER");
        String who = employeeOf(leaver);

        String deal = JsonPath.read(body(as(leaver, postJson(CC + "/sales/opportunities", Map.of("name", "Rollout",
                "company", "Acme " + UUID.randomUUID(), "value", 120000))).andExpect(status().isCreated())), "$.data.id");
        String task = JsonPath.read(body(as(leaver, postJson(CC + "/tasks", Map.of("title", "Follow up " + UUID.randomUUID(),
                "assigneeIds", List.of(who)))).andExpect(status().isCreated())), "$.data.id");

        String path = CC + "/employees/" + who + "/open-work";
        as(hr, get(path)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].kind", Matchers.containsInAnyOrder("DEAL", "TASK")))
                .andExpect(jsonPath("$.data[?(@.kind=='DEAL')].link").value(Matchers.contains(
                        "/platform/sales/opportunities/" + deal)));
        // Nobody else's to look at, or move.
        as(successor, get(path)).andExpect(status().isForbidden());
        handOver(successor, who, "DEAL", employeeOf(successor)).andExpect(status().isForbidden());

        // They cannot leave with work still theirs.
        asDatabaseSuperuser().update("UPDATE platform_admins SET deactivated_at = now() WHERE user_id = ?", leaver.userId());
        leave(hr, who).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error.message").value(Matchers.containsString("Hand it over")));

        // A deal goes only to someone in sales; a task to anyone still here.
        handOver(hr, who, "DEAL", employeeOf(engineer)).andExpect(status().isUnprocessableContent());
        handOver(hr, who, "DEAL", who).andExpect(status().isUnprocessableContent());
        handOver(hr, who, "DEAL", employeeOf(successor)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].kind", Matchers.contains("TASK")));
        handOver(hr, who, "DEAL", employeeOf(successor)).andExpect(status().isUnprocessableContent());
        handOver(hr, who, "TASK", employeeOf(engineer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isEmpty());

        assertThat(asDatabaseSuperuser().queryForObject("SELECT owner_id::text FROM control_center.opportunities "
                + "WHERE id = ?::uuid", String.class, deal)).isEqualTo(employeeOf(successor));
        assertThat(asDatabaseSuperuser().queryForList("SELECT employee_id::text FROM control_center.task_assignments "
                + "WHERE task_id = ?::uuid AND ended_at IS NULL", String.class, task)).containsExactly(employeeOf(engineer));
        assertThat(asDatabaseSuperuser().queryForObject("SELECT count(*) FROM control_center.sales_activities "
                + "WHERE opportunity_id = ?::uuid AND kind = 'OWNER' AND body LIKE 'Handed over to %'", Integer.class, deal))
                .isEqualTo(1);
        assertThat(asDatabaseSuperuser().queryForList("SELECT n.title FROM control_center.notifications n "
                + "WHERE n.employee_id = ?::uuid AND n.type = 'WORK_HANDED_OVER'", String.class, employeeOf(successor)))
                .containsExactly("1 deal handed over to you");
        assertThat(asDatabaseSuperuser().queryForList("SELECT new_state ->> 'kind' FROM control_center.audit_events "
                + "WHERE action = 'WORK_HANDED_OVER' AND entity_id = ? ORDER BY occurred_at", String.class, who))
                .containsExactly("DEAL", "TASK");

        leave(hr, who).andExpect(status().isOk());
    }
}
