package com.qualityos.inspection.service;

import com.qualityos.inspection.entity.AqlTable;
import com.qualityos.common.attachment.AttachmentPolicy;
import com.qualityos.common.attachment.AttachmentService;
import com.qualityos.common.audit.AuditService;
import com.qualityos.common.exception.BusinessRuleException;
import com.qualityos.common.exception.ResourceNotFoundException;
import com.qualityos.common.persistence.DocumentNumberService;
import com.qualityos.common.persistence.Searches;
import com.qualityos.common.response.PageResponse;
import com.qualityos.common.security.Permissions;
import com.qualityos.common.tenant.TenantContext;
import com.qualityos.identity.service.FacilityScope;
import com.qualityos.identity.service.ReviewPolicy;
import com.qualityos.inspection.dto.InspectionDtos.ApproveRequest;
import com.qualityos.inspection.dto.InspectionDtos.CreateInspectionRequest;
import com.qualityos.inspection.dto.InspectionDtos.DecisionResponse;
import com.qualityos.inspection.dto.InspectionDtos.InspectionLink;
import com.qualityos.inspection.dto.InspectionDtos.DispositionRequest;
import com.qualityos.calibration.service.InstrumentService;
import com.qualityos.inspection.dto.InspectionDtos.ExecuteRequest;
import com.qualityos.inspection.dto.InspectionDtos.RecordInstrumentsRequest;
import com.qualityos.inspection.dto.InspectionDtos.InspectionDetail;
import com.qualityos.inspection.dto.InspectionDtos.InspectionSummary;
import com.qualityos.inspection.dto.InspectionDtos.ResultRequest;
import com.qualityos.inspection.dto.InspectionDtos.ResultResponse;
import com.qualityos.inspection.dto.TemplateDtos.ApplicableTemplates;
import com.qualityos.inspection.dto.TemplateDtos.ParameterSpec;
import com.qualityos.inspection.dto.TemplateDtos.SpecSnapshot;
import com.qualityos.inspection.entity.Inspection;
import com.qualityos.inspection.entity.Inspection.Disposition;
import com.qualityos.inspection.entity.Inspection.Evaluation;
import com.qualityos.inspection.entity.InspectionApproval;
import com.qualityos.inspection.entity.InspectionResult;
import com.qualityos.inspection.entity.InspectionTemplate;
import com.qualityos.inspection.entity.TemplateVersion;
import com.qualityos.inspection.repository.InspectionApprovalRepository;
import com.qualityos.inspection.repository.InspectionRepository;
import com.qualityos.inspection.repository.InspectionResultRepository;
import com.qualityos.inspection.service.EvaluationEngine.Outcome;
import com.qualityos.inspection.service.EvaluationEngine.Value;
import com.qualityos.material.dto.MaterialDtos.MaterialReference;
import com.qualityos.material.service.MaterialService;
import com.qualityos.materialreceipt.dto.MaterialReceiptDtos.ReceivedBatch;
import com.qualityos.materialreceipt.dto.MaterialReceiptDtos.LotView;
import com.qualityos.materialreceipt.service.MaterialReceiptService;
import com.qualityos.supplier.dto.SupplierDtos.SupplierReference;
import com.qualityos.supplier.service.SupplierService;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import com.qualityos.quality.dto.QualityDtos.InspectionFailure;
import com.qualityos.quality.service.NcrService;
import com.qualityos.traceability.dto.TraceabilityDtos.ProductionBatchView;
import com.qualityos.traceability.dto.TraceabilityDtos.ReturnedGoods;
import com.qualityos.traceability.service.DispatchReturnService;
import com.qualityos.traceability.service.ProductionService;
import com.qualityos.inspection.dto.InspectionDtos.InspectionHistory;
import java.math.BigDecimal;
import java.util.Collection;
import com.qualityos.calibration.service.ReinspectionRequired;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import com.qualityos.subscription.service.PlanLimits;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
public class InspectionService implements AttachmentPolicy {

    private final PlanLimits limits;
    private static final String ENTITY = "Inspection";
    private static final String ATTACHMENT_TYPE = "INSPECTION";

    private final InspectionRepository inspections;
    private final InspectionResultRepository results;
    private final InspectionApprovalRepository approvals;
    private final InspectionTemplateService templates;
    private final MaterialReceiptService receipts;
    private final SupplierService suppliers;
    private final MaterialService materials;
    private final AttachmentService attachments;
    private final DocumentNumberService numbers;
    private final InstrumentService instruments;
    private final AuditService audit;
    private final InspectionAlerts inspectionAlerts;
    private final NcrService ncrs;
    private final ProductionService production;
    private final DispatchReturnService returns;
    private final JsonMapper json;
    private final FacilityScope scope;
    private final ReviewPolicy reviewPolicy;
    private final AqlSwitching switching;

