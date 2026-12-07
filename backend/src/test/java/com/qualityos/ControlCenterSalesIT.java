package com.qualityos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

/** Slice 3b: leads, deals and proposals, and discounts that cannot reach a customer without their approvals. */
class ControlCenterSalesIT extends AbstractIntegrationTest {

    private static final String SALES = "/api/v1/control-center/sales";
    private static final String CC = "/api/v1/control-center";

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

    private Session operator(String role) throws Exception {
        Session session = register();
        makeOperator(session, role);
        return session;
    }

    private String employeeOf(Session session) {
        return asDatabaseSuperuser().queryForObject(
                "SELECT id::text FROM control_center.employees WHERE user_id = ?", String.class, session.userId());
    }

    private String lead(Session by, String company) throws Exception {
        return JsonPath.read(body(as(by, postJson(SALES + "/leads", Map.of("company", company, "source", "REFERRAL",
                "contactName", "Priya", "email", "priya@example.com"))).andExpect(status().isCreated())), "$.data.id");
    }

    private String deal(Session by) throws Exception {
        return JsonPath.read(body(as(by, postJson(SALES + "/opportunities", Map.of("name", "Rollout",
                "company", "Acme " + UUID.randomUUID(), "value", 120000))).andExpect(status().isCreated())), "$.data.id");
    }

    private Map<String, Object> propose(Session by, String deal, double discount) throws Exception {
        return JsonPath.read(body(as(by, postJson(SALES + "/opportunities/" + deal + "/proposals", Map.of("planCode", "GROWTH",
                "billingPeriod", "MONTHLY", "discountPercent", discount))).andExpect(status().isCreated())), "$.data");
    }

    private Map<String, Object> submit(Session by, Map<String, Object> proposal) throws Exception {
        return JsonPath.read(body(as(by, postJson(SALES + "/proposals/" + proposal.get("id") + "/submit",
                Map.of("version", proposal.get("version")))).andExpect(status().isOk())), "$.data");
    }

    private Map<String, Object> proposal(Session by, Object id) throws Exception {
        return JsonPath.read(body(as(by, get(SALES + "/proposals/" + id)).andExpect(status().isOk())), "$.data");
    }

    private String requestFor(Map<String, Object> proposal, String rule) {
        return JsonPath.<List<String>>read(proposal, "$.approvals[?(@.ruleName=='" + rule + "')].requestId").getFirst();
    }

    private ResultActions decide(Session by, String request, String decision) throws Exception {
        Map<String, Object> answer = new HashMap<>(Map.of("decision", decision));
        if ("REJECTED".equals(decision)) {
            answer.put("note", "Too deep");
        }
        return as(by, postJson(CC + "/approvals/" + request + "/decision", answer));
    }

    private List<Map<String, Object>> told(Session session, String type) throws Exception {
        return JsonPath.read(body(as(session, get(CC + "/notifications?size=100"))),
                "$.data.items[?(@.type=='" + type + "')]");
    }

    @Test
    void executivesWorkTheirOwnSeniorsReadEveryonesAndManagersGiveThemOut() throws Exception {
        Session mine = operator("SALES_EXECUTIVE");
        Session other = operator("SALES_EXECUTIVE");
        Session senior = operator("SENIOR_SALES_EXECUTIVE");
        Session manager = operator("SALES_MANAGER");
        Session recruiter = operator("RECRUITER");
        String id = lead(mine, "Acme Foods");
        String path = SALES + "/leads/" + id;
        Map<String, Object> change = new HashMap<>(Map.of("version", 0, "company", "Acme Foods Ltd", "source", "REFERRAL",
                "status", "CONTACTED"));

        as(other, get(path)).andExpect(status().isNotFound());
        as(other, get(SALES + "/leads?view=ALL&size=100")).andExpect(jsonPath("$.data.items[?(@.id=='" + id + "')]").isEmpty());
        as(senior, get(SALES + "/leads?view=ALL&size=100")).andExpect(jsonPath("$.data.items[?(@.id=='" + id + "')]").isNotEmpty());
        putJson(senior, path, change).andExpect(status().isForbidden());
        putJson(mine, path, change).andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("CONTACTED"));

        as(mine, postJson(SALES + "/leads", Map.of("company", "Beta", "source", "EVENT", "ownerId", employeeOf(other))))
                .andExpect(status().isForbidden());
        putJson(mine, path + "/owner", Map.of("ownerId", employeeOf(other))).andExpect(status().isForbidden());
        putJson(manager, path + "/owner", Map.of("ownerId", employeeOf(recruiter))).andExpect(status().isUnprocessableContent());
        putJson(manager, path + "/owner", Map.of("ownerId", employeeOf(other))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ownerId").value(employeeOf(other)));
        assertThat(told(other, "SALES_ASSIGNED")).singleElement()
                .satisfies(notice -> assertThat(notice.get("link")).isEqualTo("/platform/sales/leads/" + id));
        as(mine, get(path)).andExpect(status().isNotFound());

        as(recruiter, get(SALES + "/leads")).andExpect(status().isForbidden());
        as(register(), get(SALES + "/leads")).andExpect(status().isForbidden());
        Session auditor = operator("READ_ONLY_AUDITOR");
        as(auditor, get(path)).andExpect(status().isOk());
        as(auditor, postJson(SALES + "/leads", Map.of("company", "Gamma", "source", "EVENT"))).andExpect(status().isForbidden());
    }

