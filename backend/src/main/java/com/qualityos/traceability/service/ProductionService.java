package com.qualityos.traceability.service;

import com.qualityos.common.audit.AuditService;
import com.qualityos.common.exception.BusinessRuleException;
import com.qualityos.common.exception.ConflictException;
import com.qualityos.common.exception.ResourceNotFoundException;
import com.qualityos.common.persistence.DocumentNumberService;
import com.qualityos.common.tenant.TenantContext;
import com.qualityos.common.persistence.Searches;
import com.qualityos.common.response.PageResponse;
import com.qualityos.material.service.MaterialService;
import com.qualityos.materialreceipt.dto.MaterialReceiptDtos.LotView;
import com.qualityos.materialreceipt.service.MaterialReceiptService;
import com.qualityos.organization.service.FacilityService;
import com.qualityos.product.dto.ProductDtos.ProductReference;
import com.qualityos.product.service.ProductService;
import com.qualityos.identity.service.FacilityScope;
import com.qualityos.traceability.dto.TraceabilityDtos.AddSerialsRequest;
import com.qualityos.traceability.dto.TraceabilityDtos.BatchDetail;
import com.qualityos.traceability.dto.TraceabilityDtos.CompleteBatchRequest;
import com.qualityos.traceability.dto.TraceabilityDtos.ConsumeRequest;
import com.qualityos.traceability.dto.TraceabilityDtos.Consumption;
import com.qualityos.traceability.dto.TraceabilityDtos.ConsumptionRef;
import com.qualityos.traceability.dto.TraceabilityDtos.CreateBatchRequest;
import com.qualityos.traceability.dto.TraceabilityDtos.ProductionBatchView;
import com.qualityos.traceability.entity.BatchRelationship;
import com.qualityos.traceability.entity.FinishedProduct;
import com.qualityos.traceability.entity.ProductionBatch;
import com.qualityos.traceability.entity.TraceCorrection;
import com.qualityos.traceability.repository.BatchRelationshipRepository;
import com.qualityos.traceability.repository.FinishedProductRepository;
import com.qualityos.traceability.repository.ProductionBatchRepository;
import com.qualityos.traceability.repository.TraceCorrectionRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProductionService {

    private static final String ENTITY = "ProductionBatch";

    /** Each batch with itself and every batch it was made from, ignoring links that were corrected away. */
    private static final String MADE_FROM = """
            WITH RECURSIVE up(origin, batch_id) AS (
                SELECT b.id, b.id FROM production_batches b WHERE b.tenant_id = :tenant AND b.id IN (:batches)
                UNION
                SELECT u.origin, r.parent_batch_id FROM batch_relationships r
                JOIN up u ON r.child_batch_id = u.batch_id
                WHERE r.tenant_id = :tenant AND r.parent_batch_id IS NOT NULL AND NOT EXISTS (
                    SELECT 1 FROM trace_corrections c WHERE c.batch_relationship_id = r.id)
            )
            SELECT origin, batch_id FROM up
            """;

    private final ProductionBatchRepository batches;
    private final BatchRelationshipRepository relationships;
    private final FinishedProductRepository finishedProducts;
    private final TraceCorrectionRepository corrections;
    private final MaterialReceiptService receipts;
    private final ProductService products;
    private final MaterialService materials;
    private final FacilityService facilities;
    private final DocumentNumberService numbers;
    private final AuditService audit;
    private final FacilityScope scope;
    private final NamedParameterJdbcTemplate jdbc;

    private final List<BatchCompletionGuard> guards;

    @SuppressWarnings("java:S107")
    /** For re-reading a row once it is locked; see {@link #lock}. */
    @jakarta.persistence.PersistenceContext
    private jakarta.persistence.EntityManager entityManager;

    private final com.qualityos.organization.service.OrganizationClock clock;

    ProductionService(
            ProductionBatchRepository batches,
            BatchRelationshipRepository relationships,
            FinishedProductRepository finishedProducts,
            TraceCorrectionRepository corrections,
            MaterialReceiptService receipts,
            ProductService products,
            MaterialService materials,
            FacilityService facilities,
            DocumentNumberService numbers,
            AuditService audit,
            FacilityScope scope,
            NamedParameterJdbcTemplate jdbc,
            List<BatchCompletionGuard> guards,
            com.qualityos.organization.service.OrganizationClock clock) {
        this.clock = clock;
        this.jdbc = jdbc;
        this.guards = guards;
        this.batches = batches;
        this.relationships = relationships;
        this.finishedProducts = finishedProducts;
        this.corrections = corrections;
        this.receipts = receipts;
        this.products = products;
        this.materials = materials;
        this.facilities = facilities;
        this.numbers = numbers;
        this.audit = audit;
        this.scope = scope;
    }

    @Transactional(readOnly = true)
    public PageResponse<ProductionBatchView> list(
            String search, ProductionBatch.Status status, UUID productId, Pageable pageable) {
        Specification<ProductionBatch> filter = Specification
                .<ProductionBatch>where(Searches.contains(search, "batchNumber"))
                .and(Searches.equalTo("status", status))
                .and(Searches.equalTo("productId", productId));
        Optional<Set<UUID>> restriction = scope.restriction();
        if (restriction.isPresent()) {
            filter = filter.and((root, query, builder) -> root.get("facilityId").in(restriction.get()));
        }
        Page<ProductionBatch> page = batches.findAll(filter, pageable);
        Map<UUID, ProductReference> referenced = products.references(page.map(ProductionBatch::getProductId).toSet());
        return PageResponse.from(page, batch -> toView(batch, referenced.get(batch.getProductId())));
    }

    @Transactional(readOnly = true)
    public Optional<ProductionBatchView> byNumber(String batchNumber) {
        return batches.findByBatchNumber(batchNumber).map(this::view);
    }

    @Transactional(readOnly = true)
    public ProductionBatchView batch(UUID id) {
        return view(load(id));
    }

    @Transactional(readOnly = true)
    public List<ProductionBatchView> views(Collection<UUID> ids) {
        List<ProductionBatch> found = batches.findAllById(ids);
        Map<UUID, ProductReference> referenced = products.references(
                found.stream().map(ProductionBatch::getProductId).collect(Collectors.toSet()));
        return found.stream().map(batch -> toView(batch, referenced.get(batch.getProductId()))).toList();
    }

    @Transactional(readOnly = true)
    public BatchDetail detail(UUID id) {
        ProductionBatch batch = load(id);
        scope.require(Set.of(batch.getFacilityId()), "Batch", id.toString());
        return new BatchDetail(view(batch), consumptions(batch.getId()), serials(batch.getId()),
                products.takesSerials(batch.getProductId()));
    }

    @Transactional
    public BatchDetail create(CreateBatchRequest request) {
        products.requireExists(request.productId());
        facilities.requireActive(request.facilityId());
        BigDecimal planned = inStockUnit(request.productId(), request.plannedQuantity(), request.uomId());
        ProductionBatch batch = batches.saveAndFlush(new ProductionBatch(
                numbers.next("PB"), request.productId(), request.facilityId(), planned));
        audit.record("PRODUCTION_BATCH_STARTED", ENTITY, batch.getId(), null, Map.of("number", batch.getBatchNumber()));
        return detail(batch.getId());
    }

    /**
     * Locks the source, so that two batches drawing on the same lot cannot both take its last kilogram. A quantity
     * in another unit is converted to the source's own, and what was typed is kept beside it.
     */
    @Transactional
    public BatchDetail consume(UUID id, ConsumeRequest request) {
        consumeEntry(id, request);
        return detail(id);
    }

    /** As {@link #consume}, for a caller that needs the entry it made. */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID consumeEntry(UUID id, ConsumeRequest request) {
        if ((request.receiptItemId() == null) == (request.parentBatchId() == null)) {
            throw new BusinessRuleException("Choose one lot or batch to consume.");
        }
        ProductionBatch batch = lock(id);
        batch.requireInProgress();
        BigDecimal quantity;
        if (request.receiptItemId() != null) {
            // A lot this organisation cannot see has no material here; consuming it is then refused as not found.
            UUID material = receipts.lots(List.of(request.receiptItemId())).stream().findFirst()
                    .map(lot -> lot.materialId()).orElse(null);
            quantity = receipts.consume(request.receiptItemId(), unit -> inUnit(request, unit, material));
        } else {
            if (request.parentBatchId().equals(id)) {
                throw new BusinessRuleException("A batch cannot consume itself.");
            }
            ProductionBatch parent = lock(request.parentBatchId());
            quantity = inUnit(request, unitOf(parent), parent.getProductId());
            parent.requireNotExpired(clock.today());
            parent.use(quantity);
        }
        BatchRelationship edge = relationships.save(new BatchRelationship(request.receiptItemId(),
                request.parentBatchId(), id, quantity, request.uomId() == null ? null : request.quantity(),
                request.uomId()));
        Map<String, Object> details = new HashMap<>(Map.of("quantity", quantity));
        if (request.uomId() != null) {
            details.put("enteredQuantity", request.quantity());
            details.put("enteredUomId", request.uomId());
        }
        audit.record("BATCH_CONSUMED", ENTITY, id, null, details);
        return edge.getId();
    }

    /**
     * Takes stock that was reserved for this batch's work order from a lot, in the lot's unit. The lot and batch are
     * locked while it does.
     *
     * @return the consumption entry
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID consumeReserved(UUID id, UUID lotId, BigDecimal quantity) {
        lock(id).requireInProgress();
        receipts.consumeReserved(lotId, quantity);
        BatchRelationship edge = relationships.save(new BatchRelationship(lotId, null, id, quantity));
        audit.record("BATCH_CONSUMED", ENTITY, id, null, Map.of("quantity", quantity, "reserved", true));
        return edge.getId();
    }

    /** What still stands as having gone into the batch, oldest first. */
    @Transactional(readOnly = true)
    public List<ConsumptionRef> activeConsumptions(UUID id) {
        return relationships.findActiveByChildBatchIdIn(List.of(id)).stream()
                .map(edge -> new ConsumptionRef(edge.getId(), edge.getChildBatchId(), edge.getParentLotId(),
                        edge.getParentBatchId(), edge.getQuantity()))
                .toList();
    }

    /**
     * Gives back part or all of what one entry took, to the lot or batch it came from, while the batch is in
     * progress. The entry is closed with the reason and, for a part, a new entry keeps the rest, so the genealogy
     * still shows what was used.
     *
     * @param quantity in the source's unit
     * @return the entry for what stays used, or null when everything went back
     */
    @Transactional
    public UUID returnConsumption(UUID id, UUID relationshipId, BigDecimal quantity, String reason) {
        lock(id).requireInProgress();
        BatchRelationship edge = relationships.findById(relationshipId)
                .filter(found -> found.getChildBatchId().equals(id))
                .orElseThrow(() -> new ResourceNotFoundException("Consumption", relationshipId));
        if (corrections.existsByBatchRelationshipId(relationshipId)) {
            throw new BusinessRuleException("This entry was already reversed.");
        }
        if (quantity.signum() <= 0 || quantity.compareTo(edge.getQuantity()) > 0) {
            throw new BusinessRuleException("Return between 0 and %s.".formatted(
                    edge.getQuantity().stripTrailingZeros().toPlainString()));
        }
        UUID sourceUnit = edge.getParentLotId() != null
                ? receipts.lots(List.of(edge.getParentLotId())).getFirst().uomId()
                : unitOf(lock(edge.getParentBatchId()));
        materials.requireWholeInUnit("This lot or batch", sourceUnit, quantity);
        if (edge.getParentLotId() != null) {
            receipts.restore(edge.getParentLotId(), quantity);
        } else {
            lock(edge.getParentBatchId()).returnUsed(quantity);
        }
        corrections.save(TraceCorrection.ofConsumption(relationshipId, reason));
        BigDecimal kept = edge.getQuantity().subtract(quantity);
        UUID remainder = kept.signum() == 0 ? null : relationships.save(new BatchRelationship(
                edge.getParentLotId(), edge.getParentBatchId(), id, kept)).getId();
        audit.record("BATCH_MATERIAL_RETURNED", ENTITY, id, null, Map.of("quantity", quantity, "reason", reason));
        return remainder;
    }

    /** Released, unexpired batches of the products, in the facility, with stock left to use, first expiring first. */
    @Transactional(readOnly = true)
    public List<ProductionBatchView> availableBatches(Collection<UUID> productIds, UUID facilityId) {
        if (productIds.isEmpty()) {
            return List.of();
        }
        java.time.LocalDate today = clock.today();
        List<ProductionBatch> found = batches.findByProductIdInAndFacilityIdAndStatusOrderByCompletedAt(
                        productIds, facilityId, ProductionBatch.Status.RELEASED).stream()
                .filter(batch -> batch.availableQuantity().signum() > 0 && !batch.isExpiredOn(today))
                .sorted(java.util.Comparator.comparing(ProductionBatch::getExpiryDate,
                        java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder())))
                .toList();
        Map<UUID, ProductReference> referenced = products.references(productIds);
        return found.stream().map(batch -> toView(batch, referenced.get(batch.getProductId()))).toList();
    }

    private BigDecimal inUnit(ConsumeRequest request, UUID sourceUnit, UUID item) {
        BigDecimal quantity = request.uomId() == null ? request.quantity()
                : materials.convertEntered(request.quantity(), request.uomId(), sourceUnit, item);
        materials.requireWholeInUnit("This lot or batch", sourceUnit, quantity);
        return quantity;
    }

    /** A product counted in pieces is planned, made, shipped and moved in whole pieces. */
    public void requireWholeOfProduct(UUID productId, BigDecimal quantity) {
        ProductReference product = products.references(Set.of(productId)).get(productId);
        materials.requireWholeInUnit(product.code(), product.uomId(), quantity);
    }

    /** A quantity of a product as typed, in the unit the product is kept in. */
    public BigDecimal inStockUnit(UUID productId, BigDecimal quantity, UUID uomId) {
        ProductReference product = products.references(Set.of(productId)).get(productId);
        BigDecimal own = uomId == null ? quantity
                : materials.convertEntered(quantity, uomId, product.uomId(), productId);
        materials.requireWholeInUnit(product.code(), product.uomId(), own);
        return own;
    }

    /** A quantity as typed, such as "5 CTN"; null when it was typed in the item's own unit. */
    public String entered(BigDecimal quantity, UUID uomId) {
        return uomId == null ? null
                : com.qualityos.common.util.Quantities.label(quantity, materials.unitCode(uomId));
    }

    private static String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }

    /**
     * The serialised units leaving a batch, one for each of the quantity. A batch whose units carry serial numbers,
     * or whose product always has them, leaves by number, or trace and recall lose them.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<FinishedProduct> takeSerials(ProductionBatch batch, BigDecimal quantity, List<String> given) {
        List<String> serials = given == null ? List.of() : given.stream().map(String::trim).toList();
        if (serials.isEmpty()) {
            // Weighed goods that were given a number, before that was refused, still leave by weight.
            if (!products.counted(unitOf(batch))) {
                return List.of();
            }
            if (products.batchRules(batch.getProductId()).alwaysSerial()
                    || finishedProducts.countByProductionBatchIdAndDispatchItemIdIsNullAndTransferItemIdIsNull(
                            batch.getId()) > 0) {
                throw new BusinessRuleException("Batch %s is tracked by serial number. Give the serial number of each unit sent."
                        .formatted(batch.getBatchNumber()));
            }
            return List.of();
        }
        if (BigDecimal.valueOf(serials.size()).compareTo(quantity) != 0) {
            throw new BusinessRuleException("The number of serial numbers must match the quantity.");
        }
        List<FinishedProduct> units = finishedProducts.findBySerialNumberIn(serials);
        if (units.size() != serials.size() || !units.stream().allMatch(unit ->
                unit.getProductionBatchId().equals(batch.getId()) && unit.isOnHand())) {
            throw new BusinessRuleException("A serial number is unknown, already shipped, or from another batch.");
        }
        return units;
    }

    /** A unit already taken by another line of the same request is no longer on hand. */
    static void requireAllTaken(int taken, List<FinishedProduct> units) {
        if (taken != units.size()) {
            throw new BusinessRuleException("A serial number is unknown, already shipped, or from another batch.");
        }
    }

    private UUID unitOf(ProductionBatch batch) {
        return products.references(Set.of(batch.getProductId())).get(batch.getProductId()).uomId();
    }

    /**
     * Undoes a mistaken entry while the batch is still in progress. The stock returns to its source, and the entry
     * stays on record with the reason. Afterwards the batch's genealogy no longer includes that source.
     */
    @Transactional
    public BatchDetail reverseConsumption(UUID id, UUID relationshipId, String reason) {
        lock(id).requireInProgress();
        BatchRelationship edge = relationships.findById(relationshipId)
                .filter(found -> found.getChildBatchId().equals(id))
                .orElseThrow(() -> new ResourceNotFoundException("Consumption", relationshipId));
        if (corrections.existsByBatchRelationshipId(relationshipId)) {
            throw new BusinessRuleException("This entry was already reversed.");
        }
        if (edge.getParentLotId() != null) {
            receipts.restore(edge.getParentLotId(), edge.getQuantity());
        } else {
            lock(edge.getParentBatchId()).returnUsed(edge.getQuantity());
        }
        corrections.save(TraceCorrection.ofConsumption(relationshipId, reason.trim()));
        audit.record("BATCH_CONSUMPTION_REVERSED", ENTITY, id, null, Map.of("reason", reason.trim()));
        return detail(id);
    }

    /**
     * Applies an approved correction of material used, at any stage of the batch. The old entry is reversed rather
     * than edited, and the replacement joins the genealogy, so every trace that passes through this batch follows it.
     *
     * @param replacementLot the lot actually used, or null to keep the same source
     * @return the replacement entry
     */
    @Transactional
    public UUID replaceConsumption(UUID relationshipId, UUID replacementLot, BigDecimal quantity, String reason) {
        BatchRelationship edge = relationships.findById(relationshipId)
                .orElseThrow(() -> new ResourceNotFoundException("Consumption", relationshipId));
        lock(edge.getChildBatchId());
        if (corrections.existsByBatchRelationshipId(relationshipId)) {
            throw new BusinessRuleException("This entry was already reversed.");
        }
        if (edge.getParentLotId() != null) {
            receipts.restore(edge.getParentLotId(), edge.getQuantity());
        } else {
            lock(edge.getParentBatchId()).returnUsed(edge.getQuantity());
        }
        UUID lot = replacementLot != null ? replacementLot : edge.getParentLotId();
        if (lot != null) {
            receipts.consume(lot, quantity);
        } else {
            lock(edge.getParentBatchId()).use(quantity);
        }
        corrections.save(TraceCorrection.ofConsumption(relationshipId, reason));
        BatchRelationship replacement = relationships.save(new BatchRelationship(
                lot, lot == null ? edge.getParentBatchId() : null, edge.getChildBatchId(), quantity));
        audit.record("BATCH_CONSUMPTION_CORRECTED", ENTITY, edge.getChildBatchId(), null, Map.of("reason", reason));
        return replacement.getId();
    }

    @Transactional
    public BatchDetail complete(UUID id, CompleteBatchRequest request) {
        guards.forEach(guard -> guard.checkDirectCompletion(id));
        return completeBatch(id, request);
    }

    /**
     * For a module that completes batches under its own rules, such as a work order receiving its finished goods. It
     * joins that module's transaction, so the batch and its record are completed together or not at all.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public BatchDetail completeGuarded(UUID id, CompleteBatchRequest request) {
        return completeBatch(id, request);
    }

    /** The product's shelf life from today, and for a repacked product no later than anything it was made from. */
    private java.time.LocalDate expiryOf(ProductionBatch batch) {
        var rule = products.batchRules(batch.getProductId());
        java.util.stream.Stream<java.time.LocalDate> dates = rule.shelfLifeDays() == null
                ? java.util.stream.Stream.empty()
                : java.util.stream.Stream.of(clock.today().plusDays(rule.shelfLifeDays()));
        if (rule.withContents()) {
            List<BatchRelationship> used = relationships.findActiveByChildBatchIdIn(List.of(batch.getId()));
            List<UUID> lots = used.stream().map(BatchRelationship::getParentLotId).filter(java.util.Objects::nonNull)
                    .distinct().toList();
            List<UUID> made = used.stream().map(BatchRelationship::getParentBatchId).filter(java.util.Objects::nonNull)
                    .distinct().toList();
            dates = java.util.stream.Stream.of(dates,
                            receipts.lots(lots).stream().map(lot -> lot.expiryDate()),
                            batches.findAllById(made).stream().map(ProductionBatch::getExpiryDate))
                    .flatMap(Function.identity());
        }
        return dates.filter(java.util.Objects::nonNull).min(java.util.Comparator.naturalOrder()).orElse(null);
    }

    /**
     * Gives a batch made before its product had a shelf life an expiry, or brings one forward. What was sent on to
     * other plants is the same goods, so it follows, except where it already expires sooner.
     */
    @Transactional
    public BatchDetail bringExpiryForward(UUID id, java.time.LocalDate date, String reason) {
        ProductionBatch batch = lock(id);
        scope.require(Set.of(batch.getFacilityId()), "Batch", id.toString());
        java.time.LocalDate before = batch.getExpiryDate();
        batch.bringExpiryForward(date);
        audit.record("BATCH_EXPIRY_CHANGED", ENTITY, id, Map.of("expiryDate", String.valueOf(before)),
                Map.of("expiryDate", date.toString(), "reason", reason.trim()));
        followTransfers(id, date, reason);
        batches.flush();
        return detail(id);
    }

    private void followTransfers(UUID source, java.time.LocalDate date, String reason) {
        for (ProductionBatch sent : batches.findByTransferredFromId(source)) {
            ProductionBatch there = lock(sent.getId());
            if (there.getExpiryDate() == null || date.isBefore(there.getExpiryDate())) {
                there.bringExpiryForward(date);
                audit.record("BATCH_EXPIRY_CHANGED", ENTITY, there.getId(), null,
                        Map.of("expiryDate", date.toString(), "reason", reason.trim()));
            }
            followTransfers(there.getId(), date, reason);
        }
    }

    private BatchDetail completeBatch(UUID id, CompleteBatchRequest request) {
        ProductionBatch batch = lock(id);
        if (relationships.findActiveByChildBatchIdIn(List.of(id)).isEmpty()) {
            throw new BusinessRuleException("Record what went into this batch first, or it cannot be traced.");
        }
        BigDecimal produced = inStockUnit(batch.getProductId(), request.producedQuantity(), request.uomId());
        var rules = products.batchRules(batch.getProductId());
        boolean expected = rules.yieldInRange(batch.getPlannedQuantity(), produced);
        String yieldReason = request.yieldReason() == null || request.yieldReason().isBlank() ? null
                : request.yieldReason().trim();
        if (!expected && yieldReason == null) {
            throw new BusinessRuleException("The yield is %s%%, and %s%% to %s%% is expected. Say why.".formatted(
                    plain(com.qualityos.product.dto.ProductDtos.BatchRules.yield(batch.getPlannedQuantity(), produced)),
                    plain(rules.yieldMin()), plain(rules.yieldMax())));
        }
        batch.setYieldReason(expected ? null : yieldReason);
        batch.complete(produced, Instant.now());
        batch.expiresOn(expiryOf(batch));
        audit.record("PRODUCTION_BATCH_COMPLETED", ENTITY, id, null, expected
                ? Map.of("produced", produced) : Map.of("produced", produced, "yieldReason", yieldReason));
        return detail(id);
    }

    /** How many serial numbers the batch has now, including those registered after it was received. */
    @Transactional(readOnly = true)
    public long serialCount(UUID batchId) {
        return finishedProducts.countByProductionBatchId(batchId);
    }

    @Transactional
    public BatchDetail addSerials(UUID id, AddSerialsRequest request) {
        ProductionBatch batch = lock(id);
        if (batch.getProducedQuantity() == null) {
            throw new BusinessRuleException("Register serial numbers once the batch is complete.");
        }
        // One would make every unit need one to leave, and the rest would be stuck.
        if (!products.takesSerials(batch.getProductId())) {
            throw new BusinessRuleException("Units of %s do not have serial numbers.".formatted(
                    products.references(Set.of(batch.getProductId())).get(batch.getProductId()).code()));
        }
        Set<String> serials = new HashSet<>(request.serialNumbers().stream().map(String::trim).toList());
        // What was sent to another plant took its serial numbers with it.
        long total = finishedProducts.countByProductionBatchIdAndTransferItemIdIsNull(id) + serials.size();
        if (BigDecimal.valueOf(total).compareTo(
                batch.getProducedQuantity().subtract(batch.getTransferredQuantity())) > 0) {
            throw new BusinessRuleException("This batch has more serial numbers than units.");
        }
        List<String> taken = finishedProducts.findBySerialNumberIn(serials).stream()
                .map(FinishedProduct::getSerialNumber).sorted().toList();
        if (!taken.isEmpty()) {
            throw new ConflictException("%s already registered: %s.".formatted(
                    taken.size() == 1 ? "This serial number is" : "These serial numbers are",
                    String.join(", ", taken.size() > 10 ? taken.subList(0, 10) : taken)
                            + (taken.size() > 10 ? " and %d more".formatted(taken.size() - 10) : "")));
        }
        serials.forEach(serial -> finishedProducts.save(new FinishedProduct(serial, id)));
        audit.record("SERIALS_REGISTERED", ENTITY, id, null, Map.of("count", serials.size()));
        return detail(id);
    }

    /** Nothing else moves the batch or its units until this transaction ends. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void holdBatch(UUID id) {
        lock(id);
    }

    /** @param right what each number should have been, in the same order; empty to remove them */
    @Transactional(readOnly = true)
    public void requireSerialsCorrectable(UUID batchId, List<String> wrong, List<String> right) {
        if (wrong.isEmpty() || new HashSet<>(wrong).size() != wrong.size()
                || new HashSet<>(right).size() != right.size()) {
            throw new BusinessRuleException("Give each serial number once.");
        }
        if (!right.isEmpty() && right.size() != wrong.size()) {
            throw new BusinessRuleException("Give one corrected number for each wrong one, or none to remove them.");
        }
        List<FinishedProduct> units = finishedProducts.findBySerialNumberIn(wrong);
        if (units.size() != wrong.size()
                || !units.stream().allMatch(unit -> unit.getProductionBatchId().equals(batchId) && unit.isOnHand())) {
            throw new BusinessRuleException("A serial number is unknown, has left, or is from another batch.");
        }
        if (right.isEmpty()) {
            return;
        }
        if (!products.takesSerials(batches.findById(batchId).orElseThrow().getProductId())) {
            throw new BusinessRuleException("Its units do not have serial numbers, so these can only be removed.");
        }
        if (!finishedProducts.findBySerialNumberIn(right).isEmpty()) {
            throw new ConflictException("A corrected serial number is already registered.");
        }
    }

    /** Applies an approved correction. The correction keeps the numbers as they were. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void correctSerials(UUID batchId, List<String> wrong, List<String> right, String reason) {
        Map<String, FinishedProduct> units = finishedProducts.findBySerialNumberIn(wrong).stream()
                .collect(Collectors.toMap(FinishedProduct::getSerialNumber, unit -> unit));
        if (right.isEmpty()) {
            finishedProducts.deleteAll(units.values());
        } else {
            for (int i = 0; i < wrong.size(); i++) {
                units.get(wrong.get(i)).setSerialNumber(right.get(i));
            }
        }
        finishedProducts.flush();
        audit.record("SERIALS_CORRECTED", ENTITY, batchId, Map.of("serialNumbers", wrong),
                Map.of("serialNumbers", right, "reason", reason));
    }

    /** @return IPQC, FQC or OQC, whichever the batch is ready for, or empty when it takes no inspection now */
    @Transactional(readOnly = true)
    public Optional<String> dueInspection(UUID id) {
        return load(id).dueInspection();
    }

    /**
     * Locks the batch for an inspection and checks it may have one. Joins the inspection's transaction, so an
     * inspection cannot be recorded without its effect on the batch, and returns the batch as it stands under the
     * lock, so the inspection is sized from quantities no dispatch can change until it is saved.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public ProductionBatchView lockForInspection(UUID id, String inspectionType) {
        ProductionBatch batch = lock(id);
        batch.requireInspectable(inspectionType);
        return view(batch);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void recordInspectionOutcome(UUID id, String inspectionType, String disposition) {
        ProductionBatch batch = lock(id);
        ProductionBatch.Status previous = batch.getStatus();
        batch.applyInspectionOutcome(inspectionType, disposition);
        batches.saveAndFlush(batch);
        audit.record("PRODUCTION_BATCH_STATUS_CHANGED", ENTITY, id,
                Map.of("status", previous), Map.of("status", batch.getStatus()));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void holdForReinspection(UUID id, String reason) {
        ProductionBatch batch = lock(id);
        ProductionBatch.Status previous = batch.getStatus();
        if (batch.holdForReinspection()) {
            batches.saveAndFlush(batch);
            audit.record("PRODUCTION_BATCH_STATUS_CHANGED", ENTITY, id,
                    Map.of("status", previous), Map.of("status", batch.getStatus(), "reason", reason));
        }
    }

    /** @return the consumption, as long as it still stands */
    @Transactional(readOnly = true)
    public Optional<ConsumptionRef> activeConsumption(UUID relationshipId) {
        return relationships.findById(relationshipId)
                .filter(edge -> !corrections.existsByBatchRelationshipId(relationshipId))
                .map(edge -> new ConsumptionRef(
                        edge.getId(), edge.getChildBatchId(), edge.getParentLotId(), edge.getParentBatchId(), edge.getQuantity()));
    }

    private List<Consumption> consumptions(UUID id) {
        List<BatchRelationship> edges = relationships.findByChildBatchIdInOrderByCreatedAt(List.of(id));
        Map<UUID, LotView> lots = receipts.lots(edges.stream()
                        .map(BatchRelationship::getParentLotId).filter(java.util.Objects::nonNull).toList())
                .stream().collect(Collectors.toMap(LotView::itemId, Function.identity()));
        Map<UUID, ProductionBatchView> parents = views(edges.stream()
                        .map(BatchRelationship::getParentBatchId).filter(java.util.Objects::nonNull).toList())
                .stream().collect(Collectors.toMap(ProductionBatchView::id, Function.identity()));
        Map<UUID, String> reasons = corrections
                .findByBatchRelationshipIdIn(edges.stream().map(BatchRelationship::getId).toList()).stream()
                .collect(Collectors.toMap(TraceCorrection::getBatchRelationshipId, TraceCorrection::getReason));
        return edges.stream().map(edge -> {
            String reason = reasons.get(edge.getId());
            if (edge.getParentLotId() != null) {
                LotView lot = lots.get(edge.getParentLotId());
                return new Consumption(edge.getId(), lot.internalBatch(), lot.materialCode() + " – " + lot.materialName(),
                        edge.getQuantity(), lot.uomId(), edge.getEnteredQuantity(), edge.getEnteredUomId(),
                        edge.getCreatedAt(), reason);
            }
            ProductionBatchView parent = parents.get(edge.getParentBatchId());
            return new Consumption(edge.getId(), parent.batchNumber(), parent.productCode() + " – " + parent.productName(),
                    edge.getQuantity(), parent.uomId(), edge.getEnteredQuantity(), edge.getEnteredUomId(),
                    edge.getCreatedAt(), reason);
        }).toList();
    }

    private List<String> serials(UUID id) {
        return finishedProducts.findByProductionBatchIdOrderBySerialNumber(id).stream()
                .map(FinishedProduct::getSerialNumber)
                .toList();
    }

    private ProductionBatchView view(ProductionBatch batch) {
        return toView(batch, products.references(Set.of(batch.getProductId())).get(batch.getProductId()));
    }

    private ProductionBatchView toView(ProductionBatch batch, ProductReference product) {
        return new ProductionBatchView(
                batch.getId(),
                batch.getBatchNumber(),
                batch.getProductId(),
                product.code(),
                product.name(),
                product.uomId(),
                batch.getFacilityId(),
                batch.getStatus().name(),
                batch.getPlannedQuantity(),
                batch.getProducedQuantity(),
                batch.availableQuantity(),
                batch.getCreatedAt(),
                batch.getCompletedAt(),
                batch.getExpiryDate(),
                batch.isExpiredOn(clock.today()),
                batch.getYieldReason());
    }

    private ProductionBatch load(UUID id) {
        return batches.findById(id).orElseThrow(() -> new ResourceNotFoundException("Production batch", id));
    }

    /**
     * Locks the batch's row and reads it under the lock. A lock query on a batch already loaded in this transaction
     * would check its version instead, and fail when another transaction, such as a dispatch, committed in between;
     * refreshing with the lock waits for that transaction and then sees what it did. Changes made earlier in this
     * transaction are flushed first, so the refresh keeps them.
     */
    private ProductionBatch lock(UUID id) {
        ProductionBatch batch = entityManager.find(ProductionBatch.class, id);
        if (batch == null) {
            throw new ResourceNotFoundException("Production batch", id);
        }
        // This transaction's own changes are written first, so that reading under the lock keeps them.
        entityManager.flush();
        entityManager.refresh(batch, jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
        return batch;
    }

    /** The batch as it was made and inspected, before any transfer between plants. */
    @Transactional(readOnly = true)
    public ProductionBatchView madeAs(UUID id) {
        ProductionBatch batch = load(id);
        while (batch.getTransferredFromId() != null) {
            batch = load(batch.getTransferredFromId());
        }
        return view(batch);
    }

    /** Each batch, mapped to itself and every batch it was made from. Unknown batches are left out. */
    @Transactional(readOnly = true)
    public Map<UUID, Set<UUID>> madeFrom(Collection<UUID> batchIds) {
        Map<UUID, Set<UUID>> sources = new HashMap<>();
        if (batchIds.isEmpty()) {
            return sources;
        }
        jdbc.query(MADE_FROM, Map.of("tenant", TenantContext.getCurrentTenantId(), "batches", batchIds), row -> {
            sources.computeIfAbsent(row.getObject("origin", UUID.class), id -> new HashSet<>())
                    .add(row.getObject("batch_id", UUID.class));
        });
        return sources;
    }
}
