package com.qualityos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

/** Stages of one's own within the fixed statuses of the sales and recruitment pipelines. */
class ControlCenterPipelineIT extends AbstractIntegrationTest {

    private static final String CC = "/api/v1/control-center";
    private static final String DEALS = CC + "/pipelines/OPPORTUNITY";
    private static final String CANDIDATES = CC + "/pipelines/CANDIDATE";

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

    private Map<String, Object> stage(Session by, String pipeline, String status, String name, Integer position)
            throws Exception {
        Map<String, Object> request = new HashMap<>(Map.of("status", status, "name", name, "reason", "Our steps"));
        if (position != null) {
            request.put("position", position);
        }
        return JsonPath.read(body(as(by, postJson(pipeline + "/stages", request)).andExpect(status().isCreated())), "$.data");
    }

    private String deal(Session by) throws Exception {
        return JsonPath.read(body(as(by, postJson(CC + "/sales/opportunities", Map.of("name", "Rollout",
                "company", "Acme " + UUID.randomUUID(), "value", 120000))).andExpect(status().isCreated())), "$.data.id");
    }

    private Map<String, Object> place(Session by, String pipeline, String id) throws Exception {
        return JsonPath.read(body(as(by, get(pipeline + "/records/" + id)).andExpect(status().isOk())), "$.data");
    }

    private ResultActions move(Session by, String pipeline, String id, String status, Object stage) throws Exception {
        Map<String, Object> request = new HashMap<>(Map.of("version", place(by, pipeline, id).get("version"),
                "status", status));
        request.put("stageId", stage);
        return putJson(by, pipeline + "/records/" + id, request);
    }