    @Test
    void aLeadBecomesADealAndBringsItsHistory() throws Exception {
        Session mine = operator("SALES_EXECUTIVE");
        String id = lead(mine, "Kiran Textiles");
        as(mine, postJson(SALES + "/leads/" + id + "/activities", Map.of("kind", "CALL", "body", "Wants a demo")))
                .andExpect(status().isCreated());
        as(mine, postJson(SALES + "/leads/" + id + "/activities", Map.of("kind", "CALL", "body", "Later",
                "occurredAt", "2099-01-01T00:00:00Z"))).andExpect(status().isUnprocessableContent());
        String body = "{\"version\": 0, \"name\": \"Kiran rollout\", \"value\": 240000}";
        as(mine, postJson(SALES + "/leads/" + id + "/convert", Map.of("version", 5, "name", "x", "value", 1)))
                .andExpect(status().isConflict());
        String deal = JsonPath.read(body(as(mine, org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .post(SALES + "/leads/" + id + "/convert").contentType("application/json").content(body))
                .andExpect(status().isCreated())), "$.data.id");
        as(mine, get(SALES + "/leads/" + id)).andExpect(jsonPath("$.data.status").value("CONVERTED"))
                .andExpect(jsonPath("$.data.opportunityId").value(deal));
        as(mine, get(SALES + "/opportunities/" + deal + "/activities"))
                .andExpect(jsonPath("$.data[*].body", Matchers.hasItems("Wants a demo", "Converted to a deal")));
        as(mine, postJson(SALES + "/leads/" + id + "/convert", Map.of("version", 1, "name", "Again", "value", 1)))
                .andExpect(status().isUnprocessableContent());

        Map<String, Object> seen = JsonPath.read(body(as(mine, get(SALES + "/opportunities/" + deal))), "$.data");
        putJson(mine, SALES + "/opportunities/" + deal, Map.of("version", seen.get("version"), "name", "Kiran rollout",
                "value", 240000, "stage", "LOST")).andExpect(status().isUnprocessableContent());
        putJson(mine, SALES + "/opportunities/" + deal, Map.of("version", seen.get("version"), "name", "Kiran rollout",
                "value", 240000, "stage", "DEMO")).andExpect(status().isOk());
        as(mine, get(SALES + "/pipeline")).andExpect(jsonPath("$.data[?(@.stage=='DEMO')].deals").value(Matchers.contains(1)));
    }

    @Test
    void eachLimitADiscountPassesNeedsItsOwnApprovalFromSomeoneElse() throws Exception {
        Session mine = operator("SALES_EXECUTIVE");
        Session manager = operator("SALES_MANAGER");
        Session finance = operator("BILLING_ADMIN");
        String deal = deal(mine);

        // Within the sales limit: approved at once.
        Map<String, Object> small = submit(mine, propose(mine, deal, 5));
        assertThat(small).containsEntry("status", "APPROVED");
        assertThat(JsonPath.<List<Object>>read(small, "$.approvals")).isEmpty();

        // Above it: a Sales Manager.
        Map<String, Object> middle = submit(mine, propose(mine, deal, 20));
        assertThat(middle).containsEntry("status", "PENDING_APPROVAL");
        assertThat(JsonPath.<List<String>>read(middle, "$.approvals[*].ruleName")).containsExactly("Discount: sales");
        as(mine, postJson(SALES + "/proposals/" + middle.get("id") + "/status", Map.of("version", middle.get("version"),
                "status", "SENT"))).andExpect(status().isUnprocessableContent());
        decide(finance, requestFor(middle, "Discount: sales"), "APPROVED").andExpect(status().isNotFound());
        decide(manager, requestFor(middle, "Discount: sales"), "APPROVED").andExpect(status().isOk());
        assertThat(proposal(mine, middle.get("id"))).containsEntry("status", "APPROVED");
        assertThat(told(mine, "PROPOSAL_DECIDED")).anySatisfy(notice ->
                assertThat((String) notice.get("title")).endsWith(": the discount is approved"));

        // Above the finance limit: both.
        Map<String, Object> deep = submit(mine, propose(mine, deal, 30));
        assertThat(JsonPath.<List<String>>read(deep, "$.approvals[*].ruleName"))
                .containsExactlyInAnyOrder("Discount: sales", "Discount: finance");
        decide(manager, requestFor(deep, "Discount: sales"), "APPROVED").andExpect(status().isOk());
        assertThat(proposal(mine, deep.get("id"))).containsEntry("status", "PENDING_APPROVAL");
        decide(finance, requestFor(deep, "Discount: finance"), "APPROVED").andExpect(status().isOk());
        Map<String, Object> cleared = proposal(mine, deep.get("id"));
        assertThat(cleared).containsEntry("status", "APPROVED");

        Map<String, Object> sent = JsonPath.read(body(as(mine, postJson(SALES + "/proposals/" + deep.get("id") + "/status",
                Map.of("version", cleared.get("version"), "status", "SENT"))).andExpect(status().isOk())), "$.data");
        as(mine, postJson(SALES + "/proposals/" + deep.get("id") + "/status", Map.of("version", sent.get("version"),
                "status", "ACCEPTED"))).andExpect(status().isOk());
        // Growth at 5999 a month, 30% off, for a year.
        as(mine, get(SALES + "/opportunities/" + deal)).andExpect(jsonPath("$.data.stage").value("WON"))
                .andExpect(jsonPath("$.data.value").value(50391.6));

        // A manager's own deep discount still needs another manager.
        String own = deal(manager);
        Map<String, Object> theirs = submit(manager, propose(manager, own, 15));
        decide(manager, requestFor(theirs, "Discount: sales"), "APPROVED").andExpect(status().isForbidden());
    }