    /** Lazy because the attachment service collects every policy, and this class is one. */
    InspectionService(
            PlanLimits limits,
            InspectionRepository inspections,
            InspectionResultRepository results,
            InspectionApprovalRepository approvals,
            InspectionTemplateService templates,
            MaterialReceiptService receipts,
            SupplierService suppliers,
            MaterialService materials,
            @Lazy AttachmentService attachments,
            DocumentNumberService numbers,
            AuditService audit,
            InstrumentService instruments,
            InspectionAlerts inspectionAlerts,
            NcrService ncrs,
            ProductionService production,
            DispatchReturnService returns,
            JsonMapper json,
            FacilityScope scope,
            ReviewPolicy reviewPolicy,
            AqlSwitching switching) {
        this.switching = switching;
        this.limits = limits;
        this.reviewPolicy = reviewPolicy;
        this.scope = scope;
        this.instruments = instruments;
        this.inspections = inspections;
        this.results = results;
        this.approvals = approvals;
        this.templates = templates;
        this.receipts = receipts;
        this.suppliers = suppliers;
        this.materials = materials;
        this.attachments = attachments;
        this.numbers = numbers;
        this.audit = audit;
        this.inspectionAlerts = inspectionAlerts;
        this.ncrs = ncrs;
        this.production = production;
        this.returns = returns;
        this.json = json;
    }

    @Transactional(readOnly = true)
    public PageResponse<InspectionSummary> list(
            String search, Inspection.Status status, UUID supplierId, Pageable pageable) {
        Specification<Inspection> filter =
                Specification.<Inspection>where(Searches.contains(search, "inspectionNumber", "batchNumber"))
                        .and(Searches.equalTo("status", status))
                        .and(Searches.equalTo("supplierId", supplierId));
        Page<Inspection> page = inspections.findAll(scope.limit(filter, "facilityId"), pageable);
        Map<UUID, SupplierReference> supplierNames = suppliers.references(page.stream()
                .map(Inspection::getSupplierId).filter(Objects::nonNull).collect(Collectors.toSet()));
        Map<UUID, MaterialReference> referenced = materials.references(page.stream()
                .map(Inspection::getMaterialId).filter(Objects::nonNull).collect(Collectors.toSet()));
        Map<UUID, ProductionBatchView> made = production.views(page.stream()
                        .map(Inspection::getProductionBatchId).filter(Objects::nonNull).toList())
                .stream().collect(Collectors.toMap(ProductionBatchView::id, Function.identity()));
        return PageResponse.from(page, inspection -> {
            Subject subject;
            if (inspection.getMaterialId() != null) {
                MaterialReference material = referenced.get(inspection.getMaterialId());
                subject = new Subject(
                        supplierNames.get(inspection.getSupplierId()).name(), material.code(), material.name(),
                        material.uomId(), null, null);
            } else {
                ProductionBatchView batch = made.get(inspection.getProductionBatchId());
                subject = new Subject(null, batch.productCode(), batch.productName(), batch.uomId(), null, null);
            }
            return new InspectionSummary(
                    inspection.getId(),
                    inspection.getInspectionNumber(),
                    inspection.getInspectionType().name(),
                    subject.supplierName(),
                    subject.code(),
                    subject.name(),
                    inspection.getBatchNumber(),
                    inspection.getStatus().name(),
                    name(inspection.getEvaluatedResult()),
                    name(inspection.getFinalResult()),
                    name(inspection.getDisposition()),
                    inspection.getCreatedAt());
        });
    }

    @Transactional(readOnly = true)
    public InspectionDetail get(UUID id) {
        Inspection inspection = inspections.findById(id).orElseThrow(() -> new ResourceNotFoundException(ENTITY, id));
        scope.requireAllowed(inspection.getFacilityId(), ENTITY, id.toString());
        return toDetail(inspection);
    }

    /**
     * A reinspection of reworked goods covers only those goods, so its quantity and sample follow what was reworked,
     * not the whole batch.
     */
    @Transactional
    public InspectionDetail createForRework(UUID productionBatchId, UUID templateId, BigDecimal reworked) {
        CreateInspectionRequest given = new CreateInspectionRequest(null, productionBatchId, null, templateId);
        CreateInspectionRequest request = templateId != null ? given
                : new CreateInspectionRequest(null, productionBatchId, null, chooseTemplate(given));
        return toDetail(inspectProductionBatch(request, reworked));
    }

    /** Freezes the specification in force today. Later template changes never reach this inspection. */
    @Transactional
    public InspectionDetail create(CreateInspectionRequest given) {
        requireOneSubject(given.receiptItemId(), given.productionBatchId(), given.returnItemId());
        CreateInspectionRequest request = given.templateId() != null ? given : new CreateInspectionRequest(
                given.receiptItemId(), given.productionBatchId(), given.returnItemId(), chooseTemplate(given));
        if (request.receiptItemId() != null) {
            return toDetail(inspectLot(request));
        }
        return toDetail(request.returnItemId() != null ? inspectReturn(request) : inspectProductionBatch(request, null));
    }

    /**
     * The published templates that fit an inspection, and the one it gets when none is chosen. A lot takes any type,
     * preferring IQC. A production batch takes the type due at its stage: IPQC, FQC, or OQC once released. Returned goods take FQC or
     * OQC.
     */
    @Transactional(readOnly = true)
    public ApplicableTemplates applicableTemplates(UUID receiptItemId, UUID productionBatchId, UUID returnItemId) {
        requireOneSubject(receiptItemId, productionBatchId, returnItemId);
        if (receiptItemId != null) {
            return templates.applicable(receipts.batch(receiptItemId).materialId(), null,
                    EnumSet.allOf(InspectionTemplate.Type.class), Set.of(InspectionTemplate.Type.IQC));
        }
        if (productionBatchId != null) {
            ProductionBatchView batch = reachable(production.batch(productionBatchId));
            Set<InspectionTemplate.Type> due = production.dueInspection(productionBatchId)
                    .map(type -> Set.of(InspectionTemplate.Type.valueOf(type)))
                    .orElse(Set.of());
            return templates.applicable(null, batch.productId(), due, due);
        }
        ProductionBatchView batch = reachable(production.batch(returns.returnedGoods(returnItemId).productionBatchId()));
        Set<InspectionTemplate.Type> outgoing = Set.of(InspectionTemplate.Type.FQC, InspectionTemplate.Type.OQC);
        return templates.applicable(null, batch.productId(), outgoing, outgoing);
    }

