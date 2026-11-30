package com.qualityos.inspection.service;

import com.qualityos.common.exception.BusinessRuleException;
import com.qualityos.common.report.HtmlPdf;
import com.qualityos.common.util.DayLabels;
import com.qualityos.common.util.Quantities;
import com.qualityos.identity.service.TenantAccessService;
import com.qualityos.inspection.dto.InspectionDtos.InspectionDetail;
import com.qualityos.inspection.dto.InspectionDtos.InspectionHistory;
import com.qualityos.inspection.dto.InspectionDtos.ResultResponse;
import com.qualityos.inspection.dto.TemplateDtos.ParameterSpec;
import com.qualityos.material.dto.MaterialDtos.UnitResponse;
import com.qualityos.material.service.MaterialService;
import com.qualityos.organization.dto.OrganizationResponse;
import com.qualityos.organization.service.OrganizationService;
import com.qualityos.traceability.dto.TraceabilityDtos.DispatchLine;
import com.qualityos.traceability.dto.TraceabilityDtos.DispatchResponse;
import com.qualityos.traceability.dto.TraceabilityDtos.ProductionBatchView;
import com.qualityos.traceability.service.DispatchService;
import com.qualityos.traceability.service.ProductionService;
import com.qualityos.traceability.service.RecallHolds;
import com.samskivert.mustache.Template;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * What a customer is sent with a batch: its final inspection's results against the specification frozen into that
 * inspection. Only for a batch that is released and under no open recall. Goods received from another plant are
 * certified by the inspection where they were made.
 */
@Component
public class CertificateOfAnalysis {

    private final InspectionService inspections;
    private final ProductionService production;
    private final DispatchService dispatches;
    private final RecallHolds recallHolds;
    private final MaterialService materials;
    private final OrganizationService organizations;
    private final TenantAccessService access;
    private final HtmlPdf pdf;
    private final Template template;

    CertificateOfAnalysis(InspectionService inspections, ProductionService production, DispatchService dispatches,
            RecallHolds recallHolds, MaterialService materials, OrganizationService organizations,
            TenantAccessService access, HtmlPdf pdf) {
        this.inspections = inspections;
        this.production = production;
        this.dispatches = dispatches;
        this.recallHolds = recallHolds;
        this.materials = materials;
        this.organizations = organizations;
        this.access = access;
        this.pdf = pdf;
        template = HtmlPdf.template("report-templates/certificate.html");
    }

