package com.qualityos.subscription.service;

import com.qualityos.subscription.dto.SubscriptionDtos.InvoicePreview;
import com.qualityos.subscription.repository.GatewayOrderRepository;
import org.springframework.util.StringUtils;
import com.qualityos.common.audit.AuditService;
import com.qualityos.common.exception.BusinessRuleException;
import com.qualityos.common.exception.ConflictException;
import com.qualityos.common.exception.ResourceNotFoundException;
import com.qualityos.common.mail.EmailTemplate;
import com.qualityos.common.persistence.DocumentNumberService;
import com.qualityos.common.util.DayLabels;
import com.qualityos.identity.service.TenantAccessService;
import com.qualityos.common.mail.EmailContent;
import com.qualityos.notification.service.NotificationService;
import com.qualityos.notification.service.NotificationType;
import com.qualityos.organization.service.OrganizationService;
import com.qualityos.subscription.dto.SubscriptionDtos.ChangePlanRequest;
import com.qualityos.subscription.dto.SubscriptionDtos.CustomInvoiceRequest;
import com.qualityos.subscription.dto.SubscriptionDtos.InvoiceResponse;
import com.qualityos.subscription.dto.SubscriptionDtos.PaymentResponse;
import com.qualityos.subscription.dto.SubscriptionDtos.PlanResponse;
import com.qualityos.subscription.dto.SubscriptionDtos.PromotionOffer;
import com.qualityos.subscription.dto.SubscriptionDtos.PublicPlan;
import com.qualityos.subscription.dto.SubscriptionDtos.RecordPaymentRequest;
import com.qualityos.subscription.dto.SubscriptionDtos.SubscriptionResponse;
import com.qualityos.subscription.entity.PaymentTransaction;
import com.qualityos.subscription.entity.Subscription;
import com.qualityos.subscription.entity.SubscriptionInvoice;
import com.qualityos.subscription.entity.FeatureDefinition;
import com.qualityos.subscription.entity.SubscriptionPlan;
import com.qualityos.subscription.entity.CreditNote;
import com.qualityos.subscription.repository.CreditNoteRepository;
import com.qualityos.subscription.repository.FeatureDefinitionRepository;
import com.qualityos.subscription.repository.PaymentTransactionRepository;
import com.qualityos.subscription.repository.SubscriptionInvoiceRepository;
import com.qualityos.subscription.repository.SubscriptionPlanRepository;
import com.qualityos.subscription.repository.SubscriptionRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** A plan change or renewal raises an invoice, and takes effect only once that invoice is paid. */
@Service
public class SubscriptionService {

    private static final String LINK = "/settings/billing";
    private static final int PAYMENT_TERMS_DAYS = 7;
    private static final long MEGABYTE = 1_048_576L;
    /** How long before a paid period ends its renewal invoice is raised. */
    private static final Duration RENEWAL_NOTICE = Duration.ofDays(7);
    /** Rounding between two ways of reading the same moment. Not enough to matter, or to buy anything. */
    private static final BigDecimal CREDIT_TOLERANCE = new BigDecimal("0.05");
    private static final List<Integer> NOTICE_DAYS = List.of(7, 3, 1, 0);
    /** The database index that keeps a payment reference to one invoice across the platform. */
    private static final String REFERENCE_INDEX = "uq_payments_reference";

    private final SubscriptionPlanRepository plans;
    private final SubscriptionRepository subscriptions;
    private final SubscriptionInvoiceRepository invoices;
    private final PaymentTransactionRepository payments;
    private final DocumentNumberService numbers;
    private final OrganizationService organizations;
    private final NotificationService notifications;
    private final TenantAccessService access;
    private final JdbcTemplate jdbc;
    private final AuditService audit;
    private final FeatureDefinitionRepository features;
    private final CreditNoteRepository creditNotes;
    private final GatewayOrderRepository orders;
    private final String sellerGstin;
    private final String sacCode;

    private final PromotionCodes promotionCodes;

    SubscriptionService(
            SubscriptionPlanRepository plans,
            SubscriptionRepository subscriptions,
            SubscriptionInvoiceRepository invoices,
            PaymentTransactionRepository payments,
            DocumentNumberService numbers,
            OrganizationService organizations,
            NotificationService notifications,
            TenantAccessService access,
            JdbcTemplate jdbc,
            AuditService audit,
            FeatureDefinitionRepository features,
            @Value("${qualityos.billing.seller-gstin:}") String sellerGstin,
            @Value("${qualityos.billing.sac-code:}") String sacCode,
            CreditNoteRepository creditNotes,
            GatewayOrderRepository orders,
            PromotionCodes promotionCodes) {
        this.promotionCodes = promotionCodes;
        this.orders = orders;
        this.creditNotes = creditNotes;
        this.plans = plans;
        this.subscriptions = subscriptions;
        this.invoices = invoices;
        this.payments = payments;
        this.numbers = numbers;
        this.organizations = organizations;
        this.notifications = notifications;
        this.access = access;
        this.jdbc = jdbc;
        this.audit = audit;
        this.features = features;
        this.sellerGstin = sellerGstin;
        this.sacCode = sacCode;
    }

