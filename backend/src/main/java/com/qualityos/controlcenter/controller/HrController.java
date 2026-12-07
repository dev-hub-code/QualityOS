package com.qualityos.controlcenter.controller;

import com.qualityos.common.response.ApiResponse;
import com.qualityos.common.response.PageResponse;
import com.qualityos.common.security.Permissions.Require;
import com.qualityos.controlcenter.dto.HrDtos.AdjustmentRequest;
import com.qualityos.controlcenter.dto.HrDtos.AskLeaveRequest;
import com.qualityos.controlcenter.dto.HrDtos.AttendanceDay;
import com.qualityos.controlcenter.dto.HrDtos.Balance;
import com.qualityos.controlcenter.dto.HrDtos.CancelLeaveRequest;
import com.qualityos.controlcenter.dto.HrDtos.CorrectAttendanceRequest;
import com.qualityos.controlcenter.dto.HrDtos.DecideLeaveRequest;
import com.qualityos.controlcenter.dto.HrDtos.HrDocument;
import com.qualityos.controlcenter.dto.HrDtos.HrRecord;
import com.qualityos.controlcenter.dto.HrDtos.HrRecordRequest;
import com.qualityos.controlcenter.dto.HrDtos.HrRole;
import com.qualityos.controlcenter.dto.HrDtos.HrRoleRequest;
import com.qualityos.controlcenter.dto.HrDtos.Holiday;
import com.qualityos.controlcenter.dto.HrDtos.HolidayRequest;
import com.qualityos.controlcenter.dto.HrDtos.LeaveRequest;
import com.qualityos.controlcenter.dto.HrDtos.LeaveType;
import com.qualityos.controlcenter.dto.HrDtos.LeaveTypeRequest;
import com.qualityos.controlcenter.dto.HrDtos.NewLeaveTypeRequest;
import com.qualityos.controlcenter.dto.HrDtos.PayRequest;
import com.qualityos.controlcenter.service.HrService;
import com.qualityos.controlcenter.service.WorkService.Download;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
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
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * HR. Leave, attendance and one's own record are every operator's; the database answers each with only what is theirs,
 * their reports', or, for HR, everyone's.
 */
@RestController
@RequestMapping("/api/v1/control-center/hr")
@Tag(name = "Control Center HR")
@Validated
class HrController {

    private final HrService hr;

    HrController(HrService hr) {
        this.hr = hr;
    }

    // Records

    @GetMapping("/me")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<HrRecord> me() {
        return ApiResponse.ok(hr.record(null));
    }

    @GetMapping("/records/{employeeId}")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<HrRecord> record(@PathVariable UUID employeeId) {
        return ApiResponse.ok(hr.record(employeeId));
    }

    @PutMapping("/records/{employeeId}")
    @PreAuthorize(Require.CC_HR_RECORD_MANAGE)
    public ApiResponse<HrRecord> change(@PathVariable UUID employeeId, @Valid @RequestBody HrRecordRequest request,
            HttpServletRequest http) {
        return ApiResponse.ok(hr.change(employeeId, request, http.getRemoteAddr()));
    }

    @PutMapping("/records/{employeeId}/pay")
    @PreAuthorize(Require.CC_HR_PAY_MANAGE)
    public ApiResponse<HrRecord> pay(@PathVariable UUID employeeId, @Valid @RequestBody PayRequest request,
            HttpServletRequest http) {
        return ApiResponse.ok(hr.pay(employeeId, request, http.getRemoteAddr()));
    }

    @GetMapping("/records/{employeeId}/documents")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<List<HrDocument>> documents(@PathVariable UUID employeeId) {
        return ApiResponse.ok(hr.documents(employeeId));
    }

    @PostMapping(path = "/records/{employeeId}/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize(Require.CC_HR_RECORD_MANAGE)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<HrDocument> upload(@PathVariable UUID employeeId,
            @RequestParam @Pattern(regexp = "OFFER_LETTER|CONTRACT|ID_PROOF|ADDRESS_PROOF|EDUCATION|OTHER") String kind,
            @RequestPart MultipartFile file) {
        return ApiResponse.ok(hr.upload(employeeId, kind, file));
    }

