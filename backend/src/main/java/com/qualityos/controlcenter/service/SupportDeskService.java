package com.qualityos.controlcenter.service;

import com.qualityos.common.config.CorrelationIdFilter;
import com.qualityos.common.exception.BusinessRuleException;
import com.qualityos.common.exception.ConflictException;
import com.qualityos.common.exception.ErrorCode;
import com.qualityos.common.exception.QualityOsException;
import com.qualityos.common.exception.ResourceNotFoundException;
import com.qualityos.common.response.PageResponse;
import com.qualityos.controlcenter.dto.SupportDtos.Activity;
import com.qualityos.controlcenter.dto.SupportDtos.Assignee;
import com.qualityos.controlcenter.dto.SupportDtos.Category;
import com.qualityos.controlcenter.dto.SupportDtos.Holiday;
import com.qualityos.controlcenter.dto.SupportDtos.HolidayRequest;
import com.qualityos.controlcenter.dto.SupportDtos.HoursRequest;
import com.qualityos.controlcenter.dto.SupportDtos.Sla;
import com.qualityos.controlcenter.dto.SupportDtos.SlaPolicy;
import com.qualityos.controlcenter.dto.SupportDtos.SlaPolicyRequest;
import com.qualityos.controlcenter.dto.SupportDtos.Ticket;
import com.qualityos.controlcenter.dto.SupportDtos.TicketEntry;
import com.qualityos.controlcenter.dto.SupportDtos.TicketRating;
import com.qualityos.controlcenter.dto.SupportDtos.TriageRequest;
import com.qualityos.controlcenter.dto.SupportDtos.WorkingDay;
import com.qualityos.subscription.service.PlatformStepUp;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * The support desk beside customers' tickets: triage, who has each ticket, and the service level clocks. The database
 * keeps the clocks and checks every permission; this turns its answers into responses.
 */
@Service
public class SupportDeskService {

    private final JdbcTemplate jdbc;
    private final JsonMapper json;
    private final PlatformStepUp stepUp;
    private final TransactionTemplate tx;

    SupportDeskService(JdbcTemplate jdbc, JsonMapper json, PlatformStepUp stepUp,
            PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.json = json;
        this.stepUp = stepUp;
        this.tx = new TransactionTemplate(transactionManager);
    }

    public PageResponse<TicketEntry> tickets(String view, String search, String status, String priority, String category,
            boolean breached, UUID tenant, int page, int size) {
        List<Long> total = new ArrayList<>();
        List<TicketEntry> items = tx.execute(state -> jdbc.query(
                "SELECT * FROM control_center.support_ticket_page(?, ?, ?, ?, ?, ?, ?, ?, ?)", (rows, row) -> {
                    total.add(rows.getLong("total"));
                    return new TicketEntry(uuid(rows, "id"), rows.getString("number"), uuid(rows, "tenant_id"),
                            rows.getString("organisation"), rows.getString("subject"), rows.getString("status"),
                            rows.getBoolean("raised_by_customer"), rows.getString("category"),
                            rows.getString("category_name"), rows.getString("priority"), rows.getString("severity"),
                            rows.getBoolean("triaged"), uuid(rows, "assignee_id"), rows.getString("assignee_name"),
                            sla(rows), instant(rows, "updated_at"));
                }, view, search, status, priority, category, breached, tenant, size,
                (int) Math.min((long) page * size, Integer.MAX_VALUE)));
        long count = total.isEmpty() ? 0 : total.getFirst();
        return new PageResponse<>(items, page, size, count, (int) Math.ceil((double) count / size));
    }

