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
import com.qualityos.common.security.Permissions;
import com.qualityos.controlcenter.dto.HrDtos.AdjustmentRequest;
import com.qualityos.controlcenter.dto.HrDtos.AskLeaveRequest;
import com.qualityos.controlcenter.dto.HrDtos.AttendanceDay;
import com.qualityos.controlcenter.dto.HrDtos.Balance;
import com.qualityos.controlcenter.dto.HrDtos.CorrectAttendanceRequest;
import com.qualityos.controlcenter.dto.HrDtos.HrDocument;
import com.qualityos.controlcenter.dto.HrDtos.HrRecord;
import com.qualityos.controlcenter.dto.HrDtos.HrRecordRequest;
import com.qualityos.controlcenter.dto.HrDtos.HrRole;
import com.qualityos.controlcenter.dto.HrDtos.Holiday;
import com.qualityos.controlcenter.dto.HrDtos.HolidayRequest;
import com.qualityos.controlcenter.dto.HrDtos.LeaveRequest;
import com.qualityos.controlcenter.dto.HrDtos.LeaveType;
import com.qualityos.controlcenter.dto.HrDtos.LeaveTypeRequest;
import com.qualityos.controlcenter.dto.HrDtos.NewLeaveTypeRequest;
import com.qualityos.controlcenter.dto.HrDtos.PayRequest;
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
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

/**
 * HR: personal records, pay, documents, leave, attendance and HR roles. The database decides who reads and changes
 * what, and refuses anyone deciding their own leave; this turns its answers into responses.
 */
@Service
public class HrService {

    private static final int HEADER_BYTES = 16;

    private final JdbcTemplate jdbc;
    private final FileStorage storage;
    private final PlatformStepUp stepUp;
    private final TransactionTemplate tx;

    HrService(JdbcTemplate jdbc, FileStorage storage, PlatformStepUp stepUp, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.storage = storage;
        this.stepUp = stepUp;
        this.tx = new TransactionTemplate(transactionManager);
    }

    // Records

    public HrRecord record(UUID employee) {
        return tx.execute(state -> jdbc.query("SELECT * FROM control_center.hr_record_get(?)", (rows, row) -> new HrRecord(
                uuid(rows, "employee_id"), rows.getString("full_name"), date(rows, "date_of_birth"),
                rows.getString("personal_email"), rows.getString("personal_phone"), rows.getString("address"),
                rows.getString("emergency_contact_name"), rows.getString("emergency_contact_phone"), rows.getLong("version"),
                instant(rows, "updated_at"), rows.getBoolean("pay_visible"), rows.getString("pay_grade"),
                rows.getBigDecimal("annual_ctc"), rows.getObject("pay_version", Long.class), rows.getBoolean("editable"),
                rows.getBoolean("pay_editable")), employee)).stream().findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Employee", String.valueOf(employee)));
    }

    public HrRecord change(UUID employee, HrRecordRequest request, String address) {
        call("SELECT control_center.hr_record_save(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", employee, request.version(),
                request.dateOfBirth(), request.personalEmail(), request.personalPhone(), request.address(),
                request.emergencyContactName(), request.emergencyContactPhone(), request.reason(), address, correlation());
        return record(employee);
    }

    public HrRecord pay(UUID employee, PayRequest request, String address) {
        stepUp.require();
        call("SELECT control_center.hr_pay_save(?, ?, ?, ?, ?, ?, ?)", employee, request.version(), request.payGrade(),
                request.annualCtc(), request.reason(), address, correlation());
        return record(employee);
    }

    public List<HrDocument> documents(UUID employee) {
        record(employee);
        return tx.execute(state -> jdbc.query("SELECT * FROM control_center.hr_documents_of(?)", (rows, row) ->
                new HrDocument(uuid(rows, "id"), rows.getString("kind"), rows.getString("file_name"),
                        rows.getString("content_type"), rows.getLong("size_bytes"), rows.getString("uploaded_by"),
                        instant(rows, "uploaded_at")), employee));
    }

