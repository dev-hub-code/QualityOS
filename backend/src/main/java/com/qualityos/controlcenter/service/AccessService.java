package com.qualityos.controlcenter.service;

import com.qualityos.common.config.CorrelationIdFilter;
import com.qualityos.common.exception.BusinessRuleException;
import com.qualityos.common.exception.ConflictException;
import com.qualityos.common.exception.ErrorCode;
import com.qualityos.common.exception.QualityOsException;
import com.qualityos.common.exception.ResourceNotFoundException;
import com.qualityos.common.response.PageResponse;
import com.qualityos.controlcenter.dto.AccessDtos.AuditEvent;
import com.qualityos.controlcenter.dto.AccessDtos.CeilingDecisionRequest;
import com.qualityos.controlcenter.dto.AccessDtos.CeilingReviewItem;
import com.qualityos.controlcenter.dto.AccessDtos.PrivilegeRequest;
import com.qualityos.controlcenter.dto.AccessDtos.ChangeRoleRequest;
import com.qualityos.controlcenter.dto.AccessDtos.CreateRoleRequest;
import com.qualityos.controlcenter.dto.AccessDtos.PermissionEntry;
import com.qualityos.controlcenter.dto.AccessDtos.PrivilegedRoleItem;
import com.qualityos.controlcenter.dto.AccessDtos.RenewRequest;
import com.qualityos.controlcenter.dto.AccessDtos.RoleEntry;
import com.qualityos.subscription.service.PlatformStepUp;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Roles and what they allow. The rules are the database's, which checks the caller and writes the event itself. */
@Service
public class AccessService {

    private final JdbcTemplate jdbc;
    private final JsonMapper json;
    private final PlatformStepUp stepUp;
    private final TransactionTemplate tx;

    AccessService(JdbcTemplate jdbc, JsonMapper json, PlatformStepUp stepUp, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.json = json;
        this.stepUp = stepUp;
        this.tx = new TransactionTemplate(transactionManager);
    }

    public List<RoleEntry> roles() {
        return tx.execute(status -> jdbc.query("SELECT * FROM control_center.role_list()", (rows, row) -> new RoleEntry(
                rows.getObject("id", UUID.class), rows.getString("code"), rows.getString("name"),
                rows.getString("description"), rows.getBoolean("is_super"), rows.getBoolean("active"),
                rows.getLong("version"), rows.getLong("holders"),
                List.of((String[]) rows.getArray("permissions").getArray()), rows.getBoolean("may_grant"), rows.getBoolean("held"),
                rows.getBoolean("privileged"), rows.getBoolean("marked_privileged"))));
    }

    public List<PermissionEntry> permissions() {
        return tx.execute(status -> jdbc.query("SELECT * FROM control_center.permission_list()", (rows, row) ->
                new PermissionEntry(rows.getString("code"), rows.getString("area"), rows.getString("description"),
                        rows.getBoolean("scopable"), rows.getBoolean("privileged"))));
    }

    public RoleEntry create(CreateRoleRequest request, String address) {
        stepUp.require();
        String outcome = tx.execute(status -> jdbc.queryForObject(
                "SELECT control_center.role_create(?, ?, ?, ?, ?, ?, ?)", String.class, request.code(),
                request.name().trim(), request.description(), array(request.permissions()), request.reason(), address,
                MDC.get(CorrelationIdFilter.MDC_KEY)));
        refuse(outcome);
        return role(UUID.fromString(outcome));
    }

    public RoleEntry change(UUID id, ChangeRoleRequest request, String address) {
        stepUp.require();
        refuse(tx.execute(status -> jdbc.queryForObject(
                "SELECT control_center.role_change(?, ?, ?, ?, ?, ?, ?, ?, ?)", String.class, id, request.version(),
                request.name().trim(), request.description(), request.active(), array(request.permissions()),
                request.reason(), address, MDC.get(CorrelationIdFilter.MDC_KEY))));
        return role(id);
    }

    public RoleEntry markPrivileged(UUID id, PrivilegeRequest request, String address) {
        stepUp.require();
        refuse(tx.execute(status -> jdbc.queryForObject(
                "SELECT control_center.role_privilege_set(?, ?, ?, ?, ?, ?)", String.class, id, request.version(),
                request.privileged(), request.reason(), address, MDC.get(CorrelationIdFilter.MDC_KEY))));
        return role(id);
    }

    public List<CeilingReviewItem> ceilingReview() {
        return tx.execute(status -> jdbc.query("SELECT * FROM control_center.ceiling_review_list()", (rows, row) ->
                new CeilingReviewItem(rows.getObject("id", UUID.class), rows.getObject("employee_id", UUID.class),
                        rows.getString("employee_name"), rows.getString("email"), rows.getString("role_code"),
                        rows.getString("role_name"), rows.getString("scope"), rows.getString("granted_by"),
                        rows.getTimestamp("granted_at").toInstant(), rows.getTimestamp("flagged_at").toInstant())));
    }

