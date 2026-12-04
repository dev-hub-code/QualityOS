package com.qualityos.controlcenter.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Tasks, and the workflows they move through. */
public final class WorkDtos {

    private WorkDtos() {
    }

    private static final String PRIORITY = "LOW|MEDIUM|HIGH|URGENT";

    public record TaskEntry(UUID id, String number, String title, String priority, String stateName,
            String stateCategory, String workflowName, String departmentName, String teamName, LocalDate dueOn,
            List<String> assignees, String createdByName, Instant updatedAt) {
    }

    public record Person(UUID id, String name) {
    }

    public record Assignee(UUID id, String name, Instant since) {
    }

    /**
     * A move the task can make from where it is. {@code allowed} says whether the reader holds the permission it needs;
     * {@code approvalRule} names the rule whose approval it waits for, if any.
     */
    public record NextState(UUID id, String name, String category, String permission, boolean noteRequired,
            String approvalRule, boolean allowed) {
    }

    /** A move asked for and waiting for its approval; while it waits the task makes no other move. */
    public record PendingMove(String stateName, UUID requestId, String requestNumber, String requestedBy,
            Instant requestedAt, String note, boolean mine) {
    }

    /**
     * @param access VIEW, WORK (they started it or have it) or MANAGE
     * @param mayAssign whether the reader may change who has it
     */
    public record Task(UUID id, String number, String title, String description, String priority, UUID workflowId,
            String workflowName, UUID stateId, String stateName, String stateCategory, UUID departmentId,
            String departmentName, UUID teamId, String teamName, LocalDate dueOn, UUID createdById,
            String createdByName, Instant createdAt, Instant updatedAt, Instant closedAt, long version, String access,
            boolean mayAssign, List<Assignee> assignees, List<NextState> nextStates, PendingMove pendingMove) {
    }

    /** A task on a board: in its workflow's state, with the version a move from the board is made against. */
    public record BoardCard(UUID id, String number, String title, String priority, UUID stateId, LocalDate dueOn,
            List<String> assignees, String departmentName, long version, String waitingFor, Instant closedAt) {
    }

    /** One workflow's tasks that the reader sees: those not finished, and those finished in the last fortnight. */
    public record Board(Workflow workflow, List<BoardCard> cards, boolean truncated) {
    }

    public record WorkflowPermission(String code, String area, String description, boolean scopable) {
    }

    public record Comment(UUID id, String author, String body, Instant createdAt) {
    }

    public record TaskFile(UUID id, String fileName, String contentType, long sizeBytes, String uploadedBy,
            Instant uploadedAt, boolean removable) {
    }

    public record Activity(long id, String kind, String actor, Map<String, Object> before, Map<String, Object> after,
            Instant occurredAt) {
    }

    public record PersonOption(UUID id, String fullName, String departmentName) {
    }

    /** A department, or one of its teams when {@code teamId} is set. */
    public record Place(UUID departmentId, String departmentName, UUID teamId, String teamName) {
    }

    public record CreateTaskRequest(
            @NotBlank @Size(max = 200) String title,
            @Size(max = 10000) String description,
            UUID workflowId,
            @Pattern(regexp = PRIORITY) String priority,
            UUID departmentId,
            UUID teamId,
            LocalDate dueOn,
            @Size(max = 20) List<@NotNull UUID> assigneeIds) {
    }

    public record ChangeTaskRequest(
            @NotNull Long version,
            @NotBlank @Size(max = 200) String title,
            @Size(max = 10000) String description,
            @NotNull @Pattern(regexp = PRIORITY) String priority,
            UUID departmentId,
            UUID teamId,
            LocalDate dueOn) {
    }

    public record MoveTaskRequest(@NotNull Long version, @NotNull UUID stateId, @Size(max = 1000) String note) {
    }

    public record AssignTaskRequest(@NotNull Long version, @NotNull @Size(max = 20) List<@NotNull UUID> assigneeIds) {
    }

    public record CommentRequest(@NotBlank @Size(max = 5000) String body) {
    }

    /** What a move needs: a permission, reaching the task's department or team; a note; an approval under a rule. */
    public record MoveRule(String to, String permission, boolean noteRequired, UUID approvalRuleId,
            String approvalRuleName) {
    }

    /**
     * @param notifyPermission holders of it reaching a task's department or team are told when the task arrives here
     * @param rules what the moves out of this state need, for those that need anything
     */
    public record WorkflowState(UUID id, String code, String name, String category, boolean initial, long tasks,
            List<String> next, String notifyPermission, List<MoveRule> rules) {
    }

    public record MoveRuleRequest(
            @NotBlank String to,
            @Size(max = 100) String permission,
            Boolean noteRequired,
            UUID approvalRuleId) {
    }

    public record Workflow(UUID id, String code, String name, String description, UUID departmentId,
            String departmentName, boolean isDefault, boolean active, long version, long tasks,
            List<WorkflowState> states) {
    }

    public record StateRequest(
            @NotBlank @Pattern(regexp = "[A-Z][A-Z0-9_]{0,49}", message = "Use capital letters, digits and underscores.")
            String code,
            @NotBlank @Size(max = 60) String name,
            @NotNull @Pattern(regexp = "OPEN|ACTIVE|DONE|CANCELLED") String category,
            boolean initial,
            @NotNull @Size(max = 20) List<@NotBlank String> next,
            @Size(max = 100) String notifyPermission,
            @Size(max = 20) List<@Valid MoveRuleRequest> rules) {
    }

    public record CreateWorkflowRequest(
            @NotBlank @Pattern(regexp = "[A-Z][A-Z0-9_]{1,49}", message = "Use capital letters, digits and underscores.")
            String code,
            @NotBlank @Size(max = 100) String name,
            @Size(max = 500) String description,
            UUID departmentId,
            @NotNull @Size(min = 2, max = 20) List<@Valid StateRequest> states,
            @NotBlank @Size(max = 500) String reason) {
    }

    public record ChangeWorkflowRequest(
            @NotNull Long version,
            @NotBlank @Size(max = 100) String name,
            @Size(max = 500) String description,
            UUID departmentId,
            @NotNull Boolean active,
            @NotNull @Size(min = 2, max = 20) List<@Valid StateRequest> states,
            @NotBlank @Size(max = 500) String reason) {
    }
}
