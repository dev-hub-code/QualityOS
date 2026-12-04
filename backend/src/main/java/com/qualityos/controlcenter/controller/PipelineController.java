package com.qualityos.controlcenter.controller;

import com.qualityos.common.response.ApiResponse;
import com.qualityos.common.security.Permissions.Require;
import com.qualityos.controlcenter.dto.PipelineDtos.Board;
import com.qualityos.controlcenter.dto.PipelineDtos.ChangeStageRequest;
import com.qualityos.controlcenter.dto.PipelineDtos.CreateStageRequest;
import com.qualityos.controlcenter.dto.PipelineDtos.PipelineStage;
import com.qualityos.controlcenter.dto.PipelineDtos.PlaceRequest;
import com.qualityos.controlcenter.dto.PipelineDtos.RecordPlace;
import com.qualityos.controlcenter.service.PipelineService;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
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

/**
 * Stages within the fixed statuses of the sales ({@code OPPORTUNITY}) and recruitment ({@code CANDIDATE}) pipelines.
 * Sales stages are managed with {@code CC_SALES_MANAGE}, recruitment stages with {@code CC_RECRUIT_SETTINGS}; which
 * records a board shows, and which may be moved, is the database's to decide record by record.
 */
@RestController
@RequestMapping("/api/v1/control-center/pipelines/{pipeline}")
@Tag(name = "Control Center pipeline stages")
@Validated
class PipelineController {

    private final PipelineService pipelines;

    PipelineController(PipelineService pipelines) {
        this.pipelines = pipelines;
    }

    @GetMapping("/stages")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<List<PipelineStage>> stages(@PathVariable String pipeline) {
        return ApiResponse.ok(pipelines.stages(pipeline));
    }

    @PostMapping("/stages")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(Require.CC_PIPELINE_STAGES)
    public ApiResponse<PipelineStage> create(@PathVariable String pipeline,
            @Valid @RequestBody CreateStageRequest request, HttpServletRequest http) {
        return ApiResponse.ok(pipelines.create(pipeline, request, http.getRemoteAddr()));
    }

    @PutMapping("/stages/{id}")
    @PreAuthorize(Require.CC_PIPELINE_STAGES)
    public ApiResponse<PipelineStage> change(@PathVariable String pipeline,
            @PathVariable UUID id, @Valid @RequestBody ChangeStageRequest request, HttpServletRequest http) {
        return ApiResponse.ok(pipelines.change(pipeline, id, request, http.getRemoteAddr()));
    }

    @DeleteMapping("/stages/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize(Require.CC_PIPELINE_STAGES)
    public void delete(@PathVariable String pipeline, @PathVariable UUID id,
            @RequestParam long version, @RequestParam @NotBlank @Size(max = 500) String reason, HttpServletRequest http) {
        pipelines.delete(pipeline, id, version, reason, http.getRemoteAddr());
    }

    @GetMapping("/board")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<Board> board(@PathVariable String pipeline,
            @RequestParam(required = false) @Pattern(regexp = "MINE|ALL") String view,
            @RequestParam(required = false) UUID openingId) {
        return ApiResponse.ok(pipelines.board(pipeline, view, openingId));
    }

    @GetMapping("/records/{id}")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<RecordPlace> place(@PathVariable String pipeline,
            @PathVariable UUID id) {
        return ApiResponse.ok(pipelines.place(pipeline, id));
    }

    @PutMapping("/records/{id}")
    @PreAuthorize(Require.CC_PIPELINE_WORK)
    public ApiResponse<RecordPlace> place(@PathVariable String pipeline,
            @PathVariable UUID id, @Valid @RequestBody PlaceRequest request) {
        return ApiResponse.ok(pipelines.place(pipeline, id, request));
    }
}
