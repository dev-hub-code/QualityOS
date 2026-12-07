package com.qualityos.controlcenter.service;

import com.qualityos.common.config.CorrelationIdFilter;
import com.qualityos.common.exception.BusinessRuleException;
import com.qualityos.common.exception.ConflictException;
import com.qualityos.common.exception.ErrorCode;
import com.qualityos.common.exception.QualityOsException;
import com.qualityos.common.exception.ResourceNotFoundException;
import com.qualityos.common.response.PageResponse;
import com.qualityos.controlcenter.dto.SecurityDtos.AccessReview;
import com.qualityos.controlcenter.dto.SecurityDtos.AccessReviewDetail;
import com.qualityos.controlcenter.dto.SecurityDtos.AccessReviewItem;
import com.qualityos.controlcenter.dto.SecurityDtos.Activity;
import com.qualityos.controlcenter.dto.SecurityDtos.ChangeIncidentRequest;
import com.qualityos.controlcenter.dto.SecurityDtos.ChangeVulnerabilityRequest;
import com.qualityos.controlcenter.dto.SecurityDtos.DecideItemRequest;
import com.qualityos.controlcenter.dto.SecurityDtos.Incident;
import com.qualityos.controlcenter.dto.SecurityDtos.IncidentDetail;
import com.qualityos.controlcenter.dto.SecurityDtos.Policy;
import com.qualityos.controlcenter.dto.SecurityDtos.PolicyRequest;
import com.qualityos.controlcenter.dto.SecurityDtos.RecordVulnerabilityRequest;
import com.qualityos.controlcenter.dto.SecurityDtos.ReportIncidentRequest;
import com.qualityos.controlcenter.dto.SecurityDtos.RiskExceptionAsked;
import com.qualityos.controlcenter.dto.SecurityDtos.RiskExceptionRequest;
import com.qualityos.controlcenter.dto.SecurityDtos.SecurityPerson;
import com.qualityos.controlcenter.dto.SecurityDtos.StartReviewRequest;
import com.qualityos.controlcenter.dto.SecurityDtos.Vulnerability;
import com.qualityos.controlcenter.dto.SecurityDtos.VulnerabilityDetail;
import com.qualityos.subscription.service.PlatformStepUp;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Security's incidents, vulnerabilities and access reviews. The database decides who reads and changes what, and
 * refuses anyone reviewing their own access; this turns its answers into responses.
 */
@Service
public class SecurityService {

    private static final RowMapper<Incident> INCIDENT = (rows, row) -> new Incident(uuid(rows, "id"),
            rows.getString("number"), rows.getString("title"), rows.getString("description"), rows.getString("category"),
            rows.getString("severity"), rows.getString("status"), uuid(rows, "organisation_id"),
            rows.getString("organisation"), instant(rows, "detected_at"), instant(rows, "contained_at"),
            instant(rows, "resolved_at"), instant(rows, "closed_at"), rows.getString("root_cause"),
            rows.getString("lessons"), uuid(rows, "reported_by"), rows.getString("reported_by_name"),
            uuid(rows, "owner_id"), rows.getString("owner_name"), instant(rows, "created_at"),
            instant(rows, "updated_at"), rows.getLong("version"));

    private static final RowMapper<Vulnerability> VULNERABILITY = (rows, row) -> new Vulnerability(uuid(rows, "id"),
            rows.getString("number"), rows.getString("title"), rows.getString("description"), rows.getString("severity"),
            rows.getBigDecimal("cvss"), rows.getString("asset"), rows.getString("source"), rows.getString("status"),
            date(rows, "found_on"), date(rows, "due_on"), rows.getBoolean("overdue"), instant(rows, "fixed_at"),
            rows.getString("fix_note"), uuid(rows, "owner_id"), rows.getString("owner_name"),
            rows.getString("reported_by_name"), rows.getString("exception_status"), date(rows, "exception_expires_on"),
            instant(rows, "created_at"), rows.getLong("version"));

    private static final RowMapper<AccessReview> REVIEW = (rows, row) -> new AccessReview(uuid(rows, "id"),
            rows.getString("number"), rows.getString("name"), rows.getString("status"), date(rows, "due_on"),
            rows.getString("started_by"), instant(rows, "started_at"), instant(rows, "closed_at"), rows.getLong("items"),
            rows.getLong("decided"), rows.getLong("revoked"));

