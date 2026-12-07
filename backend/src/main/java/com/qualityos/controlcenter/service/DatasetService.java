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
import com.qualityos.controlcenter.dto.AnalyticsDtos.Filter;
import com.qualityos.controlcenter.dto.AnalyticsDtos.Forecast;
import com.qualityos.controlcenter.dto.AnalyticsDtos.ForecastPoint;
import com.qualityos.controlcenter.dto.AnalyticsDtos.ResultColumn;
import com.qualityos.controlcenter.dto.AnalyticsDtos.Segment;
import com.qualityos.controlcenter.dto.AnalyticsDtos.SegmentChange;
import com.qualityos.controlcenter.dto.AnalyticsDtos.SegmentMember;
import com.qualityos.controlcenter.dto.AnalyticsDtos.SegmentPreviewRequest;
import com.qualityos.controlcenter.dto.AnalyticsDtos.SegmentRequest;
import com.qualityos.controlcenter.dto.AnalyticsDtos.SegmentResult;
import com.qualityos.controlcenter.dto.AnalyticsDtos.SegmentSize;
import com.qualityos.controlcenter.dto.AnalyticsDtos.PreviewRequest;
import com.qualityos.controlcenter.dto.AnalyticsDtos.Report;
import com.qualityos.controlcenter.dto.AnalyticsDtos.ReportChange;
import com.qualityos.controlcenter.dto.AnalyticsDtos.ReportRequest;
import com.qualityos.controlcenter.dto.AnalyticsDtos.ReportResult;
import com.qualityos.controlcenter.dto.AnalyticsDtos.ReportSchedule;
import com.qualityos.controlcenter.dto.AnalyticsDtos.ScheduleRequest;
import com.qualityos.common.tenant.TenantContext;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Datasets, reports, segments and exports. The database decides who reads a dataset (access rule 7: opened to a role, by the
 * team that owns the data) and keeps every export; this reads the rows it allows and works out the figures.
 */
@Service
public class DatasetService {

    private static final Logger log = LoggerFactory.getLogger(DatasetService.class);

    private static final ZoneId ZONE = ZoneId.of("Asia/Kolkata");
    /** Figures span whole months, at most two years at a time. */
    private static final int MAX_MONTHS = 24;
    /** Rows returned to the page. An export carries them all. */
    static final int SHOWN = 1000;
    /** Schedules run in one pass of the job; the rest wait for the next. */
    private static final int DUE_AT_ONCE = 50;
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
    private final RowMapper<Segment> segmentMapper;

    DatasetService(JdbcTemplate jdbc, PlatformTransactionManager transactionManager, JsonMapper json) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(transactionManager);
        this.json = json;
        this.reportMapper = (rows, row) -> new Report(rows.getObject("id", UUID.class), rows.getString("number"),
                rows.getString("name"), rows.getString("description"), rows.getString("dataset_code"),
                rows.getString("dataset_name"), json.readValue(rows.getString("definition"), Definition.class),
                rows.getBoolean("shared"), rows.getString("owner"), rows.getBoolean("mine"), rows.getBoolean("readable"),
                instant(rows, "created_at"), instant(rows, "updated_at"), rows.getLong("version"));
        this.segmentMapper = (rows, row) -> new Segment(rows.getObject("id", UUID.class), rows.getString("number"),
                rows.getString("name"), rows.getString("description"), rows.getString("dataset_code"),
                rows.getString("dataset_name"), json.readValue(rows.getString("conditions"),
                        new TypeReference<List<Filter>>() { }),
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
        usable(definition, Boolean.TRUE.equals(request.shared()));
        String outcome = call("SELECT control_center.report_create(?, ?, ?, ?::jsonb, ?)", request.name().trim(),
                request.description(), request.datasetCode(), json.writeValueAsString(definition), request.shared());
        return report(UUID.fromString(outcome.substring(3)));
    }

