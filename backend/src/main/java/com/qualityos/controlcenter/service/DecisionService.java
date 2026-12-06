package com.qualityos.controlcenter.service;

import com.qualityos.common.config.CorrelationIdFilter;
import com.qualityos.common.event.ApprovalDecided;
import com.qualityos.common.exception.BusinessRuleException;
import com.qualityos.common.exception.ConflictException;
import com.qualityos.common.exception.ErrorCode;
import com.qualityos.common.exception.QualityOsException;
import com.qualityos.common.exception.ResourceNotFoundException;
import com.qualityos.common.response.PageResponse;
import com.qualityos.common.security.Permissions;
import com.qualityos.controlcenter.dto.DecisionDtos.Action;
import com.qualityos.controlcenter.dto.DecisionDtos.Approval;
import com.qualityos.controlcenter.dto.DecisionDtos.ApprovalEntry;
import com.qualityos.controlcenter.dto.DecisionDtos.ApprovalEscalation;
import com.qualityos.controlcenter.dto.DecisionDtos.ApprovalRule;
import com.qualityos.controlcenter.dto.DecisionDtos.ApproverPermission;
import com.qualityos.controlcenter.dto.DecisionDtos.ChangeApprovalRuleRequest;
import com.qualityos.controlcenter.dto.DecisionDtos.ChangeEscalationRuleRequest;
import com.qualityos.controlcenter.dto.DecisionDtos.CreateApprovalRequest;
import com.qualityos.controlcenter.dto.DecisionDtos.CreateApprovalRuleRequest;
import com.qualityos.controlcenter.dto.DecisionDtos.CreateEscalationRuleRequest;
import com.qualityos.controlcenter.dto.DecisionDtos.Escalation;
import com.qualityos.controlcenter.dto.DecisionDtos.EscalationRule;
import com.qualityos.subscription.service.PlatformStepUp;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Approvals and escalations. Who may see and decide what is the database's to decide; this turns its answers into replies. */
@Service
public class DecisionService {

    private final JdbcTemplate jdbc;
    private final JsonMapper json;
    private final PlatformStepUp stepUp;
    private final TransactionTemplate tx;
    private final ApplicationEventPublisher events;

    DecisionService(JdbcTemplate jdbc, JsonMapper json, PlatformStepUp stepUp, PlatformTransactionManager transactionManager,
            ApplicationEventPublisher events) {
        this.events = events;
        this.jdbc = jdbc;
        this.json = json;
        this.stepUp = stepUp;
        this.tx = new TransactionTemplate(transactionManager);
    }

    public PageResponse<ApprovalEntry> approvals(String view, String search, String status, int page, int size) {
        List<Long> total = new ArrayList<>();
        List<ApprovalEntry> items = tx.execute(state -> jdbc.query(
                "SELECT * FROM control_center.approval_page(?, ?, ?, ?, ?)", (rows, row) -> {
                    total.add(rows.getLong("total"));
                    return new ApprovalEntry(uuid(rows, "id"), rows.getString("number"), rows.getString("title"),
                            rows.getString("rule_name"), rows.getString("status"), rows.getString("department_name"),
                            rows.getString("team_name"), rows.getString("requested_by_name"), rows.getInt("approvals"),
                            rows.getInt("approvals_needed"), instant(rows, "created_at"), instant(rows, "decided_at"));
                }, view, search == null || search.isBlank() ? null : search.trim(), status, size,
                (int) Math.min((long) page * size, Integer.MAX_VALUE)));
        long count = total.isEmpty() ? 0 : total.getFirst();
        return new PageResponse<>(items, page, size, count, (int) Math.ceil((double) count / size));
    }

    public Approval approval(UUID id) {
        return tx.execute(state -> jdbc.query("SELECT * FROM control_center.approval_get(?)", (rows, row) -> new Approval(
                uuid(rows, "id"), rows.getString("number"), rows.getString("title"), rows.getString("details"),
                uuid(rows, "rule_id"), rows.getString("rule_name"), rows.getString("approver_permission"),
                rows.getInt("approvals_needed"), rows.getBoolean("self_approval"), rows.getString("status"),
                uuid(rows, "department_id"), rows.getString("department_name"), uuid(rows, "team_id"),
                rows.getString("team_name"), uuid(rows, "requested_by"), rows.getString("requested_by_name"),
                instant(rows, "created_at"), instant(rows, "decided_at"), rows.getString("access"),
                rows.getBoolean("may_decide"), rows.getBoolean("may_withdraw"),
                json.readValue(rows.getString("actions"), new TypeReference<List<Action>>() { }),
                json.readValue(rows.getString("escalations"), new TypeReference<List<ApprovalEscalation>>() { })), id))
                .stream().findFirst().orElseThrow(() -> new ResourceNotFoundException("Approval request", id.toString()));
    }

    public Approval create(CreateApprovalRequest request) {
        return approval(UUID.fromString(answer(tx.execute(state -> jdbc.queryForObject(
                "SELECT control_center.approval_create(?, ?, ?, ?, ?)", String.class, request.ruleId(), request.title(),
                request.details(), request.departmentId(), request.teamId())))));
    }

