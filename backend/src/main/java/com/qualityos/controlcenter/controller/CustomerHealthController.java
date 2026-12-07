package com.qualityos.controlcenter.controller;

import com.qualityos.common.response.ApiResponse;
import com.qualityos.common.security.Permissions.Require;
import com.qualityos.controlcenter.dto.CustomerHealthDtos.Choice;
import com.qualityos.controlcenter.dto.CustomerHealthDtos.FollowUpRequest;
import com.qualityos.controlcenter.dto.CustomerHealthDtos.Health;
import com.qualityos.controlcenter.dto.CustomerHealthDtos.HealthList;
import com.qualityos.controlcenter.service.CustomerHealthService;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Customer health: read by whoever sees customers; followed up by customer managers. */
@RestController
@RequestMapping("/api/v1/platform/customer-health")
@Tag(name = "Control Center customer health")
@Validated
class CustomerHealthController {

    private final CustomerHealthService health;

    CustomerHealthController(CustomerHealthService health) {
        this.health = health;
    }

    @GetMapping
    @PreAuthorize(Require.PLATFORM_CUSTOMER_VIEW)
    public ApiResponse<HealthList> list(
            @RequestParam(required = false) String level,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String followUp,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(health.page(level, q, followUp, page, size));
    }

    @GetMapping("/follow-up-choices")
    @PreAuthorize(Require.PLATFORM_CUSTOMER_MANAGE)
    public ApiResponse<List<Choice>> choices() {
        return ApiResponse.ok(health.choices());
    }

    @GetMapping("/{tenantId}")
    @PreAuthorize(Require.PLATFORM_CUSTOMER_VIEW)
    public ApiResponse<Health> one(@PathVariable UUID tenantId) {
        return ApiResponse.ok(health.of(tenantId));
    }

    @PutMapping("/{tenantId}/follow-up")
    @PreAuthorize(Require.PLATFORM_CUSTOMER_MANAGE)
    public ApiResponse<Health> followUp(@PathVariable UUID tenantId, @Valid @RequestBody FollowUpRequest request,
            HttpServletRequest http) {
        return ApiResponse.ok(health.followUp(tenantId, request, http.getRemoteAddr()));
    }
}
