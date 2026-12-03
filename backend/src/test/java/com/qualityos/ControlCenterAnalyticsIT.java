package com.qualityos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Access rule 7: a dataset is opened to a role explicitly, by the team that owns the data, and a Data Scientist starts
 * with none. Reports read only what is open to their reader, and every export is logged and kept for seven days.
 */
class ControlCenterAnalyticsIT extends AbstractIntegrationTest {

    private static final String A = "/api/v1/control-center/analytics";

    private Session root;
    private Session lead;
    private Session finance;
    private Session support;
    private String analystRole;
    private UUID analystRoleId;

    @BeforeEach
    void setUp() throws Exception {
        root = operator("SUPER_ADMIN");
        lead = operator("SENIOR_DATA_SCIENTIST");
        finance = operator("BILLING_ADMIN");
        support = operator("SUPPORT_MANAGER");
        // A fresh analyst role each time, so that openings from other tests do not carry over.
        analystRole = "ANALYST" + UUID.randomUUID().toString().replace("-", "").substring(0, 10).toUpperCase();
        as(root, postJson("/api/v1/control-center/roles", Map.of("code", analystRole, "name", "Analyst " + analystRole,
                "permissions", List.of("PLATFORM_ANALYTICS_VIEW", "PLATFORM_ANALYTICS_EXPORT", "CC_TASK_CREATE"),
                "reason", "Analysts"))).andExpect(status().isCreated());
        analystRoleId = asDatabaseSuperuser().queryForObject("SELECT id FROM control_center.roles WHERE code = ?",
                UUID.class, analystRole);
    }

