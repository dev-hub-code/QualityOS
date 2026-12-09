package com.qualityos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.qualityos.common.tenant.TenantContext;
import com.qualityos.identity.service.PlatformInvitations;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;

/** Roles are data, and nobody can use them to give themselves, or anyone, more than they have. */
class ControlCenterAccessIT extends AbstractIntegrationTest {

    private static final String PLATFORM = "/api/v1/platform";
    private static final String CC = "/api/v1/control-center";

    private Session root;

    @BeforeEach
    void setUp() throws Exception {
        root = register();
        makeOperator(root, "SUPER_ADMIN");
    }

    private Session operator(String role) throws Exception {
        Session session = register();
        makeOperator(session, role);
        return session;
    }

    private String code() {
        return "R" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
    }

    private Map<String, Object> newRole(String code, String... permissions) {
        return Map.of("code", code, "name", "Role " + code, "permissions", List.of(permissions), "reason", "Needed");
    }

    private String makeRole(String... permissions) throws Exception {
        String code = code();
        as(root, postJson(CC + "/roles", newRole(code, permissions))).andExpect(status().isCreated());
        return code;
    }

    private Map<String, Object> role(String code) throws Exception {
        return JsonPath.<List<Map<String, Object>>>read(body(as(root, get(CC + "/roles"))), "$.data[?(@.code=='" + code + "')]")
                .getFirst();
    }

    private ResultActions change(Session by, String code, boolean active, String... permissions) throws Exception {
        Map<String, Object> role = role(code);
        return putRole(by, role, (Integer) role.get("version"), active, permissions);
    }

    private ResultActions putRole(Session by, Map<String, Object> role, int version, boolean active, String... permissions)
            throws Exception {
        return as(by, put(CC + "/roles/" + role.get("id")).contentType("application/json").content(text(Map.of(
                "version", version, "name", role.get("name"), "active", active,
                "permissions", List.of(permissions), "reason", "Changed"))));
    }

    private ResultActions give(Session by, UUID user, boolean active, String... roles) throws Exception {
        Map<String, Object> request = new HashMap<>(Map.of("active", active, "reason", "Moved"));
        if (roles.length > 0) {
            request.put("roles", List.of(roles));
        }
        return as(by, put(PLATFORM + "/operators/" + user).contentType("application/json").content(text(request)));
    }

