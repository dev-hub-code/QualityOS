package com.qualityos.production.repository;

import com.qualityos.production.entity.ProductionPlanLine;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface ProductionPlanLineRepository extends JpaRepository<ProductionPlanLine, UUID> {

    List<ProductionPlanLine> findByPlanIdOrderByDueDateAscIdAsc(UUID planId);

    /** Orders against one line are weighed against its plan one at a time. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from ProductionPlanLine l where l.id = :id")
    Optional<ProductionPlanLine> findForUpdate(UUID id);

    List<ProductionPlanLine> findByIdIn(Collection<UUID> ids);
}