    private final JdbcTemplate jdbc;
    private final PlatformStepUp stepUp;
    private final TransactionTemplate tx;

    SecurityService(JdbcTemplate jdbc, PlatformStepUp stepUp, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.stepUp = stepUp;
        this.tx = new TransactionTemplate(transactionManager);
    }

    public List<SecurityPerson> people() {
        return tx.execute(state -> jdbc.query("SELECT * FROM control_center.security_people()", (rows, row) ->
                new SecurityPerson(uuid(rows, "id"), rows.getString("full_name"), rows.getBoolean("me"))));
    }

    // Incidents

    public PageResponse<Incident> incidents(String view, String status, String severity, String search, int page,
            int size) {
        List<Long> total = new ArrayList<>();
        List<Incident> items = tx.execute(state -> jdbc.query(
                "SELECT * FROM control_center.incident_page(?, ?, ?, ?, ?, ?)", (rows, row) -> {
                    total.add(rows.getLong("total"));
                    return INCIDENT.mapRow(rows, row);
                }, view, status, severity, search, size, offset(page, size)));
        return page(items, total, page, size);
    }

    public IncidentDetail incident(UUID id) {
        return tx.execute(state -> {
            boolean[] mine = new boolean[1];
            Incident incident = jdbc.query("SELECT * FROM control_center.incident_get(?)", (rows, row) -> {
                mine[0] = rows.getBoolean("mine");
                return INCIDENT.mapRow(rows, row);
            }, id).stream().findFirst().orElseThrow(() -> new ResourceNotFoundException("Incident", id.toString()));
            List<Activity> activity = jdbc.query("SELECT * FROM control_center.incident_activity_of(?)", (rows, row) ->
                    new Activity(rows.getString("kind"), rows.getString("body"), rows.getString("actor"),
                            instant(rows, "created_at")), id);
            return new IncidentDetail(incident, activity, mine[0]);
        });
    }

    public IncidentDetail report(ReportIncidentRequest request) {
        String id = call("SELECT control_center.incident_report(?, ?, ?, ?, ?, ?)", request.title(),
                request.description(), request.category(), request.severity(), request.organisationId(),
                request.detectedAt() == null ? null : Timestamp.from(request.detectedAt()));
        return incident(UUID.fromString(id));
    }

    public IncidentDetail change(UUID id, ChangeIncidentRequest request) {
        call("SELECT control_center.incident_change(?, ?, ?, ?, ?, ?)", id, request.version(), request.severity(),
                request.status(), request.rootCause(), request.lessons());
        return incident(id);
    }

    public IncidentDetail note(UUID id, String body) {
        call("SELECT control_center.incident_note(?, ?)", id, body);
        return incident(id);
    }

    public IncidentDetail assignIncident(UUID id, UUID owner) {
        call("SELECT control_center.security_assign('INCIDENT', ?, ?)", id, owner);
        return incident(id);
    }

    // Vulnerabilities

    public PageResponse<Vulnerability> vulnerabilities(String view, String severity, String search, int page, int size) {
        List<Long> total = new ArrayList<>();
        List<Vulnerability> items = tx.execute(state -> jdbc.query(
                "SELECT * FROM control_center.vulnerability_page(?, ?, ?, ?, ?)", (rows, row) -> {
                    total.add(rows.getLong("total"));
                    return VULNERABILITY.mapRow(rows, row);
                }, view, severity, search, size, offset(page, size)));
        return page(items, total, page, size);
    }

    public VulnerabilityDetail vulnerability(UUID id) {
        return tx.execute(state -> {
            Vulnerability vulnerability = jdbc.query("SELECT * FROM control_center.vulnerability_get(?)", VULNERABILITY, id)
                    .stream().findFirst().orElseThrow(() -> new ResourceNotFoundException("Vulnerability", id.toString()));
            List<Activity> activity = jdbc.query("SELECT * FROM control_center.vulnerability_activity_of(?)",
                    (rows, row) -> new Activity("NOTE", rows.getString("body"), rows.getString("actor"),
                            instant(rows, "created_at")), id);
            return new VulnerabilityDetail(vulnerability, activity);
        });
    }

