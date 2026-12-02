package com.qualityos.controlcenter.controller;

import com.qualityos.common.response.ApiResponse;
import com.qualityos.common.response.PageResponse;
import com.qualityos.common.security.Permissions.Require;
import com.qualityos.controlcenter.dto.SecurityDtos.AccessReview;
import com.qualityos.controlcenter.dto.SecurityDtos.AccessReviewDetail;
import com.qualityos.controlcenter.dto.SecurityDtos.ChangeIncidentRequest;
import com.qualityos.controlcenter.dto.SecurityDtos.ChangeVulnerabilityRequest;
import com.qualityos.controlcenter.dto.SecurityDtos.DecideItemRequest;
import com.qualityos.controlcenter.dto.SecurityDtos.Incident;
import com.qualityos.controlcenter.dto.SecurityDtos.IncidentDetail;
import com.qualityos.controlcenter.dto.SecurityDtos.NoteRequest;
import com.qualityos.controlcenter.dto.SecurityDtos.OwnerRequest;
import com.qualityos.controlcenter.dto.SecurityDtos.Policy;
import com.qualityos.controlcenter.dto.SecurityDtos.PolicyRequest;
import com.qualityos.controlcenter.dto.SecurityDtos.RecordVulnerabilityRequest;
import com.qualityos.controlcenter.dto.SecurityDtos.ReportIncidentRequest;
import com.qualityos.controlcenter.dto.SecurityDtos.RiskExceptionAsked;
import com.qualityos.controlcenter.dto.SecurityDtos.RiskExceptionRequest;
import com.qualityos.controlcenter.dto.SecurityDtos.SecurityPerson;
import com.qualityos.controlcenter.dto.SecurityDtos.StartReviewRequest;
import com.qualityos.controlcenter.dto.SecurityDtos.Vulnerability;
import com.qualityos.controlcenter.dto.SecurityDtos.VulnerabilityDetail;
import com.qualityos.controlcenter.service.SecurityService;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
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

/**
 * Security. Anyone in the Control Center reports an incident and follows their own; vulnerabilities and access reviews
 * are security's.
 */
@RestController
@RequestMapping("/api/v1/control-center/security")
@Tag(name = "Control Center security")
@Validated
class SecurityController {

    private final SecurityService security;

    SecurityController(SecurityService security) {
        this.security = security;
    }

    @GetMapping("/people")
    @PreAuthorize(Require.CC_SECURITY_WORK)
    public ApiResponse<List<SecurityPerson>> people() {
        return ApiResponse.ok(security.people());
    }

    // Incidents

    @GetMapping("/incidents")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<PageResponse<Incident>> incidents(
            @RequestParam(defaultValue = "OPEN") @Pattern(regexp = "MINE|OPEN|ALL") String view,
            @RequestParam(required = false) @Pattern(regexp = "OPEN|INVESTIGATING|CONTAINED|RESOLVED|CLOSED") String status,
            @RequestParam(required = false) @Pattern(regexp = "SEV1|SEV2|SEV3|SEV4") String severity,
            @RequestParam(required = false) @Size(max = 200) String search,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(security.incidents(view, status, severity, search, page, size));
    }

    @PostMapping("/incidents")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<IncidentDetail> report(@Valid @RequestBody ReportIncidentRequest request) {
        return ApiResponse.ok(security.report(request));
    }

    @GetMapping("/incidents/{id}")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<IncidentDetail> incident(@PathVariable UUID id) {
        return ApiResponse.ok(security.incident(id));
    }

    @PutMapping("/incidents/{id}")
    @PreAuthorize(Require.CC_SECURITY_WORK)
    public ApiResponse<IncidentDetail> change(@PathVariable UUID id, @Valid @RequestBody ChangeIncidentRequest request) {
        return ApiResponse.ok(security.change(id, request));
    }

    @PostMapping("/incidents/{id}/notes")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<IncidentDetail> note(@PathVariable UUID id, @Valid @RequestBody NoteRequest request) {
        return ApiResponse.ok(security.note(id, request.body()));
    }

    @PutMapping("/incidents/{id}/owner")
    @PreAuthorize(Require.CC_SECURITY_WORK)
    public ApiResponse<IncidentDetail> assignIncident(@PathVariable UUID id, @RequestBody OwnerRequest request) {
        return ApiResponse.ok(security.assignIncident(id, request.ownerId()));
    }

    // Vulnerabilities

