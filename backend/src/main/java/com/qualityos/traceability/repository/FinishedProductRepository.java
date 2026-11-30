package com.qualityos.traceability.repository;

import com.qualityos.traceability.entity.FinishedProduct;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface FinishedProductRepository extends JpaRepository<FinishedProduct, UUID> {

    List<FinishedProduct> findByProductionBatchIdOrderBySerialNumber(UUID batchId);

    List<FinishedProduct> findByProductionBatchIdInOrderBySerialNumber(Collection<UUID> batchIds);

    long countByProductionBatchId(UUID batchId);

    long countByProductionBatchIdAndDispatchItemIdIsNullAndTransferItemIdIsNull(UUID batchId);

    long countByProductionBatchIdAndTransferItemIdIsNull(UUID batchId);

    boolean existsByDispatchItemId(UUID dispatchItemId);

    List<FinishedProduct> findBySerialNumberIn(Collection<String> serialNumbers);

    List<FinishedProduct> findBySerialNumberContainingIgnoreCaseOrderBySerialNumber(String term, Pageable pageable);

    // Units move in one statement, however many there are. Updated one by one, each update can read every unit the
    // organisation has, when the database's statistics do not know the organisation yet. Units already loaded keep
    // their old values, so nothing may read them again in the same transaction to decide where they are.

    /** @return how many were on hand and are now on the dispatch line */
    @Modifying(flushAutomatically = true)
    @Query("update versioned FinishedProduct u set u.dispatchItemId = :item, u.updatedBy = :by"
            + " where u.id in :ids and u.dispatchItemId is null and u.transferItemId is null")
    int dispatch(Collection<UUID> ids, UUID item, UUID by);

    /** @return how many were on hand and are now on the transfer line */
    @Modifying(flushAutomatically = true)
    @Query("update versioned FinishedProduct u set u.transferItemId = :item, u.updatedBy = :by"
            + " where u.id in :ids and u.dispatchItemId is null and u.transferItemId is null")
    int transfer(Collection<UUID> ids, UUID item, UUID by);

    @Modifying(flushAutomatically = true)
    @Query("update versioned FinishedProduct u set u.dispatchItemId = null, u.updatedBy = :by"
            + " where u.dispatchItemId in :items")
    int undispatch(Collection<UUID> items, UUID by);

    @Modifying(flushAutomatically = true)
    @Query("update versioned FinishedProduct u set u.dispatchItemId = null, u.updatedBy = :by"
            + " where u.serialNumber in :serials")
    int takeBack(Collection<String> serials, UUID by);

    /** They belong to the batch that arrived, so they ship from there; it leads back to the one that made them. */
    @Modifying(flushAutomatically = true)
    @Query("update versioned FinishedProduct u set u.productionBatchId = :batch, u.transferItemId = null,"
            + " u.updatedBy = :by where u.transferItemId = :item")
    int arrive(UUID item, UUID batch, UUID by);

    @Modifying(flushAutomatically = true)
    @Query("update versioned FinishedProduct u set u.transferItemId = null, u.updatedBy = :by"
            + " where u.transferItemId = :item")
    int untransfer(UUID item, UUID by);
}