    /** A batch outside the person's facilities is as good as missing, so nothing about it shows. */
    private ProductionBatchView reachable(ProductionBatchView batch) {
        scope.requireAllowed(batch.facilityId(), "Batch", batch.id().toString());
        return batch;
    }

    private UUID chooseTemplate(CreateInspectionRequest request) {
        ApplicableTemplates fit =
                applicableTemplates(request.receiptItemId(), request.productionBatchId(), request.returnItemId());
        if (fit.suggestedId() != null) {
            return fit.suggestedId();
        }
        throw new BusinessRuleException(fit.templates().isEmpty()
                ? "No published template fits this inspection. Publish %s first.".formatted(missingTemplate(request))
                : "More than one template fits this inspection. Choose one.");
    }

    /** Which template would do, so that a batch waiting on it says what to publish. */
    private String missingTemplate(CreateInspectionRequest request) {
        if (request.productionBatchId() == null) {
            return "one";
        }
        ProductionBatchView batch = production.batch(request.productionBatchId());
        return production.dueInspection(request.productionBatchId())
                .map(type -> "%s template for %s".formatted(switch (type) {
                    case "IPQC" -> "an in-process (IPQC)";
                    case "FQC" -> "a final (FQC)";
                    default -> "an outgoing (OQC)";
                }, batch.productCode()))
                .orElse("one");
    }

    private static void requireOneSubject(UUID receiptItemId, UUID productionBatchId, UUID returnItemId) {
        if (Stream.of(receiptItemId, productionBatchId, returnItemId).filter(Objects::nonNull).count() != 1) {
            throw new BusinessRuleException("Choose one received batch, production batch or return to inspect.");
        }
    }

    private Inspection inspectReturn(CreateInspectionRequest request) {
        ReturnedGoods goods = returns.startInspection(request.returnItemId());
        ProductionBatchView batch = production.batch(goods.productionBatchId());
        InspectionTemplate template = templates.requireUsableForProduct(request.templateId(), batch.productId());
        if (template.getInspectionType() != InspectionTemplate.Type.FQC
                && template.getInspectionType() != InspectionTemplate.Type.OQC) {
            throw new BusinessRuleException("Returned goods take a final or outgoing inspection template.");
        }
        TemplateVersion version = templates.versionInForce(template.getId());
        TemplateVersion.SamplingPlan plan = version.planFor(goods.quantity(), AqlTable.Severity.NORMAL,
                materials.bulkUnitCode(batch.uomId()));
        Inspection inspection = new Inspection(
                numbers.next("INS"),
                template.getInspectionType(),
                version.getId(),
                json.writeValueAsString(templates.snapshot(template.getId(), version, plan)),
                null,
                batch.id(),
                null,
                batch.facilityId(),
                null,
                batch.batchNumber(),
                goods.quantity(),
                plan.sampleSize());
        inspection.forReturnedGoods(goods.id());
        return save(inspection);
    }

    private Inspection inspectLot(CreateInspectionRequest request) {
        ReceivedBatch batch = receipts.batch(request.receiptItemId());
        InspectionTemplate template = templates.requireUsableFor(request.templateId(), batch.materialId());
        TemplateVersion version = templates.versionInForce(template.getId());
        TemplateVersion.SamplingPlan plan = version.planFor(batch.quantity(),
                severityFor(version, template.getId(), batch.supplierId()),
                materials.bulkUnitCode(materials.references(List.of(batch.materialId())).get(batch.materialId()).uomId()));
        receipts.startInspection(batch.itemId());
        return save(new Inspection(
                numbers.next("INS"),
                template.getInspectionType(),
                version.getId(),
                json.writeValueAsString(templates.snapshot(template.getId(), version, plan)),
                batch.itemId(),
                null,
                batch.supplierId(),
                batch.facilityId(),
                batch.materialId(),
                batch.internalBatch(),
                batch.quantity(),
                plan.sampleSize()));
    }

    /** @param only how much of the batch is inspected, or null for the whole of it */
    private Inspection inspectProductionBatch(CreateInspectionRequest request, BigDecimal only) {
        ProductionBatchView unlocked = production.batch(request.productionBatchId());
        InspectionTemplate template = templates.requireUsableForProduct(request.templateId(), unlocked.productId());
        // Quantities are read again under the batch's lock, so a dispatch committed meanwhile is counted.
        ProductionBatchView batch = production.lockForInspection(unlocked.id(), template.getInspectionType().name());
        TemplateVersion version = templates.versionInForce(template.getId());
        // An outgoing check covers what is left to ship. Earlier checks cover the whole batch.
        BigDecimal quantity = only != null ? only
                : template.getInspectionType() == InspectionTemplate.Type.OQC ? batch.availableQuantity()
                : batch.producedQuantity() != null ? batch.producedQuantity() : batch.plannedQuantity();
        TemplateVersion.SamplingPlan plan = version.planFor(quantity, severityFor(version, template.getId(), null),
                materials.bulkUnitCode(batch.uomId()));
        return save(new Inspection(
                numbers.next("INS"),
                template.getInspectionType(),
                version.getId(),
                json.writeValueAsString(templates.snapshot(template.getId(), version, plan)),
                null,
                batch.id(),
                null,
                batch.facilityId(),
                null,
                batch.batchNumber(),
                quantity,
                plan.sampleSize()));
    }

