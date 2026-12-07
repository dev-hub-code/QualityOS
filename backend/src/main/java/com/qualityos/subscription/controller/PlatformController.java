package com.qualityos.subscription.controller;

import org.springframework.security.core.Authentication;
import com.qualityos.common.security.Permissions;
import com.qualityos.subscription.dto.SubscriptionDtos.InvoicePreview;
import com.qualityos.subscription.dto.SubscriptionDtos.RefundRequest;
import com.qualityos.subscription.entity.Subscription;
import com.qualityos.subscription.dto.SubscriptionDtos.UnappliedPayment;
import com.qualityos.subscription.dto.SubscriptionDtos.RefundView;
import com.qualityos.subscription.dto.SubscriptionDtos.CreditNoteRequest;
import com.qualityos.subscription.dto.SubscriptionDtos.CreditNoteResponse;
import com.qualityos.subscription.service.BillingRefunds;
import com.qualityos.common.response.ApiResponse;
import com.qualityos.common.security.Permissions.Require;
import com.qualityos.subscription.dto.SubscriptionDtos.CreatePlanRequest;
import com.qualityos.subscription.dto.SubscriptionDtos.CustomInvoiceRequest;
import com.qualityos.subscription.dto.SubscriptionDtos.ExtendRequest;
import com.qualityos.subscription.dto.SubscriptionDtos.AssignFeatureRequest;
import com.qualityos.subscription.dto.SubscriptionDtos.CreateFeatureRequest;
import com.qualityos.subscription.dto.SubscriptionDtos.FeatureActiveRequest;
import com.qualityos.subscription.dto.SubscriptionDtos.FeatureOrganisationList;
import com.qualityos.subscription.dto.SubscriptionDtos.FeatureResponse;
import com.qualityos.subscription.dto.SubscriptionDtos.InvoiceFilter;
import com.qualityos.subscription.dto.SubscriptionDtos.PlatformAnalytics;
import com.qualityos.subscription.dto.SubscriptionDtos.UpdateFeatureRequest;
import com.qualityos.subscription.dto.SubscriptionDtos.UsageHistory;
import com.qualityos.subscription.dto.SubscriptionDtos.UsageList;
import com.qualityos.subscription.dto.SubscriptionDtos.UsageTotals;
import com.qualityos.subscription.dto.SubscriptionDtos.InvoiceList;
import com.qualityos.subscription.dto.SubscriptionDtos.InvoiceResponse;
import com.qualityos.subscription.dto.SubscriptionDtos.OrganisationDetail;
import com.qualityos.subscription.dto.SubscriptionDtos.OrganisationFilter;
import com.qualityos.subscription.dto.SubscriptionDtos.OrganisationList;
import com.qualityos.subscription.dto.SubscriptionDtos.PaymentList;
import com.qualityos.subscription.dto.SubscriptionDtos.PaymentResponse;
import com.qualityos.subscription.dto.SubscriptionDtos.PlanActionRequest;
import com.qualityos.subscription.dto.SubscriptionDtos.PlanActiveRequest;
import com.qualityos.subscription.dto.SubscriptionDtos.PlanImpact;
import com.qualityos.subscription.dto.SubscriptionDtos.PlanResponse;
import com.qualityos.subscription.dto.SubscriptionDtos.PlanVersion;
import com.qualityos.subscription.dto.SubscriptionDtos.PlatformDashboard;
import com.qualityos.subscription.dto.SubscriptionDtos.ReasonRequest;
import com.qualityos.subscription.dto.SubscriptionDtos.RecordPaymentRequest;
import com.qualityos.subscription.dto.SubscriptionDtos.SavePlanRequest;
import com.qualityos.subscription.dto.SubscriptionDtos.SubscriptionResponse;
import com.qualityos.subscription.dto.SubscriptionDtos.TrialSummary;
import com.qualityos.subscription.entity.SubscriptionInvoice;
import com.qualityos.subscription.service.FeatureCatalogue;
import com.qualityos.subscription.service.InvoicePdfRenderer;
import com.qualityos.subscription.service.PlatformUsage;
import com.qualityos.subscription.service.PlanCatalogue;
import com.qualityos.subscription.service.PlatformInsights;
import com.qualityos.subscription.service.Held;
import com.qualityos.subscription.service.GstReturn;
import com.qualityos.subscription.service.OrganisationData;
import com.qualityos.subscription.service.PlatformService;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.RestController;

