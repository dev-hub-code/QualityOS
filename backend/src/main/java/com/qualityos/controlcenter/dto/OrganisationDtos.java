package com.qualityos.controlcenter.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** The company's own departments, teams and people. */
public final class OrganisationDtos {

    private static final String STATUSES = "PROBATION|ACTIVE|ON_LEAVE|NOTICE_PERIOD|EXITED";

    private OrganisationDtos() {
    }

    public record Department(UUID id, String code, String name, String description, UUID headId, String headName,
            boolean active, long version, long employees) {
    }

    public record CreateDepartmentRequest(
            @NotBlank @Pattern(regexp = "[A-Z][A-Z0-9_]{1,49}", message = "Use capital letters, digits and underscores.")
            String code,
            @NotBlank @Size(max = 100) String name,
            @Size(max = 500) String description,
            @NotBlank @Size(max = 500) String reason) {
    }

    /** The head is one of its own people. */
    public record ChangeDepartmentRequest(
            @NotNull Long version,
            @NotBlank @Size(max = 100) String name,
            @Size(max = 500) String description,
            UUID headId,
            @NotNull Boolean active,
            @NotBlank @Size(max = 500) String reason) {
    }

    public record Team(UUID id, UUID departmentId, String name, String description, UUID leadId, String leadName,
            boolean active, long version, long employees) {
    }

    public record CreateTeamRequest(
            @NotNull UUID departmentId,
            @NotBlank @Size(max = 100) String name,
            @Size(max = 500) String description,
            @NotBlank @Size(max = 500) String reason) {
    }

    /** A team stays in its department. The lead is one of its own people. */
    public record ChangeTeamRequest(
            @NotNull Long version,
            @NotBlank @Size(max = 100) String name,
            @Size(max = 500) String description,
            UUID leadId,
            @NotNull Boolean active,
            @NotBlank @Size(max = 500) String reason) {
    }

    public record EmployeeEntry(UUID id, String employeeNumber, String fullName, String email, String designation,
            UUID departmentId, String departmentName, UUID teamId, String teamName, UUID managerId, String managerName,
            String status, LocalDate joinedOn, boolean hasAccess) {
    }

    /**
     * @param linked whether there is an account, whose address this then is
     * @param editable whether the person asking may change them
     * @param roles null to someone who may not read roles
     */
    public record Employee(UUID id, String employeeNumber, String fullName, String email, String designation,
            UUID departmentId, String departmentName, UUID teamId, String teamName, UUID managerId, String managerName,
            String status, LocalDate joinedOn, LocalDate exitedOn, long version, boolean linked, boolean hasAccess,
            boolean editable, List<String> roles) {
    }

    public record CreateEmployeeRequest(
            @NotBlank @Size(max = 200) String fullName,
            @NotBlank @Email @Size(max = 254) String email,
            @Size(max = 100) String designation,
            UUID departmentId,
            UUID teamId,
            UUID managerId,
            @NotNull @Pattern(regexp = "PROBATION|ACTIVE") String status,
            @NotNull LocalDate joinedOn,
            @NotBlank @Size(max = 500) String reason) {
    }

    /** The whole position, as it is to be from {@code effectiveOn}. */
    public record ChangeEmployeeRequest(
            @NotNull Long version,
            @NotBlank @Size(max = 200) String fullName,
            @NotBlank @Email @Size(max = 254) String email,
            @Size(max = 100) String designation,
            UUID departmentId,
            UUID teamId,
            UUID managerId,
            @NotNull @Pattern(regexp = STATUSES) String status,
            @NotNull LocalDate effectiveOn,
            @NotBlank @Size(max = 500) String reason) {
    }

    /** Everything as it was after one change. */
    public record HistoryEntry(long sequence, String kind, LocalDate effectiveOn, String fullName, String email,
            String designation, String departmentName, String teamName, String managerName, String status, String reason,
            String changedBy, Instant changedAt) {
    }

    /** Something still with an employee: a task, ticket, lead, deal, vulnerability, incident, opening, interview or escalation. */
    public record OpenWork(String kind, UUID id, String number, String title, String link, Instant since) {
    }

    public record HandOverRequest(
            @NotBlank @Pattern(regexp = "TASK|TICKET|LEAD|DEAL|VULNERABILITY|INCIDENT|OPENING|INTERVIEW|ESCALATION|ARTICLE|CUSTOMER_FOLLOW_UP")
            String kind,
            @NotNull UUID toEmployeeId,
            @NotBlank @Size(max = 500) String reason) {
    }

    /** @param managerId may be someone the person asking cannot see, who is then not in the list */
    public record HierarchyEntry(UUID id, String fullName, String designation, UUID managerId, String departmentName,
            String teamName, String status) {
    }
}
