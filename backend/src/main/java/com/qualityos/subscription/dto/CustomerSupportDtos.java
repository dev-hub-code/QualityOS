package com.qualityos.subscription.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

public final class CustomerSupportDtos {

    private CustomerSupportDtos() {
    }

    public record RaiseTicketRequest(
            @NotBlank @Size(max = 200) String subject,
            @NotBlank @Size(max = 4000) String message) {
    }

    public record ReplyRequest(@NotBlank @Size(max = 4000) String body) {
    }

    /**
     * The customer's rating of a resolved request.
     *
     * @param changeUntil until when it may be given or changed: 14 days after it was resolved; null while not resolved
     * @param canRate     whether it may be given or changed now
     */
    public record Rating(Integer score, String comment, Instant ratedAt, Instant changeUntil, boolean canRate) {
    }

    public record RateRequest(@NotNull @Min(1) @Max(5) Integer score, @Size(max = 2000) String comment) {
    }

    public record CustomerTicket(
            UUID id, String subject, String status, String openedBy, Instant createdAt, Instant updatedAt) {
    }

    /** @param fromSupport true for a reply from support, which is shown without the operator's name */
    public record SupportMessage(UUID id, String author, boolean fromSupport, String body, Instant createdAt) {
    }

    /** A help article support published for customers. The text is left out of lists. */
    public record HelpArticle(UUID id, String number, String title, String summary, String body, String category,
            String categoryName, java.time.Instant publishedAt) {
    }
}
