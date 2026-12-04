package com.qualityos.controlcenter.dto;

import java.math.BigDecimal;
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

    /** One measure's figure for one month. No value: nothing to measure. Basis: how many records a share is of. */
    public record Figure(String month, boolean soFar, BigDecimal value, Long basis) {
    }

    public record Line(Measure measure, List<Figure> figures) {
    }

    public record Scorecard(Unit unit, List<String> months, List<Line> lines) {
    }
}
