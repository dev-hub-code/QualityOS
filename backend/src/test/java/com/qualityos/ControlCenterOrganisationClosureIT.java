package com.qualityos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.qualityos.common.attachment.FileStorage;
import com.qualityos.subscription.service.OrganisationData;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;

/** Closing an organisation waits for a second Super Admin, can be undone, exports everything and is erased on day 90. */
class ControlCenterOrganisationClosureIT extends MasterDataFixture {

    private static final String PLATFORM = "/api/v1/platform/organisations/";
    private static final Map<String, Object> WHY = Map.of("reason", "Contract ended");

    @Autowired
    private OrganisationData data;

    @Autowired
    private FileStorage storage;

    private Session root;
    private Session second;
    private Session billing;
    private Session owner;

    @BeforeEach
    void setUp() throws Exception {
        root = register();
        makeOperator(root, "SUPER_ADMIN");
        second = register();
        makeOperator(second, "SUPER_ADMIN");
        billing = register();
        makeOperator(billing, "BILLING_ADMIN");
        owner = register();
    }

    private ResultActions close(Session by) throws Exception {
        return as(by, postJson(PLATFORM + owner.tenantId() + "/close", WHY));
    }

    private void closed() throws Exception {
        String approval = JsonPath.read(body(close(root).andExpect(status().isAccepted())), "$.data.approvalId");
        as(second, postJson("/api/v1/control-center/approvals/" + approval + "/decision",
                Map.of("decision", "APPROVED", "note", "Confirmed with the customer"))).andExpect(status().isOk());
    }

