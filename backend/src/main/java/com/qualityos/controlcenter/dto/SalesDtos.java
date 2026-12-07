package com.qualityos.controlcenter.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Sales: leads, deals, their activities and proposals, and the limits above which a discount needs approval. */
public final class SalesDtos {

    private SalesDtos() {
    }

    public static final String SOURCES = "WEBSITE|REFERRAL|EVENT|OUTBOUND|PARTNER|OTHER";
    public static final String LEAD_STATUSES = "NEW|CONTACTED|QUALIFIED|DISQUALIFIED";
    public static final String STAGES = "PROSPECTING|DEMO|PROPOSAL|NEGOTIATION|LOST";

    public record Lead(UUID id, String number, String company, String contactName, String email, String phone,
            String source, String status, String notes, UUID tenantId, String organisation, UUID ownerId,
            String ownerName, UUID opportunityId, Instant createdAt, Instant updatedAt, long version) {
    }

    public record CreateLeadRequest(@NotBlank @Size(max = 200) String company, @Size(max = 200) String contactName,
            @Email @Size(max = 320) String email, @Size(max = 40) String phone,
            @NotBlank @Pattern(regexp = SOURCES) String source, @Size(max = 4000) String notes, UUID tenantId,
            UUID ownerId) {
    }

    public record ChangeLeadRequest(@NotNull Long version, @NotBlank @Size(max = 200) String company,
            @Size(max = 200) String contactName, @Email @Size(max = 320) String email, @Size(max = 40) String phone,
            @NotBlank @Pattern(regexp = SOURCES) String source, @NotBlank @Pattern(regexp = LEAD_STATUSES) String status,
            @Size(max = 4000) String notes, UUID tenantId) {
    }

    public record ConvertLeadRequest(@NotNull Long version, @NotBlank @Size(max = 200) String name,
            @NotNull @DecimalMin("0") @DecimalMax("999999999999") BigDecimal value, LocalDate expectedCloseOn) {
    }

    public record Opportunity(UUID id, String number, String name, String company, UUID leadId, String leadNumber,
            UUID tenantId, String organisation, String stage, BigDecimal value, LocalDate expectedCloseOn,
            String lostReason, Instant closedAt, UUID ownerId, String ownerName, long proposals, Instant createdAt,
            Instant updatedAt, long version) {
    }

    public record CreateOpportunityRequest(@NotBlank @Size(max = 200) String name, @NotBlank @Size(max = 200) String company,
            UUID tenantId, @NotNull @DecimalMin("0") @DecimalMax("999999999999") BigDecimal value,
            LocalDate expectedCloseOn, UUID ownerId) {
    }

    public record ChangeOpportunityRequest(@NotNull Long version, @NotBlank @Size(max = 200) String name,
            @NotNull @DecimalMin("0") @DecimalMax("999999999999") BigDecimal value, LocalDate expectedCloseOn,
            UUID tenantId, @NotBlank @Pattern(regexp = STAGES) String stage, @Size(max = 500) String lostReason) {
    }

    public record OwnerRequest(@NotNull UUID ownerId) {
    }

    public record Stage(String stage, long deals, BigDecimal value) {
    }

    public record Activity(UUID id, String kind, String body, Instant occurredAt, String author) {
    }

    public record ActivityRequest(@NotBlank @Pattern(regexp = "CALL|EMAIL|MEETING|NOTE") String kind,
            @NotBlank @Size(max = 4000) String body, Instant occurredAt) {
    }

    public record SalesPerson(UUID id, String fullName, boolean me) {
    }

    public record Plan(String code, String name, BigDecimal monthlyPrice, BigDecimal annualPrice) {
    }

    public record ProposalApproval(UUID requestId, String number, String ruleName, String status, Instant decidedAt) {
    }

    public record Proposal(UUID id, String number, UUID opportunityId, String opportunityNumber, String opportunityName,
            String company, String planCode, String planName, String billingPeriod, BigDecimal listPrice,
            BigDecimal discountPercent, BigDecimal netPrice, LocalDate validUntil, String notes, String status,
            Instant submittedAt, String createdBy, Instant createdAt, Instant updatedAt, long version,
            List<ProposalApproval> approvals) {
    }

    /** listPrice only for a plan that has none of its own. */
    public record ProposalRequest(Long version, @NotBlank @Size(max = 50) String planCode,
            @NotBlank @Pattern(regexp = "MONTHLY|ANNUAL") String billingPeriod,
            @DecimalMin("0.01") @DecimalMax("9999999999") BigDecimal listPrice,
            @NotNull @DecimalMin("0") @DecimalMax("100") BigDecimal discountPercent, LocalDate validUntil,
            @Size(max = 4000) String notes) {
    }

    public record VersionRequest(@NotNull Long version) {
    }

    public record ProposalStatusRequest(@NotNull Long version,
            @NotBlank @Pattern(regexp = "SENT|ACCEPTED|DECLINED|WITHDRAWN") String status) {
    }

    public record DiscountLimit(UUID ruleId, String ruleCode, String ruleName, String approverPermission,
            BigDecimal abovePercent, long version) {
    }

    public record DiscountLimitRequest(@NotNull Long version,
            @NotNull @DecimalMin("0") @DecimalMax("99.99") BigDecimal abovePercent, @NotBlank @Size(max = 500) String reason) {
    }

    /** How likely a deal at an open stage is to be won, for the weighted value of a pipeline forecast. */
    public record StageWeight(String stage, BigDecimal weightPercent, long version, Instant updatedAt) {
    }

    public record StageWeightRequest(@NotNull Long version,
            @NotNull @DecimalMin("0") @DecimalMax("100") BigDecimal weightPercent, @NotBlank @Size(max = 500) String reason) {
    }
}
