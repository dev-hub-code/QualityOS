package com.qualityos.controlcenter.service;

import com.qualityos.common.exception.BusinessRuleException;
import com.qualityos.common.exception.ConflictException;
import com.qualityos.common.exception.ErrorCode;
import com.qualityos.common.exception.QualityOsException;
import com.qualityos.common.exception.ResourceNotFoundException;
import com.qualityos.common.response.PageResponse;
import com.qualityos.controlcenter.dto.KnowledgeBaseDtos.Article;
import com.qualityos.controlcenter.dto.KnowledgeBaseDtos.ArticleDetail;
import com.qualityos.controlcenter.dto.KnowledgeBaseDtos.CareRequest;
import com.qualityos.controlcenter.dto.KnowledgeBaseDtos.DecideRequest;
import com.qualityos.controlcenter.dto.KnowledgeBaseDtos.Discarded;
import com.qualityos.controlcenter.dto.KnowledgeBaseDtos.DraftRequest;
import com.qualityos.controlcenter.dto.KnowledgeBaseDtos.HelpArticle;
import com.qualityos.controlcenter.dto.KnowledgeBaseDtos.TicketArticle;
import com.qualityos.controlcenter.dto.KnowledgeBaseDtos.Version;
import com.qualityos.controlcenter.dto.KnowledgeBaseDtos.WriteRequest;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The knowledge base. The database decides who writes, publishes and reads what, and refuses anyone publishing their own
 * writing; this turns its answers into responses.
 */
@Service
public class KnowledgeBaseService {

    private static final RowMapper<Article> ARTICLE = (rows, row) -> new Article(uuid(rows, "id"),
            rows.getString("number"), rows.getString("title"), rows.getString("summary"), rows.getString("body"),
            rows.getString("audience"), rows.getString("category"), rows.getString("category_name"),
            rows.getString("status"), integer(rows, "revision"), instant(rows, "published_at"),
            rows.getString("working_status"), integer(rows, "working_revision"), uuid(rows, "owner_id"),
            rows.getString("owner_name"), rows.getInt("review_months"), date(rows, "review_due_on"),
            instant(rows, "retired_at"), rows.getString("retired_note"), rows.getLong("tickets"),
            instant(rows, "created_at"), instant(rows, "updated_at"), rows.getLong("version"),
            rows.getBoolean("owned"));

    private static final RowMapper<HelpArticle> HELP = (rows, row) -> new HelpArticle(uuid(rows, "id"),
            rows.getString("number"), rows.getString("title"), rows.getString("summary"),
            column(rows, "body"), rows.getString("category"), rows.getString("category_name"),
            instant(rows, "published_at"));

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    KnowledgeBaseService(JdbcTemplate jdbc, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(transactionManager);
    }

    public PageResponse<Article> articles(String view, String audience, String category, String search, int page,
            int size) {
        List<Long> total = new ArrayList<>();
        List<Article> items = tx.execute(state -> jdbc.query(
                "SELECT * FROM control_center.kb_page(?, ?, ?, ?, ?, ?)", (rows, row) -> {
                    total.add(rows.getLong("total"));
                    return ARTICLE.mapRow(rows, row);
                }, view, audience, category, search, size, offset(page, size)));
        return page(items, total, page, size);
    }

    public ArticleDetail article(UUID id) {
        return tx.execute(state -> {
            Article article = jdbc.query("SELECT * FROM control_center.kb_get(?)", ARTICLE, id).stream().findFirst()
                    .orElseThrow(() -> new ResourceNotFoundException("Article", id.toString()));
            List<Version> versions = jdbc.query("SELECT * FROM control_center.kb_versions_of(?)", (rows, row) ->
                    new Version(uuid(rows, "id"), rows.getInt("revision"), rows.getString("title"),
                            rows.getString("summary"), rows.getString("body"), rows.getString("audience"),
                            rows.getString("category"), rows.getString("status"), rows.getString("started_by"),
                            rows.getString("edited_by"), instant(rows, "submitted_at"), rows.getString("decided_by"),
                            instant(rows, "decided_at"), rows.getString("decision_note"), instant(rows, "published_at"),
                            instant(rows, "updated_at"), rows.getBoolean("mine")), id);
            return new ArticleDetail(article, versions);
        });
    }

    public ArticleDetail create(WriteRequest request) {
        String id = call("SELECT control_center.kb_create(?, ?, ?, ?, ?)", request.title(), request.summary(),
                request.body(), request.audience(), request.category());
        return article(UUID.fromString(id));
    }

    public ArticleDetail saveDraft(UUID id, DraftRequest request) {
        call("SELECT control_center.kb_draft_save(?, ?, ?, ?, ?, ?, ?)", id, request.version(), request.title(),
                request.summary(), request.body(), request.audience(), request.category());
        return article(id);
    }

    public ArticleDetail submit(UUID id, long version) {
        call("SELECT control_center.kb_submit(?, ?)", id, version);
        return article(id);
    }

    public Discarded discard(UUID id, long version) {
        return new Discarded("GONE".equals(call("SELECT control_center.kb_discard(?, ?)", id, version)));
    }

    public ArticleDetail decide(UUID id, DecideRequest request) {
        call("SELECT control_center.kb_decide(?, ?, ?, ?)", id, request.version(), request.decision(), request.note());
        return article(id);
    }

