package com.qualityos.subscription.controller;

import com.qualityos.subscription.dto.SubscriptionDtos.CreditNoteResponse;
import com.qualityos.subscription.service.BillingRefunds;
import com.qualityos.common.response.ApiResponse;
import com.qualityos.common.security.Permissions.Require;
import com.qualityos.subscription.dto.SubscriptionDtos.ChangePlanRequest;
import com.qualityos.subscription.dto.SubscriptionDtos.PromotionOffer;
import com.qualityos.subscription.dto.SubscriptionDtos.CheckoutResponse;
import com.qualityos.subscription.dto.SubscriptionDtos.InvoiceResponse;
import com.qualityos.subscription.dto.SubscriptionDtos.OrderConfirmation;
import com.qualityos.subscription.dto.SubscriptionDtos.PaymentGateway;
import com.qualityos.subscription.dto.SubscriptionDtos.PaymentResponse;
import com.qualityos.subscription.dto.SubscriptionDtos.PlanResponse;
import com.qualityos.subscription.dto.SubscriptionDtos.SubscriptionResponse;
import com.qualityos.subscription.entity.SubscriptionInvoice;
import com.qualityos.subscription.service.RazorpayPayments;
import com.qualityos.subscription.service.InvoicePdfRenderer;
import com.qualityos.subscription.service.SubscriptionService;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import com.qualityos.subscription.entity.Subscription;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/subscription")
@Tag(name = "Subscription")
@PreAuthorize(Require.SUBSCRIPTION_MANAGE)
public class SubscriptionController {

    private final SubscriptionService subscriptions;
    private final InvoicePdfRenderer invoices;
    private final RazorpayPayments gateway;
    private final BillingRefunds refunds;

    SubscriptionController(SubscriptionService subscriptions, InvoicePdfRenderer invoices, RazorpayPayments gateway,
            BillingRefunds refunds) {
        this.refunds = refunds;
        this.subscriptions = subscriptions;
        this.invoices = invoices;
        this.gateway = gateway;
    }

    /** Any member may see where the organisation stands, so that the app can warn before it turns read-only. */
    @GetMapping
    @PreAuthorize("isAuthenticated()")
    public ApiResponse<SubscriptionResponse> current() {
        return ApiResponse.ok(subscriptions.current());
    }

    @GetMapping("/plans")
    public ApiResponse<List<PlanResponse>> plans() {
        return ApiResponse.ok(subscriptions.activePlans());
    }

    @PostMapping("/plan")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<InvoiceResponse> requestPlan(@Valid @RequestBody ChangePlanRequest request) {
        return ApiResponse.ok(subscriptions.requestPlan(request));
    }

    /** Whether the organisation can use a promotion code, and on which plans: before choosing one. */
    @GetMapping("/promotions/{code}")
    public ApiResponse<PromotionOffer> promotion(@PathVariable @jakarta.validation.constraints.Size(max = 40) String code,
            @RequestParam(required = false) Subscription.Cycle cycle) {
        return ApiResponse.ok(subscriptions.promotion(code, cycle));
    }

    @PostMapping("/cancel")
    public ApiResponse<SubscriptionResponse> cancel() {
        return ApiResponse.ok(subscriptions.cancel());
    }

    @PostMapping("/resume")
    public ApiResponse<SubscriptionResponse> resume() {
        return ApiResponse.ok(subscriptions.resume());
    }

    @GetMapping("/invoices")
    public ApiResponse<List<InvoiceResponse>> invoices() {
        return ApiResponse.ok(subscriptions.invoices());
    }

    @GetMapping("/payments")
    public ApiResponse<List<PaymentResponse>> payments() {
        return ApiResponse.ok(subscriptions.payments());
    }

    @GetMapping("/payment-gateway")
    public ApiResponse<PaymentGateway> paymentGateway() {
        return ApiResponse.ok(gateway.gateway());
    }

    @PostMapping("/invoices/{id}/checkout")
    public ApiResponse<CheckoutResponse> checkout(@PathVariable UUID id) {
        return ApiResponse.ok(gateway.checkout(id));
    }

    /** Asks the gateway what happened. Nothing the browser says about the payment is taken into account. */
    @PostMapping("/gateway-orders/{orderId}/confirm")
    public ApiResponse<OrderConfirmation> confirm(@PathVariable String orderId) {
        return ApiResponse.ok(new OrderConfirmation(gateway.confirm(orderId).name()));
    }

    @GetMapping("/credit-notes")
    public ApiResponse<List<CreditNoteResponse>> creditNotes() {
        return ApiResponse.ok(refunds.list());
    }

    @GetMapping("/credit-notes/{id}/pdf")
    public ResponseEntity<byte[]> creditNotePdf(@PathVariable UUID id) {
        BillingRefunds.Pdf pdf = refunds.pdf(id);
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(pdf.fileName()).build().toString())
                .body(pdf.content());
    }

    @GetMapping("/invoices/{id}/pdf")
    public ResponseEntity<byte[]> invoicePdf(@PathVariable UUID id) {
        SubscriptionInvoice invoice = subscriptions.invoice(id);
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(invoice.getInvoiceNumber() + ".pdf").build().toString())
                .body(invoices.render(invoice));
    }
}