    /** Where the series stands, for an AQL plan; a discontinued series is refused. Other plans have none. */
    private AqlTable.Severity severityFor(TemplateVersion version, UUID templateId, UUID supplierId) {
        return version.getSamplingType() == TemplateVersion.SamplingType.AQL
                ? switching.severityFor(templateId, supplierId) : AqlTable.Severity.NORMAL;
    }

    private Inspection save(Inspection inspection) {
        limits.requireInspectionPlace();
        scope.requireAllowed(inspection.getFacilityId(), ENTITY, inspection.getInspectionNumber());
        inspections.saveAndFlush(inspection);
        audit.record("INSPECTION_CREATED", ENTITY, inspection.getId());
        return inspection;
    }

    /** The trail of inspections for a set of lots and batches. Empty sets are fine. */
    @Transactional(readOnly = true)
    public List<InspectionHistory> history(Collection<UUID> lotIds, Collection<UUID> batchIds) {
        return inspections
                .findByReceiptItemIdInOrProductionBatchIdInOrderByCreatedAt(orNone(lotIds), orNone(batchIds))
                .stream()
                .map(inspection -> new InspectionHistory(
                        inspection.getId(),
                        inspection.getInspectionNumber(),
                        inspection.getInspectionType().name(),
                        inspection.getBatchNumber(),
                        inspection.getStatus().name(),
                        name(inspection.getFinalResult()),
                        name(inspection.getDisposition()),
                        inspection.getCreatedAt(),
                        inspection.getReturnItemId()))
                .toList();
    }

    /** Whether a lot has been inspected, which raises the bar for correcting it. */
    @Transactional(readOnly = true)
    public boolean hasInspection(UUID receiptItemId) {
        return !inspections.findByReceiptItemIdIn(List.of(receiptItemId)).isEmpty();
    }

    /** Keeps inspections of corrected lots, and their open NCRs, pointing at the right supplier and material. */
    @Transactional
    public void correctSubjects(Collection<UUID> receiptItemIds, UUID supplierId, UUID materialId) {
        List<Inspection> affected = inspections.findByReceiptItemIdIn(receiptItemIds);
        affected.forEach(inspection -> inspection.correctSubject(supplierId, materialId));
        ncrs.correctSubjects(affected.stream().map(Inspection::getId).toList(), supplierId, materialId);
    }

    private static Collection<UUID> orNone(Collection<UUID> ids) {
        return ids.isEmpty() ? List.of(new UUID(0, 0)) : ids;
    }

    /**
     * Holds the goods an inspection released, once a failed calibration puts its measurements in doubt. A new
     * inspection is the only way to release them again. Goods it did not release have nothing to hold.
     */
    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void holdForReinspection(ReinspectionRequired event) {
        Inspection inspection = inspections.findForUpdate(event.inspectionId())
                .orElseThrow(() -> new ResourceNotFoundException(ENTITY, event.inspectionId()));
        String number = inspection.getInspectionNumber();
        if (inspection.getStatus() == Inspection.Status.CANCELLED) {
            throw new BusinessRuleException(number + " was cancelled and released nothing. Decide that its result stands.");
        }
        if (inspection.getStatus() != Inspection.Status.COMPLETED) {
            throw new BusinessRuleException(number + " is not finished yet. Decide once it is.");
        }
        Disposition disposition = inspection.getDisposition();
        if (disposition != Disposition.ACCEPT && disposition != Disposition.CONDITIONAL_ACCEPTANCE) {
            return;
        }
        String reason = event.instrumentCode() + " failed calibration, so " + number + " is in doubt.";
        if (inspection.getReceiptItemId() != null) {
            receipts.holdForReinspection(inspection.getReceiptItemId(), reason);
        } else {
            production.holdForReinspection(inspection.getProductionBatchId(), reason);
        }
    }

    /**
     * Starts the inspection that checks again what an earlier one released, with the same template, once a failed
     * calibration has held its goods. An outgoing inspection's batch is held, so it takes the inspection due for a
     * held batch instead. Nothing happens when the goods were not released, or a re-inspection is already open.
     */
    @Transactional
    public void startReinspection(UUID earlierId) {
        Inspection earlier = inspections.findById(earlierId)
                .orElseThrow(() -> new ResourceNotFoundException(ENTITY, earlierId));
        Disposition disposition = earlier.getDisposition();
        if (disposition != Disposition.ACCEPT && disposition != Disposition.CONDITIONAL_ACCEPTANCE) {
            return;
        }
        boolean open = inspections.findByReinspectionOfOrderByCreatedAtDesc(earlierId).stream()
                .anyMatch(later -> later.getStatus() != Inspection.Status.COMPLETED
                        && later.getStatus() != Inspection.Status.CANCELLED);
        if (open) {
            return;
        }
        // Returned goods that were accepted went back into their batch, which is what is held: the batch is checked again.
        UUID template = earlier.getInspectionType() == InspectionTemplate.Type.OQC ? null
                : templates.templateOf(earlier.getTemplateVersionId());
        InspectionDetail started = create(new CreateInspectionRequest(
                earlier.getReceiptItemId(), earlier.getProductionBatchId(), null, template));
        Inspection later = inspections.findForUpdate(started.id()).orElseThrow();
        later.reinspects(earlierId);
        inspections.saveAndFlush(later);
        audit.record("INSPECTION_REINSPECTION_STARTED", ENTITY, later.getId(), null,
                Map.of("reinspects", earlier.getInspectionNumber()));
    }

