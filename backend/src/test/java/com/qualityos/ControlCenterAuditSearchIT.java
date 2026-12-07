package com.qualityos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
import org.springframework.test.web.servlet.ResultActions;

/** The Control Center audit log, searched and exported. */
class ControlCenterAuditSearchIT extends AbstractIntegrationTest {

    private static final String CC = "/api/v1/control-center";
    private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Kolkata"));

    private Session operator(String role) throws Exception {
        Session session = register();
        makeOperator(session, role);
        return session;
    }

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString();
    }

    private String createRole(Session by) throws Exception {
        String code = "AUD_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10).toUpperCase();
        as(by, postJson(CC + "/roles", Map.of("code", code, "name", "Role " + code, "permissions",
                List.of("PLATFORM_SUPPORT_VIEW"), "reason", "For the audit search"))).andExpect(status().isCreated());
        return code;
    }

    @Test
    void theLogIsNarrowedByWhoWhatAndWhen() throws Exception {
        Session root = operator("SUPER_ADMIN");
        createRole(root);
        createRole(root);
        String mine = CC + "/audit-logs?actor=" + root.email();

        as(root, get(mine)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalItems").value(2))
                .andExpect(jsonPath("$.data.items[*].actor", Matchers.everyItem(Matchers.equalToIgnoringCase(root.email()))));
        // An action matches by its start.
        as(root, get(mine + "&action=role_cr")).andExpect(jsonPath("$.data.totalItems").value(2));
        as(root, get(mine + "&action=ROLE_CHANGED")).andExpect(jsonPath("$.data.totalItems").value(0));
        as(root, get(mine + "&from=" + TODAY + "&to=" + TODAY)).andExpect(jsonPath("$.data.totalItems").value(2));
        as(root, get(mine + "&from=" + TODAY.plusDays(1))).andExpect(jsonPath("$.data.totalItems").value(0));
        String entity = JsonPath.read(body(as(root, get(mine + "&size=1"))), "$.data.items[0].entityId");
        as(root, get(mine + "&entityId=" + entity)).andExpect(jsonPath("$.data.totalItems").value(1));

        // What a job did shows as the system's.
        String marker = UUID.randomUUID().toString();
        asDatabaseSuperuser().update("INSERT INTO control_center.audit_events (actor_id, action, entity_type, entity_id, "
                + "reason) VALUES ('00000000-0000-0000-0000-000000000000', 'PRIVILEGED_ROLE_EXPIRED', 'EMPLOYEE', ?, "
                + "'Its 90 days ended without renewal')", marker);
        as(root, get(CC + "/audit-logs?actor=system&entityId=" + marker))
                .andExpect(jsonPath("$.data.items[0].actor").value("System"));

        as(operator("SUPPORT_ENGINEER"), get(mine)).andExpect(status().isForbidden());
    }

    @Test
    void anExportNeedsAReasonIsAuditedAndIsKeptForItsMaker() throws Exception {
        Session root = operator("SUPER_ADMIN");
        createRole(root);
        Map<String, Object> request = new HashMap<>(Map.of("actor", root.email(), "action", "ROLE_CREATED"));
        as(root, postJson(CC + "/audit-logs/exports", request)).andExpect(status().isBadRequest());

        request.put("reason", "Quarterly access review");
        String exported = body(as(root, postJson(CC + "/audit-logs/exports", request)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.rowCount").value(1))
                .andExpect(jsonPath("$.data.filters.action").value("ROLE_CREATED"))
                .andExpect(jsonPath("$.data.mine").value(true))
                .andExpect(jsonPath("$.data.available").value(true)));
        String id = JsonPath.read(exported, "$.data.id");
        String file = CC + "/audit-logs/exports/" + id + "/file";

        String csv = body(as(root, get(file)).andExpect(status().isOk()));
        assertThat(csv.lines().toList()).hasSize(2);
        assertThat(csv).startsWith("Time,Actor,Action,").contains("\"ROLE_CREATED\"", "\"For the audit search\"");
        assertThat(asDatabaseSuperuser().queryForObject("SELECT reason FROM control_center.audit_events "
                + "WHERE action = 'AUDIT_EXPORTED' AND entity_id = ?", String.class, id))
                .isEqualTo("Quarterly access review");

        // Not for anyone else to download, and gone after seven days; the record of it stays.
        as(operator("SECURITY_MANAGER"), get(file)).andExpect(status().isNotFound());
        asDatabaseSuperuser().update("UPDATE control_center.audit_exports SET expires_at = now() - interval '1 minute' "
                + "WHERE id = ?::uuid", id);
        asDatabaseSuperuser().queryForObject("SELECT control_center.audit_export_erase_due()", Integer.class);
        as(root, get(file)).andExpect(status().isNotFound());
        as(root, get(CC + "/audit-logs/exports")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.id=='" + id + "')].available").value(Matchers.contains(false)));
    }
}
