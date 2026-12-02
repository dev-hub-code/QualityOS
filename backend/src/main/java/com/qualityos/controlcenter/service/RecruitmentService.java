package com.qualityos.controlcenter.service;

import com.qualityos.common.attachment.AttachmentService;
import com.qualityos.common.attachment.FileStorage;
import com.qualityos.common.attachment.FileTypeDetector;
import com.qualityos.common.config.CorrelationIdFilter;
import com.qualityos.common.exception.BusinessRuleException;
import com.qualityos.common.exception.ConflictException;
import com.qualityos.common.exception.ErrorCode;
import com.qualityos.common.exception.QualityOsException;
import com.qualityos.common.exception.ResourceNotFoundException;
import com.qualityos.common.response.PageResponse;
import com.qualityos.controlcenter.dto.RecruitmentDtos.Activity;
import com.qualityos.controlcenter.dto.RecruitmentDtos.Candidate;
import com.qualityos.controlcenter.dto.RecruitmentDtos.CandidateDetail;
import com.qualityos.controlcenter.dto.RecruitmentDtos.CandidateRequest;
import com.qualityos.controlcenter.dto.RecruitmentDtos.ChangeCandidateRequest;
import com.qualityos.controlcenter.dto.RecruitmentDtos.EmployeeRequest;
import com.qualityos.controlcenter.dto.RecruitmentDtos.Interview;
import com.qualityos.controlcenter.dto.RecruitmentDtos.MoveRequest;
import com.qualityos.controlcenter.dto.RecruitmentDtos.MyInterview;
import com.qualityos.controlcenter.dto.RecruitmentDtos.Offer;
import com.qualityos.controlcenter.dto.RecruitmentDtos.OfferRequest;
import com.qualityos.controlcenter.dto.RecruitmentDtos.Opening;
import com.qualityos.controlcenter.dto.RecruitmentDtos.PanelSeat;
import com.qualityos.controlcenter.dto.RecruitmentDtos.Person;
import com.qualityos.controlcenter.dto.RecruitmentDtos.RaiseOpeningRequest;
import com.qualityos.controlcenter.dto.RecruitmentDtos.ScheduleRequest;
import com.qualityos.controlcenter.dto.RecruitmentDtos.ScorecardRequest;
import com.qualityos.controlcenter.dto.RecruitmentDtos.Settings;
import com.qualityos.controlcenter.dto.RecruitmentDtos.SettingsRequest;
import com.qualityos.controlcenter.dto.RecruitmentDtos.SettleRequest;
import com.qualityos.controlcenter.service.WorkService.Download;
import com.qualityos.subscription.service.PlatformStepUp;
import java.io.IOException;
import java.io.InputStream;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

/**
 * Recruitment. The database decides who reads and changes what, hides others' scorecards from an interviewer until they
 * have given their own, and refuses anyone approving their own opening or offer; this turns its answers into responses.
 */
@Service
public class RecruitmentService {

    private static final Logger log = LoggerFactory.getLogger(RecruitmentService.class);
    private static final int HEADER_BYTES = 16;

    private static final RowMapper<Opening> OPENING = (rows, row) -> new Opening(uuid(rows, "id"), rows.getString("number"),
            rows.getString("title"), rows.getString("description"), uuid(rows, "department_id"),
            rows.getString("department"), uuid(rows, "hiring_manager_id"), rows.getString("hiring_manager"),
            rows.getInt("headcount"), rows.getLong("hired"), rows.getBigDecimal("budget_min"),
            rows.getBigDecimal("budget_max"), rows.getString("status"), uuid(rows, "request_id"),
            rows.getString("raised_by"), instant(rows, "closed_at"), rows.getString("close_note"),
            rows.getLong("candidates"), rows.getLong("active_candidates"), instant(rows, "created_at"),
            rows.getLong("version"));

