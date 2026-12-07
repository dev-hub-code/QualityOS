package com.qualityos.controlcenter.service;

import com.qualityos.common.exception.BusinessRuleException;
import com.qualityos.common.exception.ConflictException;
import com.qualityos.common.exception.ErrorCode;
import com.qualityos.common.exception.QualityOsException;
import com.qualityos.common.exception.ResourceNotFoundException;
import com.qualityos.common.response.PageResponse;
import com.qualityos.controlcenter.dto.PromotionDtos.DecideRequest;
import com.qualityos.controlcenter.dto.PromotionDtos.Promotion;
import com.qualityos.controlcenter.dto.PromotionDtos.PromotionDetail;
import com.qualityos.controlcenter.dto.PromotionDtos.Redemption;
import com.qualityos.controlcenter.dto.PromotionDtos.StateRequest;
import com.qualityos.controlcenter.dto.PromotionDtos.TermsRequest;
import java.sql.Array;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Promotion codes. The database decides who writes, makes live, pauses and ends a code, and refuses anyone making live
 * a code they wrote; this turns its answers into responses.
 */
@Service
public class PromotionService {

    private static final RowMapper<Promotion> PROMOTION = (rows, row) -> new Promotion(rows.getObject("id", UUID.class),
            rows.getString("number"), rows.getString("code"), rows.getString("description"),
            rows.getBigDecimal("percent"), date(rows, "starts_on"), date(rows, "ends_on"), integer(rows, "max_uses"),
            rows.getInt("uses"), rows.getInt("paid_uses"), rows.getBigDecimal("discount_given"),
            list(rows.getArray("plan_ids"), UUID.class), list(rows.getArray("plan_names"), String.class),
            list(rows.getArray("cycles"), String.class), rows.getString("status"), rows.getString("created_by"),
            rows.getString("edited_by"), instant(rows, "submitted_at"), rows.getString("decided_by"),
            instant(rows, "decided_at"), rows.getString("decision_note"), instant(rows, "live_at"),
            rows.getString("ended_by"), instant(rows, "ended_at"), rows.getString("ended_note"),
            rows.getBoolean("mine"), instant(rows, "created_at"), instant(rows, "updated_at"), rows.getLong("version"));

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    PromotionService(JdbcTemplate jdbc, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(transactionManager);
    }

    public PageResponse<Promotion> promotions(String status, String search, int page, int size) {
        List<Long> total = new ArrayList<>();
        List<Promotion> items = tx.execute(state -> jdbc.query(
                "SELECT * FROM control_center.promotion_page(?, ?, ?, ?)", (rows, row) -> {
                    total.add(rows.getLong("total"));
                    return PROMOTION.mapRow(rows, row);
                }, status, search, size, (int) Math.min((long) page * size, Integer.MAX_VALUE)));
        long count = total.isEmpty() ? 0 : total.getFirst();
        return new PageResponse<>(items, page, size, count, (int) Math.ceil((double) count / size));
    }

    public PromotionDetail promotion(UUID id) {
        return tx.execute(state -> {
            Promotion promotion = jdbc.query("SELECT * FROM control_center.promotion_get(?)", PROMOTION, id).stream()
                    .findFirst().orElseThrow(() -> new ResourceNotFoundException("Promotion", id.toString()));
            List<Redemption> redemptions = jdbc.query("SELECT * FROM control_center.promotion_redemptions_of(?)",
                    (rows, row) -> new Redemption(rows.getObject("id", UUID.class), rows.getString("organisation"),
                            rows.getString("invoice_number"), rows.getString("plan_name"),
                            rows.getBigDecimal("list_price"), rows.getBigDecimal("discount"),
                            rows.getString("invoice_status"), instant(rows, "created_at")), id);
            return new PromotionDetail(promotion, redemptions);
        });
    }

