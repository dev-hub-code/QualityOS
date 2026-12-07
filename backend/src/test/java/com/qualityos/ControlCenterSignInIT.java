package com.qualityos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.qualityos.controlcenter.service.SignInService;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.ResultActions;

/** Slice 3d-2: every sign-in recorded with its address and device, alerts raised from them, and signing out everywhere. */
class ControlCenterSignInIT extends AbstractIntegrationTest {

    private static final String SECURITY = "/api/v1/control-center/security";
    private static final String CHROME_ON_WINDOWS = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private static final String FIREFOX_ON_LINUX = "Mozilla/5.0 (X11; Linux x86_64; rv:133.0) Gecko/20100101 Firefox/133.0";

    @Autowired
    private SignInService signIns;

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString();
    }

    private Session operator(String role) throws Exception {
        Session session = register();
        makeOperator(session, role);
        return session;
    }

    private ResultActions signIn(String email, String password, String address, String agent) throws Exception {
        return mvc.perform(postJson("/api/v1/auth/login", Map.of("email", email, "password", password))
                .header(HttpHeaders.USER_AGENT, agent)
                .with(request -> {
                    request.setRemoteAddr(address);
                    return request;
                }));
    }

    private static String address() {
        return "203.0." + (int) (Math.random() * 250 + 1) + "." + (int) (Math.random() * 250 + 1);
    }

    private List<Map<String, Object>> recorded(Session reader, String email) throws Exception {
        return JsonPath.read(body(as(reader, get(SECURITY + "/sign-ins?search=" + email.toLowerCase()))
                .andExpect(status().isOk())), "$.data.items");
    }

    private void recordDirectly(UUID user, String email, String outcome, boolean secondFactor, String address, String device) {
        asDatabaseSuperuser().update("""
                INSERT INTO sign_ins (user_id, email, outcome, second_factor, address, device) VALUES (?, ?, ?, ?, ?, ?)
                """, user, email, outcome, secondFactor, address, device);
    }

    private List<Map<String, Object>> openAlerts(Session reader) throws Exception {
        return JsonPath.read(body(as(reader, get(SECURITY + "/sign-in-alerts?view=OPEN&size=100"))
                .andExpect(status().isOk())), "$.data.items");
    }

    private Map<String, Object> alertFor(Session reader, String rule, String match) throws Exception {
        return openAlerts(reader).stream()
                .filter(alert -> rule.equals(alert.get("rule"))
                        && (match.equals(alert.get("userId")) || match.equals(alert.get("address"))))
                .findFirst().orElseThrow(() -> new AssertionError("no open " + rule + " alert for " + match));
    }

    @Test
    void everySignInIsRecordedWithItsAddressAndDevice() throws Exception {
        Session engineer = operator("SECURITY_ENGINEER");
        Session support = operator("SUPPORT_ENGINEER");
        Session customer = register();
        String from = address();

        signIn(customer.email(), "wrong-password", from, CHROME_ON_WINDOWS).andExpect(status().isUnauthorized());
        signIn(customer.email(), PASSWORD, from, CHROME_ON_WINDOWS).andExpect(status().isOk());
        String stranger = "nobody-" + UUID.randomUUID() + "@example.com";
        signIn(stranger, PASSWORD, from, "curl/8.5.0").andExpect(status().isUnauthorized());

        List<Map<String, Object>> mine = recorded(engineer, customer.email());
        assertThat(mine).extracting(row -> row.get("outcome")).containsExactly("SUCCESS", "WRONG_PASSWORD");
        assertThat(mine).allSatisfy(row -> {
            assertThat(row.get("address")).isEqualTo(from);
            assertThat(row.get("device")).isEqualTo("Chrome on Windows");
            assertThat(row.get("operator")).isEqualTo(false);
            assertThat(row.get("userId")).isEqualTo(customer.userId().toString());
        });
        List<Map<String, Object>> unknown = recorded(engineer, stranger);
        assertThat(unknown).singleElement().satisfies(row -> {
            assertThat(row.get("outcome")).isEqualTo("UNKNOWN_ACCOUNT");
            assertThat(row.get("userId")).isNull();
            assertThat(row.get("device")).isEqualTo("Other client");
        });

        // An operator's code is recorded too: a wrong one, then the sign-in it completes.
        Session operator = operator("SUPPORT_ENGINEER");
        String challenge = JsonPath.read(body(signIn(operator.email(), PASSWORD, from, FIREFOX_ON_LINUX)
                .andExpect(status().isAccepted())), "$.data.challengeToken");
        mvc.perform(postJson("/api/v1/auth/login/second-factor", Map.of("challengeToken", challenge, "code", "000000"))
                .header(HttpHeaders.USER_AGENT, FIREFOX_ON_LINUX)
                .with(request -> {
                    request.setRemoteAddr(from);
                    return request;
                })).andExpect(status().isUnauthorized());
        mvc.perform(postJson("/api/v1/auth/login/second-factor",
                        Map.of("challengeToken", challenge, "code", secondFactorCode()))
                .header(HttpHeaders.USER_AGENT, FIREFOX_ON_LINUX)
                .with(request -> {
                    request.setRemoteAddr(from);
                    return request;
                })).andExpect(status().isOk());
        List<Map<String, Object>> operatorRows = recorded(engineer, operator.email());
        assertThat(operatorRows).extracting(row -> row.get("outcome")).containsExactly("SUCCESS", "WRONG_CODE");
        assertThat(operatorRows.getFirst()).containsEntry("secondFactor", true).containsEntry("operator", true)
                .containsEntry("device", "Firefox on Linux");
        // Their first sign-in on record is where they start from: no alert.
        assertThat(openAlerts(engineer)).noneMatch(alert -> operator.userId().toString().equals(alert.get("userId")));

        as(support, get(SECURITY + "/sign-ins")).andExpect(status().isForbidden());
        as(support, get(SECURITY + "/sign-in-alerts")).andExpect(status().isForbidden());
    }

    @Test
    void alertsAreRaisedOnceAndSecurityDealsWithThem() throws Exception {
        Session engineer = operator("SECURITY_ENGINEER");
        Session auditor = operator("READ_ONLY_AUDITOR");
        Session watched = operator("SUPPORT_ENGINEER");
        String user = watched.userId().toString();

        recordDirectly(watched.userId(), watched.email(), "SUCCESS", true, "10.1.1.1", "Chrome on Linux");
        recordDirectly(watched.userId(), watched.email(), "SUCCESS", true, "10.1.1.1", "Chrome on Linux");
        assertThat(openAlerts(engineer)).noneMatch(alert -> user.equals(alert.get("userId")));
        recordDirectly(watched.userId(), watched.email(), "SUCCESS", false, "10.2.2.2", "Firefox on Windows");
        recordDirectly(watched.userId(), watched.email(), "SUCCESS", false, "10.2.2.2", "Firefox on Windows");

        Map<String, Object> moved = alertFor(engineer, "NEW_DEVICE", user);
        Map<String, Object> bare = alertFor(engineer, "NO_SECOND_FACTOR", user);
        assertThat((String) moved.get("number")).startsWith("SA-");
        assertThat((String) moved.get("detail")).contains("a new address and device");
        assertThat(openAlerts(engineer).stream().filter(alert -> user.equals(alert.get("userId")))).hasSize(2);
        String movedPath = SECURITY + "/sign-in-alerts/" + moved.get("id");
        assertThat(asDatabaseSuperuser().queryForObject("""
                SELECT count(*) FROM control_center.notifications n JOIN control_center.employees e ON e.id = n.employee_id
                WHERE n.type = 'SIGN_IN_ALERT' AND n.link = ? AND e.user_id = ?
                """, Integer.class, "/platform/security/sign-ins/" + moved.get("id"), engineer.userId())).isOne();

        as(auditor, get(movedPath)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.account.operator").value(true))
                .andExpect(jsonPath("$.data.account.secondFactor").value(true))
                .andExpect(jsonPath("$.data.recent.length()").value(4));
        as(auditor, postJson(movedPath + "/decision", Map.of("version", 0, "decision", "ACKNOWLEDGED")))
                .andExpect(status().isForbidden());
        as(engineer, postJson(movedPath + "/decision", Map.of("version", 0, "decision", "DISMISSED")))
                .andExpect(status().isUnprocessableContent());
        as(engineer, postJson(movedPath + "/decision", Map.of("version", 0, "decision", "DISMISSED",
                "note", "Their new laptop"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.alert.status").value("DISMISSED"))
                .andExpect(jsonPath("$.data.alert.note").value("Their new laptop"));
        as(engineer, postJson(movedPath + "/decision", Map.of("version", 1, "decision", "ACKNOWLEDGED")))
                .andExpect(status().isConflict());

        String incident = JsonPath.read(body(as(engineer, postJson(SECURITY + "/sign-in-alerts/" + bare.get("id")
                + "/incident", Map.of("version", 0, "severity", "SEV2", "note", "Not enrolled; checking with them")))
                .andExpect(status().isCreated())), "$.data.incidentId");
        as(engineer, get(SECURITY + "/incidents/" + incident)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.incident.category").value("UNAUTHORISED_ACCESS"))
                .andExpect(jsonPath("$.data.incident.severity").value("SEV2"))
                .andExpect(jsonPath("$.data.incident.description", Matchers.containsString(watched.email())));
        as(engineer, get(SECURITY + "/sign-in-alerts/" + bare.get("id")))
                .andExpect(jsonPath("$.data.alert.status").value("ESCALATED"))
                .andExpect(jsonPath("$.data.alert.incidentNumber", Matchers.startsWith("SI-")));

        // One address failing against many accounts: one alert, however many more it tries.
        String stuffer = address();
        for (int account = 0; account < 12; account++) {
            recordDirectly(null, "guess" + account + "-" + UUID.randomUUID() + "@example.com", "UNKNOWN_ACCOUNT", false,
                    stuffer, "Other client");
        }
        assertThat(openAlerts(engineer).stream()
                .filter(alert -> "STUFFING".equals(alert.get("rule")) && stuffer.equals(alert.get("address")))).hasSize(1);

        // A real lock, from wrong passwords.
        Session customer = register();
        String from = address();
        for (int attempt = 0; attempt < 10; attempt++) {
            signIn(customer.email(), "wrong-password", from, CHROME_ON_WINDOWS).andExpect(status().isUnauthorized());
        }
        Map<String, Object> locked = alertFor(engineer, "ACCOUNT_LOCKED", customer.userId().toString());
        as(engineer, get(SECURITY + "/sign-in-alerts/" + locked.get("id")))
                .andExpect(jsonPath("$.data.account.operator").value(false))
                .andExpect(jsonPath("$.data.account.organisations").value(1));
    }

    @Test
    void securitySignsAnAccountOutEverywhere() throws Exception {
        Session manager = operator("SECURITY_MANAGER");
        Session engineer = operator("SECURITY_ENGINEER");
        Session customer = register();
        Session session = login(customer.email());
        as(session, get("/api/v1/auth/me")).andExpect(status().isOk());

        Map<String, String> reason = Map.of("reason", "Password found in a paste site");
        String path = SECURITY + "/accounts/" + customer.userId() + "/sign-out";
        as(engineer, postJson(path, reason)).andExpect(status().isForbidden());
        as(manager, postJson(path, Map.of("reason", " "))).andExpect(status().isBadRequest());
        as(manager, postJson(path, reason)).andExpect(status().isNoContent());

        as(session, get("/api/v1/auth/me")).andExpect(status().isUnauthorized());
        as(customer, get("/api/v1/auth/me")).andExpect(status().isUnauthorized());
        mvc.perform(postJson("/api/v1/auth/refresh", Map.of("refreshToken", session.refreshToken())))
                .andExpect(status().isUnauthorized());
        assertThat(asDatabaseSuperuser().queryForObject("""
                SELECT new_state ->> 'sessions' FROM control_center.audit_events
                WHERE action = 'ACCOUNT_SIGNED_OUT' AND entity_id = ? ORDER BY occurred_at DESC LIMIT 1
                """, String.class, customer.userId().toString())).isNotNull();

        // Signing in again afterwards works. Tokens carry whole seconds, so the sign-out is moved a moment back.
        asDatabaseSuperuser().update("UPDATE users SET sessions_ended_at = sessions_ended_at - INTERVAL '2 seconds' "
                + "WHERE id = ?", customer.userId());
        as(login(customer.email()), get("/api/v1/auth/me")).andExpect(status().isOk());
    }

    @Test
    void securityKeepsSignInsForTheDaysItSets() throws Exception {
        Session manager = operator("SECURITY_MANAGER");
        Session engineer = operator("SECURITY_ENGINEER");
        Map<String, Object> settings = JsonPath.read(body(as(engineer, get(SECURITY + "/sign-in-settings"))
                .andExpect(status().isOk())), "$.data");
        int version = (Integer) settings.get("version");
        Map<String, Object> change = Map.of("version", version, "retentionDays", 90, "stuffingAccounts", 10,
                "stuffingMinutes", 15, "reason", "Confirming the defaults");

        as(engineer, put(SECURITY + "/sign-in-settings").contentType("application/json")
                .content(json.writeValueAsString(change))).andExpect(status().isForbidden());
        as(manager, put(SECURITY + "/sign-in-settings").contentType("application/json")
                .content(json.writeValueAsString(Map.of("version", version, "retentionDays", 3, "stuffingAccounts", 10,
                        "stuffingMinutes", 15, "reason", "Too short")))).andExpect(status().isBadRequest());
        as(manager, put(SECURITY + "/sign-in-settings").contentType("application/json")
                .content(json.writeValueAsString(change))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(version + 1));

        Session old = register();
        asDatabaseSuperuser().update("""
                INSERT INTO sign_ins (user_id, email, outcome, address, device, occurred_at)
                VALUES (?, ?, 'SUCCESS', '10.9.9.9', 'Chrome on Linux', now() - INTERVAL '91 days')
                """, old.userId(), old.email());
        assertThat(signIns.eraseDue()).isPositive();
        assertThat(asDatabaseSuperuser().queryForObject("SELECT count(*) FROM sign_ins WHERE user_id = ?",
                Integer.class, old.userId())).isZero();
    }
}
