package com.qualityos.controlcenter.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

/** The support desk: what support keeps beside each customer ticket, and the service levels it is held to. */
public final class SupportDtos {

    private SupportDtos() {
    }

    public static final String PRIORITIES = "URGENT|HIGH|MEDIUM|LOW";
    public static final String SEVERITIES = "BLOCKER|MAJOR|MINOR|QUESTION";

    /** Where a ticket stands against its targets. A due time is null when there is no such clock. */
    public record Sla(Instant firstResponseDue, Instant firstRespondedAt, boolean firstResponseBreached,
            Instant resolutionDue, Instant resolvedAt, boolean resolutionBreached, boolean paused) {
    }

    public record TicketEntry(UUID id, String number, UUID tenantId, String organisation, String subject, String status,
            boolean raisedByCustomer, String category, String categoryName, String priority, String severity,
            boolean triaged, UUID assigneeId, String assigneeName, Sla sla, Instant updatedAt) {
    }

    public record Ticket(UUID id, String number, UUID tenantId, String organisation, String subject, String status,
            boolean raisedByCustomer, String openedBy, String category, String categoryName, String priority,
            String severity, boolean triaged, UUID assigneeId, String assigneeName, Sla sla, Instant createdAt,
            Instant updatedAt, long version, long detailsVersion) {
    }

    public record Activity(String kind, String actor, Object detail, Instant createdAt) {
    }

    /** The customer's rating of a resolved ticket: 1 to 5, with what they wrote. */
    public record TicketRating(int score, String comment, String ratedBy, Instant ratedAt, Instant changedAt) {
    }

    public record Category(String code, String name) {
    }

    public record Assignee(UUID id, String fullName, long openTickets, boolean me) {
    }

    public record TriageRequest(@NotNull Long version, @NotBlank @Size(max = 30) String category,
            @NotBlank @Pattern(regexp = PRIORITIES) String priority, @NotBlank @Pattern(regexp = SEVERITIES) String severity) {
    }

    /** Null leaves the ticket with nobody. */
    public record AssignRequest(UUID employeeId) {
    }

    /**
     * Targets and what happens near and after them: warn at {@code warnPercent} of a target's working time; escalate
     * {@code escalateAfterMinutes} working minutes after a miss, and a level up when not seen in
     * {@code escalateAgainHours}. Empty is never.
     */
    public record SlaPolicy(String priority, int firstResponseMinutes, int resolutionMinutes, int warnPercent,
            Integer escalateAfterMinutes, Integer escalateAgainHours, long version, Instant updatedAt) {
    }

    public record SlaPolicyRequest(@NotNull Long version, @NotNull @Min(15) @Max(27000) Integer firstResponseMinutes,
            @NotNull @Min(15) @Max(27000) Integer resolutionMinutes, @NotNull @Min(50) @Max(95) Integer warnPercent,
            @Min(0) @Max(27000) Integer escalateAfterMinutes, @Min(1) @Max(720) Integer escalateAgainHours,
            @NotBlank @Size(max = 500) String reason) {
    }

    public record WorkingDay(@NotNull @Min(1) @Max(7) Integer weekday, @NotNull LocalTime opens, @NotNull LocalTime closes) {
    }

    public record HoursRequest(@NotEmpty @Size(max = 7) List<@Valid @NotNull WorkingDay> days,
            @NotBlank @Size(max = 500) String reason) {
    }

    public record Holiday(LocalDate date, String name) {
    }

    public record HolidayRequest(@NotNull LocalDate date, @NotBlank @Size(max = 200) String name,
            @NotBlank @Size(max = 500) String reason) {
    }
}
