package com.qualityos.controlcenter.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.qualityos.common.exception.BusinessRuleException;
import com.qualityos.controlcenter.dto.AnalyticsDtos.DatasetColumn;
import com.qualityos.controlcenter.dto.AnalyticsDtos.Definition;
import com.qualityos.controlcenter.dto.AnalyticsDtos.Filter;
import com.qualityos.controlcenter.dto.AnalyticsDtos.Measure;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ReportEngineTest {

    private static final List<DatasetColumn> COLUMNS = List.of(
            new DatasetColumn("month", "Month", "MONTH", ""),
            new DatasetColumn("organisation", "Organisation", "TEXT", ""),
            new DatasetColumn("invoiced", "Invoiced", "NUMBER", ""),
            new DatasetColumn("missed", "Missed", "BOOLEAN", ""));

    private static Map<String, Object> row(String month, String organisation, Object invoiced, boolean missed) {
        Map<String, Object> row = new HashMap<>();
        row.put("month", month);
        row.put("organisation", organisation);
        row.put("invoiced", invoiced);
        row.put("missed", missed);
        return row;
    }

    private static final List<Map<String, Object>> ROWS = List.of(
            row("2026-02", "Acme", 100, false), row("2026-01", "Acme", 50.5, true), row("2026-01", "Beta", null, false),
            row("2026-02", "=cmd()", 30, true));

    private static ReportEngine.Table run(Definition definition) {
        return ReportEngine.run(ReportEngine.check(definition, COLUMNS), COLUMNS, ROWS);
    }

    @Test
    void groupsByMonthInOrderAndAddsUp() {
        ReportEngine.Table table = run(new Definition(null, null, "month", new Measure("SUM", "invoiced"), "LINE", null, null));
        assertThat(table.grouped()).isTrue();
        assertThat(table.columns().get(1).label()).isEqualTo("Total invoiced");
        assertThat(table.rows()).containsExactly(List.of("2026-01", new BigDecimal("50.5")),
                List.of("2026-02", new BigDecimal("130")));
        assertThat(table.sourceRows()).isEqualTo(4);
    }

    @Test
    void ranksTextGroupsByTheirMeasureAndLeavesEmptyValuesOutOfAverages() {
        ReportEngine.Table table = run(new Definition(null, null, "organisation", new Measure("AVG", "invoiced"), "BAR", null, null));
        assertThat(table.rows()).containsExactly(List.of("Acme", new BigDecimal("75.25")),
                List.of("=cmd()", new BigDecimal("30.00")), java.util.Arrays.asList("Beta", null));
        ReportEngine.Table counted = run(new Definition(null, null, "organisation", null, "BAR", null, null));
        assertThat(counted.rows().getFirst()).isEqualTo(List.of("Acme", BigDecimal.valueOf(2)));
    }

    @Test
    void filtersByTypeAndShowsChosenColumns() {
        ReportEngine.Table table = run(new Definition(List.of("organisation", "invoiced"),
                List.of(new Filter("invoiced", "GTE", "50"), new Filter("missed", "EQ", "false")), null, null, null, null, null));
        assertThat(table.grouped()).isFalse();
        assertThat(table.rows()).containsExactly(List.of("Acme", 100));
        ReportEngine.Table words = run(new Definition(List.of("organisation"),
                List.of(new Filter("organisation", "CONTAINS", "ACM"), new Filter("month", "LT", "2026-02")), null, null,
                null, null, null));
        assertThat(words.rows()).containsExactly(List.of("Acme"));
        ReportEngine.Table empty = run(new Definition(List.of("organisation"),
                List.of(new Filter("invoiced", "EMPTY", null)), null, null, null, null, null));
        assertThat(empty.rows()).containsExactly(List.of("Beta"));
    }

    @Test
    void refusesWhatTheDatasetCannotAnswer() {
        assertThatThrownBy(() -> run(new Definition(List.of("email"), null, null, null, null, null, null)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("no column email");
        assertThatThrownBy(() -> run(new Definition(null, null, "organisation", new Measure("SUM", "organisation"), null, null, null)))
                .isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> run(new Definition(null, null, "organisation", null, "LINE", null, null)))
                .hasMessageContaining("month or a date");
        assertThatThrownBy(() -> run(new Definition(null, null, null, null, "BAR", null, null)))
                .hasMessageContaining("grouped");
        assertThatThrownBy(() -> run(new Definition(null, List.of(new Filter("organisation", "GT", "A")), null, null, null, null, null)))
                .isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> run(new Definition(null, List.of(new Filter("invoiced", "EQ", "lots")), null, null, null, null, null)))
                .hasMessageContaining("number");
    }

    @Test
    void writesCsvThatASpreadsheetWillNotRun() {
        String csv = ReportEngine.csv(run(new Definition(List.of("organisation", "invoiced", "missed"), null, null, null, null, null, null)));
        assertThat(csv.lines().toList()).containsExactly("\"Organisation\",\"Invoiced\",\"Missed\"", "\"Acme\",100,false",
                "\"Acme\",50.5,true", "\"Beta\",,false", "\"'=cmd()\",30,true");
    }

    @Test
    void periodsAreWholeMonthsAndAtMostTwoYears() {
        assertThat(DatasetService.period(LocalDate.of(2026, 1, 15), LocalDate.of(2026, 2, 3)))
                .containsExactly(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 2, 28));
        assertThatThrownBy(() -> DatasetService.period(LocalDate.of(2024, 1, 1), LocalDate.of(2026, 1, 1)))
                .hasMessageContaining("24 months");
        assertThatThrownBy(() -> DatasetService.period(LocalDate.of(2026, 3, 1), LocalDate.of(2026, 1, 1)))
                .hasMessageContaining("ends before");
    }

    private static final List<DatasetColumn> KEYED = COLUMNS;

    private static Map<String, Object> keyed(String month, String organisation, String key, Object invoiced) {
        Map<String, Object> row = row(month, organisation, invoiced, false);
        row.put(ReportEngine.ORGANISATION_KEY, key);
        return row;
    }

    @Test
    void aSegmentKeepsRowsByMonthAndOrganisationKeyNotByName() {
        // Two organisations share a name; only the first was in the segment, and only in January.
        List<Map<String, Object>> rows = List.of(keyed("2026-01", "Acme", "a1", 10), keyed("2026-01", "Acme", "a2", 20),
                keyed("2026-02", "Acme", "a1", 30), keyed("2026-01", "Prospect", null, 40));
        java.util.UUID id = java.util.UUID.randomUUID();
        java.util.Set<String> members = ReportEngine.members(
                List.of(new Filter("invoiced", "LT", "15")), KEYED, rows);
        assertThat(members).containsExactly("2026-01|a1");

        Definition in = ReportEngine.check(new Definition(List.of("month", "invoiced"),
                List.of(new Filter("organisation", "IN_SEGMENT", id.toString())), null, null, null, null, null), KEYED);
        assertThat(ReportEngine.segments(in)).containsExactly(id);
        assertThat(ReportEngine.run(in, KEYED, rows, Map.of(id, members)).rows())
                .containsExactly(List.of("2026-01", 10));
        Definition out = ReportEngine.check(new Definition(List.of("invoiced"),
                List.of(new Filter("organisation", "NOT_IN_SEGMENT", id.toString())), null, null, null, null, null), KEYED);
        assertThat(ReportEngine.run(out, KEYED, rows, Map.of(id, members)).rows())
                .containsExactly(List.of(20), List.of(30), List.of(40));
    }

    @Test
    void theHiddenKeyIsNeverAColumnAndSegmentsAreOnlyOnTheOrganisation() {
        Definition every = ReportEngine.check(new Definition(null, null, null, null, null, null, null), KEYED);
        assertThat(every.columns()).doesNotContain(ReportEngine.ORGANISATION_KEY);
        assertThat(ReportEngine.run(every, KEYED, List.of(keyed("2026-01", "Acme", "a1", 1))).rows().getFirst())
                .doesNotContain("a1");
        assertThatThrownBy(() -> run(new Definition(List.of("_org"), null, null, null, null, null, null)))
                .isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> run(new Definition(null, List.of(new Filter("invoiced", "IN_SEGMENT",
                java.util.UUID.randomUUID().toString())), null, null, null, null, null)))
                .hasMessageContaining("Only the organisation");
        assertThatThrownBy(() -> run(new Definition(null, List.of(new Filter("organisation", "IN_SEGMENT", "x")),
                null, null, null, null, null))).hasMessageContaining("Choose a segment");
        assertThatThrownBy(() -> ReportEngine.conditions(List.of(new Filter("organisation", "IN_SEGMENT",
                java.util.UUID.randomUUID().toString())), KEYED, false)).hasMessageContaining("not other segments");
    }

    @Test
    void aForecastFollowsALineOfTheMonths() {
        assertThat(run(new Definition(null, null, "month", null, "LINE", 3, null)).grouped()).isTrue();
        assertThat(ReportEngine.check(new Definition(null, null, "month", null, "LINE", 3, null), COLUMNS).forecastMonths())
                .isEqualTo(3);
        assertThatThrownBy(() -> run(new Definition(null, null, "month", null, "BAR", 3, null)))
                .hasMessageContaining("A forecast follows a line");
        assertThatThrownBy(() -> run(new Definition(null, null, "organisation", null, "BAR", 3, null)))
                .hasMessageContaining("A forecast follows a line");
        assertThatThrownBy(() -> run(new Definition(List.of("month"), null, null, null, null, 3, null)))
                .hasMessageContaining("A forecast follows a line");
    }

    @Test
    void splitsEachGroupByASecondColumn() {
        ReportEngine.Table table = run(new Definition(null, null, "month", new Measure("SUM", "invoiced"), "LINE", null,
                "organisation"));
        assertThat(table.columns()).extracting(column -> column.name()).containsExactly("month", "organisation", "value");
        // Months in order; within each, organisations by their total over every month, largest first.
        assertThat(table.rows()).containsExactly(
                List.of("2026-01", "Acme", new BigDecimal("50.5")), java.util.Arrays.asList("2026-01", "Beta", null),
                List.of("2026-02", "Acme", new BigDecimal("100")), List.of("2026-02", "=cmd()", new BigDecimal("30")));
        assertThat(table.series()).extracting(series -> series.value()).containsExactly("Acme", "=cmd()", "Beta");
        assertThat(table.series()).noneMatch(series -> series.other());
        assertThat(table.chartRows()).contains(List.of("2026-02", 1, new BigDecimal("30")));
        assertThat(ReportEngine.csv(table)).startsWith("\"Month\",\"Organisation\",\"Total invoiced\"\n");
    }

    @Test
    void aChartShowsSevenSplitValuesAndTheRestTogether() {
        List<Map<String, Object>> rows = new java.util.ArrayList<>();
        for (int i = 1; i <= 10; i++) {
            rows.add(row("2026-01", "Org " + i, i * 10, false));
            rows.add(row("2026-01", "Org " + i, i, false));
        }
        Definition definition = ReportEngine.check(
                new Definition(null, null, "month", new Measure("AVG", "invoiced"), "BAR", null, "organisation"), COLUMNS);
        ReportEngine.Table table = ReportEngine.run(definition, COLUMNS, rows);
        assertThat(table.rows()).hasSize(10);
        assertThat(table.series()).hasSize(ReportEngine.SERIES);
        assertThat(table.series().getFirst().value()).isEqualTo("Org 10");
        assertThat(table.series().getLast().other()).isTrue();
        // The rest are Org 1 to 3: the average of their own rows, not of their averages' figures.
        assertThat(table.chartRows().getLast()).isEqualTo(List.of("2026-01", 7, new BigDecimal("11.00")));
    }

    @Test
    void aSplitNeedsAGroupAnotherColumnAndNoForecast() {
        assertThatThrownBy(() -> run(new Definition(null, null, null, null, "NONE", null, "organisation")))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Group the rows");
        assertThatThrownBy(() -> run(new Definition(null, null, "month", null, "BAR", null, "month")))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("different column");
        assertThatThrownBy(() -> run(new Definition(null, null, "month", null, "LINE", 3, "organisation")))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("take away the split");
        assertThatThrownBy(() -> run(new Definition(null, null, "month", null, "BAR", null, "nowhere")))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("no column nowhere");
    }

    @Test
    void aScheduledRunCoversTheCompleteMonthsBeforeItsDayInIndia() {
        // 1 March, 09:00 in India is still 28 February in London; the run covers February all the same.
        java.time.Instant due = java.time.ZonedDateTime.of(2026, 3, 1, 9, 0, 0, 0, java.time.ZoneId.of("Asia/Kolkata"))
                .toInstant();
        assertThat(DatasetService.scheduledPeriod(1, due))
                .containsExactly(LocalDate.of(2026, 2, 1), LocalDate.of(2026, 2, 28));
        assertThat(DatasetService.scheduledPeriod(3, due))
                .containsExactly(LocalDate.of(2025, 12, 1), LocalDate.of(2026, 2, 28));
    }
}