/** A tenant id in this path is an operator's choice of organisation, open only to platform administrators. */
@RestController
@RequestMapping("/api/v1/platform")
@Tag(name = "Platform administration")
@PreAuthorize(Require.PLATFORM_ADMIN)
@Validated
public class PlatformController {

    private final PlatformService platform;
    private final PlatformInsights insights;
    private final PlanCatalogue catalogue;
    private final InvoicePdfRenderer renderer;
    private final PlatformUsage usage;
    private final FeatureCatalogue features;
    private final OrganisationData organisationData;
    private final GstReturn gstReturn;

    PlatformController(
            PlatformService platform,
            PlatformInsights insights,
            PlanCatalogue catalogue,
            InvoicePdfRenderer renderer,
            PlatformUsage usage,
            FeatureCatalogue features,
            OrganisationData organisationData,
            GstReturn gstReturn) {
        this.organisationData = organisationData;
        this.gstReturn = gstReturn;
        this.platform = platform;
        this.insights = insights;
        this.catalogue = catalogue;
        this.renderer = renderer;
        this.usage = usage;
        this.features = features;
    }

    @GetMapping("/plans")
    @PreAuthorize(Require.PLATFORM_PLAN_VIEW)
    public ApiResponse<List<PlanResponse>> plans() {
        return ApiResponse.ok(platform.plans());
    }

    @PreAuthorize(Require.PLATFORM_BILLING_MANAGE)
    @PutMapping("/plans/{id}")
    public ResponseEntity<ApiResponse<Object>> savePlan(@PathVariable UUID id,
            @Valid @RequestBody SavePlanRequest request) {
        return answer(platform.savePlan(id, request), HttpStatus.OK);
    }

    @PreAuthorize(Require.PLATFORM_BILLING_MANAGE)
    @PostMapping("/plans")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<PlanResponse> createPlan(@Valid @RequestBody CreatePlanRequest request) {
        return ApiResponse.ok(catalogue.create(request));
    }

    @PreAuthorize(Require.PLATFORM_BILLING_MANAGE)
    @PostMapping("/plans/{id}/duplicate")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<PlanResponse> duplicatePlan(@PathVariable UUID id, @Valid @RequestBody CreatePlanRequest request) {
        return ApiResponse.ok(catalogue.duplicate(id, request));
    }

    @PreAuthorize(Require.PLATFORM_BILLING_MANAGE)
    @PostMapping("/plans/{id}/active")
    public ApiResponse<PlanResponse> setPlanActive(@PathVariable UUID id, @Valid @RequestBody PlanActiveRequest request) {
        return ApiResponse.ok(catalogue.setActive(id, request));
    }

    @PreAuthorize(Require.PLATFORM_BILLING_MANAGE)
    @PostMapping("/plans/{id}/archive")
    public ApiResponse<PlanResponse> archivePlan(@PathVariable UUID id, @Valid @RequestBody PlanActionRequest request) {
        return ApiResponse.ok(catalogue.archive(id, request));
    }

    @GetMapping("/plans/{id}/impact")
    @PreAuthorize(Require.PLATFORM_PLAN_VIEW)
    public ApiResponse<PlanImpact> planImpact(@PathVariable UUID id) {
        return ApiResponse.ok(catalogue.impact(id));
    }

    @GetMapping("/plans/{id}/versions")
    @PreAuthorize(Require.PLATFORM_PLAN_VIEW)
    public ApiResponse<List<PlanVersion>> planVersions(@PathVariable UUID id) {
        return ApiResponse.ok(catalogue.versions(id));
    }

    @GetMapping("/dashboard")
    @PreAuthorize(Require.PLATFORM_ANALYTICS_VIEW)
    public ApiResponse<PlatformDashboard> dashboard(
            @RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to) {
        return ApiResponse.ok(insights.dashboard(from, to));
    }

    @GetMapping("/analytics")
    @PreAuthorize(Require.PLATFORM_ANALYTICS_VIEW)
    public ApiResponse<PlatformAnalytics> analytics(
            @RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to) {
        return ApiResponse.ok(insights.analytics(from, to));
    }

