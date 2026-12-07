package com.qualityos.controlcenter.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Recruitment: openings, candidates, interviews and scorecards, offers, and how long candidates not hired are kept. */
public final class RecruitmentDtos {

    private RecruitmentDtos() {
    }

    public record Opening(UUID id, String number, String title, String description, UUID departmentId, String department,
            UUID hiringManagerId, String hiringManager, int headcount, long hired, BigDecimal budgetMin,
            BigDecimal budgetMax, String status, UUID requestId, String raisedBy, Instant closedAt, String closeNote,
            long candidates, long activeCandidates, Instant createdAt, long version) {
    }

    public record RaiseOpeningRequest(@NotBlank @Size(max = 200) String title, @Size(max = 5000) String description,
            @NotNull UUID departmentId, UUID hiringManagerId, @NotNull @Min(1) @Max(100) Integer headcount,
            @DecimalMin("0") BigDecimal budgetMin, @NotNull @DecimalMin(value = "0", inclusive = false) BigDecimal budgetMax) {
    }

    public record CancelRequest(@NotNull Long version, @NotBlank @Size(max = 2000) String note) {
    }

    public record Person(UUID id, String fullName, String department) {
    }

    /** Erased candidates keep their number, stage and dates, and nothing that says who they were. */
    public record Candidate(UUID id, String number, UUID openingId, String openingNumber, String openingTitle,
            String fullName, String email, String phone, String source, UUID referredBy, String referredByName,
            String notes, String stage, Instant stageChangedAt, Instant closedAt, String closeReason,
            String resumeFileName, Long resumeSizeBytes, UUID employeeId, Instant erasedAt, String addedBy,
            Instant createdAt, long version) {
    }

    public record CandidateRequest(@NotBlank @Size(max = 200) String fullName, @Email @Size(max = 320) String email,
            @Size(max = 40) String phone,
            @NotNull @Pattern(regexp = "REFERRAL|JOB_BOARD|WEBSITE|AGENCY|CAMPUS|OTHER") String source, UUID referredBy,
            @Size(max = 5000) String notes) {
    }

    public record ChangeCandidateRequest(@NotNull Long version, @NotBlank @Size(max = 200) String fullName,
            @Email @Size(max = 320) String email, @Size(max = 40) String phone, @Size(max = 5000) String notes) {
    }

    public record MoveRequest(@NotNull Long version,
            @NotNull @Pattern(regexp = "APPLIED|SCREENING|INTERVIEW|REJECTED|WITHDRAWN") String stage,
            @Size(max = 2000) String reason) {
    }

    /** Rating, recommendation and notes are null, and hidden true, while the reader may not yet see them. */
    public record PanelSeat(UUID employeeId, String employeeName, Integer rating, String recommendation, String notes,
            Instant submittedAt, boolean me, boolean hidden) {
    }

    public record Interview(UUID id, String round, String mode, Instant scheduledAt, int durationMinutes, String status,
            long version, List<PanelSeat> panel) {
    }

    public record ScheduleRequest(@NotBlank @Size(max = 100) String round,
            @NotNull @Pattern(regexp = "ONSITE|VIDEO|PHONE") String mode, @NotNull Instant scheduledAt,
            @NotNull @Min(15) @Max(480) Integer durationMinutes, @NotEmpty @Size(max = 10) List<UUID> panel) {
    }

    public record VersionRequest(@NotNull Long version) {
    }

    public record ScorecardRequest(@NotNull @Min(1) @Max(5) Integer rating,
            @NotNull @Pattern(regexp = "STRONG_YES|YES|NO|STRONG_NO") String recommendation,
            @Size(max = 5000) String notes) {
    }

    public record MyInterview(UUID id, UUID candidateId, String candidateNumber, String candidateName, String openingTitle,
            String round, String mode, Instant scheduledAt, int durationMinutes, String status, boolean submitted) {
    }

    public record Offer(UUID id, BigDecimal annualCtc, LocalDate joinsOn, String status, UUID requestId, String madeBy,
            Instant settledAt, Instant createdAt, long version, boolean aboveBudget) {
    }

    public record OfferRequest(@NotNull @DecimalMin(value = "0", inclusive = false) BigDecimal annualCtc,
            @NotNull LocalDate joinsOn) {
    }

    public record SettleRequest(@NotNull Long version, @NotNull @Pattern(regexp = "ACCEPTED|DECLINED|WITHDRAWN") String outcome,
            @Size(max = 2000) String note) {
    }

    public record Activity(String body, String actor, Instant createdAt) {
    }

    /** Offers show only to recruiting and the opening's hiring manager; an interviewer sees an empty list. */
    public record CandidateDetail(Candidate candidate, List<Interview> interviews, List<Offer> offers,
            List<Activity> activity) {
    }

    public record EmployeeRequest(@NotBlank @Email @Size(max = 320) String workEmail, @Size(max = 500) String reason) {
    }

    public record Settings(int retentionMonths, long version) {
    }

    public record SettingsRequest(@NotNull Long version, @NotNull @Min(1) @Max(60) Integer retentionMonths,
            @NotBlank @Size(max = 500) String reason) {
    }
}
