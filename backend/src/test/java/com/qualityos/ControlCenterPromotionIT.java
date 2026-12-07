package com.qualityos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.web.servlet.ResultActions;

/** Slice 3b-2: promotion codes written by sales, made live by billing, and used once by an organisation. */
class ControlCenterPromotionIT extends AbstractIntegrationTest {

    private static final String PROMOTIONS = "/api/v1/control-center/promotions";
    private static final String TODAY = LocalDate.now(ZoneId.of("Asia/Kolkata")).toString();

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString();
    }

    private Session operator(String role) throws Exception {
        Session session = register();
        makeOperator(session, role);
        return session;
    }

    private String plan(String code) {
        return asDatabaseSuperuser().queryForObject("SELECT id::text FROM subscription_plans WHERE code = ?", String.class,
                code);
    }

    private static String code() {
        return "SPRING-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
    }

    private Map<String, Object> terms(String code, int percent, Integer maxUses, List<String> plans) {
        Map<String, Object> terms = new HashMap<>(Map.of("code", code, "description", "Spring offer", "percent", percent,
                "startsOn", TODAY));
        terms.put("maxUses", maxUses);
        terms.put("planIds", plans);
        return terms;
    }

    private long version(Session reader, String id) throws Exception {
        return ((Number) JsonPath.read(body(as(reader, get(PROMOTIONS + "/" + id))), "$.data.promotion.version")).longValue();
    }

    private String write(Session sales, Map<String, Object> terms) throws Exception {
        return JsonPath.read(body(as(sales, postJson(PROMOTIONS, terms)).andExpect(status().isCreated())),
                "$.data.promotion.id");
    }

    private String live(Session sales, Session billing, Map<String, Object> terms) throws Exception {
        String id = write(sales, terms);
        as(sales, postJson(PROMOTIONS + "/" + id + "/submit", Map.of("version", version(sales, id))))
                .andExpect(status().isOk());
        as(billing, postJson(PROMOTIONS + "/" + id + "/decision", Map.of("version", version(billing, id),
                "decision", "APPROVE"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.promotion.status").value("LIVE"));
        return id;
    }

    private ResultActions choose(Session customer, String plan, String code) throws Exception {
        Map<String, Object> request = new HashMap<>(Map.of("planId", plan, "cycle", "MONTHLY"));
        request.put("promotionCode", code);
        return as(customer, postJson("/api/v1/subscription/plan", request));
    }

    private int notices(Session to, String type, String link) {
        return asDatabaseSuperuser().queryForObject("""
                SELECT count(*) FROM control_center.notifications n JOIN control_center.employees e ON e.id = n.employee_id
                WHERE n.type = ? AND n.link = ? AND e.user_id = ?
                """, Integer.class, type, link, to.userId());
    }

    @Test
    void aCodeGoesLiveOnlyThroughSomeoneElseInBilling() throws Exception {
        Session sales = operator("SALES_MANAGER");
        Session senior = operator("SENIOR_SALES_EXECUTIVE");
        Session billing = operator("BILLING_ADMIN");
        Session customer = register();
        String code = code();

        as(senior, postJson(PROMOTIONS, terms(code, 20, null, null))).andExpect(status().isForbidden());
        as(sales, postJson(PROMOTIONS, terms(code, 60, null, null))).andExpect(status().isBadRequest());
        String id = write(sales, terms(code.toLowerCase(), 20, null, null));
        String link = "/platform/promotions/" + id;
        as(senior, get(PROMOTIONS + "/" + id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.promotion.code").value(code))
                .andExpect(jsonPath("$.data.promotion.status").value("DRAFT"));
        as(sales, postJson(PROMOTIONS, terms(code, 10, null, null))).andExpect(status().isConflict());
        as(customer, get("/api/v1/subscription/promotions/" + code)).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error.message").value("We do not know that code. Check it and try again."));

        as(sales, postJson(PROMOTIONS + "/" + id + "/submit", Map.of("version", version(sales, id))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.promotion.status").value("IN_REVIEW"));
        assertThat(notices(billing, "PROMOTION_REVIEW_REQUESTED", link)).isOne();
        as(sales, postJson(PROMOTIONS + "/" + id + "/decision", Map.of("version", version(sales, id),
                "decision", "APPROVE"))).andExpect(status().isForbidden());

        as(billing, postJson(PROMOTIONS + "/" + id + "/decision", Map.of("version", version(billing, id),
                "decision", "RETURN"))).andExpect(status().isUnprocessableContent());
        as(billing, postJson(PROMOTIONS + "/" + id + "/decision", Map.of("version", version(billing, id),
                "decision", "RETURN", "note", "Limit it to Starter"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.promotion.status").value("DRAFT"))
                .andExpect(jsonPath("$.data.promotion.decisionNote").value("Limit it to Starter"));
        assertThat(notices(sales, "PROMOTION_DECIDED", link)).isOne();

        Map<String, Object> changed = terms(code, 25, 100, List.of(plan("STARTER")));
        changed.put("version", version(sales, id));
        as(billing, put(PROMOTIONS + "/" + id).contentType("application/json").content(json.writeValueAsString(changed)))
                .andExpect(status().isForbidden());
        as(sales, put(PROMOTIONS + "/" + id).contentType("application/json").content(json.writeValueAsString(changed)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.promotion.percent").value(25))
                .andExpect(jsonPath("$.data.promotion.planNames", Matchers.contains("Starter")));
        as(sales, postJson(PROMOTIONS + "/" + id + "/submit", Map.of("version", version(sales, id))))
                .andExpect(status().isOk());
        as(billing, postJson(PROMOTIONS + "/" + id + "/decision", Map.of("version", version(billing, id),
                "decision", "APPROVE"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.promotion.status").value("LIVE"));

        changed.put("version", version(sales, id));
        as(sales, put(PROMOTIONS + "/" + id).contentType("application/json").content(json.writeValueAsString(changed)))
                .andExpect(status().isUnprocessableContent());
        as(customer, get("/api/v1/subscription/promotions/" + code.toLowerCase())).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.percent").value(25))
                .andExpect(jsonPath("$.data.planIds[0]").value(plan("STARTER")));

        // Whoever writes to the database: a code is never live by the hand of whoever wrote it.
        assertThatThrownBy(() -> asDatabaseSuperuser().update(
                "UPDATE control_center.promotions SET decided_by = created_by WHERE id = ?::uuid", id))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void anOrganisationUsesACodeOnceOnItsFirstInvoice() throws Exception {
        Session sales = operator("SALES_MANAGER");
        Session billing = operator("BILLING_ADMIN");
        Session customer = register();
        Session other = register();
        String code = code();
        String id = live(sales, billing, terms(code, 20, 1, List.of(plan("STARTER"))));

        choose(customer, plan("GROWTH"), code).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error.message").value("That code is not for this plan."));
        assertThat(asDatabaseSuperuser().queryForObject("SELECT count(*) FROM subscription_invoices WHERE tenant_id = ?",
                Integer.class, customer.tenantId())).isZero();

        String first = JsonPath.read(body(choose(customer, plan("STARTER"), code).andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.listPrice").value(2999.00))
                .andExpect(jsonPath("$.data.promotionCode").value(code))
                .andExpect(jsonPath("$.data.promotionDiscount").value(599.80))
                .andExpect(jsonPath("$.data.amount").value(2399.20))), "$.data.id");
        // Choosing again replaces the invoice and gives its use back first.
        String invoice = JsonPath.read(body(choose(customer, plan("STARTER"), code).andExpect(status().isCreated())),
                "$.data.id");
        assertThat(invoice).isNotEqualTo(first);
        as(sales, get(PROMOTIONS + "/" + id)).andExpect(jsonPath("$.data.promotion.uses").value(1))
                .andExpect(jsonPath("$.data.redemptions[*].invoiceStatus", Matchers.containsInAnyOrder("ISSUED", "VOID")));

        choose(other, plan("STARTER"), code).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error.message").value("That code has been used as many times as it allows."));

        asDatabaseSuperuser().update("UPDATE subscription_invoices SET status = 'PAID', paid_at = now() WHERE id = ?::uuid",
                invoice);
        as(billing, get(PROMOTIONS + "/" + id)).andExpect(jsonPath("$.data.promotion.paidUses").value(1))
                .andExpect(jsonPath("$.data.promotion.discountGiven").value(599.80))
                .andExpect(jsonPath("$.data.redemptions[0].invoiceStatus").value("PAID"));
        as(customer, get("/api/v1/subscription/promotions/" + code)).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error.message").value("Your organisation has already used that code."));

        // Without a code, the list price.
        choose(other, plan("STARTER"), null).andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.promotionCode").isEmpty())
                .andExpect(jsonPath("$.data.amount").value(2999.00));
    }

    @Test
    void aPausedOrEndedCodeCannotBeUsed() throws Exception {
        Session sales = operator("SALES_MANAGER");
        Session billing = operator("BILLING_ADMIN");
        Session customer = register();
        String code = code();
        String id = live(sales, billing, terms(code, 15, null, null));

        as(billing, postJson(PROMOTIONS + "/" + id + "/state", Map.of("version", version(billing, id), "action", "PAUSE")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.promotion.status").value("PAUSED"));
        choose(customer, plan("STARTER"), code).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error.message").value("That code cannot be used just now."));
        as(sales, postJson(PROMOTIONS + "/" + id + "/state", Map.of("version", version(sales, id), "action", "RESUME")))
                .andExpect(status().isOk());
        as(customer, get("/api/v1/subscription/promotions/" + code)).andExpect(status().isOk());

        as(sales, postJson(PROMOTIONS + "/" + id + "/state", Map.of("version", version(sales, id), "action", "END")))
                .andExpect(status().isUnprocessableContent());
        as(sales, postJson(PROMOTIONS + "/" + id + "/state", Map.of("version", version(sales, id), "action", "END",
                "note", "Spring is over"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.promotion.status").value("ENDED"))
                .andExpect(jsonPath("$.data.promotion.endedNote").value("Spring is over"));
        choose(customer, plan("STARTER"), code).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error.message").value("We do not know that code. Check it and try again."));

        String later = code();
        Map<String, Object> future = terms(later, 15, null, null);
        future.put("startsOn", LocalDate.now(ZoneId.of("Asia/Kolkata")).plusDays(3).toString());
        live(sales, billing, future);
        as(customer, get("/api/v1/subscription/promotions/" + later)).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error.message").value("That code cannot be used yet."));
    }
}