    public VulnerabilityDetail record(RecordVulnerabilityRequest request) {
        String id = call("SELECT control_center.vulnerability_record(?, ?, ?, ?, ?, ?, ?)", request.title(),
                request.description(), request.severity(), request.cvss(), request.asset(), request.source(),
                request.foundOn());
        return vulnerability(UUID.fromString(id));
    }

    public VulnerabilityDetail change(UUID id, ChangeVulnerabilityRequest request) {
        call("SELECT control_center.vulnerability_change(?, ?, ?, ?, ?, ?)", id, request.version(), request.severity(),
                request.cvss(), request.status(), request.note());
        return vulnerability(id);
    }

    public VulnerabilityDetail assignVulnerability(UUID id, UUID owner) {
        call("SELECT control_center.security_assign('VULNERABILITY', ?, ?)", id, owner);
        return vulnerability(id);
    }

    public RiskExceptionAsked askRiskException(UUID id, RiskExceptionRequest request) {
        return new RiskExceptionAsked(UUID.fromString(call("SELECT control_center.risk_exception_ask(?, ?, ?)", id,
                request.expiresOn(), request.reason())));
    }

    /** Lapses accepted risks past their date and tells each missed deadline once. */
    public int sweep() {
        Integer done = tx.execute(state -> jdbc.queryForObject("SELECT control_center.vulnerability_sweep()", Integer.class));
        return done == null ? 0 : done;
    }

    public List<Policy> policies() {
        return tx.execute(state -> jdbc.query("SELECT * FROM control_center.vulnerability_policy_list()", (rows, row) ->
                new Policy(rows.getString("severity"), rows.getInt("fix_days"), rows.getLong("version"))));
    }

    public List<Policy> policy(String severity, PolicyRequest request, String address) {
        stepUp.require();
        call("SELECT control_center.vulnerability_policy_save(?, ?, ?, ?, ?, ?)", severity, request.version(),
                request.fixDays(), request.reason(), address, correlation());
        return policies();
    }

    // Access reviews

    public List<AccessReview> reviews() {
        return tx.execute(state -> jdbc.query("SELECT * FROM control_center.access_review_list()", REVIEW));
    }

    public AccessReviewDetail review(UUID id) {
        return tx.execute(state -> {
            AccessReview review = jdbc.query("SELECT * FROM control_center.access_review_list() WHERE id = ?", REVIEW, id)
                    .stream().findFirst().orElseThrow(() -> new ResourceNotFoundException("Access review", id.toString()));
            List<AccessReviewItem> items = jdbc.query("SELECT * FROM control_center.access_review_items_of(?)",
                    (rows, row) -> new AccessReviewItem(uuid(rows, "id"), uuid(rows, "employee_id"),
                            rows.getString("employee_name"), rows.getString("department"), rows.getString("role_code"),
                            rows.getString("role_name"), rows.getString("scope"), instant(rows, "granted_at"),
                            rows.getString("decision"), rows.getString("note"), rows.getString("decided_by"),
                            instant(rows, "decided_at"), rows.getBoolean("decidable"), rows.getBoolean("revocable")), id);
            return new AccessReviewDetail(review, items);
        });
    }

    public AccessReviewDetail start(StartReviewRequest request) {
        return review(UUID.fromString(call("SELECT control_center.access_review_start(?, ?)", request.name(),
                request.dueOn())));
    }

    /** Revoking ends a role at once, so it asks for the password again. */
    public void decide(UUID item, DecideItemRequest request, String address) {
        if ("REVOKE".equals(request.decision())) {
            stepUp.require();
        }
        call("SELECT control_center.access_review_decide(?, ?, ?, ?, ?)", item, request.decision(), request.note(),
                address, correlation());
    }

    public AccessReviewDetail close(UUID id) {
        call("SELECT control_center.access_review_close(?)", id);
        return review(id);
    }