    /** Runs inside the transaction that creates the organisation. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void startTrial() {
        SubscriptionPlan plan = plans.findByCode(SubscriptionPlan.TRIAL_CODE).orElseThrow(() ->
                new IllegalStateException("The trial plan is not seeded"));
        subscriptions.save(new Subscription(plan.getId(), Instant.now().plus(Duration.ofDays(trialDays()))));
    }

    private int trialDays() {
        return jdbc.queryForObject("SELECT default_trial_days FROM platform_settings", Integer.class);
    }

    @Transactional(readOnly = true)
    public SubscriptionResponse current() {
        Subscription subscription = subscriptions.findCurrent().orElseThrow(SubscriptionService::missing);
        SubscriptionPlan plan = plans.findById(subscription.getPlanId()).orElseThrow();
        Instant readOnlyFrom = subscription.getCurrentPeriodEndsAt().plus(Duration.ofDays(plan.getGraceDays()));
        return new SubscriptionResponse(plan.getCode(), plan.getName(), state(subscription, plan),
                subscription.getBillingCycle(), subscription.getCurrentPeriodEndsAt(), readOnlyFrom,
                subscription.getCancelledAt(), used(PlanLimits.MEMBERS), plan.getMaxUsers(),
                used(PlanLimits.FACILITIES), plan.getMaxFacilities(), plan.getFeatures(), used(PlanLimits.STORAGE),
                plan.getMaxStorageMb(), used(PlanLimits.INSPECTIONS), plan.getMaxMonthlyInspections(),
                used(PlanLimits.ATTACHMENTS), plan.getMaxAttachments());
    }

    private static String state(Subscription subscription, SubscriptionPlan plan) {
        return switch (SubscriptionState.of(subscription.getCurrentPeriodEndsAt(), plan.getGraceDays(), Instant.now())) {
            case CURRENT -> subscription.getStatus() == Subscription.Status.TRIALING ? "TRIAL" : "ACTIVE";
            case GRACE -> "GRACE";
            case READ_ONLY -> "READ_ONLY";
        };
    }

    private long used(String count) {
        return jdbc.queryForObject("SELECT " + count, Long.class);
    }

    @Transactional(readOnly = true)
    public List<PlanResponse> activePlans() {
        return plans.findByActiveTrueOrderByDisplayOrder().stream().map(SubscriptionService::toResponse).toList();
    }

    @Transactional(readOnly = true)
    public List<PublicPlan> publicPlans() {
        Map<String, String> names = features.findAllByOrderByName().stream()
                .filter(FeatureDefinition::isActive)
                .collect(Collectors.toMap(FeatureDefinition::getCode, FeatureDefinition::getName));
        int trialDays = trialDays();
        return plans.findByActiveTrueOrderByDisplayOrder().stream()
                .filter(SubscriptionPlan::isPublicVisible)
                .map(plan -> new PublicPlan(plan.getCode(), plan.getName(), plan.getDescription(),
                        plan.getMonthlyPrice(), plan.getAnnualPrice(), plan.getMaxUsers(), plan.getMaxFacilities(),
                        plan.getFeatures(), trialDays,
                        plan.getFeatures().stream().filter(names::containsKey).map(names::get).toList()))
                .toList();
    }

    static PlanResponse toResponse(SubscriptionPlan plan) {
        return new PlanResponse(plan.getId(), plan.getCode(), plan.getName(), plan.getDescription(),
                plan.getMonthlyPrice(), plan.getAnnualPrice(), plan.getTaxPercent(), plan.getMaxUsers(),
                plan.getMaxFacilities(), plan.getFeatures(), plan.getGraceDays(), plan.isActive(),
                plan.getVersion(), plan.getCurrency(), plan.isPublicVisible(), plan.getArchivedAt(),
                plan.getDisplayOrder(), plan.getMaxStorageMb(), plan.getMaxMonthlyInspections(), plan.getMaxAttachments(),
                plan.getFeatureValues());
    }

    /** Also how a subscription is renewed: choose the same plan. */
    @Transactional
    public InvoiceResponse requestPlan(ChangePlanRequest request) {
        SubscriptionPlan plan = plan(request.planId());
        if (!plan.isActive()) {
            throw new BusinessRuleException("This plan is not offered any more.");
        }
        BigDecimal price = plan.priceFor(request.cycle());
        if (price == null) {
            throw new BusinessRuleException("This plan is agreed with our team. Contact us to set it up.");
        }
        Subscription subscription = subscriptions.lockCurrent().orElseThrow(SubscriptionService::missing);
        String code = StringUtils.hasText(request.promotionCode())
                ? request.promotionCode().trim().toUpperCase(java.util.Locale.ROOT) : null;
        Discount discount = code == null ? null
                : new Discount(code, promotionCodes.check(code, plan.getId(), request.cycle()).percent());
        SubscriptionInvoice invoice = raise(plan, request.cycle(), price, null, true, discount);
        if (invoice.getPromotionCode() != null) {
            promotionCodes.redeem(code, invoice.getId(), null);
            audit.record("PROMOTION_CODE_USED", "SubscriptionInvoice", invoice.getId(), null, Map.of(
                    "code", code, "discount", invoice.getPromotionDiscount().toPlainString()));
        }
        settleIfNothingIsDue(subscription, invoice);
        return toResponse(invoice);
    }

    /** Whether the organisation could use a code now, on any plan or a given period. */
    @Transactional(readOnly = true)
    public PromotionOffer promotion(String code, Subscription.Cycle cycle) {
        return promotionCodes.check(code.trim().toUpperCase(java.util.Locale.ROOT), null, cycle);
    }

