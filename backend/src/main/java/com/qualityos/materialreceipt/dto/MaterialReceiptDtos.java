package com.qualityos.materialreceipt.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class MaterialReceiptDtos {

    private MaterialReceiptDtos() {
    }

    /** One order line may appear several times, when a delivery holds several supplier batches. */
    public record CreateReceiptRequest(
            @NotNull UUID purchaseOrderId,
            @NotNull LocalDate receivedOn,
            @Size(max = 100) String deliveryNote,
            @Size(max = 1000) String notes,
            @NotEmpty List<@Valid ReceiptItemRequest> items) {
    }

    public record ReceiptItemRequest(
            @NotNull UUID purchaseOrderItemId,
            @NotBlank @Size(max = 100) String supplierBatch,
            @NotNull @Positive @Digits(integer = 12, fraction = 6) BigDecimal quantity,
            /* The lot's last day of use. Left out, it is the receipt date plus the material's shelf life, if any. */
            LocalDate expiryDate,
            /* The unit the quantity is counted in, such as DRUM, when not the material's own. */
            UUID uomId) {

        public ReceiptItemRequest(UUID purchaseOrderItemId, String supplierBatch, BigDecimal quantity,
                LocalDate expiryDate) {
            this(purchaseOrderItemId, supplierBatch, quantity, expiryDate, null);
        }
    }

    public record VoidReceiptRequest(@NotBlank @Size(max = 1000) String reason) {
    }

    public record ReceiptSummary(
            UUID id,
            String grnNumber,
            UUID purchaseOrderId,
            UUID supplierId,
            String supplierName,
            LocalDate receivedOn,
            String status) {
    }

    public record ReceiptDetail(
            UUID id,
            String grnNumber,
            UUID purchaseOrderId,
            UUID supplierId,
            String supplierName,
            UUID facilityId,
            LocalDate receivedOn,
            String deliveryNote,
            String notes,
            String status,
            String voidReason,
            List<ReceiptItemResponse> items) {
    }

    public record ReceiptItemResponse(
            UUID id,
            UUID purchaseOrderItemId,
            UUID materialId,
            String materialCode,
            String materialName,
            UUID uomId,
            String supplierBatch,
            String internalBatch,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal quantity,
            boolean inspectionRequired,
            String inspectionStatus,
            String disposition,
            LocalDate expiryDate,
            /* As counted, such as 4 DRUM, when that was not the material's own unit; quantity is then 800 KG. */
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal enteredQuantity,
            UUID enteredUomId) {
    }

    /** A received batch, as the inspection module sees it. */
    public record ReceivedBatch(
            UUID itemId,
            UUID receiptId,
            String grnNumber,
            LocalDate receivedOn,
            UUID supplierId,
            String supplierName,
            UUID facilityId,
            UUID materialId,
            String materialCode,
            String materialName,
            String supplierBatch,
            String internalBatch,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal quantity,
            /* The unit of quantity: the material's own. */
            UUID uomId,
            /* What the clerk counted when it was in another unit, such as 2 REEL; else both null. */
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal enteredQuantity,
            UUID enteredUomId) {
    }

    /** A lot as traceability and production see it. */
    public record LotView(
            UUID itemId,
            String grnNumber,
            LocalDate receivedOn,
            UUID purchaseOrderId,
            UUID supplierId,
            String supplierName,
            UUID materialId,
            String materialCode,
            String materialName,
            String supplierBatch,
            String internalBatch,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal quantity,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal remainingQuantity,
            UUID uomId,
            String inspectionStatus,
            String disposition,
            boolean released,
            /* Set aside for work orders, out of what remains. */
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal reservedQuantity,
            UUID facilityId,
            /* The last day the lot may be used, or null when it does not expire. */
            LocalDate expiryDate) {

        /** What ordinary consumption can still take. */
        public BigDecimal freeQuantity() {
            return remainingQuantity.subtract(reservedQuantity);
        }
    }

    /** The approved values for a lot. A null leaves that field as it is. */
    public record LotCorrection(UUID materialId, UUID supplierId, String supplierBatch, BigDecimal quantity) {
    }

    /** @param affectedItems the lots whose supplier or material changed, for updating what refers to them */
    public record AppliedLotCorrection(List<UUID> affectedItems) {
    }
}