    @GetMapping(value = "/analytics/export", produces = "text/csv")
    @PreAuthorize(Require.PLATFORM_ANALYTICS_EXPORT)
    public ResponseEntity<String> exportAnalytics(
            @RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to) {
        PlatformAnalytics figures = insights.exportAnalytics(from, to);
        Map<String, Object> rows = new LinkedHashMap<>();
        rows.put("From", figures.from());
        rows.put("To", figures.to());
        rows.put("MRR (INR)", figures.mrr());
        rows.put("ARR (INR)", figures.arr());
        rows.put("Opening MRR (INR)", figures.openingMrr());
        rows.put("New customers", figures.newCustomers());
        rows.put("Registered", figures.registered());
        rows.put("Trial conversion %", percent(figures.trialConversion()));
        rows.put("Lost customers", figures.lostCustomers());
        rows.put("Customer churn %", percent(figures.customerChurn()));
        rows.put("Revenue lost (INR)", figures.revenueLost());
        rows.put("Revenue churn %", percent(figures.revenueChurn()));
        rows.put("Average revenue per organisation (INR)", figures.averageRevenue());
        rows.put("Outstanding (INR)", figures.outstanding());
        rows.put("Gross collected, with GST (INR)", figures.collected());
        rows.put("Refunded, with GST (INR)", figures.refunded());
        rows.put("Net collected, with GST (INR)", figures.netCollected());
        rows.put("Collection rate %", percent(figures.collectionRate()));
        figures.revenueByPlan().forEach(plan -> rows.put("MRR: " + plan.name(), plan.mrr()));
        StringBuilder csv = new StringBuilder("Metric,Value\n");
        rows.forEach((metric, value) -> csv.append(cell(metric)).append(',')
                .append(cell(value)).append('\n'));
        return csvFile("analytics.csv", csv);
    }

    /** No organisation's own figures. */
    @GetMapping("/usage/totals")
    @PreAuthorize(Require.PLATFORM_ANALYTICS_VIEW)
    public ApiResponse<UsageTotals> usageTotals() {
        return ApiResponse.ok(usage.totals());
    }

    @GetMapping("/usage")
    @PreAuthorize(Require.PLATFORM_USAGE_VIEW)
    public ApiResponse<UsageList> usage(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String alert,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(usage.page(q, alert, page, size));
    }

    @GetMapping(value = "/usage/export", produces = "text/csv")
    @PreAuthorize(Require.PLATFORM_USAGE_VIEW)
    public ResponseEntity<String> exportUsage(
            @RequestParam(required = false) String q, @RequestParam(required = false) String alert) {
        StringBuilder csv = new StringBuilder("Organisation,Plan,Users,User limit,Facilities,Facility limit,"
                + "Storage bytes,Storage limit MB,Inspections this month,Inspection limit,Attachments,Attachment limit,"
                + "Level,Suggested plan\n");
        usage.export(q, alert).forEach(row -> csv.append(Stream.of(row.name(), row.planName(), text(row.users()),
                        text(row.maxUsers()), text(row.facilities()), text(row.maxFacilities()), text(row.storageBytes()),
                        text(row.maxStorageMb()), text(row.inspections()), text(row.maxMonthlyInspections()),
                        text(row.attachments()), text(row.maxAttachments()), row.level(), row.upgradeTo())
                .map(PlatformController::cell)
                .collect(Collectors.joining(","))).append('\n'));
        return csvFile("usage.csv", csv);
    }

    private static String text(Object value) {
        return value == null ? "" : value.toString();
    }