    public PromotionDetail create(TermsRequest request) {
        String id = call("SELECT control_center.promotion_create(?, ?, ?, ?, ?, ?, CAST(? AS uuid[]), CAST(? AS text[]))",
                request.code(), request.description(), request.percent(), request.startsOn(), request.endsOn(),
                request.maxUses(), array(request.planIds()), array(request.cycles()));
        return promotion(UUID.fromString(id));
    }

    public PromotionDetail save(UUID id, TermsRequest request) {
        if (request.version() == null) {
            throw new BusinessRuleException("Say which version you changed.");
        }
        call("SELECT control_center.promotion_save(?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS uuid[]), CAST(? AS text[]))", id,
                request.version(), request.code(), request.description(), request.percent(), request.startsOn(),
                request.endsOn(), request.maxUses(), array(request.planIds()), array(request.cycles()));
        return promotion(id);
    }

    public PromotionDetail submit(UUID id, long version) {
        call("SELECT control_center.promotion_submit(?, ?)", id, version);
        return promotion(id);
    }

    public PromotionDetail decide(UUID id, DecideRequest request) {
        call("SELECT control_center.promotion_decide(?, ?, ?, ?)", id, request.version(), request.decision(),
                request.note());
        return promotion(id);
    }

    public PromotionDetail state(UUID id, StateRequest request) {
        call("SELECT control_center.promotion_state(?, ?, ?, ?)", id, request.version(), request.action(),
                request.note());
        return promotion(id);
    }

    private String call(String sql, Object... arguments) {
        String outcome = tx.execute(state -> jdbc.queryForObject(sql, String.class, arguments));
        RuntimeException refusal = switch (outcome) {
            case "NOT_FOUND" -> new ResourceNotFoundException("Promotion", "");
            case "FORBIDDEN" -> new QualityOsException(ErrorCode.FORBIDDEN, "You cannot change promotion codes.");
            case "STALE" -> new ConflictException("Someone else changed this code while you were working on it. "
                    + "Nothing of theirs or yours was saved over: reload to see their change, then make yours again.");
            case "OWN_WORK" -> new QualityOsException(ErrorCode.FORBIDDEN,
                    "Nobody makes live a code they wrote or changed. Ask someone else in billing.");
            case "CODE" -> new BusinessRuleException(
                    "A code is 4 to 30 letters, digits or dashes, starting with a letter or digit.");
            case "CODE_TAKEN" -> new ConflictException("That code is already used. Choose another.");
            case "DESCRIPTION" -> new BusinessRuleException("Say what the code is for, in up to 300 characters.");
            case "PERCENT" -> new BusinessRuleException("A code takes off more than 0% and at most 50%.");
            case "DATES" -> new BusinessRuleException("A code cannot end before it starts.");
            case "USES" -> new BusinessRuleException("Allow from 1 to 1,000,000 uses, or leave it unlimited.");
            case "PLANS" -> new BusinessRuleException("Choose plans that exist, or leave it open to every plan.");
            case "CYCLES" -> new BusinessRuleException("Choose monthly, annual, or both.");
            case "NOT_DRAFT" -> new BusinessRuleException(
                    "Only a draft changes. A live code can be paused or ended, then written again.");
            case "NOT_SUBMITTED" -> new BusinessRuleException("Nobody has asked for this code to go live.");
            case "DECISION" -> new BusinessRuleException("Make it live or return it.");
            case "NOTE" -> new BusinessRuleException("Say why.");
            case "STATE" -> new BusinessRuleException("This code cannot do that now. Reload to see where it stands.");
            case "ACTION" -> new BusinessRuleException("Pause, resume or end it.");
            default -> null;
        };
        if (refusal != null) {
            throw refusal;
        }
        return outcome;
    }

    /** A Postgres array literal, or null for any. */
    private static String array(List<?> values) {
        if (values == null || values.isEmpty()) {
            return null;
        }
        return values.stream().map(String::valueOf).distinct().collect(Collectors.joining(",", "{", "}"));
    }

    private static <T> List<T> list(Array array, Class<T> type) throws SQLException {
        if (array == null) {
            return null;
        }
        return Arrays.stream((Object[]) array.getArray()).map(type::cast).toList();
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
