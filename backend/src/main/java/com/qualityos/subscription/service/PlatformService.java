package com.qualityos.subscription.service;

import com.qualityos.subscription.dto.SubscriptionDtos.InvoicePreview;
import com.qualityos.subscription.dto.SubscriptionDtos.RefundRequest;
import com.qualityos.subscription.entity.Subscription;
import java.math.BigDecimal;
import com.qualityos.subscription.dto.SubscriptionDtos.UnappliedPayment;
import com.qualityos.subscription.dto.SubscriptionDtos.RefundView;
import com.qualityos.subscription.dto.SubscriptionDtos.CreditNoteRequest;
import com.qualityos.subscription.dto.SubscriptionDtos.CreditNoteResponse;
import com.qualityos.common.audit.AuditService;
import com.qualityos.common.config.CorrelationIdFilter;
import com.qualityos.common.exception.BusinessRuleException;
import com.qualityos.common.exception.ErrorCode;
import com.qualityos.common.exception.QualityOsException;
import com.qualityos.subscription.dto.SubscriptionDtos.ReasonRequest;
import com.qualityos.common.exception.ConflictException;
import com.qualityos.common.exception.ResourceNotFoundException;
import com.qualityos.common.tenant.TenantContext;
import com.qualityos.organization.service.OrganizationService;
import com.qualityos.subscription.dto.SubscriptionDtos.CustomInvoiceRequest;
import com.qualityos.subscription.dto.SubscriptionDtos.InvoiceResponse;
import com.qualityos.subscription.dto.SubscriptionDtos.PaymentResponse;
import com.qualityos.subscription.dto.SubscriptionDtos.PlanResponse;
import com.qualityos.subscription.dto.SubscriptionDtos.RecordPaymentRequest;
import com.qualityos.subscription.dto.SubscriptionDtos.SavePlanRequest;
import com.qualityos.subscription.dto.SubscriptionDtos.SubscriptionResponse;
import com.qualityos.subscription.entity.FeatureDefinition;
import com.qualityos.subscription.entity.SubscriptionPlan;
import com.qualityos.subscription.repository.FeatureDefinitionRepository;
import com.qualityos.subscription.repository.SubscriptionPlanRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The platform console. It never turns row-level security off: each organisation is read and changed under that
 * organisation's own tenant context, so its audit trail shows what the platform did. Must run with no open transaction.
 */
@Service
public class PlatformService {

    static final String PROVIDER_MANUAL = "MANUAL";

    private final SubscriptionPlanRepository plans;
    private final PlanCatalogue catalogue;
    private final SubscriptionService subscriptions;
    private final AuditService audit;
    private final OrganizationService organizations;
    private final JdbcTemplate jdbc;
    private final FeatureDefinitionRepository featureDefinitions;
    private final PlatformStepUp stepUp;
    private final TransactionTemplate tx;
    private final BillingRefunds refunds;
    private final JsonMapper json;

    PlatformService(
            SubscriptionPlanRepository plans,
            PlanCatalogue catalogue,
            SubscriptionService subscriptions,
            AuditService audit,
            OrganizationService organizations,
            JdbcTemplate jdbc,
            FeatureDefinitionRepository featureDefinitions,
            PlatformStepUp stepUp,
            PlatformTransactionManager transactionManager,
            BillingRefunds refunds,
            JsonMapper json) {
        this.refunds = refunds;
        this.json = json;
        this.plans = plans;
        this.catalogue = catalogue;
        this.subscriptions = subscriptions;
        this.audit = audit;
        this.organizations = organizations;
        this.jdbc = jdbc;
        this.featureDefinitions = featureDefinitions;
        this.stepUp = stepUp;
        this.tx = new TransactionTemplate(transactionManager);
    }

    public List<PlanResponse> plans() {
        return tx.execute(status -> plans.findAllByOrderByDisplayOrder().stream()
                .map(SubscriptionService::toResponse)
                .toList());
    }

    /**
     * Existing invoices keep the figures they were issued with. A plan organisations are on changes only once another
     * Billing Admin approves.
     */
    public Held<PlanResponse> savePlan(UUID id, SavePlanRequest request) {
        stepUp.require();
        long on = catalogue.impact(id).subscribers();
        if (on > 0) {
            SubscriptionPlan plan = tx.execute(status -> {
                SubscriptionPlan found = plans.findById(id)
                        .orElseThrow(() -> new ResourceNotFoundException("Plan", id.toString()));
                catalogue.requireCurrent(found, request.version());
                catalogue.requireReasonWhenInUse(found, request.reason());
                return found;
            });
            return hold("PLAN_SAVE", null, id, null, request, "Change the plan " + plan.getName() + ", which "
                    + on + (on == 1 ? " organisation is" : " organisations are") + " on", request.reason());
        }
        return Held.now(savePlanNow(id, request));
    }

