package com.qualityos.controlcenter.controller;

import com.qualityos.common.response.ApiResponse;
import com.qualityos.common.response.PageResponse;
import com.qualityos.common.security.Permissions.Require;
import com.qualityos.controlcenter.dto.SalesDtos.Activity;
import com.qualityos.controlcenter.dto.SalesDtos.ActivityRequest;
import com.qualityos.controlcenter.dto.SalesDtos.ChangeLeadRequest;
import com.qualityos.controlcenter.dto.SalesDtos.ChangeOpportunityRequest;
import com.qualityos.controlcenter.dto.SalesDtos.ConvertLeadRequest;
import com.qualityos.controlcenter.dto.SalesDtos.CreateLeadRequest;
import com.qualityos.controlcenter.dto.SalesDtos.CreateOpportunityRequest;
import com.qualityos.controlcenter.dto.SalesDtos.DiscountLimit;
import com.qualityos.controlcenter.dto.SalesDtos.DiscountLimitRequest;
import com.qualityos.controlcenter.dto.SalesDtos.StageWeight;
import com.qualityos.controlcenter.dto.SalesDtos.StageWeightRequest;
import com.qualityos.controlcenter.dto.SalesDtos.Lead;
import com.qualityos.controlcenter.dto.SalesDtos.Opportunity;
import com.qualityos.controlcenter.dto.SalesDtos.OwnerRequest;
import com.qualityos.controlcenter.dto.SalesDtos.Plan;
import com.qualityos.controlcenter.dto.SalesDtos.Proposal;
import com.qualityos.controlcenter.dto.SalesDtos.ProposalRequest;
import com.qualityos.controlcenter.dto.SalesDtos.ProposalStatusRequest;
import com.qualityos.controlcenter.dto.SalesDtos.SalesPerson;
import com.qualityos.controlcenter.dto.SalesDtos.Stage;
import com.qualityos.controlcenter.dto.SalesDtos.VersionRequest;
import com.qualityos.controlcenter.service.SalesService;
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

/** Sales: leads, deals, activities and proposals. Who sees and changes what is the database's to say. */
@RestController
@RequestMapping("/api/v1/control-center/sales")
@Tag(name = "Control Center sales")
@Validated
class SalesController {

    private final SalesService sales;

    SalesController(SalesService sales) {
        this.sales = sales;
    }

    @GetMapping("/leads")
    @PreAuthorize(Require.CC_SALES_READ)
    public ApiResponse<PageResponse<Lead>> leads(
            @RequestParam(defaultValue = "MINE") @Pattern(regexp = "MINE|ALL") String view,
            @RequestParam(required = false) @Pattern(regexp = "NEW|CONTACTED|QUALIFIED|DISQUALIFIED|CONVERTED") String status,
            @RequestParam(required = false) @Size(max = 200) String search,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(sales.leads(view, status, search, page, size));
    }

    @PostMapping("/leads")
    @PreAuthorize(Require.CC_SALES_WORK)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Lead> createLead(@Valid @RequestBody CreateLeadRequest request) {
        return ApiResponse.ok(sales.create(request));
    }

    @GetMapping("/leads/{id}")
    @PreAuthorize(Require.CC_SALES_READ)
    public ApiResponse<Lead> lead(@PathVariable UUID id) {
        return ApiResponse.ok(sales.lead(id));
    }

    @PutMapping("/leads/{id}")
    @PreAuthorize(Require.CC_SALES_WORK)
    public ApiResponse<Lead> changeLead(@PathVariable UUID id, @Valid @RequestBody ChangeLeadRequest request) {
        return ApiResponse.ok(sales.change(id, request));
    }

    @PostMapping("/leads/{id}/convert")
    @PreAuthorize(Require.CC_SALES_WORK)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Opportunity> convert(@PathVariable UUID id, @Valid @RequestBody ConvertLeadRequest request) {
        return ApiResponse.ok(sales.convert(id, request));
    }

    @PutMapping("/leads/{id}/owner")
    @PreAuthorize(Require.CC_SALES_MANAGE)
    public ApiResponse<Lead> reassignLead(@PathVariable UUID id, @Valid @RequestBody OwnerRequest request) {
        sales.reassign("LEAD", id, request.ownerId());
        return ApiResponse.ok(sales.lead(id));
    }

    @GetMapping("/leads/{id}/activities")
    @PreAuthorize(Require.CC_SALES_READ)
    public ApiResponse<List<Activity>> leadActivities(@PathVariable UUID id) {
        return ApiResponse.ok(sales.activities("LEAD", id));
    }

    @PostMapping("/leads/{id}/activities")
    @PreAuthorize(Require.CC_SALES_WORK)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<List<Activity>> recordOnLead(@PathVariable UUID id, @Valid @RequestBody ActivityRequest request) {
        return ApiResponse.ok(sales.record("LEAD", id, request));
    }

    @GetMapping("/opportunities")
    @PreAuthorize(Require.CC_SALES_READ)
    public ApiResponse<PageResponse<Opportunity>> opportunities(
            @RequestParam(defaultValue = "MINE") @Pattern(regexp = "MINE|ALL") String view,
            @RequestParam(required = false) @Pattern(regexp = "OPEN|PROSPECTING|DEMO|PROPOSAL|NEGOTIATION|WON|LOST") String stage,
            @RequestParam(required = false) @Size(max = 200) String search,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(sales.opportunities(view, stage, search, page, size));
    }

    @PostMapping("/opportunities")
    @PreAuthorize(Require.CC_SALES_WORK)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Opportunity> createOpportunity(@Valid @RequestBody CreateOpportunityRequest request) {
        return ApiResponse.ok(sales.create(request));
    }

