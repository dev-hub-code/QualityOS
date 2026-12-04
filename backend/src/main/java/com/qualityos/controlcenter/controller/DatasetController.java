package com.qualityos.controlcenter.controller;

import com.qualityos.common.response.ApiResponse;
import com.qualityos.common.security.Permissions.Require;
import com.qualityos.controlcenter.dto.AnalyticsDtos.AccessClose;
import com.qualityos.controlcenter.dto.AnalyticsDtos.AccessDecision;
import com.qualityos.controlcenter.dto.AnalyticsDtos.AccessRequest;
import com.qualityos.controlcenter.dto.AnalyticsDtos.AnalyticsExport;
import com.qualityos.controlcenter.dto.AnalyticsDtos.Dataset;
import com.qualityos.controlcenter.dto.AnalyticsDtos.DatasetAccess;
import com.qualityos.controlcenter.dto.AnalyticsDtos.DatasetRole;
import com.qualityos.controlcenter.dto.AnalyticsDtos.ExportFile;
import com.qualityos.controlcenter.dto.AnalyticsDtos.ExportRequest;
import com.qualityos.controlcenter.dto.AnalyticsDtos.PreviewRequest;
import com.qualityos.controlcenter.dto.AnalyticsDtos.Report;
import com.qualityos.controlcenter.dto.AnalyticsDtos.ReportChange;
import com.qualityos.controlcenter.dto.AnalyticsDtos.ReportRequest;
import com.qualityos.controlcenter.dto.AnalyticsDtos.ReportResult;
import com.qualityos.controlcenter.dto.AnalyticsDtos.ReportSchedule;
import com.qualityos.controlcenter.dto.AnalyticsDtos.ScheduleRequest;
import com.qualityos.controlcenter.dto.AnalyticsDtos.Segment;
import com.qualityos.controlcenter.dto.AnalyticsDtos.SegmentChange;
import com.qualityos.controlcenter.dto.AnalyticsDtos.SegmentPreviewRequest;
import com.qualityos.controlcenter.dto.AnalyticsDtos.SegmentRequest;
import com.qualityos.controlcenter.dto.AnalyticsDtos.SegmentResult;
import com.qualityos.controlcenter.service.DatasetService;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Datasets opened to roles by the teams that own the data, reports and segments over them, forecasts, and logged
 * exports.
 */
@RestController
@RequestMapping("/api/v1/control-center/analytics")
@Tag(name = "Control Center analytics")
@Validated
public class DatasetController {

    private final DatasetService analytics;

    DatasetController(DatasetService analytics) {
        this.analytics = analytics;
    }

    @GetMapping("/datasets")
    @PreAuthorize(Require.CC_DATASET_LIST)
    public ApiResponse<List<Dataset>> datasets() {
        return ApiResponse.ok(analytics.datasets());
    }

    @GetMapping("/datasets/access")
    @PreAuthorize(Require.CC_DATASET_LIST)
    public ApiResponse<List<DatasetAccess>> access() {
        return ApiResponse.ok(analytics.access());
    }

    @GetMapping("/roles")
    @PreAuthorize(Require.CC_DATASET_REQUEST)
    public ApiResponse<List<DatasetRole>> roles() {
        return ApiResponse.ok(analytics.roles());
    }

    @PostMapping("/datasets/{code}/access")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(Require.CC_DATASET_REQUEST)
    public ApiResponse<DatasetAccess> request(@PathVariable @Pattern(regexp = "[A-Z_]{1,40}") String code,
            @Valid @RequestBody AccessRequest request) {
        return ApiResponse.ok(analytics.request(code, request));
    }

    @PostMapping("/datasets/access/{id}/decision")
    @PreAuthorize(Require.CC_DATASET_DECIDE)
    public ApiResponse<DatasetAccess> decide(@PathVariable UUID id, @Valid @RequestBody AccessDecision decision) {
        return ApiResponse.ok(analytics.decide(id, decision));
    }

    @PostMapping("/datasets/access/{id}/close")
    @PreAuthorize(Require.CC_DATASET_CLOSE)
    public ApiResponse<DatasetAccess> close(@PathVariable UUID id, @Valid @RequestBody AccessClose close) {
        return ApiResponse.ok(analytics.close(id, close));
    }

    @PostMapping("/preview")
    @PreAuthorize(Require.PLATFORM_ANALYTICS_VIEW)
    public ApiResponse<ReportResult> preview(@Valid @RequestBody PreviewRequest request) {
        return ApiResponse.ok(analytics.preview(request));
    }

    @GetMapping("/reports")
    @PreAuthorize(Require.PLATFORM_ANALYTICS_VIEW)
    public ApiResponse<List<Report>> reports() {
        return ApiResponse.ok(analytics.reports());
    }

    @PostMapping("/reports")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(Require.PLATFORM_ANALYTICS_VIEW)
    public ApiResponse<Report> create(@Valid @RequestBody ReportRequest request) {
        return ApiResponse.ok(analytics.create(request));
    }