    /** For the certificate of a batch the caller may see, whose inspection was at the plant that made it. */
    InspectionDetail ofVisibleBatch(UUID id) {
        return toDetail(inspections.findById(id).orElseThrow(() -> new ResourceNotFoundException(ENTITY, id)));
    }

    private void recordOutcome(Inspection inspection, String disposition, boolean finalDecision) {
        if (inspection.getReturnItemId() != null) {
            returns.recordInspectionOutcome(inspection.getReturnItemId(), disposition, finalDecision);
        } else if (inspection.getReceiptItemId() != null) {
            receipts.recordDisposition(inspection.getReceiptItemId(), disposition, finalDecision);
        } else {
            production.recordInspectionOutcome(
                    inspection.getProductionBatchId(), inspection.getInspectionType().name(), disposition);
        }
    }

    @Transactional
    public InspectionDetail cancel(UUID id, String reason) {
        Inspection inspection = lock(id);
        if (reason == null || reason.isBlank()) {
            throw new BusinessRuleException("Say why the inspection is cancelled.");
        }
        inspection.cancel();
        if (inspection.getReturnItemId() != null) {
            returns.inspectionCancelled(inspection.getReturnItemId());
        } else if (inspection.getReceiptItemId() != null) {
            receipts.releaseInspection(inspection.getReceiptItemId());
        }
        inspections.saveAndFlush(inspection);
        audit.record("INSPECTION_CANCELLED", ENTITY, id, null, Map.of("reason", reason.trim()));
        return toDetail(inspection);
    }

    /** Adds to the instruments behind these measurements. One that is overdue or out of service is refused. */
    @Transactional
    public InspectionDetail recordInstruments(UUID id, RecordInstrumentsRequest request) {
        Inspection inspection = lock(id);
        inspection.recordingResults();
        inspections.saveAndFlush(inspection);
        instruments.recordUse(id, inspection.getInspectionNumber(), Set.copyOf(request.instrumentIds()));
        audit.record("INSPECTION_INSTRUMENTS_RECORDED", ENTITY, id);
        return toDetail(inspection);
    }

    /** Saves any number of values, which may be a partial entry. A changed value leaves an audit event. */
    @Transactional
    public InspectionDetail execute(UUID id, ExecuteRequest request) {
        Inspection inspection = lock(id);
        inspection.recordingResults();
        inspections.saveAndFlush(inspection);
        SpecSnapshot specification = specificationOf(inspection);
        Map<String, ParameterSpec> parameters =
                specification.parameters().stream().collect(Collectors.toMap(ParameterSpec::code, Function.identity()));
        Set<UUID> measuredWith = request.results().stream().map(ResultRequest::instrumentId)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        if (!measuredWith.isEmpty()) {
            instruments.recordUse(id, inspection.getInspectionNumber(), measuredWith);
        }
        Map<String, InspectionResult> existing = new HashMap<>();
        results.findByInspectionIdOrderByParameterCodeAscSampleNumberAsc(id)
                .forEach(result -> existing.put(key(result.getParameterCode(), result.getSampleNumber()), result));

        // To the database's precision, so that a time sent again compares equal to the one stored.
        Instant now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        for (ResultRequest entry : request.results()) {
            ParameterSpec parameter = parameters.get(entry.parameterCode());
            if (parameter == null) {
                throw new BusinessRuleException("%s is not part of this inspection.".formatted(entry.parameterCode()));
            }
            int allowedSamples = parameter.perSample() ? inspection.getSampleSize() : 1;
            if (entry.sampleNumber() > allowedSamples) {
                throw new BusinessRuleException(
                        "%s has only %d sample(s).".formatted(parameter.code(), allowedSamples));
            }
            Value value = typedValue(parameter, entry);
            InspectionResult result = existing.get(key(entry.parameterCode(), entry.sampleNumber()));
            // A device that was offline sends when it measured, never later than now.
            Instant measuredAt = entry.measuredAt() == null || entry.measuredAt().isAfter(now)
                    ? now : entry.measuredAt().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
            if (result != null && result.getMeasuredAt().isAfter(measuredAt)) {
                audit.record("INSPECTION_RESULT_SUPERSEDED", ENTITY, id,
                        Map.of("parameter", parameter.code(), "sample", entry.sampleNumber(),
                                "value", String.valueOf(firstNonNull(value)), "measuredAt", measuredAt.toString()),
                        Map.of("value", String.valueOf(result.displayValue()),
                                "measuredAt", result.getMeasuredAt().toString()));
                continue;
            }
            String previous = result == null ? null : result.displayValue();
            if (result == null) {
                result = new InspectionResult(id, parameter.code(), entry.sampleNumber());
            }
            result.record(value.numeric(), value.text(), value.bool(), value.date(),
                    EvaluationEngine.evaluate(parameter, value), entry.remarks(), measuredAt);
            result.measuredWith(entry.instrumentId());
            results.save(result);
            if (previous != null && !previous.equals(result.displayValue())) {
                audit.record("INSPECTION_RESULT_CHANGED", ENTITY, id,
                        Map.of("parameter", parameter.code(), "sample", entry.sampleNumber(), "value", previous),
                        Map.of("value", result.displayValue()));
            }
        }
        results.flush();
        audit.record("INSPECTION_EXECUTED", ENTITY, id);
        return toDetail(inspection);
    }

