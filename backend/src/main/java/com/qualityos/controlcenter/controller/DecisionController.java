package com.qualityos.controlcenter.controller;

import com.qualityos.common.response.ApiResponse;
import com.qualityos.common.response.PageResponse;
import com.qualityos.common.security.Permissions.Require;
import com.qualityos.controlcenter.dto.DecisionDtos.Approval;
import com.qualityos.controlcenter.dto.DecisionDtos.ApprovalEntry;
import com.qualityos.controlcenter.dto.DecisionDtos.ApprovalEscalation;
import com.qualityos.controlcenter.dto.DecisionDtos.ApprovalRule;
import com.qualityos.controlcenter.dto.DecisionDtos.ApproverPermission;
import com.qualityos.controlcenter.dto.DecisionDtos.ChangeApprovalRuleRequest;
import com.qualityos.controlcenter.dto.DecisionDtos.ChangeEscalationRuleRequest;
import com.qualityos.controlcenter.dto.DecisionDtos.CreateApprovalRequest;
import com.qualityos.controlcenter.dto.DecisionDtos.CreateApprovalRuleRequest;
import com.qualityos.controlcenter.dto.DecisionDtos.CreateEscalationRuleRequest;
import com.qualityos.controlcenter.dto.DecisionDtos.DecideRequest;
import com.qualityos.controlcenter.dto.DecisionDtos.Escalation;
import com.qualityos.controlcenter.dto.DecisionDtos.EscalationRule;
import com.qualityos.controlcenter.dto.DecisionDtos.WithdrawRequest;
import com.qualityos.controlcenter.service.DecisionService;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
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
 * Whoever asked, whoever may decide and whoever something was escalated to each reach a request, so reading and deciding
 * ask only for an operator: which requests they reach, and what they may do with each, is the database's to decide.
 */
@RestController
@RequestMapping("/api/v1/control-center")
@Tag(name = "Control Center decisions")
@Validated
class DecisionController {

    private final DecisionService decisions;

    DecisionController(DecisionService decisions) {
        this.decisions = decisions;
    }

    @GetMapping("/approvals")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<PageResponse<ApprovalEntry>> approvals(
            @RequestParam(required = false) @Pattern(regexp = "MINE|DECIDE|ALL") String view,
            @RequestParam(name = "q", required = false) String search,
            @RequestParam(required = false) @Pattern(regexp = "PENDING|APPROVED|REJECTED|WITHDRAWN") String status,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(decisions.approvals(view, search, status, page, size));
    }

    @PostMapping("/approvals")
    @PreAuthorize(Require.CC_APPROVAL_REQUEST)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Approval> ask(@Valid @RequestBody CreateApprovalRequest request) {
        return ApiResponse.ok(decisions.create(request));
    }

    @GetMapping("/approvals/{id}")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<Approval> approval(@PathVariable UUID id) {
        return ApiResponse.ok(decisions.approval(id));
    }

    @PostMapping("/approvals/{id}/decision")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<Approval> decide(@PathVariable UUID id, @Valid @RequestBody DecideRequest request) {
        return ApiResponse.ok(decisions.decide(id, request.decision(), request.note()));
    }

    @PostMapping("/approvals/{id}/withdraw")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<Approval> withdraw(@PathVariable UUID id, @Valid @RequestBody WithdrawRequest request) {
        return ApiResponse.ok(decisions.withdraw(id, request.note()));
    }

    /** Which rules there are, for whoever asks: a rule says only what a request needs. */
    @GetMapping("/approval-rules")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<List<ApprovalRule>> approvalRules() {
        return ApiResponse.ok(decisions.approvalRules());
    }

    @GetMapping("/approval-rules/permissions")
    @PreAuthorize(Require.CC_DECISION_RULE_MANAGE)
    public ApiResponse<List<ApproverPermission>> approverPermissions() {
        return ApiResponse.ok(decisions.approverPermissions());
    }

    @PostMapping("/approval-rules")
    @PreAuthorize(Require.CC_DECISION_RULE_MANAGE)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<ApprovalRule> createApprovalRule(
            @Valid @RequestBody CreateApprovalRuleRequest request, HttpServletRequest http) {
        return ApiResponse.ok(decisions.create(request, http.getRemoteAddr()));
    }

    @PutMapping("/approval-rules/{id}")
    @PreAuthorize(Require.CC_DECISION_RULE_MANAGE)
    public ApiResponse<ApprovalRule> changeApprovalRule(
            @PathVariable UUID id, @Valid @RequestBody ChangeApprovalRuleRequest request, HttpServletRequest http) {
        return ApiResponse.ok(decisions.change(id, request, http.getRemoteAddr()));
    }

    @GetMapping("/escalation-rules")
    @PreAuthorize(Require.CC_DECISION_RULE_MANAGE)
    public ApiResponse<List<EscalationRule>> escalationRules() {
        return ApiResponse.ok(decisions.escalationRules());
    }

    @PostMapping("/escalation-rules")
    @PreAuthorize(Require.CC_DECISION_RULE_MANAGE)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<EscalationRule> createEscalationRule(
            @Valid @RequestBody CreateEscalationRuleRequest request, HttpServletRequest http) {
        return ApiResponse.ok(decisions.create(request, http.getRemoteAddr()));
    }

    @PutMapping("/escalation-rules/{id}")
    @PreAuthorize(Require.CC_DECISION_RULE_MANAGE)
    public ApiResponse<EscalationRule> changeEscalationRule(
            @PathVariable UUID id, @Valid @RequestBody ChangeEscalationRuleRequest request, HttpServletRequest http) {
        return ApiResponse.ok(decisions.change(id, request, http.getRemoteAddr()));
    }

    /** MINE, escalated to the caller, for every operator; ALL for whoever manages the rules, which the database checks. */
    @GetMapping("/escalations")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<PageResponse<Escalation>> escalations(
            @RequestParam(defaultValue = "MINE") @Pattern(regexp = "MINE|ALL") String view,
            @RequestParam(defaultValue = "false") boolean open,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(decisions.escalations(view, open, page, size));
    }

    @PostMapping("/escalations/{id}/acknowledge")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void acknowledge(@PathVariable UUID id) {
        decisions.acknowledge(id);
    }

    @GetMapping("/tasks/{id}/escalations")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<List<ApprovalEscalation>> taskEscalations(@PathVariable UUID id) {
        return ApiResponse.ok(decisions.taskEscalations(id));
    }
}
