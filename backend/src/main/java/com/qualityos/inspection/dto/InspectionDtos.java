package com.qualityos.inspection.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.qualityos.inspection.dto.TemplateDtos.SpecSnapshot;
import com.qualityos.inspection.entity.Inspection;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import com.qualityos.calibration.dto.CalibrationDtos.UsedInstrument;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class InspectionDtos {

    private InspectionDtos() {
    }

    /** Names one subject: a received lot, a production batch, or goods a customer returned. */
    public record CreateInspectionRequest(
            UUID receiptItemId,
            UUID productionBatchId,
            UUID returnItemId,
            /* Left out, the one template that fits is used. */
            UUID templateId) {
    }

    public record ExecuteRequest(@NotEmpty List<@Valid ResultRequest> results) {
    }

    public record RecordInstrumentsRequest(@NotEmpty @Size(max = 50) List<@NotNull UUID> instrumentIds) {
    }

    public record ResultRequest(
            @NotBlank @Size(max = 50) String parameterCode,
            @Min(1) int sampleNumber,
            @Digits(integer = 12, fraction = 6) BigDecimal valueNumeric,
            @Size(max = 500) String valueText,
            Boolean valueBoolean,
            LocalDate valueDate,
            @Size(max = 1000) String remarks,
            /* The instrument that took the measurement. It is recorded as used on the inspection, if not already. */
            UUID instrumentId,
            /* When it was measured, for a result recorded offline and sent later. Null means now. */
            Instant measuredAt) {

        public ResultRequest(String parameterCode, int sampleNumber, BigDecimal valueNumeric, String valueText,
                Boolean valueBoolean, LocalDate valueDate, String remarks) {
            this(parameterCode, sampleNumber, valueNumeric, valueText, valueBoolean, valueDate, remarks, null, null);
        }
    }

    public record ApproveRequest(Inspection.Result result, @Size(max = 1000) String note) {
    }

    public record SendBackRequest(@NotBlank @Size(max = 1000) String note) {
    }

    public record DispositionRequest(@NotNull Inspection.Disposition disposition, @Size(max = 1000) String note,
            @Size(max = 500) String recallReleaseReason) {
    }

    public record InspectionSummary(
            UUID id,
            String inspectionNumber,
            String inspectionType,
            String supplierName,
            String materialCode,
            String materialName,
            String batchNumber,
            String status,
            String evaluatedResult,
            String finalResult,
            String disposition,
            Instant createdAt) {
    }

    public record InspectionDetail(
            UUID id,
            String inspectionNumber,
            String inspectionType,
            UUID receiptItemId,
            UUID productionBatchId,
            String supplierName,
            String materialCode,
            String materialName,
            String batchNumber,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal quantity,
            /* The unit of quantity: the lot's material's, or the batch's product's. */
            UUID uomId,
            /* The lot as it was received when counted in another unit, such as 2 REEL for 8000 PCS; else both null. */
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal enteredQuantity,
            UUID enteredUomId,
            int sampleSize,
            /* Under double sampling: the first sample was inconclusive, and the sample size includes the second. */
            boolean secondSampleDrawn,
            String status,
            String evaluatedResult,
            String finalResult,
            String disposition,
            Instant submittedAt,
            Instant approvedAt,
            SpecSnapshot specification,
            List<ResultResponse> results,
            List<DecisionResponse> decisions,
            List<UsedInstrument> instruments,
            /* The earlier inspection this one checks again, after a failed calibration; else null. */
            InspectionLink reinspectionOf,
            /* The latest inspection checking this one's goods again; else null. */
            InspectionLink reinspectedBy) {
    }

    public record InspectionLink(UUID id, String inspectionNumber, String status) {
    }

    public record ResultResponse(
            String parameterCode,
            int sampleNumber,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal valueNumeric,
            String valueText,
            Boolean valueBoolean,
            LocalDate valueDate,
            String evaluation,
            String remarks,
            UUID instrumentId,
            Instant measuredAt) {
    }

    public record DecisionResponse(String decision, String note, UUID decidedBy, Instant decidedAt) {
    }

    /** One inspection as a trace shows it. */
    public record InspectionHistory(
            UUID id,
            String inspectionNumber,
            String inspectionType,
            String batchNumber,
            String status,
            String finalResult,
            String disposition,
            java.time.Instant createdAt,
            UUID returnItemId) {
    }

    /** Why an inspection is cancelled, kept in the audit trail. */
    public record CancelInspectionRequest(@jakarta.validation.constraints.Size(max = 1000) String reason) {
    }
}
