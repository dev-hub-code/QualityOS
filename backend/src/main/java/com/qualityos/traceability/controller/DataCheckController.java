package com.qualityos.traceability.controller;

import com.qualityos.common.response.ApiResponse;
import com.qualityos.common.security.Permissions.Require;
import com.qualityos.traceability.dto.TraceabilityDtos.DataCheck;
import com.qualityos.traceability.service.DataCheckService;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/data-checks")
@Tag(name = "Data checks")
public class DataCheckController {

    private final DataCheckService checks;

    DataCheckController(DataCheckService checks) {
        this.checks = checks;
    }

    @GetMapping
    @PreAuthorize(Require.TRACEABILITY_MANAGE)
    public ApiResponse<List<DataCheck>> run() {
        return ApiResponse.ok(checks.run());
    }
}
