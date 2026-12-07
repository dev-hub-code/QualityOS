package com.qualityos.controlcenter.controller;

import com.qualityos.common.response.ApiResponse;
import com.qualityos.common.response.PageResponse;
import com.qualityos.common.security.Permissions.Require;
import com.qualityos.controlcenter.dto.SupportDtos;
import com.qualityos.controlcenter.dto.SupportDtos.Activity;
import com.qualityos.controlcenter.dto.SupportDtos.AssignRequest;
import com.qualityos.controlcenter.dto.SupportDtos.Assignee;
import com.qualityos.controlcenter.dto.SupportDtos.Category;
import com.qualityos.controlcenter.dto.SupportDtos.Holiday;
import com.qualityos.controlcenter.dto.SupportDtos.HolidayRequest;
import com.qualityos.controlcenter.dto.SupportDtos.HoursRequest;
import com.qualityos.controlcenter.dto.SupportDtos.SlaPolicy;
import com.qualityos.controlcenter.dto.SupportDtos.SlaPolicyRequest;
import com.qualityos.controlcenter.dto.SupportDtos.Ticket;
import com.qualityos.controlcenter.dto.SupportDtos.TicketEntry;
import com.qualityos.controlcenter.dto.SupportDtos.TicketRating;
import com.qualityos.controlcenter.dto.SupportDtos.TriageRequest;
import com.qualityos.controlcenter.dto.SupportDtos.WorkingDay;
import com.qualityos.controlcenter.service.SupportDeskService;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The support desk: the queue, triage, assignment and service levels. Notes and status stay on the console's API. */
@RestController
@RequestMapping("/api/v1/control-center/support")
@Tag(name = "Control Center support desk")
@Validated
class SupportDeskController {

    private final SupportDeskService desk;

    SupportDeskController(SupportDeskService desk) {
        this.desk = desk;
    }

    @GetMapping("/tickets")
    @PreAuthorize(Require.PLATFORM_SUPPORT_VIEW)
    public ApiResponse<PageResponse<TicketEntry>> tickets(
            @RequestParam(defaultValue = "ALL") @Pattern(regexp = "MINE|UNASSIGNED|ALL") String view,
            @RequestParam(required = false) @Size(max = 200) String search,
            @RequestParam(required = false) @Pattern(regexp = "OPEN|IN_PROGRESS|WAITING_FOR_CUSTOMER|RESOLVED|CLOSED") String status,
            @RequestParam(required = false) @Pattern(regexp = SupportDtos.PRIORITIES) String priority,
            @RequestParam(required = false) @Size(max = 30) String category,
            @RequestParam(defaultValue = "false") boolean breached,
            @RequestParam(required = false) UUID tenantId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(desk.tickets(view, search, status, priority, category, breached, tenantId, page, size));
    }

    @GetMapping("/tickets/{id}")
    @PreAuthorize(Require.PLATFORM_SUPPORT_VIEW)
    public ApiResponse<Ticket> ticket(@PathVariable UUID id) {
        return ApiResponse.ok(desk.ticket(id));
    }

    @GetMapping("/tickets/{id}/activity")
    @PreAuthorize(Require.PLATFORM_SUPPORT_VIEW)
    public ApiResponse<List<Activity>> activity(@PathVariable UUID id) {
        return ApiResponse.ok(desk.activity(id));
    }

    @GetMapping("/tickets/{id}/rating")
    @PreAuthorize(Require.PLATFORM_SUPPORT_VIEW)
    public ApiResponse<TicketRating> rating(@PathVariable UUID id) {
        return ApiResponse.ok(desk.rating(id));
    }

    @PutMapping("/tickets/{id}/triage")
    @PreAuthorize(Require.PLATFORM_SUPPORT_WORK)
    public ApiResponse<Ticket> triage(@PathVariable UUID id, @Valid @RequestBody TriageRequest request) {
        return ApiResponse.ok(desk.triage(id, request));
    }

    @PutMapping("/tickets/{id}/assignee")
    @PreAuthorize(Require.PLATFORM_SUPPORT_WORK)
    public ApiResponse<Ticket> assign(@PathVariable UUID id, @RequestBody AssignRequest request) {
        return ApiResponse.ok(desk.assign(id, request.employeeId()));
    }

    @GetMapping("/categories")
    @PreAuthorize(Require.PLATFORM_SUPPORT_VIEW)
    public ApiResponse<List<Category>> categories() {
        return ApiResponse.ok(desk.categories());
    }

    @GetMapping("/assignees")
    @PreAuthorize(Require.PLATFORM_SUPPORT_WORK)
    public ApiResponse<List<Assignee>> assignees() {
        return ApiResponse.ok(desk.assignees());
    }

    @GetMapping("/sla-policies")
    @PreAuthorize(Require.PLATFORM_SUPPORT_VIEW)
    public ApiResponse<List<SlaPolicy>> policies() {
        return ApiResponse.ok(desk.policies());
    }

    @PutMapping("/sla-policies/{priority}")
    @PreAuthorize(Require.CC_SLA_MANAGE)
    public ApiResponse<List<SlaPolicy>> changePolicy(
            @PathVariable @Pattern(regexp = SupportDtos.PRIORITIES) String priority,
            @Valid @RequestBody SlaPolicyRequest request, HttpServletRequest http) {
        return ApiResponse.ok(desk.changePolicy(priority, request, http.getRemoteAddr()));
    }

    @GetMapping("/hours")
    @PreAuthorize(Require.PLATFORM_SUPPORT_VIEW)
    public ApiResponse<List<WorkingDay>> hours() {
        return ApiResponse.ok(desk.hours());
    }

    @PutMapping("/hours")
    @PreAuthorize(Require.CC_SLA_MANAGE)
    public ApiResponse<List<WorkingDay>> changeHours(@Valid @RequestBody HoursRequest request, HttpServletRequest http) {
        return ApiResponse.ok(desk.changeHours(request, http.getRemoteAddr()));
    }

    @GetMapping("/holidays")
    @PreAuthorize(Require.PLATFORM_SUPPORT_VIEW)
    public ApiResponse<List<Holiday>> holidays() {
        return ApiResponse.ok(desk.holidays());
    }

    @PostMapping("/holidays")
    @PreAuthorize(Require.CC_SLA_MANAGE)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<List<Holiday>> addHoliday(@Valid @RequestBody HolidayRequest request, HttpServletRequest http) {
        return ApiResponse.ok(desk.addHoliday(request, http.getRemoteAddr()));
    }

    @DeleteMapping("/holidays/{date}")
    @PreAuthorize(Require.CC_SLA_MANAGE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeHoliday(@PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam @NotBlank @Size(max = 500) String reason, HttpServletRequest http) {
        desk.removeHoliday(date, reason, http.getRemoteAddr());
    }
}