    /** When nobody is on the plan. */
    PlanResponse savePlanNow(UUID id, SavePlanRequest request) {
        return savePlanNow(id, request, null);
    }

    /** As approved: once, however often the approved action is run. */
    PlanResponse savePlanNow(UUID id, SavePlanRequest request, UUID held) {
        return tx.execute(status -> {
            SubscriptionPlan plan = plans.findById(id)
                    .orElseThrow(() -> new ResourceNotFoundException("Plan", id.toString()));
            if (begun(held) != null) {
                return SubscriptionService.toResponse(plan);
            }
            catalogue.requireCurrent(plan, request.version());
            catalogue.requireReasonWhenInUse(plan, request.reason());
            Set<String> offered = featureDefinitions.findAllByOrderByName().stream()
                    .filter(FeatureDefinition::isActive)
                    .map(FeatureDefinition::getCode)
                    .collect(Collectors.toSet());
            if (!request.features().stream().allMatch(code -> offered.contains(code) || plan.getFeatures().contains(code))) {
                throw new BusinessRuleException("A plan can only include active features.");
            }
            Map<String, Object> before = figures(plan);
            plan.setName(request.name().trim());
            plan.setDescription(request.description().trim());
            plan.setMonthlyPrice(request.monthlyPrice());
            plan.setAnnualPrice(request.annualPrice());
            plan.setTaxPercent(request.taxPercent());
            plan.setMaxUsers(request.maxUsers());
            plan.setMaxFacilities(request.maxFacilities());
            plan.setMaxStorageMb(request.maxStorageMb());
            plan.setMaxMonthlyInspections(request.maxMonthlyInspections());
            plan.setMaxAttachments(request.maxAttachments());
            plan.setFeatures(new ArrayList<>(request.features()));
            Map<String, Object> values = new HashMap<>(plan.getFeatureValues());
            values.keySet().retainAll(request.features());
            plan.setFeatureValues(values);
            plan.setGraceDays(request.graceDays());
            plan.setActive(request.active());
            if (request.publicVisible() != null) {
                plan.setPublicVisible(request.publicVisible());
            }
            if (request.displayOrder() != null) {
                plan.setDisplayOrder(request.displayOrder());
            }
            plans.saveAndFlush(plan);
            catalogue.remember(plan, request.reason());
            audit.record("PLAN_UPDATED", "SubscriptionPlan", plan.getId(), before, figures(plan, request.reason()));
            made(held, plan.getId());
            return SubscriptionService.toResponse(plan);
        });
    }

    private static Map<String, Object> figures(SubscriptionPlan plan, String reason) {
        Map<String, Object> figures = new HashMap<>(figures(plan));
        figures.put("reason", reason == null ? "" : reason);
        return figures;
    }

    private static Map<String, Object> figures(SubscriptionPlan plan) {
        return Map.of(
                "monthlyPrice", String.valueOf(plan.getMonthlyPrice()),
                "annualPrice", String.valueOf(plan.getAnnualPrice()),
                "taxPercent", plan.getTaxPercent().toPlainString(),
                "maxUsers", String.valueOf(plan.getMaxUsers()),
                "maxFacilities", String.valueOf(plan.getMaxFacilities()),
                "maxStorageMb", String.valueOf(plan.getMaxStorageMb()),
                "maxMonthlyInspections", String.valueOf(plan.getMaxMonthlyInspections()),
                "maxAttachments", String.valueOf(plan.getMaxAttachments()),
                "features", String.join(",", plan.getFeatures()),
                "active", plan.isActive());
    }

    public InvoiceResponse raiseInvoice(UUID tenant, CustomInvoiceRequest request) {
        stepUp.require();
        return inside(tenant, "RAISE_INVOICE", request.reason(), () -> subscriptions.raiseCustom(request));
    }

    /** A bank reference pays one invoice. A repeat on this one changes nothing, and elsewhere it is refused. */
    public PaymentResponse recordPayment(UUID tenant, UUID invoice, RecordPaymentRequest request) {
        stepUp.require();
        Boolean elsewhere = tx.execute(status -> jdbc.queryForObject(
                "SELECT platform_reference_used_elsewhere(?, ?)", Boolean.class, request.reference(), invoice));
        if (Boolean.TRUE.equals(elsewhere)) {
            throw new ConflictException("This reference is already used on another invoice.");
        }
        return inside(tenant, () -> subscriptions.settle(invoice, PROVIDER_MANUAL, request));
    }

