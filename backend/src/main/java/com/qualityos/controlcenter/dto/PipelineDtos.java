package com.qualityos.controlcenter.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Stages of one's own within the fixed statuses of a pipeline: OPPORTUNITY (sales deals) or CANDIDATE (recruitment).
 * The statuses stay what everything else acts on; a stage is a named step within one open status.
 */
public final class PipelineDtos {

    private PipelineDtos() {
    }

    /** @param records how many records are in it now */
    public record PipelineStage(UUID id, String pipeline, String status, String name, int position, boolean active,
            long version, long records) {
    }

    public record CreateStageRequest(@NotBlank String status, @NotBlank @Size(max = 60) String name,
            @Min(1) @Max(10) Integer position, @NotBlank @Size(max = 500) String reason) {
    }

    public record ChangeStageRequest(@NotNull Long version, @NotBlank @Size(max = 60) String name,
            @Min(1) @Max(10) Integer position, @NotNull Boolean active, @NotBlank @Size(max = 500) String reason) {
    }

    public record StageChoice(UUID id, String name) {
    }

    /** Where one record is: its status, its stage, and the stages of its status it could be put in. */
    public record RecordPlace(String status, UUID stageId, String stageName, long version, boolean open,
            List<StageChoice> choices) {
    }

    /** Puts a record in a status and, if given, one of its stages; a change of status follows the record's own rules. */
    public record PlaceRequest(@NotNull Long version, @NotBlank String status, UUID stageId) {
    }

    /** An open record on a board. {@code detail} is a deal's company or a candidate's opening. */
    public record BoardCard(UUID id, String number, String title, String detail, String status, UUID stageId,
            BigDecimal value, String ownerName, Instant since, long version) {
    }

    public record Board(String pipeline, List<PipelineStage> stages, List<BoardCard> cards, boolean truncated) {
    }
}
