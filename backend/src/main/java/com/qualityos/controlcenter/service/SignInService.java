package com.qualityos.controlcenter.service;

import com.qualityos.common.config.CorrelationIdFilter;
import com.qualityos.common.exception.BusinessRuleException;
import com.qualityos.common.exception.ConflictException;
import com.qualityos.common.exception.ResourceNotFoundException;
import com.qualityos.common.response.PageResponse;
import com.qualityos.controlcenter.dto.SignInDtos.Account;
import com.qualityos.controlcenter.dto.SignInDtos.Alert;
import com.qualityos.controlcenter.dto.SignInDtos.AlertDetail;
import com.qualityos.controlcenter.dto.SignInDtos.DecideRequest;
import com.qualityos.controlcenter.dto.SignInDtos.EscalateRequest;
import com.qualityos.controlcenter.dto.SignInDtos.Escalated;
import com.qualityos.controlcenter.dto.SignInDtos.Settings;
import com.qualityos.controlcenter.dto.SignInDtos.SettingsRequest;
import com.qualityos.controlcenter.dto.SignInDtos.SignIn;
import com.qualityos.subscription.service.PlatformStepUp;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Sign-in monitoring. The database records every sign-in, raises alerts from them and decides who reads and acts on
 * them; this turns its answers into responses.
 */
@Service
public class SignInService {

    private static final int RECENT = 20;

    private static final RowMapper<SignIn> SIGN_IN = (rows, row) -> new SignIn(uuid(rows, "id"), uuid(rows, "user_id"),
            rows.getString("email"), rows.getString("outcome"), rows.getBoolean("second_factor"),
            rows.getBoolean("locked_account"), rows.getString("address"), rows.getString("device"),
            rows.getBoolean("operator"), instant(rows, "occurred_at"));

    private static final RowMapper<Alert> ALERT = (rows, row) -> new Alert(uuid(rows, "id"), rows.getString("number"),
            rows.getString("rule"), uuid(rows, "user_id"), rows.getString("email"), rows.getString("address"),
            rows.getString("device"), rows.getString("detail"), rows.getString("status"), rows.getString("note"),
            uuid(rows, "incident_id"), rows.getString("incident_number"), rows.getString("decided_by"),
            instant(rows, "decided_at"), instant(rows, "created_at"), rows.getLong("version"));

    private final JdbcTemplate jdbc;
    private final PlatformStepUp stepUp;
    private final TransactionTemplate tx;

    SignInService(JdbcTemplate jdbc, PlatformStepUp stepUp, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.stepUp = stepUp;
        this.tx = new TransactionTemplate(transactionManager);
    }

    public PageResponse<SignIn> signIns(UUID userId, String address, String outcome, String search, int page, int size) {
        List<Long> total = new ArrayList<>();
        List<SignIn> items = tx.execute(state -> jdbc.query(
                "SELECT * FROM control_center.sign_in_page(?, ?, ?, ?, ?, ?)", (rows, row) -> {
                    total.add(rows.getLong("total"));
                    return SIGN_IN.mapRow(rows, row);
                }, userId, address, outcome, search, size, offset(page, size)));
        return page(items, total, page, size);
    }

    public PageResponse<Alert> alerts(String view, int page, int size) {
        List<Long> total = new ArrayList<>();
        List<Alert> items = tx.execute(state -> jdbc.query(
                "SELECT * FROM control_center.sign_in_alert_page(?, ?, ?)", (rows, row) -> {
                    total.add(rows.getLong("total"));
                    return ALERT.mapRow(rows, row);
                }, view, size, offset(page, size)));
        return page(items, total, page, size);
    }

    public AlertDetail alert(UUID id) {
        return tx.execute(state -> {
            Alert alert = jdbc.query("SELECT * FROM control_center.sign_in_alert_get(?)", ALERT, id).stream().findFirst()
                    .orElseThrow(() -> new ResourceNotFoundException("Sign-in alert", id.toString()));
            Account account = alert.userId() == null ? null : account(alert.userId());
            List<SignIn> recent = jdbc.query("SELECT * FROM control_center.sign_in_page(?, ?, NULL, NULL, ?, 0)", SIGN_IN,
                    alert.userId(), alert.userId() == null ? alert.address() : null, RECENT);
            return new AlertDetail(alert, account, recent);
        });
    }

