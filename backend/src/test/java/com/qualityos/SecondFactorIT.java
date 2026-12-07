package com.qualityos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.qualityos.common.security.Totp;
import com.qualityos.common.tenant.TenantContext;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;

/** An organisation user's authenticator: their own to turn on and off, and recoverable without weakening anyone. */
class SecondFactorIT extends AbstractIntegrationTest {

    private static final String SELF = "/api/v1/auth/second-factor";

    private Session owner;

    @BeforeEach
    void setUp() throws Exception {
        owner = register();
    }

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString();
    }

    private ResultActions signIn(String email) throws Exception {
        return mvc.perform(postJson("/api/v1/auth/login", Map.of("email", email, "password", PASSWORD)));
    }

    private ResultActions complete(String email, String code) throws Exception {
        String challenge = JsonPath.read(body(signIn(email).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.accessToken").doesNotExist())), "$.data.challengeToken");
        return mvc.perform(postJson("/api/v1/auth/login/second-factor", Map.of("challengeToken", challenge, "code", code)));
    }

    /** @return the recovery codes */
    private List<String> enrol(Session session) throws Exception {
        String secret = JsonPath.read(body(as(session, postJson(SELF + "/enrolment", Map.of("password", PASSWORD)))
                .andExpect(status().isOk())), "$.data.secret");
        String code = Totp.code(Totp.fromBase32(secret), Totp.step(Instant.now()));
        return JsonPath.read(body(as(session, postJson(SELF + "/enrolment/confirm", Map.of("code", code)))
                .andExpect(status().isOk())), "$.data.codes");
    }

    private ResultActions reset(Session admin, Session target) throws Exception {
        return as(admin, postJson("/api/v1/users/" + membershipId(owner, target.userId()) + "/second-factor/reset",
                Map.of("password", PASSWORD)));
    }

    @Test
    void aMemberTurnsItOnAndSigningInThenNeedsACode() throws Exception {
        as(owner, get(SELF)).andExpect(jsonPath("$.data.state").value("NONE"));
        as(owner, postJson(SELF + "/enrolment", Map.of("password", "not the password"))).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("REAUTHENTICATION_FAILED"));
        List<String> codes = enrol(owner);
        assertThat(codes).hasSize(10).doesNotHaveDuplicates().allMatch(c -> c.matches("([A-Z2-7]{4}-){3}[A-Z2-7]{4}"));
        as(owner, get(SELF)).andExpect(jsonPath("$.data.state").value("ENROLLED"))
                .andExpect(jsonPath("$.data.recoveryCodesLeft").value(10));
        signIn(owner.email()).andExpect(status().isAccepted()).andExpect(jsonPath("$.data.accessToken").doesNotExist());
        // Stored as hashes only.
        assertThat(asDatabaseSuperuser().queryForList("SELECT code_hash FROM user_recovery_codes WHERE user_id = ?",
                String.class, owner.userId()))
                .hasSize(10).doesNotContainAnyElementsOf(codes)
                .doesNotContainAnyElementsOf(codes.stream().map(code -> code.replace("-", "")).toList());
    }

    @Test
    void aRecoveryCodeSignsInOnceAndOnlyItsOwner() throws Exception {
        String code = enrol(owner).getFirst();
        Session other = register();
        enrol(other);
        complete(other.email(), code).andExpect(status().isUnauthorized());
        complete(owner.email(), code.toLowerCase().replace("-", "")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessToken").isString());
        complete(owner.email(), code).andExpect(status().isUnauthorized());
        as(owner, get(SELF)).andExpect(jsonPath("$.data.recoveryCodesLeft").value(9));
    }

    @Test
    void newRecoveryCodesReplaceTheOldOnes() throws Exception {
        List<String> old = enrol(owner);
        List<String> fresh = JsonPath.read(body(as(owner, postJson(SELF + "/recovery-codes",
                Map.of("password", PASSWORD, "code", old.getFirst()))).andExpect(status().isOk())), "$.data.codes");
        complete(owner.email(), old.get(1)).andExpect(status().isUnauthorized());
        complete(owner.email(), fresh.getFirst()).andExpect(status().isOk());
    }

    @Test
    void turningItOffTakesThePasswordAndACode() throws Exception {
        String code = enrol(owner).getFirst();
        as(owner, postJson(SELF + "/disable", Map.of("password", "wrong", "code", code))).andExpect(status().isForbidden());
        as(owner, postJson(SELF + "/disable", Map.of("password", PASSWORD, "code", "AAAA-AAAA-AAAA-AAAA")))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.error.code").value("SECOND_FACTOR_FAILED"));
        signIn(owner.email()).andExpect(status().isAccepted());
        as(owner, postJson(SELF + "/disable", Map.of("password", PASSWORD, "code", code))).andExpect(status().isNoContent());
        signIn(owner.email()).andExpect(status().isOk());
        assertThat(asDatabaseSuperuser().queryForObject("SELECT count(*)::int FROM user_recovery_codes WHERE user_id = ?",
                Integer.class, owner.userId())).isZero();
    }

    @Test
    void guessingCodesWithTheRightPasswordLocksTheAccount() throws Exception {
        String code = enrol(owner).getFirst();
        for (int i = 0; i < 10; i++) {
            as(owner, postJson(SELF + "/disable", Map.of("password", PASSWORD, "code", "AAAA-AAAA-AAAA-AAAA")))
                    .andExpect(status().isForbidden());
        }
        as(owner, postJson(SELF + "/disable", Map.of("password", PASSWORD, "code", code)))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.error.code").value("REAUTHENTICATION_FAILED"));
    }

    @Test
    void anAdministratorResetsAMembersLostPhone() throws Exception {
        Session viewer = addMember(owner, "VIEWER");
        enrolSecondFactor(viewer.userId());
        as(owner, get("/api/v1/users")).andExpect(
                jsonPath("$.data.items[?(@.userId == '" + viewer.userId() + "')].secondFactor").value(true));
        as(owner, postJson("/api/v1/users/" + membershipId(owner, viewer.userId()) + "/second-factor/reset", Map.of("password", "wrong")))
                .andExpect(status().isForbidden());
        signIn(viewer.email()).andExpect(status().isAccepted());
        reset(owner, viewer).andExpect(status().isNoContent());
        signIn(viewer.email()).andExpect(status().isOk());
        reset(owner, viewer).andExpect(status().isUnprocessableContent());
    }

    @Test
    void anAdministratorCannotResetThemselvesOrAnyoneOutsideTheirReach() throws Exception {
        enrolSecondFactor(owner.userId());
        reset(owner, owner).andExpect(status().isUnprocessableContent());

        // Also in another organisation, which relies on the same sign-in.
        Session shared = register();
        addExistingAccount(owner, shared, "VIEWER");
        enrolSecondFactor(shared.userId());
        reset(owner, shared).andExpect(status().isUnprocessableContent());
        signIn(shared.email()).andExpect(status().isAccepted());

        Session operator = addMember(owner, "VIEWER");
        makeOperator(operator, "SUPER_ADMIN");
        reset(owner, operator).andExpect(status().isUnprocessableContent());

        // An administrator of another organisation cannot see the membership at all.
        Session viewer = addMember(owner, "VIEWER");
        enrolSecondFactor(viewer.userId());
        reset(register(), viewer).andExpect(status().isNotFound());

        // Nobody without the permission.
        reset(viewer, owner).andExpect(status().isForbidden());
        signIn(owner.email()).andExpect(status().isAccepted());
    }

    @Test
    void anAdministratorCanResetSomeoneWhoBelongsOnlyToTheirOrganisation() throws Exception {
        Session admin = addMember(owner, "ORGANISATION_ADMIN");
        Session viewer = addMember(owner, "VIEWER");
        enrolSecondFactor(viewer.userId());
        reset(admin, viewer).andExpect(status().isNoContent());

        // The database holds the same line, whatever the application asks of it.
        Session elsewhere = register();
        enrolSecondFactor(elsewhere.userId());
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        String outcome = TenantContext.callAs(owner.tenantId(), admin.userId(), () -> tx.execute(status -> jdbc.queryForObject(
                "SELECT member_second_factor_reset(?)", String.class, elsewhere.userId())));
        assertThat(outcome).isEqualTo("NOT_FOUND");
        // Naming another organisation is no help to someone who is not in it.
        String elsewhereOutcome = TenantContext.callAs(elsewhere.tenantId(), admin.userId(), () -> tx.execute(status -> jdbc.queryForObject(
                "SELECT member_second_factor_reset(?)", String.class, elsewhere.userId())));
        assertThat(elsewhereOutcome).isEqualTo("NOT_FOUND");
        signIn(elsewhere.email()).andExpect(status().isAccepted());
    }

    @Test
    void aLesserAdministratorCannotResetAnOwner() throws Exception {
        Session admin = addMember(owner, "ORGANISATION_ADMIN");
        Session coOwner = addMember(owner, "ORGANISATION_OWNER");
        enrolSecondFactor(coOwner.userId());
        // Holds USER_MANAGE, but not everything an owner holds.
        reset(admin, coOwner).andExpect(status().isForbidden()).andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
        signIn(coOwner.email()).andExpect(status().isAccepted());
    }

    @Test
    void acceptingAnInvitationIsNoWayAroundTheCode() throws Exception {
        Session invited = register();
        enrolSecondFactor(invited.userId());
        String token = invite(owner, invited.email(), "VIEWER");
        String challenge = JsonPath.read(body(mvc.perform(postJson("/api/v1/auth/invitations/accept",
                        Map.of("token", token, "password", PASSWORD)))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.accessToken").doesNotExist())), "$.data.challengeToken");
        mvc.perform(postJson("/api/v1/auth/login/second-factor", Map.of("challengeToken", challenge, "code", secondFactorCode())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tenantId").value(owner.tenantId().toString()));
    }

    @Test
    void aSuperAdminResetsACustomerAccountWithAReason() throws Exception {
        Session root = register();
        makeOperator(root, "SUPER_ADMIN");
        enrol(owner);
        String path = "/api/v1/platform/accounts/second-factor/reset";
        as(owner, postJson(path, Map.of("email", owner.email(), "reason", "Lost"))).andExpect(status().isForbidden());
        as(root, postJson(path, Map.of("email", root.email(), "reason", "Lost"))).andExpect(status().isUnprocessableContent());
        as(root, postJson(path, Map.of("email", owner.email(), "reason", "Lost phone"))).andExpect(status().isNoContent());
        signIn(owner.email()).andExpect(status().isOk());
        assertThat(asDatabaseSuperuser().queryForObject("SELECT new_state ->> 'reason' FROM audit_logs"
                + " WHERE action = 'ACCOUNT_SECOND_FACTOR_RESET' AND entity_id = ?", String.class, owner.userId().toString()))
                .isEqualTo("Lost phone");
        asDatabaseSuperuser().update("UPDATE platform_admins SET reauthenticated_until = NULL WHERE user_id = ?", root.userId());
        as(root, postJson(path, Map.of("email", owner.email(), "reason", "x"))).andExpect(status().isForbidden());
    }
}
