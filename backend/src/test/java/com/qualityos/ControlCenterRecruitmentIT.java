package com.qualityos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.qualityos.controlcenter.service.RecruitmentService;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;

/** Slice 3c-2: openings approved before recruiting, blind scorecards, offers within budget, hiring, and erasure. */
@SuppressWarnings("unchecked")
class ControlCenterRecruitmentIT extends AbstractIntegrationTest {

    private static final String CC = "/api/v1/control-center";
    private static final String RECRUITMENT = CC + "/recruitment";
    private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Kolkata"));
    private static final byte[] PDF = "%PDF-1.7\nA resume\n".getBytes(StandardCharsets.US_ASCII);

    @Autowired
    private RecruitmentService recruitment;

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

    private String department() {
        return asDatabaseSuperuser().queryForObject(
                "SELECT id::text FROM control_center.departments WHERE active ORDER BY code LIMIT 1", String.class);
    }

    private Map<String, Object> raise(Session by, String hiringManager, int budgetMax) throws Exception {
        Map<String, Object> request = new HashMap<>(Map.of("title", "Support engineer", "departmentId", department(),
                "headcount", 1, "budgetMin", 600000, "budgetMax", budgetMax));
        request.put("hiringManagerId", hiringManager);
        return JsonPath.read(body(as(by, postJson(RECRUITMENT + "/openings", request)).andExpect(status().isCreated())),
                "$.data");
    }

    private ResultActions decide(Session by, Object request, String decision) throws Exception {
        return as(by, postJson(CC + "/approvals/" + request + "/decision", Map.of("decision", decision, "note", "Agreed")));
    }

    private String add(Session by, Object opening, String name, String email) throws Exception {
        return JsonPath.read(body(as(by, postJson(RECRUITMENT + "/openings/" + opening + "/candidates", Map.of(
                "fullName", name, "email", email, "phone", "+91 90000 00000", "source", "JOB_BOARD")))
                .andExpect(status().isCreated())), "$.data.candidate.id");
    }

    private Map<String, Object> candidate(Session by, String id) throws Exception {
        return JsonPath.read(body(as(by, get(RECRUITMENT + "/candidates/" + id)).andExpect(status().isOk())), "$.data");
    }

    private Map<String, Object> opening(Session by, Object id) throws Exception {
        return JsonPath.read(body(as(by, get(RECRUITMENT + "/openings/" + id)).andExpect(status().isOk())), "$.data");
    }

