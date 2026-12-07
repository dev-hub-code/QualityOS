package com.qualityos.controlcenter.controller;

import com.qualityos.common.response.ApiResponse;
import com.qualityos.common.response.PageResponse;
import com.qualityos.common.security.Permissions.Require;
import com.qualityos.controlcenter.dto.WorkDtos.Activity;
import com.qualityos.controlcenter.dto.WorkDtos.AssignTaskRequest;
import com.qualityos.controlcenter.dto.WorkDtos.ChangeTaskRequest;
import com.qualityos.controlcenter.dto.WorkDtos.Board;
import com.qualityos.controlcenter.dto.WorkDtos.ChangeWorkflowRequest;
import com.qualityos.controlcenter.dto.WorkDtos.Comment;
import com.qualityos.controlcenter.dto.WorkDtos.CommentRequest;
import com.qualityos.controlcenter.dto.WorkDtos.CreateTaskRequest;
import com.qualityos.controlcenter.dto.WorkDtos.CreateWorkflowRequest;
import com.qualityos.controlcenter.dto.WorkDtos.MoveTaskRequest;
import com.qualityos.controlcenter.dto.WorkDtos.PersonOption;
import com.qualityos.controlcenter.dto.WorkDtos.Place;
import com.qualityos.controlcenter.dto.WorkDtos.Task;
import com.qualityos.controlcenter.dto.WorkDtos.TaskEntry;
import com.qualityos.controlcenter.dto.WorkDtos.TaskFile;
import com.qualityos.controlcenter.dto.WorkDtos.Workflow;
import com.qualityos.controlcenter.dto.WorkDtos.WorkflowPermission;
import com.qualityos.controlcenter.service.WorkService;
import com.qualityos.controlcenter.service.WorkService.Download;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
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
 * Every operator works on the tasks they started or were given, so most of these ask only for an operator: which tasks
 * they reach, and what they may do with each, is the database's to decide.
 */
@RestController
@RequestMapping("/api/v1/control-center")
@Tag(name = "Control Center work")
@Validated
class WorkController {

    private final WorkService work;

    WorkController(WorkService work) {
        this.work = work;
    }

    @GetMapping("/tasks")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<PageResponse<TaskEntry>> tasks(
            @RequestParam(required = false) @Pattern(regexp = "MINE|CREATED|ALL") String view,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) @Pattern(regexp = "UNFINISHED|OPEN|ACTIVE|DONE|CANCELLED") String category,
            @RequestParam(required = false) UUID departmentId,
            @RequestParam(required = false) UUID assigneeId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(work.tasks(view, q, category, departmentId, assigneeId, page, size));
    }

    @PostMapping("/tasks")
    @PreAuthorize(Require.CC_TASK_CREATE)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Task> create(@Valid @RequestBody CreateTaskRequest request) {
        return ApiResponse.ok(work.create(request));
    }

    @GetMapping("/tasks/{id}")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<Task> task(@PathVariable UUID id) {
        return ApiResponse.ok(work.task(id));
    }

    @PutMapping("/tasks/{id}")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<Task> change(@PathVariable UUID id, @Valid @RequestBody ChangeTaskRequest request) {
        return ApiResponse.ok(work.change(id, request));
    }

    @PostMapping("/tasks/{id}/move")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<Task> move(@PathVariable UUID id, @Valid @RequestBody MoveTaskRequest request) {
        return ApiResponse.ok(work.move(id, request));
    }

    @PutMapping("/tasks/{id}/assignees")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<Task> assign(@PathVariable UUID id, @Valid @RequestBody AssignTaskRequest request) {
        return ApiResponse.ok(work.assign(id, request));
    }

    @GetMapping("/tasks/{id}/comments")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<List<Comment>> comments(@PathVariable UUID id) {
        return ApiResponse.ok(work.comments(id));
    }

    @PostMapping("/tasks/{id}/comments")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Comment> comment(@PathVariable UUID id, @Valid @RequestBody CommentRequest request) {
        return ApiResponse.ok(work.comment(id, request.body()));
    }

    @GetMapping("/tasks/{id}/files")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<List<TaskFile>> files(@PathVariable UUID id) {
        return ApiResponse.ok(work.files(id));
    }

    @PostMapping(path = "/tasks/{id}/files", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize(Require.PLATFORM_ADMIN)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<TaskFile> upload(@PathVariable UUID id, @RequestPart MultipartFile file) {
        return ApiResponse.ok(work.upload(id, file));
    }

    /** Always a download, and never sniffed, so an uploaded file cannot run as content on our origin. */
    @GetMapping("/task-files/{fileId}")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ResponseEntity<InputStreamResource> download(@PathVariable UUID fileId) throws IOException {
        Download file = work.download(fileId);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(file.fileName(), StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .contentType(MediaType.parseMediaType(file.contentType()))
                .contentLength(file.sizeBytes())
                .body(new InputStreamResource(file.content()));
    }

    @DeleteMapping("/task-files/{fileId}")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(@PathVariable UUID fileId) {
        work.remove(fileId);
    }

    @GetMapping("/tasks/{id}/activity")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<List<Activity>> activity(@PathVariable UUID id) {
        return ApiResponse.ok(work.activity(id));
    }

    /** Who a task can be given to: names and departments only. */
    @GetMapping("/task-people")
    @PreAuthorize(Require.CC_TASK_PEOPLE)
    public ApiResponse<List<PersonOption>> people(@RequestParam(required = false) String q) {
        return ApiResponse.ok(work.people(q));
    }

    /** Where a task can be placed, for whoever starts or manages tasks without reading the organisation. */
    @GetMapping("/tasks/board")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<Board> board(@RequestParam(required = false) UUID workflowId,
            @RequestParam(required = false) @Pattern(regexp = "MINE|CREATED|ALL") String view,
            @RequestParam(required = false) UUID departmentId, @RequestParam(required = false) String q) {
        return ApiResponse.ok(work.board(workflowId, view, departmentId, q));
    }

    @GetMapping("/task-places")
    @PreAuthorize(Require.CC_TASK_PLACES)
    public ApiResponse<List<Place>> places() {
        return ApiResponse.ok(work.places());
    }

    @GetMapping("/workflows")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<List<Workflow>> workflows() {
        return ApiResponse.ok(work.workflows());
    }

    @GetMapping("/workflows/permissions")
    @PreAuthorize(Require.CC_WORKFLOW_MANAGE)
    public ApiResponse<List<WorkflowPermission>> workflowPermissions() {
        return ApiResponse.ok(work.workflowPermissions());
    }

    @PostMapping("/workflows")
    @PreAuthorize(Require.CC_WORKFLOW_MANAGE)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Workflow> createWorkflow(@Valid @RequestBody CreateWorkflowRequest request, HttpServletRequest http) {
        return ApiResponse.ok(work.create(request, http.getRemoteAddr()));
    }

    @PutMapping("/workflows/{id}")
    @PreAuthorize(Require.CC_WORKFLOW_MANAGE)
    public ApiResponse<Workflow> changeWorkflow(
            @PathVariable UUID id, @Valid @RequestBody ChangeWorkflowRequest request, HttpServletRequest http) {
        return ApiResponse.ok(work.change(id, request, http.getRemoteAddr()));
    }
}
