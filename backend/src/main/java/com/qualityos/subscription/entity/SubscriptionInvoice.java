package com.qualityos.subscription.entity;

import com.qualityos.common.persistence.TenantOwnedEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "subscription_invoices")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SubscriptionInvoice extends TenantOwnedEntity {

    public enum Status { ISSUED, PAID, VOID }

    private UUID subscriptionId;
    private String invoiceNumber;
    private UUID planId;
    private String planName;

    @Enumerated(EnumType.STRING)
    private Subscription.Cycle billingCycle;

    private BigDecimal amount;
    private BigDecimal taxPercent;
    private BigDecimal taxAmount;
    private BigDecimal total;

    @Enumerated(EnumType.STRING)
    private Status status = Status.ISSUED;

    private String buyerName;
    private String buyerGstin;
    private String buyerAddress;
    private LocalDate issuedOn;
    private LocalDate dueOn;
    private Instant paidAt;
    private Instant periodStartsAt;
    private Instant periodEndsAt;
    private String taxTreatment;
    private String placeOfSupply;
    private BigDecimal cgstAmount;
    private BigDecimal sgstAmount;
    private BigDecimal igstAmount;
    private String sacCode;
    private String sellerGstin;
    @lombok.Setter
    private Instant overdueNotifiedAt;
    /** Before any credit for unused time. Null on invoices raised before proration. */
    private BigDecimal listPrice;
    private BigDecimal prorationCredit;
    private String prorationNote;
    /** The promotion code it was raised with, what that code took off and how much, before any credit. */
    private String promotionCode;
    private BigDecimal promotionPercent;
    private BigDecimal promotionDiscount;
    private int extraDays;
    /** When its credit was worked out. */
    private Instant quotedAt;
    /** Credit used up between the quote and the payment, taken off the period instead. */
    private BigDecimal prorationLapsed = BigDecimal.ZERO;
    /** When what was left of it went to another plan, or its access was ended. It is never credited again. */
    private Instant creditedAt;
    /** How much of it went to another plan, before GST, and so cannot be refunded as well. */
    private BigDecimal creditedAmount = BigDecimal.ZERO;
    /** The end of the period this invoice was raised on its own to renew. */
    private Instant renewsPeriodEnding;

    public SubscriptionInvoice(UUID subscriptionId, String invoiceNumber) {
        this.subscriptionId = subscriptionId;
        this.invoiceNumber = invoiceNumber;
    }
}
