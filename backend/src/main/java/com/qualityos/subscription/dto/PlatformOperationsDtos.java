package com.qualityos.subscription.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class PlatformOperationsDtos {

    private static final String SCOPES = "ORGANISATION|DEPARTMENT|TEAM";

    private PlatformOperationsDtos() {
    }

    /** The field is {@code password}, so request logging and audit already treat it as secret. */
    public record ReauthenticateRequest(@NotBlank @Size(max = 200) String password) {
    }

    public record AddOperatorRequest(
            @NotBlank @Email @Size(max = 320) String email,
            @NotBlank String role,
            @Pattern(regexp = SCOPES) String scope,
            @NotBlank @Size(max = 500) String reason) {
    }

    /**
     * Roles are left as they are when neither is given. {@code role} is the whole list when it is the only one. A role
     * missing from {@code scopes} keeps its scope, or covers the whole organisation when it is new.
     */
    public record ChangeOperatorRequest(
            String role, @Size(min = 1, max = 20) List<@NotBlank String> roles,
            Map<String, @NotNull @Pattern(regexp = SCOPES) String> scopes, @NotNull Boolean active,
            @NotBlank @Size(max = 500) String reason) {
    }

    public record RetryEmailRequest(@NotBlank @Size(max = 500) String reason) {
    }

    public record Operator(
            UUID userId, String email, String fullName, String role, List<String> roles, List<String> roleNames,
            List<String> scopes,
            boolean superAdmin, Instant addedAt, Instant deactivatedAt, String addedBy, Instant lastActivity, String secondFactor) {
    }

    /** A page of operators, how many match in all, and whether whoever asked is a Super Admin. */
    public record OperatorList(int total, boolean viewerSuperAdmin, List<Operator> items) {
    }

    public record ResetSecondFactorRequest(@NotBlank @Size(max = 500) String reason) {
    }

    /** For an account in a customer's organisation, found by its address. */
    public record ResetAccountSecondFactorRequest(
            @NotBlank @Size(max = 254) String email, @NotBlank @Size(max = 500) String reason) {
    }

    public record AuditFilter(String q, String action, String entityType, LocalDate from, LocalDate to) {
    }

    public record AuditEntry(
            UUID id, Instant occurredAt, String actor, String action, String entityType, String entityId,
            String organisation, Map<String, Object> before, Map<String, Object> after, String reason,
            String correlationId, String ipAddress) {
    }

    public record AuditList(int total, List<AuditEntry> items) {
    }

    public record EmailEntry(
            UUID id, UUID tenantId, String organisation, UUID notificationId, String recipient, String template,
            String status, long attempts, Instant lastAttempt, String errorType, boolean retryable) {
    }

    public record EmailList(int total, List<EmailEntry> items) {
    }

    public record NotificationEntry(
            UUID id, Instant sentAt, String type, String title, String organisation, UUID tenantId, String recipient,
            String emailStatus) {
    }

    public record NotificationList(int total, List<NotificationEntry> items) {
    }
}
