package com.qualityos.controlcenter.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Sign-in monitoring: every attempt to sign in, the alerts raised from them, and what security does about them. */
public final class SignInDtos {

    private SignInDtos() {
    }

    public record SignIn(UUID id, UUID userId, String email, String outcome, boolean secondFactor, boolean lockedAccount,
            String address, String device, boolean operator, Instant occurredAt) {
    }

    public record Alert(UUID id, String number, String rule, UUID userId, String email, String address, String device,
            String detail, String status, String note, UUID incidentId, String incidentNumber, String decidedBy,
            Instant decidedAt, Instant createdAt, long version) {
    }

    /** Never anything of an organisation's data: only how many the account belongs to. */
    public record Account(UUID id, String email, String status, boolean operator, long organisations,
            boolean secondFactor, Instant lastSignIn, long sessions, Instant sessionsEndedAt) {
    }

    /** The account's recent sign-ins, or the address's when the alert names no account. */
    public record AlertDetail(Alert alert, Account account, List<SignIn> recent) {
    }

    public record DecideRequest(@NotNull Long version, @NotNull @Pattern(regexp = "ACKNOWLEDGED|DISMISSED") String decision,
            @Size(max = 2000) String note) {
    }

    public record EscalateRequest(@NotNull Long version, @NotNull @Pattern(regexp = "SEV1|SEV2|SEV3|SEV4") String severity,
            @Size(max = 2000) String note) {
    }

    public record Escalated(UUID incidentId) {
    }

    public record SignOutRequest(@NotBlank @Size(max = 500) String reason) {
    }

    public record Settings(int retentionDays, int stuffingAccounts, int stuffingMinutes, long version) {
    }

    public record SettingsRequest(@NotNull Long version, @NotNull @Min(7) @Max(365) Integer retentionDays,
            @NotNull @Min(3) @Max(1000) Integer stuffingAccounts, @NotNull @Min(1) @Max(1440) Integer stuffingMinutes,
            @NotBlank @Size(max = 500) String reason) {
    }
}