    /** Above the refund limit, waits for another Billing Admin's approval. */
    public Held<CreditNoteResponse> issueCreditNote(UUID tenant, UUID invoice, CreditNoteRequest request) {
        stepUp.require();
        if (request.amount().compareTo(refundLimit()) > 0) {
            return hold("CREDIT_NOTE", tenant, invoice, request.amount(), request,
                    "Credit note of " + request.amount().toPlainString() + " on invoice " + invoiceNumber(tenant, invoice)
                            + " for " + organisationName(tenant), request.reason());
        }
        return Held.now(issueCreditNoteNow(tenant, invoice, request));
    }

    /** Within the limit. */
    CreditNoteResponse issueCreditNoteNow(UUID tenant, UUID invoice, CreditNoteRequest request) {
        return issueCreditNoteNow(tenant, invoice, request, null);
    }

    /**
     * As approved: the credit note is made once, however often the approved action is run. Run again after it was
     * made, its refund is followed up with Razorpay under its own reference rather than sent again.
     */
    CreditNoteResponse issueCreditNoteNow(UUID tenant, UUID invoice, CreditNoteRequest request, UUID held) {
        UUID[] earlier = new UUID[1];
        CreditNoteResponse note = inside(tenant, () -> {
            String made = begun(held);
            if (made != null) {
                earlier[0] = UUID.fromString(made);
                return null;
            }
            CreditNoteResponse issued = refunds.issue(invoice, request);
            audit.record("PLATFORM_ACTION", "Organisation", tenant, null,
                    Map.of("action", "CREDIT_NOTE", "reason", request.reason()));
            made(held, issued.id());
            return issued;
        });
        if (note == null) {
            note = creditNote(tenant, earlier[0]);
            if (note.refund() != null && "PENDING".equals(note.refund().status())) {
                UUID refund = note.refund().id();
                outside(tenant, () -> refunds.reconcile(refund));
                return creditNote(tenant, note.id());
            }
            return note;
        }
        // Committed first, so the credit note and its refund exist whatever Razorpay answers, or if it never does.
        if (note.refund() != null && "PENDING".equals(note.refund().status())) {
            UUID refund = note.refund().id();
            outside(tenant, () -> refunds.send(refund));
            return creditNote(tenant, note.id());
        }
        return note;
    }

    private CreditNoteResponse creditNote(UUID tenant, UUID id) {
        return inside(tenant, refunds::list).stream().filter(found -> found.id().equals(id)).findFirst().orElseThrow();
    }

    public List<CreditNoteResponse> creditNotes(UUID tenant) {
        return inside(tenant, refunds::list);
    }

    public BillingRefunds.Pdf creditNotePdf(UUID tenant, UUID id) {
        return inside(tenant, () -> refunds.pdf(id));
    }

    public RefundView refreshRefund(UUID tenant, UUID refund) {
        return outside(tenant, () -> refunds.reconcile(refund));
    }

    /** Payments the gateway took that no invoice could take, across organisations. */
    public List<UnappliedPayment> unappliedPayments() {
        return tx.execute(status -> jdbc.query("SELECT * FROM platform_unapplied_payments()", (row, n) ->
                new UnappliedPayment(row.getObject("tenant_id", UUID.class), row.getString("organisation"),
                        row.getObject("order_id", UUID.class), row.getString("gateway_order_id"),
                        row.getString("invoice_number"), row.getBigDecimal("amount"), row.getString("currency"),
                        row.getTimestamp("since").toInstant(), row.getString("status"),
                        row.getString("reason"), row.getString("paid_by_hand"),
                        row.getString("refund_status"), row.getString("refund_failure"))));
    }

    /** Above the refund limit, waits for another Billing Admin's approval. */
    public Held<RefundView> refundUnapplied(UUID tenant, UUID order, RefundRequest request) {
        stepUp.require();
        UnappliedPayment payment = unappliedPayments().stream()
                .filter(found -> found.orderId().equals(order) && found.tenantId().equals(tenant)).findFirst()
                .orElse(null);
        if (payment != null && payment.amount() != null && payment.amount().compareTo(refundLimit()) > 0) {
            return hold("REFUND_PAYMENT", tenant, order, payment.amount(), request, "Refund "
                    + payment.amount().toPlainString() + " " + payment.currency() + " paid on order "
                    + payment.gatewayOrderId() + " by " + payment.organisation(), request.reason());
        }
        return Held.now(refundUnappliedNow(tenant, order, request));
    }

    /** Within the limit. */
    RefundView refundUnappliedNow(UUID tenant, UUID order, RefundRequest request) {
        return refundUnappliedNow(tenant, order, request, null);
    }

