package com.qualityos.traceability.controller;

import com.qualityos.quality.dto.QualityDtos.NcrOutcome;
import com.qualityos.traceability.dto.TraceabilityDtos.CreateComplaintRequest;
import com.qualityos.traceability.service.CustomerComplaintService;
import com.qualityos.common.response.ApiResponse;
import com.qualityos.common.response.PageResponse;
import com.qualityos.common.response.Pages;
import com.qualityos.common.security.Permissions.Require;
import com.qualityos.traceability.dto.TraceabilityDtos.ConfirmShipmentRequest;
import com.qualityos.traceability.dto.TraceabilityDtos.CreateDispatchRequest;
import com.qualityos.traceability.dto.TraceabilityDtos.CreateReversalRequest;
import com.qualityos.traceability.dto.TraceabilityDtos.CustomerResponse;
import com.qualityos.traceability.dto.TraceabilityDtos.DispatchResponse;
import com.qualityos.traceability.dto.TraceabilityDtos.ReceiveReturnRequest;
import com.qualityos.traceability.dto.TraceabilityDtos.ReversalSummary;
import com.qualityos.traceability.dto.TraceabilityDtos.ReversalView;
import com.qualityos.traceability.dto.TraceabilityDtos.ReverseRequest;
import com.qualityos.traceability.dto.TraceabilityDtos.SaveCustomerRequest;
import com.qualityos.traceability.service.DispatchReturnService;
import com.qualityos.traceability.service.DispatchService;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.Authentication;
import java.util.stream.Collectors;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Customers and dispatch")
public class DispatchController {

    private static final Set<String> SORTABLE = Set.of("dispatchNumber", "dispatchedOn", "createdAt");

    private final DispatchService dispatches;
    private final DispatchReturnService returns;
    private final CustomerComplaintService complaints;

    DispatchController(DispatchService dispatches, DispatchReturnService returns, CustomerComplaintService complaints) {
        this.dispatches = dispatches;
        this.returns = returns;
        this.complaints = complaints;
    }

    /** Raises an NCR, so it takes the right to raise one as well as to see the dispatch. */
    @PostMapping("/dispatches/{id}/complaints")
    @PreAuthorize(Require.TRACEABILITY_VIEW + " and " + Require.NCR_CREATE)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<NcrOutcome> complain(@PathVariable UUID id, @Valid @RequestBody CreateComplaintRequest request) {
        return ApiResponse.ok(complaints.complain(id, request));
    }

    @GetMapping("/dispatches/{id}/complaints")
    @PreAuthorize(Require.TRACEABILITY_VIEW)
    public ApiResponse<List<NcrOutcome>> complaints(@PathVariable UUID id) {
        return ApiResponse.ok(complaints.forDispatch(id));
    }

    @GetMapping("/customers")
    @PreAuthorize(Require.TRACEABILITY_VIEW)
    public ApiResponse<List<CustomerResponse>> customers() {
        return ApiResponse.ok(dispatches.customers());
    }

    @GetMapping("/customers/{id}")
    @PreAuthorize(Require.TRACEABILITY_VIEW)
    public ApiResponse<CustomerResponse> customer(@PathVariable UUID id) {
        return ApiResponse.ok(dispatches.customer(id));
    }

    @PostMapping("/customers")
    @PreAuthorize(Require.TRACEABILITY_MANAGE)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<CustomerResponse> addCustomer(@Valid @RequestBody SaveCustomerRequest request) {
        return ApiResponse.ok(dispatches.addCustomer(request));
    }

    @DeleteMapping("/customers/{id}")
    @PreAuthorize(Require.TRACEABILITY_MANAGE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void archiveCustomer(@PathVariable UUID id) {
        dispatches.archiveCustomer(id);
    }

    @GetMapping("/dispatches")
    @PreAuthorize(Require.TRACEABILITY_VIEW)
    public ApiResponse<PageResponse<DispatchResponse>> list(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) UUID customerId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size,
            @RequestParam(required = false) String sort) {
        return ApiResponse.ok(dispatches.list(q, customerId, Pages.of(page, size, sort, SORTABLE, "dispatchNumber")));
    }