    private static ResponseEntity<String> csvFile(String name, StringBuilder csv) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + "\"")
                .contentType(MediaType.parseMediaType("text/csv"))
                .body(csv.toString());
    }

    @GetMapping("/organisations/{tenantId}/usage/history")
    @PreAuthorize(Require.PLATFORM_USAGE_VIEW)
    public ApiResponse<List<UsageHistory>> usageHistory(
            @PathVariable UUID tenantId, @RequestParam(defaultValue = "30") @Min(1) @Max(366) int days) {
        return ApiResponse.ok(usage.history(tenantId, days));
    }

    @GetMapping("/features")
    @PreAuthorize(Require.PLATFORM_PLAN_VIEW)
    public ApiResponse<List<FeatureResponse>> features() {
        return ApiResponse.ok(features.list());
    }

    @PreAuthorize(Require.PLATFORM_BILLING_MANAGE)
    @PostMapping("/features")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<FeatureResponse> createFeature(@Valid @RequestBody CreateFeatureRequest request) {
        return ApiResponse.ok(features.create(request));
    }

    @PreAuthorize(Require.PLATFORM_BILLING_MANAGE)
    @PutMapping("/features/{code}")
    public ApiResponse<FeatureResponse> updateFeature(
            @PathVariable String code, @Valid @RequestBody UpdateFeatureRequest request) {
        return ApiResponse.ok(features.update(code, request));
    }

    @PreAuthorize(Require.PLATFORM_BILLING_MANAGE)
    @PostMapping("/features/{code}/active")
    public ApiResponse<FeatureResponse> setFeatureActive(
            @PathVariable String code, @Valid @RequestBody FeatureActiveRequest request) {
        return ApiResponse.ok(features.setActive(code, request));
    }

    @PreAuthorize(Require.PLATFORM_BILLING_MANAGE)
    @PostMapping("/features/{code}/plans")
    public ApiResponse<PlanResponse> assignFeature(
            @PathVariable String code, @Valid @RequestBody AssignFeatureRequest request) {
        return ApiResponse.ok(features.assign(code, request));
    }

    @GetMapping("/features/{code}/organisations")
    @PreAuthorize(Require.PLATFORM_PLAN_VIEW)
    public ApiResponse<FeatureOrganisationList> featureOrganisations(
            @PathVariable String code,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(features.organisations(code, page, size));
    }

    @GetMapping("/organisations")
    @PreAuthorize(Require.PLATFORM_CUSTOMER_VIEW)
    public ApiResponse<OrganisationList> organisations(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String plan,
            @RequestParam(required = false) String state,
            @RequestParam(defaultValue = "false") boolean unpaid,
            @RequestParam(required = false) LocalDate registeredFrom,
            @RequestParam(required = false) LocalDate registeredTo,
            @RequestParam(required = false) String sort,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(insights.organisations(
                new OrganisationFilter(q, plan, state, unpaid, registeredFrom, registeredTo, sort), page, size));
    }

    @GetMapping(value = "/organisations/export", produces = "text/csv")
    @PreAuthorize(Require.PLATFORM_CUSTOMER_VIEW)
    public ResponseEntity<String> exportOrganisations(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String plan,
            @RequestParam(required = false) String state,
            @RequestParam(defaultValue = "false") boolean unpaid,
            @RequestParam(required = false) LocalDate registeredFrom,
            @RequestParam(required = false) LocalDate registeredTo,
            @RequestParam(required = false) String sort,
            Authentication operator) {
        boolean billing = operator.getAuthorities().stream()
                .anyMatch(held -> Permissions.PLATFORM_BILLING_VIEW.equals(held.getAuthority()));
        StringBuilder csv = new StringBuilder("Organisation,Email,GSTIN,Plan,State,Ends,Registered")
                .append(billing ? ",Open invoices\n" : "\n");
        insights.export(new OrganisationFilter(q, plan, state, unpaid, registeredFrom, registeredTo, sort))
                .forEach(row -> csv.append(Stream.of(row.name(), row.contactEmail(), row.gstin(), row.planName(),
                                row.state(), row.endsAt().toString(), row.registeredAt().toString(),
                                String.valueOf(row.openInvoices()))
                        .limit(billing ? 8 : 7)
                        .map(PlatformController::cell)
                        .collect(Collectors.joining(","))).append('\n'));
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"organisations.csv\"")
                .contentType(MediaType.parseMediaType("text/csv"))
                .body(csv.toString());
    }

    private static String percent(BigDecimal value) {
        return value == null ? "" : value.setScale(1, RoundingMode.HALF_UP).toPlainString();
    }

    /**
     * Quoted, and a leading formula character is neutralised, because names come from customers. A decimal is an amount:
     * always to the paisa, and never neutralised, since a negative one must stay a number.
     */
    private static String cell(Object value) {
        if (value instanceof BigDecimal amount) {
            return '"' + amount.setScale(2, RoundingMode.HALF_UP).toPlainString() + '"';
        }
        String text = text(value);
        String safe = text.matches("^[=+\\-@\\t\\r].*") ? "'" + text : text;
        return '"' + safe.replace("\"", "\"\"") + '"';
    }

    @GetMapping("/organisations/{tenantId}")
    @PreAuthorize(Require.PLATFORM_CUSTOMER_VIEW)
    public ApiResponse<OrganisationDetail> organisation(@PathVariable UUID tenantId) {
        return ApiResponse.ok(insights.organisation(tenantId));
    }

    @PreAuthorize(Require.PLATFORM_INVOICE_MANAGE)
    @PostMapping("/organisations/{tenantId}/invoices")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<InvoiceResponse> raiseInvoice(
            @PathVariable UUID tenantId, @Valid @RequestBody CustomInvoiceRequest request) {
        return ApiResponse.ok(platform.raiseInvoice(tenantId, request));
    }

    @PreAuthorize(Require.PLATFORM_INVOICE_MANAGE)
    @PostMapping("/organisations/{tenantId}/invoices/{invoiceId}/payments")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<PaymentResponse> recordPayment(
            @PathVariable UUID tenantId, @PathVariable UUID invoiceId, @Valid @RequestBody RecordPaymentRequest request) {
        return ApiResponse.ok(platform.recordPayment(tenantId, invoiceId, request));
    }

    @PreAuthorize(Require.PLATFORM_BILLING_MANAGE)
    @PostMapping("/organisations/{tenantId}/invoices/{invoiceId}/credit-notes")
    public ResponseEntity<ApiResponse<Object>> issueCreditNote(
            @PathVariable UUID tenantId, @PathVariable UUID invoiceId, @Valid @RequestBody CreditNoteRequest request) {
        return answer(platform.issueCreditNote(tenantId, invoiceId, request), HttpStatus.CREATED);
    }

    @GetMapping("/organisations/{tenantId}/credit-notes")
    @PreAuthorize(Require.PLATFORM_BILLING_VIEW)
    public ApiResponse<List<CreditNoteResponse>> creditNotes(@PathVariable UUID tenantId) {
        return ApiResponse.ok(platform.creditNotes(tenantId));
    }

    @GetMapping("/organisations/{tenantId}/credit-notes/{id}/pdf")
    @PreAuthorize(Require.PLATFORM_BILLING_VIEW)
    public ResponseEntity<byte[]> creditNotePdf(@PathVariable UUID tenantId, @PathVariable UUID id) {
        BillingRefunds.Pdf pdf = platform.creditNotePdf(tenantId, id);
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + pdf.fileName() + "\"")
                .body(pdf.content());
    }

    @PreAuthorize(Require.PLATFORM_BILLING_MANAGE)
    @PostMapping("/organisations/{tenantId}/refunds/{refundId}/refresh")
    public ApiResponse<RefundView> refreshRefund(@PathVariable UUID tenantId, @PathVariable UUID refundId) {
        return ApiResponse.ok(platform.refreshRefund(tenantId, refundId));
    }

    @PreAuthorize(Require.PLATFORM_BILLING_MANAGE)
    @PostMapping("/organisations/{tenantId}/refunds/{refundId}/retry")
    public ApiResponse<RefundView> retryRefund(
            @PathVariable UUID tenantId, @PathVariable UUID refundId, @Valid @RequestBody RefundRequest request) {
        return ApiResponse.ok(platform.retryRefund(tenantId, refundId, request));
    }

    @GetMapping("/organisations/{tenantId}/invoices/{invoiceId}/creditable")
    @PreAuthorize(Require.PLATFORM_BILLING_VIEW)
    public ApiResponse<BigDecimal> creditable(@PathVariable UUID tenantId, @PathVariable UUID invoiceId) {
        return ApiResponse.ok(platform.creditable(tenantId, invoiceId));
    }

    /** What raising an invoice would bill, with any credit for unused time. Changes nothing. */
    @PreAuthorize(Require.PLATFORM_INVOICE_MANAGE)
    @GetMapping("/organisations/{tenantId}/invoice-preview")
    public ApiResponse<InvoicePreview> previewInvoice(@PathVariable UUID tenantId, @RequestParam UUID planId,
            @RequestParam Subscription.Cycle cycle,
            @RequestParam(required = false) @jakarta.validation.constraints.PositiveOrZero BigDecimal amount) {
        return ApiResponse.ok(platform.previewInvoice(tenantId, planId, cycle, amount));
    }

    @GetMapping("/unapplied-payments")
    @PreAuthorize(Require.PLATFORM_BILLING_VIEW)
    public ApiResponse<List<UnappliedPayment>> unappliedPayments() {
        return ApiResponse.ok(platform.unappliedPayments());
    }

    @PreAuthorize(Require.PLATFORM_BILLING_MANAGE)
    @PostMapping("/organisations/{tenantId}/gateway-orders/{orderId}/refund")
    public ResponseEntity<ApiResponse<Object>> refundUnapplied(
            @PathVariable UUID tenantId, @PathVariable UUID orderId, @Valid @RequestBody RefundRequest request) {
        return answer(platform.refundUnapplied(tenantId, orderId, request), HttpStatus.OK);
    }

    @PreAuthorize(Require.PLATFORM_EXTEND)
    @PostMapping("/organisations/{tenantId}/extend")
    public ApiResponse<SubscriptionResponse> extend(@PathVariable UUID tenantId, @Valid @RequestBody ExtendRequest request,
            Authentication operator) {
        // Sales may lengthen a trial and nothing else.
        boolean trialOnly = operator.getAuthorities().stream().noneMatch(held ->
                Permissions.PLATFORM_BILLING_MANAGE.equals(held.getAuthority())
                        || Permissions.PLATFORM_CUSTOMER_MANAGE.equals(held.getAuthority()));
        return ApiResponse.ok(platform.extend(tenantId, request.days(), request.reason(), trialOnly));
    }

    @PreAuthorize(Require.PLATFORM_ACCOUNT_MANAGE)
    @PostMapping("/organisations/{tenantId}/trial/end")
    public ApiResponse<SubscriptionResponse> endTrial(@PathVariable UUID tenantId, @Valid @RequestBody ReasonRequest request) {
        return ApiResponse.ok(platform.endTrial(tenantId, request.reason()));
    }

    @PreAuthorize(Require.PLATFORM_BILLING_MANAGE)
    @PostMapping("/organisations/{tenantId}/cancel")
    public ApiResponse<SubscriptionResponse> cancel(@PathVariable UUID tenantId, @Valid @RequestBody ReasonRequest request) {
        return ApiResponse.ok(platform.cancel(tenantId, request.reason()));
    }

    @PreAuthorize(Require.PLATFORM_BILLING_MANAGE)
    @PostMapping("/organisations/{tenantId}/resume")
    public ApiResponse<SubscriptionResponse> resume(@PathVariable UUID tenantId, @Valid @RequestBody ReasonRequest request) {
        return ApiResponse.ok(platform.resume(tenantId, request.reason()));
    }

    @PreAuthorize(Require.PLATFORM_CUSTOMER_MANAGE)
    @PostMapping("/organisations/{tenantId}/suspend")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void suspend(@PathVariable UUID tenantId, @Valid @RequestBody ReasonRequest request) {
        platform.suspend(tenantId, request.reason());
    }

    @PreAuthorize(Require.PLATFORM_CUSTOMER_MANAGE)
    @PostMapping("/organisations/{tenantId}/reactivate")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reactivate(@PathVariable UUID tenantId, @Valid @RequestBody ReasonRequest request) {
        platform.reactivate(tenantId, request.reason());
    }

    /** Waits for a second Super Admin: 202 with the approval. */
    @PreAuthorize(Require.PLATFORM_CUSTOMER_MANAGE)
    @PostMapping("/organisations/{tenantId}/close")
    public ResponseEntity<ApiResponse<Object>> close(@PathVariable UUID tenantId,
            @Valid @RequestBody ReasonRequest request) {
        return answer(platform.closeOrganisation(tenantId, request.reason()), HttpStatus.OK);
    }

    @PreAuthorize(Require.PLATFORM_CUSTOMER_MANAGE)
    @PostMapping("/organisations/{tenantId}/reopen")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reopen(@PathVariable UUID tenantId, @Valid @RequestBody ReasonRequest request) {
        platform.reopenOrganisation(tenantId, request.reason());
    }

    /** Everything the organisation holds, as a ZIP, for a Super Admin, with a reason and the password again. */
    @PreAuthorize(Require.PLATFORM_CUSTOMER_MANAGE)
    @PostMapping("/organisations/{tenantId}/export")
    public void exportOrganisation(@PathVariable UUID tenantId, @Valid @RequestBody ReasonRequest request,
            HttpServletRequest http, HttpServletResponse response) throws java.io.IOException {
        response.setContentType("application/zip");
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"organisation-" + tenantId + ".zip\"");
        organisationData.exportForOperator(tenantId, request.reason(), http.getRemoteAddr(), response.getOutputStream());
    }

    @GetMapping("/organisations/{tenantId}/invoices/{invoiceId}")
    @PreAuthorize(Require.PLATFORM_BILLING_VIEW)
    public ApiResponse<InvoiceResponse> invoice(@PathVariable UUID tenantId, @PathVariable UUID invoiceId) {
        return ApiResponse.ok(insights.invoiceDetail(tenantId, invoiceId));
    }

    @GetMapping("/organisations/{tenantId}/invoices/{invoiceId}/pdf")
    @PreAuthorize(Require.PLATFORM_BILLING_VIEW)
    public ResponseEntity<byte[]> invoicePdf(@PathVariable UUID tenantId, @PathVariable UUID invoiceId) {
        SubscriptionInvoice invoice = insights.invoice(tenantId, invoiceId);
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"" + invoice.getInvoiceNumber() + ".pdf\"")
                .body(renderer.render(invoice));
    }

    @GetMapping("/invoices")
    @PreAuthorize(Require.PLATFORM_BILLING_VIEW)
    public ApiResponse<InvoiceList> invoices(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "false") boolean overdue,
            @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to,
            @RequestParam(required = false) BigDecimal min,
            @RequestParam(required = false) BigDecimal max,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(insights.invoices(new InvoiceFilter(q, status, overdue, from, to, min, max), page, size));
    }

    @GetMapping(value = "/invoices/export", produces = "text/csv")
    @PreAuthorize(Require.PLATFORM_BILLING_VIEW)
    public ResponseEntity<String> exportInvoices(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "false") boolean overdue,
            @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to,
            @RequestParam(required = false) BigDecimal min,
            @RequestParam(required = false) BigDecimal max) {
        StringBuilder csv = new StringBuilder(
                "Invoice,Organisation,Plan,Subtotal,GST,Total,Paid,Outstanding,Status,Issued,Due\n");
        insights.exportInvoices(new InvoiceFilter(q, status, overdue, from, to, min, max))
                .forEach(row -> csv.append(Stream.<Object>of(row.invoiceNumber(), row.organisation(), row.planName(),
                                row.amount(), row.taxAmount(), row.total(), row.paid(), row.outstanding(), row.status(),
                                row.issuedOn(), row.dueOn())
                        .map(PlatformController::cell)
                        .collect(Collectors.joining(","))).append('\n'));
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"invoices.csv\"")
                .contentType(MediaType.parseMediaType("text/csv"))
                .body(csv.toString());
    }

    /** A month's invoices and credit notes in the GSTR-1 offline tool's CSV layout, with a register and what to review. */
    @GetMapping("/invoices/gst-return")
    @PreAuthorize(Require.PLATFORM_BILLING_VIEW)
    public void gstReturn(@RequestParam java.time.YearMonth month, HttpServletResponse response)
            throws java.io.IOException {
        // Read first, so that a refusal is answered as one rather than as a broken file.
        GstReturn.Month data = gstReturn.read(month);
        response.setContentType("application/zip");
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"gstr1-" + month + ".zip\"");
        gstReturn.write(month, data, response.getOutputStream());
    }

    @GetMapping("/payments")
    @PreAuthorize(Require.PLATFORM_BILLING_VIEW)
    public ApiResponse<PaymentList> payments(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(insights.payments(q, status, from, to, page, size));
    }

    @GetMapping("/trials/summary")
    @PreAuthorize(Require.PLATFORM_CUSTOMER_VIEW)
    public ApiResponse<TrialSummary> trialSummary() {
        return ApiResponse.ok(insights.trialSummary());
    }

    /** Done: as before. Waiting for a second person: 202, with the approval request to look at. */
    private static ResponseEntity<ApiResponse<Object>> answer(Held<?> held, HttpStatus done) {
        return held.isWaiting()
                ? ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.ok(held.waiting()))
                : ResponseEntity.status(done).body(ApiResponse.ok(held.done()));
    }
}
