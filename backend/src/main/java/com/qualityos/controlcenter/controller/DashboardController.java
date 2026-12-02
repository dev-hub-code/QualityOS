package com.qualityos.controlcenter.controller;

import com.qualityos.common.response.ApiResponse;
import com.qualityos.common.security.Permissions.Require;
import com.qualityos.controlcenter.dto.DashboardDtos.Overview;
import com.qualityos.controlcenter.service.DashboardService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/control-center")
@Tag(name = "Control Center dashboard")
class DashboardController {

    private final DashboardService dashboard;

    DashboardController(DashboardService dashboard) {
        this.dashboard = dashboard;
    }

    /** For every operator. Each part is there only for someone who may read what it counts everywhere. */
    @GetMapping("/dashboard")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    @Operation(summary = "The Control Center's first page: real figures, only those the reader may see")
    public ApiResponse<Overview> dashboard() {
        return ApiResponse.ok(dashboard.overview());
    }
}