    @GetMapping("/vulnerabilities")
    @PreAuthorize(Require.CC_SECURITY_READ)
    public ApiResponse<PageResponse<Vulnerability>> vulnerabilities(
            @RequestParam(defaultValue = "OPEN") @Pattern(regexp = "MINE|OPEN|OVERDUE|ALL") String view,
            @RequestParam(required = false) @Pattern(regexp = "CRITICAL|HIGH|MEDIUM|LOW") String severity,
            @RequestParam(required = false) @Size(max = 200) String search,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(security.vulnerabilities(view, severity, search, page, size));
    }

    @PostMapping("/vulnerabilities")
    @PreAuthorize(Require.CC_SECURITY_WORK)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<VulnerabilityDetail> record(@Valid @RequestBody RecordVulnerabilityRequest request) {
        return ApiResponse.ok(security.record(request));
    }

    @GetMapping("/vulnerabilities/{id}")
    @PreAuthorize(Require.CC_SECURITY_READ)
    public ApiResponse<VulnerabilityDetail> vulnerability(@PathVariable UUID id) {
        return ApiResponse.ok(security.vulnerability(id));
    }

    @PutMapping("/vulnerabilities/{id}")
    @PreAuthorize(Require.CC_SECURITY_WORK)
    public ApiResponse<VulnerabilityDetail> change(@PathVariable UUID id,
            @Valid @RequestBody ChangeVulnerabilityRequest request) {
        return ApiResponse.ok(security.change(id, request));
    }

    @PutMapping("/vulnerabilities/{id}/owner")
    @PreAuthorize(Require.CC_SECURITY_WORK)
    public ApiResponse<VulnerabilityDetail> assignVulnerability(@PathVariable UUID id,
            @RequestBody OwnerRequest request) {
        return ApiResponse.ok(security.assignVulnerability(id, request.ownerId()));
    }

    /** Decided among the approvals by whoever may accept risk, never by whoever asks. */
    @PostMapping("/vulnerabilities/{id}/risk-exception")
    @PreAuthorize(Require.CC_SECURITY_WORK)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<RiskExceptionAsked> askRiskException(@PathVariable UUID id,
            @Valid @RequestBody RiskExceptionRequest request) {
        return ApiResponse.ok(security.askRiskException(id, request));
    }

    @GetMapping("/policies")
    @PreAuthorize(Require.CC_SECURITY_READ)
    public ApiResponse<List<Policy>> policies() {
        return ApiResponse.ok(security.policies());
    }

    @PutMapping("/policies/{severity}")
    @PreAuthorize(Require.CC_SECURITY_POLICY_MANAGE)
    public ApiResponse<List<Policy>> policy(@PathVariable @Pattern(regexp = "CRITICAL|HIGH|MEDIUM|LOW") String severity,
            @Valid @RequestBody PolicyRequest request, HttpServletRequest http) {
        return ApiResponse.ok(security.policy(severity, request, http.getRemoteAddr()));
    }

    // Access reviews

    @GetMapping("/access-reviews")
    @PreAuthorize(Require.CC_ACCESS_REVIEW_READ)
    public ApiResponse<List<AccessReview>> reviews() {
        return ApiResponse.ok(security.reviews());
    }

    @PostMapping("/access-reviews")
    @PreAuthorize(Require.CC_ACCESS_REVIEW_MANAGE)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<AccessReviewDetail> start(@Valid @RequestBody StartReviewRequest request) {
        return ApiResponse.ok(security.start(request));
    }

    @GetMapping("/access-reviews/{id}")
    @PreAuthorize(Require.CC_ACCESS_REVIEW_READ)
    public ApiResponse<AccessReviewDetail> review(@PathVariable UUID id) {
        return ApiResponse.ok(security.review(id));
    }

    @PostMapping("/access-reviews/items/{itemId}/decision")
    @PreAuthorize(Require.CC_ACCESS_REVIEW)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void decide(@PathVariable UUID itemId, @Valid @RequestBody DecideItemRequest request,
            HttpServletRequest http) {
        security.decide(itemId, request, http.getRemoteAddr());
    }

    @PostMapping("/access-reviews/{id}/close")
    @PreAuthorize(Require.CC_ACCESS_REVIEW_MANAGE)
    public ApiResponse<AccessReviewDetail> close(@PathVariable UUID id) {
        return ApiResponse.ok(security.close(id));
    }
}
