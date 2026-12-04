package com.qualityos.controlcenter.service;

import com.qualityos.common.exception.ResourceNotFoundException;
import com.qualityos.controlcenter.dto.PerformanceDtos.Figure;
import com.qualityos.controlcenter.dto.PerformanceDtos.Line;
import com.qualityos.controlcenter.dto.PerformanceDtos.Measure;
import com.qualityos.controlcenter.dto.PerformanceDtos.Overview;
import com.qualityos.controlcenter.dto.PerformanceDtos.Scorecard;
import com.qualityos.controlcenter.dto.PerformanceDtos.Unit;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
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

    PerformanceService(JdbcTemplate jdbc, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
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
                        .add(new Figure(month, soFar, plain(value), basisOrNull));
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