    public Ticket ticket(UUID id) {
        List<Ticket> found = tx.execute(state -> jdbc.query("SELECT * FROM control_center.support_ticket_get(?)",
                (rows, row) -> new Ticket(uuid(rows, "id"), rows.getString("number"), uuid(rows, "tenant_id"),
                        rows.getString("organisation"), rows.getString("subject"), rows.getString("status"),
                        rows.getBoolean("raised_by_customer"), rows.getString("opened_by"), rows.getString("category"),
                        rows.getString("category_name"), rows.getString("priority"), rows.getString("severity"),
                        rows.getBoolean("triaged"), uuid(rows, "assignee_id"), rows.getString("assignee_name"), sla(rows),
                        instant(rows, "created_at"), instant(rows, "updated_at"), rows.getLong("ticket_version"),
                        rows.getLong("details_version")), id));
        if (found.isEmpty()) {
            throw new ResourceNotFoundException("Ticket", id.toString());
        }
        return found.getFirst();
    }

    public List<Activity> activity(UUID id) {
        ticket(id);
        return tx.execute(state -> jdbc.query("SELECT * FROM control_center.support_ticket_activity(?)", (rows, row) ->
                new Activity(rows.getString("kind"), rows.getString("actor"),
                        json.readValue(rows.getString("detail"), Map.class), instant(rows, "created_at")), id));
    }

    /** The customer's rating, or null when there is none. */
    public TicketRating rating(UUID id) {
        ticket(id);
        List<TicketRating> found = tx.execute(state -> jdbc.query(
                "SELECT * FROM control_center.support_ticket_rating(?)", (rows, row) -> new TicketRating(
                        rows.getInt("score"), rows.getString("comment"), rows.getString("rated_by"),
                        instant(rows, "rated_at"), instant(rows, "changed_at")), id));
        return found == null || found.isEmpty() ? null : found.getFirst();
    }

    public List<Category> categories() {
        return tx.execute(state -> jdbc.query("SELECT * FROM control_center.support_categories()", (rows, row) ->
                new Category(rows.getString("code"), rows.getString("name"))));
    }

    public List<Assignee> assignees() {
        return tx.execute(state -> jdbc.query("SELECT * FROM control_center.support_assignees()", (rows, row) ->
                new Assignee(uuid(rows, "id"), rows.getString("full_name"), rows.getLong("open_tickets"),
                        rows.getBoolean("me"))));
    }

    public Ticket triage(UUID id, TriageRequest request) {
        answer(tx.execute(state -> jdbc.queryForObject("SELECT control_center.support_ticket_triage(?, ?, ?, ?, ?)",
                String.class, id, request.version(), request.category(), request.priority(), request.severity())));
        return ticket(id);
    }

    public Ticket assign(UUID id, UUID employee) {
        answer(tx.execute(state -> jdbc.queryForObject("SELECT control_center.support_ticket_assign(?, ?)", String.class,
                id, employee)));
        return ticket(id);
    }

    /** For the service level job. */
    public int recordBreaches() {
        Integer missed = tx.execute(state -> jdbc.queryForObject("SELECT control_center.sla_breaches_due()", Integer.class));
        return missed == null ? 0 : missed;
    }

    public List<SlaPolicy> policies() {
        return tx.execute(state -> jdbc.query("SELECT * FROM control_center.sla_policy_list()", (rows, row) ->
                new SlaPolicy(rows.getString("priority"), rows.getInt("first_response_minutes"),
                        rows.getInt("resolution_minutes"), rows.getInt("warn_percent"),
                        rows.getObject("escalate_after_minutes", Integer.class),
                        rows.getObject("escalate_again_hours", Integer.class), rows.getLong("version"),
                        instant(rows, "updated_at"))));
    }

    public List<SlaPolicy> changePolicy(String priority, SlaPolicyRequest request, String address) {
        stepUp.require();
        answer(tx.execute(state -> jdbc.queryForObject("SELECT control_center.sla_policy_save(?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                String.class, priority, request.version(), request.firstResponseMinutes(), request.resolutionMinutes(),
                request.warnPercent(), request.escalateAfterMinutes(), request.escalateAgainHours(), request.reason(), address, MDC.get(CorrelationIdFilter.MDC_KEY))));
        return policies();
    }

    public List<WorkingDay> hours() {
        return tx.execute(state -> jdbc.query("SELECT * FROM control_center.support_hours_list()", (rows, row) ->
                new WorkingDay(rows.getInt("weekday"), rows.getTime("opens").toLocalTime(),
                        rows.getTime("closes").toLocalTime())));
    }