    /** Always a download, and never sniffed, so an uploaded file cannot run as content on our origin. */
    @GetMapping("/documents/{documentId}")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ResponseEntity<InputStreamResource> download(@PathVariable UUID documentId) throws IOException {
        Download file = hr.download(documentId);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(file.fileName(), StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(MediaType.parseMediaType(file.contentType()))
                .contentLength(file.sizeBytes())
                .body(new InputStreamResource(file.content()));
    }

    @DeleteMapping("/documents/{documentId}")
    @PreAuthorize(Require.CC_HR_RECORD_MANAGE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeDocument(@PathVariable UUID documentId, @RequestParam @NotBlank @Size(max = 500) String reason,
            HttpServletRequest http) {
        hr.removeDocument(documentId, reason, http.getRemoteAddr());
    }

    // Holidays and leave types

    @GetMapping("/holidays")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<List<Holiday>> holidays(@RequestParam(required = false) @Min(2000) @Max(2100) Integer year) {
        return ApiResponse.ok(hr.holidays(year));
    }

    @PostMapping("/holidays")
    @PreAuthorize(Require.CC_LEAVE_MANAGE)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<List<Holiday>> addHoliday(@Valid @RequestBody HolidayRequest request, HttpServletRequest http) {
        return ApiResponse.ok(hr.addHoliday(request, http.getRemoteAddr()));
    }

    @DeleteMapping("/holidays/{date}")
    @PreAuthorize(Require.CC_LEAVE_MANAGE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeHoliday(@PathVariable LocalDate date, @RequestParam @NotBlank @Size(max = 500) String reason,
            HttpServletRequest http) {
        hr.removeHoliday(date, reason, http.getRemoteAddr());
    }

    @GetMapping("/leave-types")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<List<LeaveType>> leaveTypes() {
        return ApiResponse.ok(hr.leaveTypes());
    }

    @PostMapping("/leave-types")
    @PreAuthorize(Require.CC_LEAVE_MANAGE)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<List<LeaveType>> addLeaveType(@Valid @RequestBody NewLeaveTypeRequest request,
            HttpServletRequest http) {
        return ApiResponse.ok(hr.addLeaveType(request, http.getRemoteAddr()));
    }

    @PutMapping("/leave-types/{code}")
    @PreAuthorize(Require.CC_LEAVE_MANAGE)
    public ApiResponse<List<LeaveType>> changeLeaveType(@PathVariable String code,
            @Valid @RequestBody LeaveTypeRequest request, HttpServletRequest http) {
        return ApiResponse.ok(hr.changeLeaveType(code, request, http.getRemoteAddr()));
    }

    // Leave

    @GetMapping("/leave/balances")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<List<Balance>> balances(@RequestParam(required = false) UUID employeeId,
            @RequestParam(required = false) @Min(2000) @Max(2100) Integer year) {
        return ApiResponse.ok(hr.balances(employeeId, year));
    }

    @PostMapping("/leave/adjustments")
    @PreAuthorize(Require.CC_LEAVE_MANAGE)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<List<Balance>> adjust(@Valid @RequestBody AdjustmentRequest request, HttpServletRequest http) {
        return ApiResponse.ok(hr.adjust(request, http.getRemoteAddr()));
    }

    @GetMapping("/leave")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<PageResponse<LeaveRequest>> leave(
            @RequestParam(defaultValue = "MINE") @Pattern(regexp = "MINE|DECIDE|TEAM|ALL") String view,
            @RequestParam(required = false) @Pattern(regexp = "PENDING|APPROVED|REJECTED|CANCELLED") String status,
            @RequestParam(required = false) UUID employeeId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(hr.leave(view, status, employeeId, page, size));
    }

    @PostMapping("/leave")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<LeaveRequest> ask(@Valid @RequestBody AskLeaveRequest request) {
        return ApiResponse.ok(hr.ask(request));
    }

    @PostMapping("/leave/{id}/decision")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<LeaveRequest> decide(@PathVariable UUID id, @Valid @RequestBody DecideLeaveRequest request) {
        return ApiResponse.ok(hr.decide(id, request.version(), request.decision(), request.note()));
    }

    @PostMapping("/leave/{id}/cancel")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<LeaveRequest> cancel(@PathVariable UUID id, @Valid @RequestBody CancelLeaveRequest request) {
        return ApiResponse.ok(hr.cancel(id, request.version(), request.note()));
    }

    // Attendance

    @GetMapping("/attendance")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<List<AttendanceDay>> attendance(@RequestParam(required = false) UUID employeeId,
            @RequestParam(required = false) LocalDate month) {
        return ApiResponse.ok(hr.attendance(employeeId, month));
    }

    @PostMapping("/attendance/check-in")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<List<AttendanceDay>> checkIn() {
        return ApiResponse.ok(hr.check("IN"));
    }

    @PostMapping("/attendance/check-out")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<List<AttendanceDay>> checkOut() {
        return ApiResponse.ok(hr.check("OUT"));
    }

    @PutMapping("/attendance/{employeeId}/{day}")
    @PreAuthorize(Require.CC_ATTENDANCE_MANAGE)
    public ApiResponse<List<AttendanceDay>> correct(@PathVariable UUID employeeId, @PathVariable LocalDate day,
            @Valid @RequestBody CorrectAttendanceRequest request, HttpServletRequest http) {
        return ApiResponse.ok(hr.correct(employeeId, day, request, http.getRemoteAddr()));
    }

    // HR roles

    @GetMapping("/roles/{employeeId}")
    @PreAuthorize(Require.CC_HR_ROLE_ASSIGN)
    public ApiResponse<List<HrRole>> roles(@PathVariable UUID employeeId) {
        return ApiResponse.ok(hr.roles(employeeId));
    }

    @PutMapping("/roles/{employeeId}/{role}")
    @PreAuthorize(Require.CC_HR_ROLE_ASSIGN)
    public ApiResponse<List<HrRole>> setRole(@PathVariable UUID employeeId, @PathVariable String role,
            @Valid @RequestBody HrRoleRequest request, HttpServletRequest http) {
        return ApiResponse.ok(hr.setRole(employeeId, role, request.hold(), request.reason(), http.getRemoteAddr()));
    }
}
