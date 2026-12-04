package com.qualityos.controlcenter.service;

import com.qualityos.common.config.CorrelationIdFilter;
import com.qualityos.common.exception.BusinessRuleException;
import com.qualityos.common.exception.ResourceNotFoundException;
import com.qualityos.controlcenter.dto.PerformanceDtos.Figure;
import com.qualityos.controlcenter.dto.PerformanceDtos.Line;
import com.qualityos.controlcenter.dto.PerformanceDtos.Measure;
import com.qualityos.controlcenter.dto.PerformanceDtos.Overview;
import com.qualityos.controlcenter.dto.PerformanceDtos.Scorecard;
import com.qualityos.controlcenter.dto.PerformanceDtos.Target;
import com.qualityos.controlcenter.dto.PerformanceDtos.TargetRequest;
import com.qualityos.controlcenter.dto.PerformanceDtos.Unit;
import com.qualityos.subscription.service.PlatformStepUp;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Department performance. What the reader sees, and every figure, is decided by the database: departments and teams
 * their roles reach, or their own department.
 */
@Service
public class PerformanceService {

    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final PlatformStepUp stepUp;

    PerformanceService(JdbcTemplate jdbc, PlatformTransactionManager transactionManager, PlatformStepUp stepUp) {
        this.jdbc = jdbc;
        this.stepUp = stepUp;
        this.tx = new TransactionTemplate(transactionManager);
    }

    public Overview overview() {
        return tx.execute(status -> new Overview(units(), measures()));
    }

    public Scorecard scorecard(UUID department, UUID team, int months) {
        return tx.execute(status -> {
            Unit unit = units().stream()
                    .filter(candidate -> candidate.departmentId().equals(department)
                            && Objects.equals(candidate.teamId(), team))
                    .findFirst()
                    .orElseThrow(() -> new ResourceNotFoundException("Department", String.valueOf(department)));
            Map<String, List<Figure>> figures = new LinkedHashMap<>();
            jdbc.query("SELECT * FROM control_center.performance_scorecard(?, ?, ?)", rows -> {
                String month = rows.getDate("month").toLocalDate().toString().substring(0, 7);
                boolean soFar = rows.getBoolean("so_far");
                long basis = rows.getLong("basis");
                Long basisOrNull = rows.wasNull() ? null : basis;
                BigDecimal value = rows.getBigDecimal("value");
                figures.computeIfAbsent(rows.getString("measure_code"), code -> new ArrayList<>())
                        .add(new Figure(month, soFar, plain(value), basisOrNull, rows.getString("target_comparison"),
                                plain(rows.getBigDecimal("target_value")), (Boolean) rows.getObject("met")));
            }, department, team, months);
            List<Line> lines = measures().stream()
                    .filter(measure -> figures.containsKey(measure.code()))
                    .map(measure -> new Line(measure, figures.get(measure.code())))
                    .toList();
            // Every month asked for, recorded or not, and this one.
            LocalDate thisMonth = LocalDate.now(INDIA).withDayOfMonth(1);
            List<String> shown = new ArrayList<>();
            for (int back = months; back >= 0; back--) {
                shown.add(thisMonth.minusMonths(back).toString().substring(0, 7));
            }
            return new Scorecard(unit, shown, lines);
        });
    }

    /** 50.0 as 50, 12.50 as 12.5. */
    private static BigDecimal plain(BigDecimal value) {
        if (value == null) {
            return null;
        }
        BigDecimal stripped = value.stripTrailingZeros();
        return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
    }

    public List<Target> targets(UUID department) {
        return tx.execute(status -> {
            boolean seen = units().stream()
                    .anyMatch(unit -> unit.departmentId().equals(department) && unit.teamId() == null);
            if (!seen) {
                throw new ResourceNotFoundException("Department", String.valueOf(department));
            }
            return jdbc.query("SELECT * FROM control_center.performance_targets_of(?)", (rows, row) -> new Target(
                    rows.getString("measure_code"), rows.getString("comparison"), plain(rows.getBigDecimal("value")),
                    rows.getDate("from_month").toLocalDate().toString().substring(0, 7), rows.getString("set_by"),
                    rows.getTimestamp("set_at").toInstant(), rows.getString("reason")), department);
        });
    }

    public List<Target> setTarget(UUID department, TargetRequest request, String address) {
        stepUp.require();
        String outcome = tx.execute(status -> jdbc.queryForObject(
                "SELECT control_center.performance_target_save(?, ?, ?, ?, ?, ?, ?, ?)", String.class, department,
                request.measureCode(), request.comparison(), "NONE".equals(request.comparison()) ? null : request.value(),
                LocalDate.parse(request.fromMonth() + "-01"), request.reason(), address, MDC.get(CorrelationIdFilter.MDC_KEY)));
        RuntimeException refusal = switch (String.valueOf(outcome)) {
            case "OK" -> null;
            case "NOT_FOUND" -> new ResourceNotFoundException("Department", String.valueOf(department));
            case "OWN_DEPARTMENT" -> new BusinessRuleException(
                    "You are in this department, so its targets are set by someone outside it.");
            case "MEASURE" -> new BusinessRuleException("That measure is not one of this department's.");
            case "COMPARISON" -> new BusinessRuleException("A target is at least or at most a figure, or none.");
            case "VALUE" -> new BusinessRuleException(
                    "Give a figure of 0 or more (a share at most 100), or none to take the target away.");
            case "PAST" -> new BusinessRuleException(
                    "A target starts this month or later: months already recorded keep the target they had.");
            case "REASON" -> new BusinessRuleException("Say why, in up to 500 characters.");
            default -> new IllegalStateException("Unexpected outcome " + outcome);
        };
        if (refusal != null) {
            throw refusal;
        }
        return targets(department);
    }

    /** Records the complete months not yet recorded. Returns how many. */
    public int recordDue() {
        Integer recorded = tx.execute(status -> jdbc.queryForObject(
                "SELECT control_center.performance_record_due()", Integer.class));
        return recorded == null ? 0 : recorded;
    }

    private List<Unit> units() {
        return jdbc.query("SELECT * FROM control_center.performance_units()", (rows, row) -> new Unit(
                rows.getObject("department_id", UUID.class), rows.getString("department_code"),
                rows.getString("department_name"), rows.getObject("team_id", UUID.class), rows.getString("team_name")));
    }

    private List<Measure> measures() {
        return jdbc.query("SELECT * FROM control_center.performance_measure_list()", (rows, row) -> new Measure(
                rows.getString("code"), rows.getString("department_code"), rows.getString("name"),
                rows.getString("description"), rows.getString("unit"), rows.getString("better")));
    }
}