    /** A promotion code's percentage off one invoice. */
    record Discount(String code, BigDecimal percent) {
    }

    /** What was paid covers it all. */
    private void settleIfNothingIsDue(Subscription subscription, SubscriptionInvoice invoice) {
        if (invoice.getTotal().signum() != 0 || invoice.getProrationCredit() == null) {
            return;
        }
        markPaid(subscription, invoice);
        invoices.saveAndFlush(invoice);
        audit.record("INVOICE_SETTLED_BY_CREDIT", "SubscriptionInvoice", invoice.getId(), null, Map.of(
                "credit", invoice.getProrationCredit().toPlainString(), "extraDays", invoice.getExtraDays()));
    }

    /** What was paid and not yet used, before GST, and how much of it each invoice brings. */
    record Proration(BigDecimal credit, String note, int extraDays, Map<UUID, BigDecimal> parts) {
    }

    /**
     * Changing to another plan while a paid period runs credits what is left of every paid period, at the value it was
     * bought for less anything credited back since. Each counts once: see {@link #closePaidPeriods}. Only the new plan
     * is charged for, from now. A credit larger than the new price becomes extra days at the new plan's rate. Renewing
     * the same plan needs none: it adds to the time.
     */
    private Proration prorate(Subscription subscription, UUID planId, Subscription.Cycle cycle, BigDecimal price,
            Instant at) {
        if (subscription.getStatus() != Subscription.Status.ACTIVE || subscription.getPlanId().equals(planId)
                || !subscription.getCurrentPeriodEndsAt().isAfter(at)) {
            return null;
        }
        BigDecimal credit = BigDecimal.ZERO;
        List<String> from = new ArrayList<>();
        Map<UUID, BigDecimal> parts = new HashMap<>();
        for (SubscriptionInvoice paid : invoices.findByStatusAndCreditedAtIsNullAndPeriodEndsAtAfter(
                SubscriptionInvoice.Status.PAID, at)) {
            if (paid.getPeriodStartsAt() == null) {
                continue;
            }
            BigDecimal value = paid.getAmount()
                    .add(Objects.requireNonNullElse(paid.getProrationCredit(), BigDecimal.ZERO))
                    .subtract(paid.getProrationLapsed())
                    .subtract(creditNotes.findByInvoiceId(paid.getId()).stream()
                            .map(CreditNote::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add));
            long whole = Duration.between(paid.getPeriodStartsAt(), paid.getPeriodEndsAt()).toSeconds();
            Instant unusedFrom = paid.getPeriodStartsAt().isAfter(at) ? paid.getPeriodStartsAt() : at;
            long unused = Duration.between(unusedFrom, paid.getPeriodEndsAt()).toSeconds();
            if (whole <= 0 || value.signum() <= 0) {
                continue;
            }
            BigDecimal part = value.multiply(BigDecimal.valueOf(unused))
                    .divide(BigDecimal.valueOf(whole), 2, RoundingMode.DOWN);
            if (part.signum() > 0) {
                credit = credit.add(part);
                from.add(paid.getInvoiceNumber());
                parts.put(paid.getId(), part);
            }
        }
        if (credit.signum() == 0) {
            return null;
        }
        int extraDays = 0;
        if (credit.compareTo(price) > 0 && price.signum() > 0) {
            extraDays = credit.subtract(price).multiply(BigDecimal.valueOf(lengthFrom(at, cycle).toDays()))
                    .divide(price, 0, RoundingMode.DOWN).intValue();
        }
        return new Proration(credit, "Unused time on " + String.join(", ", from), extraDays, parts);
    }

    private static Duration lengthFrom(Instant at, Subscription.Cycle cycle) {
        var start = at.atOffset(ZoneOffset.UTC);
        return Duration.between(start, cycle == Subscription.Cycle.ANNUAL ? start.plusYears(1) : start.plusMonths(1));
    }

    private static BigDecimal creditOf(Proration proration) {
        return proration == null ? BigDecimal.ZERO : proration.credit();
    }

    /**
     * Whether the credit on an open invoice can no longer be given: what it was worked out from was refunded, credited
     * elsewhere or ended since, or it was not paid by its due date.
     */
    private boolean creditChanged(Subscription subscription, SubscriptionInvoice invoice, LocalDate paidOn) {
        BigDecimal quoted = Objects.requireNonNullElse(invoice.getProrationCredit(), BigDecimal.ZERO);
        BigDecimal net = invoice.getListPrice() == null ? null
                : invoice.getListPrice().subtract(Objects.requireNonNullElse(invoice.getPromotionDiscount(), BigDecimal.ZERO));
        if (quoted.signum() > 0 && paidOn.isAfter(invoice.getDueOn())) {
            return true;
        }
        if (invoice.getQuotedAt() == null || invoice.getListPrice() == null) {
            return false;
        }
        BigDecimal then = creditOf(prorate(subscription, invoice.getPlanId(), invoice.getBillingCycle(), net,
                invoice.getQuotedAt()));
        return then.subtract(quoted).abs().compareTo(CREDIT_TOLERANCE) > 0;
    }

