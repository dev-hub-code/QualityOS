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

public final class PromotionDtos {

    private PromotionDtos() {
    }

    /**
     * A promotion code. Status DRAFT, IN_REVIEW, LIVE, PAUSED or ENDED. Uses count invoices raised with it and not
     * replaced; paid uses and the discount given count paid invoices only. Plans and cycles are null for any.
     * Mine: the reader wrote or changed it, so may not make it live.
     */
    public record Promotion(UUID id, String number, String code, String description, BigDecimal percent,
            LocalDate startsOn, LocalDate endsOn, Integer maxUses, int uses, int paidUses, BigDecimal discountGiven,
            List<UUID> planIds, List<String> planNames, List<String> cycles, String status, String createdBy,
            String editedBy, Instant submittedAt, String decidedBy, Instant decidedAt, String decisionNote,
            Instant liveAt, String endedBy, Instant endedAt, String endedNote, boolean mine, Instant createdAt,
            Instant updatedAt, long version) {
    }

    /** An invoice a code was used on. */
    public record Redemption(UUID id, String organisation, String invoiceNumber, String planName, BigDecimal listPrice,
            BigDecimal discount, String invoiceStatus, Instant createdAt) {
    }

    public record PromotionDetail(Promotion promotion, List<Redemption> redemptions) {
    }

    public record TermsRequest(
            Long version,
            @NotBlank @Pattern(regexp = "(?i)^[A-Z0-9][A-Z0-9-]{3,29}$") String code,
            @NotBlank @Size(max = 300) String description,
            @NotNull @DecimalMin(value = "0.01") @DecimalMax(value = "50") BigDecimal percent,
            @NotNull LocalDate startsOn,
            LocalDate endsOn,
            @Min(1) @Max(1_000_000) Integer maxUses,
            List<UUID> planIds,
            List<@Pattern(regexp = "MONTHLY|ANNUAL") String> cycles) {
    }

    public record VersionRequest(@NotNull Long version) {
    }

    public record DecideRequest(@NotNull Long version, @NotNull @Pattern(regexp = "APPROVE|RETURN") String decision,
            @Size(max = 1000) String note) {
    }

    public record StateRequest(@NotNull Long version, @NotNull @Pattern(regexp = "PAUSE|RESUME|END") String action,
            @Size(max = 1000) String note) {
    }
}
