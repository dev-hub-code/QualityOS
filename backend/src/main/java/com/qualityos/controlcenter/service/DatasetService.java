package com.qualityos.controlcenter.service;

import com.qualityos.common.exception.BusinessRuleException;
import com.qualityos.common.exception.ConflictException;
import com.qualityos.common.exception.ErrorCode;
import com.qualityos.common.exception.QualityOsException;
import com.qualityos.common.exception.ResourceNotFoundException;
import com.qualityos.controlcenter.dto.AnalyticsDtos.AccessClose;
import com.qualityos.controlcenter.dto.AnalyticsDtos.AccessDecision;
import com.qualityos.controlcenter.dto.AnalyticsDtos.AccessRequest;
import com.qualityos.controlcenter.dto.AnalyticsDtos.AnalyticsExport;
import com.qualityos.controlcenter.dto.AnalyticsDtos.Dataset;
import com.qualityos.controlcenter.dto.AnalyticsDtos.DatasetAccess;
import com.qualityos.controlcenter.dto.AnalyticsDtos.DatasetColumn;
import com.qualityos.controlcenter.dto.AnalyticsDtos.DatasetRole;
import com.qualityos.controlcenter.dto.AnalyticsDtos.Definition;
import com.qualityos.controlcenter.dto.AnalyticsDtos.ExportFile;
import com.qualityos.controlcenter.dto.AnalyticsDtos.ExportRequest;
import com.qualityos.controlcenter.dto.AnalyticsDtos.PreviewRequest;
import com.qualityos.controlcenter.dto.AnalyticsDtos.Report;
import com.qualityos.controlcenter.dto.AnalyticsDtos.ReportChange;
import com.qualityos.controlcenter.dto.AnalyticsDtos.ReportRequest;
import com.qualityos.controlcenter.dto.AnalyticsDtos.ReportResult;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Datasets, reports and exports. The database decides who reads a dataset (access rule 7: opened to a role, by the
 * team that owns the data) and keeps every export; this reads the rows it allows and works out the figures.
 */
@Service
public class DatasetService {

    private static final ZoneId ZONE = ZoneId.of("Asia/Kolkata");
    /** Figures span whole months, at most two years at a time. */
    private static final int MAX_MONTHS = 24;
    /** Rows returned to the page. An export carries them all. */
    static final int SHOWN = 1000;
    private static final String NOT_READABLE =
            "This dataset is not open to any of your roles. Ask for it on the Datasets page.";

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final JsonMapper json;
    private final RowMapper<DatasetAccess> accessMapper = (rows, row) -> new DatasetAccess(
            rows.getObject("id", UUID.class), rows.getString("dataset_code"), rows.getString("dataset_name"),
            rows.getObject("role_id", UUID.class), rows.getString("role_code"), rows.getString("role_name"),
            rows.getString("status"), rows.getString("requested_by"), rows.getString("request_reason"),
            instant(rows, "requested_at"), rows.getString("decided_by"), instant(rows, "decided_at"),
            rows.getString("decision_note"), rows.getString("closed_by"), instant(rows, "closed_at"),
            rows.getString("closed_reason"), rows.getBoolean("may_decide"), rows.getBoolean("may_close"),
            rows.getLong("version"));
    private final RowMapper<Report> reportMapper;