    @GetMapping("/opportunities/{id}")
    @PreAuthorize(Require.CC_SALES_READ)
    public ApiResponse<Opportunity> opportunity(@PathVariable UUID id) {
        return ApiResponse.ok(sales.opportunity(id));
    }

    @PutMapping("/opportunities/{id}")
    @PreAuthorize(Require.CC_SALES_WORK)
    public ApiResponse<Opportunity> changeOpportunity(@PathVariable UUID id,
            @Valid @RequestBody ChangeOpportunityRequest request) {
        return ApiResponse.ok(sales.change(id, request));
    }

    @PutMapping("/opportunities/{id}/owner")
    @PreAuthorize(Require.CC_SALES_MANAGE)
    public ApiResponse<Opportunity> reassignOpportunity(@PathVariable UUID id, @Valid @RequestBody OwnerRequest request) {
        sales.reassign("DEAL", id, request.ownerId());
        return ApiResponse.ok(sales.opportunity(id));
    }

    @GetMapping("/opportunities/{id}/activities")
    @PreAuthorize(Require.CC_SALES_READ)
    public ApiResponse<List<Activity>> opportunityActivities(@PathVariable UUID id) {
        return ApiResponse.ok(sales.activities("DEAL", id));
    }

    @PostMapping("/opportunities/{id}/activities")
    @PreAuthorize(Require.CC_SALES_WORK)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<List<Activity>> recordOnOpportunity(@PathVariable UUID id,
            @Valid @RequestBody ActivityRequest request) {
        return ApiResponse.ok(sales.record("DEAL", id, request));
    }

    @GetMapping("/opportunities/{id}/proposals")
    @PreAuthorize(Require.CC_SALES_READ)
    public ApiResponse<List<Proposal>> proposalsOf(@PathVariable UUID id) {
        return ApiResponse.ok(sales.proposals(id));
    }

    @PostMapping("/opportunities/{id}/proposals")
    @PreAuthorize(Require.CC_SALES_WORK)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Proposal> propose(@PathVariable UUID id, @Valid @RequestBody ProposalRequest request) {
        return ApiResponse.ok(sales.propose(id, request));
    }

    @GetMapping("/pipeline")
    @PreAuthorize(Require.CC_SALES_READ)
    public ApiResponse<List<Stage>> pipeline(@RequestParam(defaultValue = "MINE") @Pattern(regexp = "MINE|ALL") String view) {
        return ApiResponse.ok(sales.pipeline(view));
    }

    @GetMapping("/people")
    @PreAuthorize(Require.CC_SALES_READ)
    public ApiResponse<List<SalesPerson>> people() {
        return ApiResponse.ok(sales.people());
    }

    @GetMapping("/plans")
    @PreAuthorize(Require.CC_SALES_WORK)
    public ApiResponse<List<Plan>> plans() {
        return ApiResponse.ok(sales.plans());
    }

    @GetMapping("/proposals/{id}")
    @PreAuthorize(Require.CC_SALES_READ)
    public ApiResponse<Proposal> proposal(@PathVariable UUID id) {
        return ApiResponse.ok(sales.proposal(id));
    }

    @PutMapping("/proposals/{id}")
    @PreAuthorize(Require.CC_SALES_WORK)
    public ApiResponse<Proposal> revise(@PathVariable UUID id, @Valid @RequestBody ProposalRequest request) {
        return ApiResponse.ok(sales.revise(id, request));
    }

    @PostMapping("/proposals/{id}/submit")
    @PreAuthorize(Require.CC_SALES_WORK)
    public ApiResponse<Proposal> submit(@PathVariable UUID id, @Valid @RequestBody VersionRequest request) {
        return ApiResponse.ok(sales.submit(id, request.version()));
    }

    @PostMapping("/proposals/{id}/status")
    @PreAuthorize(Require.CC_SALES_WORK)
    public ApiResponse<Proposal> move(@PathVariable UUID id, @Valid @RequestBody ProposalStatusRequest request) {
        return ApiResponse.ok(sales.move(id, request.version(), request.status()));
    }

    @GetMapping("/discount-limits")
    @PreAuthorize(Require.CC_DISCOUNT_LIMITS_READ)
    public ApiResponse<List<DiscountLimit>> limits() {
        return ApiResponse.ok(sales.limits());
    }

    @PutMapping("/discount-limits/{ruleId}")
    @PreAuthorize(Require.CC_DECISION_RULE_MANAGE)
    public ApiResponse<List<DiscountLimit>> changeLimit(@PathVariable UUID ruleId,
            @Valid @RequestBody DiscountLimitRequest request, HttpServletRequest http) {
        return ApiResponse.ok(sales.changeLimit(ruleId, request, http.getRemoteAddr()));
    }

    @GetMapping("/stage-weights")
    @PreAuthorize(Require.CC_SALES_READ)
    public ApiResponse<List<StageWeight>> weights() {
        return ApiResponse.ok(sales.weights());
    }

    @PutMapping("/stage-weights/{stage}")
    @PreAuthorize(Require.CC_SALES_MANAGE)
    public ApiResponse<List<StageWeight>> changeWeight(
            @PathVariable @Pattern(regexp = "PROSPECTING|DEMO|PROPOSAL|NEGOTIATION") String stage,
            @Valid @RequestBody StageWeightRequest request, HttpServletRequest http) {
        return ApiResponse.ok(sales.changeWeight(stage, request, http.getRemoteAddr()));
    }
}