    public Report change(UUID id, ReportChange change) {
        Report current = report(id);
        Definition definition = ReportEngine.check(change.definition(), dataset(current.datasetCode()).columns());
        usable(definition, Boolean.TRUE.equals(change.shared()));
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
                truncated ? table.rows().subList(0, SHOWN) : table.rows(), table.sourceRows(), truncated,
                forecast(definition, table, period), table.series(), table.chartRows());
    }

    /** The forecast a definition asks for, from its own figures. */
    private static Forecast forecast(Definition definition, ReportEngine.Table table, LocalDate[] period) {
        if (definition.forecastMonths() == null || !table.grouped()) {
            return null;
        }
        return ForecastEngine.forecast(table.rows(), definition.measure().fn(), YearMonth.from(period[0]),
                YearMonth.from(period[1]), definition.forecastMonths(), YearMonth.now(ZONE));
    }

    private ReportEngine.Table table(Dataset dataset, Definition definition, LocalDate[] period) {
        if (!dataset.readable()) {
            throw new QualityOsException(ErrorCode.FORBIDDEN, NOT_READABLE);
        }
        Map<UUID, Set<String>> members = new HashMap<>();
        for (UUID id : ReportEngine.segments(definition)) {
            Segment segment = usableSegment(id);
            Dataset over = dataset(segment.datasetCode());
            members.put(id, ReportEngine.members(ReportEngine.conditions(segment.conditions(), over.columns(), false),
                    over.columns(), rows(over.code(), period)));
        }
        return ReportEngine.run(definition, dataset.columns(), rows(dataset.code(), period), members);
    }

    /**
     * A dataset's rows, through the database's own check of who reads it. Each carries its organisation's hidden key,
     * which no report shows.
     */
    private List<Map<String, Object>> rows(String code, LocalDate[] period) {
        return tx.execute(state -> jdbc.query(
                "SELECT value::text FROM control_center.dataset_rows(?, ?, ?) AS value",
                (result, row) -> json.readValue(result.getString(1), new TypeReference<Map<String, Object>>() { }),
                code, period[0], period[1]));
    }

    /** A segment a report may use: one the reader sees, over a dataset open to them. */
    private Segment usableSegment(UUID id) {
        Segment segment = segments().stream().filter(candidate -> candidate.id().equals(id)).findFirst()
                .orElseThrow(() -> new QualityOsException(ErrorCode.FORBIDDEN, "This report uses a segment that is not "
                        + "open to you: it was deleted, is not shared, or its dataset is not open to any of your roles."));
        if (!segment.readable()) {
            throw new QualityOsException(ErrorCode.FORBIDDEN, "This report uses " + segment.number() + " "
                    + segment.name() + ", over " + segment.datasetName() + ", which is not open to any of your roles.");
        }
        return segment;
    }

    /** Each segment a definition uses exists for the reader; a shared report uses only shared segments. */
    private void usable(Definition definition, boolean shared) {
        for (UUID id : ReportEngine.segments(definition)) {
            Segment segment = usableSegment(id);
            if (shared && !segment.shared()) {
                throw new BusinessRuleException("Share " + segment.number() + " " + segment.name()
                        + " first: a shared report cannot use a private segment.");
            }
        }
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
        UUID created = export(report(id), period(request.from(), request.to()), request.reason(),
                Boolean.TRUE.equals(request.includeForecast()));
        return exports().stream().filter(entry -> entry.id().equals(created)).findFirst().orElseThrow();
    }

    /** Exports every row of a report over a period, as the caller, and keeps the file for seven days. */
    private UUID export(Report report, LocalDate[] period, String reason, boolean includeForecast) {
        Dataset dataset = dataset(report.datasetCode());
        Definition definition = ReportEngine.check(report.definition(), dataset.columns());
        ReportEngine.Table table = table(dataset, definition, period);
        Forecast forecast = forecast(definition, table, period);
        if (includeForecast && forecast != null && !forecast.points().isEmpty()) {
            table = withForecast(table, forecast);
        }
        String file = report.number().toLowerCase() + "-" + period[0].toString().substring(0, 7) + "-to-"
                + period[1].toString().substring(0, 7) + ".csv";
        ReportEngine.Table exported = table;
        String outcome = call("SELECT control_center.analytics_export_record(?, ?, ?, ?, ?, ?, ?, ?)", report.id(),
                dataset.code(), period[0], period[1], reason.trim(), exported.rows().size(), file,
                ReportEngine.csv(exported).getBytes(StandardCharsets.UTF_8));
        return UUID.fromString(outcome.substring(3));
    }

    // Schedules

    public List<ReportSchedule> schedules() {
        return tx.execute(state -> jdbc.query("SELECT * FROM control_center.report_schedule_list()",
                (rows, row) -> new ReportSchedule(rows.getObject("id", UUID.class),
                        rows.getObject("report_id", UUID.class), rows.getString("report_number"),
                        rows.getString("report_name"), rows.getString("dataset_code"), rows.getString("dataset_name"),
                        rows.getString("subscriber"), rows.getBoolean("mine"), rows.getString("frequency"),
                        rows.getInt("months"), rows.getString("reason"), rows.getString("status"),
                        rows.getString("paused_reason"), instant(rows, "paused_at"), instant(rows, "next_run_at"),
                        instant(rows, "last_run_at"), rows.getObject("last_export_id", UUID.class),
                        instant(rows, "created_at"), rows.getLong("version"))));
    }

    /** Subscribes the caller to a report, or changes and resumes their schedule for it. */
    public ReportSchedule schedule(UUID reportId, ScheduleRequest request) {
        int months = "WEEKLY".equals(request.frequency()) || request.months() == null ? 1 : request.months();
        String outcome = call("SELECT control_center.report_schedule_save(?, ?, ?, ?, ?)", reportId, request.version(),
                request.frequency(), months, request.reason());
        UUID id = UUID.fromString(outcome.substring(3));
        return schedules().stream().filter(schedule -> schedule.id().equals(id)).findFirst().orElseThrow();
    }

    public void stopSchedule(UUID id, long version) {
        call("SELECT control_center.report_schedule_delete(?, ?)", id, version);
    }

    /** A schedule due to run, and whom to run it as. */
    private record Due(UUID id, UUID reportId, String datasetCode, UUID userId, int months, String reason, Instant dueAt,
            long version) {
    }

    /**
     * Runs the schedules that are due, each as its subscriber: their access is checked again, as for an export they
     * made themselves. One that can no longer run for them is paused, and they are told why.
     */
    public int runDueSchedules() {
        List<Due> due = tx.execute(state -> jdbc.query("SELECT * FROM control_center.report_schedules_due(?)",
                (rows, row) -> new Due(rows.getObject("id", UUID.class), rows.getObject("report_id", UUID.class),
                        rows.getString("dataset_code"), rows.getObject("user_id", UUID.class), rows.getInt("months"), rows.getString("reason"),
                        instant(rows, "due_at"), rows.getLong("version")), DUE_AT_ONCE));
        int ran = 0;
        for (Due schedule : due) {
            try {
                TenantContext.runAs(null, schedule.userId(), () -> run(schedule));
                ran++;
            } catch (RuntimeException failure) {
                // One schedule's failure does not hold up the others; it stays due and is tried again next time.
                log.warn("Report schedule {} could not run; it is tried again on the next pass", schedule.id(), failure);
            }
        }
        return ran;
    }

    private void run(Due schedule) {
        String problem;
        try {
            // A shared report drops out of the list of someone its dataset is closed to: say which it is.
            Dataset dataset = dataset(schedule.datasetCode());
            Report report = reports().stream().filter(candidate -> candidate.id().equals(schedule.reportId()))
                    .findFirst().orElse(null);
            if (!dataset.readable()) {
                problem = "Its dataset, " + dataset.name() + ", is no longer open to any of your roles.";
            } else if (report == null) {
                problem = "The report was deleted, or is no longer shared.";
            } else {
                UUID export = export(report, scheduledPeriod(schedule.months(), schedule.dueAt()), schedule.reason(),
                        false);
                call("SELECT control_center.report_schedule_ran(?, ?, ?)", schedule.id(), schedule.version(), export);
                return;
            }
        } catch (QualityOsException refused) {
            problem = refused.getMessage();
        } catch (DataAccessException failure) {
            if (!permissionDenied(failure)) {
                throw failure;
            }
            problem = "You no longer may export reports, or your Control Center account is not active.";
        }
        String reason = problem;
        tx.execute(state -> jdbc.queryForObject("SELECT control_center.report_schedule_pause(?, ?, ?)", String.class,
                schedule.id(), schedule.version(), reason));
    }

    /** The whole months a run covers: the last {@code months} complete ones before the day it is due, in India. */
    static LocalDate[] scheduledPeriod(int months, Instant dueAt) {
        YearMonth last = YearMonth.from(dueAt.atZone(ZONE)).minusMonths(1);
        return period(last.minusMonths(months - 1L).atDay(1), last.atDay(1));
    }

    private static boolean permissionDenied(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && "42501".equals(sql.getSQLState())) {
                return true;
            }
        }
        return false;
    }

    /** The figures, each marked actual, then the forecast's months with their ranges. */
    static ReportEngine.Table withForecast(ReportEngine.Table table, Forecast forecast) {
        List<ResultColumn> columns = new ArrayList<>(table.columns());
        columns.add(new ResultColumn("kind", "Kind", "TEXT"));
        columns.add(new ResultColumn("low", "Low (80%)", "NUMBER"));
        columns.add(new ResultColumn("high", "High (80%)", "NUMBER"));
        List<List<Object>> rows = new ArrayList<>();
        for (List<Object> row : table.rows()) {
            List<Object> line = new ArrayList<>(row);
            line.add("Actual");
            line.add(null);
            line.add(null);
            rows.add(line);
        }
        for (ForecastPoint point : forecast.points()) {
            List<Object> line = new ArrayList<>();
            line.add(point.month());
            line.add(point.value());
            line.add("Forecast");
            line.add(point.low());
            line.add(point.high());
            rows.add(line);
        }
        return new ReportEngine.Table(table.grouped(), table.chart(), columns, rows, table.sourceRows());
    }

    // Segments

    public List<Segment> segments() {
        return tx.execute(state -> jdbc.query("SELECT * FROM control_center.segment_list()", segmentMapper));
    }

    public Segment segment(UUID id) {
        return segments().stream().filter(segment -> segment.id().equals(id)).findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Segment", id));
    }

    public Segment create(SegmentRequest request) {
        List<Filter> conditions = ReportEngine.conditions(request.conditions(), dataset(request.datasetCode()).columns(),
                false);
        String outcome = call("SELECT control_center.segment_create(?, ?, ?, ?::jsonb, ?)", request.name().trim(),
                request.description(), request.datasetCode(), json.writeValueAsString(conditions), request.shared());
        return segment(UUID.fromString(outcome.substring(3)));
    }

    public Segment change(UUID id, SegmentChange change) {
        Segment current = segment(id);
        List<Filter> conditions = ReportEngine.conditions(change.conditions(), dataset(current.datasetCode()).columns(),
                false);
        if (!Boolean.TRUE.equals(change.shared()) && current.shared()) {
            List<String> using = reports().stream()
                    .filter(report -> report.shared() && ReportEngine.segments(report.definition()).contains(id))
                    .map(report -> report.number() + " " + report.name()).toList();
            if (!using.isEmpty()) {
                throw new BusinessRuleException("Shared reports use this segment: " + String.join(", ", using)
                        + ". Keep it shared, or stop sharing them first.");
            }
        }
        call("SELECT control_center.segment_save(?, ?, ?, ?, ?::jsonb, ?)", id, change.version(), change.name().trim(),
                change.description(), json.writeValueAsString(conditions), change.shared());
        return segment(id);
    }

    public void deleteSegment(UUID id, long version) {
        call("SELECT control_center.segment_delete(?, ?)", id, version);
    }

    public SegmentResult segmentResult(UUID id, LocalDate from, LocalDate to, LocalDate month) {
        Segment segment = segment(id);
        if (!segment.readable()) {
            throw new QualityOsException(ErrorCode.FORBIDDEN, NOT_READABLE);
        }
        return segmentResult(dataset(segment.datasetCode()), segment.conditions(), from, to, month);
    }

    public SegmentResult preview(SegmentPreviewRequest request) {
        return segmentResult(dataset(request.datasetCode()), request.conditions(), request.from(), request.to(),
                request.month());
    }

    /** How many organisations were in it each month of the period, and who they were in one month of it. */
    private SegmentResult segmentResult(Dataset dataset, List<Filter> given, LocalDate from, LocalDate to,
            LocalDate month) {
        if (!dataset.readable()) {
            throw new QualityOsException(ErrorCode.FORBIDDEN, NOT_READABLE);
        }
        List<Filter> conditions = ReportEngine.conditions(given, dataset.columns(), false);
        LocalDate[] period = period(from, to);
        List<Map<String, Object>> rows = ReportEngine.memberRows(conditions, dataset.columns(), rows(dataset.code(), period));
        // Month, then organisation key, to its name and how many of its rows meet the conditions.
        Map<String, Map<String, Object[]>> byMonth = new HashMap<>();
        for (Map<String, Object> row : rows) {
            Object[] member = byMonth.computeIfAbsent(row.get(ReportEngine.MONTH).toString(), key -> new LinkedHashMap<>())
                    .computeIfAbsent(row.get(ReportEngine.ORGANISATION_KEY).toString(),
                            key -> new Object[] {row.get(ReportEngine.ORGANISATION), 0});
            member[1] = (int) member[1] + 1;
        }
        YearMonth first = YearMonth.from(period[0]);
        YearMonth last = YearMonth.from(period[1]);
        List<SegmentSize> sizes = new ArrayList<>();
        for (YearMonth at = first; !at.isAfter(last); at = at.plusMonths(1)) {
            sizes.add(new SegmentSize(at.toString(), byMonth.getOrDefault(at.toString(), Map.of()).size()));
        }
        YearMonth current = YearMonth.now(ZONE);
        YearMonth chosen = month != null ? YearMonth.from(month) : last.isAfter(current) ? current : last;
        if (chosen.isBefore(first) || chosen.isAfter(last)) {
            throw new BusinessRuleException("Choose a month within the period.");
        }
        List<SegmentMember> members = byMonth.getOrDefault(chosen.toString(), Map.of()).values().stream()
                .map(member -> new SegmentMember(String.valueOf(member[0]), (int) member[1]))
                .sorted(Comparator.comparing(SegmentMember::organisation, String.CASE_INSENSITIVE_ORDER))
                .toList();
        return new SegmentResult(dataset.code(), period[0], period[1], chosen.toString(), sizes, members);
    }

    // Exports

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
            case "NOT_YOURS" -> new QualityOsException(ErrorCode.FORBIDDEN, "Only whoever made it changes it.");
            case "OWN_REQUEST" -> new BusinessRuleException(
                    "You asked for this; someone else in the team that owns the data decides.");
            case "SUPER_ROLE" -> new BusinessRuleException("Super Admin reads every dataset already.");
            case "INACTIVE_ROLE" -> new BusinessRuleException("That role is inactive, so it gives nothing to open.");
            case "NOTE" -> new BusinessRuleException("Say why it is refused.");
            case "REASON" -> new BusinessRuleException("Give a reason.");
            case "NAME" -> new BusinessRuleException("Give it a name.");
            case "CONDITIONS" -> new BusinessRuleException("Give the segment at least one condition.");
            case "FREQUENCY" -> new BusinessRuleException("Choose weekly or monthly.");
            case "MONTHS" -> new BusinessRuleException("Cover 1 to 12 months.");
            case "SUBSCRIBED" -> new ConflictException(
                    "You already have a schedule for this report. Change it instead.");
            case "DECISION" -> new BusinessRuleException("Open or refuse it.");
            default -> new IllegalStateException("Unexpected outcome " + outcome);
        };
    }

    private static Instant instant(ResultSet rows, String column) throws SQLException {
        Timestamp value = rows.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