    /**
     * As approved: the refund is made once, however often the approved action is run. Run again after it was made, it
     * is followed up with Razorpay under its own reference rather than sent again.
     */
    RefundView refundUnappliedNow(UUID tenant, UUID order, RefundRequest request, UUID held) {
        outside(tenant, () -> {
            refunds.learnReceived(order);
            return null;
        });
        UUID[] earlier = new UUID[1];
        RefundView refund = inside(tenant, () -> {
            String made = begun(held);
            if (made != null) {
                earlier[0] = UUID.fromString(made);
                return null;
            }
            RefundView reserved = refunds.reserveUnapplied(order, request);
            audit.record("PLATFORM_ACTION", "Organisation", tenant, null,
                    Map.of("action", "REFUND_PAYMENT", "reason", request.reason()));
            made(held, reserved.id());
            return reserved;
        });
        if (refund == null) {
            return outside(tenant, () -> refunds.reconcile(earlier[0]));
        }
        return outside(tenant, () -> refunds.send(refund.id()));
    }

    public RefundView retryRefund(UUID tenant, UUID refund, RefundRequest request) {
        stepUp.require();
        RefundView again = inside(tenant, "RETRY_REFUND", request.reason(), () -> refunds.retry(refund, request));
        return outside(tenant, () -> refunds.send(again.id()));
    }

    public BigDecimal creditable(UUID tenant, UUID invoice) {
        return inside(tenant, () -> refunds.creditable(invoice));
    }

    public InvoicePreview previewInvoice(UUID tenant, UUID plan, Subscription.Cycle cycle, BigDecimal amount) {
        return inside(tenant, () -> subscriptions.previewCustom(plan, cycle, amount));
    }

    public SubscriptionResponse extend(UUID tenant, int days, String reason, boolean trialOnly) {
        return inside(tenant, "EXTEND", reason, () -> subscriptions.extend(days, trialOnly));
    }

    public SubscriptionResponse endTrial(UUID tenant, String reason) {
        return inside(tenant, "END_TRIAL", reason, subscriptions::endTrial);
    }

    public SubscriptionResponse cancel(UUID tenant, String reason) {
        stepUp.require();
        return inside(tenant, "CANCEL", reason, subscriptions::cancel);
    }

    public SubscriptionResponse resume(UUID tenant, String reason) {
        return inside(tenant, "RESUME", reason, subscriptions::resume);
    }

    /** Refuses the organisation the operator is signed in to, which would lock them out of this console. */
    public void suspend(UUID tenant, String reason) {
        stepUp.require();
        if (tenant.equals(TenantContext.getCurrentTenantId())) {
            throw new BusinessRuleException("You cannot suspend the organisation you are signed in to.");
        }
        inside(tenant, () -> {
            organizations.suspend(reason);
            return null;
        });
    }

    public void reactivate(UUID tenant, String reason) {
        stepUp.require();
        inside(tenant, () -> {
            organizations.reactivate(reason);
            return null;
        });
    }

    /**
     * Closing an organisation waits for a second Super Admin. Once approved, it is closed at once: members are locked out,
     * the subscription is cancelled, support access ends, and its data is erased 90 days later unless it is reopened.
     */
    public Held<String> closeOrganisation(UUID tenant, String reason) {
        stepUp.require();
        if (tenant.equals(TenantContext.getCurrentTenantId())) {
            throw new BusinessRuleException("You cannot close the organisation you are signed in to.");
        }
        String status = inside(tenant, () -> jdbc.query("SELECT status FROM tenants WHERE id = ?",
                (rows, row) -> rows.getString(1), tenant)).stream().findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Organisation", tenant.toString()));
        if ("CLOSED".equals(status)) {
            throw new ConflictException("This organisation is already closed.");
        }
        return hold("ORG_CLOSE", tenant, tenant, null, new ReasonRequest(reason), "Close " + organisationName(tenant)
                + " and erase its data 90 days later", reason);
    }

    /** Carries out an approved closing, as the Super Admin who approved it: once, however often it is run. */
    public String closeOrganisationNow(UUID tenant, ReasonRequest request, UUID held) {
        closure(tx.execute(status -> {
            if (begun(held) != null) {
                return "OK";
            }
            String outcome = jdbc.queryForObject("SELECT control_center.organisation_close(?, ?, NULL, ?)",
                    String.class, tenant, request.reason(), MDC.get(CorrelationIdFilter.MDC_KEY));
            if ("OK".equals(outcome)) {
                made(held, tenant);
            }
            return outcome;
        }));
        return "Closed " + organisationName(tenant) + "; its data is erased in 90 days unless it is reopened";
    }

