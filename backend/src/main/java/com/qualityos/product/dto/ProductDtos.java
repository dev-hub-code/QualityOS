package com.qualityos.product.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.qualityos.material.dto.MaterialDtos.SpecificationResponse;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class ProductDtos {

    private ProductDtos() {
    }

    public record SaveProductRequest(
            @NotBlank @Size(max = 50) String code,
            @NotBlank @Size(max = 200) String name,
            @Size(max = 1000) String description,
            @NotBlank @Size(max = 20) String productType,
            UUID categoryId,
            @NotNull UUID uomId,
            Long version,
            @jakarta.validation.constraints.Min(1) @jakarta.validation.constraints.Max(36500) Integer shelfLifeDays,
            Boolean expiresWithContents,
            com.qualityos.product.entity.Product.SerialTracking serialTracking,
            @Positive @Digits(integer = 4, fraction = 3) BigDecimal yieldMinPercent,
            @Positive @Digits(integer = 4, fraction = 3) BigDecimal yieldMaxPercent) {
    }

    public record ProductResponse(
            UUID id,
            String code,
            String name,
            String description,
            String productType,
            UUID categoryId,
            UUID uomId,
            String currentRevision,
            long version,
            Integer shelfLifeDays,
            boolean expiresWithContents,
            String serialTracking,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal yieldMinPercent,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal yieldMaxPercent) {
    }

    public record ProductDetail(
            ProductResponse product,
            List<RevisionResponse> revisions,
            List<SpecificationResponse> specifications,
            List<BillOfMaterialResponse> materials) {
    }

    public record AddRevisionRequest(
            @NotBlank @Size(max = 20) String revision,
            @Size(max = 1000) String changeNote,
            @NotNull LocalDate effectiveFrom) {
    }

    public record RevisionResponse(UUID id, String revision, String changeNote, LocalDate effectiveFrom) {
    }

    public record AddMaterialRequest(
            @NotNull UUID materialId,
            @NotNull @Positive @Digits(integer = 12, fraction = 6) BigDecimal quantityPerUnit,
            @NotNull UUID uomId) {
    }

    public record BillOfMaterialResponse(
            UUID id,
            UUID materialId,
            String materialCode,
            String materialName,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal quantityPerUnit,
            UUID uomId) {
    }

    /** What a product asks of its batches. {@code serials} is ORGANISATION, ALWAYS or NEVER. */
    public record BatchRules(Integer shelfLifeDays, boolean withContents, String serials, BigDecimal yieldMin,
            BigDecimal yieldMax) {

        public boolean alwaysSerial() {
            return "ALWAYS".equals(serials);
        }

        public boolean hasYield() {
            return yieldMin != null;
        }

        /** What was made of what was planned, in percent. */
        public static BigDecimal yield(BigDecimal planned, BigDecimal made) {
            return made.multiply(BigDecimal.valueOf(100)).divide(planned, 2, java.math.RoundingMode.HALF_UP);
        }

        /** Compared without rounding, so 89.999 is not within 90. */
        public boolean yieldInRange(BigDecimal planned, BigDecimal made) {
            BigDecimal scaled = made.multiply(BigDecimal.valueOf(100));
            return !hasYield() || scaled.compareTo(planned.multiply(yieldMin)) >= 0
                    && scaled.compareTo(planned.multiply(yieldMax)) <= 0;
        }
    }

    public record ProductReference(UUID id, String code, String name, UUID uomId) {
    }
}