    private static final RowMapper<Candidate> CANDIDATE = (rows, row) -> new Candidate(uuid(rows, "id"),
            rows.getString("number"), uuid(rows, "opening_id"), rows.getString("opening_number"),
            rows.getString("opening_title"), rows.getString("full_name"), rows.getString("email"), rows.getString("phone"),
            rows.getString("source"), uuid(rows, "referred_by"), rows.getString("referred_by_name"),
            rows.getString("notes"), rows.getString("stage"), instant(rows, "stage_changed_at"),
            instant(rows, "closed_at"), rows.getString("close_reason"), rows.getString("resume_file_name"),
            rows.getObject("resume_size_bytes", Long.class), uuid(rows, "employee_id"), instant(rows, "erased_at"),
            rows.getString("added_by"), instant(rows, "created_at"), rows.getLong("version"));

    private final JdbcTemplate jdbc;
    private final FileStorage storage;
    private final PlatformStepUp stepUp;
    private final TransactionTemplate tx;

    RecruitmentService(JdbcTemplate jdbc, FileStorage storage, PlatformStepUp stepUp,
            PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.storage = storage;
        this.stepUp = stepUp;
        this.tx = new TransactionTemplate(transactionManager);
    }

    public List<Person> people() {
        return tx.execute(state -> jdbc.query("SELECT * FROM control_center.recruitment_people()", (rows, row) ->
                new Person(uuid(rows, "id"), rows.getString("full_name"), rows.getString("department"))));
    }

    // Openings

    public PageResponse<Opening> openings(String view, String search, int page, int size) {
        List<Long> total = new ArrayList<>();
        List<Opening> items = tx.execute(state -> jdbc.query("SELECT * FROM control_center.opening_page(?, ?, ?, ?)",
                (rows, row) -> {
                    total.add(rows.getLong("total"));
                    return OPENING.mapRow(rows, row);
                }, view, search, size, offset(page, size)));
        return page(items, total, page, size);
    }

    public Opening opening(UUID id) {
        return tx.execute(state -> jdbc.query("SELECT * FROM control_center.opening_get(?)", OPENING, id)).stream()
                .findFirst().orElseThrow(() -> new ResourceNotFoundException("Opening", id.toString()));
    }

    public Opening raise(RaiseOpeningRequest request) {
        return opening(UUID.fromString(call("SELECT control_center.opening_raise(?, ?, ?, ?, ?, ?, ?)", request.title(),
                request.description(), request.departmentId(), request.hiringManagerId(), request.headcount(),
                request.budgetMin(), request.budgetMax())));
    }

    public Opening cancel(UUID id, long version, String note) {
        call("SELECT control_center.opening_cancel(?, ?, ?)", id, version, note);
        return opening(id);
    }

    // Candidates

    public PageResponse<Candidate> candidates(UUID opening, String stage, String search, int page, int size) {
        List<Long> total = new ArrayList<>();
        List<Candidate> items = tx.execute(state -> jdbc.query(
                "SELECT * FROM control_center.candidate_page(?, ?, ?, ?, ?)", (rows, row) -> {
                    total.add(rows.getLong("total"));
                    return CANDIDATE.mapRow(rows, row);
                }, opening, stage, search, size, offset(page, size)));
        return page(items, total, page, size);
    }