    public List<WorkingDay> changeHours(HoursRequest request, String address) {
        stepUp.require();
        String days = json.writeValueAsString(request.days().stream().map(day -> Map.of("weekday", day.weekday(),
                "opens", day.opens().toString(), "closes", day.closes().toString())).toList());
        answer(tx.execute(state -> jdbc.queryForObject("SELECT control_center.support_hours_save(?::jsonb, ?, ?, ?)",
                String.class, days, request.reason(), address, MDC.get(CorrelationIdFilter.MDC_KEY))));
        return hours();
    }

    public List<Holiday> holidays() {
        return tx.execute(state -> jdbc.query("SELECT * FROM control_center.support_holiday_list()", (rows, row) ->
                new Holiday(rows.getObject("holiday_on", LocalDate.class), rows.getString("name"))));
    }

    public List<Holiday> addHoliday(HolidayRequest request, String address) {
        stepUp.require();
        answer(tx.execute(state -> jdbc.queryForObject("SELECT control_center.support_holiday_add(?, ?, ?, ?, ?)",
                String.class, request.date(), request.name(), request.reason(), address,
                MDC.get(CorrelationIdFilter.MDC_KEY))));
        return holidays();
    }

    public void removeHoliday(LocalDate date, String reason, String address) {
        stepUp.require();
        answer(tx.execute(state -> jdbc.queryForObject("SELECT control_center.support_holiday_remove(?, ?, ?, ?)",
                String.class, date, reason, address, MDC.get(CorrelationIdFilter.MDC_KEY))));
    }

    private static void answer(String outcome) {
        RuntimeException refusal = switch (outcome) {
            case "OK" -> null;
            case "NOT_FOUND" -> new ResourceNotFoundException("Ticket or setting", "");
            case "CLOSED" -> new BusinessRuleException("This ticket is closed. A closed ticket stays as it is.");
            case "STALE" -> new ConflictException("Someone else changed this while you were working on it. "
                    + "Nothing of theirs or yours was saved over: reload to see their change, then make yours again.");
            case "NOT_YOURS" -> new QualityOsException(ErrorCode.FORBIDDEN,
                    "You may take a ticket nobody has, or give up your own. Giving tickets to others is for support leads.");
            case "NOT_SUPPORT" -> new BusinessRuleException("Choose someone who works on support tickets.");
            case "UNKNOWN_CATEGORY" -> new BusinessRuleException("Choose one of the categories offered.");
            case "LEVEL" -> new BusinessRuleException("Choose a priority and a severity from those offered.");
            case "TARGET" -> new BusinessRuleException("Targets are 15 minutes to 50 working days.");
            case "ORDER" -> new BusinessRuleException("The first response cannot be due after the resolution.");
            case "THRESHOLD" -> new BusinessRuleException(
                    "Warn at 50 to 95%, escalate up to 50 working days after a miss, and again after 1 to 720 hours.");
            case "NO_DAYS" -> new BusinessRuleException("Support must work at least one day a week.");
            case "HOURS" -> new BusinessRuleException("Each day needs its own row, and must close after it opens.");
            case "DUPLICATE" -> new ConflictException("That day is already a holiday.");
            default -> new IllegalStateException("Unexpected answer " + outcome);
        };
        if (refusal != null) {
            throw refusal;
        }
    }

    private static Sla sla(ResultSet rows) throws SQLException {
        return new Sla(instant(rows, "first_response_due"), instant(rows, "first_responded_at"),
                rows.getBoolean("first_response_breached"), instant(rows, "resolution_due"), instant(rows, "resolved_at"),
                rows.getBoolean("resolution_breached"), rows.getBoolean("paused"));
    }

    private static UUID uuid(ResultSet rows, String column) throws SQLException {
        return rows.getObject(column, UUID.class);
    }

    private static Instant instant(ResultSet rows, String column) throws SQLException {
        Timestamp value = rows.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
