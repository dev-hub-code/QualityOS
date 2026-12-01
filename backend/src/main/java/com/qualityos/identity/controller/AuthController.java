package com.qualityos.identity.controller;

import com.qualityos.common.response.ApiResponse;
import com.qualityos.common.security.TenantJwtAuthenticationConverter;
import com.qualityos.identity.dto.AuthDtos.ChangePasswordRequest;
import com.qualityos.identity.dto.AuthDtos.LoginRequest;
import com.qualityos.identity.dto.AuthDtos.AcceptInvitationRequest;
import com.qualityos.identity.dto.AuthDtos.InvitationPreview;
import com.qualityos.identity.dto.AuthDtos.MeResponse;
import com.qualityos.identity.dto.AuthDtos.PasswordResetConfirmation;
import com.qualityos.identity.dto.AuthDtos.PasswordResetRequest;
import com.qualityos.identity.dto.AuthDtos.TokenRequest;
import com.qualityos.identity.service.AccountEmailService;
import com.qualityos.identity.service.InvitationService;
import com.qualityos.identity.service.PlatformInvitations;
import com.qualityos.identity.dto.AuthDtos.RefreshRequest;
import com.qualityos.identity.dto.AuthDtos.RegisterRequest;
import com.qualityos.identity.dto.AuthDtos.RegistrationPending;
import com.qualityos.identity.dto.AuthDtos.ResendVerificationRequest;
import com.qualityos.identity.dto.AuthDtos.SecondFactorLoginRequest;
import com.qualityos.identity.dto.AuthDtos.SwitchTenantRequest;
import com.qualityos.identity.dto.AuthDtos.TokenResponse;
import com.qualityos.identity.dto.AuthDtos.VerificationStatus;
import com.qualityos.identity.service.AuthService;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
@Tag(name = "Authentication")
public class AuthController {

    private final AuthService auth;
    private final AccountEmailService accountEmails;
    private final InvitationService invitations;
    private final PlatformInvitations platformInvitations;

    AuthController(AuthService auth, AccountEmailService accountEmails, InvitationService invitations,
            PlatformInvitations platformInvitations) {
        this.platformInvitations = platformInvitations;
        this.auth = auth;
        this.accountEmails = accountEmails;
        this.invitations = invitations;
    }

    @PostMapping("/register")
    public ResponseEntity<ApiResponse<?>> register(@Valid @RequestBody RegisterRequest request) {
        return auth.register(request)
                .<ResponseEntity<ApiResponse<?>>>map(tokens ->
                        ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(tokens)))
                .orElseGet(() -> ResponseEntity.accepted().body(ApiResponse.ok(new RegistrationPending(true))));
    }

    @PostMapping("/login")
    public ResponseEntity<ApiResponse<?>> login(@Valid @RequestBody LoginRequest request) {
        return answer(auth.login(request));
    }

    private static ResponseEntity<ApiResponse<?>> answer(AuthService.LoginResult result) {
        if (result.session() != null) {
            return ResponseEntity.ok(ApiResponse.ok(result.session()));
        }
        return ResponseEntity.accepted()
                .body(ApiResponse.ok(result.pending() != null ? result.pending() : result.challenge()));
    }

    /** Finishes signing in with a code from the account's authenticator app, or a recovery code. */
    @PostMapping("/login/second-factor")
    public ApiResponse<TokenResponse> completeSecondFactor(@Valid @RequestBody SecondFactorLoginRequest request) {
        return ApiResponse.ok(auth.completeSecondFactor(request.challengeToken(), request.code()));
    }

    @PostMapping("/refresh")
    public ApiResponse<TokenResponse> refresh(@Valid @RequestBody RefreshRequest request) {
        return ApiResponse.ok(auth.refresh(request.refreshToken()));
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(@Valid @RequestBody RefreshRequest request) {
        auth.logout(request.refreshToken());
    }

    @PostMapping("/switch-tenant")
    public ApiResponse<TokenResponse> switchTenant(@Valid @RequestBody SwitchTenantRequest request) {
        return ApiResponse.ok(auth.switchTenant(request.tenantId(), request.refreshToken()));
    }

    @PostMapping("/change-password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void changePassword(@Valid @RequestBody ChangePasswordRequest request) {
        auth.changePassword(request);
    }

    @PostMapping("/password-reset/request")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void requestPasswordReset(@Valid @RequestBody PasswordResetRequest request) {
        accountEmails.requestPasswordReset(request.email());
    }

    @PostMapping("/password-reset/confirm")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void confirmPasswordReset(@Valid @RequestBody PasswordResetConfirmation request) {
        accountEmails.resetPassword(request);
    }

    @PostMapping("/resend-verification")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void resendVerification(@Valid @RequestBody ResendVerificationRequest request) {
        accountEmails.resendVerification(request.email());
    }

    @PostMapping("/verify-email")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void verifyEmail(@Valid @RequestBody TokenRequest request) {
        accountEmails.verifyEmail(request.token());
    }

    @GetMapping("/verification-status")
    public ApiResponse<VerificationStatus> verificationStatus() {
        return ApiResponse.ok(accountEmails.verificationStatus());
    }

    /** Tokens travel in request bodies here, because paths end up in access logs. */
    @PostMapping("/invitations/preview")
    public ApiResponse<InvitationPreview> previewInvitation(@Valid @RequestBody TokenRequest request) {
        return ApiResponse.ok(PlatformInvitations.handles(request.token())
                ? platformInvitations.preview(request.token()) : invitations.preview(request.token()));
    }

    @PostMapping("/invitations/accept")
    public ResponseEntity<ApiResponse<?>> acceptInvitation(@Valid @RequestBody AcceptInvitationRequest request) {
        return answer(PlatformInvitations.handles(request.token())
                ? platformInvitations.accept(request) : invitations.accept(request));
    }

    @GetMapping("/me")
    public ApiResponse<MeResponse> me(Authentication authentication) {
        Set<String> permissions = new TreeSet<>(authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .filter(authority -> !authority.equals(TenantJwtAuthenticationConverter.MEMBER))
                .toList());
        java.time.Instant supportUntil = authentication instanceof
                org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken token
                && token.getToken().getClaimAsString(TenantJwtAuthenticationConverter.SUPPORT_CLAIM) != null
                ? token.getToken().getExpiresAt() : null;
        return ApiResponse.ok(auth.me(permissions, supportUntil));
    }
}
