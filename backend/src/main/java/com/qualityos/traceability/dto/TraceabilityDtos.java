package com.qualityos.traceability.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.qualityos.inspection.dto.InspectionDtos.InspectionHistory;
import com.qualityos.quality.dto.QualityDtos.CapaHistory;
import com.qualityos.quality.dto.QualityDtos.NcrHistory;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class TraceabilityDtos {

    private TraceabilityDtos() {
    }

    public record SaveCustomerRequest(
            @NotBlank @Size(max = 50) String code,
            @NotBlank @Size(max = 200) String name,
            @Size(max = 15) @com.qualityos.common.validation.Gstin String gstin,
            @Size(max = 200) String contactPerson,
            @Email @Size(max = 254) String email,
            @Size(max = 30) String phone,
            @Size(max = 500) String address) {
    }

    public record CustomerResponse(
            UUID id,
            String code,
            String name,
            String gstin,
            String contactPerson,
            String email,
            String phone,
            String address) {
    }

    public record CreateBatchRequest(
            @NotNull UUID productId,
            @NotNull UUID facilityId,
            @NotNull @Positive @Digits(integer = 12, fraction = 6) BigDecimal plannedQuantity,
            /* The unit the quantity is in, when not the item's own. */
            UUID uomId) {
    }

    /** Names one source: a received lot or an earlier production batch. */
    public record ConsumeRequest(
            UUID receiptItemId,
            UUID parentBatchId,
            @NotNull @Positive @Digits(integer = 12, fraction = 6) BigDecimal quantity,
            /* The unit the quantity is in. Left out, it is the lot's or batch's own unit. */
            UUID uomId) {
    }

    public record CompleteBatchRequest(
            @NotNull @Positive @Digits(integer = 12, fraction = 6) BigDecimal producedQuantity,
            UUID uomId,
            @Size(max = 1000) String yieldReason) {
    }

    public record AddSerialsRequest(@NotEmpty @Size(max = 10000) List<@NotBlank @Size(max = 100) String> serialNumbers) {
    }

    public record ConsumptionRef(UUID id, UUID childBatchId, UUID lotId, UUID parentBatchId, BigDecimal quantity) {
    }

    /** Names one target: a lot, or a consumption. The change fields left null stay as they are. */
    public record CreateCorrectionRequest(
            UUID receiptItemId,
            UUID consumptionId,
            @NotBlank @Size(max = 1000) String reason,
            UUID materialId,
            UUID supplierId,
            @Size(max = 100) String supplierBatch,
            @Positive @Digits(integer = 12, fraction = 6) BigDecimal quantity,
            UUID correctedLotId,
            /* The unit the quantity is in. Left out, it is the lot's or batch's own: the corrected lot's, when there is one. */
            UUID uomId,
            /* To correct a batch's serial numbers: the batch, and those that are wrong. */
            UUID productionBatchId,
            @Size(max = 500) List<@NotBlank @Size(max = 100) String> serialNumbers,
            /* What each should have been, in the same order. Left out, the numbers are removed. */
            @Size(max = 500) List<@NotBlank @Size(max = 100) String> correctedSerialNumbers) {
    }

    /** @param impactAcknowledged required when the material has gone further than the lot itself */
    public record ApproveCorrectionRequest(@Size(max = 1000) String note, boolean impactAcknowledged) {
    }

    public record CorrectionNoteRequest(@NotBlank @Size(max = 1000) String note) {
    }

    /** Records made before a rule existed that do not meet it. {@code total} may be more than are listed. */
    public record DataCheck(String code, long total, List<DataCheckRecord> records) {
    }

    public record DataCheckRecord(String reference, String detail, String link) {
    }

    public record CorrectionChange(String field, String originalValue, String correctedValue) {
    }

    public record CorrectionApprovalView(UUID approverId, String approverName, String note, Instant at) {
    }

    /** How far the material has gone. Anything here calls for a second approver. */
    /** @param transferredLots parts of the lot received at other plants, which a correction of what it is also changes */
    public record CorrectionImpact(
            boolean inspected, List<String> batches, List<String> customers, List<String> transferredLots) {
    }

    /**
     * Where the goods an inspection checked went: the production batches they became part of, and the customers who
     * still hold them or what was made from them. Recalls start from production batches, so {@code recallable} lists
     * the batches a recall would cover, the inspected batch first when it is one.
     */
    public record InspectionReach(String inspected, List<String> usedIn, List<String> customers, List<String> recallable) {
    }

    public record CorrectionSummary(
            UUID id,
            String correctionNumber,
            String targetType,
            String status,
            String subject,
            String reason,
            String requestedByName,
            Instant createdAt) {
    }

    public record CorrectionDetail(
            UUID id,
            String correctionNumber,
            String targetType,
            String status,
            String subject,
            UUID productionBatchId,
            String reason,
            UUID requestedBy,
            String requestedByName,
            Instant createdAt,
            boolean additionalApproval,
            int approvalsNeeded,
            List<CorrectionChange> changes,
            List<CorrectionApprovalView> approvals,
            CorrectionImpact impact,
            String decisionNote,
            Instant appliedAt) {
    }

    public record ProductionBatchView(
            UUID id,
            String batchNumber,
            UUID productId,
            String productCode,
            String productName,
            UUID uomId,
            UUID facilityId,
            String status,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal plannedQuantity,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal producedQuantity,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal availableQuantity,
            Instant createdAt,
            Instant completedAt,
            java.time.LocalDate expiryDate,
            boolean expired,
            String yieldReason) {
    }

    public record ExpiryRequest(@jakarta.validation.constraints.NotNull java.time.LocalDate expiryDate,
            @NotBlank @Size(max = 500) String reason) {
    }

    public record ReverseRequest(@NotBlank @Size(max = 500) String reason) {
    }

    /** @param reversalReason set when this entry was corrected, and then it no longer counts */
    public record Consumption(
            UUID id,
            String sourceBatch,
            String description,
            /* In the source's unit, which is what was taken from it. */
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal quantity,
            UUID uomId,
            /* As typed, when it was typed in another unit or named one. */
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal enteredQuantity,
            UUID enteredUomId,
            Instant at,
            String reversalReason) {
    }

    public record BatchDetail(ProductionBatchView batch, List<Consumption> consumptions, List<String> serialNumbers,
            boolean takesSerials) {
    }

    public record DispatchItemRequest(
            @NotNull UUID productionBatchId,
            @NotNull @Positive @Digits(integer = 12, fraction = 6) BigDecimal quantity,
            @Size(max = 10000) List<@NotBlank @Size(max = 100) String> serialNumbers,
            /* The unit the quantity is in, when not the item's own. */
            UUID uomId) {
    }

    /**
     * @param recallOverrideReason why goods under an open recall must still go out. Only someone who can manage recalls
     *     may give one, and it is ignored when nothing in the dispatch is under recall
     */
    public record CreateDispatchRequest(
            @NotNull UUID customerId,
            @NotNull LocalDate dispatchedOn,
            @Size(max = 200) String reference,
            @NotEmpty List<@Valid DispatchItemRequest> items,
            @Size(max = 1000) String recallOverrideReason) {
    }

    public record DispatchLine(
            UUID id,
            String batchNumber,
            String productCode,
            String productName,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal quantity,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal returnedQuantity,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal expectedQuantity,
            /* The unit the batch is counted in, such as LTR or PCS. */
            String unit,
            UUID batchId,
            UUID productId,
            /* As typed in another unit, such as "5 CTN"; else null. */
            String entered) {
    }

    public record ReturnLineRequest(
            @NotNull UUID dispatchItemId,
            @NotNull @Positive @Digits(integer = 12, fraction = 6) BigDecimal quantity,
            @Size(max = 10000) List<@NotBlank @Size(max = 100) String> serialNumbers,
            /* The unit the quantity is in, when not the item's own. */
            UUID uomId) {
    }

    public record ConfirmShipmentRequest(
            @NotNull LocalDate shippedOn,
            @Size(max = 200) String carrierReference) {
    }

    /** @param expected the goods are on their way, and {@code reversalDate} is when they should arrive */
    public record CreateReversalRequest(
            @NotBlank @Size(max = 100) String returnReference,
            @NotNull LocalDate reversalDate,
            @NotBlank @Size(max = 1000) String reason,
            Boolean expected,
            @NotEmpty List<@Valid ReturnLineRequest> items,
            /* Something was wrong with the goods, so the return raises an NCR. Left out, it does not. */
            Boolean qualityComplaint) {

        public boolean isExpected() {
            return Boolean.TRUE.equals(expected);
        }

        public boolean isQualityComplaint() {
            return Boolean.TRUE.equals(qualityComplaint);
        }
    }

    public record ReceiveReturnRequest(@NotNull LocalDate receivedOn) {
    }

    /** A return line, as inspection needs to see it. */
    public record ReturnedGoods(UUID id, UUID productionBatchId, BigDecimal quantity) {
    }

    public record ReversalItemView(
            UUID id,
            UUID dispatchItemId,
            String batchNumber,
            String productCode,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal quantity,
            List<String> serialNumbers,
            String status,
            String disposition,
            String unit,
            /* As typed in another unit, such as "5 CTN"; else null. */
            String entered) {
    }

    public record ReversalView(
            UUID id,
            String reversalNumber,
            UUID dispatchId,
            String dispatchNumber,
            String customerName,
            String returnReference,
            LocalDate reversalDate,
            String reason,
            String status,
            String recordedByName,
            Instant createdAt,
            Instant closedAt,
            List<ReversalItemView> items,
            /* The NCR the return raised as a quality complaint, if any. */
            UUID ncrId,
            String ncrNumber) {
    }

    /** @param status NOT_REVERSED, PARTIALLY_REVERSED or FULLY_REVERSED */
    /**
     * A complaint about a dispatch with nothing sent back, such as a phone call.
     *
     * @param dispatchItemId the line it is about, or null for the whole dispatch
     */
    public record CreateComplaintRequest(
            @NotBlank @Size(max = 100) String reference,
            @NotNull LocalDate receivedOn,
            @NotNull @jakarta.validation.constraints.Pattern(regexp = "CRITICAL|MAJOR|MINOR") String severity,
            @NotBlank @Size(max = 3000) String description,
            UUID dispatchItemId) {
    }

    public record ReversalSummary(
            UUID dispatchId,
            String status,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal dispatchedQuantity,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal reversedQuantity,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal remainingQuantity,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal expectedQuantity,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal pendingQuantity,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal acceptedQuantity,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal rejectedQuantity,
            /* The same quantities by unit, such as "400 LTR · 5 PCS": the numbers above add up lines of any unit. */
            Labels labels) {

        public record Labels(String dispatched, String reversed, String pending, String remaining) {
        }
    }

    public record DispatchResponse(
            UUID id,
            String dispatchNumber,
            UUID customerId,
            String customerName,
            LocalDate dispatchedOn,
            String reference,
            List<DispatchLine> lines,
            Instant createdAt,
            String reversalReason,
            Instant reversedAt,
            LocalDate shippedOn,
            String carrierReference) {
    }

    /** @param matchedOn which field the term was found in */
    /** @param serialNumber set when the hit is one unit, not a batch or a lot */
    public record SearchHit(String batchNumber, String serialNumber, String kind, String description, String matchedOn) {
    }

    /** A lot or a production batch in a trace. */
    public record TraceNode(
            UUID id,
            String kind,
            String batchNumber,
            String code,
            String name,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal quantity,
            UUID uomId,
            String status,
            String supplierName,
            String supplierBatch,
            String receiptNumber,
            String purchaseOrderNumber) {
    }

    public record TraceEdge(
            String fromBatch, String toBatch, @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal quantity) {
    }

    /** @param dateOnly the event has a day but no time, such as a receipt dated by its GRN: show the day alone */
    public record TimelineEvent(
            Instant at, String kind, String title, String batchNumber, String status, String link, boolean dateOnly) {

        public TimelineEvent(Instant at, String kind, String title, String batchNumber, String status, String link) {
            this(at, kind, title, batchNumber, status, link, false);
        }
    }

    /**
     * What a person with this permission may see of a batch's history. Inspections, NCRs and CAPAs are left out
     * for anyone who could not open them directly.
     */
    /**
     * What one dispatch sent, in one unit, to a customer it reached or may have reached. A customer stays listed after
     * returning everything.
     *
     * @param outstandingQuantity what the customer still holds, as far as anyone has recorded
     * @param unit the unit of the batches it sent, or null when they have none
     */
    public record RecallLine(
            UUID dispatchId,
            String dispatchNumber,
            UUID customerId,
            String customerName,
            LocalDate dispatchedOn,
            LocalDate shippedOn,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal quantity,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal returnedQuantity,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal outstandingQuantity,
            String unit) {

        public String quantityLabel() {
            return com.qualityos.common.util.Quantities.label(quantity, unit);
        }

        public String returnedLabel() {
            return com.qualityos.common.util.Quantities.label(returnedQuantity, unit);
        }

        public String outstandingLabel() {
            return com.qualityos.common.util.Quantities.label(outstandingQuantity, unit);
        }
    }

    /** @param returned this unit came back from this dispatch */
    public record SerialDelivery(
            UUID dispatchId,
            String dispatchNumber,
            String customerName,
            LocalDate dispatchedOn,
            LocalDate shippedOn,
            boolean returned) {
    }

    public record SerialTrace(
            String serialNumber,
            String batchNumber,
            String productCode,
            String productName,
            String batchStatus,
            Instant manufacturedAt,
            List<InspectionHistory> inspections,
            List<SerialDelivery> deliveries) {
    }

    /** One unit in search results. The dispatch shown is where the unit is now, or where it last came back from. */
    public record SerialSearchResult(
            String serialNumber,
            String productCode,
            String productName,
            String batchNumber,
            String facilityName,
            Instant manufacturedAt,
            String inspectionStatus,
            String qualityStatus,
            String dispatchStatus,
            String customerName,
            String dispatchNumber,
            LocalDate dispatchedOn) {
    }

    public record SerialFilter(
            String query,
            String field,
            UUID facilityId,
            LocalDate madeFrom,
            LocalDate madeTo,
            LocalDate dispatchedFrom,
            LocalDate dispatchedTo) {
    }

    /** What a recall covers: the batches named, everything made from them, and where it all went. */
    public record RecallScope(
            List<ProductionBatchView> batches,
            List<DispatchResponse> dispatches,
            List<RecallLine> lines,
            List<String> serialNumbers,
            List<InspectionHistory> inspections,
            List<NcrHistory> ncrs) {
    }

    public record TraceReport(
            TraceNode subject,
            List<TraceNode> backward,
            List<TraceNode> forward,
            List<TraceEdge> edges,
            List<DispatchResponse> dispatches,
            List<ReversalView> returns,
            List<String> affectedCustomers,
            List<String> unconfirmedCustomers,
            List<RecallLine> recall,
            List<String> serialNumbers,
            List<InspectionHistory> inspections,
            List<NcrHistory> ncrs,
            List<CapaHistory> capas,
            List<TimelineEvent> timeline) {
    }

    /** Parts of lots and batches sent from one plant to another. Each line names a lot or a batch, not both. */
    public record CreateTransferRequest(
            @NotNull UUID fromFacilityId,
            @NotNull UUID toFacilityId,
            @NotNull LocalDate sentOn,
            @Size(max = 1000) String note,
            @NotEmpty @Size(max = 50) List<@Valid @NotNull TransferLineRequest> items) {
    }

    public record TransferLineRequest(
            UUID lotId,
            UUID batchId,
            @NotNull @Positive @Digits(integer = 12, fraction = 6) BigDecimal quantity,
            @Size(max = 10000) List<@NotBlank @Size(max = 100) String> serialNumbers,
            /* The unit the quantity is in, when not the item's own. */
            UUID uomId) {
    }

    public record ReceiveTransferRequest(@NotNull LocalDate receivedOn) {
    }

    public record CancelTransferRequest(@NotBlank @Size(max = 1000) String reason) {
    }

    /** A line of a transfer: what was sent, and once received, the lot or batch it became at the other plant. */
    public record TransferLine(
            String kind,
            UUID sourceId,
            String sourceNumber,
            String itemCode,
            String itemName,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal quantity,
            UUID uomId,
            UUID receivedId,
            String receivedNumber,
            String unit,
            /* As typed in another unit, such as "5 CTN"; else null. */
            String entered) {
    }

    public record TransferResponse(
            UUID id,
            String transferNumber,
            UUID fromFacilityId,
            String fromFacilityName,
            UUID toFacilityId,
            String toFacilityName,
            String status,
            LocalDate sentOn,
            LocalDate receivedOn,
            String note,
            String cancelReason,
            Instant createdAt,
            List<TransferLine> items) {
    }
}