    @Test
    void oneRefusalSendsItBackAndTheRestAreWithdrawn() throws Exception {
        Session mine = operator("SALES_EXECUTIVE");
        Session manager = operator("SALES_MANAGER");
        String deal = deal(mine);
        Map<String, Object> deep = submit(mine, propose(mine, deal, 40));
        decide(manager, requestFor(deep, "Discount: sales"), "REJECTED").andExpect(status().isOk());
        Map<String, Object> refused = proposal(mine, deep.get("id"));
        assertThat(refused).containsEntry("status", "REJECTED");
        assertThat(JsonPath.<List<String>>read(refused, "$.approvals[?(@.ruleName=='Discount: finance')].status"))
                .containsExactly("WITHDRAWN");

        Map<String, Object> revised = JsonPath.read(body(putJson(mine, SALES + "/proposals/" + deep.get("id"),
                Map.of("version", refused.get("version"), "planCode", "GROWTH", "billingPeriod", "ANNUAL",
                        "discountPercent", 8)).andExpect(status().isOk())), "$.data");
        assertThat(revised).containsEntry("status", "DRAFT");
        assertThat(submit(mine, revised)).containsEntry("status", "APPROVED");
        putJson(mine, SALES + "/proposals/" + deep.get("id"), Map.of("version", (Integer) revised.get("version") + 1,
                "planCode", "GROWTH", "billingPeriod", "ANNUAL", "discountPercent", 50))
                .andExpect(status().isUnprocessableContent());
    }

    @Test
    void theDatabaseLetsNoUnapprovedDiscountThroughWhoeverTheCaller() throws Exception {
        Session mine = operator("SALES_EXECUTIVE");
        String deal = deal(mine);
        Map<String, Object> deep = submit(mine, propose(mine, deal, 35));
        Object id = deep.get("id");
        assertThatThrownBy(() -> asDatabaseSuperuser().update(
                "UPDATE control_center.proposals SET status = 'SENT' WHERE id = ?::uuid", id))
                .hasMessageContaining("lacks an approval its discount needs");
        assertThatThrownBy(() -> asDatabaseSuperuser().update(
                "UPDATE control_center.proposals SET discount_percent = 5 WHERE id = ?::uuid", id))
                .hasMessageContaining("its price cannot change");
        assertThatThrownBy(() -> asDatabaseSuperuser().update(
                "INSERT INTO control_center.proposals (opportunity_id, plan_code, plan_name, billing_period, list_price, "
                        + "discount_percent, status, created_by) VALUES (?::uuid, 'GROWTH', 'Growth', 'MONTHLY', 5999, 60, "
                        + "'ACCEPTED', ?::uuid)", deal, employeeOf(mine)))
                .hasMessageContaining("lacks an approval its discount needs");
        assertThatThrownBy(() -> asDatabaseSuperuser().update("DELETE FROM control_center.proposals WHERE id = ?::uuid", id))
                .hasMessageContaining("never removed");

        // Nor can a discount rule be asked for by hand, to be approved for something else.
        String rule = asDatabaseSuperuser().queryForObject(
                "SELECT id::text FROM control_center.approval_rules WHERE code = 'DISCOUNT_SALES'", String.class);
        as(mine, postJson(CC + "/approvals", Map.of("ruleId", rule, "title", "Please"))).andExpect(status().isUnprocessableContent());
    }

