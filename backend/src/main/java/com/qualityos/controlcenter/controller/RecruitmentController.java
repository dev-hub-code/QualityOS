package com.qualityos.controlcenter.controller;

import com.qualityos.common.response.ApiResponse;
import com.qualityos.common.response.PageResponse;
import com.qualityos.common.security.Permissions.Require;
import com.qualityos.controlcenter.dto.RecruitmentDtos.CancelRequest;
import com.qualityos.controlcenter.dto.RecruitmentDtos.Candidate;
import com.qualityos.controlcenter.dto.RecruitmentDtos.CandidateDetail;
import com.qualityos.controlcenter.dto.RecruitmentDtos.CandidateRequest;
import com.qualityos.controlcenter.dto.RecruitmentDtos.ChangeCandidateRequest;
import com.qualityos.controlcenter.dto.RecruitmentDtos.EmployeeRequest;
import com.qualityos.controlcenter.dto.RecruitmentDtos.MoveRequest;
import com.qualityos.controlcenter.dto.RecruitmentDtos.MyInterview;
import com.qualityos.controlcenter.dto.RecruitmentDtos.OfferRequest;
import com.qualityos.controlcenter.dto.RecruitmentDtos.Opening;
import com.qualityos.controlcenter.dto.RecruitmentDtos.Person;
import com.qualityos.controlcenter.dto.RecruitmentDtos.RaiseOpeningRequest;
import com.qualityos.controlcenter.dto.RecruitmentDtos.ScheduleRequest;
import com.qualityos.controlcenter.dto.RecruitmentDtos.ScorecardRequest;
import com.qualityos.controlcenter.dto.RecruitmentDtos.Settings;
import com.qualityos.controlcenter.dto.RecruitmentDtos.SettingsRequest;
import com.qualityos.controlcenter.dto.RecruitmentDtos.SettleRequest;
import com.qualityos.controlcenter.dto.RecruitmentDtos.VersionRequest;
import com.qualityos.controlcenter.service.RecruitmentService;
import com.qualityos.controlcenter.service.WorkService.Download;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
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
 * Recruitment. Openings and candidates are recruiting's; a hiring manager reads their own openings' candidates, and any
 * employee reads the candidates they interview and gives their scorecard.
 */
@RestController
@RequestMapping("/api/v1/control-center/recruitment")
@Tag(name = "Control Center recruitment")
@Validated
class RecruitmentController {

    private final RecruitmentService recruitment;

    RecruitmentController(RecruitmentService recruitment) {
        this.recruitment = recruitment;
    }

    @GetMapping("/people")
    @PreAuthorize(Require.CC_RECRUIT_READ)
    public ApiResponse<List<Person>> people() {
        return ApiResponse.ok(recruitment.people());
    }

    // Openings

    @GetMapping("/openings")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<PageResponse<Opening>> openings(
            @RequestParam(defaultValue = "ACTIVE") @Pattern(regexp = "ACTIVE|ALL") String view,
            @RequestParam(required = false) @Size(max = 200) String search,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(recruitment.openings(view, search, page, size));
    }

    /** Waits for whoever may approve hiring, never whoever raises it. */
    @PostMapping("/openings")
    @PreAuthorize(Require.CC_RECRUIT_MANAGE)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Opening> raise(@Valid @RequestBody RaiseOpeningRequest request) {
        return ApiResponse.ok(recruitment.raise(request));
    }

    @GetMapping("/openings/{id}")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<Opening> opening(@PathVariable UUID id) {
        return ApiResponse.ok(recruitment.opening(id));
    }

    @PostMapping("/openings/{id}/cancel")
    @PreAuthorize(Require.CC_RECRUIT_MANAGE)
    public ApiResponse<Opening> cancel(@PathVariable UUID id, @Valid @RequestBody CancelRequest request) {
        return ApiResponse.ok(recruitment.cancel(id, request.version(), request.note()));
    }

    @PostMapping("/openings/{id}/candidates")
    @PreAuthorize(Require.CC_RECRUIT_WORK)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<CandidateDetail> add(@PathVariable UUID id, @Valid @RequestBody CandidateRequest request) {
        return ApiResponse.ok(recruitment.add(id, request));
    }

    // Candidates

    @GetMapping("/candidates")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<PageResponse<Candidate>> candidates(@RequestParam(required = false) UUID openingId,
            @RequestParam(required = false)
            @Pattern(regexp = "APPLIED|SCREENING|INTERVIEW|OFFER|HIRED|REJECTED|WITHDRAWN") String stage,
            @RequestParam(required = false) @Size(max = 200) String search,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(recruitment.candidates(openingId, stage, search, page, size));
    }

