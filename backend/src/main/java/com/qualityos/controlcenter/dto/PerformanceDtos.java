package com.qualityos.controlcenter.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Department performance: fixed measures over each department's records, month by month. */
public final class PerformanceDtos {

    private PerformanceDtos() {
    }

    /** What is measured. No department code: measured for every department and team. */
    public record Measure(String code, String departmentCode, String name, String description, String unit,
            String better) {
    }

    /** A department as a whole (no team), or one of its teams, that the reader may see. */
    public record Unit(UUID departmentId, String departmentCode, String departmentName, UUID teamId, String teamName) {
    }

    public record Overview(List<Unit> units, List<Measure> measures) {
    }

    /**
     * One measure's figure for one month. No value: nothing to measure. Basis: how many records a share is of. The target
     * it had, if any, and whether it was met: as recorded for a complete month, as it stands for the current one.
     */
    public record Figure(String month, boolean soFar, BigDecimal value, Long basis, String targetComparison,
            BigDecimal targetValue, Boolean met) {
    }

    /** A target set for a department and measure from a month ("YYYY-MM") on. NONE: no target from then. */
    public record Target(String measureCode, String comparison, BigDecimal value, String fromMonth, String setBy,
            Instant setAt, String reason) {
    }

    public record TargetRequest(
            @NotBlank String measureCode,
            @NotBlank @Pattern(regexp = "AT_LEAST|AT_MOST|NONE") String comparison,
            @DecimalMin("0") BigDecimal value,
            @NotBlank @Pattern(regexp = "\\d{4}-(0[1-9]|1[0-2])") String fromMonth,
            @NotBlank @Size(max = 500) String reason) {
    }

    public record Line(Measure measure, List<Figure> figures) {
    }

    public record Scorecard(Unit unit, List<String> months, List<Line> lines) {
    }
}
