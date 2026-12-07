package com.qualityos.controlcenter.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class CustomerHealthDtos {

    private CustomerHealthDtos() {
    }

    /** A reason, by its code and in words. */
    public record Reason(String code, String label) {
    }

    /** Who follows the organisation up, with their note; null when nobody does. */
    public record FollowUp(UUID employeeId, String name, String note, Instant since) {
    }

    public record Health(UUID tenantId, String organisation, String plan, String level, List<Reason> reasons,
            Instant levelSince, Instant assessedAt, FollowUp followUp, long version) {
    }

    /** How many organisations are at each level, whatever the page shows. */
    public record Counts(long healthy, long watch, long atRisk) {
    }

    public record HealthList(int total, Counts counts, List<Health> items) {
    }

    public record Choice(UUID employeeId, String name) {
    }

    /** {@code employeeId} null: nobody follows it up. */
    public record FollowUpRequest(UUID employeeId, @Size(max = 1000) String note, @NotNull Long version) {
    }
}