    private static Object firstNonNull(Value value) {
        return value.numeric() != null ? value.numeric().stripTrailingZeros().toPlainString()
                : value.bool() != null ? value.bool() : value.date() != null ? value.date() : value.text();
    }

    @Transactional
    public InspectionDetail submit(UUID id) {
        Inspection inspection = lock(id);
        SpecSnapshot specification = specificationOf(inspection);
        List<InspectionResult> recorded = results.findByInspectionIdOrderByParameterCodeAscSampleNumberAsc(id);
        requireComplete(inspection, specification, recorded);

        Map<String, List<Evaluation>> byParameter = recorded.stream().collect(Collectors.groupingBy(
                InspectionResult::getParameterCode,
                Collectors.mapping(InspectionResult::getEvaluation, Collectors.toList())));
        TemplateVersion.SecondSample second = specification.secondSample();
        boolean firstOfTwo = second != null && !inspection.isSecondSampleDrawn();
        int acceptanceNumber = second != null && inspection.isSecondSampleDrawn()
                ? second.acceptanceNumber() : specification.acceptanceNumber();
        int rejectsFrom = second != null && inspection.isSecondSampleDrawn()
                ? second.rejectionNumber() : specification.rejectsFrom();
        Outcome outcome = "AQL".equals(specification.samplingType())
                ? EvaluationEngine.overallByUnits(specification.parameters(), recorded.stream()
                        .map(result -> new EvaluationEngine.SampleEvaluation(
                                result.getParameterCode(), result.getSampleNumber(), result.getEvaluation()))
                        .toList(), acceptanceNumber, rejectsFrom)
                : EvaluationEngine.overall(specification.parameters(), byParameter, specification.acceptanceNumber());
        if (firstOfTwo && outcome.evaluation() != Evaluation.FAIL && outcome.nonconformingUnits() > acceptanceNumber) {
            // Between Ac1 and Re1: the first sample decides nothing, and the second is inspected before submitting.
            inspection.drawSecondSample(second.sampleSize());
            inspections.saveAndFlush(inspection);
            audit.record("INSPECTION_SECOND_SAMPLE", ENTITY, id, null, Map.of(
                    "nonconformingInFirst", outcome.nonconformingUnits(), "moreSamples", second.sampleSize()));
            return toDetail(inspection);
        }
        if ("AQL".equals(specification.samplingType())) {
            inspection.countNonconforming(outcome.nonconformingUnits());
        }
        inspection.submit(outcome.evaluation(), outcome.criticalFailure(), TenantContext.getCurrentUserId());
        inspections.saveAndFlush(inspection);
        decide(id, "SUBMITTED", outcome.evaluation().name());
        audit.record("INSPECTION_SUBMITTED", ENTITY, id, null, Map.of("evaluation", outcome.evaluation()));
        if (outcome.criticalFailure()) {
            recordOutcome(inspection, Disposition.HOLD.name(), false);
            decide(id, "HOLD", "Automatic hold: a critical parameter failed.");
            audit.record("MATERIAL_HELD", ENTITY, id);
        }
        inspectionAlerts.submitted(inspection, outcome.criticalFailure());
        return toDetail(inspection);
    }

    @Transactional
    public InspectionDetail approve(UUID id, ApproveRequest request) {
        Inspection inspection = lock(id);
        UUID actor = TenantContext.getCurrentUserId();
        boolean selfReview = reviewPolicy.permits(
                actor, inspection.getSubmittedBy(), ENTITY, id, "INSPECTION_APPROVE", request.note());
        inspection.approve(request.result(), actor, selfReview);
        inspections.saveAndFlush(inspection);
        countForSwitching(inspection);
        decide(id, "APPROVED", request.note());
        audit.record("INSPECTION_APPROVED", ENTITY, id, null, Map.of("result", inspection.getFinalResult()));
        inspectionAlerts.approved(inspection);
        return toDetail(inspection);
    }

    @Transactional
    public InspectionDetail sendBack(UUID id, String note) {
        Inspection inspection = lock(id);
        UUID inspector = inspection.getSubmittedBy();
        UUID actor = TenantContext.getCurrentUserId();
        inspection.sendBack(actor, reviewPolicy.permits(actor, inspector, ENTITY, id, "INSPECTION_SEND_BACK", note));
        inspections.saveAndFlush(inspection);
        recordOutcome(inspection, null, false);
        decide(id, "SENT_BACK", note);
        audit.record("INSPECTION_SENT_BACK", ENTITY, id, null, Map.of("note", note));
        inspectionAlerts.sentBack(inspection, inspector, note);
        return toDetail(inspection);
    }

