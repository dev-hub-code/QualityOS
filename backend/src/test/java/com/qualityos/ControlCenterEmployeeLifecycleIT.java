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
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

/**
 * One person from joining to leaving, checking at each step that their HR record, their access, their roles and their
 * outstanding work agree. The audit of 7 December 2026 named this as the risk: one of them left behind by another.
 */
class ControlCenterEmployeeLifecycleIT extends AbstractIntegrationTest {

    private static final String CC = "/api/v1/control-center";
    private static final String HR = CC + "/hr";
    private static final String PLATFORM = "/api/v1/platform";
    private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Kolkata"));

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString();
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

    /** Changes what HR changes on the employee's page, keeping everything else as it is. */
    private ResultActions change(Session by, String employee, Map<String, Object> changes) throws Exception {
        Map<String, Object> request = new HashMap<>(JsonPath.<Map<String, Object>>read(
                body(as(by, get(CC + "/employees/" + employee))), "$.data"));
        request.keySet().retainAll(List.of("version", "fullName", "email", "designation", "departmentId", "teamId",
                "managerId", "status"));
        request.put("effectiveOn", TODAY.toString());
        request.put("reason", "Lifecycle");
        request.putAll(changes);
        return as(by, put(CC + "/employees/" + employee).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(request)));
    }

    private Map<String, Object> askLeave(Session by, LocalDate on) throws Exception {
        return JsonPath.read(body(as(by, postJson(HR + "/leave", Map.of("leaveType", "CASUAL",
                "startsOn", on.toString(), "endsOn", on.toString()))).andExpect(status().isCreated())), "$.data");
    }

    private ResultActions decide(Session by, Map<String, Object> request) throws Exception {
        long version = asDatabaseSuperuser().queryForObject(
                "SELECT version FROM control_center.leave_requests WHERE id = ?::uuid", Long.class, request.get("id"));
        return as(by, postJson(HR + "/leave/" + request.get("id") + "/decision",
                Map.of("version", version, "decision", "APPROVED", "note", "Fine")));
    }

    private String leaveStatus(Map<String, Object> request) {
        return asDatabaseSuperuser().queryForObject(
                "SELECT status FROM control_center.leave_requests WHERE id = ?::uuid", String.class, request.get("id"));
    }

    private ResultActions handOver(Session by, String employee, String kind, String to) throws Exception {
        return as(by, postJson(CC + "/employees/" + employee + "/hand-over",
                Map.of("kind", kind, "toEmployeeId", to, "reason", "Leaving")));
    }

    private ResultActions access(Session by, Session whose, String role, boolean active) throws Exception {
        return as(by, put(PLATFORM + "/operators/" + whose.userId()).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("role", role, "active", active, "reason", "Lifecycle"))));
    }

    /** A weekday at least a week away, so that it is never today and leave can be asked for it. */
    private static LocalDate aWorkingDay(int weeksAhead) {
        LocalDate day = TODAY.plusWeeks(weeksAhead);
        while (day.getDayOfWeek().getValue() > 5) {
            day = day.plusDays(1);
        }
        return day;
    }

    @Test
    void fromProbationToLeavingNothingIsLeftWithAPersonWhoHasGone() throws Exception {
        Session root = operator("SUPER_ADMIN");
        Session hr = operator("HR_MANAGER");
        Session firstManager = operator("SUPPORT_MANAGER");
        Session nextManager = operator("SUPPORT_MANAGER");
        Session person = operator("SUPPORT_ENGINEER");
        Session successor = operator("SUPPORT_MANAGER");
        String who = employeeOf(person);
        asDatabaseSuperuser().update("UPDATE control_center.employees SET status = 'PROBATION', manager_id = ?::uuid "
                + "WHERE id = ?::uuid", employeeOf(firstManager), who);

        // Confirmed after probation, then promoted: each is its own step in their history.
        change(hr, who, Map.of("status", "ACTIVE", "reason", "Confirmed after probation")).andExpect(status().isOk());
        change(hr, who, Map.of("designation", "Senior Support Engineer", "reason", "Promoted")).andExpect(status().isOk());
        assertThat(asDatabaseSuperuser().queryForList("SELECT kind FROM control_center.employee_history "
                + "WHERE employee_id = ?::uuid ORDER BY sequence", String.class, who))
                .endsWith("STATUS_CHANGED", "DESIGNATION_CHANGED");

        // Leave asked of one manager is decided by whoever manages them when it is decided.
        Map<String, Object> early = askLeave(person, aWorkingDay(2));
        Map<String, Object> later = askLeave(person, aWorkingDay(3));
        change(hr, who, Map.of("managerId", employeeOf(nextManager), "reason", "Moved to another manager"))
                .andExpect(status().isOk());
        decide(firstManager, early).andExpect(status().is4xxClientError());
        decide(nextManager, early).andExpect(status().isOk());
        as(nextManager, get(HR + "/leave?view=DECIDE"))
                .andExpect(jsonPath("$.data.items[*].id", Matchers.hasItem(later.get("id"))));

        // Serving notice: still at work, still with access.
        change(hr, who, Map.of("status", "NOTICE_PERIOD", "reason", "Resigned")).andExpect(status().isOk());
        as(person, get(HR + "/me")).andExpect(status().isOk());

        // What they look after: an article, and an organisation to follow up.
        String article = asDatabaseSuperuser().queryForObject("""
                INSERT INTO control_center.kb_articles (owner_id, created_by) VALUES (?::uuid, ?::uuid)
                RETURNING id::text""", String.class, who, who);
        String organisation = register().tenantId().toString();
        asDatabaseSuperuser().update("""
                INSERT INTO control_center.customer_health (organisation_id, level, level_since, assessed_at, follow_up_by,
                    follow_up_at)
                VALUES (?::uuid, 'AT_RISK', now(), now(), ?::uuid, now())""", organisation, who);

        // Leaving: access goes first, then their work, and only then are they marked as left.
        change(hr, who, Map.of("status", "EXITED")).andExpect(status().isUnprocessableContent());
        access(root, person, "SUPPORT_ENGINEER", false).andExpect(status().is2xxSuccessful());
        as(person, get(HR + "/me")).andExpect(status().isForbidden());
        change(hr, who, Map.of("status", "EXITED")).andExpect(status().isUnprocessableContent());
        as(hr, get(CC + "/employees/" + who + "/open-work"))
                .andExpect(jsonPath("$.data[*].kind", Matchers.containsInAnyOrder("ARTICLE", "CUSTOMER_FOLLOW_UP")));
        handOver(hr, who, "ARTICLE", employeeOf(hr)).andExpect(status().isUnprocessableContent());
        handOver(hr, who, "ARTICLE", employeeOf(successor)).andExpect(status().isOk());
        handOver(hr, who, "CUSTOMER_FOLLOW_UP", employeeOf(successor)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isEmpty());
        assertThat(asDatabaseSuperuser().queryForObject("SELECT owner_id::text FROM control_center.kb_articles "
                + "WHERE id = ?::uuid", String.class, article)).isEqualTo(employeeOf(successor));
        assertThat(asDatabaseSuperuser().queryForObject("SELECT follow_up_by::text FROM control_center.customer_health "
                + "WHERE organisation_id = ?::uuid", String.class, organisation)).isEqualTo(employeeOf(successor));

        change(hr, who, Map.of("status", "EXITED", "reason", "Last working day")).andExpect(status().isOk());

        // Gone: no leave waits on anyone, no role is still theirs, and access cannot be given back.
        assertThat(leaveStatus(later)).isEqualTo("CANCELLED");
        assertThat(leaveStatus(early)).isEqualTo("CANCELLED");
        assertThat(asDatabaseSuperuser().queryForObject("SELECT count(*)::int FROM control_center.employee_roles "
                + "WHERE employee_id = ?::uuid AND ended_at IS NULL", Integer.class, who)).isZero();
        access(root, person, "SUPPORT_ENGINEER", true).andExpect(status().isUnprocessableContent());
        assertThat(asDatabaseSuperuser().queryForList("SELECT kind FROM control_center.employee_history "
                + "WHERE employee_id = ?::uuid ORDER BY sequence DESC LIMIT 1", String.class, who)).containsExactly("EXITED");
    }
}
