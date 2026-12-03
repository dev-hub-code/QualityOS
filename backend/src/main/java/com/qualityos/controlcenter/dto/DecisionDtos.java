package com.qualityos.controlcenter.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Approvals, their rules, and the escalation of what waits too long. */
public final class DecisionDtos {

    private DecisionDtos() {
    }

    public record ApprovalEntry(UUID id, String number, String title, String ruleName, String status,
            String departmentName, String teamName, String requestedByName, int approvals, int approvalsNeeded,
            Instant createdAt, Instant decidedAt) {
    }

    public record Action(String action, String actor, String note, Instant actedAt) {
    }

    public record ApprovalEscalation(String escalatedTo, Instant escalatedAt, Instant acknowledgedAt) {
    }

    /**
     * @param access VIEW, ASKED (whoever asked) or DECIDE (theirs to decide)
     */
    public record Approval(UUID id, String number, String title, String details, UUID ruleId, String ruleName,
            String approverPermission, int approvalsNeeded, boolean selfApproval, String status, UUID departmentId,
            String departmentName, UUID teamId, String teamName, UUID requestedBy, String requestedByName,
            Instant createdAt, Instant decidedAt, String access, boolean mayDecide, boolean mayWithdraw,
            List<Action> actions, List<ApprovalEscalation> escalations) {
    }

    public record CreateApprovalRequest(
            @NotNull UUID ruleId,
            @NotBlank @Size(max = 200) String title,
            @Size(max = 5000) String details,
            UUID departmentId,
            UUID teamId) {
    }

    public record DecideRequest(
            @NotNull @Pattern(regexp = "APPROVED|REJECTED") String decision,
            @Size(max = 2000) String note) {
    }

    public record WithdrawRequest(@Size(max = 2000) String note) {
    }

    public record ApprovalRule(UUID id, String code, String name, String description, UUID departmentId,
            String departmentName, String approverPermission, int approvalsNeeded, boolean selfApproval,
            boolean active, long version, long requests, boolean askedDirectly) {
    }

    public record CreateApprovalRuleRequest(
            @NotBlank @Pattern(regexp = "[A-Z][A-Z0-9_]{1,49}", message = "Use capital letters, digits and underscores.")
            String code,
            @NotBlank @Size(max = 100) String name,
            @Size(max = 500) String description,
            UUID departmentId,
            @NotBlank @Size(max = 64) String approverPermission,
            @NotNull @Min(1) @Max(5) Integer approvalsNeeded,
            Boolean selfApproval,
            @NotBlank @Size(max = 500) String reason) {
    }

    public record ChangeApprovalRuleRequest(
            @NotNull Long version,
            @NotBlank @Size(max = 100) String name,
            @Size(max = 500) String description,
            UUID departmentId,
            @NotBlank @Size(max = 64) String approverPermission,
            @NotNull @Min(1) @Max(5) Integer approvalsNeeded,
            Boolean selfApproval,
            @NotNull Boolean active,
            @NotBlank @Size(max = 500) String reason) {
    }

    public record ApproverPermission(String code, String area, String description, boolean scopable) {
    }

    /** @param subject APPROVAL or TASK; {@code againAfterHours} empty never escalates a level up */
    public record EscalationRule(UUID id, String subject, UUID departmentId, String departmentName, int afterHours,
            Integer againAfterHours, boolean active, long version, long escalations) {
    }

    public record CreateEscalationRuleRequest(
            @NotNull @Pattern(regexp = "APPROVAL|TASK") String subject,
            UUID departmentId,
            @NotNull @Min(1) @Max(2160) Integer afterHours,
            @Min(1) @Max(720) Integer againAfterHours,
            @NotBlank @Size(max = 500) String reason) {
    }

    public record ChangeEscalationRuleRequest(
            @NotNull Long version,
            @NotNull @Min(1) @Max(2160) Integer afterHours,
            @Min(1) @Max(720) Integer againAfterHours,
            @NotNull Boolean active,
            @NotBlank @Size(max = 500) String reason) {
    }

    /**
     * @param subject APPROVAL, TASK or TICKET; {@code requestId}, {@code taskId} or {@code ticketId} says which
     * @param level 1 when first escalated; 2 and 3 when an earlier one was not seen in time
     */
    public record Escalation(UUID id, String subject, UUID requestId, UUID taskId, UUID ticketId, String number,
            String title, int level, String waitingOnName, String escalatedToName, Instant escalatedAt, Instant acknowledgedAt,
            String acknowledgedByName, boolean mayAcknowledge) {
    }
}
