package com.qualityos.controlcenter.service;

import com.qualityos.common.config.CorrelationIdFilter;
import com.qualityos.common.exception.BusinessRuleException;
import com.qualityos.common.exception.ConflictException;
import com.qualityos.common.exception.ResourceNotFoundException;
import com.qualityos.controlcenter.dto.CustomerHealthDtos.Choice;
import com.qualityos.controlcenter.dto.CustomerHealthDtos.Counts;
import com.qualityos.controlcenter.dto.CustomerHealthDtos.FollowUp;
import com.qualityos.controlcenter.dto.CustomerHealthDtos.FollowUpRequest;
import com.qualityos.controlcenter.dto.CustomerHealthDtos.Health;
import com.qualityos.controlcenter.dto.CustomerHealthDtos.HealthList;
import com.qualityos.controlcenter.dto.CustomerHealthDtos.Reason;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Customer health: each paying organisation's level and the reasons for it, worked out each day by the database, and
 * who follows it up.
 */
@Service
public class CustomerHealthService {

    private static final Set<String> LEVELS = Set.of("HEALTHY", "WATCH", "AT_RISK");
    private static final Set<String> FOLLOW_UPS = Set.of("MINE", "NOBODY");
    private static final String PAGE = "SELECT * FROM control_center.customer_health_page(?, ?, ?, ?, ?, ?)";

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    CustomerHealthService(JdbcTemplate jdbc, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(transactionManager);
    }

    /** The daily assessment. Returns how many organisations became At risk. */
    public int assess() {
        Integer newly = tx.execute(status -> jdbc.queryForObject(
                "SELECT control_center.customer_health_assess()", Integer.class));
        return newly == null ? 0 : newly;
    }

    public HealthList page(String level, String search, String followUp, int page, int size) {
        if (level != null && !LEVELS.contains(level)) {
            throw new BusinessRuleException("Unknown level.");
        }
        if (followUp != null && !FOLLOW_UPS.contains(followUp)) {
            throw new BusinessRuleException("Followed up by me or by nobody.");
        }
        AtomicReference<Counts> counts = new AtomicReference<>(new Counts(0, 0, 0));
        List<Long> total = new ArrayList<>(List.of(0L));
        List<Health> items = tx.execute(status -> jdbc.query(PAGE, (rows, row) -> {
            total.set(0, rows.getLong("total"));
            counts.set(new Counts(rows.getLong("healthy"), rows.getLong("watch"), rows.getLong("at_risk")));
            return health(rows);
        }, null, level, search, followUp, size, page * size));
        if (items.isEmpty()) {
            // An empty page still says how many there are at each level.
            tx.executeWithoutResult(status -> jdbc.query(PAGE, rows -> {
                counts.set(new Counts(rows.getLong("healthy"), rows.getLong("watch"), rows.getLong("at_risk")));
            }, null, null, null, null, 1, 0));
        }
        return new HealthList(total.getFirst().intValue(), counts.get(), items);
    }

    /** One organisation's health; not found when it is not assessed, as a trial or a closed organisation is not. */
    public Health of(UUID tenant) {
        return tx.execute(status -> jdbc.query(PAGE, (rows, row) -> health(rows), tenant, null, null, null, 1, 0))
                .stream().findFirst().orElseThrow(() -> new ResourceNotFoundException("Customer health", tenant));
    }

    public List<Choice> choices() {
        return tx.execute(status -> jdbc.query("SELECT * FROM control_center.customer_follow_up_choices()",
                (rows, row) -> new Choice(rows.getObject("employee_id", UUID.class), rows.getString("full_name"))));
    }

    public Health followUp(UUID tenant, FollowUpRequest request, String address) {
        String outcome = tx.execute(status -> jdbc.queryForObject(
                "SELECT control_center.customer_follow_up(?, ?, ?, ?, ?, ?)", String.class, tenant,
                request.employeeId(), request.note(), request.version(), address, MDC.get(CorrelationIdFilter.MDC_KEY)));
        switch (String.valueOf(outcome)) {
            case "OK" -> {
            }
            case "UNKNOWN" -> throw new ResourceNotFoundException("Customer health", tenant);
            case "STALE" -> throw new ConflictException("Someone changed this a moment ago. Look again and retry.");
            case "HEALTHY" -> throw new BusinessRuleException("It is healthy: there is nothing to follow up.");
            case "NOTE" -> throw new BusinessRuleException("Keep the note to 1,000 characters.");
            case "EMPLOYEE" -> throw new BusinessRuleException(
                    "Choose an active operator who may see customers.");
            default -> throw new IllegalStateException("Unexpected outcome " + outcome);
        }
        return of(tenant);
    }

    private static Health health(ResultSet rows) throws SQLException {
        List<String> codes = List.of((String[]) rows.getArray("reasons").getArray());
        List<String> labels = List.of((String[]) rows.getArray("reason_labels").getArray());
        List<Reason> reasons = new ArrayList<>();
        for (int i = 0; i < codes.size(); i++) {
            reasons.add(new Reason(codes.get(i), labels.get(i)));
        }
        UUID by = rows.getObject("follow_up_by", UUID.class);
        FollowUp followUp = by == null ? null : new FollowUp(by, rows.getString("follow_up_name"),
                rows.getString("follow_up_note"), instant(rows, "follow_up_at"));
        return new Health(rows.getObject("tenant_id", UUID.class), rows.getString("organisation"),
                rows.getString("plan"), rows.getString("level"), reasons, instant(rows, "level_since"),
                instant(rows, "assessed_at"), followUp, rows.getLong("version"));
    }

    private static Instant instant(ResultSet rows, String column) throws SQLException {
        Timestamp value = rows.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