    private static String text(Object value) {
        return new tools.jackson.databind.json.JsonMapper().writeValueAsString(value);
    }

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString();
    }

    private int answer(Session session, String path) throws Exception {
        return as(session, get(PLATFORM + path)).andReturn().getResponse().getStatus();
    }

    private void inDatabase(Session session, String call) {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        TenantContext.runAs(session.tenantId(), session.userId(),
                () -> tx.executeWithoutResult(status -> jdbc.queryForList(call)));
    }

    @Test
    void aNewRoleWorksWithNoReleaseAndChangesOnTheNextRequest() throws Exception {
        String role = makeRole("PLATFORM_PLAN_VIEW");
        Session person = operator(role);
        assertThat(answer(person, "/plans")).isEqualTo(200);
        assertThat(answer(person, "/invoices")).isEqualTo(403);
        inDatabase(person, "SELECT count(*) FROM platform_feature_counts()");

        change(root, role, true, "PLATFORM_BILLING_VIEW").andExpect(status().isOk());
        assertThat(answer(person, "/plans")).isEqualTo(403);
        assertThat(answer(person, "/invoices")).isEqualTo(200);
        assertThatThrownBy(() -> inDatabase(person, "SELECT count(*) FROM platform_feature_counts()"))
                .rootCause().hasMessageContaining("platform permission required");

        change(root, role, false, "PLATFORM_BILLING_VIEW").andExpect(status().isOk());
        assertThat(answer(person, "/invoices")).isEqualTo(403);
    }

    @Test
    void severalRolesAddUpAndTakingOneAwayLeavesTheOthers() throws Exception {
        Session person = operator("SALES_MANAGER");
        give(root, person.userId(), true, "SALES_MANAGER", "SENIOR_DATA_SCIENTIST").andExpect(status().isNoContent());
        assertThat(answer(person, "/plans")).isEqualTo(200);
        assertThat(answer(person, "/dashboard")).isEqualTo(200);
        // Deactivating and back, which says nothing about roles, keeps both.
        give(root, person.userId(), false).andExpect(status().isNoContent());
        assertThat(answer(person, "/plans")).isEqualTo(403);
        give(root, person.userId(), true).andExpect(status().isNoContent());
        assertThat(answer(person, "/dashboard")).isEqualTo(200);
        give(root, person.userId(), true, "SENIOR_DATA_SCIENTIST").andExpect(status().isNoContent());
        assertThat(answer(person, "/plans")).isEqualTo(403);
        assertThat(answer(person, "/dashboard")).isEqualTo(200);
        // What they had is kept.
        assertThat(asDatabaseSuperuser().queryForObject("""
                SELECT count(*) FROM control_center.employee_roles er JOIN control_center.employees e ON e.id = er.employee_id
                WHERE e.user_id = ? AND er.ended_at IS NOT NULL AND er.ended_by = ?
                """, Integer.class, person.userId(), root.userId())).isEqualTo(1);
    }

    @Test
    void nobodyChangesTheirOwnAccess() throws Exception {
        String managers = makeRole("PLATFORM_OPERATOR_MANAGE", "CC_ROLE_VIEW", "CC_ROLE_MANAGE", "PLATFORM_AUDIT_VIEW");
        Session manager = operator(managers);
        give(manager, manager.userId(), true, managers, "SALES_MANAGER").andExpect(status().isUnprocessableContent());
        change(manager, managers, true, "PLATFORM_OPERATOR_MANAGE").andExpect(status().isUnprocessableContent());
        // A Super Admin neither.
        give(root, root.userId(), true, "SALES_MANAGER").andExpect(status().isUnprocessableContent());
        assertThat(answer(root, "/operators")).isEqualTo(200);
    }

    @Test
    void nobodyGivesOrTakesAwayMoreThanTheyHave() throws Exception {
        String managers = makeRole("PLATFORM_OPERATOR_MANAGE", "CC_ROLE_VIEW", "CC_ROLE_MANAGE", "PLATFORM_PLAN_VIEW");
        Session manager = operator(managers);
        Session finance = operator("BILLING_ADMIN");
        String small = makeRole("PLATFORM_PLAN_VIEW");
        Session junior = operator(small);

        for (String beyond : List.of("SUPER_ADMIN", "BILLING_ADMIN", "SALES_MANAGER")) {
            give(manager, junior.userId(), true, beyond).andExpect(status().isUnprocessableContent());
            as(manager, postJson(PLATFORM + "/operators", Map.of("email", register().email(), "role", beyond, "reason", "x")))
                    .andExpect(status().isUnprocessableContent());
            as(manager, postJson(PLATFORM + "/invitations",
                    Map.of("email", UUID.randomUUID() + "@example.com", "role", beyond, "reason", "x")))
                    .andExpect(status().isUnprocessableContent());
        }
        // The database by itself, without the second look taken before the email goes.
        assertThat(TenantContext.callAs(manager.tenantId(), manager.userId(), () ->
                new TransactionTemplate(transactionManager).execute(status -> jdbc.queryForObject(
                        "SELECT platform_invite(gen_random_uuid(), 'beyond@example.com', 'SUPER_ADMIN', NULL, 'h')",
                        String.class))).toString()).isEqualTo("BEYOND_YOURS");
        // Someone with more is not theirs to change, demote or deactivate.
        give(manager, finance.userId(), true, small).andExpect(status().isUnprocessableContent());
        give(manager, finance.userId(), false).andExpect(status().isUnprocessableContent());
        give(manager, root.userId(), false).andExpect(status().isUnprocessableContent());
        assertThat(answer(finance, "/invoices")).isEqualTo(200);

        as(manager, postJson(CC + "/roles", newRole(code(), "PLATFORM_BILLING_VIEW")))
                .andExpect(status().isUnprocessableContent());
        change(manager, small, true, "PLATFORM_PLAN_VIEW", "PLATFORM_BILLING_VIEW").andExpect(status().isUnprocessableContent());
        change(manager, "BILLING_ADMIN", true, "PLATFORM_PLAN_VIEW").andExpect(status().isUnprocessableContent());
        // Within what they have, they may.
        String ours = code();
        as(manager, postJson(CC + "/roles", newRole(ours, "PLATFORM_PLAN_VIEW"))).andExpect(status().isCreated());
        give(manager, junior.userId(), true, ours).andExpect(status().isNoContent());
        assertThat(answer(junior, "/plans")).isEqualTo(200);
    }

    @Test
    void aDeactivatedSuperAdminIsBroughtBackOnlyByAnother() throws Exception {
        Session gone = operator("SUPER_ADMIN");
        give(root, gone.userId(), false).andExpect(status().isNoContent());
        Session manager = operator(makeRole("PLATFORM_OPERATOR_MANAGE"));
        give(manager, gone.userId(), true).andExpect(status().isUnprocessableContent());
        Session security = operator("SECURITY_MANAGER");
        as(security, postJson(PLATFORM + "/operators/" + gone.userId() + "/second-factor/reset", Map.of("reason", "x")))
                .andExpect(status().isUnprocessableContent());
        give(root, gone.userId(), true).andExpect(status().isNoContent());
    }

    @Test
    void theSuperAdminRoleCannotBeChangedAndHoldsEverything() throws Exception {
        change(root, "SUPER_ADMIN", true, "PLATFORM_PLAN_VIEW").andExpect(status().isUnprocessableContent());
        Session other = operator("SALES_MANAGER");
        // Nor by someone who does not hold it, whose own permissions cover the empty list it has.
        Session manager = operator(makeRole("CC_ROLE_MANAGE", "CC_ROLE_VIEW"));
        change(manager, "SUPER_ADMIN", true).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error.message").value("The Super Admin role cannot be changed."));
        List<String> held = JsonPath.read(body(as(root, get("/api/v1/auth/me"))), "$.data.permissions");
        assertThat(held).containsAll(asDatabaseSuperuser().queryForList("SELECT code FROM control_center.permissions", String.class));
        for (Map<String, Object> request : List.of(newRole("SUPER_ADMIN", "PLATFORM_PLAN_VIEW"))) {
            as(root, postJson(CC + "/roles", request)).andExpect(status().isConflict());
        }
        as(other, get(CC + "/roles")).andExpect(status().isForbidden());
        as(other, get(CC + "/permissions")).andExpect(status().isForbidden());
        as(other, get(CC + "/audit-logs")).andExpect(status().isForbidden());
        as(other, postJson(CC + "/roles", newRole(code()))).andExpect(status().isForbidden());
    }

    @Test
    void ofTwoChangesAtOnceOneIsTold() throws Exception {
        String code = makeRole("PLATFORM_PLAN_VIEW");
        Map<String, Object> role = role(code);
        List<Integer> answers = Stream.of("PLATFORM_USAGE_VIEW", "PLATFORM_BILLING_VIEW")
                .map(permission -> CompletableFuture.supplyAsync(() -> {
                    try {
                        return putRole(root, role, 0, true, permission).andReturn().getResponse().getStatus();
                    } catch (Exception failed) {
                        throw new IllegalStateException(failed);
                    }
                })).toList().stream().map(CompletableFuture::join).sorted().toList();
        assertThat(answers).containsExactly(200, 409);
    }

    @Test
    void refusesWhatMakesNoSense() throws Exception {
        as(root, postJson(CC + "/roles", newRole(code(), "PLATFORM_EVERYTHING"))).andExpect(status().isUnprocessableContent());
        as(root, postJson(CC + "/roles", newRole(code(), "PLATFORM_ADMIN"))).andExpect(status().isUnprocessableContent());
        as(root, postJson(CC + "/roles", newRole("lower case"))).andExpect(status().isBadRequest());
        Session person = operator("SALES_MANAGER");
        for (String role : List.of("JANITOR", "", "SALES' OR '1'='1")) {
            assertThat(give(root, person.userId(), true, role).andReturn().getResponse().getStatus()).isIn(400, 422);
        }
        String retired = makeRole("PLATFORM_PLAN_VIEW");
        change(root, retired, false, "PLATFORM_PLAN_VIEW").andExpect(status().isOk());
        give(root, person.userId(), true, retired).andExpect(status().isUnprocessableContent());
        assertThat(answer(person, "/plans")).isEqualTo(200);
    }

    @Test
    void changingARoleNeedsThePasswordAgainAndLeavesATrace() throws Exception {
        String code = makeRole("PLATFORM_PLAN_VIEW");
        change(root, code, true, "PLATFORM_USAGE_VIEW").andExpect(status().isOk());
        String id = (String) role(code).get("id");
        as(root, get(CC + "/audit-logs").param("size", "100"))
                .andExpect(jsonPath("$.data.items[?(@.entityId=='" + id + "')].action").value(
                        org.hamcrest.Matchers.contains("ROLE_CHANGED", "ROLE_CREATED")))
                .andExpect(jsonPath("$.data.items[0].reason").value("Changed"))
                .andExpect(jsonPath("$.data.items[0].actor").value(root.email().toLowerCase()))
                .andExpect(jsonPath("$.data.items[0].before.permissions[0]").value("PLATFORM_PLAN_VIEW"))
                .andExpect(jsonPath("$.data.items[0].after.permissions[0]").value("PLATFORM_USAGE_VIEW"));
        asDatabaseSuperuser().update("UPDATE platform_admins SET reauthenticated_until = NULL WHERE user_id = ?", root.userId());
        as(root, postJson(CC + "/roles", newRole(code()))).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("REAUTHENTICATION_REQUIRED"));
        change(root, code, true).andExpect(status().isForbidden());
    }

    /** Whatever the application is made to run, it can neither write these tables nor skip the checks before them. */
    @Test
    void theApplicationReachesTheTablesOnlyThroughTheirChecks() {
        List<String> tables = asDatabaseSuperuser().queryForList(
                "SELECT tablename FROM pg_tables WHERE schemaname = 'control_center'", String.class);
        assertThat(tables).hasSizeGreaterThanOrEqualTo(6);
        for (String table : tables) {
            for (String statement : List.of("SELECT * FROM control_center." + table, "DELETE FROM control_center." + table)) {
                assertThatThrownBy(() -> inside(statement)).as(statement).rootCause().hasMessageContaining("permission denied");
            }
        }
        List<String> callable = asDatabaseSuperuser().queryForList("""
                SELECT p.proname FROM pg_proc p WHERE p.pronamespace = 'control_center'::regnamespace
                  AND has_function_privilege('qualityos_app', p.oid, 'EXECUTE') ORDER BY 1
                """, String.class);
        assertThat(callable).containsExactly(
                "access_review_close", "access_review_decide", "access_review_items_of", "access_review_list",
                "access_review_start", "account_sign_out", "analytics_export_erase_due", "analytics_export_file",
                "analytics_export_list", "analytics_export_record", "approval_create", "approval_decide",
                "approval_get", "approval_page", "approval_rule_list", "approval_rule_save", "approval_withdraw",
                "approver_permissions", "attendance_check", "attendance_correct", "attendance_month", "audit_export_erase_due", "audit_export_file", "audit_export_list", "audit_export_record", "audit_search",
                "candidate_activity_of", "candidate_add", "candidate_change", "candidate_erase_due", "candidate_get",
                "candidate_make_employee", "candidate_move", "candidate_page", "candidate_resume_get",
                "candidate_resume_set", "ceiling_review_decide", "ceiling_review_list", "customer_follow_up", "customer_follow_up_choices",
                "customer_health_assess", "customer_health_page", "dataset_access_close",
                "dataset_access_decide", "dataset_access_list", "dataset_access_request", "dataset_list",
                "dataset_readable", "dataset_roles", "dataset_rows", "department_list", "department_save", "discount_limit_list",
                "discount_limit_save", "employee_change", "employee_create", "employee_get", "employee_hand_over", "employee_history_of",
                "employee_page", "employee_work_of", "escalate_due", "escalation_acknowledge", "escalation_page", "escalation_rule_list",
                "escalation_rule_save", "health_reason_label", "held_action_ask", "held_action_begin", "held_action_claim", "held_action_finish", "held_action_list", "held_action_made", "held_action_waiting", "held_actions_due", "hierarchy", "hr_document_add", "hr_document_get", "hr_document_remove",
                "hr_documents_of", "hr_holiday_add", "hr_holiday_list", "hr_holiday_remove", "hr_pay_save",
                "hr_record_get", "hr_record_save", "hr_role_set", "hr_roles_of", "incident_activity_of",
                "incident_change", "incident_get", "incident_note", "incident_page", "incident_report",
                "interview_cancel", "interview_schedule", "interviews_of", "kb_care_set", "kb_create", "kb_decide",
                "kb_discard", "kb_draft_save", "kb_for_ticket", "kb_get", "kb_help_get", "kb_help_page", "kb_link",
                "kb_page", "kb_retire", "kb_review_sweep", "kb_reviewed", "kb_submit", "kb_versions_of", "lead_change",
                "lead_convert", "lead_create", "lead_get", "lead_page", "leave_adjust", "leave_balances",
                "leave_cancel", "leave_create", "leave_decide", "leave_page", "leave_type_list", "leave_type_save",
                "my_interviews", "my_permissions", "notification_email_result", "notification_emails_due",
                "notification_page", "notification_preference_set", "notification_preferences", "notification_read",
                "notification_unread", "offer_make", "offer_settle", "offers_of", "opening_cancel", "opening_get",
                "opening_page", "opening_raise", "opportunity_change", "opportunity_create", "opportunity_get",
                "opportunity_page", "organisation_close", "organisation_erase", "organisation_erase_due", "organisation_export_profile", "organisation_export_record", "organisation_export_rows", "organisation_export_tables", "organisation_files", "organisation_reopen", "overview", "performance_measure_list", "performance_record_due", "performance_scorecard", "performance_target_save", "performance_targets_of",
                "performance_units",
                "permission_list", "pipeline_board", "pipeline_place", "pipeline_record", "pipeline_stage_delete",
                "pipeline_stage_list", "pipeline_stage_save", "privileged_role_list", "privileged_roles_due", "promotion_check", "promotion_create",
                "promotion_decide", "promotion_get", "promotion_page", "promotion_redeem", "promotion_redemptions_of",
                "promotion_save", "promotion_state", "promotion_submit", "proposal_approvals_of", "proposal_save",
                "proposal_status", "proposal_submit", "proposals_of", "recruitment_people", "recruitment_settings_get",
                "recruitment_settings_save", "refund_limit", "refund_limit_get", "refund_limit_set", "report_create", "report_delete", "report_list", "report_save",
                "report_schedule_delete", "report_schedule_list", "report_schedule_pause", "report_schedule_ran",
                "report_schedule_save", "report_schedules_due",
                "risk_exception_ask", "role_change", "role_create", "role_list", "role_privilege_set", "role_renew", "roles_of",
                "sales_activities_of", "sales_activity_add", "sales_people", "sales_pipeline", "sales_plans",
                "sales_reassign", "sales_stage_weight_list", "sales_stage_weight_save", "scorecard_submit",
                "security_assign", "security_people", "segment_create", "segment_delete", "segment_list", "segment_save",
                "sign_in_account",
                "sign_in_alert_decide", "sign_in_alert_escalate", "sign_in_alert_get", "sign_in_alert_page",
                "sign_in_erase_due", "sign_in_page", "sign_in_settings_get", "sign_in_settings_save",
                "sla_breaches_due", "sla_policy_list", "sla_policy_save", "support_assignees", "support_categories",
                "support_holiday_add", "support_holiday_list", "support_holiday_remove", "support_hours_list",
                "support_hours_save", "support_ticket_activity", "support_ticket_assign", "support_ticket_get",
                "support_ticket_page", "support_ticket_rating", "support_ticket_triage", "task_activity_of", "task_assign", "task_board", "task_change",
                "task_comment", "task_comments_of", "task_create", "task_escalations_of", "task_file_add",
                "task_file_get", "task_file_remove", "task_files_of", "task_get", "task_move", "task_page",
                "task_people", "task_places", "team_list", "team_save", "vulnerability_activity_of",
                "vulnerability_change", "vulnerability_get", "vulnerability_page", "vulnerability_policy_list",
                "vulnerability_policy_save", "vulnerability_record", "vulnerability_sweep", "workflow_list",
                "workflow_permissions", "workflow_save");
        assertThat(asDatabaseSuperuser().queryForList("""
                SELECT tablename FROM pg_tables WHERE schemaname = 'control_center' AND NOT rowsecurity
                """, String.class)).isEmpty();
    }

    private void inside(String statement) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> jdbc.execute(statement));
    }

    @Test
    void theDatabaseRefusesWithoutTheApplication() throws Exception {
        Session sales = operator("SALES_MANAGER");
        Session customer = register();
        for (Session session : List.of(sales, customer)) {
            for (String call : List.of(
                    "SELECT control_center.role_create('X1', 'X', NULL, ARRAY['PLATFORM_PLAN_VIEW'], 'r', NULL, NULL)",
                    "SELECT control_center.role_change(gen_random_uuid(), 0, 'X', NULL, true, '{}', 'r', NULL, NULL)",
                    "SELECT * FROM control_center.role_list()", "SELECT * FROM control_center.audit_search(NULL, NULL, NULL, NULL, NULL, NULL, NULL, 1, 0)",
                    "SELECT * FROM control_center.permission_list()", "SELECT control_center.roles_of(gen_random_uuid())",
                    "SELECT platform_operator_change('" + session.userId() + "', ARRAY['SUPER_ADMIN'], NULL, true)",
                    "SELECT platform_invite(gen_random_uuid(), 'x@example.com', 'SUPER_ADMIN', NULL, 'h')")) {
                assertThatThrownBy(() -> inDatabase(session, call)).as(call)
                        .rootCause().hasMessageContaining("platform permission required");
            }
        }
        List<String> held = TenantContext.callAs(customer.tenantId(), customer.userId(), () ->
                new TransactionTemplate(transactionManager).execute(status ->
                        jdbc.queryForList("SELECT * FROM control_center.my_permissions()", String.class)));
        assertThat(held).isEmpty();
    }

    /** Reading everything writes nothing, and each change asks for its own permission, at the database by itself. */
    @Test
    void everyFunctionThatChangesSomethingRefusesReadersAndOtherAreas() throws Exception {
        Map<String, String> writes = Map.of(
                "platform_announcement_save", "PLATFORM_CUSTOMER_MANAGE",
                "platform_reference_used_elsewhere", "PLATFORM_INVOICE_MANAGE",
                "platform_settings_save", "PLATFORM_SETTINGS_MANAGE",
                "platform_support_note", "PLATFORM_SUPPORT_WORK",
                "platform_support_open", "PLATFORM_SUPPORT_WORK",
                "platform_support_status", "PLATFORM_SUPPORT_WORK",
                "platform_second_factor_reset", "PLATFORM_SECOND_FACTOR_RESET",
                "platform_invitation_revoke", "PLATFORM_OPERATOR_MANAGE",
                "platform_invitation_renew", "PLATFORM_OPERATOR_MANAGE");
        List<String> permissions = asDatabaseSuperuser().queryForList("SELECT code FROM control_center.permissions", String.class);
        Session auditor = operator("READ_ONLY_AUDITOR");
        for (Map.Entry<String, String> write : writes.entrySet()) {
            String nulls = asDatabaseSuperuser().queryForObject("""
                    SELECT 'SELECT ' || p.proname || '(' || (SELECT string_agg('NULL::' || format_type(t, NULL), ', ' ORDER BY n)
                        FROM unnest(p.proargtypes::oid[]) WITH ORDINALITY a (t, n)) || ')'
                    FROM pg_proc p WHERE p.proname = ?
                    """, String.class, write.getKey());
            Session everythingElse = operator(makeRole(permissions.stream()
                    .filter(permission -> !permission.equals(write.getValue())).toArray(String[]::new)));
            for (Session session : List.of(auditor, everythingElse)) {
                assertThatThrownBy(() -> inDatabase(session, nulls)).as(nulls)
                        .rootCause().hasMessageContaining("platform permission required");
            }
        }
    }

    /** It is asked on every request an operator makes. Compiled on each call, as it once was, this takes 180 ms. */
    @Test
    void askingWhatSomeoneMayDoIsCheap() {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        long millis = TenantContext.callAs(root.tenantId(), root.userId(), () -> tx.execute(status -> {
            jdbc.queryForList("SELECT * FROM control_center.my_permissions()");
            long start = System.nanoTime();
            for (int i = 0; i < 50; i++) {
                jdbc.queryForList("SELECT * FROM control_center.my_permissions()");
                jdbc.queryForList("SELECT count(*) FROM platform_feature_counts()");
            }
            return (System.nanoTime() - start) / 1_000_000;
        }));
        assertThat(millis / 50).as("milliseconds for one request").isLessThan(50);
    }

    /** Every permission an endpoint or a database function asks for is one a role can be given. */
    @Test
    void codeAndCatalogueAgree() throws Exception {
        List<String> known = new ArrayList<>(asDatabaseSuperuser().queryForList(
                "SELECT code FROM control_center.permissions", String.class));
        List<String> asked = new ArrayList<>();
        Pattern name = Pattern.compile("'((?:PLATFORM|CC)_[A-Z_]+)'");
        for (Field field : com.qualityos.common.security.Permissions.Require.class.getFields()) {
            Matcher matcher = name.matcher((String) field.get(null));
            while (matcher.find()) {
                asked.add(matcher.group(1));
            }
        }
        for (String source : asDatabaseSuperuser().queryForList(
                "SELECT prosrc FROM pg_proc WHERE prosrc LIKE '%control_center.require(%'", String.class)) {
            Matcher matcher = Pattern.compile("control_center\\.require\\('([A-Z_]+)'\\)").matcher(source);
            while (matcher.find()) {
                asked.add(matcher.group(1));
            }
        }
        // How far someone holds a permission is asked by reach(), and by reach_quiet() where nowhere is an answer.
        for (String source : asDatabaseSuperuser().queryForList(
                "SELECT prosrc FROM pg_proc WHERE prosrc ~ 'control_center\\.reach(_quiet)?\\(ARRAY'", String.class)) {
            Matcher list = Pattern.compile("control_center\\.reach(?:_quiet)?\\(ARRAY\\[([^]]+)]").matcher(source);
            while (list.find()) {
                Matcher matcher = name.matcher(list.group(1));
                while (matcher.find()) {
                    asked.add(matcher.group(1));
                }
            }
        }
        // Some functions ask only whether one is held anywhere.
        for (String source : asDatabaseSuperuser().queryForList(
                "SELECT prosrc FROM pg_proc WHERE prosrc LIKE '%control_center.allowed(''%'", String.class)) {
            Matcher matcher = Pattern.compile("control_center\\.allowed\\('([A-Z_]+)'\\)").matcher(source);
            while (matcher.find()) {
                asked.add(matcher.group(1));
            }
        }
        // An approval rule names the permission that decides it.
        asked.addAll(asDatabaseSuperuser().queryForList(
                "SELECT DISTINCT approver_permission FROM control_center.approval_rules", String.class));
        asked.removeIf("PLATFORM_ADMIN"::equals);
        assertThat(asked).hasSizeGreaterThan(40).allMatch(known::contains);
        assertThat(asked).containsAll(known);
    }

    /** The company's permissions are not a tenant's, so neither a tenant role nor a support session can hold one. */
    @Test
    void theCompanysPermissionsStayOutOfCustomersRoles() {
        assertThat(asDatabaseSuperuser().queryForObject(
                "SELECT count(*) FROM permissions WHERE code LIKE 'PLATFORM\\_%' OR code LIKE 'CC\\_%'", Integer.class)).isZero();
        for (String code : asDatabaseSuperuser().queryForList("SELECT code FROM control_center.permissions", String.class)) {
            assertThat(com.qualityos.common.security.Permissions.supportMayHold(code)).as(code).isFalse();
        }
        assertThat(asDatabaseSuperuser().queryForList("""
                SELECT table_name FROM information_schema.columns
                WHERE table_schema = 'control_center' AND column_name = 'tenant_id'
                """, String.class)).isEmpty();
        assertThat(asDatabaseSuperuser().queryForObject("SELECT count(*) FROM user_roles WHERE tenant_id = ?",
                Integer.class, PlatformInvitations.STAFF_TENANT)).isZero();
    }

    @Test
    void anInvitationIsWorthNoMoreThanItsSenderStillHas() throws Exception {
        String role = makeRole("PLATFORM_PLAN_VIEW");
        String managers = makeRole("PLATFORM_OPERATOR_MANAGE", "PLATFORM_PLAN_VIEW");
        Session manager = operator(managers);
        String email = "invitee-" + UUID.randomUUID() + "@example.com";
        as(manager, postJson(PLATFORM + "/invitations", Map.of("email", email, "role", role, "reason", "x")))
                .andExpect(status().isNoContent());
        String token = mail.awaitToken(email, "invited");
        change(root, role, true, "PLATFORM_PLAN_VIEW", "PLATFORM_BILLING_MANAGE").andExpect(status().isOk());
        mvc.perform(postJson("/api/v1/auth/invitations/accept",
                        Map.of("token", token, "password", "a-long-new-password-1", "fullName", "New")))
                .andExpect(status().isUnprocessableContent());
        change(root, role, true, "PLATFORM_PLAN_VIEW").andExpect(status().isOk());
        mvc.perform(postJson("/api/v1/auth/invitations/accept",
                        Map.of("token", token, "password", "a-long-new-password-1", "fullName", "New")))
                .andExpect(status().isOk());
    }
}