    @GetMapping("/reports/{id}")
    @PreAuthorize(Require.PLATFORM_ANALYTICS_VIEW)
    public ApiResponse<Report> report(@PathVariable UUID id) {
        return ApiResponse.ok(analytics.report(id));
    }

    @PutMapping("/reports/{id}")
    @PreAuthorize(Require.PLATFORM_ANALYTICS_VIEW)
    public ApiResponse<Report> change(@PathVariable UUID id, @Valid @RequestBody ReportChange change) {
        return ApiResponse.ok(analytics.change(id, change));
    }

    @DeleteMapping("/reports/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize(Require.PLATFORM_ANALYTICS_VIEW)
    public void delete(@PathVariable UUID id, @RequestParam long version) {
        analytics.delete(id, version);
    }

    @GetMapping("/reports/{id}/result")
    @PreAuthorize(Require.PLATFORM_ANALYTICS_VIEW)
    public ApiResponse<ReportResult> result(@PathVariable UUID id, @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to) {
        return ApiResponse.ok(analytics.result(id, from, to));
    }

    @GetMapping("/segments")
    @PreAuthorize(Require.PLATFORM_ANALYTICS_VIEW)
    public ApiResponse<List<Segment>> segments() {
        return ApiResponse.ok(analytics.segments());
    }

    @PostMapping("/segments")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(Require.PLATFORM_ANALYTICS_VIEW)
    public ApiResponse<Segment> createSegment(@Valid @RequestBody SegmentRequest request) {
        return ApiResponse.ok(analytics.create(request));
    }

    @PostMapping("/segments/preview")
    @PreAuthorize(Require.PLATFORM_ANALYTICS_VIEW)
    public ApiResponse<SegmentResult> previewSegment(@Valid @RequestBody SegmentPreviewRequest request) {
        return ApiResponse.ok(analytics.preview(request));
    }

    @GetMapping("/segments/{id}")
    @PreAuthorize(Require.PLATFORM_ANALYTICS_VIEW)
    public ApiResponse<Segment> segment(@PathVariable UUID id) {
        return ApiResponse.ok(analytics.segment(id));
    }

    @PutMapping("/segments/{id}")
    @PreAuthorize(Require.PLATFORM_ANALYTICS_VIEW)
    public ApiResponse<Segment> changeSegment(@PathVariable UUID id, @Valid @RequestBody SegmentChange change) {
        return ApiResponse.ok(analytics.change(id, change));
    }

    @DeleteMapping("/segments/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize(Require.PLATFORM_ANALYTICS_VIEW)
    public void deleteSegment(@PathVariable UUID id, @RequestParam long version) {
        analytics.deleteSegment(id, version);
    }

    @GetMapping("/segments/{id}/result")
    @PreAuthorize(Require.PLATFORM_ANALYTICS_VIEW)
    public ApiResponse<SegmentResult> segmentResult(@PathVariable UUID id,
            @RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to,
            @RequestParam(required = false) LocalDate month) {
        return ApiResponse.ok(analytics.segmentResult(id, from, to, month));
    }

    @PostMapping("/reports/{id}/exports")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(Require.PLATFORM_ANALYTICS_EXPORT)
    public ApiResponse<AnalyticsExport> export(@PathVariable UUID id, @Valid @RequestBody ExportRequest request) {
        return ApiResponse.ok(analytics.export(id, request));
    }

    @GetMapping("/report-schedules")
    @PreAuthorize(Require.PLATFORM_ANALYTICS_VIEW)
    public ApiResponse<List<ReportSchedule>> schedules() {
        return ApiResponse.ok(analytics.schedules());
    }

    @PutMapping("/reports/{id}/schedule")
    @PreAuthorize(Require.PLATFORM_ANALYTICS_EXPORT)
    public ApiResponse<ReportSchedule> schedule(@PathVariable UUID id, @Valid @RequestBody ScheduleRequest request) {
        return ApiResponse.ok(analytics.schedule(id, request));
    }

    /** Stopping needs no export permission: someone who lost it can still stop what is paused. */
    @DeleteMapping("/report-schedules/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize(Require.PLATFORM_ANALYTICS_VIEW)
    public void stopSchedule(@PathVariable UUID id, @RequestParam long version) {
        analytics.stopSchedule(id, version);
    }

    @GetMapping("/exports")
    @PreAuthorize(Require.PLATFORM_ANALYTICS_EXPORT)
    public ApiResponse<List<AnalyticsExport>> exports() {
        return ApiResponse.ok(analytics.exports());
    }

    @GetMapping(value = "/exports/{id}/file", produces = "text/csv")
    @PreAuthorize(Require.PLATFORM_ANALYTICS_EXPORT)
    public ResponseEntity<byte[]> file(@PathVariable UUID id) {
        ExportFile file = analytics.file(id);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + file.fileName() + "\"")
                .contentType(MediaType.parseMediaType("text/csv"))
                .body(file.content());
    }
}
