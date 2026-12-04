package com.qualityos.controlcenter.service;

import com.qualityos.common.config.CorrelationIdFilter;
import com.qualityos.common.exception.BusinessRuleException;
import com.qualityos.common.exception.ConflictException;
import com.qualityos.common.exception.ResourceNotFoundException;
import com.qualityos.controlcenter.dto.PipelineDtos.Board;
import com.qualityos.controlcenter.dto.PipelineDtos.BoardCard;
import com.qualityos.controlcenter.dto.PipelineDtos.ChangeStageRequest;
import com.qualityos.controlcenter.dto.PipelineDtos.CreateStageRequest;
import com.qualityos.controlcenter.dto.PipelineDtos.PipelineStage;
import com.qualityos.controlcenter.dto.PipelineDtos.PlaceRequest;
import com.qualityos.controlcenter.dto.PipelineDtos.RecordPlace;
import com.qualityos.controlcenter.dto.PipelineDtos.StageChoice;
import com.qualityos.subscription.service.PlatformStepUp;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Stages within the fixed statuses of the sales and recruitment pipelines, and boards of their open records. Who may
 * do what is checked here by permission and again by the database, record by record.
 */
@Service
public class PipelineService {

    /** At most this many cards are shown on a board; the lists carry the rest. */
    static final int BOARD_CARDS = 300;

    private final JdbcTemplate jdbc;
    private final JsonMapper json;
    private final PlatformStepUp stepUp;
    private final TransactionTemplate tx;

    PipelineService(JdbcTemplate jdbc, JsonMapper json, PlatformStepUp stepUp, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.json = json;
        this.stepUp = stepUp;
        this.tx = new TransactionTemplate(transactionManager);
    }

    public List<PipelineStage> stages(String pipeline) {
        known(pipeline);
        return tx.execute(status -> jdbc.query("SELECT * FROM control_center.pipeline_stage_list(?)",
                (rows, row) -> stage(rows), pipeline));
    }

    public PipelineStage create(String pipeline, CreateStageRequest request, String address) {
        known(pipeline);
        requireManager(pipeline);
        stepUp.require();
        return stage(pipeline, answer(tx.execute(status -> jdbc.queryForObject(
                "SELECT control_center.pipeline_stage_save(NULL, NULL, ?, ?, ?, ?, true, ?, ?, ?)", String.class,
                pipeline, request.status(), request.name(), request.position(), request.reason(), address,
                MDC.get(CorrelationIdFilter.MDC_KEY)))));
    }

    public PipelineStage change(String pipeline, UUID id, ChangeStageRequest request, String address) {
        known(pipeline);
        requireManager(pipeline);
        stepUp.require();
        return stage(pipeline, answer(tx.execute(status -> jdbc.queryForObject(
                "SELECT control_center.pipeline_stage_save(?, ?, ?, NULL, ?, ?, ?, ?, ?, ?)", String.class, id,
                request.version(), pipeline, request.name(), request.position(), request.active(), request.reason(),
                address, MDC.get(CorrelationIdFilter.MDC_KEY)))));
    }

    public void delete(String pipeline, UUID id, long version, String reason, String address) {
        known(pipeline);
        requireManager(pipeline);
        stepUp.require();
        if (stages(pipeline).stream().noneMatch(stage -> stage.id().equals(id))) {
            throw new ResourceNotFoundException("Stage", id.toString());
        }
        answer(tx.execute(status -> jdbc.queryForObject(
                "SELECT control_center.pipeline_stage_delete(?, ?, ?, ?, ?)", String.class, id, version, reason,
                address, MDC.get(CorrelationIdFilter.MDC_KEY))));
    }

    public RecordPlace place(String pipeline, UUID id) {
        known(pipeline);
        return tx.execute(status -> jdbc.query("SELECT * FROM control_center.pipeline_record(?, ?)", (rows, row) ->
                new RecordPlace(rows.getString("status"), uuid(rows, "stage_id"), rows.getString("stage_name"),
                        rows.getLong("version"), rows.getBoolean("open"),
                        json.readValue(rows.getString("choices"), new TypeReference<List<StageChoice>>() { })),
                pipeline, id)).stream().findFirst()
                .orElseThrow(() -> new ResourceNotFoundException(label(pipeline), id.toString()));
    }

    public RecordPlace place(String pipeline, UUID id, PlaceRequest request) {
        known(pipeline);
        require(pipeline.equals("OPPORTUNITY") ? "CC_SALES_WORK" : "CC_RECRUIT_WORK");
        answer(tx.execute(status -> jdbc.queryForObject("SELECT control_center.pipeline_place(?, ?, ?, ?, ?)",
                String.class, pipeline, id, request.version(), request.status(), request.stageId())));
        return place(pipeline, id);
    }

