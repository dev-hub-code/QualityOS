package com.qualityos.controlcenter.controller;

import com.qualityos.common.response.ApiResponse;
import com.qualityos.common.security.Permissions.Require;
import com.qualityos.controlcenter.dto.PerformanceDtos.Overview;
import com.qualityos.controlcenter.dto.PerformanceDtos.Scorecard;
import com.qualityos.controlcenter.dto.PerformanceDtos.Target;
import com.qualityos.controlcenter.dto.PerformanceDtos.TargetRequest;
import com.qualityos.controlcenter.service.PerformanceService;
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

/**
 * Department performance. Open to every operator; each sees only the departments and teams their roles reach
 * ({@code CC_PERFORMANCE_VIEW}, {@code CC_PERFORMANCE_MANAGE}) and, with {@code CC_PERFORMANCE_OWN}, their own.
 */
@RestController
@RequestMapping("/api/v1/control-center/performance")
@Tag(name = "Control Center department performance")
@Validated
class PerformanceController {

    private final PerformanceService performance;

    PerformanceController(PerformanceService performance) {
        this.performance = performance;
    }

    @GetMapping
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<Overview> overview() {
        return ApiResponse.ok(performance.overview());
    }

    @GetMapping("/departments/{departmentId}")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<Scorecard> scorecard(@PathVariable UUID departmentId,
            @RequestParam(required = false) UUID teamId,
            @RequestParam(defaultValue = "12") @Min(1) @Max(12) int months) {
        return ApiResponse.ok(performance.scorecard(departmentId, teamId, months));
    }

    @GetMapping("/departments/{departmentId}/targets")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<List<Target>> targets(@PathVariable UUID departmentId) {
        return ApiResponse.ok(performance.targets(departmentId));
    }

    @PutMapping("/departments/{departmentId}/targets")
    @PreAuthorize(Require.CC_PERFORMANCE_MANAGE)
    public ApiResponse<List<Target>> setTarget(@PathVariable UUID departmentId, @Valid @RequestBody TargetRequest request,
            HttpServletRequest http) {
        return ApiResponse.ok(performance.setTarget(departmentId, request, http.getRemoteAddr()));
    }
}