    /** Empty for anyone but a Super Admin. */
    public List<PrivilegedRoleItem> privilegedRoles() {
        return tx.execute(status -> jdbc.query("SELECT * FROM control_center.privileged_role_list()", (rows, row) ->
                new PrivilegedRoleItem(rows.getObject("id", UUID.class), rows.getObject("employee_id", UUID.class),
                        rows.getString("employee_name"), rows.getString("role_code"), rows.getString("role_name"),
                        rows.getString("scope"), instant(rows.getTimestamp("granted_at")),
                        instant(rows.getTimestamp("expires_at")), rows.getString("waiting_kind"),
                        rows.getObject("waiting_approval_id", UUID.class), rows.getString("waiting_approval"))));
    }

    /** Asks another Super Admin to approve holding it for another 90 days. */
    public List<PrivilegedRoleItem> renew(UUID assignment, RenewRequest request, String address) {
        stepUp.require();
        String outcome = tx.execute(status -> jdbc.queryForObject("SELECT control_center.role_renew(?, ?, ?, ?)",
                String.class, assignment, request.reason(), address, MDC.get(CorrelationIdFilter.MDC_KEY)));
        if ("WAITING".equals(outcome)) {
            throw new ConflictException("A renewal already waits for approval.");
        }
        refuse(outcome);
        return privilegedRoles();
    }

    private static java.time.Instant instant(java.sql.Timestamp value) {
        return value == null ? null : value.toInstant();
    }

    public List<CeilingReviewItem> decideCeiling(UUID assignment, CeilingDecisionRequest request, String address) {
        stepUp.require();
        refuse(tx.execute(status -> jdbc.queryForObject(
                "SELECT control_center.ceiling_review_decide(?, ?, ?, ?, ?)", String.class, assignment,
                request.decision(), request.reason(), address, MDC.get(CorrelationIdFilter.MDC_KEY))));
        return ceilingReview();
    }

    public PageResponse<AuditEvent> auditLog(int page, int size) {
        List<Long> total = new ArrayList<>();
        List<AuditEvent> items = tx.execute(status -> jdbc.query("SELECT * FROM control_center.audit_page(?, ?)",
                (rows, row) -> {
                    total.add(rows.getLong("total"));
                    return new AuditEvent(rows.getObject("id", UUID.class), rows.getTimestamp("occurred_at").toInstant(),
                            rows.getString("actor"), rows.getString("action"), rows.getString("department"),
                            rows.getString("entity_type"),
                            rows.getString("entity_id"), map(rows.getString("previous_state")),
                            map(rows.getString("new_state")), rows.getString("reason"), rows.getString("ip_address"),
                            rows.getString("correlation_id"));
                }, size, (long) page * size > Integer.MAX_VALUE ? Integer.MAX_VALUE : page * size));
        long count = total.isEmpty() ? 0 : total.getFirst();
        return new PageResponse<>(items, page, size, count, (int) Math.ceil((double) count / size));
    }

    private RoleEntry role(UUID id) {
        return roles().stream().filter(role -> role.id().equals(id)).findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Role", id.toString()));
    }

    private static void refuse(String outcome) {
        switch (outcome) {
            case "NOT_FOUND" -> throw new ResourceNotFoundException("Role", "");
            case "STALE" -> throw new ConflictException("Someone else changed this role. Reload it and try again.");
            case "DUPLICATE" -> throw new ConflictException("There is already a role with this code or name.");
            case "PROTECTED" -> throw new BusinessRuleException("The Super Admin role cannot be changed.");
            case "OWN_ROLES" -> throw new BusinessRuleException("You cannot change a role you hold yourself.");
            case "BEYOND_YOURS" -> throw new BusinessRuleException(
                    "You cannot give or take away access you do not have yourself.");
            case "UNKNOWN_PERMISSION" -> throw new BusinessRuleException("Unknown permission.");
            case "PRIVILEGED" -> throw new QualityOsException(ErrorCode.FORBIDDEN,
                    "Only a Super Admin changes a privileged role, or gives a role access-control permissions.");
            case "NOT_SUPER" -> throw new QualityOsException(ErrorCode.FORBIDDEN, "Only a Super Admin does this.");
            case "DECIDED" -> throw new ConflictException("Someone has already kept or removed this. Reload to see it.");
            case "REASON" -> throw new BusinessRuleException("Give a reason.");
            case "DECISION" -> throw new BusinessRuleException("Keep it or remove it.");
            case "LAST_ROLE" -> throw new BusinessRuleException(
                    "This is their only role. Give them another first, or deactivate them instead.");
            default -> { }
        }
    }

    private static String[] array(List<String> values) {
        return values.toArray(String[]::new);
    }

    private Map<String, Object> map(String state) {
        return state == null ? null : json.readValue(state, new TypeReference<>() { });
    }
}