    @Test
    void anOpeningWaitsForHrsApprovalBeforeAnyoneIsAdded() throws Exception {
        Session recruitingManager = operator("RECRUITING_MANAGER");
        Session recruiter = operator("RECRUITER");
        Session hr = operator("HR_MANAGER");
        Session hiringManager = operator("SUPPORT_MANAGER");
        Session outsider = operator("SUPPORT_ENGINEER");

        as(recruiter, postJson(RECRUITMENT + "/openings", Map.of("title", "x", "departmentId", department(),
                "headcount", 1, "budgetMax", 1))).andExpect(status().isForbidden());
        Map<String, Object> opening = raise(recruitingManager, employeeOf(hiringManager), 1500000);
        assertThat(opening.get("status")).isEqualTo("PENDING_APPROVAL");
        assertThat((String) opening.get("number")).startsWith("OP-");
        as(recruiter, postJson(RECRUITMENT + "/openings/" + opening.get("id") + "/candidates", Map.of(
                "fullName", "Too early", "source", "WEBSITE"))).andExpect(status().isUnprocessableEntity());

        as(hiringManager, get(RECRUITMENT + "/openings/" + opening.get("id"))).andExpect(status().isOk());
        as(outsider, get(RECRUITMENT + "/openings/" + opening.get("id"))).andExpect(status().isNotFound());
        decide(recruitingManager, opening.get("requestId"), "APPROVED").andExpect(status().is4xxClientError());
        decide(hr, opening.get("requestId"), "APPROVED").andExpect(status().isOk());
        assertThat(opening(recruiter, opening.get("id")).get("status")).isEqualTo("OPEN");

        // Cancelling closes it and everyone still in it.
        String candidate = add(recruiter, opening.get("id"), "Meera Iyer", "meera-" + opening.get("id") + "@example.com");
        Map<String, Object> open = opening(recruiter, opening.get("id"));
        as(recruiter, postJson(RECRUITMENT + "/openings/" + opening.get("id") + "/cancel",
                Map.of("version", open.get("version"), "note", "Budget moved"))).andExpect(status().isForbidden());
        as(recruitingManager, postJson(RECRUITMENT + "/openings/" + opening.get("id") + "/cancel",
                Map.of("version", open.get("version"), "note", "Budget moved"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CANCELLED"));
        assertThat(((Map<?, ?>) candidate(recruiter, candidate).get("candidate")).get("stage")).isEqualTo("WITHDRAWN");
    }

    @Test
    void anInterviewerSeesOtherScorecardsOnlyAfterGivingTheirOwn() throws Exception {
        Session recruitingManager = operator("RECRUITING_MANAGER");
        Session recruiter = operator("RECRUITER");
        Session hr = operator("HR_MANAGER");
        Session first = operator("SUPPORT_ENGINEER");
        Session second = operator("SUPPORT_ENGINEER");
        Session outsider = operator("SUPPORT_ENGINEER");
        Map<String, Object> opening = raise(recruitingManager, null, 1500000);
        decide(hr, opening.get("requestId"), "APPROVED").andExpect(status().isOk());
        String email = "arjun-" + opening.get("id") + "@example.com";
        String id = add(recruiter, opening.get("id"), "Arjun Menon", email);
        as(recruiter, postJson(RECRUITMENT + "/openings/" + opening.get("id") + "/candidates", Map.of(
                "fullName", "Arjun again", "email", email.toUpperCase(), "source", "REFERRAL"))).andExpect(status().isConflict());

        mvc.perform(multipart(RECRUITMENT + "/candidates/" + id + "/resume").file(
                new MockMultipartFile("file", "arjun.pdf", "application/pdf", PDF))
                .header(HttpHeaders.AUTHORIZATION, recruiter.bearer())).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.candidate.resumeFileName").value("arjun.pdf"));
        as(outsider, get(RECRUITMENT + "/candidates/" + id)).andExpect(status().isNotFound());
        as(outsider, get(RECRUITMENT + "/candidates/" + id + "/resume")).andExpect(status().isNotFound());

        Map<String, Object> schedule = Map.of("round", "Technical", "mode", "VIDEO",
                "scheduledAt", Instant.now().minus(1, ChronoUnit.HOURS).toString(), "durationMinutes", 60,
                "panel", List.of(employeeOf(first), employeeOf(second)));
        Map<String, Object> scheduled = JsonPath.read(body(as(recruiter, postJson(RECRUITMENT + "/candidates/" + id
                + "/interviews", schedule)).andExpect(status().isCreated())), "$.data");
        assertThat(((Map<?, ?>) scheduled.get("candidate")).get("stage")).isEqualTo("INTERVIEW");
        String interview = JsonPath.read(scheduled, "$.interviews[0].id");
        assertThat(asDatabaseSuperuser().queryForObject("SELECT count(*) FROM control_center.notifications "
                + "WHERE type = 'INTERVIEW_SCHEDULED' AND employee_id = ?::uuid", Integer.class, employeeOf(first))).isEqualTo(1);

        // The interviewer reads the candidate and resume, never the offers.
        Map<String, Object> seen = candidate(first, id);
        assertThat((List<?>) seen.get("offers")).isEmpty();
        as(first, get(RECRUITMENT + "/candidates/" + id + "/resume")).andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, org.hamcrest.Matchers.startsWith("attachment")));

        String scorecard = RECRUITMENT + "/interviews/" + interview + "/scorecard";
        as(outsider, postJson(scorecard, Map.of("rating", 4, "recommendation", "YES"))).andExpect(status().isNotFound());
        as(second, postJson(scorecard, Map.of("rating", 2, "recommendation", "NO", "notes", "Weak on SQL")))
                .andExpect(status().isNoContent());
        Map<String, Object> before = seatOf(candidate(first, id), employeeOf(second));
        assertThat(before.get("rating")).isNull();
        assertThat(before.get("notes")).isNull();
        assertThat(before.get("hidden")).isEqualTo(true);
        assertThat(seatOf(candidate(recruiter, id), employeeOf(second)).get("rating")).isEqualTo(2);

        as(first, postJson(scorecard, Map.of("rating", 5, "recommendation", "STRONG_YES"))).andExpect(status().isNoContent());
        as(first, postJson(scorecard, Map.of("rating", 1, "recommendation", "NO"))).andExpect(status().isUnprocessableEntity());
        Map<String, Object> after = candidate(first, id);
        assertThat(seatOf(after, employeeOf(second)).get("notes")).isEqualTo("Weak on SQL");
        assertThat(JsonPath.<String>read(after, "$.interviews[0].status")).isEqualTo("DONE");

        // An interview still to come takes no scorecard yet.
        Map<String, Object> later = new HashMap<>(schedule);
        later.put("scheduledAt", Instant.now().plus(2, ChronoUnit.DAYS).toString());
        later.put("round", "Manager");
        String next = JsonPath.read(body(as(recruiter, postJson(RECRUITMENT + "/candidates/" + id + "/interviews", later))),
                "$.data.interviews[1].id");
        as(first, postJson(RECRUITMENT + "/interviews/" + next + "/scorecard", Map.of("rating", 3, "recommendation", "YES")))
                .andExpect(status().isUnprocessableEntity());
        List<Map<String, Object>> mine = JsonPath.read(body(as(first, get(RECRUITMENT + "/interviews/mine?upcoming=true"))),
                "$.data");
        assertThat(mine).extracting(row -> row.get("id")).contains(next).doesNotContain(interview);
    }

    @Test
    void anOfferAboveBudgetWaitsForHrAndTheHireBecomesAnEmployee() throws Exception {
        Session recruitingManager = operator("RECRUITING_MANAGER");
        Session recruiter = operator("RECRUITER");
        Session hr = operator("HR_MANAGER");
        Session hiringManager = operator("SUPPORT_MANAGER");
        Map<String, Object> opening = raise(recruitingManager, employeeOf(hiringManager), 1500000);
        decide(hr, opening.get("requestId"), "APPROVED").andExpect(status().isOk());
        String chosen = add(recruiter, opening.get("id"), "Kavya Rao", "kavya-" + opening.get("id") + "@example.com");
        String other = add(recruiter, opening.get("id"), "Rahul Das", "rahul-" + opening.get("id") + "@example.com");

        // Within budget: approved at once; declined, they go back to interviewing.
        as(recruiter, postJson(RECRUITMENT + "/candidates/" + other + "/offers",
                Map.of("annualCtc", 1200000, "joinsOn", TODAY.toString()))).andExpect(status().isForbidden());
        Map<String, Object> within = JsonPath.read(body(as(recruitingManager, postJson(RECRUITMENT + "/candidates/" + other
                + "/offers", Map.of("annualCtc", 1200000, "joinsOn", TODAY.toString()))).andExpect(status().isCreated())),
                "$.data.offers[0]");
        assertThat(within.get("status")).isEqualTo("APPROVED");
        as(recruitingManager, postJson(RECRUITMENT + "/offers/" + within.get("id") + "/settle",
                Map.of("version", within.get("version"), "outcome", "DECLINED"))).andExpect(status().isNoContent());
        assertThat(((Map<?, ?>) candidate(recruiter, other).get("candidate")).get("stage")).isEqualTo("INTERVIEW");

        Map<String, Object> above = JsonPath.read(body(as(recruitingManager, postJson(RECRUITMENT + "/candidates/" + chosen
                + "/offers", Map.of("annualCtc", 1800000, "joinsOn", TODAY.toString()))).andExpect(status().isCreated())),
                "$.data.offers[0]");
        assertThat(above.get("status")).isEqualTo("PENDING_APPROVAL");
        assertThat(above.get("aboveBudget")).isEqualTo(true);
        as(recruitingManager, postJson(RECRUITMENT + "/candidates/" + chosen + "/offers",
                Map.of("annualCtc", 1700000, "joinsOn", TODAY.toString()))).andExpect(status().isConflict());
        as(recruitingManager, postJson(RECRUITMENT + "/offers/" + above.get("id") + "/settle",
                Map.of("version", above.get("version"), "outcome", "ACCEPTED"))).andExpect(status().isUnprocessableEntity());
        decide(recruitingManager, above.get("requestId"), "APPROVED").andExpect(status().is4xxClientError());
        decide(hr, above.get("requestId"), "APPROVED").andExpect(status().isOk());
        Map<String, Object> approved = JsonPath.read(candidate(recruiter, chosen), "$.offers[0]");
        assertThat(approved.get("status")).isEqualTo("APPROVED");

        as(recruitingManager, postJson(RECRUITMENT + "/offers/" + approved.get("id") + "/settle",
                Map.of("version", approved.get("version"), "outcome", "ACCEPTED"))).andExpect(status().isNoContent());
        assertThat(((Map<?, ?>) candidate(recruiter, chosen).get("candidate")).get("stage")).isEqualTo("HIRED");
        assertThat(opening(recruiter, opening.get("id")).get("status")).isEqualTo("FILLED");
        assertThat(((Map<?, ?>) candidate(recruiter, other).get("candidate")).get("stage")).isEqualTo("WITHDRAWN");
        assertThat(asDatabaseSuperuser().queryForObject("SELECT count(*) FROM control_center.notifications "
                + "WHERE type = 'OFFER_ACCEPTED' AND employee_id = ?::uuid", Integer.class, employeeOf(hiringManager)))
                .isEqualTo(1);

        String workEmail = "kavya-" + opening.get("id") + "@qualityos.test";
        as(recruitingManager, postJson(RECRUITMENT + "/candidates/" + chosen + "/employee", Map.of("workEmail", workEmail)))
                .andExpect(status().isForbidden());
        String employee = JsonPath.read(body(as(hr, postJson(RECRUITMENT + "/candidates/" + chosen + "/employee",
                Map.of("workEmail", workEmail))).andExpect(status().isOk())), "$.data.candidate.employeeId");
        as(hr, postJson(RECRUITMENT + "/candidates/" + chosen + "/employee", Map.of("workEmail", "x" + workEmail)))
                .andExpect(status().isConflict());
        Map<String, Object> made = asDatabaseSuperuser().queryForMap("SELECT e.full_name, e.status, e.manager_id::text AS manager, "
                + "r.personal_email, p.annual_ctc FROM control_center.employees e "
                + "JOIN control_center.hr_records r ON r.employee_id = e.id JOIN control_center.hr_pay p ON p.employee_id = e.id "
                + "WHERE e.id = ?::uuid", employee);
        assertThat(made.get("full_name")).isEqualTo("Kavya Rao");
        assertThat(made.get("status")).isEqualTo("PROBATION");
        assertThat(made.get("manager")).isEqualTo(employeeOf(hiringManager));
        assertThat(made.get("personal_email")).isEqualTo("kavya-" + opening.get("id") + "@example.com");
        assertThat(((java.math.BigDecimal) made.get("annual_ctc")).intValue()).isEqualTo(1800000);
    }

    @Test
    void aCandidateNotHiredIsErasedOnceKeptLongEnough() throws Exception {
        Session recruitingManager = operator("RECRUITING_MANAGER");
        Session recruiter = operator("RECRUITER");
        Session hr = operator("HR_MANAGER");
        Map<String, Object> opening = raise(recruitingManager, null, 1500000);
        decide(hr, opening.get("requestId"), "APPROVED").andExpect(status().isOk());
        String id = add(recruiter, opening.get("id"), "Old Applicant", "old-" + opening.get("id") + "@example.com");
        mvc.perform(multipart(RECRUITMENT + "/candidates/" + id + "/resume").file(
                new MockMultipartFile("file", "old.pdf", "application/pdf", PDF))
                .header(HttpHeaders.AUTHORIZATION, recruiter.bearer())).andExpect(status().isOk());
        Map<String, Object> current = (Map<String, Object>) candidate(recruiter, id).get("candidate");
        as(recruiter, postJson(RECRUITMENT + "/candidates/" + id + "/stage", Map.of("version", current.get("version"),
                "stage", "REJECTED"))).andExpect(status().isUnprocessableEntity());
        as(recruiter, postJson(RECRUITMENT + "/candidates/" + id + "/stage", Map.of("version", current.get("version"),
                "stage", "REJECTED", "reason", "Not enough experience"))).andExpect(status().isOk());

        Map<String, Object> settings = JsonPath.read(body(as(recruiter, get(RECRUITMENT + "/settings"))), "$.data");
        putJson(recruitingManager, RECRUITMENT + "/settings", Map.of("version", settings.get("version"),
                "retentionMonths", 6, "reason", "Shorter")).andExpect(status().isForbidden());
        putJson(hr, RECRUITMENT + "/settings", Map.of("version", settings.get("version"), "retentionMonths", 61,
                "reason", "Longer")).andExpect(status().isBadRequest());

        recruitment.eraseDue();
        assertThat(((Map<?, ?>) candidate(recruiter, id).get("candidate")).get("fullName")).isEqualTo("Old Applicant");
        asDatabaseSuperuser().update("UPDATE control_center.candidates SET closed_at = now() - INTERVAL '13 months' "
                + "WHERE id = ?::uuid", id);
        assertThat(recruitment.eraseDue()).isPositive();
        Map<String, Object> erased = (Map<String, Object>) candidate(recruiter, id).get("candidate");
        assertThat(erased.get("fullName")).isNull();
        assertThat(erased.get("email")).isNull();
        assertThat(erased.get("resumeFileName")).isNull();
        assertThat(erased.get("erasedAt")).isNotNull();
        assertThat(erased.get("stage")).isEqualTo("REJECTED");
        as(recruiter, get(RECRUITMENT + "/candidates/" + id + "/resume")).andExpect(status().isNotFound());
        assertThat((List<?>) candidate(recruiter, id).get("activity")).isEmpty();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> seatOf(Map<String, Object> detail, String employee) {
        List<Map<String, Object>> panel = JsonPath.read(detail, "$.interviews[0].panel");
        return panel.stream().filter(seat -> employee.equals(seat.get("employeeId"))).findFirst().orElseThrow();
    }
}