    /** A conditional release of failed material is an exception, so it must state why. */
    @Transactional
    public InspectionDetail dispose(UUID id, DispositionRequest request, java.util.Set<String> permissions) {
        Inspection inspection = lock(id);
        Disposition decision = request.disposition();
        if (decision == Disposition.CONDITIONAL_ACCEPTANCE && (request.note() == null || request.note().isBlank())) {
            throw new BusinessRuleException("Conditional acceptance needs a justification.");
        }
        Disposition previous = inspection.getDisposition();
        boolean accepted = decision == Disposition.ACCEPT || decision == Disposition.CONDITIONAL_ACCEPTANCE;
        if (accepted && inspection.getReturnItemId() != null) {
            returns.requireRecallRelease(inspection.getReturnItemId(), request.recallReleaseReason(), permissions);
        }
        inspection.dispose(decision);
        inspections.saveAndFlush(inspection);
        recordOutcome(inspection, decision.name(), decision.isFinal());
        decide(id, decision.name(), request.note());
        audit.record("MATERIAL_DISPOSITION_RECORDED", ENTITY, id,
                previous == null ? null : Map.of("disposition", previous), Map.of("disposition", decision));
        inspectionAlerts.disposed(inspection);
        raiseNcrIfNeeded(inspection, decision);
        return toDetail(inspection);
    }

    @Override
    public String entityType() {
        return ATTACHMENT_TYPE;
    }

    @Override
    public String viewPermission() {
        return Permissions.INSPECTION_VIEW;
    }

    @Override
    public String managePermission() {
        return Permissions.INSPECTION_EXECUTE;
    }

    @Override
    public boolean parentExists(UUID entityId) {
        return inspections.existsById(entityId);
    }

    /** Evidence cannot change once the inspection is submitted. */
    @Override
    public boolean locked(UUID entityId) {
        return inspections.findById(entityId).map(inspection -> !inspection.isOpenForResults()).orElse(false);
    }

    private Inspection lock(UUID id) {
        Inspection inspection =
                inspections.findForUpdate(id).orElseThrow(() -> new ResourceNotFoundException(ENTITY, id));
        scope.requireAllowed(inspection.getFacilityId(), ENTITY, id.toString());
        return inspection;
    }

    private void decide(UUID id, String decision, String note) {
        approvals.saveAndFlush(new InspectionApproval(id, decision, note));
    }

    /** Failed material always gets an NCR, however it was disposed of. So does good material rejected or reworked. */
    private void raiseNcrIfNeeded(Inspection inspection, Disposition decision) {
        boolean rejected = decision == Disposition.REJECT || decision == Disposition.REWORK;
        if (inspection.getFinalResult() != Inspection.Result.FAIL && !rejected) {
            return;
        }
        SpecSnapshot specification = specificationOf(inspection);
        Map<String, Boolean> criticality = specification.parameters().stream()
                .collect(Collectors.toMap(p -> p.code(), p -> "CRITICAL".equals(String.valueOf(p.criticality()))));
        List<String> failed = results.findByInspectionIdOrderByParameterCodeAscSampleNumberAsc(inspection.getId())
                .stream()
                .filter(result -> result.getEvaluation() == Evaluation.FAIL)
                .map(InspectionResult::getParameterCode)
                .distinct()
                .toList();
        // Plain words, as a person would write them: "conditional acceptance", not CONDITIONAL_ACCEPTANCE.
        String disposition = decision.name().toLowerCase(java.util.Locale.ROOT).replace('_', ' ');
        String description = failed.isEmpty()
                ? "Material disposed of as " + disposition + "."
                : "Failed parameters: " + String.join(", ", failed) + ". Disposition: " + disposition + ".";
        ncrs.raiseFromInspection(new InspectionFailure(
                inspection.getId(),
                inspection.getInspectionNumber(),
                inspection.getSupplierId(),
                inspection.getMaterialId(),
                inspection.getBatchNumber(),
                failed.stream().anyMatch(code -> criticality.getOrDefault(code, false)),
                description,
                rejected ? inspection.getQuantity() : null,
                rejected ? unitOf(inspection) : null,
                inspection.getFacilityId()));
    }

    /** What the inspected quantity is counted in: the lot's unit, or the unit of the batch's product. */
    private UUID unitOf(Inspection inspection) {
        if (inspection.getReceiptItemId() != null) {
            return receipts.lots(List.of(inspection.getReceiptItemId())).stream()
                    .findFirst().map(LotView::uomId).orElse(null);
        }
        return inspection.getProductionBatchId() == null ? null
                : production.batch(inspection.getProductionBatchId()).uomId();
    }

    /**
     * A lot sampled by AQL counts toward its series once decided, when this is its original inspection: not a
     * return's, nor a repeat of a lot already decided under the same template.
     */
    private void countForSwitching(Inspection inspection) {
        SpecSnapshot specification = specificationOf(inspection);
        if (specification.severity() == null || inspection.getReturnItemId() != null
                || inspection.getNonconformingUnits() == null || !switching.isOriginal(inspection.getId())) {
            return;
        }
        switching.record(new AqlSwitching.Lot(
                switching.templateOf(inspection.getTemplateVersionId()),
                inspection.getSupplierId(),
                inspection.getQuantity().setScale(0, java.math.RoundingMode.CEILING).longValueExact(),
                AqlTable.Level.valueOf(specification.inspectionLevel()),
                specification.aql(),
                AqlTable.Severity.valueOf(specification.severity()),
                specification.secondSample() != null && inspection.isSecondSampleDrawn()
                        ? specification.secondSample().acceptanceNumber() : specification.acceptanceNumber(),
                inspection.getNonconformingUnits(),
                inspection.getFinalResult() == Inspection.Result.PASS,
                specification.secondSample() == null ? null : !inspection.isSecondSampleDrawn()));
    }