    /** Checked before the bytes are kept, so that nobody can fill the storage with files they may not add. */
    public HrDocument upload(UUID employee, String kind, MultipartFile file) {
        String sql = "SELECT control_center.hr_document_add(?, ?, ?, ?, ?, ?, ?, ?)";
        call(sql, employee, null, kind, null, null, null, null, null);
        if (file.isEmpty()) {
            throw new BusinessRuleException("The file is empty.");
        }
        String contentType = detectType(file);
        UUID id = UUID.randomUUID();
        String key = "control-center/hr/" + employee + "/" + id;
        String sha256 = store(key, file);
        try {
            call(sql, employee, id, kind, AttachmentService.sanitize(file.getOriginalFilename()), contentType, file.getSize(),
                    sha256, key);
        } catch (RuntimeException refused) {
            forget(key);
            throw refused;
        }
        return documents(employee).stream().filter(entry -> entry.id().equals(id)).findFirst().orElseThrow();
    }

    public Download download(UUID document) throws IOException {
        Map<String, Object> found = tx.execute(state -> jdbc.queryForList(
                "SELECT * FROM control_center.hr_document_get(?)", document)).stream().findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Document", document.toString()));
        return new Download((String) found.get("file_name"), (String) found.get("content_type"),
                ((Number) found.get("size_bytes")).longValue(), storage.open((String) found.get("storage_key")));
    }

    public void removeDocument(UUID document, String reason, String address) {
        call("SELECT control_center.hr_document_remove(?, ?, ?, ?)", document, reason, address, correlation());
    }

    // Holidays and leave types

    public List<Holiday> holidays(Integer year) {
        return tx.execute(state -> jdbc.query("SELECT * FROM control_center.hr_holiday_list(?)", (rows, row) ->
                new Holiday(date(rows, "holiday_on"), rows.getString("name")), year));
    }

    public List<Holiday> addHoliday(HolidayRequest request, String address) {
        stepUp.require();
        call("SELECT control_center.hr_holiday_add(?, ?, ?, ?, ?)", request.date(), request.name(), request.reason(),
                address, correlation());
        return holidays(request.date().getYear());
    }

    public void removeHoliday(LocalDate day, String reason, String address) {
        stepUp.require();
        call("SELECT control_center.hr_holiday_remove(?, ?, ?, ?)", day, reason, address, correlation());
    }

    public List<LeaveType> leaveTypes() {
        return tx.execute(state -> jdbc.query("SELECT * FROM control_center.leave_type_list()", (rows, row) ->
                new LeaveType(rows.getString("code"), rows.getString("name"), rows.getBigDecimal("annual_days"),
                        rows.getBoolean("paid"), rows.getBoolean("active"), rows.getInt("position"), rows.getLong("version"))));
    }

    public List<LeaveType> addLeaveType(NewLeaveTypeRequest request, String address) {
        stepUp.require();
        call("SELECT control_center.leave_type_save(?, ?, ?, ?, ?, ?, ?, ?, ?)", request.code(), null, request.name(),
                request.annualDays(), request.paid(), true, request.reason(), address, correlation());
        return leaveTypes();
    }

    public List<LeaveType> changeLeaveType(String code, LeaveTypeRequest request, String address) {
        stepUp.require();
        if (request.version() == null) {
            throw new BusinessRuleException("Say which version of the leave type you changed.");
        }
        call("SELECT control_center.leave_type_save(?, ?, ?, ?, ?, ?, ?, ?, ?)", code, request.version(), request.name(),
                request.annualDays(), request.paid(), request.active(), request.reason(), address, correlation());
        return leaveTypes();
    }

    // Leave

    public List<Balance> balances(UUID employee, Integer year) {
        return tx.execute(state -> jdbc.query("SELECT * FROM control_center.leave_balances(?, ?)", (rows, row) ->
                new Balance(rows.getString("leave_type"), rows.getString("name"), rows.getBoolean("paid"),
                        rows.getBigDecimal("entitled"), rows.getBigDecimal("adjusted"), rows.getBigDecimal("taken"),
                        rows.getBigDecimal("pending"), rows.getBigDecimal("remaining")), employee, year));
    }

    public List<Balance> adjust(AdjustmentRequest request, String address) {
        call("SELECT control_center.leave_adjust(?, ?, ?, ?, ?, ?, ?)", request.employeeId(), request.leaveType(),
                request.year(), request.days(), request.reason(), address, correlation());
        return balances(request.employeeId(), request.year());
    }

