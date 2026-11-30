package com.qualityos.subscription.repository;

import com.qualityos.subscription.entity.GatewayOrder;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface GatewayOrderRepository extends JpaRepository<GatewayOrder, UUID> {

    Optional<GatewayOrder> findByProviderAndGatewayOrderId(String provider, String gatewayOrderId);

    /** Held while settling, so that a webhook and the customer's return cannot both apply one payment. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from GatewayOrder o where o.provider = ?1 and o.gatewayOrderId = ?2")
    Optional<GatewayOrder> lockByProviderAndGatewayOrderId(String provider, String gatewayOrderId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from GatewayOrder o where o.id = ?1")
    Optional<GatewayOrder> lockById(java.util.UUID id);

    boolean existsByProviderAndGatewayOrderIdStartingWith(String provider, String prefix);

    boolean existsByProviderAndGatewayOrderId(String provider, String gatewayOrderId);

    @Query("select o.gatewayOrderId from GatewayOrder o where o.provider = ?1 and o.createdAt < ?2"
            + " and ((o.status in ?3 and o.createdAt > ?4) or (o.status = ?5 and o.createdAt > ?6))")
    List<String> findUnconfirmed(String provider, java.time.Instant before,
            java.util.Collection<GatewayOrder.Status> open, java.time.Instant openSince,
            GatewayOrder.Status paid, java.time.Instant paidSince);

    List<GatewayOrder> findByInvoiceIdAndStatusInOrderByCreatedAtDesc(
            UUID invoiceId, java.util.Collection<GatewayOrder.Status> statuses);
}