    private Map<String, String> unzip(byte[] zip) throws IOException {
        Map<String, String> entries = new HashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry entry = in.getNextEntry(); entry != null; entry = in.getNextEntry()) {
                entries.put(entry.getName(), new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return entries;
    }

    private String attach(Session session) throws Exception {
        return idOf(body(mvc.perform(multipart("/api/v1/attachments")
                        .file(new MockMultipartFile("file", "certificate.pdf", "application/pdf",
                                "%PDF-1.7 mill certificate".getBytes(StandardCharsets.UTF_8)))
                        .param("entityType", "SUPPLIER")
                        .param("entityId", draftSupplier(session))
                        .header(HttpHeaders.AUTHORIZATION, session.bearer()))
                .andExpect(status().isCreated())));
    }

    @Test
    void closingWaitsForASecondSuperAdminLocksMembersOutAndCanBeUndone() throws Exception {
        close(billing).andExpect(status().isForbidden());
        String held = body(close(root).andExpect(status().isAccepted()));
        close(root).andExpect(status().isConflict());
        // Nothing happens until someone else approves.
        as(owner, get("/api/v1/subscription")).andExpect(status().isOk());
        String approval = JsonPath.read(held, "$.data.approvalId");
        as(root, postJson("/api/v1/control-center/approvals/" + approval + "/decision",
                Map.of("decision", "APPROVED", "note", "Mine"))).andExpect(status().isForbidden());
        as(second, postJson("/api/v1/control-center/approvals/" + approval + "/decision",
                Map.of("decision", "APPROVED", "note", "Confirmed"))).andExpect(status().isOk());

        as(owner, get("/api/v1/subscription")).andExpect(status().is4xxClientError());
        String detail = body(as(root, get(PLATFORM + owner.tenantId())).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.closure.reason").value("Contract ended"))
                .andExpect(jsonPath("$.data.mayClose").value(true)));
        Instant erase = Instant.parse(JsonPath.read(detail, "$.data.closure.eraseAfter"));
        assertThat(erase).isBetween(Instant.now().plus(89, ChronoUnit.DAYS), Instant.now().plus(91, ChronoUnit.DAYS));
        assertThat(asDatabaseSuperuser().queryForObject(
                "SELECT cancelled_at IS NOT NULL FROM subscriptions WHERE tenant_id = ?", Boolean.class,
                owner.tenantId())).isTrue();
        as(billing, get("/api/v1/platform/held-actions?tenantId=" + owner.tenantId()))
                .andExpect(jsonPath("$.data[0].status").value("DONE"));
        close(root).andExpect(status().isConflict());
        assertThat(asDatabaseSuperuser().queryForList("SELECT action FROM control_center.audit_events "
                + "WHERE entity_id = ? ORDER BY occurred_at", String.class, owner.tenantId().toString()))
                .contains("ORGANISATION_CLOSED");

        // Undone: back as it was, its records untouched.
        as(billing, postJson(PLATFORM + owner.tenantId() + "/reopen", WHY)).andExpect(status().isForbidden());
        as(root, postJson(PLATFORM + owner.tenantId() + "/reopen", WHY)).andExpect(status().isNoContent());
        as(owner, get("/api/v1/subscription")).andExpect(status().isOk());
        as(root, get(PLATFORM + owner.tenantId())).andExpect(jsonPath("$.data.closure").isEmpty());
        as(root, postJson(PLATFORM + owner.tenantId() + "/reopen", WHY)).andExpect(status().isConflict());
    }

    @Test
    void anExportHoldsEverythingButSecretsForTheOwnerOrASuperAdmin() throws Exception {
        String attachment = attach(owner);
        byte[] own = as(owner, get("/api/v1/organizations/current/export")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        Map<String, String> files = unzip(own);
        assertThat(files).containsKeys("organisation.json", "README.txt", "data/suppliers.json",
                "data/attachments.json", "data/tenant_memberships.json");
        assertThat(files.get("organisation.json")).contains(owner.email().toLowerCase());
        assertThat(files.keySet()).anyMatch(name -> name.startsWith("files/" + attachment));
        assertThat(String.join("\n", files.values())).doesNotContain("password_hash").doesNotContain("token_hash");
        Session member = addMember(owner, "QUALITY_INSPECTOR");
        as(member, get("/api/v1/organizations/current/export")).andExpect(status().isForbidden());
        assertThat(asDatabaseSuperuser().queryForObject("SELECT count(*) FROM audit_logs WHERE tenant_id = ? "
                + "AND action = 'ORGANIZATION_EXPORTED'", Long.class, owner.tenantId())).isEqualTo(1);

        as(billing, postJson(PLATFORM + owner.tenantId() + "/export", WHY)).andExpect(status().isForbidden());
        byte[] operator = as(root, postJson(PLATFORM + owner.tenantId() + "/export", WHY)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(unzip(operator)).containsKey("data/suppliers.json");
        assertThat(asDatabaseSuperuser().queryForObject("SELECT reason FROM control_center.audit_events "
                + "WHERE action = 'ORGANISATION_EXPORTED' AND entity_id = ?", String.class,
                owner.tenantId().toString())).isEqualTo("Contract ended");
    }

    @Test
    void ninetyDaysAfterClosingEverythingButBillingIsErased() throws Exception {
        String attachment = attach(owner);
        receive(owner, issuedOrder(owner, "10"), "10").andExpect(status().isCreated());
        String plan = asDatabaseSuperuser().queryForObject("SELECT id::text FROM subscription_plans WHERE code = 'GROWTH'",
                String.class);
        as(root, postJson(PLATFORM + owner.tenantId() + "/invoices", Map.of("planId", plan, "cycle", "MONTHLY",
                "amount", "1000", "reason", "Annual terms"))).andExpect(status().isCreated());
        Session elsewhere = register();
        addExistingAccount(owner, elsewhere, "QUALITY_INSPECTOR");
        String key = asDatabaseSuperuser().queryForObject("SELECT storage_key FROM attachments WHERE id = ?::uuid",
                String.class, attachment);
        closed();

        // Not before its 90 days.
        data.eraseDue();
        assertThat(asDatabaseSuperuser().queryForObject("SELECT count(*) FROM suppliers WHERE tenant_id = ?",
                Long.class, owner.tenantId())).isPositive();

        asDatabaseSuperuser().update("UPDATE tenants SET erase_after = now() - INTERVAL '1 minute' WHERE id = ?",
                owner.tenantId());
        assertThat(data.eraseDue()).extracting(OrganisationData.Erased::tenant).contains(owner.tenantId());

        List<String> left = asDatabaseSuperuser().queryForList(
                "SELECT control_center.organisation_tables(false)", String.class).stream()
                .filter(table -> asDatabaseSuperuser().queryForObject(
                        "SELECT count(*) FROM " + table + " WHERE tenant_id = ?", Long.class, owner.tenantId()) > 0)
                .toList();
        assertThat(left).isEmpty();
        assertThat(asDatabaseSuperuser().queryForObject("SELECT count(*) FROM subscription_invoices WHERE tenant_id = ?",
                Long.class, owner.tenantId())).isEqualTo(1);
        assertThat(asDatabaseSuperuser().queryForObject("SELECT name IS NOT NULL AND erased_at IS NOT NULL "
                + "FROM tenants WHERE id = ?", Boolean.class, owner.tenantId())).isTrue();
        assertThat(asDatabaseSuperuser().queryForObject("SELECT email FROM users WHERE id = ?", String.class,
                owner.userId())).startsWith("erased-").endsWith("@erased.invalid");
        // Someone who also belongs elsewhere keeps their account, and the other organisation is untouched.
        assertThat(asDatabaseSuperuser().queryForObject("SELECT email FROM users WHERE id = ?", String.class,
                elsewhere.userId())).isEqualToIgnoringCase(elsewhere.email());
        as(elsewhere, get("/api/v1/subscription")).andExpect(status().isOk());
        assertThatThrownBy(() -> storage.open(key).close()).isInstanceOf(IOException.class);
        assertThat(asDatabaseSuperuser().queryForObject("SELECT new_state ->> 'peopleAnonymised' FROM "
                + "control_center.audit_events WHERE action = 'ORGANISATION_ERASED' AND entity_id = ?", String.class,
                owner.tenantId().toString())).isEqualTo("1");

        as(root, postJson(PLATFORM + owner.tenantId() + "/reopen", WHY)).andExpect(status().isConflict());
        as(root, get(PLATFORM + owner.tenantId())).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.closure.erasedAt").isNotEmpty());
    }

    @Test
    void historyThatRefusesDeletionLetsOnlyErasureThrough() {
        // Every function a delete fires on an organisation's tables, including any a later migration adds.
        List<Map<String, Object>> guards = asDatabaseSuperuser().queryForList("""
                SELECT DISTINCT p.proname, p.prosrc FROM pg_trigger t
                JOIN pg_class c ON c.oid = t.tgrelid JOIN pg_namespace n ON n.oid = c.relnamespace
                JOIN pg_proc p ON p.oid = t.tgfoid
                WHERE n.nspname = 'public' AND NOT t.tgisinternal AND (t.tgtype & 8) <> 0
                  AND EXISTS (SELECT 1 FROM information_schema.columns x WHERE x.table_schema = 'public'
                              AND x.table_name = c.relname AND x.column_name = 'tenant_id')
                """);
        assertThat(guards).hasSizeGreaterThan(10);
        for (Map<String, Object> guard : guards) {
            assertThat((String) guard.get("prosrc")).as("%s", guard.get("proname"))
                    .contains("control_center.organisation_data()");
        }
        // Whatever refers to an organisation's records from outside them is erased with them, or kept with billing.
        assertThat(asDatabaseSuperuser().queryForList("""
                SELECT DISTINCT k.conrelid::regclass::text FROM pg_constraint k
                WHERE k.contype = 'f' AND k.confdeltype <> 'c'
                  AND k.confrelid::regclass::text IN (SELECT control_center.organisation_tables(false))
                  AND NOT EXISTS (SELECT 1 FROM information_schema.columns y JOIN pg_class c ON c.oid = k.conrelid
                                  JOIN pg_namespace n ON n.oid = c.relnamespace WHERE y.table_schema = n.nspname
                                  AND y.table_name = c.relname AND y.column_name = 'tenant_id')
                """, String.class)).containsExactlyInAnyOrder("support_notes", "control_center.ticket_activity",
                "control_center.ticket_sla", "control_center.ticket_assignments", "control_center.ticket_details");
        // Records that refer to each other can be erased in either order.
        assertThat(asDatabaseSuperuser().queryForList("""
                WITH RECURSIVE edges AS (
                    SELECT oid, conrelid AS src, confrelid AS dst, condeferrable FROM pg_constraint
                    WHERE contype = 'f' AND connamespace = 'public'::regnamespace AND conrelid <> confrelid),
                reach(src, dst) AS (SELECT src, dst FROM edges UNION SELECT r.src, e.dst FROM reach r JOIN edges e ON e.src = r.dst)
                SELECT e.oid::text FROM edges e
                WHERE NOT e.condeferrable AND EXISTS (SELECT 1 FROM reach r WHERE r.src = e.dst AND r.dst = e.src)
                """, String.class)).isEmpty();
        UUID unknown = UUID.randomUUID();
        assertThat(asDatabaseSuperuser().queryForObject("SELECT control_center.organisation_erase(?)", String.class,
                unknown)).isNull();
    }
}