    public PageResponse<LeaveRequest> leave(String view, String status, UUID employee, int page, int size) {
        if ("ALL".equals(view) && SecurityContextHolder.getContext().getAuthentication().getAuthorities().stream()
                .noneMatch(authority -> Permissions.CC_LEAVE_MANAGE.equals(authority.getAuthority()))) {
            throw new AccessDeniedException("Everyone's leave is HR's to read.");
        }
        List<Long> total = new ArrayList<>();
        List<LeaveRequest> items = tx.execute(state -> jdbc.query(
                "SELECT * FROM control_center.leave_page(?, ?, ?, ?, ?)", (rows, row) -> {
                    total.add(rows.getLong("total"));
                    return leave(rows);
                }, view, status, employee, size, (int) Math.min((long) page * size, Integer.MAX_VALUE)));
        long count = total.isEmpty() ? 0 : total.getFirst();
        return new PageResponse<>(items, page, size, count, (int) Math.ceil((double) count / size));
    }

    public LeaveRequest leaveRequest(UUID id) {
        return tx.execute(state -> jdbc.query("SELECT * FROM control_center.leave_page('ANY', NULL, NULL, 1000, 0) WHERE id = ?",
                (rows, row) -> leave(rows), id)).stream().findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Leave request", id.toString()));
    }

    public LeaveRequest ask(AskLeaveRequest request) {
        String id = call("SELECT control_center.leave_create(?, ?, ?, ?, ?)", request.leaveType(), request.startsOn(),
                request.endsOn(), Boolean.TRUE.equals(request.halfDay()), request.reason());
        return leaveRequest(UUID.fromString(id));
    }

    public LeaveRequest decide(UUID id, long version, String decision, String note) {
        call("SELECT control_center.leave_decide(?, ?, ?, ?)", id, version, decision, note);
        return leaveRequest(id);
    }

    public LeaveRequest cancel(UUID id, long version, String note) {
        call("SELECT control_center.leave_cancel(?, ?, ?)", id, version, note);
        return leaveRequest(id);
    }

    // Attendance

    public List<AttendanceDay> attendance(UUID employee, LocalDate month) {
        return tx.execute(state -> jdbc.query("SELECT * FROM control_center.attendance_month(?, ?)", (rows, row) ->
                new AttendanceDay(date(rows, "day"), rows.getString("kind"), instant(rows, "checked_in_at"),
                        instant(rows, "checked_out_at"), rows.getObject("worked_minutes", Integer.class),
                        rows.getBoolean("corrected"), rows.getString("corrected_reason"), rows.getString("leave_number"),
                        rows.getString("holiday"), rows.getObject("version", Long.class)), employee, month));
    }

    public List<AttendanceDay> check(String action) {
        call("SELECT control_center.attendance_check(?)", action);
        return attendance(null, null);
    }

    public List<AttendanceDay> correct(UUID employee, LocalDate day, CorrectAttendanceRequest request, String address) {
        call("SELECT control_center.attendance_correct(?, ?, ?, ?, ?, ?, ?)", employee, day,
                Timestamp.from(request.checkedInAt()),
                request.checkedOutAt() == null ? null : Timestamp.from(request.checkedOutAt()), request.reason(), address,
                correlation());
        return attendance(employee, day);
    }

    // HR roles

    public List<HrRole> roles(UUID employee) {
        return tx.execute(state -> jdbc.query("SELECT * FROM control_center.hr_roles_of(?)", (rows, row) ->
                new HrRole(rows.getString("code"), rows.getString("name"), rows.getBoolean("held"),
                        rows.getBoolean("changeable")), employee));
    }

    public List<HrRole> setRole(UUID employee, String role, boolean hold, String reason, String address) {
        call("SELECT control_center.hr_role_set(?, ?, ?, ?, ?, ?)", employee, role, hold, reason, address, correlation());
        return roles(employee);
    }

    // Plumbing