    public CandidateDetail candidate(UUID id) {
        return tx.execute(state -> {
            Candidate candidate = jdbc.query("SELECT * FROM control_center.candidate_get(?)", CANDIDATE, id).stream()
                    .findFirst().orElseThrow(() -> new ResourceNotFoundException("Candidate", id.toString()));
            Map<UUID, List<PanelSeat>> panels = new LinkedHashMap<>();
            Map<UUID, Interview> interviews = new LinkedHashMap<>();
            jdbc.query("SELECT * FROM control_center.interviews_of(?)", (ResultSet rows) -> {
                UUID interview = uuid(rows, "id");
                List<PanelSeat> panel = panels.computeIfAbsent(interview, key -> new ArrayList<>());
                interviews.putIfAbsent(interview, new Interview(interview, rows.getString("round"), rows.getString("mode"),
                        instant(rows, "scheduled_at"), rows.getInt("duration_minutes"), rows.getString("status"),
                        rows.getLong("version"), panel));
                panel.add(new PanelSeat(uuid(rows, "employee_id"), rows.getString("employee_name"),
                        rows.getObject("rating", Integer.class), rows.getString("recommendation"), rows.getString("notes"),
                        instant(rows, "submitted_at"), rows.getBoolean("me"), rows.getBoolean("hidden")));
            }, id);
            List<Offer> offers = jdbc.query("SELECT * FROM control_center.offers_of(?)", (rows, row) -> new Offer(
                    uuid(rows, "id"), rows.getBigDecimal("annual_ctc"), date(rows, "joins_on"), rows.getString("status"),
                    uuid(rows, "request_id"), rows.getString("made_by"), instant(rows, "settled_at"),
                    instant(rows, "created_at"), rows.getLong("version"), rows.getBoolean("above_budget")), id);
            List<Activity> activity = jdbc.query("SELECT * FROM control_center.candidate_activity_of(?)", (rows, row) ->
                    new Activity(rows.getString("body"), rows.getString("actor"), instant(rows, "created_at")), id);
            return new CandidateDetail(candidate, List.copyOf(interviews.values()), offers, activity);
        });
    }

    public CandidateDetail add(UUID opening, CandidateRequest request) {
        return candidate(UUID.fromString(call("SELECT control_center.candidate_add(?, ?, ?, ?, ?, ?, ?)", opening,
                request.fullName(), request.email(), request.phone(), request.source(), request.referredBy(),
                request.notes())));
    }

    public CandidateDetail change(UUID id, ChangeCandidateRequest request) {
        call("SELECT control_center.candidate_change(?, ?, ?, ?, ?, ?)", id, request.version(), request.fullName(),
                request.email(), request.phone(), request.notes());
        return candidate(id);
    }

    public CandidateDetail move(UUID id, MoveRequest request) {
        call("SELECT control_center.candidate_move(?, ?, ?, ?)", id, request.version(), request.stage(), request.reason());
        return candidate(id);
    }

    /** Checked before the bytes are kept, so that nobody can fill the storage with files they may not add. */
    public CandidateDetail resume(UUID id, MultipartFile file) {
        String sql = "SELECT control_center.candidate_resume_set(?, ?, ?, ?, ?, ?)";
        call(sql, id, null, null, null, null, null);
        if (file.isEmpty()) {
            throw new BusinessRuleException("The file is empty.");
        }
        String contentType = detectType(file);
        String key = "control-center/recruitment/" + id + "/" + UUID.randomUUID();
        String sha256 = store(key, file);
        String replaced;
        try {
            replaced = call(sql, id, AttachmentService.sanitize(file.getOriginalFilename()), contentType, file.getSize(),
                    sha256, key);
        } catch (RuntimeException refused) {
            forget(key);
            throw refused;
        }
        if (!"OK".equals(replaced)) {
            forget(replaced);
        }
        return candidate(id);
    }

    public Download download(UUID id) throws IOException {
        Map<String, Object> found = tx.execute(state -> jdbc.queryForList(
                "SELECT * FROM control_center.candidate_resume_get(?)", id)).stream().findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Resume", id.toString()));
        return new Download((String) found.get("file_name"), (String) found.get("content_type"),
                ((Number) found.get("size_bytes")).longValue(), storage.open((String) found.get("storage_key")));
    }

    // Interviews

    public CandidateDetail schedule(UUID candidate, ScheduleRequest request) {
        String panel = "{" + String.join(",", request.panel().stream().map(UUID::toString).toList()) + "}";
        call("SELECT control_center.interview_schedule(?, ?, ?, ?, ?, ?::uuid[])", candidate, request.round(),
                request.mode(), Timestamp.from(request.scheduledAt()), request.durationMinutes(), panel);
        return candidate(candidate);
    }

    public void cancelInterview(UUID interview, long version) {
        call("SELECT control_center.interview_cancel(?, ?)", interview, version);
    }

    public void scorecard(UUID interview, ScorecardRequest request) {
        call("SELECT control_center.scorecard_submit(?, ?, ?, ?)", interview, request.rating(), request.recommendation(),
                request.notes());
    }

