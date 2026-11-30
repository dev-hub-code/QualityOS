package com.qualityos.product.entity;

import com.qualityos.common.persistence.TenantOwnedEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "products")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Product extends TenantOwnedEntity {

    public enum Type { FINISHED, SEMI_FINISHED }

    /** Whether each unit has a serial number: as the organisation decides, or whatever it decides. */
    public enum SerialTracking { ORGANISATION, ALWAYS, NEVER }

    private String code;
    private String name;
    private String description;

    @Enumerated(EnumType.STRING)
    private Type productType;

    private UUID categoryId;
    private UUID uomId;
    private String currentRevision = "A";
    private Instant archivedAt;

    @Enumerated(EnumType.STRING)
    private SerialTracking serialTracking = SerialTracking.ORGANISATION;

    /** What a batch may make of what was planned, in percent; both null when any yield will do. */
    private java.math.BigDecimal yieldMinPercent;
    private java.math.BigDecimal yieldMaxPercent;

    /** Days a batch keeps after it is completed, or null when it does not expire. */
    private Integer shelfLifeDays;

    /** For a repacked product: a batch expires no later than the lots and batches it was made from. */
    private boolean expiresWithContents;

    public Product(String code) {
        this.code = code;
    }
}
