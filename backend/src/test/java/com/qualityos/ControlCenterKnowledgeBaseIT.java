package com.qualityos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.qualityos.controlcenter.service.KnowledgeBaseService;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;

/** Slice 3a-2: articles written by support, published by someone else, linked to tickets and read by customers. */
class ControlCenterKnowledgeBaseIT extends AbstractIntegrationTest {

    private static final String KB = "/api/v1/control-center/knowledge-base";
    private static final String HELP = "/api/v1/support/articles";
    private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Kolkata"));

    @Autowired
    private KnowledgeBaseService knowledgeBase;

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString();
    }

    private Session operator(String role) throws Exception {
        Session session = register();
        makeOperator(session, role);
        return session;
    }

    private ResultActions putJson(Session by, String path, Object request) throws Exception {
        return as(by, put(path).contentType("application/json").content(json.writeValueAsString(request)));
    }

    private Map<String, Object> article(Session reader, String id) throws Exception {
        return JsonPath.read(body(as(reader, get(KB + "/" + id)).andExpect(status().isOk())), "$.data.article");
    }

    private long version(Session reader, String id) throws Exception {
        return ((Number) article(reader, id).get("version")).longValue();
    }

    private String write(Session writer, String title, String audience, String category) throws Exception {
        return JsonPath.read(body(as(writer, postJson(KB, Map.of("title", title, "summary", "In short",
                "body", "Open Settings, then Security, then " + title + ".", "audience", audience, "category", category)))
                .andExpect(status().isCreated())), "$.data.article.id");
    }

    private void publish(Session writer, Session publisher, String id) throws Exception {
        as(writer, postJson(KB + "/" + id + "/submit", Map.of("version", version(writer, id)))).andExpect(status().isOk());
        as(publisher, postJson(KB + "/" + id + "/decision", Map.of("version", version(publisher, id),
                "decision", "PUBLISH"))).andExpect(status().isOk());
    }

    private int notices(Session to, String type, String link) {
        return asDatabaseSuperuser().queryForObject("""
                SELECT count(*) FROM control_center.notifications n JOIN control_center.employees e ON e.id = n.employee_id
                WHERE n.type = ? AND n.link = ? AND e.user_id = ?
                """, Integer.class, type, link, to.userId());
    }

    @Test
    void anArticleIsPublishedOnlyBySomeoneWhoDidNotWriteIt() throws Exception {
        Session writer = operator("SUPPORT_ENGINEER");
        Session senior = operator("SENIOR_SUPPORT_ENGINEER");
        Session customer = register();
        String title = "Reset a password " + UUID.randomUUID();
        String id = write(writer, title, "CUSTOMER", "ACCOUNT");
        String link = "/platform/knowledge-base/" + id;

        assertThat(article(writer, id)).containsEntry("status", "UNPUBLISHED").containsEntry("workingStatus", "DRAFT");
        as(customer, get(HELP + "?search=" + title)).andExpect(jsonPath("$.data.items").isEmpty());
        as(customer, get(KB + "/" + id)).andExpect(status().isForbidden());

        as(writer, postJson(KB + "/" + id + "/submit", Map.of("version", version(writer, id)))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.article.workingStatus").value("IN_REVIEW"));
        assertThat(notices(senior, "KB_REVIEW_REQUESTED", link)).isOne();
        assertThat(notices(writer, "KB_REVIEW_REQUESTED", link)).isZero();
        as(writer, postJson(KB + "/" + id + "/decision", Map.of("version", version(writer, id), "decision", "PUBLISH")))
                .andExpect(status().isForbidden());

        as(senior, postJson(KB + "/" + id + "/decision", Map.of("version", version(senior, id), "decision", "RETURN")))
                .andExpect(status().isUnprocessableContent());
        as(senior, postJson(KB + "/" + id + "/decision", Map.of("version", version(senior, id), "decision", "RETURN",
                "note", "Say where Settings is"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.article.workingStatus").value("DRAFT"))
                .andExpect(jsonPath("$.data.versions[0].decisionNote").value("Say where Settings is"));
        assertThat(notices(writer, "KB_DECIDED", link)).isOne();

        // A publisher who changes the draft has written it too, and may no longer publish it.
        putJson(senior, KB + "/" + id + "/draft", Map.of("version", version(senior, id), "title", title,
                "body", "Open Settings from your name at the top right, then Security.", "audience", "CUSTOMER",
                "category", "ACCOUNT")).andExpect(status().isOk());
        as(senior, postJson(KB + "/" + id + "/submit", Map.of("version", version(senior, id)))).andExpect(status().isOk());
        as(senior, postJson(KB + "/" + id + "/decision", Map.of("version", version(senior, id), "decision", "PUBLISH")))
                .andExpect(status().isForbidden());
        Session manager = operator("SUPPORT_MANAGER");
        as(manager, postJson(KB + "/" + id + "/decision", Map.of("version", version(manager, id), "decision", "PUBLISH")))
                .andExpect(status().isOk());

        Map<String, Object> published = article(writer, id);
        assertThat(published).containsEntry("status", "PUBLISHED").containsEntry("revision", 1)
                .containsEntry("ownerId", asDatabaseSuperuser().queryForObject(
                        "SELECT id::text FROM control_center.employees WHERE user_id = ?", String.class, writer.userId()))
                .containsEntry("reviewDueOn", TODAY.plusMonths(6).toString());
        assertThat(published.get("workingStatus")).isNull();
        as(customer, get(HELP + "?search=" + title)).andExpect(jsonPath("$.data.items[0].id").value(id));
        as(customer, get(HELP + "/" + id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.body", Matchers.containsString("top right")));

        // Changing it leaves customers reading the published version until the change is published.
        putJson(writer, KB + "/" + id + "/draft", Map.of("version", version(writer, id), "title", title,
                "body", "Choose Security in Settings.", "audience", "CUSTOMER", "category", "ACCOUNT"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.article.workingRevision").value(2));
        as(customer, get(HELP + "/" + id)).andExpect(jsonPath("$.data.body", Matchers.containsString("top right")));
        publish(writer, senior, id);
        as(customer, get(HELP + "/" + id)).andExpect(jsonPath("$.data.body").value("Choose Security in Settings."));
        as(writer, get(KB + "/" + id)).andExpect(jsonPath("$.data.versions[*].status",
                Matchers.contains("PUBLISHED", "SUPERSEDED")));

        // Internal articles never reach customers.
        String internal = write(writer, "Refund steps " + UUID.randomUUID(), "INTERNAL", "BILLING");
        publish(writer, senior, internal);
        as(customer, get(HELP + "/" + internal)).andExpect(status().isNotFound());
        as(writer, get(KB + "?view=PUBLISHED&audience=INTERNAL&size=100"))
                .andExpect(jsonPath("$.data.items[*].id", Matchers.hasItem(internal)));
    }

    @Test
    void ticketsAreOfferedArticlesOfTheirCategoryAndCountThoseThatHelped() throws Exception {
        Session writer = operator("SUPPORT_ENGINEER");
        Session senior = operator("SENIOR_SUPPORT_ENGINEER");
        Session auditor = operator("READ_ONLY_AUDITOR");
        Session customer = register();
        String id = write(writer, "Import a spreadsheet " + UUID.randomUUID(), "CUSTOMER", "DATA");
        String draft = write(writer, "Unfinished " + UUID.randomUUID(), "CUSTOMER", "DATA");
        publish(writer, senior, id);

        String ticket = JsonPath.read(body(as(customer, postJson("/api/v1/support/tickets",
                Map.of("subject", "Import fails", "message", "The upload stops halfway.")))
                .andExpect(status().isCreated())), "$.data.id");
        asDatabaseSuperuser().update("UPDATE control_center.ticket_details SET category = 'DATA' WHERE ticket_id = ?::uuid",
                ticket);

        String path = KB + "/tickets/" + ticket;
        List<Map<String, Object>> offered = JsonPath.read(body(as(writer, get(path)).andExpect(status().isOk())), "$.data");
        assertThat(offered).anySatisfy(row -> assertThat(row).containsEntry("id", id).containsEntry("linked", false));
        assertThat(offered).noneMatch(row -> draft.equals(row.get("id")));

        putJson(auditor, path + "/articles/" + id, Map.of("linked", true)).andExpect(status().isForbidden());
        putJson(writer, path + "/articles/" + draft, Map.of("linked", true)).andExpect(status().isUnprocessableContent());
        putJson(writer, path + "/articles/" + id, Map.of("linked", true)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value(id)).andExpect(jsonPath("$.data[0].linked").value(true));
        assertThat(article(writer, id)).containsEntry("tickets", 1);
        putJson(writer, path + "/articles/" + id, Map.of("linked", false)).andExpect(status().isOk());
        assertThat(article(writer, id)).containsEntry("tickets", 0);
    }

    @Test
    void ownersAreToldOnceWhenAnArticleIsDueAndRetiredOnesDisappear() throws Exception {
        Session writer = operator("SUPPORT_ENGINEER");
        Session colleague = operator("SUPPORT_ENGINEER");
        Session senior = operator("SENIOR_SUPPORT_ENGINEER");
        Session customer = register();
        String id = write(writer, "Change the plan " + UUID.randomUUID(), "CUSTOMER", "BILLING");
        String link = "/platform/knowledge-base/" + id;
        publish(writer, senior, id);

        asDatabaseSuperuser().update("UPDATE control_center.kb_articles SET review_due_on = ? WHERE id = ?::uuid",
                java.sql.Date.valueOf(TODAY.minusDays(1)), id);
        as(writer, get(KB + "?view=DUE&size=100")).andExpect(jsonPath("$.data.items[*].id", Matchers.hasItem(id)));
        knowledgeBase.reviewSweep();
        knowledgeBase.reviewSweep();
        assertThat(notices(writer, "KB_REVIEW_DUE", link)).isOne();

        as(colleague, postJson(KB + "/" + id + "/reviewed", Map.of("version", version(colleague, id))))
                .andExpect(status().isForbidden());
        as(writer, postJson(KB + "/" + id + "/reviewed", Map.of("version", version(writer, id))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.article.reviewDueOn").value(TODAY.plusMonths(6).toString()));

        Map<String, Object> care = new HashMap<>(Map.of("version", version(senior, id), "reviewMonths", 3));
        care.put("ownerId", null);
        putJson(colleague, KB + "/" + id + "/care", care).andExpect(status().isForbidden());
        putJson(senior, KB + "/" + id + "/care", care).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.article.reviewDueOn").value(TODAY.plusMonths(3).toString()))
                .andExpect(jsonPath("$.data.article.ownerId").isEmpty());

        as(senior, postJson(KB + "/" + id + "/retire", Map.of("version", version(senior, id), "note", "Plans changed")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.article.status").value("RETIRED"));
        as(customer, get(HELP + "/" + id)).andExpect(status().isNotFound());
        as(writer, get(KB + "?view=PUBLISHED&size=100"))
                .andExpect(jsonPath("$.data.items[*].id", Matchers.not(Matchers.hasItem(id))));

        // A draft never published goes entirely when it is thrown away.
        String draft = write(colleague, "Abandoned " + UUID.randomUUID(), "INTERNAL", "GENERAL");
        as(colleague, postJson(KB + "/" + draft + "/discard", Map.of("version", version(colleague, draft))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.gone").value(true));
        as(colleague, get(KB + "/" + draft)).andExpect(status().isNotFound());
    }
}
