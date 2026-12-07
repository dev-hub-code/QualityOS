package com.qualityos.subscription.service;

import com.qualityos.common.exception.BusinessRuleException;
import com.qualityos.subscription.dto.SubscriptionDtos.PromotionOffer;
import com.qualityos.subscription.entity.Subscription;
import java.sql.Array;
import java.sql.Date;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Promotion codes as the organisation using one sees them. The database knows the codes, decides whether this
 * organisation may use one now, and records each use; nothing else of how codes are made reaches a member.
 */
@Service
class PromotionCodes {

    private final JdbcTemplate jdbc;

    PromotionCodes(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** The code's offer, or why it cannot be used: on this plan and period when they are given. */
    @Transactional(propagation = Propagation.SUPPORTS)
    PromotionOffer check(String code, UUID planId, Subscription.Cycle cycle) {
        List<Object[]> rows = jdbc.query("SELECT * FROM control_center.promotion_check(?, ?, ?)", (row, index) ->
                new Object[] {row.getString("outcome"), new PromotionOffer(row.getString("code"),
                        row.getBigDecimal("percent"), list(row.getArray("plan_ids"), UUID.class),
                        list(row.getArray("cycles"), String.class), date(row.getDate("ends_on")))},
                code, planId, cycle == null ? null : cycle.name());
        String outcome = rows.isEmpty() ? "UNKNOWN" : (String) rows.getFirst()[0];
        if (!"OK".equals(outcome)) {
            throw refusal(outcome, cycle);
        }
        return (PromotionOffer) rows.getFirst()[1];
    }

    /** Records the use on the invoice just raised, or moves it from the invoice that one replaced. */
    @Transactional(propagation = Propagation.MANDATORY)
    void redeem(String code, UUID invoiceId, UUID carriedFrom) {
        String outcome = jdbc.queryForObject("SELECT control_center.promotion_redeem(?, ?, ?)", String.class, code,
                invoiceId, carriedFrom);
        if (!"OK".equals(outcome)) {
            throw refusal(outcome, null);
        }
    }

    private static BusinessRuleException refusal(String outcome, Subscription.Cycle cycle) {
        return new BusinessRuleException(switch (outcome) {
            case "PAUSED" -> "That code cannot be used just now.";
            case "NOT_STARTED" -> "That code cannot be used yet.";
            case "EXPIRED" -> "That code has expired.";
            case "ALREADY_USED" -> "Your organisation has already used that code.";
            case "USED_UP" -> "That code has been used as many times as it allows.";
            case "PLAN" -> "That code is not for this plan.";
            case "CYCLE" -> "That code is not for " + (cycle == Subscription.Cycle.ANNUAL ? "annual" : "monthly")
                    + " billing.";
            case "INVOICE" -> "The invoice no longer matches that code. Choose the plan again.";
            default -> "We do not know that code. Check it and try again.";
        });
    }

    private static <T> List<T> list(Array array, Class<T> type) throws SQLException {
        return array == null ? null : Arrays.stream((Object[]) array.getArray()).map(type::cast).toList();
    }

    private static java.time.LocalDate date(Date value) {
        return value == null ? null : value.toLocalDate();
    }
}
