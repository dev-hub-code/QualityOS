package com.qualityos.controlcenter.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Security: incidents, vulnerabilities and their deadlines, risk exceptions and access reviews. */
public final class SecurityDtos {

    private static final String SEVERITY = "SEV1|SEV2|SEV3|SEV4";
    private static final String VULNERABILITY_SEVERITY = "CRITICAL|HIGH|MEDIUM|LOW";

    private SecurityDtos() {
    }

    public record Incident(UUID id, String number, String title, String description, String category, String severity,
            String status, UUID organisationId, String organisation, Instant detectedAt, Instant containedAt,
            Instant resolvedAt, Instant closedAt, String rootCause, String lessons, UUID reportedBy,
            String reportedByName, UUID ownerId, String ownerName, Instant createdAt, Instant updatedAt, long version) {
    }

    public record Activity(String kind, String body, String actor, Instant createdAt) {
    }

    /** Mine when the caller reported it, and so may add notes. */
    public record IncidentDetail(Incident incident, List<Activity> activity, boolean mine) {
    }

    public record ReportIncidentRequest(@NotBlank @Size(max = 200) String title,
            @NotBlank @Size(max = 10000) String description,
            @NotNull @Pattern(regexp = "UNAUTHORISED_ACCESS|DATA_EXPOSURE|MALWARE|PHISHING|AVAILABILITY|LOST_DEVICE|OTHER")
            String category,
            @NotNull @Pattern(regexp = SEVERITY) String severity, UUID organisationId, Instant detectedAt) {
    }

    public record ChangeIncidentRequest(@NotNull Long version, @NotNull @Pattern(regexp = SEVERITY) String severity,
            @NotNull @Pattern(regexp = "OPEN|INVESTIGATING|CONTAINED|RESOLVED|CLOSED") String status,
            @Size(max = 10000) String rootCause, @Size(max = 10000) String lessons) {
    }

    public record NoteRequest(@NotBlank @Size(max = 10000) String body) {
    }

    /** A null owner leaves it with nobody. */
    public record OwnerRequest(UUID ownerId) {
    }

    public record SecurityPerson(UUID id, String fullName, boolean me) {
    }

    public record Vulnerability(UUID id, String number, String title, String description, String severity,
            BigDecimal cvss, String asset, String source, String status, LocalDate foundOn, LocalDate dueOn,
            boolean overdue, Instant fixedAt, String fixNote, UUID ownerId, String ownerName, String reportedByName,
            String exceptionStatus, LocalDate exceptionExpiresOn, Instant createdAt, long version) {
    }

    public record VulnerabilityDetail(Vulnerability vulnerability, List<Activity> activity) {
    }

    public record RecordVulnerabilityRequest(@NotBlank @Size(max = 200) String title,
            @Size(max = 10000) String description,
            @NotNull @Pattern(regexp = VULNERABILITY_SEVERITY) String severity,
            @DecimalMin("0.0") @DecimalMax("10.0") BigDecimal cvss, @NotBlank @Size(max = 200) String asset,
            @NotNull @Pattern(regexp = "SCAN|PENTEST|REPORT|ADVISORY|OTHER") String source, LocalDate foundOn) {
    }

    public record ChangeVulnerabilityRequest(@NotNull Long version,
            @NotNull @Pattern(regexp = VULNERABILITY_SEVERITY) String severity,
            @DecimalMin("0.0") @DecimalMax("10.0") BigDecimal cvss,
            @NotNull @Pattern(regexp = "OPEN|IN_PROGRESS|FIXED|FALSE_POSITIVE|ACCEPTED") String status,
            @Size(max = 2000) String note) {
    }

    public record RiskExceptionRequest(@NotNull LocalDate expiresOn, @NotBlank @Size(max = 2000) String reason) {
    }

    /** The approval request that asks for it. */
    public record RiskExceptionAsked(UUID approvalRequestId) {
    }

    public record Policy(String severity, int fixDays, long version) {
    }

    public record PolicyRequest(@NotNull Long version, @NotNull @Min(1) @Max(365) Integer fixDays,
            @NotBlank @Size(max = 500) String reason) {
    }

    public record AccessReview(UUID id, String number, String name, String status, LocalDate dueOn, String startedBy,
            Instant startedAt, Instant closedAt, long items, long decided, long revoked) {
    }

    /** Decidable when the caller may keep or revoke it; revocable when they could give the role themselves. */
    public record AccessReviewItem(UUID id, UUID employeeId, String employeeName, String department, String roleCode,
            String roleName, String scope, Instant grantedAt, String decision, String note, String decidedBy,
            Instant decidedAt, boolean decidable, boolean revocable) {
    }

    public record AccessReviewDetail(AccessReview review, List<AccessReviewItem> items) {
    }

    public record StartReviewRequest(@NotBlank @Size(max = 200) String name, LocalDate dueOn) {
    }

    public record DecideItemRequest(@NotNull @Pattern(regexp = "KEEP|REVOKE") String decision,
            @Size(max = 2000) String note) {
    }
}
