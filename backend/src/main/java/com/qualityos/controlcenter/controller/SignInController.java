package com.qualityos.controlcenter.controller;

import com.qualityos.common.response.ApiResponse;
import com.qualityos.common.response.PageResponse;
import com.qualityos.common.security.Permissions.Require;
import com.qualityos.controlcenter.dto.SignInDtos.Alert;
import com.qualityos.controlcenter.dto.SignInDtos.AlertDetail;
import com.qualityos.controlcenter.dto.SignInDtos.DecideRequest;
import com.qualityos.controlcenter.dto.SignInDtos.EscalateRequest;
import com.qualityos.controlcenter.dto.SignInDtos.Escalated;
import com.qualityos.controlcenter.dto.SignInDtos.Settings;
import com.qualityos.controlcenter.dto.SignInDtos.SettingsRequest;
import com.qualityos.controlcenter.dto.SignInDtos.SignIn;
import com.qualityos.controlcenter.dto.SignInDtos.SignOutRequest;
import com.qualityos.controlcenter.service.SignInService;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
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

/** Sign-in monitoring: every account's sign-ins, the alerts raised from them, and signing an account out everywhere. */
@RestController
@RequestMapping("/api/v1/control-center/security")
@Tag(name = "Control Center sign-in monitoring")
@Validated
class SignInController {

    private final SignInService signIns;

    SignInController(SignInService signIns) {
        this.signIns = signIns;
    }

    @GetMapping("/sign-ins")
    @PreAuthorize(Require.CC_SECURITY_READ)
    public ApiResponse<PageResponse<SignIn>> signIns(
            @RequestParam(required = false) UUID userId,
            @RequestParam(required = false) @Size(max = 100) String address,
            @RequestParam(required = false)
            @Pattern(regexp = "SUCCESS|FAILED|WRONG_PASSWORD|WRONG_CODE|LOCKED|DISABLED|UNKNOWN_ACCOUNT") String outcome,
            @RequestParam(required = false) @Size(max = 200) String search,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(signIns.signIns(userId, address, outcome, search, page, size));
    }

    @GetMapping("/sign-in-alerts")
    @PreAuthorize(Require.CC_SECURITY_READ)
    public ApiResponse<PageResponse<Alert>> alerts(
            @RequestParam(defaultValue = "OPEN") @Pattern(regexp = "OPEN|ALL") String view,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int size) {
        return ApiResponse.ok(signIns.alerts(view, page, size));
    }

    @GetMapping("/sign-in-alerts/{id}")
    @PreAuthorize(Require.CC_SECURITY_READ)
    public ApiResponse<AlertDetail> alert(@PathVariable UUID id) {
        return ApiResponse.ok(signIns.alert(id));
    }

    @PostMapping("/sign-in-alerts/{id}/decision")
    @PreAuthorize(Require.CC_SECURITY_WORK)
    public ApiResponse<AlertDetail> decide(@PathVariable UUID id, @Valid @RequestBody DecideRequest request) {
        return ApiResponse.ok(signIns.decide(id, request));
    }

    @PostMapping("/sign-in-alerts/{id}/incident")
    @PreAuthorize(Require.CC_SECURITY_WORK)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Escalated> escalate(@PathVariable UUID id, @Valid @RequestBody EscalateRequest request) {
        return ApiResponse.ok(signIns.escalate(id, request));
    }

    @PostMapping("/accounts/{userId}/sign-out")
    @PreAuthorize(Require.CC_ACCOUNT_SIGN_OUT)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void signOut(@PathVariable UUID userId, @Valid @RequestBody SignOutRequest request, HttpServletRequest http) {
        signIns.signOut(userId, request.reason(), http.getRemoteAddr());
    }

    @GetMapping("/sign-in-settings")
    @PreAuthorize(Require.CC_SECURITY_READ)
    public ApiResponse<Settings> settings() {
        return ApiResponse.ok(signIns.settings());
    }

    @PutMapping("/sign-in-settings")
    @PreAuthorize(Require.CC_SECURITY_POLICY_MANAGE)
    public ApiResponse<Settings> saveSettings(@Valid @RequestBody SettingsRequest request, HttpServletRequest http) {
        return ApiResponse.ok(signIns.saveSettings(request, http.getRemoteAddr()));
    }
}
