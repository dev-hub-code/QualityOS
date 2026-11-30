package com.qualityos.traceability.entity;

import com.qualityos.common.persistence.TenantOwnedEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** Append-only: the database refuses any change. */
@Getter
@Entity
@Table(name = "dispatch_items")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class DispatchItem extends TenantOwnedEntity {

    private UUID dispatchId;
    private UUID productionBatchId;
    private BigDecimal quantity;

    /** As typed, when it was in another unit. */
    private BigDecimal enteredQuantity;
    private UUID enteredUomId;

    public DispatchItem(UUID dispatchId, UUID productionBatchId, BigDecimal quantity) {
        this.dispatchId = dispatchId;
        this.productionBatchId = productionBatchId;
        this.quantity = quantity;
    }

    public DispatchItem enteredAs(BigDecimal typed, UUID uomId) {
        // Typed in the item's own unit, there is nothing more to keep.
        boolean other = uomId != null && typed.compareTo(quantity) != 0;
        this.enteredQuantity = other ? typed : null;
        this.enteredUomId = other ? uomId : null;
        return this;
    }
}
