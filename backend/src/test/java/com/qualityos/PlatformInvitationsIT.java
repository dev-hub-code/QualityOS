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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;

/** Managers and members inside a team, and joining one by invitation. */
class PlatformInvitationsIT extends AbstractIntegrationTest {

    private static final String PLATFORM = "/api/v1/platform";
    private static final String NEW_PASSWORD = "a-long-new-password-1";

    private Session root;
    private Session customer;

    @BeforeEach
    void setUp() throws Exception {
        customer = register();
        root = register();
        makeOperator(root, "SUPER_ADMIN");
    }

    private Session operator(String role) throws Exception {
        Session session = register();
        makeOperator(session, role);
        return session;
    }

    @Test
    void anInvitedPersonJoinsTheirTeamWithoutBecomingACustomer() throws Exception {
        int customers = customers();
        String email = "joiner-" + UUID.randomUUID() + "@example.com";
        String token = invite(email, "BILLING_ADMIN");
        mvc.perform(postJson("/api/v1/auth/invitations/preview", Map.of("token", token))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.organizationName").value("the ProductionOS team (Finance)"))
                .andExpect(jsonPath("$.data.existingAccount").value(false));
        String access = JsonPath.read(body(accept(token, NEW_PASSWORD).andExpect(status().isOk())), "$.data.accessToken");
        Session joined = new Session(email, userId(email), PlatformInvitations.STAFF_TENANT, access, null);
        // Billing Admin is privileged: given once a second Super Admin approves.
        approveWaitingRoles();

        as(joined, get("/api/v1/auth/me")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.hasSubscription").value(false));
        as(joined, get(PLATFORM + "/invoices")).andExpect(status().isOk());
        as(joined, get(PLATFORM + "/operators")).andExpect(status().isForbidden());
        // No work of any organisation's, and none of the organisation's own administration.
        for (String path : List.of("/api/v1/users", "/api/v1/suppliers", "/api/v1/inspections", "/api/v1/roles")) {
            as(joined, get(path)).andExpect(status().isForbidden());
        }
        assertThat(customers()).isEqualTo(customers);
        // Signing in from scratch lands in the same place, and the link works only once.
        login(email, NEW_PASSWORD).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tenantId").value(PlatformInvitations.STAFF_TENANT.toString()));
        accept(token, NEW_PASSWORD).andExpect(status().isUnprocessableContent());

        // Leaving ends the session in hand and any sign-in after it. Coming back restores both.
        change(joined.userId(), Map.of("role", "BILLING_ADMIN", "active", false, "reason", "Left"));
        as(joined, get("/api/v1/auth/me")).andExpect(status().isUnauthorized());
        assertThat(login(email, NEW_PASSWORD).andReturn().getResponse().getStatus()).isGreaterThanOrEqualTo(400);
        change(joined.userId(), Map.of("role", "BILLING_ADMIN", "active", true, "reason", "Back"));
        login(email, NEW_PASSWORD).andExpect(status().isOk());
    }

    @Test
    void anExistingAccountProvesItselfWithItsPasswordAndCode() throws Exception {
        Session person = register();
        enrolSecondFactor(person.userId());
        String token = invite(person.email(), "SALES_MANAGER");
        accept(token, "not-their-password-1").andExpect(status().isUnauthorized());
        assertThat(isOperator(person.userId())).isFalse();
        String challenge = JsonPath.read(body(accept(token, PASSWORD).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.accessToken").doesNotExist())), "$.data.challengeToken");
        mvc.perform(postJson("/api/v1/auth/login/second-factor",
                        Map.of("challengeToken", challenge, "code", secondFactorCode())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tenantId").value(PlatformInvitations.STAFF_TENANT.toString()));
    }

    @Test
    void aLinkStopsWorkingWhenItIsReplacedRevokedExpiredOrItsSenderIsRemoved() throws Exception {
        String email = "late-" + UUID.randomUUID() + "@example.com";
        String first = invite(email, "SALES_MANAGER");
        UUID id = invitationId(email);
        as(root, postJson(PLATFORM + "/invitations", request(email, "SENIOR_DATA_SCIENTIST"))).andExpect(status().isConflict());

        as(root, postJson(PLATFORM + "/invitations/" + id + "/resend", Map.of())).andExpect(status().isNoContent());
        accept(first, NEW_PASSWORD).andExpect(status().isUnprocessableContent());

        String second = mail.awaitNewToken(email, "invited", first);
        asDatabaseSuperuser().update("UPDATE platform_invitations SET expires_at = now() - interval '1 minute' WHERE id = ?", id);
        accept(second, NEW_PASSWORD).andExpect(status().isUnprocessableContent());
        asDatabaseSuperuser().update("UPDATE platform_invitations SET expires_at = now() + interval '1 day' WHERE id = ?", id);

        bootstrap(root, "SALES_MANAGER");
        accept(second, NEW_PASSWORD).andExpect(status().isUnprocessableContent());
        bootstrap(root, "SUPER_ADMIN");

        as(root, postJson(PLATFORM + "/invitations/" + id + "/revoke", Map.of())).andExpect(status().isNoContent());
        accept(second, NEW_PASSWORD).andExpect(status().isUnprocessableContent());
        for (String nonsense : List.of("platform.", "platform.x", "platform." + UUID.randomUUID())) {
            accept(nonsense, NEW_PASSWORD).andExpect(status().isUnprocessableContent());
        }
        assertThat(userExists(email)).isFalse();
    }

    @Test
    void theDatabaseGivesAnInvitationToNobodyElse() throws Exception {
        String email = "theirs-" + UUID.randomUUID() + "@example.com";
        String token = invite(email, "SUPER_ADMIN");
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        String outcome = TenantContext.callAs(customer.tenantId(), customer.userId(), () -> tx.execute(status ->
                jdbc.queryForObject("SELECT platform_invitation_accept(encode(sha256(convert_to(?, 'UTF8')), 'hex'))",
                        String.class, token.substring("platform.".length()))));
        assertThat(outcome).isEqualTo("INVALID");
        assertThat(isOperator(customer.userId())).isFalse();
        for (String role : List.of("SALES_MANAGER", "SENIOR_DATA_SCIENTIST", "SECURITY_MANAGER", "READ_ONLY_AUDITOR")) {
            Session other = operator(role);
            assertThatThrownBy(() -> TenantContext.runAs(other.tenantId(), other.userId(),
                    () -> tx.executeWithoutResult(status -> jdbc.queryForList(
                            "SELECT platform_invite('" + UUID.randomUUID() + "', 'x@example.com', 'SUPER_ADMIN', NULL, 'h')"))))
                    .rootCause().hasMessageContaining("platform permission required");
        }
    }

    @Test
    void invitingNeedsThePasswordAgain() throws Exception {
        asDatabaseSuperuser().update("UPDATE platform_admins SET reauthenticated_until = NULL WHERE user_id = ?", root.userId());
        String email = "step-" + UUID.randomUUID() + "@example.com";
        assertThat(as(root, postJson(PLATFORM + "/invitations", request(email, "SENIOR_DATA_SCIENTIST")))
                .andReturn().getResponse().getStatus()).isGreaterThanOrEqualTo(400);
        assertThat(asDatabaseSuperuser().queryForObject(
                "SELECT count(*) FROM platform_invitations WHERE email = ?", Integer.class, email)).isZero();
    }

    private void change(UUID user, Map<String, Object> request) throws Exception {
        as(root, put(PLATFORM + "/operators/" + user)
                .contentType("application/json").content(new tools.jackson.databind.json.JsonMapper().writeValueAsString(request))).andExpect(status().isNoContent());
    }

    private static Map<String, Object> request(String email, String role) {
        Map<String, Object> request = new HashMap<>();
        request.put("email", email);
        request.put("role", role);
        request.put("reason", "Joining");
        return request;
    }

    private String invite(String email, String role) throws Exception {
        as(root, postJson(PLATFORM + "/invitations", request(email, role))).andExpect(status().isNoContent());
        return mail.awaitToken(email, "invited");
    }

    private ResultActions accept(String token, String password) throws Exception {
        return mvc.perform(postJson("/api/v1/auth/invitations/accept",
                Map.of("token", token, "password", password, "fullName", "New Colleague")));
    }

    private ResultActions login(String email, String password) throws Exception {
        return mvc.perform(postJson("/api/v1/auth/login", Map.of("email", email, "password", password)));
    }

    private int customers() throws Exception {
        return JsonPath.read(body(as(root, get(PLATFORM + "/usage/totals"))), "$.data.organisations");
    }

    private UUID userId(String email) {
        return asDatabaseSuperuser().queryForObject("SELECT id FROM users WHERE email = ?", UUID.class, email);
    }

    private UUID invitationId(String email) {
        return asDatabaseSuperuser().queryForObject(
                "SELECT id FROM platform_invitations WHERE email = ?", UUID.class, email);
    }

    private boolean userExists(String email) {
        return Boolean.TRUE.equals(asDatabaseSuperuser().queryForObject(
                "SELECT EXISTS (SELECT 1 FROM users WHERE email = ?)", Boolean.class, email));
    }

    private boolean isOperator(UUID user) {
        return Boolean.TRUE.equals(asDatabaseSuperuser().queryForObject(
                "SELECT EXISTS (SELECT 1 FROM platform_admins WHERE user_id = ?)", Boolean.class, user));
    }

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString();
    }
}
