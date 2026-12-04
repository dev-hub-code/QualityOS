package com.qualityos.controlcenter.controller;

import com.qualityos.common.response.ApiResponse;
import com.qualityos.common.response.PageResponse;
import com.qualityos.common.security.Permissions.Require;
import com.qualityos.controlcenter.dto.OrganisationDtos.ChangeDepartmentRequest;
import com.qualityos.controlcenter.dto.OrganisationDtos.ChangeEmployeeRequest;
import com.qualityos.controlcenter.dto.OrganisationDtos.ChangeTeamRequest;
import com.qualityos.controlcenter.dto.OrganisationDtos.CreateDepartmentRequest;
import com.qualityos.controlcenter.dto.OrganisationDtos.CreateEmployeeRequest;
import com.qualityos.controlcenter.dto.OrganisationDtos.CreateTeamRequest;
import com.qualityos.controlcenter.dto.OrganisationDtos.Department;
import com.qualityos.controlcenter.dto.OrganisationDtos.Employee;
import com.qualityos.controlcenter.dto.OrganisationDtos.EmployeeEntry;
import com.qualityos.controlcenter.dto.OrganisationDtos.HierarchyEntry;
import com.qualityos.controlcenter.dto.OrganisationDtos.HandOverRequest;
import com.qualityos.controlcenter.dto.OrganisationDtos.HistoryEntry;
import com.qualityos.controlcenter.dto.OrganisationDtos.OpenWork;
import com.qualityos.controlcenter.dto.OrganisationDtos.Team;
import com.qualityos.controlcenter.service.OrganisationService;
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

/** Which departments, teams and people someone reaches is the database's to decide, from how far their roles go. */
@RestController
@RequestMapping("/api/v1/control-center")
@Tag(name = "Control Center organisation")
@Validated
class OrganisationController {

    private final OrganisationService organisation;

    OrganisationController(OrganisationService organisation) {
        this.organisation = organisation;
    }

    @GetMapping("/departments")
    @PreAuthorize(Require.CC_ORG_LIST)
    public ApiResponse<List<Department>> departments() {
        return ApiResponse.ok(organisation.departments());
    }

    @PostMapping("/departments")
    @PreAuthorize(Require.CC_ORG_MANAGE)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Department> createDepartment(
            @Valid @RequestBody CreateDepartmentRequest request, HttpServletRequest http) {
        return ApiResponse.ok(organisation.create(request, http.getRemoteAddr()));
    }

    @PutMapping("/departments/{id}")
    @PreAuthorize(Require.CC_ORG_MANAGE)
    public ApiResponse<Department> changeDepartment(
            @PathVariable UUID id, @Valid @RequestBody ChangeDepartmentRequest request, HttpServletRequest http) {
        return ApiResponse.ok(organisation.change(id, request, http.getRemoteAddr()));
    }

    @GetMapping("/teams")
    @PreAuthorize(Require.CC_ORG_LIST)
    public ApiResponse<List<Team>> teams() {
        return ApiResponse.ok(organisation.teams());
    }

    @PostMapping("/teams")
    @PreAuthorize(Require.CC_ORG_MANAGE)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Team> createTeam(@Valid @RequestBody CreateTeamRequest request, HttpServletRequest http) {
        return ApiResponse.ok(organisation.create(request, http.getRemoteAddr()));
    }

    @PutMapping("/teams/{id}")
    @PreAuthorize(Require.CC_ORG_MANAGE)
    public ApiResponse<Team> changeTeam(
            @PathVariable UUID id, @Valid @RequestBody ChangeTeamRequest request, HttpServletRequest http) {
        return ApiResponse.ok(organisation.change(id, request, http.getRemoteAddr()));
    }

    /** Without a status, everyone who has not left. ANY includes those who have. */
    @GetMapping("/employees")
    @PreAuthorize(Require.CC_EMPLOYEE_LIST)
    public ApiResponse<PageResponse<EmployeeEntry>> employees(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) UUID departmentId,
            @RequestParam(required = false) UUID teamId,
            @RequestParam(required = false) UUID managerId,
            @RequestParam(required = false)
            @Pattern(regexp = "PROBATION|ACTIVE|ON_LEAVE|NOTICE_PERIOD|EXITED|ANY") String status,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(organisation.employees(q, departmentId, teamId, managerId, status, page, size));
    }

    @PostMapping("/employees")
    @PreAuthorize(Require.CC_EMPLOYEE_MANAGE)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Employee> createEmployee(
            @Valid @RequestBody CreateEmployeeRequest request, HttpServletRequest http) {
        return ApiResponse.ok(organisation.create(request, http.getRemoteAddr()));
    }

    @GetMapping("/employees/{id}")
    @PreAuthorize(Require.CC_EMPLOYEE_LIST)
    public ApiResponse<Employee> employee(@PathVariable UUID id) {
        return ApiResponse.ok(organisation.employee(id));
    }

    @PutMapping("/employees/{id}")
    @PreAuthorize(Require.CC_EMPLOYEE_MANAGE)
    public ApiResponse<Employee> changeEmployee(
            @PathVariable UUID id, @Valid @RequestBody ChangeEmployeeRequest request, HttpServletRequest http) {
        return ApiResponse.ok(organisation.change(id, request, http.getRemoteAddr()));
    }

    /** Tasks, tickets, leads, deals and the rest still with them. */
    @GetMapping("/employees/{id}/open-work")
    @PreAuthorize(Require.CC_EMPLOYEE_MANAGE)
    public ApiResponse<List<OpenWork>> openWork(@PathVariable UUID id) {
        return ApiResponse.ok(organisation.openWork(id));
    }

    @PostMapping("/employees/{id}/hand-over")
    @PreAuthorize(Require.CC_EMPLOYEE_MANAGE)
    public ApiResponse<List<OpenWork>> handOver(@PathVariable UUID id, @Valid @RequestBody HandOverRequest request,
            HttpServletRequest http) {
        return ApiResponse.ok(organisation.handOver(id, request, http.getRemoteAddr()));
    }

    /** The latest first. */
    @GetMapping("/employees/{id}/history")
    @PreAuthorize(Require.CC_EMPLOYEE_LIST)
    public ApiResponse<List<HistoryEntry>> history(@PathVariable UUID id) {
        return ApiResponse.ok(organisation.history(id));
    }

    @GetMapping("/hierarchy")
    @PreAuthorize(Require.CC_EMPLOYEE_LIST)
    public ApiResponse<List<HierarchyEntry>> hierarchy() {
        return ApiResponse.ok(organisation.hierarchy());
    }
}