    /** Replaces the open invoice when its credit can no longer be given. The plan and its price stay as they were. */
    @Transactional
    public boolean replaceIfCreditChanged() {
        Subscription subscription = subscriptions.lockCurrent().orElseThrow(SubscriptionService::missing);
        SubscriptionInvoice open = invoices.findByStatus(SubscriptionInvoice.Status.ISSUED).orElse(null);
        if (open == null || !creditChanged(subscription, open, today())) {
            return false;
        }
        // The code it was raised with carries on to the replacement: the customer was promised it.
        Discount discount = open.getPromotionCode() == null ? null
                : new Discount(open.getPromotionCode(), open.getPromotionPercent());
        SubscriptionInvoice replacement = raise(plan(open.getPlanId()), open.getBillingCycle(), open.getListPrice(),
                null, false, discount);
        if (replacement.getPromotionCode() != null) {
            promotionCodes.redeem(discount.code(), replacement.getId(), open.getId());
        }
        settleIfNothingIsDue(subscription, replacement);
        return true;
    }

    /** Whether money for this invoice could be applied to it now. */
    @Transactional(readOnly = true)
    public boolean takesPayment(UUID invoiceId) {
        SubscriptionInvoice invoice = invoice(invoiceId);
        return invoice.getStatus() == SubscriptionInvoice.Status.ISSUED
                && !creditChanged(subscriptions.findCurrent().orElseThrow(SubscriptionService::missing), invoice, today());
    }

    /**
     * What is left of every paid period is now spent, on another plan or because access was ended, and never counts
     * again. {@code parts} is what each brought to the new plan, which can no longer be refunded.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void closePaidPeriods(Instant at, Map<UUID, BigDecimal> parts) {
        invoices.findByStatusAndCreditedAtIsNullAndPeriodEndsAtAfter(SubscriptionInvoice.Status.PAID, at).forEach(paid -> {
            paid.setCreditedAt(at);
            paid.setCreditedAmount(parts.getOrDefault(paid.getId(), BigDecimal.ZERO));
        });
    }

    private LocalDate today() {
        return LocalDate.now(ZoneId.of(organizations.getCurrent().timezone()));
    }

    /**
     * Raises the invoice renewing the paid period that ends within a week, unless the organisation cancelled, already
     * has an invoice open, or this period was renewed on its own before. The plan's price now; for a plan no longer
     * offered, or agreed with our team, the price last paid for it. Razorpay cannot take it without the customer, so
     * the customer pays it as any other. Runs under the current tenant.
     */
    @Transactional
    public int raiseRenewal() {
        Subscription subscription = subscriptions.lockCurrent().orElseThrow(SubscriptionService::missing);
        Instant now = Instant.now();
        Instant ends = subscription.getCurrentPeriodEndsAt();
        if (subscription.getStatus() != Subscription.Status.ACTIVE || subscription.getCancelledAt() != null
                || !ends.isAfter(now) || ends.isAfter(now.plus(RENEWAL_NOTICE))
                || invoices.findByStatus(SubscriptionInvoice.Status.ISSUED).isPresent()
                || invoices.existsByRenewsPeriodEnding(ends)) {
            return 0;
        }
        SubscriptionPlan plan = plans.findById(subscription.getPlanId()).orElseThrow();
        Subscription.Cycle cycle = subscription.getBillingCycle();
        BigDecimal price = plan.isActive() ? plan.priceFor(cycle) : null;
        if (price == null) {
            price = invoices.findFirstByStatusAndPlanIdAndBillingCycleOrderByPaidAtDesc(
                            SubscriptionInvoice.Status.PAID, plan.getId(), cycle)
                    .map(paid -> Objects.requireNonNullElse(paid.getListPrice(), paid.getAmount()))
                    .orElse(null);
        }
        if (price == null) {
            return 0;
        }
        SubscriptionInvoice invoice = raise(plan, cycle, price, ends, false, null);
        ZoneId zone = ZoneId.of(organizations.getCurrent().timezone());
        LocalDate due = LocalDate.ofInstant(ends, zone);
        invoice.setDueOn(due.isBefore(invoice.getIssuedOn()) ? invoice.getIssuedOn() : due);
        invoices.saveAndFlush(invoice);
        notifications.notify(access.holdersOf(PlanAccess.SUBSCRIPTION_MANAGE), NotificationType.RENEWAL_INVOICE,
                "Renewal invoice", "Invoice " + invoice.getInvoiceNumber() + " for ₹" + invoice.getTotal()
                        + " renews the " + plan.getName() + " plan. Pay it by " + DayLabels.label(invoice.getDueOn())
                        + " to keep working without a break.", LINK,
                new EmailContent(EmailTemplate.RENEWAL_INVOICE, Map.of(
                        "invoiceNumber", invoice.getInvoiceNumber(), "amount", "₹" + invoice.getTotal(),
                        "planName", plan.getName(), "dueDate", invoice.getDueOn().toString())));
        return 1;
    }

    /**
     * With no amount, the plan's list price. Time already paid for on another plan is credited, as when the customer
     * changes plan. The plan changes only once this invoice is paid. Runs under the tenant being invoiced.
     */
    @Transactional
    public InvoiceResponse raiseCustom(CustomInvoiceRequest request) {
        SubscriptionPlan plan = plan(request.planId());
        BigDecimal amount = agreed(plan, request.cycle(), request.amount());
        Subscription subscription = subscriptions.lockCurrent().orElseThrow(SubscriptionService::missing);
        SubscriptionInvoice invoice = raise(plan, request.cycle(), amount, null, true, null);
        settleIfNothingIsDue(subscription, invoice);
        return toResponse(invoice);
    }

