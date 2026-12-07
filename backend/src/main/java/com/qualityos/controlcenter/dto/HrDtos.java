package com.qualityos.controlcenter.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** HR: personal records, pay, documents, leave, attendance and the HR roles HR gives. */
public final class HrDtos {

    private HrDtos() {
    }

    /** Pay fields are null and payVisible false for whoever may not read pay. */
    public record HrRecord(UUID employeeId, String fullName, LocalDate dateOfBirth, String personalEmail,
            String personalPhone, String address, String emergencyContactName, String emergencyContactPhone, long version,
            Instant updatedAt, boolean payVisible, String payGrade, BigDecimal annualCtc, Long payVersion, boolean editable,
            boolean payEditable) {
    }

    public record HrRecordRequest(@NotNull Long version, LocalDate dateOfBirth, @Email @Size(max = 320) String personalEmail,
            @Size(max = 40) String personalPhone, @Size(max = 1000) String address,
            @Size(max = 200) String emergencyContactName, @Size(max = 40) String emergencyContactPhone,
            @NotBlank @Size(max = 500) String reason) {
    }

    public record PayRequest(@NotNull Long version, @Size(max = 50) String payGrade,
            @DecimalMin("0") @DecimalMax("9999999999") BigDecimal annualCtc, @NotBlank @Size(max = 500) String reason) {
    }

    public record HrDocument(UUID id, String kind, String fileName, String contentType, long sizeBytes, String uploadedBy,
            Instant uploadedAt) {
    }

    public record Holiday(LocalDate date, String name) {
    }

    public record HolidayRequest(@NotNull LocalDate date, @NotBlank @Size(max = 200) String name,
            @NotBlank @Size(max = 500) String reason) {
    }

    public record LeaveType(String code, String name, BigDecimal annualDays, boolean paid, boolean active, int position,
            long version) {
    }

    /** version null: a new type. annualDays null: no limit. */
    public record LeaveTypeRequest(Long version, @NotBlank @Size(max = 100) String name,
            @DecimalMin("0") @DecimalMax("365") BigDecimal annualDays, @NotNull Boolean paid, @NotNull Boolean active,
            @NotBlank @Size(max = 500) String reason) {
    }

    public record NewLeaveTypeRequest(@NotBlank @Pattern(regexp = "[A-Z][A-Z_]{1,29}") String code,
            @NotBlank @Size(max = 100) String name, @DecimalMin("0") @DecimalMax("365") BigDecimal annualDays,
            @NotNull Boolean paid, @NotBlank @Size(max = 500) String reason) {
    }

    public record Balance(String leaveType, String name, boolean paid, BigDecimal entitled, BigDecimal adjusted,
            BigDecimal taken, BigDecimal pending, BigDecimal remaining) {
    }

    public record AdjustmentRequest(@NotNull UUID employeeId, @NotBlank String leaveType,
            @NotNull @Min(2000) @Max(2100) Integer year,
            @NotNull @DecimalMin("-365") @DecimalMax("365") BigDecimal days, @NotBlank @Size(max = 500) String reason) {
    }

    public record LeaveRequest(UUID id, String number, UUID employeeId, String employeeName, String leaveType,
            String leaveTypeName, LocalDate startsOn, LocalDate endsOn, boolean halfDay, BigDecimal days, String reason,
            String status, UUID approverId, String approverName, String decidedBy, Instant decidedAt, String decisionNote,
            Instant createdAt, long version, boolean decidable) {
    }

    public record AskLeaveRequest(@NotBlank String leaveType, @NotNull LocalDate startsOn, @NotNull LocalDate endsOn,
            Boolean halfDay, @Size(max = 1000) String reason) {
    }

    public record DecideLeaveRequest(@NotNull Long version, @NotBlank @Pattern(regexp = "APPROVED|REJECTED") String decision,
            @Size(max = 1000) String note) {
    }

    public record CancelLeaveRequest(@NotNull Long version, @Size(max = 1000) String note) {
    }

    public record AttendanceDay(LocalDate day, String kind, Instant checkedInAt, Instant checkedOutAt, Integer workedMinutes,
            boolean corrected, String correctedReason, String leaveNumber, String holiday, Long version) {
    }

    public record CorrectAttendanceRequest(@NotNull Instant checkedInAt, Instant checkedOutAt,
            @NotBlank @Size(max = 500) String reason) {
    }

    public record HrRole(String code, String name, boolean held, boolean changeable) {
    }

    public record HrRoleRequest(@NotNull Boolean hold, @NotBlank @Size(max = 500) String reason) {
    }
}
