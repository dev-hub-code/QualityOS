package com.qualityos.controlcenter.controller;

import com.qualityos.common.response.ApiResponse;
import com.qualityos.common.response.PageResponse;
import com.qualityos.common.security.Permissions.Require;
import com.qualityos.controlcenter.dto.AccessDtos.AuditEvent;
import com.qualityos.controlcenter.dto.AccessDtos.ChangeRoleRequest;
import com.qualityos.controlcenter.dto.AccessDtos.CreateRoleRequest;
import com.qualityos.controlcenter.dto.AccessDtos.PermissionEntry;
import com.qualityos.controlcenter.dto.AccessDtos.RoleEntry;
import com.qualityos.controlcenter.service.AccessService;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/control-center")
@Tag(name = "Control Center access")
@Validated
class AccessController {

    private final AccessService access;

    AccessController(AccessService access) {
        this.access = access;
    }

    /** Also for whoever gives roles, who has to choose one. */
    @GetMapping("/roles")
    @PreAuthorize(Require.CC_ROLE_LIST)
    public ApiResponse<List<RoleEntry>> roles() {
        return ApiResponse.ok(access.roles());
    }

    @PostMapping("/roles")
    @PreAuthorize(Require.CC_ROLE_MANAGE)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<RoleEntry> create(@Valid @RequestBody CreateRoleRequest request, HttpServletRequest http) {
        return ApiResponse.ok(access.create(request, http.getRemoteAddr()));
    }

    @PutMapping("/roles/{id}")
    @PreAuthorize(Require.CC_ROLE_MANAGE)
    public ApiResponse<RoleEntry> change(
            @PathVariable UUID id, @Valid @RequestBody ChangeRoleRequest request, HttpServletRequest http) {
        return ApiResponse.ok(access.change(id, request, http.getRemoteAddr()));
    }

    @GetMapping("/permissions")
    @PreAuthorize(Require.CC_ROLE_LIST)
    public ApiResponse<List<PermissionEntry>> permissions() {
        return ApiResponse.ok(access.permissions());
    }

    @GetMapping("/audit-logs")
    @PreAuthorize(Require.PLATFORM_AUDIT_VIEW)
    public ApiResponse<PageResponse<AuditEvent>> auditLog(
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(access.auditLog(page, size));
    }
}