    DatasetService(JdbcTemplate jdbc, PlatformTransactionManager transactionManager, JsonMapper json) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(transactionManager);
        this.json = json;
        this.reportMapper = (rows, row) -> new Report(rows.getObject("id", UUID.class), rows.getString("number"),
                rows.getString("name"), rows.getString("description"), rows.getString("dataset_code"),
                rows.getString("dataset_name"), json.readValue(rows.getString("definition"), Definition.class),
                rows.getBoolean("shared"), rows.getString("owner"), rows.getBoolean("mine"), rows.getBoolean("readable"),
                instant(rows, "created_at"), instant(rows, "updated_at"), rows.getLong("version"));
    }

    public List<Dataset> datasets() {
        return tx.execute(state -> jdbc.query("SELECT * FROM control_center.dataset_list()", (rows, row) -> new Dataset(
                rows.getString("code"), rows.getString("name"), rows.getString("description"), rows.getString("grain"),
                rows.getString("owner_permission"), rows.getString("owner_area"), rows.getBoolean("readable"),
                rows.getBoolean("owns"), json.readValue(rows.getString("columns"), new TypeReference<List<DatasetColumn>>() { }))));
    }

    private Dataset dataset(String code) {
        return datasets().stream().filter(dataset -> dataset.code().equals(code)).findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Dataset", code));
    }

    public List<DatasetAccess> access() {
        return tx.execute(state -> jdbc.query("SELECT * FROM control_center.dataset_access_list()", accessMapper));
    }

    private DatasetAccess accessEntry(UUID id) {
        return access().stream().filter(entry -> entry.id().equals(id)).findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Dataset access", id));
    }

    public List<DatasetRole> roles() {
        return tx.execute(state -> jdbc.query("SELECT * FROM control_center.dataset_roles()", (rows, row) ->
                new DatasetRole(rows.getObject("id", UUID.class), rows.getString("code"), rows.getString("name"))));
    }

    public DatasetAccess request(String code, AccessRequest request) {
        String outcome = call("SELECT control_center.dataset_access_request(?, ?, ?)", code, request.roleId(),
                request.reason().trim());
        return accessEntry(UUID.fromString(outcome.substring(3)));
    }

    public DatasetAccess decide(UUID id, AccessDecision decision) {
        call("SELECT control_center.dataset_access_decide(?, ?, ?, ?)", id, decision.version(), decision.decision(),
                decision.note());
        return accessEntry(id);
    }

    public DatasetAccess close(UUID id, AccessClose close) {
        call("SELECT control_center.dataset_access_close(?, ?, ?)", id, close.version(), close.reason().trim());
        return accessEntry(id);
    }

    public List<Report> reports() {
        return tx.execute(state -> jdbc.query("SELECT * FROM control_center.report_list()", reportMapper));
    }

    public Report report(UUID id) {
        return reports().stream().filter(report -> report.id().equals(id)).findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Report", id));
    }

    public Report create(ReportRequest request) {
        Definition definition = ReportEngine.check(request.definition(), dataset(request.datasetCode()).columns());
        String outcome = call("SELECT control_center.report_create(?, ?, ?, ?::jsonb, ?)", request.name().trim(),
                request.description(), request.datasetCode(), json.writeValueAsString(definition), request.shared());
        return report(UUID.fromString(outcome.substring(3)));
    }

    public Report change(UUID id, ReportChange change) {
        Report current = report(id);
        Definition definition = ReportEngine.check(change.definition(), dataset(current.datasetCode()).columns());
        call("SELECT control_center.report_save(?, ?, ?, ?, ?::jsonb, ?)", id, change.version(), change.name().trim(),
                change.description(), json.writeValueAsString(definition), change.shared());
        return report(id);
    }

    public void delete(UUID id, long version) {
        call("SELECT control_center.report_delete(?, ?)", id, version);
    }

    public ReportResult preview(PreviewRequest request) {
        Dataset dataset = dataset(request.datasetCode());
        Definition definition = ReportEngine.check(request.definition(), dataset.columns());
        return result(dataset, definition, request.from(), request.to(), true);
    }

    public ReportResult result(UUID id, LocalDate from, LocalDate to) {
        Report report = report(id);
        Dataset dataset = dataset(report.datasetCode());
        return result(dataset, ReportEngine.check(report.definition(), dataset.columns()), from, to, true);
    }

    private ReportResult result(Dataset dataset, Definition definition, LocalDate from, LocalDate to, boolean cut) {
        LocalDate[] period = period(from, to);
        ReportEngine.Table table = table(dataset, definition, period);
        boolean truncated = cut && table.rows().size() > SHOWN;
        return new ReportResult(dataset.code(), period[0], period[1], table.grouped(), table.chart(), table.columns(),
                truncated ? table.rows().subList(0, SHOWN) : table.rows(), table.sourceRows(), truncated);
    }

    private ReportEngine.Table table(Dataset dataset, Definition definition, LocalDate[] period) {
        if (!dataset.readable()) {
            throw new QualityOsException(ErrorCode.FORBIDDEN, NOT_READABLE);
        }
        List<Map<String, Object>> rows = tx.execute(state -> jdbc.query(
                "SELECT value::text FROM control_center.dataset_rows(?, ?, ?) AS value",
                (result, row) -> json.readValue(result.getString(1), new TypeReference<Map<String, Object>>() { }),
                dataset.code(), period[0], period[1]));
        return ReportEngine.run(definition, dataset.columns(), rows);
    }

    /** Whole months: from the first of the first month to the last of the last. A year to today by default. */
    static LocalDate[] period(LocalDate from, LocalDate to) {
        LocalDate end = (to == null ? LocalDate.now(ZONE) : to).withDayOfMonth(1);
        LocalDate start = (from == null ? end.minusMonths(11) : from).withDayOfMonth(1);
        if (start.isAfter(end)) {
            throw new BusinessRuleException("The period ends before it starts.");
        }
        if (ChronoUnit.MONTHS.between(start, end) >= MAX_MONTHS) {
            throw new BusinessRuleException("Choose at most " + MAX_MONTHS + " months at a time.");
        }
        return new LocalDate[] {start, end.plusMonths(1).minusDays(1)};
    }

    public AnalyticsExport export(UUID id, ExportRequest request) {
        Report report = report(id);
        Dataset dataset = dataset(report.datasetCode());
        LocalDate[] period = period(request.from(), request.to());
        ReportEngine.Table table = table(dataset, ReportEngine.check(report.definition(), dataset.columns()), period);
        String file = report.number().toLowerCase() + "-" + period[0].toString().substring(0, 7) + "-to-"
                + period[1].toString().substring(0, 7) + ".csv";
        String outcome = call("SELECT control_center.analytics_export_record(?, ?, ?, ?, ?, ?, ?, ?)", id, dataset.code(),
                period[0], period[1], request.reason().trim(), table.rows().size(), file,
                ReportEngine.csv(table).getBytes(StandardCharsets.UTF_8));
        UUID created = UUID.fromString(outcome.substring(3));
        return exports().stream().filter(entry -> entry.id().equals(created)).findFirst().orElseThrow();
    }

    public List<AnalyticsExport> exports() {
        return tx.execute(state -> jdbc.query("SELECT * FROM control_center.analytics_export_list()",
                (rows, row) -> new AnalyticsExport(rows.getObject("id", UUID.class),
                        rows.getObject("report_id", UUID.class), rows.getString("report_name"),
                        rows.getString("dataset_code"), rows.getString("dataset_name"),
                        rows.getObject("period_from", LocalDate.class), rows.getObject("period_to", LocalDate.class),
                        rows.getString("exported_by"), rows.getString("reason"), rows.getInt("row_count"),
                        rows.getString("file_name"), instant(rows, "created_at"), instant(rows, "expires_at"),
                        rows.getBoolean("available"), rows.getBoolean("mine"))));
    }

    /** Only whoever made it, within seven days, and while the dataset is still open to them. */
    public ExportFile file(UUID id) {
        return tx.execute(state -> jdbc.query("SELECT * FROM control_center.analytics_export_file(?)",
                (rows, row) -> new ExportFile(rows.getString("file_name"), rows.getBytes("content")), id))
                .stream().findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Export file", id));
    }

    public int eraseDue() {
        Integer erased = tx.execute(state -> jdbc.queryForObject(
                "SELECT control_center.analytics_export_erase_due()", Integer.class));
        return erased == null ? 0 : erased;
    }

    private String call(String sql, Object... arguments) {
        String outcome = tx.execute(state -> jdbc.queryForObject(sql, String.class, arguments));
        if (outcome != null && outcome.startsWith("OK")) {
            return outcome;
        }
        throw switch (String.valueOf(outcome)) {
            case "NOT_FOUND" -> new ResourceNotFoundException("Record", "");
            case "STALE" -> new ConflictException("Someone else changed this while you were working on it. "
                    + "Nothing of theirs or yours was saved over: reload to see their change, then make yours again.");
            case "ALREADY" -> new ConflictException("This dataset is already asked for, or open, for that role.");
            case "DECIDED" -> new ConflictException("Someone has already decided this request.");
            case "CLOSED" -> new ConflictException("This dataset is no longer open to that role.");
            case "NOT_OWNER" -> new QualityOsException(ErrorCode.FORBIDDEN,
                    "Only the team that owns this data decides who reads it.");
            case "NOT_OPEN" -> new QualityOsException(ErrorCode.FORBIDDEN, NOT_READABLE);
            case "NOT_YOURS" -> new QualityOsException(ErrorCode.FORBIDDEN, "Only whoever made a report changes it.");
            case "OWN_REQUEST" -> new BusinessRuleException(
                    "You asked for this; someone else in the team that owns the data decides.");
            case "SUPER_ROLE" -> new BusinessRuleException("Super Admin reads every dataset already.");
            case "INACTIVE_ROLE" -> new BusinessRuleException("That role is inactive, so it gives nothing to open.");
            case "NOTE" -> new BusinessRuleException("Say why it is refused.");
            case "REASON" -> new BusinessRuleException("Give a reason.");
            case "NAME" -> new BusinessRuleException("Give the report a name.");
            case "DECISION" -> new BusinessRuleException("Open or refuse it.");
            default -> new IllegalStateException("Unexpected outcome " + outcome);
        };
    }

    private static Instant instant(ResultSet rows, String column) throws SQLException {
        Timestamp value = rows.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