    private String call(String sql, Object... arguments) {
        String outcome = tx.execute(state -> jdbc.queryForObject(sql, String.class, arguments));
        RuntimeException refusal = switch (outcome) {
            case "NOT_FOUND" -> new ResourceNotFoundException("Record", "");
            case "STALE" -> new ConflictException("Someone else changed this while you were working on it. "
                    + "Nothing of theirs or yours was saved over: reload to see their change, then make yours again.");
            case "DUPLICATE" -> new ConflictException("A risk exception is already asked for or holding for this.");
            case "ALREADY_OPEN" -> new ConflictException("An access review is already open. Close it first.");
            case "NOT_YOURS" -> new QualityOsException(ErrorCode.FORBIDDEN,
                    "Only whoever manages security closes incidents or gives work to others.");
            case "READ_ONLY" -> new QualityOsException(ErrorCode.FORBIDDEN, "Only security and whoever reported it add notes.");
            case "OWN_ACCESS" -> new QualityOsException(ErrorCode.FORBIDDEN, "Nobody reviews their own access.");
            case "BEYOND_YOURS" -> new QualityOsException(ErrorCode.FORBIDDEN,
                    "You can only revoke a role whose permissions you hold yourself. Keep it, or leave it to someone who can.");
            case "TITLE" -> new BusinessRuleException("Give it a title.");
            case "DESCRIPTION" -> new BusinessRuleException("Say what happened.");
            case "CATEGORY" -> new BusinessRuleException("Choose what kind of incident this is.");
            case "SEVERITY" -> new BusinessRuleException("Choose a severity.");
            case "STATUS" -> new BusinessRuleException(
                    "That status cannot be set here. An accepted risk comes only from an approved exception.");
            case "UNKNOWN_ORGANISATION" -> new BusinessRuleException("That organisation does not exist.");
            case "FUTURE" -> new BusinessRuleException("That has not happened yet.");
            case "CLOSED" -> new BusinessRuleException("This incident is closed.");
            case "ROOT_CAUSE" -> new BusinessRuleException("Say what caused it before closing it.");
            case "BODY" -> new BusinessRuleException("Write something.");
            case "NOT_SECURITY" -> new BusinessRuleException("Only someone in security can have it.");
            case "CVSS" -> new BusinessRuleException("A CVSS score is from 0 to 10.");
            case "ASSET" -> new BusinessRuleException("Say what is affected.");
            case "SOURCE" -> new BusinessRuleException("Say how it was found.");
            case "NOTE", "REASON" -> new BusinessRuleException("Say why.");
            case "NOT_OPEN" -> new BusinessRuleException("Only an open vulnerability can have its risk accepted.");
            case "EXPIRY" -> new BusinessRuleException("An accepted risk lapses after today and within a year.");
            case "UNKNOWN_RULE" -> new BusinessRuleException("Risk exceptions are switched off.");
            case "DAYS" -> new BusinessRuleException("A deadline is from 1 to 365 days.");
            case "ORDER" -> new BusinessRuleException(
                    "A more severe vulnerability cannot have longer to fix than a less severe one.");
            case "NAME" -> new BusinessRuleException("Give the review a name.");
            case "DUE" -> new BusinessRuleException("A review cannot be due before today.");
            case "DECIDED" -> new BusinessRuleException("This line is already decided.");
            case "DECISION" -> new BusinessRuleException("Keep or revoke it.");
            case "UNDECIDED" -> new BusinessRuleException("Every line is kept or revoked before the review closes.");
            default -> null;
        };
        if (refusal != null) {
            throw refusal;
        }
        return outcome;
    }

    private static <T> PageResponse<T> page(List<T> items, List<Long> total, int page, int size) {
        long count = total.isEmpty() ? 0 : total.getFirst();
        return new PageResponse<>(items, page, size, count, (int) Math.ceil((double) count / size));
    }

    private static int offset(int page, int size) {
        return (int) Math.min((long) page * size, Integer.MAX_VALUE);
    }

    private static String correlation() {
        return MDC.get(CorrelationIdFilter.MDC_KEY);
    }

    private static UUID uuid(ResultSet rows, String column) throws SQLException {
        return rows.getObject(column, UUID.class);
    }

    private static Instant instant(ResultSet rows, String column) throws SQLException {
        Timestamp value = rows.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    private static LocalDate date(ResultSet rows, String column) throws SQLException {
        Date value = rows.getDate(column);
        return value == null ? null : value.toLocalDate();
    }
}