    public List<MyInterview> mine(boolean upcoming) {
        return tx.execute(state -> jdbc.query("SELECT * FROM control_center.my_interviews(?)", (rows, row) ->
                new MyInterview(uuid(rows, "id"), uuid(rows, "candidate_id"), rows.getString("candidate_number"),
                        rows.getString("candidate_name"), rows.getString("opening_title"), rows.getString("round"),
                        rows.getString("mode"), instant(rows, "scheduled_at"), rows.getInt("duration_minutes"),
                        rows.getString("status"), rows.getBoolean("submitted")), upcoming));
    }

    // Offers and hiring

    public CandidateDetail offer(UUID candidate, OfferRequest request) {
        call("SELECT control_center.offer_make(?, ?, ?)", candidate, request.annualCtc(), request.joinsOn());
        return candidate(candidate);
    }

    public void settle(UUID offer, SettleRequest request) {
        call("SELECT control_center.offer_settle(?, ?, ?, ?)", offer, request.version(), request.outcome(), request.note());
    }

    /** Writes pay as well as a new employee, so it asks for the password again. */
    public CandidateDetail employ(UUID candidate, EmployeeRequest request, String address) {
        stepUp.require();
        call("SELECT control_center.candidate_make_employee(?, ?, ?, ?, ?)", candidate, request.workEmail(),
                request.reason(), address, correlation());
        return candidate(candidate);
    }

    // Retention

    public Settings settings() {
        return tx.execute(state -> jdbc.query("SELECT * FROM control_center.recruitment_settings_get()", (rows, row) ->
                new Settings(rows.getInt("retention_months"), rows.getLong("version")))).stream().findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Recruitment settings", ""));
    }

    public Settings saveSettings(SettingsRequest request, String address) {
        stepUp.require();
        call("SELECT control_center.recruitment_settings_save(?, ?, ?, ?, ?)", request.version(),
                request.retentionMonths(), request.reason(), address, correlation());
        return settings();
    }

    /** Erases candidates not hired once kept long enough, then their resumes. */
    public int eraseDue() {
        List<String> keys = tx.execute(state -> jdbc.queryForList(
                "SELECT storage_key FROM control_center.candidate_erase_due()", String.class));
        keys.forEach(this::forget);
        return keys.size();
    }