    @GetMapping("/candidates/{id}")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<CandidateDetail> candidate(@PathVariable UUID id) {
        return ApiResponse.ok(recruitment.candidate(id));
    }

    @PutMapping("/candidates/{id}")
    @PreAuthorize(Require.CC_RECRUIT_WORK)
    public ApiResponse<CandidateDetail> change(@PathVariable UUID id, @Valid @RequestBody ChangeCandidateRequest request) {
        return ApiResponse.ok(recruitment.change(id, request));
    }

    @PostMapping("/candidates/{id}/stage")
    @PreAuthorize(Require.CC_RECRUIT_WORK)
    public ApiResponse<CandidateDetail> move(@PathVariable UUID id, @Valid @RequestBody MoveRequest request) {
        return ApiResponse.ok(recruitment.move(id, request));
    }

    @PostMapping(path = "/candidates/{id}/resume", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize(Require.CC_RECRUIT_WORK)
    public ApiResponse<CandidateDetail> resume(@PathVariable UUID id, @RequestPart MultipartFile file) {
        return ApiResponse.ok(recruitment.resume(id, file));
    }

    /** Always a download, and never sniffed, so an uploaded file cannot run as content on our origin. */
    @GetMapping("/candidates/{id}/resume")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ResponseEntity<InputStreamResource> download(@PathVariable UUID id) throws IOException {
        Download file = recruitment.download(id);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(file.fileName(), StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(MediaType.parseMediaType(file.contentType()))
                .contentLength(file.sizeBytes())
                .body(new InputStreamResource(file.content()));
    }

    // Interviews

    @PostMapping("/candidates/{id}/interviews")
    @PreAuthorize(Require.CC_RECRUIT_WORK)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<CandidateDetail> schedule(@PathVariable UUID id, @Valid @RequestBody ScheduleRequest request) {
        return ApiResponse.ok(recruitment.schedule(id, request));
    }

    @PostMapping("/interviews/{id}/cancel")
    @PreAuthorize(Require.CC_RECRUIT_WORK)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancelInterview(@PathVariable UUID id, @Valid @RequestBody VersionRequest request) {
        recruitment.cancelInterview(id, request.version());
    }

    @PostMapping("/interviews/{id}/scorecard")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void scorecard(@PathVariable UUID id, @Valid @RequestBody ScorecardRequest request) {
        recruitment.scorecard(id, request);
    }

    @GetMapping("/interviews/mine")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<List<MyInterview>> mine(@RequestParam(defaultValue = "false") boolean upcoming) {
        return ApiResponse.ok(recruitment.mine(upcoming));
    }

    // Offers and hiring

    /** Above the opening's budget, waits for whoever may approve hiring. */
    @PostMapping("/candidates/{id}/offers")
    @PreAuthorize(Require.CC_RECRUIT_MANAGE)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<CandidateDetail> offer(@PathVariable UUID id, @Valid @RequestBody OfferRequest request) {
        return ApiResponse.ok(recruitment.offer(id, request));
    }

    @PostMapping("/offers/{id}/settle")
    @PreAuthorize(Require.CC_RECRUIT_MANAGE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void settle(@PathVariable UUID id, @Valid @RequestBody SettleRequest request) {
        recruitment.settle(id, request);
    }

    @PostMapping("/candidates/{id}/employee")
    @PreAuthorize(Require.CC_EMPLOYEE_MANAGE)
    public ApiResponse<CandidateDetail> employ(@PathVariable UUID id, @Valid @RequestBody EmployeeRequest request,
            HttpServletRequest http) {
        return ApiResponse.ok(recruitment.employ(id, request, http.getRemoteAddr()));
    }

    // Retention

    @GetMapping("/settings")
    @PreAuthorize(Require.CC_RECRUIT_READ)
    public ApiResponse<Settings> settings() {
        return ApiResponse.ok(recruitment.settings());
    }

    @PutMapping("/settings")
    @PreAuthorize(Require.CC_RECRUIT_SETTINGS)
    public ApiResponse<Settings> saveSettings(@Valid @RequestBody SettingsRequest request, HttpServletRequest http) {
        return ApiResponse.ok(recruitment.saveSettings(request, http.getRemoteAddr()));
    }
}