    /** @param dispatchId the dispatch it goes with, which names the customer and quantity; null for the batch alone */
    @Transactional(readOnly = true)
    public InspectionPdf.Document render(UUID batchId, UUID dispatchId) {
        ProductionBatchView batch = production.detail(batchId).batch();
        ProductionBatchView made = production.madeAs(batchId);
        // A batch held or rejected since, here or where it was made, is no longer what the certificate would say.
        for (ProductionBatchView each : List.of(batch, made)) {
            if (!"RELEASED".equals(each.status())) {
                throw new BusinessRuleException("Batch %s is %s, so it has no certificate.".formatted(
                        each.batchNumber(), each.status().toLowerCase(java.util.Locale.ROOT).replace('_', ' ')));
            }
        }
        Collection<List<String>> recalls = recallHolds.openRecalls(List.of(batchId)).values();
        if (!recalls.isEmpty()) {
            throw new BusinessRuleException("Batch %s is under recall %s, so it has no certificate.".formatted(
                    batch.batchNumber(), recalls.stream().flatMap(List::stream).collect(Collectors.joining(", "))));
        }
        InspectionDetail inspection = inspections.history(List.of(), List.of(made.id())).stream()
                .filter(found -> "FQC".equals(found.inspectionType()) && "COMPLETED".equals(found.status())
                        && found.returnItemId() == null)
                .reduce((earlier, later) -> later)
                .map(InspectionHistory::id).map(inspections::ofVisibleBatch)
                .filter(found -> "ACCEPT".equals(found.disposition())
                        || "CONDITIONAL_ACCEPTANCE".equals(found.disposition()))
                .orElseThrow(() -> new BusinessRuleException(
                        "Batch %s has no accepted final inspection to certify.".formatted(made.batchNumber())));
        OrganizationResponse organization = organizations.getCurrent();
        ZoneId zone = ZoneId.of(organization.timezone());
        Map<String, Object> model = new HashMap<>();
        model.put("organizationName", organization.name());
        model.put("footerName", HtmlPdf.cssString(organization.name()));
        model.put("generated", DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm z").withZone(zone).format(Instant.now()));
        model.put("batch", batch);
        model.put("madeAs", made.batchNumber());
        model.put("made", made.completedAt() == null ? "" : DayLabels.label(LocalDate.ofInstant(made.completedAt(), zone)));
        model.put("transferred", !made.id().equals(batch.id()));
        model.put("expires", batch.expiryDate() != null);
        model.put("expired", batch.expired());
        model.put("expiry", batch.expiryDate() == null ? "" : DayLabels.label(batch.expiryDate()));
        model.put("quantity", Quantities.label(batch.producedQuantity(), materials.unitCode(batch.uomId())));
        model.put("inspection", inspection);
        model.put("conditional", "CONDITIONAL_ACCEPTANCE".equals(inspection.disposition()));
        model.put("approved", inspection.approvedAt() == null ? ""
                : DayLabels.label(LocalDate.ofInstant(inspection.approvedAt(), zone)));
        model.put("approvedBy", approver(inspection));
        model.put("rows", rows(inspection));
        addDispatch(model, batch, dispatchId);
        return new InspectionPdf.Document("COA-" + batch.batchNumber() + ".pdf", pdf.render(template.execute(model)));
    }

    private void addDispatch(Map<String, Object> model, ProductionBatchView batch, UUID dispatchId) {
        model.put("hasDispatch", dispatchId != null);
        if (dispatchId == null) {
            return;
        }
        DispatchResponse dispatch = dispatches.get(dispatchId);
        List<DispatchLine> lines = dispatch.lines().stream().filter(line -> line.batchId().equals(batch.id())).toList();
        if (lines.isEmpty() || dispatch.reversalReason() != null) {
            throw new BusinessRuleException("%s did not send batch %s.".formatted(
                    dispatch.dispatchNumber(), batch.batchNumber()));
        }
        BigDecimal sent = lines.stream().map(DispatchLine::quantity).reduce(BigDecimal.ZERO, BigDecimal::add);
        model.put("customer", dispatch.customerName());
        model.put("dispatch", dispatch.dispatchNumber());
        model.put("sent", Quantities.label(sent, materials.unitCode(batch.uomId())));
    }

    private String approver(InspectionDetail inspection) {
        return inspection.decisions().stream().filter(decision -> "APPROVED".equals(decision.decision()))
                .reduce((earlier, later) -> later)
                .map(decision -> decision.decidedBy() == null ? "" : access.names().getOrDefault(
                        decision.decidedBy(), "Former member"))
                .orElse("");
    }

    /** One row for each parameter measured, in the specification's order. */
    private List<Map<String, Object>> rows(InspectionDetail inspection) {
        Map<UUID, String> units = materials.listUnits().stream()
                .collect(Collectors.toMap(UnitResponse::id, UnitResponse::code, (a, b) -> a));
        Map<String, List<ResultResponse>> measured = inspection.results().stream()
                .collect(Collectors.groupingBy(ResultResponse::parameterCode));
        // The reviewer passes or fails the inspection as a whole. Where a rule failed something else, that says nothing
        // of a result no rule could judge.
        boolean ruleFailed = inspection.results().stream().anyMatch(result -> "FAIL".equals(result.evaluation()));
        String reviewed = "PASS".equals(inspection.finalResult()) ? "Accepted on review"
                : ruleFailed ? "No pass or fail rule" : "Not accepted on review";
        return inspection.specification().parameters().stream()
                .filter(parameter -> measured.containsKey(parameter.code()))
                .map(parameter -> row(parameter, measured.get(parameter.code()),
                        parameter.uomId() == null ? "" : units.getOrDefault(parameter.uomId(), ""),
                        reviewed))
                .toList();
    }

    private static Map<String, Object> row(ParameterSpec parameter, List<ResultResponse> results, String unit,
            String reviewed) {
        boolean failed = results.stream().anyMatch(result -> "FAIL".equals(result.evaluation()));
        return Map.of("parameter", parameter.name(),
                "requirement", (InspectionPdf.requirement(parameter) + " " + unit).trim(),
                "samples", results.size(),
                "result", (summary(results) + " " + (isNumeric(results) ? unit : "")).trim(),
                "verdict", failed ? "Does not conform"
                        : results.stream().allMatch(result -> "PASS".equals(result.evaluation())) ? "Conforms"
                                : reviewed);
    }

    private static boolean isNumeric(List<ResultResponse> results) {
        return results.stream().allMatch(result -> result.valueNumeric() != null);
    }

    /** "6.8" for one value, "6.8 to 7.0, mean 6.9" for several, and each different answer for anything else. */
    static String summary(List<ResultResponse> results) {
        if (!isNumeric(results)) {
            return results.stream().map(InspectionPdf::value).filter(value -> !value.isBlank()).distinct()
                    .collect(Collectors.joining(", "));
        }
        List<BigDecimal> values = results.stream().map(ResultResponse::valueNumeric).filter(Objects::nonNull).toList();
        BigDecimal low = values.stream().min(BigDecimal::compareTo).orElseThrow();
        BigDecimal high = values.stream().max(BigDecimal::compareTo).orElseThrow();
        if (low.compareTo(high) == 0) {
            return plain(low);
        }
        int scale = values.stream().mapToInt(value -> Math.max(0, value.stripTrailingZeros().scale())).max().orElse(0);
        BigDecimal mean = values.stream().reduce(BigDecimal.ZERO, BigDecimal::add)
                .divide(BigDecimal.valueOf(values.size()), scale + 1, RoundingMode.HALF_UP);
        return "%s to %s, mean %s".formatted(plain(low), plain(high), plain(mean));
    }

    private static String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }
}
