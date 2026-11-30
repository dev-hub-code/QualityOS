package com.qualityos.traceability.service;

import com.qualityos.common.audit.AuditService;
import com.qualityos.common.exception.BusinessRuleException;
import com.qualityos.common.exception.ConflictException;
import com.qualityos.common.exception.ResourceNotFoundException;
import com.qualityos.common.mail.EmailContent;
import com.qualityos.common.mail.EmailTemplate;
import com.qualityos.common.persistence.DocumentNumberService;
import com.qualityos.common.persistence.Searches;
import com.qualityos.common.response.PageResponse;
import com.qualityos.identity.service.FacilityScope;
import com.qualityos.organization.service.OrganizationService;
import com.qualityos.notification.service.NotificationService;
import com.qualityos.identity.service.TenantAccessService;
import com.qualityos.notification.service.NotificationType;
import com.qualityos.common.exception.ErrorCode;
import com.qualityos.common.exception.QualityOsException;
import com.qualityos.common.security.Permissions;
import com.qualityos.traceability.dto.TraceabilityDtos.ConfirmShipmentRequest;
import com.qualityos.traceability.dto.TraceabilityDtos.CreateDispatchRequest;
import com.qualityos.traceability.dto.TraceabilityDtos.CustomerResponse;
import com.qualityos.traceability.dto.TraceabilityDtos.DispatchItemRequest;
import com.qualityos.traceability.dto.TraceabilityDtos.DispatchLine;
import com.qualityos.traceability.dto.TraceabilityDtos.DispatchResponse;
import com.qualityos.traceability.dto.TraceabilityDtos.ProductionBatchView;
import com.qualityos.traceability.dto.TraceabilityDtos.SaveCustomerRequest;
import com.qualityos.traceability.entity.Customer;
import com.qualityos.traceability.entity.DispatchItem;
import com.qualityos.traceability.entity.DispatchRecord;
import com.qualityos.traceability.entity.DispatchReversalItem;
import com.qualityos.traceability.entity.DispatchShipment;
import com.qualityos.traceability.entity.FinishedProduct;
import com.qualityos.traceability.entity.ProductionBatch;
import com.qualityos.traceability.entity.TraceCorrection;
import com.qualityos.traceability.repository.CustomerRepository;
import com.qualityos.traceability.repository.DispatchItemRepository;
import com.qualityos.traceability.repository.DispatchRecordRepository;
import com.qualityos.traceability.repository.DispatchReversalItemRepository;
import com.qualityos.traceability.repository.DispatchReversalRepository;
import com.qualityos.traceability.repository.DispatchShipmentRepository;
import com.qualityos.traceability.repository.FinishedProductRepository;
import com.qualityos.traceability.repository.ProductionBatchRepository;
import com.qualityos.traceability.repository.TraceCorrectionRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Collection;
import java.util.Comparator;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.util.StringUtils;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DispatchService {

    private static final int UNCONFIRMED_AFTER_DAYS = 3;

    private final DispatchRecordRepository dispatches;
    private final DispatchItemRepository items;
    private final CustomerRepository customers;
    private final ProductionBatchRepository batches;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    private final FinishedProductRepository finishedProducts;
    private final TraceCorrectionRepository corrections;
    private final NotificationService notifications;
    private final TenantAccessService access;
    private final DispatchReversalRepository reversals;
    private final DispatchShipmentRepository shipments;
    private final DispatchReversalItemRepository reversalItems;
    private final OrganizationService organizations;
    private final ProductionService production;
    private final DocumentNumberService numbers;
    private final AuditService audit;
    private final FacilityScope scope;
    private final RecallHolds recallHolds;
    private final ApplicationEventPublisher events;
    private final com.qualityos.material.service.MaterialService materials;

    DispatchService(
            org.springframework.jdbc.core.JdbcTemplate jdbc,
            DispatchRecordRepository dispatches,
            DispatchItemRepository items,
            CustomerRepository customers,
            ProductionBatchRepository batches,
            FinishedProductRepository finishedProducts,
            TraceCorrectionRepository corrections,
            NotificationService notifications,
            TenantAccessService access,
            DispatchReversalRepository reversals,
            DispatchShipmentRepository shipments,
            DispatchReversalItemRepository reversalItems,
            OrganizationService organizations,
            ProductionService production,
            DocumentNumberService numbers,
            AuditService audit,
            FacilityScope scope,
            RecallHolds recallHolds,
            ApplicationEventPublisher events,
            com.qualityos.material.service.MaterialService materials) {
        this.materials = materials;
        this.recallHolds = recallHolds;
        this.events = events;
        this.scope = scope;
        this.dispatches = dispatches;
        this.items = items;
        this.customers = customers;
        this.batches = batches;
        this.jdbc = jdbc;
        this.finishedProducts = finishedProducts;
        this.corrections = corrections;
        this.notifications = notifications;
        this.access = access;
        this.reversals = reversals;
        this.shipments = shipments;
        this.reversalItems = reversalItems;
        this.organizations = organizations;
        this.production = production;
        this.numbers = numbers;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public List<CustomerResponse> customers() {
        return customers.findByArchivedAtIsNullOrderByCode().stream().map(DispatchService::toResponse).toList();
    }

    @Transactional
    public CustomerResponse addCustomer(SaveCustomerRequest request) {
        String code = request.code().trim();
        if (customers.existsByCodeIgnoreCase(code)) {
            throw new ConflictException("A customer with this code already exists.");
        }
        Customer customer = customers.save(new Customer(code, request.name().trim(), request.gstin(),
                request.contactPerson(), request.email(), request.phone(), request.address()));
        var created = toResponse(customer);
        audit.record("CUSTOMER_CREATED", "Customer", customer.getId(), null, audit.state(created));
        return created;
    }

    @Transactional
    public void archiveCustomer(UUID id) {
        customers.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Customer", id))
                .setArchivedAt(Instant.now());
        audit.record("CUSTOMER_ARCHIVED", "Customer", id);
    }

    @Transactional(readOnly = true)
    public PageResponse<DispatchResponse> list(String search, Pageable pageable) {
        return list(search, null, pageable);
    }

    /** @param customerId only this customer's dispatches, or null for every customer's */
    @Transactional(readOnly = true)
    public PageResponse<DispatchResponse> list(String search, UUID customerId, Pageable pageable) {
        String pattern = Searches.pattern(search);
        Page<DispatchRecord> page = customerId == null
                ? scope.restriction()
                        .map(allowed -> dispatches.findWithin(allowed, pattern, pageable))
                        .orElseGet(() -> dispatches.findMatching(pattern, pageable))
                : scope.restriction()
                        .map(allowed -> dispatches.findWithinFor(customerId, allowed, pattern, pageable))
                        .orElseGet(() -> dispatches.findMatchingFor(customerId, pattern, pageable));
        return PageResponse.from(page, responses(page.getContent())::get);
    }

    /** One dispatch, when every plant it shipped from is open to the caller. */
    @Transactional(readOnly = true)
    public DispatchResponse get(UUID id) {
        DispatchRecord record = dispatches.findById(id).orElseThrow(() -> new ResourceNotFoundException("Dispatch", id));
        scope.require(items.facilitiesOf(id), "Dispatch", id.toString());
        return responses(List.of(record)).get(record);
    }

    /** One customer, archived or not, since their past dispatches still name them. */
    @Transactional(readOnly = true)
    public CustomerResponse customer(UUID id) {
        return customers.findById(id).map(DispatchService::toResponse)
                .orElseThrow(() -> new ResourceNotFoundException("Customer", id));
    }

    /**
     * Batches are locked in id order, so that two dispatches of the same batches cannot deadlock. Goods under an open
     * recall stay in, unless someone who can manage recalls gives a reason, which is audited.
     *
     * @param permissions the caller's, to decide whether they may override a recall hold
     */
    @Transactional
    public DispatchResponse create(CreateDispatchRequest request, Set<String> permissions) {
        Customer customer = customers.findById(request.customerId())
                .filter(found -> found.getArchivedAt() == null)
                .orElseThrow(() -> new BusinessRuleException("This customer does not exist."));
        LocalDate today = LocalDate.now(ZoneId.of(organizations.getCurrent().timezone()));
        if (request.dispatchedOn().isAfter(today)) {
            throw new BusinessRuleException("A dispatch cannot be dated in the future.");
        }
        Set<UUID> shipped = request.items().stream().map(DispatchItemRequest::productionBatchId)
                .collect(Collectors.toSet());
        Map<UUID, List<String>> held = recallHolds.openRecalls(shipped);
        String override = held.isEmpty() ? null : requireRecallOverride(held, request.recallOverrideReason(), permissions);
        DispatchRecord dispatch = dispatches.saveAndFlush(new DispatchRecord(
                numbers.next("DSP"), customer.getId(), request.dispatchedOn(), request.reference()));
        request.items().stream()
                .sorted(Comparator.comparing(DispatchItemRequest::productionBatchId))
                .forEach(line -> ship(dispatch, line));
        // Checked once every batch is locked by ship(), so that this read never races a concurrent dispatch.
        long plants = batches.findAllById(shipped).stream().map(ProductionBatch::getFacilityId).distinct().count();
        if (plants > 1) {
            throw new BusinessRuleException("A dispatch leaves from one plant. Dispatch from each plant separately, or"
                    + " transfer the stock to one plant first.");
        }
        audit.record("MATERIAL_DISPATCHED", "DispatchRecord", dispatch.getId(), null,
                Map.of("number", dispatch.getDispatchNumber(), "customer", customer.getCode()));
        if (override != null) {
            List<String> recalls = held.values().stream().flatMap(List::stream).distinct().sorted().toList();
            audit.record("RECALL_HOLD_OVERRIDDEN", "DispatchRecord", dispatch.getId(), null, Map.of(
                    "number", dispatch.getDispatchNumber(), "recalls", recalls, "reason", override));
            events.publishEvent(new DispatchedUnderRecall(recalls));
        }
        return responses(List.of(dispatch)).get(dispatch);
    }

    /**
     * Undoes a dispatch that was recorded by mistake. Stock and serial numbers return to their batches, and the record
     * stays with the reason. Traces keep showing it as reversed, and no longer count its customer as affected.
     */
    @Transactional
    public DispatchResponse confirmShipment(UUID id, ConfirmShipmentRequest request) {
        DispatchRecord dispatch = lock(id);
        if (corrections.existsByDispatchId(id)) {
            throw new BusinessRuleException("This dispatch was cancelled, so it cannot ship.");
        }
        if (shipments.existsByDispatchId(id)) {
            throw new ConflictException("This shipment is already confirmed.");
        }
        LocalDate today = LocalDate.now(ZoneId.of(organizations.getCurrent().timezone()));
        if (request.shippedOn().isAfter(today) || request.shippedOn().isBefore(dispatch.getDispatchedOn())) {
            throw new BusinessRuleException("The shipping date must fall between the dispatch and today.");
        }
        // A dispatch can wait long enough for its goods to expire before they leave.
        batches.findAllById(items.findByDispatchIdIn(List.of(id)).stream().map(DispatchItem::getProductionBatchId)
                .collect(Collectors.toSet())).forEach(batch -> batch.requireNotExpired(request.shippedOn()));
        String carrier = request.carrierReference() == null ? null : request.carrierReference().trim();
        shipments.saveAndFlush(new DispatchShipment(id, request.shippedOn(), carrier));
        audit.record("DISPATCH_SHIPPED", "DispatchRecord", id);
        return responses(List.of(dispatch)).get(dispatch);
    }

    /** Only for a dispatch that never physically happened. Goods a customer held come back through a return instead. */
    @Transactional
    public DispatchResponse reverse(UUID id, String reason, Set<String> permissions) {
        DispatchRecord dispatch = lock(id);
        if (corrections.existsByDispatchId(id)) {
            throw new BusinessRuleException("This dispatch was already reversed.");
        }
        if (shipments.existsByDispatchId(id) || reversals.existsByDispatchId(id)) {
            throw new BusinessRuleException("These goods physically shipped. Record a customer return instead.");
        }
        List<DispatchItem> lines = items.findByDispatchIdIn(List.of(id));
        // Goods that were out when their recall closed were not counted as stock then, and must not just reappear.
        List<String> closed = recallHolds.recallsClosedSince(lines.stream().map(DispatchItem::getProductionBatchId)
                .collect(Collectors.toSet()), dispatch.getCreatedAt());
        if (!closed.isEmpty() && !permissions.contains(Permissions.RECALL_MANAGE)) {
            throw new QualityOsException(ErrorCode.RECALL_HOLD, "These goods were dispatched before recall "
                    + String.join(", ", closed) + " closed. Only someone who can manage recalls may put them back in stock.");
        }
        lines.stream()
                .sorted(Comparator.comparing(DispatchItem::getProductionBatchId))
                .forEach(line -> batches.findForUpdate(line.getProductionBatchId())
                        .orElseThrow(() -> new ResourceNotFoundException("Production batch", line.getProductionBatchId()))
                        .returnDispatched(line.getQuantity()));
        finishedProducts.findByDispatchItemIdIn(lines.stream().map(DispatchItem::getId).toList())
                .forEach(unit -> unit.setDispatchItemId(null));
        corrections.saveAndFlush(TraceCorrection.ofDispatch(id, reason.trim()));
        audit.record("DISPATCH_REVERSED", "DispatchRecord", id, null, Map.of("reason", reason.trim()));
        if (!closed.isEmpty()) {
            audit.record("RECALL_STOCK_RESTORED", "DispatchRecord", id, null,
                    Map.of("recalls", closed, "reason", reason.trim()));
        }
        return responses(List.of(dispatch)).get(dispatch);
    }

    /** Returns the reason for letting held goods out, or refuses the dispatch. */
    private String requireRecallOverride(Map<UUID, List<String>> held, String reason, Set<String> permissions) {
        if (!StringUtils.hasText(reason)) {
            String batchNumbers = batches.findAllById(held.keySet()).stream()
                    .map(ProductionBatch::getBatchNumber).sorted().collect(Collectors.joining(", "));
            String recalls = held.values().stream().flatMap(List::stream).distinct().sorted()
                    .collect(Collectors.joining(", "));
            throw new QualityOsException(ErrorCode.RECALL_HOLD, "Batch " + batchNumbers + " is under recall " + recalls
                    + ". Someone who can manage recalls may still dispatch it, with a reason.");
        }
        if (!permissions.contains(Permissions.RECALL_MANAGE)) {
            throw new QualityOsException(ErrorCode.FORBIDDEN,
                    "Only someone who can manage recalls may dispatch goods under recall.");
        }
        return reason.trim();
    }

    private void ship(DispatchRecord dispatch, DispatchItemRequest line) {
        ProductionBatch batch = batches.findForUpdate(line.productionBatchId())
                .orElseThrow(() -> new BusinessRuleException("This batch does not exist."));
        scope.requireAllowed(batch.getFacilityId(), "Batch", batch.getId().toString());
        requireNoOutgoingInspection(batch);
        production.requireWholeOfProduct(batch.getProductId(), line.quantity());
        batch.requireNotExpired(LocalDate.now(ZoneId.of(organizations.getCurrent().timezone())));
        batch.dispatch(line.quantity());
        DispatchItem item = items.saveAndFlush(new DispatchItem(dispatch.getId(), batch.getId(), line.quantity()));
        List<String> serials = line.serialNumbers() == null ? List.of() : line.serialNumbers();
        if (serials.isEmpty()) {
            // A batch whose units carry serial numbers ships them by number, or trace and recall lose them.
            if (finishedProducts.countByProductionBatchIdAndDispatchItemIdIsNull(batch.getId()) > 0) {
                throw new BusinessRuleException("Batch %s is tracked by serial number. Give the serial number of each unit sent."
                        .formatted(batch.getBatchNumber()));
            }
            return;
        }
        if (BigDecimal.valueOf(serials.size()).compareTo(line.quantity()) != 0) {
            throw new BusinessRuleException("The number of serial numbers must match the quantity.");
        }
        List<FinishedProduct> units = finishedProducts.findBySerialNumberIn(serials);
        boolean valid = units.size() == serials.size() && units.stream().allMatch(unit ->
                unit.getProductionBatchId().equals(batch.getId()) && unit.getDispatchItemId() == null);
        if (!valid) {
            throw new BusinessRuleException("A serial number is unknown, already shipped, or from another batch.");
        }
        units.forEach(unit -> unit.setDispatchItemId(item.getId()));
    }

    /**
     * An outgoing inspection checks what is left to ship, so nothing leaves while one is open. The batch is locked
     * first, so a dispatch and the start of an inspection cannot pass each other.
     */
    private void requireNoOutgoingInspection(ProductionBatch batch) {
        List<String> open = jdbc.queryForList("""
                SELECT inspection_number FROM inspections
                WHERE production_batch_id = ? AND return_item_id IS NULL AND inspection_type = 'OQC'
                  AND status NOT IN ('COMPLETED', 'CANCELLED')
                """, String.class, batch.getId());
        if (!open.isEmpty()) {
            throw new BusinessRuleException("Batch " + batch.getBatchNumber() + " is in outgoing inspection "
                    + open.getFirst() + ". Dispatch it once that inspection is decided.");
        }
    }

    /** Everything shipped from these batches. */
    @Transactional(readOnly = true)
    public List<DispatchResponse> forBatches(Collection<UUID> batchIds) {
        if (batchIds.isEmpty()) {
            return List.of();
        }
        List<UUID> dispatchIds = items.findByProductionBatchIdIn(batchIds).stream()
                .map(DispatchItem::getDispatchId).distinct().toList();
        List<DispatchRecord> found = dispatches.findAllById(dispatchIds);
        Map<DispatchRecord, DispatchResponse> responses = responses(found);
        return found.stream()
                .sorted(Comparator.comparing(DispatchRecord::getCreatedAt))
                .map(responses::get)
                .toList();
    }

    private Map<DispatchRecord, DispatchResponse> responses(List<DispatchRecord> records) {
        List<DispatchItem> lines = items.findByDispatchIdIn(records.stream().map(DispatchRecord::getId).toList());
        Map<UUID, ProductionBatchView> shipped = production.views(lines.stream()
                        .map(DispatchItem::getProductionBatchId).filter(Objects::nonNull).distinct().toList())
                .stream().collect(Collectors.toMap(ProductionBatchView::id, Function.identity()));
        Map<UUID, String> units = new java.util.HashMap<>();
        shipped.values().forEach(batch -> units.computeIfAbsent(batch.uomId(), materials::unitCode));
        Map<UUID, Customer> named = customers.findAllById(records.stream().map(DispatchRecord::getCustomerId).toList())
                .stream().collect(Collectors.toMap(Customer::getId, Function.identity()));
        Map<UUID, List<DispatchItem>> byDispatch =
                lines.stream().collect(Collectors.groupingBy(DispatchItem::getDispatchId));
        Map<UUID, TraceCorrection> voided = corrections
                .findByDispatchIdIn(records.stream().map(DispatchRecord::getId).toList()).stream()
                .collect(Collectors.toMap(TraceCorrection::getDispatchId, Function.identity()));
        Map<UUID, DispatchShipment> confirmed = shipments
                .findByDispatchIdIn(records.stream().map(DispatchRecord::getId).toList()).stream()
                .collect(Collectors.toMap(DispatchShipment::getDispatchId, Function.identity()));
        List<DispatchReversalItem> back = reversalItems
                .findByDispatchItemIdIn(lines.stream().map(DispatchItem::getId).toList()).stream()
                .filter(item -> !item.isCancelled())
                .toList();
        Map<UUID, BigDecimal> returned = quantities(back, false);
        Map<UUID, BigDecimal> expected = quantities(back, true);
        return records.stream().collect(Collectors.toMap(Function.identity(), record -> new DispatchResponse(
                record.getId(),
                record.getDispatchNumber(),
                record.getCustomerId(),
                named.get(record.getCustomerId()).getName(),
                record.getDispatchedOn(),
                record.getReference(),
                byDispatch.getOrDefault(record.getId(), List.of()).stream().map(line -> {
                    ProductionBatchView batch = shipped.get(line.getProductionBatchId());
                    return new DispatchLine(line.getId(), batch.batchNumber(), batch.productCode(), batch.productName(),
                            line.getQuantity(), returned.getOrDefault(line.getId(), BigDecimal.ZERO),
                            expected.getOrDefault(line.getId(), BigDecimal.ZERO), units.get(batch.uomId()));
                }).toList(),
                record.getCreatedAt(),
                voided.containsKey(record.getId()) ? voided.get(record.getId()).getReason() : null,
                voided.containsKey(record.getId()) ? voided.get(record.getId()).getCreatedAt() : null,
                confirmed.containsKey(record.getId()) ? confirmed.get(record.getId()).getShippedOn() : null,
                confirmed.containsKey(record.getId()) ? confirmed.get(record.getId()).getCarrierReference() : null)));
    }

    private static CustomerResponse toResponse(Customer customer) {
        return new CustomerResponse(customer.getId(), customer.getCode(), customer.getName(), customer.getGstin(),
                customer.getContactPerson(), customer.getEmail(), customer.getPhone(), customer.getAddress());
    }

    private static Map<UUID, BigDecimal> quantities(List<DispatchReversalItem> items, boolean expected) {
        return items.stream()
                .filter(item -> (item.getStatus() == DispatchReversalItem.Status.EXPECTED) == expected)
                .collect(Collectors.toMap(
                        DispatchReversalItem::getDispatchItemId, DispatchReversalItem::getQuantity, BigDecimal::add));
    }

    @Transactional(readOnly = true)
    public Map<UUID, CustomerResponse> customersById(Collection<UUID> ids) {
        return customers.findAllById(ids).stream().collect(Collectors.toMap(Customer::getId, DispatchService::toResponse));
    }

    /** The dispatches behind these lines, however they ended. */
    @Transactional(readOnly = true)
    public List<DispatchResponse> forItems(Collection<UUID> itemIds) {
        List<UUID> ids = items.findAllById(itemIds).stream().map(DispatchItem::getDispatchId).distinct().toList();
        List<DispatchRecord> found = dispatches.findAllById(ids);
        Map<DispatchRecord, DispatchResponse> answers = responses(found);
        return found.stream().map(answers::get).toList();
    }

    /** Reminds daily about goods that may have left without anyone saying so. Runs under the current tenant. */
    @Transactional
    public int remindUnconfirmed() {
        LocalDate today = LocalDate.now(ZoneId.of(organizations.getCurrent().timezone()));
        long waiting = dispatches.countUnconfirmed(today.minusDays(UNCONFIRMED_AFTER_DAYS));
        if (waiting == 0 || notifications.sentSince(
                NotificationType.DISPATCH_SHIPMENT_UNCONFIRMED, Instant.now().minus(Duration.ofDays(1)))) {
            return 0;
        }
        notifications.notify(access.holdersOf(Permissions.TRACEABILITY_MANAGE),
                NotificationType.DISPATCH_SHIPMENT_UNCONFIRMED,
                waiting + " dispatches have no confirmed shipment",
                "Confirm each shipment, or cancel the dispatch if the goods never left.", "/dispatches",
                new EmailContent(EmailTemplate.SHIPMENTS_UNCONFIRMED, Map.of("count", String.valueOf(waiting))));
        return (int) waiting;
    }

    private DispatchRecord lock(UUID id) {
        DispatchRecord dispatch =
                dispatches.findForUpdate(id).orElseThrow(() -> new ResourceNotFoundException("Dispatch", id));
        scope.require(items.facilitiesOf(id), "Dispatch", id.toString());
        return dispatch;
    }
}
