package com.qualityos.controlcenter.controller;

import com.qualityos.common.response.ApiResponse;
import com.qualityos.common.response.PageResponse;
import com.qualityos.common.security.Permissions.Require;
import com.qualityos.controlcenter.dto.AccessDtos.AuditEvent;
import com.qualityos.controlcenter.dto.AccessDtos.AuditExport;
import com.qualityos.controlcenter.dto.AccessDtos.AuditExportRequest;
import com.qualityos.controlcenter.dto.AccessDtos.AuditQuery;
import java.time.LocalDate;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import com.qualityos.controlcenter.dto.AccessDtos.CeilingDecisionRequest;
import com.qualityos.controlcenter.dto.AccessDtos.CeilingReviewItem;
import com.qualityos.controlcenter.dto.AccessDtos.PrivilegeRequest;
import com.qualityos.controlcenter.dto.AccessDtos.ChangeRoleRequest;
import com.qualityos.controlcenter.dto.AccessDtos.CreateRoleRequest;
import com.qualityos.controlcenter.dto.AccessDtos.PermissionEntry;
import com.qualityos.controlcenter.dto.AccessDtos.PrivilegedRoleItem;
import com.qualityos.controlcenter.dto.AccessDtos.RenewRequest;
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

    /** Only a Super Admin marks a role privileged; the database refuses anyone else. */
    @PutMapping("/roles/{id}/privileged")
    @PreAuthorize(Require.CC_ROLE_MANAGE)
    public ApiResponse<RoleEntry> markPrivileged(
            @PathVariable UUID id, @Valid @RequestBody PrivilegeRequest request, HttpServletRequest http) {
        return ApiResponse.ok(access.markPrivileged(id, request, http.getRemoteAddr()));
    }

    /** Privileged roles given by someone other than a Super Admin. Empty for anyone but a Super Admin. */
    @GetMapping("/roles/ceiling-review")
    @PreAuthorize(Require.CC_ROLE_LIST)
    public ApiResponse<List<CeilingReviewItem>> ceilingReview() {
        return ApiResponse.ok(access.ceilingReview());
    }

    @PostMapping("/roles/ceiling-review/{assignmentId}")
    @PreAuthorize(Require.CC_ROLE_MANAGE)
    public ApiResponse<List<CeilingReviewItem>> decideCeiling(@PathVariable UUID assignmentId,
            @Valid @RequestBody CeilingDecisionRequest request, HttpServletRequest http) {
        return ApiResponse.ok(access.decideCeiling(assignmentId, request, http.getRemoteAddr()));
    }

    /** Privileged roles held for a time, and those waiting for a second Super Admin. Empty for anyone else. */
    @GetMapping("/roles/privileged-holders")
    @PreAuthorize(Require.CC_ROLE_LIST)
    public ApiResponse<List<PrivilegedRoleItem>> privilegedRoles() {
        return ApiResponse.ok(access.privilegedRoles());
    }

    @PostMapping("/roles/privileged-holders/{assignmentId}/renew")
    @PreAuthorize(Require.CC_ROLE_MANAGE)
    public ApiResponse<List<PrivilegedRoleItem>> renew(@PathVariable UUID assignmentId,
            @Valid @RequestBody RenewRequest request, HttpServletRequest http) {
        return ApiResponse.ok(access.renew(assignmentId, request, http.getRemoteAddr()));
    }

    @GetMapping("/permissions")
    @PreAuthorize(Require.CC_ROLE_LIST)
    public ApiResponse<List<PermissionEntry>> permissions() {
        return ApiResponse.ok(access.permissions());
    }

    /** Newest first. {@code action} matches its start; {@code from} and {@code to} are days, in India time. */
    @GetMapping("/audit-logs")
    @PreAuthorize(Require.PLATFORM_AUDIT_VIEW)
    public ApiResponse<PageResponse<AuditEvent>> auditLog(
            @RequestParam(required = false) @Size(max = 200) String actor,
            @RequestParam(required = false) @Size(max = 100) String action,
            @RequestParam(required = false) @Size(max = 100) String entityType,
            @RequestParam(required = false) @Size(max = 200) String entityId,
            @RequestParam(required = false) UUID departmentId,
            @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(access.auditLog(new AuditQuery(actor, action, entityType, entityId, departmentId, from, to),
                page, size));
    }

    /** Exports what the filters find, with a reason and the password again. The file is kept for seven days. */
    @PostMapping("/audit-logs/exports")
    @PreAuthorize(Require.PLATFORM_AUDIT_VIEW)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<AuditExport> exportAuditLog(@Valid @RequestBody AuditExportRequest request,
            HttpServletRequest http) {
        return ApiResponse.ok(access.exportAuditLog(request, http.getRemoteAddr()));
    }

    @GetMapping("/audit-logs/exports")
    @PreAuthorize(Require.PLATFORM_AUDIT_VIEW)
    public ApiResponse<List<AuditExport>> auditExports() {
        return ApiResponse.ok(access.auditExports());
    }

    @GetMapping(value = "/audit-logs/exports/{id}/file", produces = "text/csv")
    @PreAuthorize(Require.PLATFORM_AUDIT_VIEW)
    public ResponseEntity<byte[]> auditExportFile(@PathVariable UUID id) {
        var file = access.auditExportFile(id);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + file.getKey() + "\"")
                .contentType(MediaType.parseMediaType("text/csv; charset=utf-8"))
                .body(file.getValue());
    }
}
