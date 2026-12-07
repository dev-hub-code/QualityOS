package com.qualityos.identity.service;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Locale;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Records every attempt to sign in, with the address and device it came from, for security to watch. The database
 * raises alerts from these as they are added.
 */
@Component
class SignInLog {

    enum Outcome { SUCCESS, WRONG_PASSWORD, WRONG_CODE, LOCKED, DISABLED, UNKNOWN_ACCOUNT }

    private static final int USER_AGENT_LIMIT = 500;
    private static final int EMAIL_LIMIT = 320;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    SignInLog(JdbcTemplate jdbc, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(transactionManager);
    }

    /** Joins the caller's transaction when there is one, so that a sign-in is recorded with the session it starts. */
    void record(UUID userId, String email, Outcome outcome, boolean secondFactor, boolean lockedAccount, String address) {
        String userAgent = userAgent();
        tx.executeWithoutResult(status -> jdbc.update("""
                INSERT INTO sign_ins (user_id, email, outcome, second_factor, locked_account, address, device, user_agent)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, userId, clip(email, EMAIL_LIMIT), outcome.name(), secondFactor, lockedAccount, address,
                device(userAgent), clip(userAgent, USER_AGENT_LIMIT)));
    }

    /** A browser and system, such as "Chrome on Windows": versions change too often to tell devices apart. */
    static String device(String userAgent) {
        if (userAgent == null || userAgent.isBlank()) {
            return "Unknown device";
        }
        String agent = userAgent.toLowerCase(Locale.ROOT);
        String browser = agent.contains("edg/") ? "Edge"
                : agent.contains("opr/") || agent.contains("opera") ? "Opera"
                : agent.contains("firefox/") || agent.contains("fxios/") ? "Firefox"
                : agent.contains("chrome/") || agent.contains("crios/") || agent.contains("chromium/") ? "Chrome"
                : agent.contains("safari/") ? "Safari"
                : null;
        String system = agent.contains("android") ? "Android"
                : agent.contains("iphone") || agent.contains("ipad") ? "iOS"
                : agent.contains("windows") ? "Windows"
                : agent.contains("cros") ? "ChromeOS"
                : agent.contains("mac os") || agent.contains("macintosh") ? "macOS"
                : agent.contains("linux") ? "Linux"
                : null;
        if (browser == null) {
            return system == null ? "Other client" : "Other client on " + system;
        }
        return system == null ? browser : browser + " on " + system;
    }

    private static String userAgent() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            HttpServletRequest request = attributes.getRequest();
            return request.getHeader("User-Agent");
        }
        return null;
    }

    private static String clip(String value, int limit) {
        return value == null || value.length() <= limit ? value : value.substring(0, limit);
    }
}
