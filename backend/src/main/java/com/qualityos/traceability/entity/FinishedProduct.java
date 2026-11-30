package com.qualityos.traceability.entity;

import com.qualityos.common.persistence.TenantOwnedEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Entity
@Table(name = "finished_products")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class FinishedProduct extends TenantOwnedEntity {

    @Setter
    private String serialNumber;
    private UUID productionBatchId;

    @Setter
    private UUID dispatchItemId;


    /** The transfer taking it to another plant, until that is received or cancelled. */
    @Setter
    private UUID transferItemId;

    public FinishedProduct(String serialNumber, UUID productionBatchId) {
        this.serialNumber = serialNumber;
        this.productionBatchId = productionBatchId;
    }

    /** In its batch's plant, neither dispatched nor on its way elsewhere. */
    public boolean isOnHand() {
        return dispatchItemId == null && transferItemId == null;
    }

    /** It belongs to the batch that arrived, so it ships from there; that batch leads back to the one that made it. */
    public void arrivedIn(UUID batchId) {
        this.productionBatchId = batchId;
        this.transferItemId = null;
    }
}
