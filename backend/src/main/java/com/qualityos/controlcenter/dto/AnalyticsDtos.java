package com.qualityos.controlcenter.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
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

    /** One condition on a column. A value is compared as the column's type. */
    public record Filter(@NotBlank String column,
            @NotNull @Pattern(regexp = "EQ|NE|GT|GTE|LT|LTE|CONTAINS|EMPTY|NOT_EMPTY") String op, String value) {
    }

    public record Measure(@NotNull @Pattern(regexp = "COUNT|SUM|AVG|MIN|MAX") String fn, String column) {
    }

    /**
     * What a report shows. Without a group, the chosen columns of each row; with one, a measure for each value of the
     * grouping column, drawn as bars, or as a line when the group is a month.
     */
    public record Definition(@Size(max = 30) List<String> columns, @Valid @Size(max = 20) List<Filter> filters,
            String groupBy, @Valid Measure measure, @Pattern(regexp = "NONE|BAR|LINE") String chart) {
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
     * {@code truncated} says only the first rows are shown, while an export carries them all.
     */
    public record ReportResult(String datasetCode, LocalDate from, LocalDate to, boolean grouped, String chart,
            List<ResultColumn> columns, List<List<Object>> rows, int sourceRows, boolean truncated) {
    }

    public record PreviewRequest(@NotBlank String datasetCode, @NotNull @Valid Definition definition, LocalDate from,
            LocalDate to) {
    }

    public record ExportRequest(LocalDate from, LocalDate to, @NotBlank @Size(max = 1000) String reason) {
    }

    public record AnalyticsExport(UUID id, UUID reportId, String reportName, String datasetCode, String datasetName,
            LocalDate from, LocalDate to, String exportedBy, String reason, int rows, String fileName, Instant createdAt,
            Instant expiresAt, boolean available, boolean mine) {
    }

    public record ExportFile(String fileName, byte[] content) {
    }
}