    @Test
    void onlyWhoeverManagesDecisionRulesMovesTheLimits() throws Exception {
        Session manager = operator("SALES_MANAGER");
        List<Map<String, Object>> limits = JsonPath.read(body(as(manager, get(SALES + "/discount-limits"))), "$.data");
        assertThat(limits).extracting(limit -> ((Number) limit.get("abovePercent")).doubleValue()).containsExactly(10.0, 25.0);
        Map<String, Object> sales = limits.getFirst();
        String path = SALES + "/discount-limits/" + sales.get("ruleId");
        putJson(manager, path, Map.of("version", sales.get("version"), "abovePercent", 50, "reason", "More room"))
                .andExpect(status().isForbidden());
        putJson(root, path, Map.of("version", sales.get("version"), "abovePercent", 12, "reason", "Season"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].abovePercent").value(12.0));
        putJson(root, path, Map.of("version", (Integer) sales.get("version") + 1, "abovePercent", 10, "reason", "Back"))
                .andExpect(status().isOk());
        assertThat(asDatabaseSuperuser().queryForObject("SELECT count(*) FROM control_center.audit_events "
                + "WHERE action = 'DISCOUNT_LIMIT_CHANGED' AND actor_id = ?", Long.class, root.userId())).isEqualTo(2);
    }

    @Test
    void stageWeightsGiveTheSalesDatasetAWeightedValueAndOnlySalesManagersMoveThem() throws Exception {
        Session manager = operator("SALES_MANAGER");
        Session senior = operator("SENIOR_SALES_EXECUTIVE");
        String path = SALES + "/stage-weights";
        List<Map<String, Object>> weights = JsonPath.read(body(as(senior, get(path)).andExpect(status().isOk())), "$.data");
        assertThat(weights).extracting(weight -> weight.get("stage"))
                .containsExactly("PROSPECTING", "DEMO", "PROPOSAL", "NEGOTIATION");
        assertThat(weights).extracting(weight -> ((Number) weight.get("weightPercent")).doubleValue())
                .containsExactly(10.0, 25.0, 50.0, 75.0);
        int version = (Integer) weights.getFirst().get("version");

        // A deal for a customer, at the first stage, counts a tenth of its value.
        String number = JsonPath.read(body(as(root, postJson(SALES + "/opportunities", Map.of("name", "Rollout",
                "company", "Acme " + UUID.randomUUID(), "value", 120000, "tenantId", root.tenantId())))
                .andExpect(status().isCreated())), "$.data.number");
        Map<String, Object> preview = Map.of("datasetCode", "SALES", "definition", Map.of(
                "columns", List.of("opportunity", "organisation", "stage", "value", "weightedValue"),
                "filters", List.of(Map.of("column", "opportunity", "op", "EQ", "value", number))));
        String organisation = asDatabaseSuperuser().queryForObject("SELECT name FROM tenants WHERE id = ?", String.class,
                root.tenantId());
        as(root, postJson(CC + "/analytics/preview", preview)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rows[0][1]").value(organisation))
                .andExpect(jsonPath("$.data.rows[0][4]").value(12000.0));

        putJson(senior, path + "/PROSPECTING", Map.of("version", version, "weightPercent", 20, "reason", "Better leads"))
                .andExpect(status().isForbidden());
        putJson(manager, path + "/PROSPECTING", Map.of("version", version, "weightPercent", 30, "reason", "Better leads"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error.message", Matchers.containsString("never weighted below")));
        putJson(manager, path + "/PROSPECTING", Map.of("version", version, "weightPercent", 20, "reason", " "))
                .andExpect(status().isBadRequest());
        putJson(manager, path + "/WON", Map.of("version", 0, "weightPercent", 90, "reason", "No"))
                .andExpect(status().isBadRequest());
        putJson(manager, path + "/PROSPECTING", Map.of("version", version, "weightPercent", 20, "reason", "Better leads"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].weightPercent").value(20.0));
        as(root, postJson(CC + "/analytics/preview", preview)).andExpect(jsonPath("$.data.rows[0][4]").value(24000.0));
        putJson(manager, path + "/PROSPECTING", Map.of("version", version, "weightPercent", 10, "reason", "Back"))
                .andExpect(status().isConflict());
        putJson(manager, path + "/PROSPECTING", Map.of("version", version + 1, "weightPercent", 10, "reason", "Back"))
                .andExpect(status().isOk());
        assertThat(asDatabaseSuperuser().queryForList("SELECT reason FROM control_center.audit_events "
                + "WHERE action = 'SALES_STAGE_WEIGHT_CHANGED' AND actor_id = ? ORDER BY occurred_at", String.class,
                manager.userId())).containsExactly("Better leads", "Back");
    }
}
