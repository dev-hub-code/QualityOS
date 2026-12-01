package com.qualityos.identity.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public final class AuthDtos {

    private static final int MIN_PASSWORD = 10;
    private static final int MAX_PASSWORD = 128;
    private static final int MAX_TOKEN = 200;

    /** Six digits from an authenticator app, or a recovery code with or without its dashes. */
    private static final String CODE = "[0-9]{6}|[A-Za-z2-7]{4}(-?[A-Za-z2-7]{4}){3}";
    private static final String CODE_MESSAGE = "Enter the six-digit code, or a recovery code.";

    private AuthDtos() {
    }

    public record RegisterRequest(
            @NotBlank @Size(max = 200) String fullName,
            @NotBlank @Email @Size(max = 254) String email,
            @NotBlank @Size(min = MIN_PASSWORD, max = MAX_PASSWORD) String password,
            @NotBlank @Size(max = 200) String organizationName) {

        @Override
        public String toString() {
            return "RegisterRequest[" + email + "]";
        }
    }

    /** @param tenantId optional preferred organisation; honoured only if the user is a member */
    public record LoginRequest(
            @NotBlank @Size(max = 254) String email,
            @NotBlank @Size(max = MAX_PASSWORD) String password,
            UUID tenantId) {

        @Override
        public String toString() {
            return "LoginRequest[" + email + "]";
        }
    }

    public record RefreshRequest(@NotBlank @Size(max = 128) String refreshToken) {

        @Override
        public String toString() {
            return "RefreshRequest[***]";
        }
    }

    public record SwitchTenantRequest(@NotNull UUID tenantId, @NotBlank @Size(max = 128) String refreshToken) {

        @Override
        public String toString() {
            return "SwitchTenantRequest[" + tenantId + "]";
        }
    }

    public record ChangePasswordRequest(
            @NotBlank @Size(max = MAX_PASSWORD) String currentPassword,
            @NotBlank @Size(min = MIN_PASSWORD, max = MAX_PASSWORD) String newPassword) {

        @Override
        public String toString() {
            return "ChangePasswordRequest[***]";
        }
    }

    public record CreateOrganizationRequest(@NotBlank @Size(max = 200) String name) {
    }

    public record TokenResponse(String accessToken, String refreshToken, long expiresInSeconds, UUID tenantId) {

        @Override
        public String toString() {
            return "TokenResponse[" + tenantId + "]";
        }
    }

    public record UserSummary(UUID id, String email, String fullName, boolean emailVerified) {
    }

    public record OrganizationSummary(UUID id, String name) {
    }

    public record MeResponse(
            UserSummary user,
            UUID tenantId,
            boolean onboarded,
            boolean hasSubscription,
            Set<String> permissions,
            List<OrganizationSummary> organizations,
            /* Set in a support session, which belongs to none of the user's own organisations. */
            SupportView support) {
    }

    /** @param allowChanges the session can make changes, not only read */
    public record SupportView(String organizationName, java.time.Instant expiresAt, boolean allowChanges) {
    }

    public record PasswordResetRequest(@NotBlank @Email @Size(max = 254) String email) {

        @Override
        public String toString() {
            return "PasswordResetRequest[" + email + "]";
        }
    }

    public record PasswordResetConfirmation(
            @NotBlank @Size(max = MAX_TOKEN) String token,
            @NotBlank @Size(min = MIN_PASSWORD, max = MAX_PASSWORD) String newPassword) {

        @Override
        public String toString() {
            return "PasswordResetConfirmation";
        }
    }

    public record ResendVerificationRequest(@NotBlank @Email @Size(max = 254) String email) {
    }

    /**
     * For the right password on an account that has not confirmed its email address. The token can only ask about
     * verification. It comes with no refresh token, and registration never issues one, because that would show
     * whether an address was already taken.
     */
    /** The password was right, and the authenticator code is still to come. Carries no session. */
    public record SecondFactorChallenge(String challengeToken, long expiresInSeconds, boolean secondFactorRequired) {

        @Override
        public String toString() {
            return "SecondFactorChallenge[]";
        }
    }

    public record SecondFactorLoginRequest(
            @NotBlank @Size(max = 4096) String challengeToken,
            @NotBlank @Pattern(regexp = CODE, message = CODE_MESSAGE) String code) {

        @Override
        public String toString() {
            return "SecondFactorLoginRequest[]";
        }
    }

    /** @param state NONE, PENDING or ENROLLED */
    public record SecondFactorState(String state, int recoveryCodesLeft) {
    }

    /** Shown once. The secret is what an authenticator app needs, by scanning the URI or typing it. */
    public record SecondFactorEnrolment(String secret, String otpauthUri) {

        @Override
        public String toString() {
            return "SecondFactorEnrolment[]";
        }
    }

    public record ConfirmSecondFactorRequest(
            @NotBlank @Pattern(regexp = "[0-9]{6}", message = "Enter the six-digit code.") String code) {

        @Override
        public String toString() {
            return "ConfirmSecondFactorRequest[]";
        }
    }

    public record PasswordConfirmation(@NotBlank @Size(max = 200) String password) {

        @Override
        public String toString() {
            return "PasswordConfirmation[]";
        }
    }

    /** The password, and a code from the app or a recovery code. */
    public record SecondFactorProof(
            @NotBlank @Size(max = 200) String password,
            @NotBlank @Pattern(regexp = CODE, message = CODE_MESSAGE) String code) {

        @Override
        public String toString() {
            return "SecondFactorProof[]";
        }
    }

    public record RecoveryCodes(List<String> codes) {

        @Override
        public String toString() {
            return "RecoveryCodes[]";
        }
    }

    public record PendingVerificationSession(String accessToken, long expiresInSeconds, boolean verificationRequired) {

        @Override
        public String toString() {
            return "PendingVerificationSession";
        }
    }

    /** Sent instead of tokens when a new account must confirm its email address first. */
    public record RegistrationPending(boolean verificationRequired) {
    }

    public record VerificationStatus(boolean emailVerified, boolean verificationRequired) {
    }

    public record TokenRequest(@NotBlank @Size(max = MAX_TOKEN) String token) {

        @Override
        public String toString() {
            return "TokenRequest";
        }
    }

    /** @param fullName required when the invitation creates a new account */
    public record AcceptInvitationRequest(
            @NotBlank @Size(max = MAX_TOKEN) String token,
            @Size(max = 200) String fullName,
            @NotBlank @Size(min = 1, max = MAX_PASSWORD) String password) {

        @Override
        public String toString() {
            return "AcceptInvitationRequest";
        }
    }

    public record InvitationPreview(String organizationName, String email, boolean existingAccount) {
    }
}