    private static BigDecimal agreed(SubscriptionPlan plan, Subscription.Cycle cycle, BigDecimal amount) {
        BigDecimal price = amount != null ? amount : plan.priceFor(cycle);
        if (price == null) {
            throw new BusinessRuleException("This plan has no list price, so enter the agreed amount.");
        }
        return price;
    }

    /** What {@link #raiseCustom} would bill now. */
    @Transactional(readOnly = true)
    public InvoicePreview previewCustom(UUID planId, Subscription.Cycle cycle, BigDecimal agreed) {
        SubscriptionPlan plan = plan(planId);
        BigDecimal listPrice = agreed(plan, cycle, agreed).setScale(2, RoundingMode.HALF_UP);
        requireFits(plan);
        Proration proration = prorate(subscriptions.findCurrent().orElseThrow(SubscriptionService::missing), planId,
                cycle, listPrice, Instant.now());
        BigDecimal amount = due(listPrice, proration);
        BigDecimal tax = tax(plan, amount);
        return new InvoicePreview(listPrice, creditOf(proration), proration == null ? null : proration.note(),
                proration == null ? 0 : proration.extraDays(), amount, tax, amount.add(tax),
                invoices.findByStatus(SubscriptionInvoice.Status.ISSUED).map(SubscriptionInvoice::getInvoiceNumber)
                        .orElse(null));
    }