    private String call(String sql, Object... arguments) {
        String outcome = tx.execute(state -> jdbc.queryForObject(sql, String.class, arguments));
        RuntimeException refusal = switch (outcome) {
            case "NOT_FOUND" -> new ResourceNotFoundException("HR record", "");
            case "STALE" -> new ConflictException("Someone else changed this while you were working on it. "
                    + "Nothing of theirs or yours was saved over: reload to see their change, then make yours again.");
            case "DUPLICATE" -> new ConflictException("That already exists.");
            case "OWN_PAY" -> new QualityOsException(ErrorCode.FORBIDDEN, "Nobody changes their own pay.");
            case "OWN_LEAVE" -> new QualityOsException(ErrorCode.FORBIDDEN, "Nobody adjusts their own leave.");
            case "OWN_ATTENDANCE" -> new QualityOsException(ErrorCode.FORBIDDEN, "Nobody corrects their own attendance.");
            case "OWN_ROLES" -> new QualityOsException(ErrorCode.FORBIDDEN, "Nobody changes their own roles.");
            case "BEYOND_YOURS" -> new QualityOsException(ErrorCode.FORBIDDEN,
                    "You can only give a role whose permissions you hold yourself, and never a privileged role, which "
                            + "only a Super Admin gives.");
            case "NOT_YOURS" -> new QualityOsException(ErrorCode.FORBIDDEN,
                    "This is not yours to decide. Their manager decides it, or HR when they have none.");
            case "BIRTH" -> new BusinessRuleException("Enter a real date of birth.");
            case "ADDRESS" -> new BusinessRuleException("The address is too long.");
            case "PAY" -> new BusinessRuleException("Pay cannot be negative.");
            case "KIND" -> new BusinessRuleException("Choose what kind of document this is.");
            case "NAME" -> new BusinessRuleException("Give it a name.");
            case "CODE" -> new BusinessRuleException("A code is capital letters and underscores.");
            case "DAYS" -> new BusinessRuleException("Days are whole or half days, up to 365.");
            case "YEAR" -> new BusinessRuleException("Choose a year.");
            case "REASON", "NOTE" -> new BusinessRuleException("Say why.");
            case "LEAVE_TYPE" -> new BusinessRuleException("Choose a leave type that is in use.");
            case "DATES" -> new BusinessRuleException("Leave ends on or after it starts, within one calendar year.");
            case "TOO_LATE" -> new BusinessRuleException("Leave more than 30 days ago is recorded by HR.");
            case "HALF_DAY" -> new BusinessRuleException("A half day is one day.");
            case "NO_WORKING_DAYS" -> new BusinessRuleException("Those days are all weekends or holidays.");
            case "OVERLAP" -> new BusinessRuleException("You already have leave asked for or approved on those days.");
            case "BALANCE" -> new BusinessRuleException("You do not have enough of this leave left this year.");
            case "DECIDED" -> new BusinessRuleException("This request is already decided.");
            case "DECISION" -> new BusinessRuleException("Approve or refuse it.");
            case "STARTED" -> new BusinessRuleException("This leave has started. Ask HR to cancel it.");
            case "CHECKED_IN" -> new BusinessRuleException("You have already checked in today.");
            case "NOT_IN" -> new BusinessRuleException("Check in first.");
            case "CHECKED_OUT" -> new BusinessRuleException("You have already checked out today.");
            case "ACTION" -> new BusinessRuleException("Check in or out.");
            case "FUTURE" -> new BusinessRuleException("A day that has not come cannot be corrected.");
            case "TIMES" -> new BusinessRuleException(
                    "Check-in is on that day, India time, before check-out, and neither is in the future.");
            case "NO_ACCESS" -> new BusinessRuleException("They have no Control Center access, or have left.");
            case "NOT_HR_ROLE" -> new BusinessRuleException("HR gives only the HR roles.");
            case "LAST_ROLE" -> new BusinessRuleException("This is their only role. A Super Admin removes their access.");
            default -> null;
        };
        if (refusal != null) {
            throw refusal;
        }
        return outcome;
    }

    private static String correlation() {
        return MDC.get(CorrelationIdFilter.MDC_KEY);
    }

    private static LeaveRequest leave(ResultSet rows) throws SQLException {
        return new LeaveRequest(uuid(rows, "id"), rows.getString("number"), uuid(rows, "employee_id"),
                rows.getString("employee_name"), rows.getString("leave_type"), rows.getString("leave_type_name"),
                date(rows, "starts_on"), date(rows, "ends_on"), rows.getBoolean("half_day"), rows.getBigDecimal("days"),
                rows.getString("reason"), rows.getString("status"), uuid(rows, "approver_id"),
                rows.getString("approver_name"), rows.getString("decided_by_name"), instant(rows, "decided_at"),
                rows.getString("decision_note"), instant(rows, "created_at"), rows.getLong("version"),
                rows.getBoolean("decidable"));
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
            throw new IllegalStateException("Could not store an HR document", ex);
        }
    }

    private void forget(String key) {
        try {
            storage.delete(key);
        } catch (IOException ignored) {
            // Kept bytes nobody can reach are harmless; the refusal is what matters.
        }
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
