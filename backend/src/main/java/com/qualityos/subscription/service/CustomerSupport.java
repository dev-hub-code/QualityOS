package com.qualityos.subscription.service;

import com.qualityos.common.audit.AuditService;
import com.qualityos.common.exception.BusinessRuleException;
import com.qualityos.common.exception.ResourceNotFoundException;
import com.qualityos.subscription.dto.CustomerSupportDtos.CustomerTicket;
import com.qualityos.subscription.dto.CustomerSupportDtos.Rating;
import com.qualityos.subscription.dto.CustomerSupportDtos.SupportMessage;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Support requests raised by an organisation's own members. A member follows the requests they raised; someone who
 * manages the organisation follows all of its requests. Support's internal notes never reach them.
 */
@Service
public class CustomerSupport {

    private static final String ENTITY = "SupportTicket";

    private final JdbcTemplate jdbc;
    private final AuditService audit;

    CustomerSupport(JdbcTemplate jdbc, AuditService audit) {
        this.jdbc = jdbc;
        this.audit = audit;
    }

    @Transactional
    public UUID raise(String subject, String message) {
        UUID ticket = jdbc.queryForObject(
                "SELECT customer_support_open(?, ?)", UUID.class, subject.trim(), message.trim());
        audit.record("SUPPORT_TICKET_RAISED", ENTITY, ticket, null, Map.of("subject", subject.trim()));
        return ticket;
    }

    @Transactional(readOnly = true)
    public List<CustomerTicket> tickets(boolean all) {
        return jdbc.query("SELECT * FROM customer_support_tickets(?)", (rows, row) -> new CustomerTicket(
                rows.getObject("id", UUID.class), rows.getString("subject"), rows.getString("status"),
                rows.getString("opened_by"), rows.getTimestamp("created_at").toInstant(),
                rows.getTimestamp("updated_at").toInstant()), all);
    }

    @Transactional(readOnly = true)
    public CustomerTicket ticket(UUID id, boolean all) {
        return tickets(all).stream().filter(ticket -> ticket.id().equals(id)).findFirst()
                .orElseThrow(() -> new ResourceNotFoundException(ENTITY, id.toString()));
    }

    @Transactional(readOnly = true)
    public List<SupportMessage> messages(UUID id, boolean all) {
        ticket(id, all);
        return jdbc.query("SELECT * FROM customer_support_messages(?, ?)", (rows, row) -> new SupportMessage(
                rows.getObject("id", UUID.class), rows.getString("author"), rows.getBoolean("from_support"),
                rows.getString("body"), rows.getTimestamp("created_at").toInstant()), id, all);
    }

    @Transactional
    public void reply(UUID id, String body, boolean all) {
        String outcome = jdbc.queryForObject(
                "SELECT customer_support_reply(?, ?, ?)", String.class, id, body.trim(), all);
        switch (outcome) {
            case "NOT_FOUND" -> throw new ResourceNotFoundException(ENTITY, id.toString());
            case "CLOSED" -> throw new BusinessRuleException("This request is closed. Raise a new one instead.");
            default -> audit.record("SUPPORT_TICKET_REPLIED", ENTITY, id);
        }
    }

    /** How long after a request was resolved its rating may be given or changed. */
    public static final Duration RATING_WINDOW = Duration.ofDays(14);

    @Transactional(readOnly = true)
    public Rating rating(UUID id, boolean all) {
        List<Rating> found = jdbc.query("SELECT * FROM customer_support_rating(?, ?)", (rows, row) -> {
            boolean resolved = List.of("RESOLVED", "CLOSED").contains(rows.getString("status"));
            java.sql.Timestamp resolvedAt = rows.getTimestamp("resolved_at");
            Instant until = resolved && resolvedAt != null ? resolvedAt.toInstant().plus(RATING_WINDOW) : null;
            java.sql.Timestamp ratedAt = rows.getTimestamp("rated_at");
            return new Rating((Integer) rows.getObject("score", Integer.class), rows.getString("comment"),
                    ratedAt == null ? null : ratedAt.toInstant(), until,
                    until != null && Instant.now().isBefore(until));
        }, id, all);
        if (found.isEmpty()) {
            throw new ResourceNotFoundException(ENTITY, id.toString());
        }
        return found.getFirst();
    }

    @Transactional
    public Rating rate(UUID id, int score, String comment, boolean all) {
        String outcome = jdbc.queryForObject("SELECT customer_support_rate(?, ?, ?, ?)", String.class, id, score,
                comment == null ? null : comment.trim(), all);
        switch (outcome) {
            case "NOT_FOUND" -> throw new ResourceNotFoundException(ENTITY, id.toString());
            case "NOT_RESOLVED" -> throw new BusinessRuleException("A request can be rated once it is resolved.");
            case "TOO_LATE" -> throw new BusinessRuleException(
                    "A rating can be given or changed for 14 days after the request was resolved.");
            default -> {
                Map<String, Object> change = new HashMap<>();
                change.put("score", score);
                audit.record("SUPPORT_TICKET_RATED", ENTITY, id, null, change);
            }
        }
        return rating(id, all);
    }
}