    public ArticleDetail care(UUID id, CareRequest request) {
        call("SELECT control_center.kb_care_set(?, ?, ?, ?)", id, request.version(), request.ownerId(),
                request.reviewMonths());
        return article(id);
    }

    public ArticleDetail reviewed(UUID id, long version) {
        call("SELECT control_center.kb_reviewed(?, ?)", id, version);
        return article(id);
    }

    public ArticleDetail retire(UUID id, long version, String note) {
        call("SELECT control_center.kb_retire(?, ?, ?)", id, version, note);
        return article(id);
    }

    public List<TicketArticle> forTicket(UUID ticket) {
        return tx.execute(state -> jdbc.query("SELECT * FROM control_center.kb_for_ticket(?)", (rows, row) ->
                new TicketArticle(uuid(rows, "id"), rows.getString("number"), rows.getString("title"),
                        rows.getString("summary"), rows.getString("audience"), rows.getString("category_name"),
                        rows.getBoolean("linked"), rows.getLong("tickets")), ticket));
    }

    public List<TicketArticle> link(UUID ticket, UUID article, boolean linked) {
        call("SELECT control_center.kb_link(?, ?, ?)", ticket, article, linked);
        return forTicket(ticket);
    }

    /** For the daily job: tells owners of articles due for review, once each. */
    public int reviewSweep() {
        Integer told = tx.execute(state -> jdbc.queryForObject("SELECT control_center.kb_review_sweep()", Integer.class));
        return told == null ? 0 : told;
    }

    // What customers read

    public PageResponse<HelpArticle> help(String category, String search, int page, int size) {
        List<Long> total = new ArrayList<>();
        List<HelpArticle> items = tx.execute(state -> jdbc.query(
                "SELECT * FROM control_center.kb_help_page(?, ?, ?, ?)", (rows, row) -> {
                    total.add(rows.getLong("total"));
                    return HELP.mapRow(rows, row);
                }, category, search, size, offset(page, size)));
        return page(items, total, page, size);
    }

    public HelpArticle helpArticle(UUID id) {
        return tx.execute(state -> jdbc.query("SELECT * FROM control_center.kb_help_get(?)", HELP, id)).stream()
                .findFirst().orElseThrow(() -> new ResourceNotFoundException("Article", id.toString()));
    }

    private String call(String sql, Object... arguments) {
        String outcome = tx.execute(state -> jdbc.queryForObject(sql, String.class, arguments));
        RuntimeException refusal = switch (outcome) {
            case "NOT_FOUND" -> new ResourceNotFoundException("Article", "");
            case "STALE" -> new ConflictException("Someone else changed this article while you were working on it. "
                    + "Nothing of theirs or yours was saved over: reload to see their change, then make yours again.");
            case "OWN_WORK" -> new QualityOsException(ErrorCode.FORBIDDEN,
                    "Nobody publishes an article they wrote or changed. Ask another publisher.");
            case "NOT_OWNER" -> new QualityOsException(ErrorCode.FORBIDDEN,
                    "Only its owner, or whoever publishes articles, says it has been reviewed.");
            case "TITLE" -> new BusinessRuleException("Give it a title.");
            case "SUMMARY" -> new BusinessRuleException("Keep the summary to 500 characters.");
            case "BODY" -> new BusinessRuleException("Write the article.");
            case "AUDIENCE" -> new BusinessRuleException("Say whether it is for support or for customers.");
            case "CATEGORY" -> new BusinessRuleException("Choose a category.");
            case "RETIRED" -> new BusinessRuleException("This article is retired.");
            case "NO_DRAFT" -> new BusinessRuleException("There is no draft of this article.");
            case "NOT_SUBMITTED" -> new BusinessRuleException("Nobody has asked for this article to be published.");
            case "DECISION" -> new BusinessRuleException("Publish it or return it.");
            case "NOTE" -> new BusinessRuleException("Say why.");
            case "MONTHS" -> new BusinessRuleException("Review it every 1 to 24 months.");
            case "NOT_SUPPORT" -> new BusinessRuleException("Only someone who works on tickets can own an article.");
            case "NOT_PUBLISHED" -> new BusinessRuleException("Only a published article is linked or reviewed.");
            default -> null;
        };
        if (refusal != null) {
            throw refusal;
        }
        return outcome;
    }

    private static <T> PageResponse<T> page(List<T> items, List<Long> total, int page, int size) {
        long count = total.isEmpty() ? 0 : total.getFirst();
        return new PageResponse<>(items, page, size, count, (int) Math.ceil((double) count / size));
    }

    private static int offset(int page, int size) {
        return (int) Math.min((long) page * size, Integer.MAX_VALUE);
    }

    private static String column(ResultSet rows, String column) throws SQLException {
        for (int index = 1; index <= rows.getMetaData().getColumnCount(); index++) {
            if (column.equals(rows.getMetaData().getColumnName(index))) {
                return rows.getString(index);
            }
        }
        return null;
    }

    private static UUID uuid(ResultSet rows, String column) throws SQLException {
        return rows.getObject(column, UUID.class);
    }

    private static Integer integer(ResultSet rows, String column) throws SQLException {
        int value = rows.getInt(column);
        return rows.wasNull() ? null : value;
    }

    private static Instant instant(ResultSet rows, String column) throws SQLException {
        Timestamp value = rows.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    private static LocalDate date(ResultSet rows, String column) throws SQLException {
        Date value = rows.getDate(column);
        return value == null ? null : value.toLocalDate();
    }
}