    /**
     * Approving what holds a refund, credit note or plan change carries it out at once, as the approver, so it asks for
     * the password again first.
     */
    public Approval decide(UUID id, String decision, String note) {
        if ("APPROVED".equals(decision) && Boolean.TRUE.equals(tx.execute(state -> jdbc.queryForObject(
                "SELECT control_center.held_action_waiting(?)", Boolean.class, id)))) {
            stepUp.require();
        }
        answer(tx.execute(state -> jdbc.queryForObject("SELECT control_center.approval_decide(?, ?, ?)", String.class,
                id, decision, note)));
        events.publishEvent(new ApprovalDecided(id));
        return approval(id);
    }

    public Approval withdraw(UUID id, String note) {
        answer(tx.execute(state -> jdbc.queryForObject("SELECT control_center.approval_withdraw(?, ?)", String.class,
                id, note)));
        return approval(id);
    }

    public List<ApprovalRule> approvalRules() {
        return tx.execute(state -> jdbc.query("SELECT * FROM control_center.approval_rule_list()", (rows, row) ->
                new ApprovalRule(uuid(rows, "id"), rows.getString("code"), rows.getString("name"),
                        rows.getString("description"), uuid(rows, "department_id"), rows.getString("department_name"),
                        rows.getString("approver_permission"), rows.getInt("approvals_needed"),
                        rows.getBoolean("self_approval"), rows.getBoolean("active"), rows.getLong("version"),
                        rows.getLong("requests"), rows.getBoolean("asked_directly"))));
    }

    public List<ApproverPermission> approverPermissions() {
        return tx.execute(state -> jdbc.query("SELECT * FROM control_center.approver_permissions()", (rows, row) ->
                new ApproverPermission(rows.getString("code"), rows.getString("area"), rows.getString("description"),
                        rows.getBoolean("scopable"))));
    }

    public ApprovalRule create(CreateApprovalRuleRequest request, String address) {
        return approvalRule(saveApprovalRule(null, null, request.code(), request.name(), request.description(),
                request.departmentId(), request.approverPermission(), request.approvalsNeeded(), Boolean.TRUE.equals(request.selfApproval()),
                true, request.reason(), address));
    }

    public ApprovalRule change(UUID id, ChangeApprovalRuleRequest request, String address) {
        return approvalRule(saveApprovalRule(id, request.version(), null, request.name(), request.description(),
                request.departmentId(), request.approverPermission(), request.approvalsNeeded(), Boolean.TRUE.equals(request.selfApproval()),
                request.active(), request.reason(), address));
    }

    private UUID saveApprovalRule(UUID id, Long version, String code, String name, String description, UUID department,
            String permission, int needed, boolean self, boolean active, String reason, String address) {
        stepUp.require();
        return UUID.fromString(answer(tx.execute(state -> jdbc.queryForObject(
                "SELECT control_center.approval_rule_save(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", String.class, id,
                version, code, name, description, department, permission, needed, self, active, reason, address,
                MDC.get(CorrelationIdFilter.MDC_KEY)))));
    }

    private ApprovalRule approvalRule(UUID id) {
        return approvalRules().stream().filter(rule -> rule.id().equals(id)).findFirst().orElseThrow();
    }

    public List<EscalationRule> escalationRules() {
        return tx.execute(state -> jdbc.query("SELECT * FROM control_center.escalation_rule_list()", (rows, row) ->
                new EscalationRule(uuid(rows, "id"), rows.getString("subject"), uuid(rows, "department_id"),
                        rows.getString("department_name"), rows.getInt("after_hours"),
                        rows.getObject("again_after_hours", Integer.class), rows.getBoolean("active"),
                        rows.getLong("version"), rows.getLong("escalations"))));
    }

    public EscalationRule create(CreateEscalationRuleRequest request, String address) {
        return escalationRule(saveEscalationRule(null, null, request.subject(), request.departmentId(),
                request.afterHours(), request.againAfterHours(), true, request.reason(), address));
    }

    public EscalationRule change(UUID id, ChangeEscalationRuleRequest request, String address) {
        return escalationRule(saveEscalationRule(id, request.version(), null, null, request.afterHours(),
                request.againAfterHours(), request.active(), request.reason(), address));
    }

    private UUID saveEscalationRule(UUID id, Long version, String subject, UUID department, int hours, Integer again,
            boolean active, String reason, String address) {
        stepUp.require();
        return UUID.fromString(answer(tx.execute(state -> jdbc.queryForObject(
                "SELECT control_center.escalation_rule_save(?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", String.class, id, version,
                subject, department, hours, again, active, reason, address, MDC.get(CorrelationIdFilter.MDC_KEY)))));
    }

    private EscalationRule escalationRule(UUID id) {
        return escalationRules().stream().filter(rule -> rule.id().equals(id)).findFirst().orElseThrow();
    }