    @Test
    void aDealTakesTheFirstStepOfItsStageAndMovesBetweenStepsAndStages() throws Exception {
        Session manager = operator("SALES_MANAGER");
        Session seller = operator("SALES_EXECUTIVE");
        String unique = UUID.randomUUID().toString().substring(0, 8);
        Map<String, Object> legal = stage(manager, DEALS, "NEGOTIATION", "Legal " + unique, null);
        Map<String, Object> procurement = stage(manager, DEALS, "NEGOTIATION", "Procurement " + unique, null);
        // A seller does not change the steps, and steps are only for open stages.
        as(seller, postJson(DEALS + "/stages", Map.of("status", "NEGOTIATION", "name", "Mine", "reason", "Mine")))
                .andExpect(status().isForbidden());
        as(manager, postJson(DEALS + "/stages", Map.of("status", "WON", "name", "Signed", "reason", "No")))
                .andExpect(status().isUnprocessableContent());
        as(manager, postJson(DEALS + "/stages", Map.of("status", "NEGOTIATION", "name", "legal " + unique, "reason", "Again")))
                .andExpect(status().isConflict());

        String id = deal(seller);
        assertThat(place(seller, DEALS, id).get("status")).isEqualTo("PROSPECTING");
        // Into Negotiation: the first of its steps, unless one is chosen.
        move(seller, DEALS, id, "NEGOTIATION", null).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.stageName").value(legal.get("name")));
        move(seller, DEALS, id, "NEGOTIATION", procurement.get("id")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.stageName").value(procurement.get("name")));
        // A step of another stage, or a status a deal reaches only otherwise, is refused.
        move(seller, DEALS, id, "DEMO", legal.get("id")).andExpect(status().isUnprocessableContent());
        move(seller, DEALS, id, "WON", null).andExpect(status().isUnprocessableContent());
        // Back to Demo, which has no steps of its own here, takes it out of any step.
        move(seller, DEALS, id, "DEMO", null).andExpect(status().isOk()).andExpect(jsonPath("$.data.stageId").isEmpty());
        move(seller, DEALS, id, "NEGOTIATION", procurement.get("id")).andExpect(status().isOk());

        // Another seller's deal does not show on their board, or move.
        Session other = operator("SALES_EXECUTIVE");
        as(other, get(DEALS + "/board?view=ALL")).andExpect(jsonPath("$.data.cards[?(@.id=='" + id + "')]").isEmpty());
        as(other, get(DEALS + "/records/" + id)).andExpect(status().isNotFound());
        String board = body(as(seller, get(DEALS + "/board")).andExpect(status().isOk()));
        assertThat(JsonPath.<List<String>>read(board, "$.data.cards[?(@.id=='" + id + "')].stageId"))
                .containsExactly((String) procurement.get("id"));

        // Switching a step off moves its deals to the next step; one in use is not removed.
        as(manager, delete(DEALS + "/stages/" + procurement.get("id") + "?version=" + procurement.get("version")
                + "&reason=Gone")).andExpect(status().isUnprocessableContent());
        putJson(manager, DEALS + "/stages/" + procurement.get("id"), Map.of("version", procurement.get("version"),
                "name", procurement.get("name"), "active", false, "reason", "Merged into legal")).andExpect(status().isOk());
        assertThat(place(seller, DEALS, id).get("stageName")).isEqualTo(legal.get("name"));
        assertThat(asDatabaseSuperuser().queryForList("SELECT action FROM control_center.audit_events WHERE entity_id = ? "
                + "ORDER BY occurred_at", String.class, procurement.get("id")))
                .containsExactly("PIPELINE_STAGE_CREATED", "PIPELINE_STAGE_CHANGED");

        // Lost, it leaves its step.
        Map<String, Object> deal = JsonPath.read(body(as(seller, get(CC + "/sales/opportunities/" + id))), "$.data");
        putJson(seller, CC + "/sales/opportunities/" + id, Map.of("version", deal.get("version"), "name", deal.get("name"),
                "value", deal.get("value"), "stage", "LOST", "lostReason", "Budget")).andExpect(status().isOk());
        assertThat(place(seller, DEALS, id).get("stageId")).isNull();
        assertThat(asDatabaseSuperuser().queryForObject(
                "SELECT count(*) FROM control_center.sales_activities WHERE opportunity_id = ?::uuid AND body LIKE 'Step: %'",
                Integer.class, id)).isGreaterThan(0);

        // Tidy: the steps are shared by every test.
        for (Map<String, Object> made : List.of(legal, procurement)) {
            Map<String, Object> now = JsonPath.<List<Map<String, Object>>>read(body(as(manager, get(DEALS + "/stages"))),
                    "$.data[?(@.id=='" + made.get("id") + "')]").getFirst();
            putJson(manager, DEALS + "/stages/" + made.get("id"), Map.of("version", now.get("version"),
                    "name", now.get("name"), "active", false, "reason", "Done")).andExpect(status().isOk());
        }
    }

    @Test
    void aStepAddedToAStageTakesTheDealsAlreadyThere() throws Exception {
        Session manager = operator("SALES_MANAGER");
        Session seller = operator("SALES_EXECUTIVE");
        String id = deal(seller);
        move(seller, DEALS, id, "PROPOSAL", null).andExpect(status().isOk()).andExpect(jsonPath("$.data.stageId").isEmpty());
        String unique = UUID.randomUUID().toString().substring(0, 8);
        Map<String, Object> drafting = stage(manager, DEALS, "PROPOSAL", "Drafting " + unique, null);
        assertThat(place(seller, DEALS, id).get("stageId")).isEqualTo(drafting.get("id"));
        Map<String, Object> first = stage(manager, DEALS, "PROPOSAL", "Scoping " + unique, 1);
        assertThat(JsonPath.<List<String>>read(body(as(seller, get(DEALS + "/stages"))),
                "$.data[?(@.status=='PROPOSAL' && @.active==true)].name")).containsSubsequence(
                (String) first.get("name"), (String) drafting.get("name"));
        for (Map<String, Object> made : List.of(drafting, first)) {
            Map<String, Object> now = JsonPath.<List<Map<String, Object>>>read(body(as(manager, get(DEALS + "/stages"))),
                    "$.data[?(@.id=='" + made.get("id") + "')]").getFirst();
            putJson(manager, DEALS + "/stages/" + made.get("id"), Map.of("version", now.get("version"),
                    "name", now.get("name"), "active", false, "reason", "Done")).andExpect(status().isOk());
        }
    }

    @Test
    void aCandidateMovesBetweenStepsWithinWhatRecruitmentAllows() throws Exception {
        Session hr = operator("HR_MANAGER");
        Session recruitingManager = operator("RECRUITING_MANAGER");
        Session recruiter = operator("RECRUITER");
        String department = asDatabaseSuperuser().queryForObject(
                "SELECT id::text FROM control_center.departments WHERE active ORDER BY code LIMIT 1", String.class);
        Map<String, Object> opening = JsonPath.read(body(as(recruitingManager, postJson(CC + "/recruitment/openings",
                Map.of("title", "Support engineer", "departmentId", department, "headcount", 1, "budgetMin", 600000,
                        "budgetMax", 1500000))).andExpect(status().isCreated())), "$.data");
        as(hr, postJson(CC + "/approvals/" + opening.get("requestId") + "/decision",
                Map.of("decision", "APPROVED", "note", "Agreed"))).andExpect(status().isOk());
        String id = JsonPath.read(body(as(recruiter, postJson(CC + "/recruitment/openings/" + opening.get("id")
                + "/candidates", Map.of("fullName", "Meera Rao", "email", "meera-" + UUID.randomUUID() + "@example.com",
                "source", "JOB_BOARD"))).andExpect(status().isCreated())), "$.data.candidate.id");

        String unique = UUID.randomUUID().toString().substring(0, 8);
        // Recruitment's steps are HR's settings, not Sales'.
        as(operator("SALES_MANAGER"), postJson(CANDIDATES + "/stages", Map.of("status", "SCREENING", "name", "x",
                "reason", "x"))).andExpect(status().isForbidden());
        Map<String, Object> call = stage(hr, CANDIDATES, "SCREENING", "Phone call " + unique, null);
        Map<String, Object> task = stage(hr, CANDIDATES, "SCREENING", "Take-home " + unique, null);

        move(recruiter, CANDIDATES, id, "SCREENING", task.get("id")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.stageName").value(task.get("name")));
        // An offer is reached only by making one.
        move(recruiter, CANDIDATES, id, "OFFER", null).andExpect(status().isUnprocessableContent());
        String board = body(as(recruiter, get(CANDIDATES + "/board?openingId=" + opening.get("id"))).andExpect(status().isOk()));
        assertThat(JsonPath.<List<String>>read(board, "$.data.cards[*].id")).containsExactly(id);
        assertThat(JsonPath.<List<String>>read(body(as(recruiter, get(CC + "/recruitment/candidates/" + id))),
                "$.data.activity[*].body")).anyMatch(line -> line.equals("Step: " + task.get("name")));

        for (Map<String, Object> made : List.of(call, task)) {
            Map<String, Object> now = JsonPath.<List<Map<String, Object>>>read(body(as(hr, get(CANDIDATES + "/stages"))),
                    "$.data[?(@.id=='" + made.get("id") + "')]").getFirst();
            putJson(hr, CANDIDATES + "/stages/" + made.get("id"), Map.of("version", now.get("version"),
                    "name", now.get("name"), "active", false, "reason", "Done")).andExpect(status().isOk());
        }
    }
}