    private SpecSnapshot specificationOf(Inspection inspection) {
        return json.readValue(inspection.getSpecSnapshot(), SpecSnapshot.class);
    }

    private static String key(String code, int sample) {
        return code + "#" + sample;
    }

    private static Value typedValue(ParameterSpec parameter, ResultRequest entry) {
        Value value = switch (parameter.dataType()) {
            case NUMERIC -> new Value(entry.valueNumeric(), null, null, null);
            case TEXT -> new Value(null, entry.valueText(), null, null);
            case BOOLEAN -> new Value(null, null, entry.valueBoolean(), null);
            case DATE -> new Value(null, null, null, entry.valueDate());
        };
        if (value.numeric() == null && value.bool() == null && value.date() == null
                && (value.text() == null || value.text().isBlank())) {
            throw new BusinessRuleException("%s needs a value of type %s."
                    .formatted(parameter.code(), parameter.dataType()));
        }
        return value;
    }

    private void requireComplete(Inspection inspection, SpecSnapshot specification, List<InspectionResult> recorded) {
        Map<String, Long> counts = recorded.stream()
                .collect(Collectors.groupingBy(InspectionResult::getParameterCode, Collectors.counting()));
        Set<String> evidence = Set.copyOf(attachments.categories(ATTACHMENT_TYPE, inspection.getId()));
        List<String> problems = new ArrayList<>();
        for (ParameterSpec parameter : specification.parameters()) {
            long expected = parameter.perSample() ? inspection.getSampleSize() : 1;
            if (parameter.mandatory() && counts.getOrDefault(parameter.code(), 0L) < expected) {
                problems.add(parameter.code() + " is incomplete");
            }
            if (parameter.evidenceRequired() && !evidence.contains(parameter.code())) {
                problems.add(parameter.code() + " needs evidence");
            }
        }
        if (!problems.isEmpty()) {
            throw new BusinessRuleException(String.join("; ", problems) + ".");
        }
    }

    private record Subject(
            String supplierName, String code, String name, UUID uomId, BigDecimal enteredQuantity, UUID enteredUomId) {
    }

    /** What was inspected, in the same words whether it arrived from a supplier or was made here. */
    private Subject subjectOf(Inspection inspection) {
        if (inspection.getReceiptItemId() != null) {
            ReceivedBatch batch = receipts.batch(inspection.getReceiptItemId());
            // Shown as counted only while the inspection covers the whole lot as it was received.
            boolean asReceived = batch.enteredQuantity() != null
                    && batch.quantity().compareTo(inspection.getQuantity()) == 0;
            return new Subject(batch.supplierName(), batch.materialCode(), batch.materialName(), batch.uomId(),
                    asReceived ? batch.enteredQuantity() : null, asReceived ? batch.enteredUomId() : null);
        }
        ProductionBatchView batch = production.batch(inspection.getProductionBatchId());
        return new Subject(null, batch.productCode(), batch.productName(), batch.uomId(), null, null);
    }

    private InspectionDetail toDetail(Inspection inspection) {
        Subject subject = subjectOf(inspection);
        return new InspectionDetail(
                inspection.getId(),
                inspection.getInspectionNumber(),
                inspection.getInspectionType().name(),
                inspection.getReceiptItemId(),
                inspection.getProductionBatchId(),
                subject.supplierName(),
                subject.code(),
                subject.name(),
                inspection.getBatchNumber(),
                inspection.getQuantity(),
                subject.uomId(),
                subject.enteredQuantity(),
                subject.enteredUomId(),
                inspection.getSampleSize(),
                inspection.isSecondSampleDrawn(),
                inspection.getStatus().name(),
                name(inspection.getEvaluatedResult()),
                name(inspection.getFinalResult()),
                name(inspection.getDisposition()),
                inspection.getSubmittedAt(),
                inspection.getApprovedAt(),
                specificationOf(inspection),
                results.findByInspectionIdOrderByParameterCodeAscSampleNumberAsc(inspection.getId()).stream()
                        .map(result -> new ResultResponse(
                                result.getParameterCode(),
                                result.getSampleNumber(),
                                result.getValueNumeric(),
                                result.getValueText(),
                                result.getValueBoolean(),
                                result.getValueDate(),
                                result.getEvaluation().name(),
                                result.getRemarks(),
                                result.getInstrumentId(),
                                result.getMeasuredAt()))
                        .toList(),
                approvals.findByInspectionIdOrderByCreatedAtAsc(inspection.getId()).stream()
                        .map(decision -> new DecisionResponse(
                                decision.getDecision(),
                                decision.getNote(),
                                decision.getCreatedBy(),
                                decision.getCreatedAt()))
                        .toList(),
                instruments.usedBy(inspection.getId()),
                Optional.ofNullable(inspection.getReinspectionOf()).flatMap(inspections::findById)
                        .map(InspectionService::link).orElse(null),
                inspections.findByReinspectionOfOrderByCreatedAtDesc(inspection.getId()).stream()
                        .filter(later -> later.getStatus() != Inspection.Status.CANCELLED)
                        .findFirst().map(InspectionService::link).orElse(null));
    }

    private static InspectionLink link(Inspection inspection) {
        return new InspectionLink(inspection.getId(), inspection.getInspectionNumber(), inspection.getStatus().name());
    }

    private static String name(Enum<?> value) {
        return value == null ? null : value.name();
    }
}
