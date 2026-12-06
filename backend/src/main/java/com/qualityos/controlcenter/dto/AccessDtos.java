package com.qualityos.controlcenter.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Who may do what in the Control Center. */
public final class AccessDtos {

    private AccessDtos() {
    }

    /** @param privileged whether holding it makes a role privileged: only a Super Admin gives such a role */
    public record PermissionEntry(String code, String area, String description, boolean scopable, boolean privileged) {
    }

    /**
     * @param assignable whether the person asking may give this role to someone
     * @param held whether the person asking holds it, and so may not change it
     * @param privileged whether only a Super Admin gives, takes away or changes it: Super Admin, marked so, or holding
     *     a privileged permission
     * @param markedPrivileged whether a Super Admin marked it privileged, whatever it holds
     */
    public record RoleEntry(UUID id, String code, String name, String description, boolean superAdmin, boolean active,
            long version, long holders, List<String> permissions, boolean assignable, boolean held, boolean privileged,
            boolean markedPrivileged) {
    }

    public record PrivilegeRequest(@NotNull Long version, @NotNull Boolean privileged,
            @NotBlank @Size(max = 500) String reason) {
    }

    /** A privileged role given by someone other than a Super Admin, for a Super Admin to keep or remove. */
    public record CeilingReviewItem(UUID id, UUID employeeId, String employeeName, String email, String roleCode,
            String roleName, String scope, String grantedBy, Instant grantedAt, Instant flaggedAt) {
    }

    /**
     * A privileged role held for a time, or waiting to be given. {@code id}, {@code grantedAt} and {@code expiresAt} are
     * null for one waiting to be given; {@code waitingKind} is GRANT or RENEW while an approval waits.
     */
    public record PrivilegedRoleItem(UUID id, UUID employeeId, String employeeName, String roleCode, String roleName,
            String scope, Instant grantedAt, Instant expiresAt, String waitingKind, UUID waitingApprovalId,
            String waitingApproval) {
    }

    public record RenewRequest(@NotBlank @Size(max = 500) String reason) {
    }

    public record CeilingDecisionRequest(@NotNull @Pattern(regexp = "KEEP|REMOVE") String decision,
            @NotBlank @Size(max = 500) String reason) {
    }

    public record CreateRoleRequest(
            @NotBlank @Pattern(regexp = "[A-Z][A-Z0-9_]{1,49}", message = "Use capital letters, digits and underscores.")
            String code,
            @NotBlank @Size(max = 100) String name,
            @Size(max = 500) String description,
            @NotNull @Size(max = 500) List<@NotBlank String> permissions,
            @NotBlank @Size(max = 500) String reason) {
    }

    public record ChangeRoleRequest(
            @NotNull Long version,
            @NotBlank @Size(max = 100) String name,
            @Size(max = 500) String description,
            @NotNull Boolean active,
            @NotNull @Size(max = 500) List<@NotBlank String> permissions,
            @NotBlank @Size(max = 500) String reason) {
    }

    public record AuditEvent(UUID id, Instant occurredAt, String actor, String action, String department,
            String entityType, String entityId,
            Map<String, Object> before, Map<String, Object> after, String reason, String ipAddress, String correlationId) {
    }
}