    public Board board(String pipeline, String view, UUID opening) {
        known(pipeline);
        if (pipeline.equals("OPPORTUNITY") && !holds("CC_SALES_WORK") && !holds("CC_SALES_VIEW_ALL")) {
            throw new AccessDeniedException("You do not have permission to do this.");
        }
        List<Long> total = new ArrayList<>();
        List<BoardCard> cards = tx.execute(status -> jdbc.query(
                "SELECT * FROM control_center.pipeline_board(?, ?, ?, ?)", (rows, row) -> {
                    total.add(rows.getLong("total"));
                    Timestamp since = rows.getTimestamp("since");
                    return new BoardCard(uuid(rows, "id"), rows.getString("number"), rows.getString("title"),
                            rows.getString("detail"), rows.getString("status"), uuid(rows, "stage_id"),
                            rows.getBigDecimal("value"), rows.getString("owner_name"),
                            since == null ? null : since.toInstant(), rows.getLong("version"));
                }, pipeline, view, opening, BOARD_CARDS));
        List<PipelineStage> active = stages(pipeline).stream().filter(PipelineStage::active).toList();
        return new Board(pipeline, active, cards, !total.isEmpty() && total.getFirst() > cards.size());
    }

    private PipelineStage stage(String pipeline, String id) {
        UUID wanted = UUID.fromString(id);
        return stages(pipeline).stream().filter(stage -> stage.id().equals(wanted)).findFirst().orElseThrow();
    }

    private static PipelineStage stage(ResultSet rows) throws SQLException {
        return new PipelineStage(uuid(rows, "id"), rows.getString("pipeline"), rows.getString("status"),
                rows.getString("name"), rows.getInt("stage_position"), rows.getBoolean("active"), rows.getLong("version"),
                rows.getLong("records"));
    }

    private static UUID uuid(ResultSet rows, String column) throws SQLException {
        return rows.getObject(column, UUID.class);
    }

    /** Only the sales and recruitment pipelines have stages; any other is not there. */
    private static void known(String pipeline) {
        if (!"OPPORTUNITY".equals(pipeline) && !"CANDIDATE".equals(pipeline)) {
            throw new ResourceNotFoundException("Pipeline", String.valueOf(pipeline));
        }
    }

    private static String label(String pipeline) {
        return pipeline.equals("OPPORTUNITY") ? "Deal" : "Candidate";
    }

    private static void requireManager(String pipeline) {
        require(pipeline.equals("OPPORTUNITY") ? "CC_SALES_MANAGE" : "CC_RECRUIT_SETTINGS");
    }

    private static void require(String permission) {
        if (!holds(permission)) {
            throw new AccessDeniedException("You do not have permission to do this.");
        }
    }

    private static boolean holds(String permission) {
        var caller = SecurityContextHolder.getContext().getAuthentication();
        return caller != null && caller.getAuthorities().stream()
                .anyMatch(held -> permission.equals(held.getAuthority()));
    }

    /** The database's answer: the id of what changed, OK, or why nothing did. */
    private static String answer(String outcome) {
        RuntimeException refusal = switch (outcome) {
            case "NOT_FOUND" -> new ResourceNotFoundException("Record", "");
            case "READ_ONLY" -> new AccessDeniedException("You can read this deal but not change it.");
            case "STALE" -> new ConflictException("Someone else changed this while you were working on it. Nothing was "
                    + "saved over: reload to see their change, then make yours again.");
            case "DUPLICATE" -> new ConflictException("This status already has a stage with that name.");
            case "NAME" -> new BusinessRuleException("Give the stage a name of up to 60 characters.");
            case "STATUS" -> new BusinessRuleException("Stages are only for the open statuses of this pipeline.");
            case "TOO_MANY" -> new BusinessRuleException("A status can have at most 10 stages.");
            case "STAGE_IN_USE" -> new BusinessRuleException(
                    "Records are in this stage, so it cannot be removed. Switch it off instead: they move to the next one.");
            case "SUB_STAGE" -> new BusinessRuleException("Choose an active stage of the status it is going to.");
            case "STAGE" -> new BusinessRuleException("It cannot move to that status from here. A deal is won only by "
                    + "an accepted proposal and lost with a reason; a candidate reaches an offer only by one being made, "
                    + "and leaves with a reason, on their page.");
            case "CLOSED", "CLOSED_DEAL" -> new BusinessRuleException("It is closed, so it no longer moves.");
            case "PIPELINE" -> new BusinessRuleException("Choose the sales or the recruitment pipeline.");
            default -> null;
        };
        if (refusal != null) {
            throw refusal;
        }
        return outcome;
    }
}