    /** Until its data is erased, a Super Admin can undo closing it. */
    public void reopenOrganisation(UUID tenant, String reason) {
        stepUp.require();
        closure(tx.execute(status -> jdbc.queryForObject("SELECT control_center.organisation_reopen(?, ?, NULL, ?)",
                String.class, tenant, reason, MDC.get(CorrelationIdFilter.MDC_KEY))));
    }

    private static void closure(String outcome) {
        switch (String.valueOf(outcome)) {
            case "OK" -> { }
            case "NOT_SUPER" -> throw new QualityOsException(ErrorCode.FORBIDDEN,
                    "Only a Super Admin closes or reopens an organisation.");
            case "REASON" -> throw new BusinessRuleException("Say why, in up to 500 characters.");
            case "UNKNOWN" -> throw new ResourceNotFoundException("Organisation", "");
            case "CLOSED" -> throw new ConflictException("This organisation is already closed.");
            case "NOT_CLOSED" -> throw new ConflictException("This organisation is not closed.");
            case "ERASED" -> throw new ConflictException("This organisation's data has been erased; it cannot be reopened.");
            case "OWN" -> throw new BusinessRuleException("You belong to this organisation, so you cannot close it.");
            default -> throw new IllegalStateException("Unexpected outcome " + outcome);
        }
    }

    private BigDecimal refundLimit() {
        return tx.execute(status -> jdbc.queryForObject("SELECT control_center.refund_limit()", BigDecimal.class));
    }

    private String invoiceNumber(UUID tenant, UUID invoice) {
        return inside(tenant, () -> jdbc.query("SELECT invoice_number FROM subscription_invoices WHERE id = ?",
                (rows, row) -> rows.getString(1), invoice)).stream().findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Invoice", invoice.toString()));
    }

    private String organisationName(UUID tenant) {
        return inside(tenant, () -> jdbc.query("SELECT name FROM tenants WHERE id = ?", (rows, row) -> rows.getString(1),
                tenant)).stream().findFirst().orElse("the organisation");
    }

    /** Holds an action for a second person's approval, with all it needs to be carried out once approved. */
    private <T> Held<T> hold(String kind, UUID tenant, UUID subject, BigDecimal amount, Object request, String summary,
            String reason) {
        String outcome = tx.execute(status -> jdbc.queryForObject(
                "SELECT control_center.held_action_ask(?, ?, ?, ?, ?::jsonb, ?, ?, NULL, ?)", String.class, kind, tenant,
                subject, amount, json.writeValueAsString(request), summary, reason,
                MDC.get(com.qualityos.common.config.CorrelationIdFilter.MDC_KEY)));
        if ("WAITING".equals(outcome)) {
            throw new ConflictException("Another change to this already waits for approval.");
        }
        if ("NOT_SUPER".equals(outcome)) {
            throw new QualityOsException(ErrorCode.FORBIDDEN, "Only a Super Admin closes an organisation.");
        }
        String[] made = outcome.split(":");
        return Held.waiting(new Held.Waiting(UUID.fromString(made[1]), UUID.fromString(made[2]), made[3], summary));
    }

    /**
     * For an approved held action, in the transaction that changes the records: locks it, and gives what it already
     * made, or null. Nothing for an action carried out at once.
     */
    private String begun(UUID held) {
        return held == null ? null
                : jdbc.queryForObject("SELECT control_center.held_action_begin(?)", String.class, held);
    }

    /** In the same transaction: what the held action made, so that running it again does not make it twice. */
    private void made(UUID held, UUID what) {
        if (held != null) {
            jdbc.queryForObject("SELECT control_center.held_action_made(?, ?)::text", String.class, held,
                    what.toString());
        }
    }

    private <T> T inside(UUID tenant, String action, String reason, Supplier<T> work) {
        return inside(tenant, () -> {
            T result = work.get();
            audit.record("PLATFORM_ACTION", "Organisation", tenant, null, Map.of("action", action, "reason", reason));
            return result;
        });
    }

    /** Under the organisation, with no transaction open, for work that asks Razorpay and records the answer itself. */
    private <T> T outside(UUID tenant, Supplier<T> work) {
        return TenantContext.callAs(tenant, TenantContext.getCurrentUserId(), work);
    }

    /** Runs in one transaction under the organisation, so that its audit row joins the organisation's own trail. */
    private <T> T inside(UUID tenant, Supplier<T> work) {
        UUID admin = TenantContext.getCurrentUserId();
        return TenantContext.callAs(tenant, admin, () -> tx.execute(status -> work.get()));
    }
}