    private String call(String sql, Object... arguments) {
        String outcome = tx.execute(state -> jdbc.queryForObject(sql, String.class, arguments));
        RuntimeException refusal = switch (outcome) {
            case "NOT_FOUND" -> new ResourceNotFoundException("Record", "");
            case "STALE" -> new ConflictException("Someone else changed this while you were working on it. "
                    + "Nothing of theirs or yours was saved over: reload to see their change, then make yours again.");
            case "DUPLICATE" -> new ConflictException("That is already there: this candidate, or a live offer.");
            case "ALREADY_EMPLOYEE" -> new ConflictException("This hire is already an employee.");
            case "BEYOND_YOURS" -> new QualityOsException(ErrorCode.FORBIDDEN,
                    "You can only add employees within your own department or team.");
            case "TITLE" -> new BusinessRuleException("Give the opening a title.");
            case "DEPARTMENT" -> new BusinessRuleException("Choose a department in use.");
            case "MANAGER" -> new BusinessRuleException("The hiring manager is not a current employee.");
            case "HEADCOUNT" -> new BusinessRuleException("Hire from 1 to 100 people.");
            case "BUDGET" -> new BusinessRuleException("The budget's top is above nothing and above its bottom.");
            case "UNKNOWN_RULE" -> new BusinessRuleException("Approvals for hiring are switched off.");
            case "CLOSED" -> new BusinessRuleException("This is closed.");
            case "OFFER_OUT" -> new BusinessRuleException("An offer is out. Settle or withdraw it first.");
            case "NOTE", "REASON" -> new BusinessRuleException("Say why.");
            case "NOT_OPEN" -> new BusinessRuleException("The opening is not open: it waits for approval, or is closed.");
            case "NAME" -> new BusinessRuleException("Give their name.");
            case "SOURCE" -> new BusinessRuleException("Say where they came from.");
            case "REFERRER" -> new BusinessRuleException("Whoever referred them is not an employee.");
            case "ERASED" -> new BusinessRuleException("This candidate was erased.");
            case "STAGE" -> new BusinessRuleException(
                    "That stage cannot be set here. An offer, and hiring, come only from an offer.");
            case "ROUND" -> new BusinessRuleException("Name the round.");
            case "MODE" -> new BusinessRuleException("Choose on site, video or phone.");
            case "WHEN" -> new BusinessRuleException("Choose when, no earlier than yesterday.");
            case "DURATION" -> new BusinessRuleException("An interview lasts from 15 minutes to 8 hours.");
            case "PANEL" -> new BusinessRuleException("Choose 1 to 10 current employees to interview.");
            case "NOT_SCHEDULED" -> new BusinessRuleException("This interview was cancelled or is over.");
            case "SUBMITTED" -> new BusinessRuleException("You have already given your scorecard.");
            case "TOO_EARLY" -> new BusinessRuleException("That has not happened yet.");
            case "RATING" -> new BusinessRuleException("Rate from 1 to 5.");
            case "RECOMMENDATION" -> new BusinessRuleException("Say whether to hire.");
            case "PAY" -> new BusinessRuleException("Pay is above nothing.");
            case "JOINS" -> new BusinessRuleException("They join today or later.");
            case "OUTCOME" -> new BusinessRuleException("Accepted, declined or withdrawn.");
            case "NOT_APPROVED" -> new BusinessRuleException("This offer is not approved, or already settled.");
            case "NOT_HIRED" -> new BusinessRuleException("Only a hire becomes an employee.");
            case "EMAIL" -> new BusinessRuleException("Give their work email.");
            case "DATE" -> new BusinessRuleException("They have not joined yet.");
            case "MONTHS" -> new BusinessRuleException("Keep candidates from 1 to 60 months.");
            default -> null;
        };
        if (refusal != null) {
            throw refusal;
        }
        return outcome;
    }

    private static String detectType(MultipartFile file) {
        try (InputStream content = file.getInputStream()) {
            return FileTypeDetector.detect(Arrays.copyOf(content.readNBytes(HEADER_BYTES), HEADER_BYTES))
                    .orElseThrow(() -> new BusinessRuleException("Only PDF, PNG, JPEG and Office files can be uploaded."));
        } catch (IOException ex) {
            throw new BusinessRuleException("The file could not be read.");
        }
    }

    private String store(String key, MultipartFile file) {
        try (DigestInputStream content =
                new DigestInputStream(file.getInputStream(), MessageDigest.getInstance("SHA-256"))) {
            storage.store(key, content);
            return HexFormat.of().formatHex(content.getMessageDigest().digest());
        } catch (IOException | NoSuchAlgorithmException ex) {
            throw new IllegalStateException("Could not store a resume", ex);
        }
    }

    private void forget(String key) {
        try {
            storage.delete(key);
        } catch (IOException ex) {
            log.warn("Could not delete {}: it is no longer reachable", key);
        }
    }

    private static <T> PageResponse<T> page(List<T> items, List<Long> total, int page, int size) {
        long count = total.isEmpty() ? 0 : total.getFirst();
        return new PageResponse<>(items, page, size, count, (int) Math.ceil((double) count / size));
    }

    private static int offset(int page, int size) {
        return (int) Math.min((long) page * size, Integer.MAX_VALUE);
    }

    private static String correlation() {
        return MDC.get(CorrelationIdFilter.MDC_KEY);
    }

    private static UUID uuid(ResultSet rows, String column) throws SQLException {
        return rows.getObject(column, UUID.class);
    }

    private static Instant instant(ResultSet rows, String column) throws SQLException {
        Timestamp value = rows.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    private static LocalDate date(ResultSet rows, String column) throws SQLException {
        Date value = rows.getDate(column);
        return value == null ? null : value.toLocalDate();
    }
}
