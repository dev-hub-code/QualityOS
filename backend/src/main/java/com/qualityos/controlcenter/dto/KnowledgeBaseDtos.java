package com.qualityos.controlcenter.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** The knowledge base: articles for support or for customers, their versions, and the tickets they helped with. */
public final class KnowledgeBaseDtos {

    private KnowledgeBaseDtos() {
    }

    /**
     * Title and text are the published version's, or the draft's before the first publishing. Status is PUBLISHED,
     * UNPUBLISHED or RETIRED; workingStatus DRAFT or IN_REVIEW while a change is being made. Owned: the reader owns it.
     */
    public record Article(UUID id, String number, String title, String summary, String body, String audience,
            String category, String categoryName, String status, Integer revision, Instant publishedAt,
            String workingStatus, Integer workingRevision, UUID ownerId, String ownerName, int reviewMonths,
            LocalDate reviewDueOn, Instant retiredAt, String retiredNote, long tickets, Instant createdAt,
            Instant updatedAt, long version, boolean owned) {
    }

    /** Mine: the caller started or last edited it, and so may not publish it. */
    public record Version(UUID id, int revision, String title, String summary, String body, String audience,
            String category, String status, String startedBy, String editedBy, Instant submittedAt, String decidedBy,
            Instant decidedAt, String decisionNote, Instant publishedAt, Instant updatedAt, boolean mine) {
    }

    public record ArticleDetail(Article article, List<Version> versions) {
    }

    public record WriteRequest(@NotBlank @Size(max = 200) String title, @Size(max = 500) String summary,
            @NotBlank @Size(max = 50000) String body, @NotNull @Pattern(regexp = "INTERNAL|CUSTOMER") String audience,
            @NotBlank @Size(max = 40) String category) {
    }

    public record DraftRequest(@NotNull Long version, @NotBlank @Size(max = 200) String title,
            @Size(max = 500) String summary, @NotBlank @Size(max = 50000) String body,
            @NotNull @Pattern(regexp = "INTERNAL|CUSTOMER") String audience, @NotBlank @Size(max = 40) String category) {
    }

    public record VersionRequest(@NotNull Long version) {
    }

    public record DecideRequest(@NotNull Long version, @NotNull @Pattern(regexp = "PUBLISH|RETURN") String decision,
            @Size(max = 2000) String note) {
    }

    public record CareRequest(@NotNull Long version, UUID ownerId, @NotNull @Min(1) @Max(24) Integer reviewMonths) {
    }

    public record RetireRequest(@NotNull Long version, @NotBlank @Size(max = 2000) String note) {
    }

    /** Gone: the draft was all there was, so the article went with it. */
    public record Discarded(boolean gone) {
    }

    public record TicketArticle(UUID id, String number, String title, String summary, String audience,
            String categoryName, boolean linked, long tickets) {
    }

    public record LinkRequest(@NotNull Boolean linked) {
    }

    /** What a customer reads: published customer articles only. */
    public record HelpArticle(UUID id, String number, String title, String summary, String body, String category,
            String categoryName, Instant publishedAt) {
    }
}
