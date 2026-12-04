package com.qualityos.controlcenter.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Datasets, who may read them, the reports saved over them, and their exports. */
public final class AnalyticsDtos {

    private AnalyticsDtos() {
    }

    public record DatasetColumn(String name, String label, String type, String description) {
    }

    public record Dataset(String code, String name, String description, String grain, String ownerPermission,
            String ownerArea, boolean readable, boolean owns, List<DatasetColumn> columns) {
    }

    public record DatasetAccess(UUID id, String datasetCode, String datasetName, UUID roleId, String roleCode,
            String roleName, String status, String requestedBy, String requestReason, Instant requestedAt,
            String decidedBy, Instant decidedAt, String decisionNote, String closedBy, Instant closedAt,
            String closedReason, boolean mayDecide, boolean mayClose, long version) {
    }

    public record DatasetRole(UUID id, String code, String name) {
    }

    public record AccessRequest(@NotNull UUID roleId, @NotBlank @Size(max = 1000) String reason) {
    }

    public record AccessDecision(@NotNull Long version, @NotNull @Pattern(regexp = "OPEN|REFUSE") String decision,
            @Size(max = 1000) String note) {
    }

    public record AccessClose(@NotNull Long version, @NotBlank @Size(max = 1000) String reason) {
    }

    /**
     * One condition on a column. A value is compared as the column's type; for a segment, the column is the
     * organisation and the value the segment's id.
     */
    public record Filter(@NotBlank String column,
            @NotNull @Pattern(regexp = "EQ|NE|GT|GTE|LT|LTE|CONTAINS|EMPTY|NOT_EMPTY|IN_SEGMENT|NOT_IN_SEGMENT") String op,
            String value) {
    }

    public record Measure(@NotNull @Pattern(regexp = "COUNT|SUM|AVG|MIN|MAX") String fn, String column) {
    }

    /**
     * What a report shows. Without a group, the chosen columns of each row; with one, a measure for each value of the
     * grouping column, drawn as bars, or as a line when the group is a month. {@code splitBy} splits each group's figure
     * by a second column, drawn as one bar or line for each of its values. A line over the dataset's month, not split,
     * may carry on as a forecast for up to twelve months.
     */
    public record Definition(@Size(max = 30) List<String> columns, @Valid @Size(max = 20) List<Filter> filters,
            String groupBy, @Valid Measure measure, @Pattern(regexp = "NONE|BAR|LINE") String chart,
            @Min(1) @Max(12) Integer forecastMonths, String splitBy) {
    }

    public record Report(UUID id, String number, String name, String description, String datasetCode,
            String datasetName, Definition definition, boolean shared, String owner, boolean mine, boolean readable,
            Instant createdAt, Instant updatedAt, long version) {
    }

    public record ReportRequest(@NotBlank @Size(max = 120) String name, @Size(max = 1000) String description,
            @NotBlank String datasetCode, @NotNull @Valid Definition definition, Boolean shared) {
    }

    public record ReportChange(@NotNull Long version, @NotBlank @Size(max = 120) String name,
            @Size(max = 1000) String description, @NotNull @Valid Definition definition, Boolean shared) {
    }

    public record ResultColumn(String name, String label, String type) {
    }

    /**
     * A report's figures over whole months. {@code sourceRows} counts the dataset's rows after the filters;
     * {@code truncated} says only the first rows are shown, while an export carries them all. A split report's rows are
     * its group, split value and figure; its chart draws {@code series}, at most eight, each row of {@code chartRows}
     * being a group, the index of its series and the figure.
     */
    public record ReportResult(String datasetCode, LocalDate from, LocalDate to, boolean grouped, String chart,
            List<ResultColumn> columns, List<List<Object>> rows, int sourceRows, boolean truncated, Forecast forecast,
            List<Series> series, List<List<Object>> chartRows) {
    }

    /** One bar or line of a split chart: a value of the split column, or all the others together. */
    public record Series(Object value, boolean other) {
    }

    /** A month ahead: the trend's figure and the range it falls in four times out of five. */
    public record ForecastPoint(String month, BigDecimal value, BigDecimal low, BigDecimal high) {
    }

    /**
     * A straight-line trend over the report's complete months. {@code note} says why there is none; {@code backtestError}
     * is how far off, on average and as a share of the actual figures, the same method was over the last three known
     * months when fitted without them. {@code partialMonth} is the current month, shown but not used.
     */
    public record Forecast(String method, int months, int basedOn, String firstMonth, String lastMonth,
            List<ForecastPoint> points, BigDecimal backtestError, String partialMonth, String note) {
    }

    public record PreviewRequest(@NotBlank String datasetCode, @NotNull @Valid Definition definition, LocalDate from,
            LocalDate to) {
    }

    public record ExportRequest(LocalDate from, LocalDate to, @NotBlank @Size(max = 1000) String reason,
            Boolean includeForecast) {
    }

    /** A named group of organisations: in a month, those with a row of the dataset meeting every condition. */
    public record Segment(UUID id, String number, String name, String description, String datasetCode,
            String datasetName, List<Filter> conditions, boolean shared, String owner, boolean mine, boolean readable,
            Instant createdAt, Instant updatedAt, long version) {
    }

    public record SegmentRequest(@NotBlank @Size(max = 120) String name, @Size(max = 1000) String description,
            @NotBlank String datasetCode, @NotNull @Size(min = 1, max = 20, message = "Give 1 to 20 conditions.") List<@Valid Filter> conditions,
            Boolean shared) {
    }

    public record SegmentChange(@NotNull Long version, @NotBlank @Size(max = 120) String name,
            @Size(max = 1000) String description, @NotNull @Size(min = 1, max = 20, message = "Give 1 to 20 conditions.") List<@Valid Filter> conditions,
            Boolean shared) {
    }

    public record SegmentPreviewRequest(@NotBlank String datasetCode,
            @NotNull @Size(min = 1, max = 20, message = "Give 1 to 20 conditions.") List<@Valid Filter> conditions, LocalDate from, LocalDate to,
            LocalDate month) {
    }

    public record SegmentSize(String month, int organisations) {
    }

    public record SegmentMember(String organisation, int rows) {
    }

    /** How many organisations were in a segment each month, and who they were in one chosen month. */
    public record SegmentResult(String datasetCode, LocalDate from, LocalDate to, String month, List<SegmentSize> sizes,
            List<SegmentMember> members) {
    }

    public record AnalyticsExport(UUID id, UUID reportId, String reportName, String datasetCode, String datasetName,
            LocalDate from, LocalDate to, String exportedBy, String reason, int rows, String fileName, Instant createdAt,
            Instant expiresAt, boolean available, boolean mine) {
    }

    public record ExportFile(String fileName, byte[] content) {
    }

    /**
     * A person's subscription to a report: weekly on Mondays, covering the last complete month, or monthly on the
     * first, covering the last {@code months} complete months. Each run is an export of theirs.
     */
    public record ReportSchedule(UUID id, UUID reportId, String reportNumber, String reportName, String datasetCode,
            String datasetName, String subscriber, boolean mine, String frequency, int months, String reason,
            String status, String pausedReason, Instant pausedAt, Instant nextRunAt, Instant lastRunAt,
            UUID lastExportId, Instant createdAt, long version) {
    }

    /** Subscribes, or with a version changes one's schedule, which also resumes it. */
    public record ScheduleRequest(Long version, @NotNull @Pattern(regexp = "WEEKLY|MONTHLY") String frequency,
            @Min(1) @Max(12) Integer months, @NotBlank @Size(max = 1000) String reason) {
    }
}