    @GetMapping("/dispatches/{id}")
    @PreAuthorize(Require.TRACEABILITY_VIEW)
    public ApiResponse<DispatchResponse> dispatch(@PathVariable UUID id) {
        return ApiResponse.ok(dispatches.get(id));
    }

    @PostMapping("/dispatches")
    @PreAuthorize(Require.TRACEABILITY_MANAGE)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<DispatchResponse> create(
            @Valid @RequestBody CreateDispatchRequest request, Authentication caller) {
        Set<String> permissions = caller.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority).collect(Collectors.toSet());
        return ApiResponse.ok(dispatches.create(request, permissions));
    }

    @PostMapping("/dispatches/{id}/reverse")
    @PreAuthorize(Require.TRACEABILITY_MANAGE)
    public ApiResponse<DispatchResponse> reverse(
            @PathVariable UUID id, @Valid @RequestBody ReverseRequest request, Authentication caller) {
        return ApiResponse.ok(dispatches.reverse(id, request.reason(), caller.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority).collect(Collectors.toSet())));
    }

    @PostMapping("/dispatches/{id}/shipment")
    @PreAuthorize(Require.TRACEABILITY_MANAGE)
    public ApiResponse<DispatchResponse> confirmShipment(
            @PathVariable UUID id, @Valid @RequestBody ConfirmShipmentRequest request) {
        return ApiResponse.ok(dispatches.confirmShipment(id, request));
    }

    @PostMapping("/dispatches/{id}/reversals")
    @PreAuthorize(Require.TRACEABILITY_MANAGE)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<ReversalView> recordReturn(
            @PathVariable UUID id, @Valid @RequestBody CreateReversalRequest request) {
        return ApiResponse.ok(returns.create(id, request));
    }

    @GetMapping("/dispatches/{id}/reversals")
    @PreAuthorize(Require.TRACEABILITY_VIEW)
    public ApiResponse<List<ReversalView>> reversals(@PathVariable UUID id) {
        return ApiResponse.ok(returns.forDispatch(id));
    }

    @GetMapping("/dispatches/{id}/reversal-summary")
    @PreAuthorize(Require.TRACEABILITY_VIEW)
    public ApiResponse<ReversalSummary> reversalSummary(@PathVariable UUID id) {
        return ApiResponse.ok(returns.summary(id));
    }

    @GetMapping("/dispatch-reversals")
    @PreAuthorize(Require.TRACEABILITY_VIEW)
    public ApiResponse<PageResponse<ReversalView>> allReversals(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size) {
        return ApiResponse.ok(returns.list(Pages.of(page, size, null, Set.of("createdAt"), "createdAt")));
    }

    @PostMapping("/dispatch-reversals/{id}/receive")
    @PreAuthorize(Require.TRACEABILITY_MANAGE)
    public ApiResponse<ReversalView> receiveReturn(
            @PathVariable UUID id, @Valid @RequestBody ReceiveReturnRequest request) {
        return ApiResponse.ok(returns.receive(id, request.receivedOn()));
    }

    @PostMapping("/dispatch-reversals/{id}/cancel")
    @PreAuthorize(Require.TRACEABILITY_MANAGE)
    public ApiResponse<ReversalView> cancelReturn(@PathVariable UUID id) {
        return ApiResponse.ok(returns.cancel(id));
    }

    /** For the inspection queue: received returns whose goods still wait for their inspection. */
    @GetMapping("/dispatch-reversals/awaiting-inspection")
    @PreAuthorize(Require.INSPECTION_CREATE)
    public ApiResponse<List<ReversalView>> returnsAwaitingInspection() {
        return ApiResponse.ok(returns.awaitingInspection());
    }

    @GetMapping("/dispatch-reversals/{id}")
    @PreAuthorize(Require.TRACEABILITY_VIEW)
    public ApiResponse<ReversalView> reversal(@PathVariable UUID id) {
        return ApiResponse.ok(returns.get(id));
    }
}