    private Account account(UUID userId) {
        return jdbc.query("SELECT * FROM control_center.sign_in_account(?)", (rows, row) -> new Account(
                uuid(rows, "id"), rows.getString("email"), rows.getString("status"), rows.getBoolean("operator"),
                rows.getLong("organisations"), rows.getBoolean("second_factor"), instant(rows, "last_sign_in"),
                rows.getLong("sessions"), instant(rows, "sessions_ended_at")), userId).stream().findFirst().orElse(null);
    }

    public AlertDetail decide(UUID id, DecideRequest request) {
        call("SELECT control_center.sign_in_alert_decide(?, ?, ?, ?)", id, request.version(), request.decision(),
                request.note());
        return alert(id);
    }

    public Escalated escalate(UUID id, EscalateRequest request) {
        return new Escalated(UUID.fromString(call("SELECT control_center.sign_in_alert_escalate(?, ?, ?, ?)", id,
                request.version(), request.severity(), request.note())));
    }

    /** Ends every session the account holds, at once. Asks for the password again. */
    public void signOut(UUID userId, String reason, String address) {
        stepUp.require();
        call("SELECT control_center.account_sign_out(?, ?, ?, ?)", userId, reason, address, correlation());
    }

    public Settings settings() {
        return tx.execute(state -> jdbc.query("SELECT * FROM control_center.sign_in_settings_get()", (rows, row) ->
                new Settings(rows.getInt("retention_days"), rows.getInt("stuffing_accounts"),
                        rows.getInt("stuffing_minutes"), rows.getLong("version")))).stream().findFirst().orElseThrow();
    }

    public Settings saveSettings(SettingsRequest request, String address) {
        stepUp.require();
        call("SELECT control_center.sign_in_settings_save(?, ?, ?, ?, ?, ?, ?)", request.version(),
                request.retentionDays(), request.stuffingAccounts(), request.stuffingMinutes(), request.reason(), address,
                correlation());
        return settings();
    }

    /** For the daily job: sign-ins older than security keeps them. */
    public int eraseDue() {
        Integer erased = tx.execute(state -> jdbc.queryForObject("SELECT control_center.sign_in_erase_due()", Integer.class));
        return erased == null ? 0 : erased;
    }

    private String call(String sql, Object... arguments) {
        String outcome = tx.execute(state -> jdbc.queryForObject(sql, String.class, arguments));
        RuntimeException refusal = switch (outcome) {
            case "NOT_FOUND" -> new ResourceNotFoundException("Record", "");
            case "STALE" -> new ConflictException("Someone else changed this while you were working on it. "
                    + "Nothing of theirs or yours was saved over: reload to see their change, then make yours again.");
            case "DECIDED" -> new ConflictException("Someone has already dealt with this alert.");
            case "DECISION" -> new BusinessRuleException("Acknowledge or dismiss it.");
            case "NOTE", "REASON" -> new BusinessRuleException("Say why.");
            case "SEVERITY" -> new BusinessRuleException("Choose a severity.");
            case "RETENTION" -> new BusinessRuleException("Sign-ins are kept from 7 to 365 days.");
            case "ACCOUNTS" -> new BusinessRuleException("Count from 3 to 1,000 accounts.");
            case "MINUTES" -> new BusinessRuleException("Count over 1 to 1,440 minutes.");
            case "TITLE", "DESCRIPTION", "CATEGORY", "FUTURE", "UNKNOWN_ORGANISATION" ->
                    new BusinessRuleException("The incident could not be made from this alert.");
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

    private static String correlation() {
        return MDC.get(CorrelationIdFilter.MDC_KEY);
    }

    private static UUID uuid(ResultSet rows, String column) throws SQLException {
        return rows.getObject(column, UUID.class);
    }

    private static Instant instant(ResultSet rows, String column) throws SQLException {
        Timestamp value = rows.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
