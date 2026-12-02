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

    public record PermissionEntry(String code, String area, String description, boolean scopable) {
    }

    /**
     * @param assignable whether the person asking may give this role to someone
     * @param held whether the person asking holds it, and so may not change it
     */
    public record RoleEntry(UUID id, String code, String name, String description, boolean superAdmin, boolean active,
            long version, long holders, List<String> permissions, boolean assignable, boolean held) {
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
