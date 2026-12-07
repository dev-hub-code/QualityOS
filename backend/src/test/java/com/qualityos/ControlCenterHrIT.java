package com.qualityos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;

/** Slice 3c: personal records, leave decided by the manager, attendance, and HR roles given by HR. */
class ControlCenterHrIT extends AbstractIntegrationTest {

    private static final String HR = "/api/v1/control-center/hr";
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final byte[] PDF = "%PDF-1.7\nAn offer letter\n".getBytes(StandardCharsets.US_ASCII);

    private static String text(Object value) {
        return new tools.jackson.databind.json.JsonMapper().writeValueAsString(value);
    }

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString();
    }

    private ResultActions putJson(Session by, String path, Object request) throws Exception {
        return as(by, put(path).contentType("application/json").content(text(request)));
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

    private void reportsTo(Session person, Session manager) {
        asDatabaseSuperuser().update("UPDATE control_center.employees SET manager_id = ?::uuid WHERE id = ?::uuid",
                employeeOf(manager), employeeOf(person));
    }

    private Map<String, Object> ask(Session by, String type, String from, String to) throws Exception {
        return JsonPath.read(body(as(by, postJson(HR + "/leave", Map.of("leaveType", type, "startsOn", from, "endsOn", to)))
                .andExpect(status().isCreated())), "$.data");
    }

    private ResultActions decide(Session by, Map<String, Object> request, String decision) throws Exception {
        return as(by, postJson(HR + "/leave/" + request.get("id") + "/decision", Map.of("version", request.get("version"),
                "decision", decision, "note", "Noted")));
    }

    @Test
    void aPersonalFileIsHrsAndTheirOwnAndPayIsTheManagersAlone() throws Exception {
        Session person = operator("SUPPORT_ENGINEER");
        Session manager = operator("SUPPORT_MANAGER");
        Session senior = operator("SENIOR_HR");
        Session hrManager = operator("HR_MANAGER");
        Session auditor = operator("READ_ONLY_AUDITOR");
        reportsTo(person, manager);
        String id = employeeOf(person);
        String path = HR + "/records/" + id;

        as(manager, get(path)).andExpect(status().isNotFound());
        as(auditor, get(path)).andExpect(status().isNotFound());
        as(person, get(path)).andExpect(status().isOk()).andExpect(jsonPath("$.data.payVisible").value(true));

        putJson(senior, path, Map.of("version", 0, "address", "12 MG Road, Pune", "personalPhone", "+91 98000 00000",
                "reason", "Joining form")).andExpect(status().isOk());
        putJson(senior, path, Map.of("version", 0, "address", "Elsewhere", "reason", "Again"))
                .andExpect(status().isConflict());
        putJson(person, path, Map.of("version", 1, "address", "Mine", "reason", "Moved")).andExpect(status().isForbidden());
        String audit = asDatabaseSuperuser().queryForObject("SELECT new_state::text FROM control_center.audit_events "
                + "WHERE action = 'HR_RECORD_CHANGED' AND entity_id = ?", String.class, id);
        assertThat(audit).contains("address", "personalPhone").doesNotContain("MG Road", "98000");

        putJson(senior, path + "/pay", Map.of("version", 0, "payGrade", "L3", "reason", "Offer"))
                .andExpect(status().isForbidden());
        putJson(hrManager, path + "/pay", Map.of("version", 0, "payGrade", "L3", "annualCtc", 1800000, "reason", "Offer"))
                .andExpect(status().isOk());
        putJson(hrManager, HR + "/records/" + employeeOf(hrManager) + "/pay",
                Map.of("version", 0, "payGrade", "L9", "annualCtc", 9900000, "reason", "Raise")).andExpect(status().isForbidden());
        as(senior, get(path)).andExpect(jsonPath("$.data.payVisible").value(false))
                .andExpect(jsonPath("$.data.annualCtc").doesNotExist())
                .andExpect(jsonPath("$.data.address").value("12 MG Road, Pune"));
        as(person, get(path)).andExpect(jsonPath("$.data.payGrade").value("L3"))
                .andExpect(jsonPath("$.data.annualCtc").value(1800000));

        String document = JsonPath.read(body(mvc.perform(multipart(path + "/documents").file(
                        new MockMultipartFile("file", "offer.pdf", "application/pdf", PDF)).param("kind", "OFFER_LETTER")
                .header(HttpHeaders.AUTHORIZATION, senior.bearer())).andExpect(status().isCreated())), "$.data.id");
        mvc.perform(multipart(path + "/documents").file(new MockMultipartFile("file", "x.pdf", "application/pdf", PDF))
                .param("kind", "OFFER_LETTER").header(HttpHeaders.AUTHORIZATION, person.bearer()))
                .andExpect(status().isForbidden());
        as(person, get(HR + "/documents/" + document)).andExpect(status().isOk());
        as(manager, get(HR + "/documents/" + document)).andExpect(status().isNotFound());
        as(manager, get(path + "/documents")).andExpect(status().isNotFound());
    }

    @Test
    void leaveGoesToTheManagerAndNobodyDecidesTheirOwn() throws Exception {
        Session person = operator("SUPPORT_ENGINEER");
        Session manager = operator("SUPPORT_MANAGER");
        Session senior = operator("SENIOR_HR");
        Session hrManager = operator("HR_MANAGER");
        reportsTo(person, manager);

        // Monday and Tuesday.
        Map<String, Object> asked = ask(person, "CASUAL", "2027-03-08", "2027-03-09");
        assertThat(asked).containsEntry("days", 2.0).containsEntry("status", "PENDING")
                .containsEntry("approverId", employeeOf(manager));
        as(manager, get("/api/v1/control-center/notifications?size=50"))
                .andExpect(jsonPath("$.data.items[?(@.type=='LEAVE_REQUESTED')]").isNotEmpty());
        as(manager, get(HR + "/leave?view=DECIDE"))
                .andExpect(jsonPath("$.data.items[?(@.id=='" + asked.get("id") + "')]").isNotEmpty());
        decide(senior, asked, "APPROVED").andExpect(status().isForbidden());
        decide(manager, asked, "APPROVED").andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("APPROVED"));
        as(person, get(HR + "/leave/balances?year=2027"))
                .andExpect(jsonPath("$.data[?(@.leaveType=='CASUAL')].taken").value(Matchers.contains(2.0)))
                .andExpect(jsonPath("$.data[?(@.leaveType=='CASUAL')].remaining").value(Matchers.contains(10.0)));

        as(person, postJson(HR + "/leave", Map.of("leaveType", "SICK", "startsOn", "2027-03-09", "endsOn", "2027-03-10")))
                .andExpect(status().isUnprocessableContent());
        as(person, postJson(HR + "/leave", Map.of("leaveType", "CASUAL", "startsOn", "2027-04-05", "endsOn", "2027-04-30")))
                .andExpect(status().isUnprocessableContent());
        as(person, postJson(HR + "/leave", Map.of("leaveType", "CASUAL", "startsOn", "2027-03-13", "endsOn", "2027-03-14")))
                .andExpect(status().isUnprocessableContent());

        // With no manager, HR decides; but never their own.
        Map<String, Object> theirs = ask(senior, "EARNED", "2027-05-03", "2027-05-03");
        assertThat(theirs.get("approverId")).isNull();
        decide(senior, theirs, "APPROVED").andExpect(status().isForbidden());
        decide(hrManager, theirs, "REJECTED").andExpect(status().isOk());
        assertThatThrownBy(() -> asDatabaseSuperuser().update("UPDATE control_center.leave_requests SET status = 'APPROVED', "
                + "decided_by = employee_id, decided_at = now() WHERE id = ?::uuid", asked.get("id")))
                .hasMessageContaining("ck_cc_leave_requests_self");

        Map<String, Object> approved = JsonPath.<List<Map<String, Object>>>read(body(as(person, get(HR + "/leave"))),
                "$.data.items[?(@.id=='" + asked.get("id") + "')]").getFirst();
        as(person, postJson(HR + "/leave/" + asked.get("id") + "/cancel", Map.of("version", approved.get("version"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("CANCELLED"));
        as(person, get(HR + "/leave?view=ALL")).andExpect(status().isForbidden());
    }

    @Test
    void eachPersonChecksInOnceAndHrCorrectsOthersWithAReason() throws Exception {
        Session person = operator("SUPPORT_ENGINEER");
        Session manager = operator("SUPPORT_MANAGER");
        Session colleague = operator("SUPPORT_ENGINEER");
        Session senior = operator("SENIOR_HR");
        reportsTo(person, manager);
        String today = LocalDate.now(INDIA).toString();

        as(person, postJson(HR + "/attendance/check-out", Map.of())).andExpect(status().isUnprocessableContent());
        as(person, postJson(HR + "/attendance/check-in", Map.of())).andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.day=='" + today + "')].kind").value(Matchers.contains("PRESENT")));
        as(person, postJson(HR + "/attendance/check-in", Map.of())).andExpect(status().isUnprocessableContent());
        as(person, postJson(HR + "/attendance/check-out", Map.of())).andExpect(status().isOk());
        as(person, postJson(HR + "/attendance/check-out", Map.of())).andExpect(status().isUnprocessableContent());

        String id = employeeOf(person);
        as(manager, get(HR + "/attendance?employeeId=" + id)).andExpect(jsonPath("$.data").isNotEmpty());
        as(colleague, get(HR + "/attendance?employeeId=" + id)).andExpect(jsonPath("$.data").isEmpty());

        LocalDate day = LocalDate.now(INDIA).minusDays(1);
        Map<String, Object> times = Map.of("checkedInAt", ZonedDateTime.of(day.atTime(9, 30), INDIA).toInstant().toString(),
                "checkedOutAt", ZonedDateTime.of(day.atTime(18, 0), INDIA).toInstant().toString(), "reason", "Forgot");
        putJson(manager, HR + "/attendance/" + id + "/" + day, times).andExpect(status().isForbidden());
        putJson(senior, HR + "/attendance/" + employeeOf(senior) + "/" + day, times).andExpect(status().isForbidden());
        putJson(senior, HR + "/attendance/" + id + "/" + day, times).andExpect(status().isOk());
        putJson(senior, HR + "/attendance/" + id + "/" + day.plusDays(2), times).andExpect(status().isUnprocessableContent());
        as(person, get(HR + "/attendance?month=" + day.withDayOfMonth(1)))
                .andExpect(jsonPath("$.data[?(@.day=='" + day + "')].workedMinutes").value(Matchers.contains(510)))
                .andExpect(jsonPath("$.data[?(@.day=='" + day + "')].corrected").value(Matchers.contains(true)));
    }

    @Test
    void theHrManagerGivesHrRolesToOthersButNeverTheirOwnOrTheirOwnRole() throws Exception {
        Session hrManager = operator("HR_MANAGER");
        Session senior = operator("SENIOR_HR");
        Session engineer = operator("SUPPORT_ENGINEER");
        String path = HR + "/roles/" + employeeOf(engineer);

        as(hrManager, get(path)).andExpect(jsonPath("$.data[*].code",
                Matchers.containsInAnyOrder("RECRUITER", "RECRUITING_MANAGER", "SENIOR_HR")));
        putJson(hrManager, path + "/RECRUITER", Map.of("hold", true, "reason", "Hiring season")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.code=='RECRUITER')].held").value(Matchers.contains(true)));
        putJson(hrManager, path + "/HR_MANAGER", Map.of("hold", true, "reason", "Peer")).andExpect(status().isUnprocessableContent());
        putJson(hrManager, path + "/SUPPORT_MANAGER", Map.of("hold", true, "reason", "Not HR"))
                .andExpect(status().isUnprocessableContent());
        putJson(hrManager, HR + "/roles/" + employeeOf(hrManager) + "/RECRUITER", Map.of("hold", true, "reason", "Me"))
                .andExpect(status().isForbidden());
        putJson(senior, path + "/RECRUITER", Map.of("hold", false, "reason", "No")).andExpect(status().isForbidden());
        putJson(hrManager, path + "/RECRUITER", Map.of("hold", false, "reason", "Season over")).andExpect(status().isOk());
        assertThat(asDatabaseSuperuser().queryForObject("SELECT count(*) FROM control_center.audit_events "
                + "WHERE action IN ('HR_ROLE_GRANTED', 'HR_ROLE_REMOVED') AND entity_id = ?", Long.class,
                employeeOf(engineer))).isEqualTo(2);
    }
}
