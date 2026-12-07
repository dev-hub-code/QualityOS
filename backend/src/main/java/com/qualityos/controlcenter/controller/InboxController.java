package com.qualityos.controlcenter.controller;

import com.qualityos.common.response.ApiResponse;
import com.qualityos.common.response.PageResponse;
import com.qualityos.common.security.Permissions.Require;
import com.qualityos.controlcenter.dto.NotificationDtos.Notification;
import com.qualityos.controlcenter.dto.NotificationDtos.Preference;
import com.qualityos.controlcenter.dto.NotificationDtos.PreferenceRequest;
import com.qualityos.controlcenter.dto.NotificationDtos.Unread;
import com.qualityos.controlcenter.service.InboxService;
import io.swagger.v3.oas.annotations.tags.Tag;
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

/** Each operator's own notifications: being an operator is all these need, because nobody reads another's. */
@RestController
@RequestMapping("/api/v1/control-center/notifications")
@Tag(name = "Control Center notifications")
@Validated
class InboxController {

    private final InboxService inbox;

    InboxController(InboxService inbox) {
        this.inbox = inbox;
    }

    @GetMapping
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<PageResponse<Notification>> inbox(
            @RequestParam(defaultValue = "false") boolean unread,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(inbox.inbox(unread, page, size));
    }

    @GetMapping("/unread-count")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<Unread> unread() {
        return ApiResponse.ok(inbox.unread());
    }

    @PostMapping("/{id}/read")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void read(@PathVariable UUID id) {
        inbox.read(id);
    }

    @PostMapping("/read-all")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void readAll() {
        inbox.readAll();
    }

    @GetMapping("/preferences")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<List<Preference>> preferences() {
        return ApiResponse.ok(inbox.preferences());
    }

    @PutMapping("/preferences/{type}")
    @PreAuthorize(Require.PLATFORM_ADMIN)
    public ApiResponse<List<Preference>> prefer(
            @PathVariable @Pattern(regexp = "[A-Z_]{1,50}") String type, @Valid @RequestBody PreferenceRequest request) {
        return ApiResponse.ok(inbox.prefer(type, request.emailEnabled()));
    }
}