    private static BigDecimal due(BigDecimal listPrice, Proration proration) {
        return (proration == null ? listPrice : listPrice.subtract(proration.credit()).max(BigDecimal.ZERO))
                .setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal tax(SubscriptionPlan plan, BigDecimal amount) {
        return amount.multiply(plan.getTaxPercent()).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
    }

    /** A renewal is not held back by limits: nothing is taken away by carrying on. */
    private SubscriptionInvoice raise(SubscriptionPlan plan, Subscription.Cycle cycle, BigDecimal listPrice,
            Instant renews, boolean checkLimits, Discount discount) {
        Subscription subscription = subscriptions.lockCurrent().orElseThrow(SubscriptionService::missing);
        if (checkLimits) {
            requireFits(plan);
        }
        Instant quotedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
        BigDecimal list = listPrice.setScale(2, RoundingMode.HALF_UP);
        // A code comes off the price first; credit for time already paid comes off what is left.
        BigDecimal off = discount == null ? null
                : list.multiply(discount.percent()).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
        BigDecimal net = off == null ? list : list.subtract(off);
        Proration proration = prorate(subscription, plan.getId(), cycle, net, quotedAt);
        BigDecimal amount = due(net, proration);
        invoices.findByStatus(SubscriptionInvoice.Status.ISSUED).ifPresent(open -> {
            open.setStatus(SubscriptionInvoice.Status.VOID);
            invoices.saveAndFlush(open);
            audit.record("INVOICE_VOIDED", "SubscriptionInvoice", open.getId());
        });
        var organization = organizations.getCurrent();
        LocalDate today = LocalDate.now(ZoneId.of(organization.timezone()));
        SubscriptionInvoice invoice = new SubscriptionInvoice(subscription.getId(), numbers.next("BILL"));
        BigDecimal tax = tax(plan, amount);
        invoice.setPlanId(plan.getId());
        invoice.setPlanName(plan.getName());
        invoice.setBillingCycle(cycle);
        invoice.setAmount(amount);
        invoice.setTaxPercent(plan.getTaxPercent());
        invoice.setTaxAmount(tax);
        invoice.setTotal(invoice.getAmount().add(tax));
        invoice.setBuyerName(StringUtils.hasText(organization.legalName())
                ? organization.legalName().trim() : organization.name());
        invoice.setBuyerGstin(organization.gstin());
        invoice.setBuyerAddress(organization.address());
        GstBreakup gst = GstBreakup.of(sellerGstin, organization.gstin(), tax);
        invoice.setTaxTreatment(gst.treatment());
        invoice.setPlaceOfSupply(gst.placeOfSupply());
        invoice.setCgstAmount(gst.cgst());
        invoice.setSgstAmount(gst.sgst());
        invoice.setIgstAmount(gst.igst());
        invoice.setSacCode(sacCode.isBlank() ? null : sacCode);
        invoice.setSellerGstin(sellerGstin.isBlank() ? null : sellerGstin);
        invoice.setIssuedOn(today);
        invoice.setDueOn(today.plusDays(PAYMENT_TERMS_DAYS));
        invoice.setListPrice(list);
        if (off != null && off.signum() > 0) {
            invoice.setPromotionCode(discount.code());
            invoice.setPromotionPercent(discount.percent());
            invoice.setPromotionDiscount(off);
        }
        invoice.setRenewsPeriodEnding(renews);
        invoice.setQuotedAt(quotedAt);
        if (proration != null) {
            invoice.setProrationCredit(proration.credit());
            invoice.setProrationNote(proration.note());
            invoice.setExtraDays(proration.extraDays());
        }
        invoices.saveAndFlush(invoice);
        audit.record("INVOICE_ISSUED", "SubscriptionInvoice", invoice.getId(), null, Map.of(
                "plan", plan.getCode(), "cycle", cycle.name(), "total", invoice.getTotal().toPlainString()));
        return invoice;
    }

    /** Nothing is taken away by a downgrade, so one that would leave the organisation over its limits waits. */
    private void requireFits(SubscriptionPlan plan) {
        if (plan.getMaxUsers() != null && used(PlanLimits.MEMBERS) > plan.getMaxUsers()) {
            throw new BusinessRuleException("The " + plan.getName() + " plan allows " + plan.getMaxUsers()
                    + " users. Remove some users or pending invitations first.");
        }
        if (plan.getMaxAttachments() != null && used(PlanLimits.ATTACHMENTS) > plan.getMaxAttachments()) {
            throw new BusinessRuleException("The " + plan.getName() + " plan allows " + plan.getMaxAttachments()
                    + " attachments. Remove some first.");
        }
        if (plan.getMaxStorageMb() != null && used(PlanLimits.STORAGE) > plan.getMaxStorageMb() * MEGABYTE) {
            throw new BusinessRuleException("The " + plan.getName() + " plan allows " + plan.getMaxStorageMb()
                    + " MB of storage. Remove some attachments first.");
        }
        if (plan.getMaxFacilities() != null && used(PlanLimits.FACILITIES) > plan.getMaxFacilities()) {
            throw new BusinessRuleException("The " + plan.getName() + " plan allows " + plan.getMaxFacilities()
                    + " facilities. Archive some first.");
        }
    }

    @Transactional
    public SubscriptionResponse cancel() {
        Subscription subscription = subscriptions.lockCurrent().orElseThrow(SubscriptionService::missing);
        if (subscription.getCancelledAt() != null) {
            throw new ConflictException("This subscription is already cancelled.");
        }
        subscription.cancel(Instant.now());
        audit.record("SUBSCRIPTION_CANCELLED", "Subscription", subscription.getId());
        subscriptions.flush();
        return current();
    }

    @Transactional
    public SubscriptionResponse resume() {
        Subscription subscription = subscriptions.lockCurrent().orElseThrow(SubscriptionService::missing);
        if (subscription.getCancelledAt() == null) {
            throw new ConflictException("This subscription is not cancelled.");
        }
        subscription.resume();
        audit.record("SUBSCRIPTION_RESUMED", "Subscription", subscription.getId());
        subscriptions.flush();
        return current();
    }

    /** Runs under the organisation being given the time, and leaves a trace that it can read. */
    @Transactional
    public SubscriptionResponse extend(int days, boolean trialOnly) {
        Subscription subscription = subscriptions.lockCurrent().orElseThrow(SubscriptionService::missing);
        if (trialOnly && subscription.getStatus() != Subscription.Status.TRIALING) {
            throw new BusinessRuleException("Your team can only extend a trial.");
        }
        subscription.extend(Duration.ofDays(days));
        audit.record(subscription.getStatus() == Subscription.Status.TRIALING ? "TRIAL_EXTENDED" : "SUBSCRIPTION_EXTENDED",
                "Subscription", subscription.getId(), null, Map.of("days", days));
        subscriptions.flush();
        return current();
    }

    @Transactional
    public SubscriptionResponse endTrial() {
        Subscription subscription = subscriptions.lockCurrent().orElseThrow(SubscriptionService::missing);
        Instant now = Instant.now();
        if (subscription.getStatus() != Subscription.Status.TRIALING || !subscription.getCurrentPeriodEndsAt().isAfter(now)) {
            throw new ConflictException("This organisation is not in a running trial.");
        }
        subscription.endTrial(now);
        audit.record("TRIAL_ENDED", "Subscription", subscription.getId());
        subscriptions.flush();
        return current();
    }

    @Transactional(readOnly = true)
    public List<InvoiceResponse> invoices() {
        return invoices.findAllByOrderByCreatedAtDesc().stream().map(SubscriptionService::toResponse).toList();
    }

    @Transactional(readOnly = true)
    public List<PaymentResponse> payments() {
        return payments.findAllByOrderByOccurredAtDesc().stream()
                .map(payment -> new PaymentResponse(payment.getId(), payment.getInvoiceId(), payment.getProvider(),
                        payment.getProviderReference(), payment.getAmount(), payment.getStatus().name(),
                        payment.getFailureReason(), payment.getOccurredAt(), payment.getMethod(), payment.getPaidOn()))
                .toList();
    }

    @Transactional(readOnly = true)
    public SubscriptionInvoice invoice(UUID id) {
        return invoices.findById(id).orElseThrow(() -> new ResourceNotFoundException("Invoice", id.toString()));
    }

    /**
     * The one way money reaches an invoice. A gateway's callback would call this too, under the tenant the invoice
     * belongs to. A repeated reference changes nothing, so a callback can safely arrive twice, even at the same moment:
     * the subscription lock makes the second wait and then find the first. Another organisation's payments are hidden
     * from this lookup, so a reference used there is caught by the database's unique index when the payment is saved.
     */
    @Transactional
    public PaymentResponse settle(UUID invoiceId, String provider, RecordPaymentRequest request) {
        Subscription subscription = subscriptions.lockCurrent().orElseThrow(SubscriptionService::missing);
        var repeat = payments.findByProviderReferenceIgnoreCase(request.reference());
        if (repeat.isPresent() && !repeat.get().getInvoiceId().equals(invoiceId)) {
            throw referenceUsed();
        }
        // A payment first reported as failed can go through after all, under the same reference.
        boolean wentThrough = repeat.isPresent() && !request.failed()
                && repeat.get().getStatus() == PaymentTransaction.Status.FAILED;
        if (repeat.isPresent() && !wentThrough) {
            return payments().stream().filter(p -> p.id().equals(repeat.get().getId())).findFirst().orElseThrow();
        }
        SubscriptionInvoice invoice = invoice(invoiceId);
        if (invoice.getStatus() != SubscriptionInvoice.Status.ISSUED) {
            throw new ConflictException("This invoice is not open for payment.");
        }
        if (request.paidOn() != null
                && request.paidOn().isAfter(LocalDate.now(ZoneId.of(organizations.getCurrent().timezone())))) {
            throw new BusinessRuleException("The payment date cannot be in the future.");
        }
        // Money from Razorpay may be what is being recorded, and it could then be refunded as well. Not known to be.
        if (!request.failed() && PlatformService.PROVIDER_MANUAL.equals(provider) && orders.existsUnusedPayment()) {
            throw new ConflictException("A payment from this organisation through Razorpay is waiting for review on the"
                    + " Payments page. Refund it first, then record a payment by hand.");
        }
        PaymentTransaction payment;
        if (request.failed()) {
            payment = new PaymentTransaction(invoiceId, provider, request.reference(), request.amount(),
                    PaymentTransaction.Status.FAILED, request.failureReason());
        } else {
            if (invoice.getTotal().compareTo(request.amount()) != 0) {
                throw new BusinessRuleException("The payment must match the invoice total of " + invoice.getTotal() + ".");
            }
            if (creditChanged(subscription, invoice, Objects.requireNonNullElseGet(request.paidOn(), this::today))) {
                throw new ConflictException("The credit on this invoice has changed since it was raised. Raise a new one.");
            }
            if (wentThrough) {
                payment = repeat.get();
                payment.succeeded(request.amount());
            } else {
                payment = new PaymentTransaction(invoiceId, provider, request.reference(), request.amount(),
                        PaymentTransaction.Status.SUCCEEDED, null);
            }
            markPaid(subscription, invoice);
        }
        payment.setMethod(request.method().name());
        payment.setPaidOn(request.paidOn());
        payment.setNotes(request.notes());
        try {
            payments.saveAndFlush(payment);
        } catch (DataIntegrityViolationException e) {
            if (String.valueOf(e.getMostSpecificCause().getMessage()).contains(REFERENCE_INDEX)) {
                throw referenceUsed();
            }
            throw e;
        }
        audit.record(request.failed() ? "PAYMENT_FAILED" : "PAYMENT_RECORDED", "PaymentTransaction", payment.getId(),
                null, Map.of("invoice", invoice.getInvoiceNumber(), "provider", provider,
                        "amount", request.amount().toPlainString()));
        return payments().stream().filter(p -> p.id().equals(payment.getId())).findFirst().orElseThrow();
    }

    private static ConflictException referenceUsed() {
        return new ConflictException("This reference is already used on another invoice.");
    }

    private void markPaid(Subscription subscription, SubscriptionInvoice invoice) {
        Instant now = Instant.now();
        UUID previousPlan = subscription.getPlanId();
        Proration left = invoice.getListPrice() == null ? null
                : prorate(subscription, invoice.getPlanId(), invoice.getBillingCycle(), invoice.getListPrice(), now);
        if (!previousPlan.equals(invoice.getPlanId())) {
            closePaidPeriods(now, left == null ? Map.of() : left.parts());
        }
        Instant start = subscription.activate(invoice.getPlanId(), invoice.getBillingCycle(), now);
        if (invoice.getExtraDays() > 0) {
            subscription.extend(Duration.ofDays(invoice.getExtraDays()));
        }
        // The old plan went on being used after the credit was worked out. That part comes off the new period.
        if (invoice.getProrationCredit() != null && invoice.getListPrice().signum() > 0) {
            BigDecimal lapsed = invoice.getProrationCredit().subtract(creditOf(left)).max(BigDecimal.ZERO);
            subscription.extend(Duration.ofSeconds(lapsed
                    .multiply(BigDecimal.valueOf(lengthFrom(now, invoice.getBillingCycle()).toSeconds()))
                    .divide(invoice.getListPrice(), 0, RoundingMode.DOWN).longValueExact()).negated());
            invoice.setProrationLapsed(lapsed);
        }
        if (!previousPlan.equals(invoice.getPlanId())) {
            notifications.notifyIncludingActor(access.holdersOf(PlanAccess.SUBSCRIPTION_MANAGE), NotificationType.PLAN_CHANGED,
                    "Plan changed", "Your organisation is now on the " + invoice.getPlanName() + " plan.", LINK,
                    new EmailContent(EmailTemplate.PLAN_CHANGED, Map.of("planName", invoice.getPlanName())));
        }
        invoice.setStatus(SubscriptionInvoice.Status.PAID);
        invoice.setPaidAt(now);
        invoice.setPeriodStartsAt(start);
        invoice.setPeriodEndsAt(subscription.getCurrentPeriodEndsAt());
        if (invoice.getTotal().signum() == 0) {
            return;
        }
        // The payer is usually the only billing manager, so they get the receipt too.
        notifications.notifyIncludingActor(access.holdersOf(PlanAccess.SUBSCRIPTION_MANAGE), NotificationType.PAYMENT_RECEIVED,
                "Payment received", "Thank you. Invoice " + invoice.getInvoiceNumber() + " is paid.", LINK,
                new EmailContent(EmailTemplate.PAYMENT_CONFIRMATION, Map.of("amount", "₹" + invoice.getTotal())));
    }

    /** Each invoice is chased once. A paid or replaced invoice is no longer open, so nothing goes out for it. */
    @Transactional
    public int sendOverdueNotice() {
        LocalDate today = today();
        Instant cancelledAt = subscriptions.findCurrent().orElseThrow(SubscriptionService::missing).getCancelledAt();
        return invoices.findByStatus(SubscriptionInvoice.Status.ISSUED)
                .filter(invoice -> invoice.getOverdueNotifiedAt() == null && invoice.getDueOn().isBefore(today))
                // Someone who cancelled is not asked to pay for what they were billed before that.
                .filter(invoice -> cancelledAt == null || invoice.getCreatedAt().isAfter(cancelledAt))
                .map(invoice -> {
                    invoice.setOverdueNotifiedAt(Instant.now());
                    notifications.notify(access.holdersOf(PlanAccess.SUBSCRIPTION_MANAGE), NotificationType.INVOICE_OVERDUE,
                            "Invoice overdue", "Invoice " + invoice.getInvoiceNumber() + " was due on "
                                    + DayLabels.label(invoice.getDueOn())
                                    + ". Please pay it to keep your subscription.", LINK,
                            new EmailContent(EmailTemplate.INVOICE_OVERDUE, Map.of(
                                    "invoiceNumber", invoice.getInvoiceNumber(),
                                    "dueDate", invoice.getDueOn().toString())));
                    return 1;
                })
                .orElse(0);
    }

    /** Sends the one notice now due, if any. Runs under the current tenant. */
    @Transactional
    public int sendExpiryNotice() {
        Subscription subscription = subscriptions.lockCurrent().orElseThrow(SubscriptionService::missing);
        SubscriptionPlan plan = plans.findById(subscription.getPlanId()).orElseThrow();
        Instant endsAt = subscription.getCurrentPeriodEndsAt();
        Instant now = Instant.now();
        long left = Duration.between(now, endsAt).toDays();
        Integer stage;
        String body;
        if (SubscriptionState.of(endsAt, plan.getGraceDays(), now) == SubscriptionState.READ_ONLY) {
            stage = -plan.getGraceDays();
            body = "Your subscription has ended, so ProductionOS is now read-only. All records are safe and can be read"
                    + " and exported. Renew to carry on working.";
        } else if (now.isBefore(endsAt)) {
            stage = NOTICE_DAYS.stream().filter(days -> left < days).reduce((first, second) -> second).orElse(null);
            body = invoices.findByStatus(SubscriptionInvoice.Status.ISSUED).isPresent()
                    ? "Your subscription ends soon. Pay the open invoice to keep working without a break."
                    : "Your subscription ends soon. Renew to keep working without a break.";
        } else {
            stage = 0;
            body = "Your subscription has ended. ProductionOS turns read-only after " + plan.getGraceDays() + " days.";
        }
        Integer sent = subscription.getLastNoticeDays();
        if (stage == null || (sent != null && sent <= stage)) {
            return 0;
        }
        subscription.setLastNoticeDays(stage);
        notifications.notify(access.holdersOf(PlanAccess.SUBSCRIPTION_MANAGE), NotificationType.SUBSCRIPTION_EXPIRY,
                "Subscription ending", body, LINK, new EmailContent(EmailTemplate.SUBSCRIPTION_EXPIRY, Map.of(
                        "dueDate", LocalDate.ofInstant(endsAt, ZoneId.of(organizations.getCurrent().timezone())).toString())));
        return 1;
    }

    private SubscriptionPlan plan(UUID id) {
        return plans.findById(id).orElseThrow(() -> new ResourceNotFoundException("Plan", id.toString()));
    }

    private static ResourceNotFoundException missing() {
        return new ResourceNotFoundException("Subscription", "current");
    }

    static InvoiceResponse toResponse(SubscriptionInvoice invoice) {
        return new InvoiceResponse(invoice.getId(), invoice.getInvoiceNumber(), invoice.getPlanName(),
                invoice.getBillingCycle(), invoice.getAmount(), invoice.getTaxPercent(), invoice.getTaxAmount(),
                invoice.getTotal(), invoice.getStatus().name(), invoice.getIssuedOn(), invoice.getDueOn(),
                invoice.getPaidAt(), invoice.getTaxTreatment(), invoice.getPlaceOfSupply(), invoice.getCgstAmount(),
                invoice.getSgstAmount(), invoice.getIgstAmount(), invoice.getSacCode(), invoice.getSellerGstin(),
                invoice.getBuyerName(), invoice.getBuyerGstin(), invoice.getPeriodStartsAt(), invoice.getPeriodEndsAt(),
                invoice.getListPrice(), invoice.getProrationCredit(), invoice.getProrationNote(), invoice.getExtraDays(),
                invoice.getPromotionCode(), invoice.getPromotionPercent(), invoice.getPromotionDiscount(),
                invoice.getRenewsPeriodEnding() != null);
    }
}