    private Session operator(String role) throws Exception {
        Session session = register();
        makeOperator(session, role);
        return session;
    }

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString();
    }

    private ResultActions ask(Session by, String dataset) throws Exception {
        return as(by, postJson(A + "/datasets/" + dataset + "/access",
                Map.of("roleId", analystRoleId, "reason", "Quarterly review")));
    }

    private ResultActions decide(Session by, String id, String decision, String note) throws Exception {
        long version = asDatabaseSuperuser().queryForObject("SELECT version FROM control_center.dataset_access WHERE id = ?::uuid",
                Long.class, id);
        return as(by, postJson(A + "/datasets/access/" + id + "/decision",
                note == null ? Map.of("version", version, "decision", decision)
                        : Map.of("version", version, "decision", decision, "note", note)));
    }

    private String open(String dataset, Session owner) throws Exception {
        String id = JsonPath.read(body(ask(lead, dataset).andExpect(status().isCreated())), "$.data.id");
        decide(owner, id, "OPEN", null).andExpect(status().isOk());
        return id;
    }

    private String organisation(Session session) {
        return asDatabaseSuperuser().queryForObject("SELECT name FROM tenants WHERE id = ?", String.class,
                session.tenantId());
    }

    private Map<String, Object> monthly(String organisation) {
        return Map.of("columns", List.of("month", "organisation", "plan", "invoiced"),
                "filters", List.of(Map.of("column", "organisation", "op", "EQ", "value", organisation)));
    }

    @Test
    void aDatasetOpensToARoleOnlyWhenTheTeamThatOwnsItAgrees() throws Exception {
        Session analyst = operator(analystRole);
        Map<String, Object> preview = Map.of("datasetCode", "CUSTOMERS", "definition", monthly(organisation(root)));

        // A new analyst reads nothing.
        as(analyst, get(A + "/datasets")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.code=='CUSTOMERS')].readable", Matchers.contains(false)));
        as(analyst, postJson(A + "/preview", preview)).andExpect(status().isForbidden());
        // Nor can they ask for it themselves.
        ask(analyst, "CUSTOMERS").andExpect(status().isForbidden());

        String id = JsonPath.read(body(ask(lead, "CUSTOMERS").andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("REQUESTED"))), "$.data.id");
        ask(lead, "CUSTOMERS").andExpect(status().isConflict());
        assertThat(asDatabaseSuperuser().queryForObject("""
                SELECT count(*) FROM control_center.notifications n JOIN control_center.employees e ON e.id = n.employee_id
                WHERE e.user_id = ? AND n.type = 'DATASET_ACCESS_REQUESTED'
                """, Integer.class, finance.userId())).isPositive();

        // Support owns support data, not revenue: only billing decides this one.
        decide(support, id, "OPEN", null).andExpect(status().isForbidden());
        decide(finance, id, "REFUSE", null).andExpect(status().isUnprocessableContent());
        decide(finance, id, "OPEN", "For the board pack").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("OPEN"));
        decide(finance, id, "OPEN", null).andExpect(status().isConflict());

        as(analyst, postJson(A + "/preview", preview)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.grouped").value(false))
                .andExpect(jsonPath("$.data.columns[*].name", Matchers.contains("month", "organisation", "plan", "invoiced")))
                .andExpect(jsonPath("$.data.rows[0][1]").value(organisation(root)));
        // Opening revenue opens nothing else.
        as(analyst, postJson(A + "/preview", Map.of("datasetCode", "SALES", "definition", Map.of())))
                .andExpect(status().isForbidden());

        long version = asDatabaseSuperuser().queryForObject(
                "SELECT version FROM control_center.dataset_access WHERE id = ?::uuid", Long.class, id);
        as(analyst, postJson(A + "/datasets/access/" + id + "/close", Map.of("version", version, "reason", "Done")))
                .andExpect(status().isForbidden());
        as(lead, postJson(A + "/datasets/access/" + id + "/close", Map.of("version", version, "reason", "Board pack sent")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("CLOSED"));
        as(analyst, postJson(A + "/preview", preview)).andExpect(status().isForbidden());
        assertThat(asDatabaseSuperuser().queryForList(
                "SELECT action FROM control_center.audit_events WHERE entity_id = ? ORDER BY occurred_at", String.class, id))
                .containsExactly("DATASET_ACCESS_REQUESTED", "DATASET_OPENED", "DATASET_CLOSED");
    }

    @Test
    void nobodyOpensWhatTheyAskedForThemselves() throws Exception {
        // A Super Admin holds every permission, including the one that owns revenue, but asked for this one.
        String id = JsonPath.read(body(ask(root, "CUSTOMERS").andExpect(status().isCreated())), "$.data.id");
        decide(root, id, "OPEN", null).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error.message", Matchers.containsString("someone else")));
        decide(finance, id, "REFUSE", "Use the dashboard instead").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("REFUSED"));
        // Refused, it can be asked for again.
        ask(lead, "CUSTOMERS").andExpect(status().isCreated());
        as(lead, postJson(A + "/datasets/SUPPORT/access", Map.of("roleId", asDatabaseSuperuser().queryForObject(
                "SELECT id FROM control_center.roles WHERE code = 'SUPER_ADMIN'", UUID.class), "reason", "All")))
                .andExpect(status().isUnprocessableContent());
    }

    @Test
    void reportsReadOnlyWhatIsOpenAndExportsAreLoggedAndKeptForSevenDays() throws Exception {
        Session analyst = operator(analystRole);
        Session colleague = operator(analystRole);
        open("CUSTOMERS", finance);
        String name = organisation(root);

        as(analyst, postJson(A + "/reports", Map.of("name", "Bad", "datasetCode", "CUSTOMERS",
                "definition", Map.of("columns", List.of("email"))))).andExpect(status().isUnprocessableContent());
        as(analyst, postJson(A + "/reports", Map.of("name", "Sales", "datasetCode", "SALES", "definition", Map.of())))
                .andExpect(status().isForbidden());
        String created = body(as(analyst, postJson(A + "/reports", Map.of("name", "Invoiced by month",
                "datasetCode", "CUSTOMERS", "definition", Map.of(
                        "filters", List.of(Map.of("column", "organisation", "op", "EQ", "value", name)),
                        "groupBy", "month", "measure", Map.of("fn", "SUM", "column", "invoiced"), "chart", "LINE"))))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.data.mine").value(true)));
        String report = JsonPath.read(created, "$.data.id");

        as(analyst, get(A + "/reports/" + report + "/result")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.grouped").value(true)).andExpect(jsonPath("$.data.chart").value("LINE"))
                .andExpect(jsonPath("$.data.columns[1].label").value("Total invoiced"))
                .andExpect(jsonPath("$.data.rows.length()").value(Matchers.greaterThanOrEqualTo(1)));

        // Private until shared, and only its maker changes it.
        as(colleague, get(A + "/reports/" + report)).andExpect(status().isNotFound());
        as(analyst, put(A + "/reports/" + report).contentType("application/json").content(json.writeValueAsString(Map.of(
                "version", 0, "name", "Invoiced by month", "shared", true, "definition",
                JsonPath.read(created, "$.data.definition"))))).andExpect(status().isOk());
        as(colleague, get(A + "/reports/" + report)).andExpect(status().isOk()).andExpect(jsonPath("$.data.mine").value(false));
        as(colleague, put(A + "/reports/" + report).contentType("application/json").content(json.writeValueAsString(Map.of(
                "version", 1, "name", "Mine now", "definition", Map.of())))).andExpect(status().isForbidden());

        // Exporting needs the permission and a reason, and is logged with its rows.
        Session reader = operator("DATA_SCIENTIST");
        as(reader, postJson(A + "/reports/" + report + "/exports", Map.of("reason", "Board")))
                .andExpect(status().isForbidden());
        as(analyst, postJson(A + "/reports/" + report + "/exports", Map.of("reason", " ")))
                .andExpect(status().isBadRequest());
        String export = JsonPath.read(body(as(analyst, postJson(A + "/reports/" + report + "/exports",
                Map.of("reason", "Board pack"))).andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.available").value(true))
                .andExpect(jsonPath("$.data.reportName").value("Invoiced by month"))), "$.data.id");
        as(analyst, get(A + "/exports/" + export + "/file")).andExpect(status().isOk())
                .andExpect(content().string(Matchers.startsWith("\"Month\",\"Total invoiced\"\n")));
        as(colleague, get(A + "/exports/" + export + "/file")).andExpect(status().isNotFound());
        as(root, get(A + "/exports")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.id=='" + export + "')].mine", Matchers.contains(false)));
        assertThat(asDatabaseSuperuser().queryForObject("""
                SELECT new_state ->> 'rows' FROM control_center.audit_events WHERE action = 'ANALYTICS_EXPORTED' AND entity_id = ?
                """, String.class, export)).isNotNull();

        // After seven days the file goes; the record stays.
        asDatabaseSuperuser().update("UPDATE control_center.analytics_exports SET expires_at = now() - interval '1 second' "
                + "WHERE id = ?::uuid", export);
        asDatabaseSuperuser().queryForObject("SELECT control_center.analytics_export_erase_due()", Integer.class);
        as(analyst, get(A + "/exports/" + export + "/file")).andExpect(status().isNotFound());
        as(analyst, get(A + "/exports")).andExpect(jsonPath("$.data[?(@.id=='" + export + "')].available",
                Matchers.contains(false)));
        assertThat(asDatabaseSuperuser().queryForObject(
                "SELECT content IS NULL AND erased_at IS NOT NULL FROM control_center.analytics_exports WHERE id = ?::uuid",
                Boolean.class, export)).isTrue();

        as(colleague, delete(A + "/reports/" + report).param("version", "1")).andExpect(status().isForbidden());
        as(analyst, delete(A + "/reports/" + report).param("version", "1")).andExpect(status().isNoContent());
        as(analyst, get(A + "/reports/" + report)).andExpect(status().isNotFound());
    }

    @Test
    void noDatasetCarriesAPersonsDetails() {
        assertThat(asDatabaseSuperuser().queryForList("SELECT name FROM control_center.dataset_columns", String.class))
                .isNotEmpty()
                .noneMatch(column -> column.toLowerCase().matches(".*(email|phone|contact|owner|person|user_?id|address).*"));
        // Each dataset answers for its columns and no more.
        for (String dataset : List.of("CUSTOMERS", "USAGE", "SUPPORT", "SALES")) {
            List<String> declared = asDatabaseSuperuser().queryForList(
                    "SELECT name FROM control_center.dataset_columns WHERE dataset_code = ? ORDER BY name", String.class,
                    dataset);
            String fn = "control_center.ds_" + dataset.toLowerCase();
            List<String> keys = asDatabaseSuperuser().queryForList("SELECT DISTINCT k FROM " + fn
                    + "(current_date - 365, current_date) r, jsonb_object_keys(r) k ORDER BY k", String.class);
            if (!keys.isEmpty()) {
                assertThat(keys).as(dataset).isEqualTo(declared);
            }
        }
    }
}