    public PageResponse<Escalation> escalations(String view, boolean open, int page, int size) {
        // The database refuses it too; asking first turns that into a plain refusal.
        if ("ALL".equals(view) && SecurityContextHolder.getContext().getAuthentication().getAuthorities().stream()
                .noneMatch(granted -> Permissions.CC_DECISION_RULE_MANAGE.equals(granted.getAuthority()))) {
            throw new AccessDeniedException("Every escalation is for whoever manages the rules.");
        }
        List<Long> total = new ArrayList<>();
        List<Escalation> items = tx.execute(state -> jdbc.query(
                "SELECT * FROM control_center.escalation_page(?, ?, ?, ?)", (rows, row) -> {
                    total.add(rows.getLong("total"));
                    return new Escalation(uuid(rows, "id"), rows.getString("subject"), uuid(rows, "request_id"),
                            uuid(rows, "task_id"), uuid(rows, "ticket_id"), rows.getString("number"),
                            rows.getString("title"), rows.getInt("level"),
                            rows.getString("waiting_on_name"), rows.getString("escalated_to_name"),
                            instant(rows, "escalated_at"), instant(rows, "acknowledged_at"),
                            rows.getString("acknowledged_by_name"), rows.getBoolean("may_acknowledge"));
                }, view, open, size, (int) Math.min((long) page * size, Integer.MAX_VALUE)));
        long count = total.isEmpty() ? 0 : total.getFirst();
        return new PageResponse<>(items, page, size, count, (int) Math.ceil((double) count / size));
    }

    public void acknowledge(UUID id) {
        answer(tx.execute(state -> jdbc.queryForObject("SELECT control_center.escalation_acknowledge(?)", String.class, id)));
    }

    public List<ApprovalEscalation> taskEscalations(UUID task) {
        Integer reached = tx.execute(state -> jdbc.queryForObject("SELECT count(*) FROM control_center.task_get(?)",
                Integer.class, task));
        if (reached == null || reached == 0) {
            throw new ResourceNotFoundException("Task", task.toString());
        }
        return tx.execute(state -> jdbc.query("SELECT * FROM control_center.task_escalations_of(?)", (rows, row) ->
                new ApprovalEscalation(rows.getString("escalated_to"), instant(rows, "escalated_at"),
                        instant(rows, "acknowledged_at")), task));
    }

    /** Run by the escalation job, with no user: records each escalation that has come due. */
    public int escalateDue() {
        Integer added = tx.execute(state -> jdbc.queryForObject("SELECT control_center.escalate_due()", Integer.class));
        return added == null ? 0 : added;
    }

    /** The database's answer: the id of what changed, OK, or why nothing did. */
    private static String answer(String outcome) {
        RuntimeException refusal = switch (outcome) {
            case "NOT_FOUND" -> new ResourceNotFoundException("Approval request", "");
            case "SELF" -> new QualityOsException(ErrorCode.FORBIDDEN, "You asked for this, so someone else must decide it.");
            case "READ_ONLY" -> new QualityOsException(ErrorCode.FORBIDDEN,
                    "Your roles let you read this request, not decide it.");
            case "NOT_YOURS" -> new QualityOsException(ErrorCode.FORBIDDEN, "Only whoever asked may withdraw a request.");
            case "DECIDED" -> new ConflictException("This request was decided or withdrawn while you were looking at it. "
                    + "Reload to see what happened.");
            case "ALREADY" -> new ConflictException("You have already decided this request.");
            case "STALE" -> new ConflictException("Someone else changed this while you were working on it. "
                    + "Nothing of theirs or yours was saved over: reload to see their change, then make yours again.");
            case "DUPLICATE" -> new ConflictException("There is already a rule with this code, name or place.");
            case "NOTE" -> new BusinessRuleException("Say why it is rejected.");
            case "DECISION" -> new BusinessRuleException("Approve or reject.");
            case "UNKNOWN_RULE" -> new BusinessRuleException("Choose an active rule offered for this department.");
            case "UNKNOWN_DEPARTMENT" -> new BusinessRuleException("Choose an active department.");
            case "UNKNOWN_TEAM" -> new BusinessRuleException("Choose an active team of the department.");
            case "UNKNOWN_PERMISSION" -> new BusinessRuleException("Choose a permission that exists.");
            case "NEEDED" -> new BusinessRuleException("A request needs 1 to 5 approvals.");
            case "HOURS" -> new BusinessRuleException("Escalate after 1 to 2160 hours.");
            case "AGAIN" -> new BusinessRuleException("Escalate a level up after 1 to 720 hours, or never.");
            case "SUBJECT" -> new BusinessRuleException("Escalate approvals or tasks.");
            default -> null;
        };
        if (refusal != null) {
            throw refusal;
        }
        return outcome;
    }

    private static UUID uuid(ResultSet rows, String column) throws SQLException {
        return rows.getObject(column, UUID.class);
    }

    private static Instant instant(ResultSet rows, String column) throws SQLException {
        Timestamp value = rows.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
