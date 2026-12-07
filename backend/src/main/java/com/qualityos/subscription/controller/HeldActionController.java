package com.qualityos.subscription.controller;

import com.qualityos.common.response.ApiResponse;
import com.qualityos.common.security.Permissions.Require;
import com.qualityos.subscription.service.HeldActions;
import com.qualityos.subscription.service.HeldActions.HeldAction;
import com.qualityos.subscription.service.HeldActions.RefundLimit;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Refunds, credit notes and plan changes waiting for a second person, and the refund limit above which they wait. */
@RestController
@RequestMapping("/api/v1/platform")
class HeldActionController {

    record RefundLimitRequest(
            @NotNull Long version,
            @NotNull @DecimalMin("0") @Digits(integer = 10, fraction = 2) BigDecimal amount,
            @NotBlank @Size(max = 500) String reason) {
    }

    private final HeldActions held;

    HeldActionController(HeldActions held) {
        this.held = held;
    }

    /** An organisation's; without one, those of plans. Newest first. */
    @GetMapping("/held-actions")
    @PreAuthorize(Require.PLATFORM_BILLING_VIEW)
    public ApiResponse<List<HeldAction>> list(@RequestParam(required = false) UUID tenantId) {
        return ApiResponse.ok(held.list(tenantId));
    }

    @GetMapping("/refund-limit")
    @PreAuthorize(Require.PLATFORM_BILLING_VIEW)
    public ApiResponse<RefundLimit> refundLimit() {
        return ApiResponse.ok(held.refundLimit());
    }

    /** Only a Super Admin; the database refuses anyone else. */
    @PutMapping("/refund-limit")
    @PreAuthorize(Require.PLATFORM_BILLING_MANAGE)
    public ApiResponse<RefundLimit> setRefundLimit(@Valid @RequestBody RefundLimitRequest request,
            HttpServletRequest http) {
        return ApiResponse.ok(held.setRefundLimit(request.version(), request.amount(), request.reason(),
                http.getRemoteAddr()));
    }
}
