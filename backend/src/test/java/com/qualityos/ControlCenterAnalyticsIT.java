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
import org.springframework.beans.factory.annotation.Autowired;
import com.qualityos.controlcenter.service.DatasetService;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Access rule 7: a dataset is opened to a role explicitly, by the team that owns the data, and a Data Scientist starts
 * with none. Reports read only what is open to their reader, and every export is logged and kept for seven days.
 */
class ControlCenterAnalyticsIT extends AbstractIntegrationTest {

    private static final String A = "/api/v1/control-center/analytics";

    @Autowired
    private DatasetService analytics;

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
        for (String dataset : List.of("CUSTOMERS", "USAGE", "SUPPORT", "SALES", "PERFORMANCE")) {
            List<String> declared = asDatabaseSuperuser().queryForList(
                    "SELECT name FROM control_center.dataset_columns WHERE dataset_code = ? ORDER BY name", String.class,
                    dataset);
            String fn = "control_center.ds_" + dataset.toLowerCase();
            // Besides its columns, each row carries its organisation's hidden key, which no report shows.
            List<String> keys = asDatabaseSuperuser().queryForList("SELECT DISTINCT k FROM " + fn
                    + "(current_date - 365, current_date) r, jsonb_object_keys(r) k WHERE k <> '_org' ORDER BY k",
                    String.class);
            if (!keys.isEmpty()) {
                assertThat(keys).as(dataset).isEqualTo(declared);
            }
        }
    }

    private Map<String, Object> countByMonth(String organisation, Integer forecast) {
        Map<String, Object> definition = new java.util.HashMap<>(Map.of(
                "filters", List.of(Map.of("column", "organisation", "op", "EQ", "value", organisation)),
                "groupBy", "month", "measure", Map.of("fn", "COUNT"), "chart", "LINE"));
        if (forecast != null) {
            definition.put("forecastMonths", forecast);
        }
        return definition;
    }

    @Test
    void aForecastCarriesOnTheLineOfCompleteMonthsAndSaysWhenThereAreTooFew() throws Exception {
        Session analyst = operator(analystRole);
        open("CUSTOMERS", finance);
        String name = organisation(root);

        // A forecast follows the dataset's months, drawn as a line.
        as(analyst, postJson(A + "/preview", Map.of("datasetCode", "CUSTOMERS", "definition", Map.of(
                "groupBy", "plan", "measure", Map.of("fn", "COUNT"), "chart", "BAR", "forecastMonths", 3))))
                .andExpect(status().isUnprocessableContent());
        as(analyst, postJson(A + "/preview", Map.of("datasetCode", "CUSTOMERS", "definition", Map.of(
                "groupBy", "month", "measure", Map.of("fn", "COUNT"), "chart", "LINE", "forecastMonths", 13))))
                .andExpect(status().isBadRequest());

        // An organisation that joined this month has no complete month yet. A count is 0 in a month without rows; an
        // average is unknown there.
        as(analyst, postJson(A + "/preview", Map.of("datasetCode", "CUSTOMERS", "definition", Map.of(
                "filters", List.of(Map.of("column", "organisation", "op", "EQ", "value", name)), "groupBy", "month",
                "measure", Map.of("fn", "AVG", "column", "invoiced"), "chart", "LINE", "forecastMonths", 3))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.forecast.points").isEmpty())
                .andExpect(jsonPath("$.data.forecast.note", Matchers.startsWith("Not enough history to forecast: 0 of 6")));

        // A year old, it is in each month's rows once: the line is flat, and the back-test was exact.
        asDatabaseSuperuser().update("UPDATE tenants SET created_at = now() - interval '13 months' WHERE id = ?",
                root.tenantId());
        java.time.YearMonth now = java.time.YearMonth.now(java.time.ZoneId.of("Asia/Kolkata"));
        String report = JsonPath.read(body(as(analyst, postJson(A + "/reports", Map.of("name", "Organisation months",
                "datasetCode", "CUSTOMERS", "definition", countByMonth(name, 3)))).andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.definition.forecastMonths").value(3))), "$.data.id");
        as(analyst, get(A + "/reports/" + report + "/result")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.forecast.method").value("LINEAR_TREND"))
                .andExpect(jsonPath("$.data.forecast.basedOn").value(11))
                .andExpect(jsonPath("$.data.forecast.lastMonth").value(now.minusMonths(1).toString()))
                .andExpect(jsonPath("$.data.forecast.partialMonth").value(now.toString()))
                .andExpect(jsonPath("$.data.forecast.points[*].month", Matchers.contains(now.toString(),
                        now.plusMonths(1).toString(), now.plusMonths(2).toString())))
                .andExpect(jsonPath("$.data.forecast.points[0].value").value(1.0))
                .andExpect(jsonPath("$.data.forecast.points[0].low").value(1.0))
                .andExpect(jsonPath("$.data.forecast.backtestError").value(0.0));

        // An export leaves the forecast out unless asked, and then marks it.
        String plain = JsonPath.read(body(as(analyst, postJson(A + "/reports/" + report + "/exports",
                Map.of("reason", "Plan"))).andExpect(status().isCreated())), "$.data.id");
        as(analyst, get(A + "/exports/" + plain + "/file"))
                .andExpect(content().string(Matchers.startsWith("\"Month\",\"Rows\"\n")));
        String marked = JsonPath.read(body(as(analyst, postJson(A + "/reports/" + report + "/exports",
                Map.of("reason", "Plan", "includeForecast", true))).andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.rows").value(15))), "$.data.id");
        as(analyst, get(A + "/exports/" + marked + "/file"))
                .andExpect(content().string(Matchers.startsWith("\"Month\",\"Rows\",\"Kind\",\"Low (80%)\",\"High (80%)\"\n")))
                .andExpect(content().string(Matchers.containsString("\"" + now.plusMonths(2) + "\",1.00,\"Forecast\",1.00,1.00")));
    }

    @Test
    void aSegmentNarrowsAReportAndNeverShowsItsMembersToSomeoneItsDatasetIsClosedTo() throws Exception {
        Session analyst = operator(analystRole);
        open("CUSTOMERS", finance);
        String name = organisation(root);
        Map<String, Object> mine = Map.of("column", "organisation", "op", "EQ", "value", name);

        // Made over a dataset open to them, from its columns only.
        as(analyst, postJson(A + "/segments", Map.of("name", "Support", "datasetCode", "SUPPORT",
                "conditions", List.of(Map.of("column", "status", "op", "NOT_EMPTY"))))).andExpect(status().isForbidden());
        as(analyst, postJson(A + "/segments", Map.of("name", "None", "datasetCode", "CUSTOMERS", "conditions", List.of())))
                .andExpect(status().isBadRequest());
        as(analyst, postJson(A + "/segments", Map.of("name", "Nested", "datasetCode", "CUSTOMERS", "conditions",
                List.of(Map.of("column", "organisation", "op", "IN_SEGMENT", "value", UUID.randomUUID().toString())))))
                .andExpect(status().isUnprocessableContent());
        as(analyst, postJson(A + "/segments", Map.of("name", "Hidden", "datasetCode", "CUSTOMERS",
                "conditions", List.of(Map.of("column", "_org", "op", "NOT_EMPTY"))))).andExpect(status().isUnprocessableContent());
        String segment = JsonPath.read(body(as(analyst, postJson(A + "/segments", Map.of("name", "Ours",
                "datasetCode", "CUSTOMERS", "conditions", List.of(mine)))).andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.number", Matchers.startsWith("SG-")))), "$.data.id");
        String members = body(as(analyst, get(A + "/segments/" + segment + "/result")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sizes.length()").value(12))
                .andExpect(jsonPath("$.data.members[*].organisation", Matchers.contains(name))));
        assertThat(members).doesNotContain("_org").doesNotContain(root.tenantId().toString());

        // In a report, rows are kept by month and organisation.
        Map<String, Object> in = Map.of("column", "organisation", "op", "IN_SEGMENT", "value", segment);
        Map<String, Object> out = Map.of("column", "organisation", "op", "NOT_IN_SEGMENT", "value", segment);
        String rows = body(as(analyst, postJson(A + "/preview", Map.of("datasetCode", "CUSTOMERS",
                "definition", Map.of("filters", List.of(in))))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rows.length()").value(1))
                .andExpect(jsonPath("$.data.columns[*].name", Matchers.not(Matchers.hasItem("_org")))));
        assertThat(rows).doesNotContain("_org").doesNotContain(root.tenantId().toString());
        as(analyst, postJson(A + "/preview", Map.of("datasetCode", "CUSTOMERS", "definition", Map.of(
                "columns", List.of("organisation"), "filters", List.of(out)))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rows[*][0]", Matchers.not(Matchers.hasItem(name))));

        // A shared report cannot use a private segment, nor a segment stop being shared under one.
        as(analyst, postJson(A + "/reports", Map.of("name", "Ours", "datasetCode", "CUSTOMERS", "shared", true,
                "definition", Map.of("filters", List.of(in))))).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error.message", Matchers.containsString("private segment")));
        as(analyst, put(A + "/segments/" + segment).contentType("application/json").content(json.writeValueAsString(
                Map.of("version", 0, "name", "Ours", "conditions", List.of(mine), "shared", true)))).andExpect(status().isOk());
        as(analyst, postJson(A + "/reports", Map.of("name", "Ours", "datasetCode", "CUSTOMERS", "shared", true,
                "definition", Map.of("filters", List.of(in))))).andExpect(status().isCreated());
        as(analyst, put(A + "/segments/" + segment).contentType("application/json").content(json.writeValueAsString(
                Map.of("version", 1, "name", "Ours", "conditions", List.of(mine), "shared", false))))
                .andExpect(status().isUnprocessableContent());

        // Super Admin reads support; a segment of it, shared, used by a shared report over revenue.
        String support = JsonPath.read(body(as(root, postJson(A + "/segments", Map.of("name", "Raised tickets",
                "datasetCode", "SUPPORT", "shared", true, "conditions", List.of(Map.of("column", "status", "op",
                        "NOT_EMPTY"))))).andExpect(status().isCreated())), "$.data.id");
        String report = JsonPath.read(body(as(root, postJson(A + "/reports", Map.of("name", "Revenue of raisers",
                "datasetCode", "CUSTOMERS", "shared", true, "definition", Map.of("filters", List.of(
                        Map.of("column", "organisation", "op", "IN_SEGMENT", "value", support))))))
                .andExpect(status().isCreated())), "$.data.id");
        // The analyst sees the report, since revenue is open to them, but never who raised tickets.
        as(analyst, get(A + "/segments")).andExpect(jsonPath("$.data[?(@.id=='" + support + "')]").isEmpty());
        as(analyst, get(A + "/segments/" + support)).andExpect(status().isNotFound());
        as(analyst, get(A + "/reports/" + report)).andExpect(status().isOk());
        String refused = body(as(analyst, get(A + "/reports/" + report + "/result")).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.message", Matchers.containsString("segment that is not open to you"))));
        assertThat(refused).doesNotContain("Raised tickets");
        as(analyst, postJson(A + "/reports/" + report + "/exports", Map.of("reason", "Board")))
                .andExpect(status().isForbidden());
        as(analyst, postJson(A + "/preview", Map.of("datasetCode", "CUSTOMERS", "definition", Map.of("filters",
                List.of(Map.of("column", "organisation", "op", "IN_SEGMENT", "value", support))))))
                .andExpect(status().isForbidden());

        // Only its maker changes or deletes it, and every step is audited.
        Session colleague = operator(analystRole);
        as(colleague, delete(A + "/segments/" + segment).param("version", "1")).andExpect(status().isForbidden());
        as(analyst, delete(A + "/segments/" + segment).param("version", "1")).andExpect(status().isNoContent());
        as(analyst, get(A + "/segments/" + segment)).andExpect(status().isNotFound());
        assertThat(asDatabaseSuperuser().queryForList(
                "SELECT action FROM control_center.audit_events WHERE entity_id = ? ORDER BY occurred_at", String.class,
                segment)).containsExactly("SEGMENT_CREATED", "SEGMENT_CHANGED", "SEGMENT_DELETED");
    }

    @Test
    void aPlanIsShownAsItStoodAtEachMonthsEnd() throws Exception {
        Session analyst = operator(analystRole);
        open("CUSTOMERS", finance);
        String name = organisation(root);
        java.time.YearMonth now = java.time.YearMonth.now(java.time.ZoneId.of("Asia/Kolkata"));
        asDatabaseSuperuser().update("UPDATE tenants SET created_at = now() - interval '4 months' WHERE id = ?",
                root.tenantId());
        UUID first = asDatabaseSuperuser().queryForObject("SELECT plan_id FROM subscriptions WHERE tenant_id = ?",
                UUID.class, root.tenantId());
        Map<String, Object> other = asDatabaseSuperuser().queryForMap(
                "SELECT id, name FROM subscription_plans WHERE id <> ? ORDER BY name LIMIT 1", first);
        String firstName = asDatabaseSuperuser().queryForObject("SELECT name FROM subscription_plans WHERE id = ?",
                String.class, first);
        // Before the history began, an invoice paid two months ago put it on the other plan, yearly.
        java.time.LocalDate paidOn = now.minusMonths(2).atDay(5);
        asDatabaseSuperuser().update("""
                INSERT INTO subscription_invoices (id, tenant_id, subscription_id, invoice_number, plan_id, plan_name,
                    billing_cycle, amount, tax_percent, tax_amount, total, status, buyer_name, issued_on, due_on,
                    paid_at, period_starts_at, period_ends_at)
                SELECT gen_random_uuid(), s.tenant_id, s.id, gen_random_uuid()::text, ?, 'Test', 'ANNUAL', 100, 18, 18,
                    118, 'PAID', 'Buyer', ?, ?, ?::date + time '10:00', ?::date + time '10:00', ?::date + interval '1 year'
                FROM subscriptions s WHERE s.tenant_id = ?
                """, other.get("id"), paidOn, paidOn, paidOn, paidOn, paidOn, root.tenantId());
        Map<String, Object> preview = Map.of("datasetCode", "CUSTOMERS", "from", now.minusMonths(3).atDay(1).toString(),
                "definition", Map.of("columns", List.of("month", "plan", "billingCycle", "subscriptionStatus", "planAsOf"),
                        "filters", List.of(Map.of("column", "organisation", "op", "EQ", "value", name))));

        as(analyst, postJson(A + "/preview", preview)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rows.length()").value(4))
                .andExpect(jsonPath("$.data.rows[0]").value(Matchers.contains(now.minusMonths(3).toString(), firstName,
                        null, "TRIALING", "Current")))
                .andExpect(jsonPath("$.data.rows[1]").value(Matchers.contains(now.minusMonths(2).toString(),
                        other.get("name"), "ANNUAL", "ACTIVE", "From invoices")))
                .andExpect(jsonPath("$.data.rows[2][4]").value("From invoices"))
                .andExpect(jsonPath("$.data.rows[3]").value(Matchers.contains(now.toString(), firstName, null,
                        "TRIALING", "Recorded")));

        // A change is recorded whoever makes it, and moves only the month it falls in.
        asDatabaseSuperuser().update("UPDATE subscriptions SET plan_id = ?, status = 'ACTIVE', billing_cycle = 'MONTHLY' "
                + "WHERE tenant_id = ?", other.get("id"), root.tenantId());
        as(analyst, postJson(A + "/preview", preview)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.rows[3]").value(Matchers.contains(now.toString(), other.get("name"),
                        "MONTHLY", "ACTIVE", "Recorded")))
                .andExpect(jsonPath("$.data.rows[0][3]").value("TRIALING"));
        assertThat(asDatabaseSuperuser().queryForList("""
                SELECT status FROM control_center.subscription_history WHERE organisation_id = ? ORDER BY valid_from
                """, String.class, root.tenantId())).containsExactly("TRIALING", "ACTIVE");
    }

    @Test
    void aReportSplitsEachGroupByASecondColumn() throws Exception {
        Session analyst = operator(analystRole);
        open("CUSTOMERS", finance);
        as(analyst, postJson(A + "/preview", Map.of("datasetCode", "CUSTOMERS", "definition", Map.of(
                "groupBy", "month", "splitBy", "plan", "measure", Map.of("fn", "COUNT"), "chart", "LINE"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.columns[*].name", Matchers.contains("month", "plan", "value")))
                .andExpect(jsonPath("$.data.series.length()").value(Matchers.lessThanOrEqualTo(8)))
                .andExpect(jsonPath("$.data.chartRows[0].length()").value(3));
        as(analyst, postJson(A + "/preview", Map.of("datasetCode", "CUSTOMERS", "definition", Map.of(
                "groupBy", "month", "splitBy", "plan", "measure", Map.of("fn", "COUNT"), "chart", "LINE",
                "forecastMonths", 3)))).andExpect(status().isUnprocessableContent());
    }

    private ResultActions subscribe(Session by, String report, Map<String, Object> request) throws Exception {
        return as(by, put(A + "/reports/" + report + "/schedule").contentType("application/json")
                .content(json.writeValueAsString(request)));
    }

    private int notifications(Session to, String type) {
        return asDatabaseSuperuser().queryForObject("""
                SELECT count(*) FROM control_center.notifications n JOIN control_center.employees e ON e.id = n.employee_id
                WHERE e.user_id = ? AND n.type = ?
                """, Integer.class, to.userId(), type);
    }

    private void due(String schedule) {
        asDatabaseSuperuser().update("UPDATE control_center.report_schedules SET next_run_at = now() - interval '1 minute' "
                + "WHERE id = ?::uuid", schedule);
    }

    @Test
    void aScheduleRunsAsItsSubscriberAndPausesWhenTheyCanNoLongerReadIt() throws Exception {
        Session analyst = operator(analystRole);
        Session colleague = operator(analystRole);
        String access = open("CUSTOMERS", finance);
        String created = body(as(analyst, postJson(A + "/reports", Map.of("name", "Revenue by month",
                "datasetCode", "CUSTOMERS", "definition", Map.of("groupBy", "month",
                        "measure", Map.of("fn", "SUM", "column", "invoiced"), "chart", "LINE"))))
                .andExpect(status().isCreated()));
        String report = JsonPath.read(created, "$.data.id");
        Map<String, Object> monthly = Map.of("frequency", "MONTHLY", "months", 3, "reason", "Monthly board pack");

        // Only for oneself, to a report one sees, by someone who may export.
        subscribe(colleague, report, monthly).andExpect(status().isNotFound());
        subscribe(operator("DATA_SCIENTIST"), report, monthly).andExpect(status().isForbidden());
        subscribe(analyst, report, Map.of("frequency", "MONTHLY", "months", 3, "reason", " ")).andExpect(status().isBadRequest());
        String mine = JsonPath.read(body(subscribe(analyst, report, monthly).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACTIVE")).andExpect(jsonPath("$.data.months").value(3))
                .andExpect(jsonPath("$.data.mine").value(true))), "$.data.id");
        subscribe(analyst, report, monthly).andExpect(status().isConflict());
        assertThat(asDatabaseSuperuser().queryForObject("""
                SELECT extract(day FROM next_run_at AT TIME ZONE 'Asia/Kolkata') = 1
                   AND extract(hour FROM next_run_at AT TIME ZONE 'Asia/Kolkata') = 9
                FROM control_center.report_schedules WHERE id = ?::uuid
                """, Boolean.class, mine)).isTrue();

        // Shared, a colleague subscribes too, weekly.
        as(analyst, put(A + "/reports/" + report).contentType("application/json").content(json.writeValueAsString(Map.of(
                "version", 0, "name", "Revenue by month", "shared", true, "definition",
                JsonPath.read(created, "$.data.definition"))))).andExpect(status().isOk());
        String theirs = JsonPath.read(body(subscribe(colleague, report, Map.of("frequency", "WEEKLY", "months", 6,
                "reason", "Weekly look")).andExpect(status().isOk()).andExpect(jsonPath("$.data.months").value(1))),
                "$.data.id");
        as(colleague, get(A + "/report-schedules")).andExpect(jsonPath("$.data[*].id", Matchers.contains(theirs)));
        as(root, get(A + "/report-schedules")).andExpect(jsonPath("$.data[?(@.id=='" + mine + "')].mine",
                Matchers.contains(false)));

        // A run is an export of the subscriber's own, with their reason, and they are told.
        due(mine);
        assertThat(analytics.runDueSchedules()).isPositive();
        Map<String, Object> run = asDatabaseSuperuser().queryForMap("""
                SELECT x.reason, x.period_from, x.period_to, e.user_id, s.status, s.next_run_at > now() AS moved_on
                FROM control_center.report_schedules s
                JOIN control_center.analytics_exports x ON x.id = s.last_export_id
                JOIN control_center.employees e ON e.id = x.exported_by
                WHERE s.id = ?::uuid
                """, mine);
        java.time.YearMonth last = java.time.YearMonth.now(java.time.ZoneId.of("Asia/Kolkata")).minusMonths(1);
        assertThat(run).containsEntry("reason", "Monthly board pack").containsEntry("user_id", analyst.userId())
                .containsEntry("status", "ACTIVE").containsEntry("moved_on", true)
                .containsEntry("period_from", java.sql.Date.valueOf(last.minusMonths(2).atDay(1)))
                .containsEntry("period_to", java.sql.Date.valueOf(last.atEndOfMonth()));
        assertThat(notifications(analyst, "REPORT_DELIVERED")).isEqualTo(1);
        as(analyst, get(A + "/exports")).andExpect(jsonPath("$.data[0].reason").value("Monthly board pack"));

        // Once the dataset is closed to their role, a run pauses instead, and says why.
        long version = asDatabaseSuperuser().queryForObject(
                "SELECT version FROM control_center.dataset_access WHERE id = ?::uuid", Long.class, access);
        as(lead, postJson(A + "/datasets/access/" + access + "/close", Map.of("version", version, "reason", "Done")))
                .andExpect(status().isOk());
        int exports = asDatabaseSuperuser().queryForObject("SELECT count(*) FROM control_center.analytics_exports",
                Integer.class);
        due(theirs);
        analytics.runDueSchedules();
        as(colleague, get(A + "/report-schedules")).andExpect(jsonPath("$.data[0].status").value("PAUSED"))
                .andExpect(jsonPath("$.data[0].pausedReason", Matchers.containsString("no longer open")));
        assertThat(asDatabaseSuperuser().queryForObject("SELECT count(*) FROM control_center.analytics_exports",
                Integer.class)).isEqualTo(exports);
        assertThat(notifications(colleague, "REPORT_SCHEDULE_PAUSED")).isEqualTo(1);
        assertThat(asDatabaseSuperuser().queryForList(
                "SELECT action FROM control_center.audit_events WHERE entity_id = ? ORDER BY occurred_at", String.class,
                theirs)).containsExactly("REPORT_SCHEDULED", "REPORT_SCHEDULE_PAUSED");
        // Resuming needs the dataset open again.
        subscribe(colleague, report, Map.of("version", 1, "frequency", "WEEKLY", "reason", "Weekly look"))
                .andExpect(status().isForbidden());

        // Only the subscriber stops their schedule.
        as(colleague, delete(A + "/report-schedules/" + mine).param("version", "1")).andExpect(status().isForbidden());
        as(analyst, delete(A + "/report-schedules/" + mine).param("version", "1")).andExpect(status().isNoContent());
        as(analyst, get(A + "/report-schedules")).andExpect(jsonPath("$.data").isEmpty());
    }
}
