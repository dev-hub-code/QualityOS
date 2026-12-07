package com.qualityos.controlcenter.service;

import com.qualityos.common.config.CorrelationIdFilter;
import com.qualityos.common.exception.BusinessRuleException;
import com.qualityos.common.exception.ConflictException;
import com.qualityos.common.exception.ResourceNotFoundException;
import com.qualityos.common.response.PageResponse;
import com.qualityos.controlcenter.dto.OrganisationDtos.ChangeDepartmentRequest;
import com.qualityos.controlcenter.dto.OrganisationDtos.ChangeEmployeeRequest;
import com.qualityos.controlcenter.dto.OrganisationDtos.ChangeTeamRequest;
import com.qualityos.controlcenter.dto.OrganisationDtos.CreateDepartmentRequest;
import com.qualityos.controlcenter.dto.OrganisationDtos.CreateEmployeeRequest;
import com.qualityos.controlcenter.dto.OrganisationDtos.CreateTeamRequest;
import com.qualityos.controlcenter.dto.OrganisationDtos.Department;
import com.qualityos.controlcenter.dto.OrganisationDtos.Employee;
import com.qualityos.controlcenter.dto.OrganisationDtos.EmployeeEntry;
import com.qualityos.controlcenter.dto.OrganisationDtos.HierarchyEntry;
import com.qualityos.controlcenter.dto.OrganisationDtos.HandOverRequest;
import com.qualityos.controlcenter.dto.OrganisationDtos.HistoryEntry;
import com.qualityos.controlcenter.dto.OrganisationDtos.OpenWork;
import com.qualityos.controlcenter.dto.OrganisationDtos.Team;
import com.qualityos.subscription.service.PlatformStepUp;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Who works here and where. As with roles, the rules are the database's. */
@Service
public class OrganisationService {

    private final JdbcTemplate jdbc;
    private final PlatformStepUp stepUp;
    private final TransactionTemplate tx;

    OrganisationService(JdbcTemplate jdbc, PlatformStepUp stepUp, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.stepUp = stepUp;
        this.tx = new TransactionTemplate(transactionManager);
    }

    public List<Department> departments() {
        return tx.execute(status -> jdbc.query("SELECT * FROM control_center.department_list()", (rows, row) ->
                new Department(uuid(rows, "id"), rows.getString("code"), rows.getString("name"),
                        rows.getString("description"), uuid(rows, "head_id"), rows.getString("head_name"),
                        rows.getBoolean("active"), rows.getLong("version"), rows.getLong("employees"))));
    }

    public List<Team> teams() {
        return tx.execute(status -> jdbc.query("SELECT * FROM control_center.team_list()", (rows, row) ->
                new Team(uuid(rows, "id"), uuid(rows, "department_id"), rows.getString("name"),
                        rows.getString("description"), uuid(rows, "lead_id"), rows.getString("lead_name"),
                        rows.getBoolean("active"), rows.getLong("version"), rows.getLong("employees"))));
    }

    public Department create(CreateDepartmentRequest request, String address) {
        return department(saveDepartment(null, null, request.code(), request.name(), request.description(), null, true,
                request.reason(), address));
    }

    public Department change(UUID id, ChangeDepartmentRequest request, String address) {
        return department(saveDepartment(id, request.version(), null, request.name(), request.description(),
                request.headId(), request.active(), request.reason(), address));
    }

    private UUID saveDepartment(UUID id, Long version, String code, String name, String description, UUID head,
            boolean active, String reason, String address) {
        return save("Department", "department_save(?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", id, version, code, name.trim(),
                description, head, active, reason, address, correlation());
    }

    public Team create(CreateTeamRequest request, String address) {
        return team(saveTeam(null, null, request.departmentId(), request.name(), request.description(), null, true,
                request.reason(), address));
    }

    public Team change(UUID id, ChangeTeamRequest request, String address) {
        return team(saveTeam(id, request.version(), null, request.name(), request.description(), request.leadId(),
                request.active(), request.reason(), address));
    }

    private UUID saveTeam(UUID id, Long version, UUID department, String name, String description, UUID lead,
            boolean active, String reason, String address) {
        return save("Team", "team_save(?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", id, version, department, name.trim(),
                description, lead, active, reason, address, correlation());
    }

    public PageResponse<EmployeeEntry> employees(String search, UUID department, UUID team, UUID manager, String status,
            int page, int size) {
        List<Long> total = new ArrayList<>();
        List<EmployeeEntry> items = tx.execute(open -> jdbc.query(
                "SELECT * FROM control_center.employee_page(?, ?, ?, ?, ?, ?, ?)", (rows, row) -> {
                    total.add(rows.getLong("total"));
                    return new EmployeeEntry(uuid(rows, "id"), rows.getString("employee_number"),
                            rows.getString("full_name"), rows.getString("work_email"), rows.getString("designation"),
                            uuid(rows, "department_id"), rows.getString("department_name"), uuid(rows, "team_id"),
                            rows.getString("team_name"), uuid(rows, "manager_id"), rows.getString("manager_name"),
                            rows.getString("status"), date(rows, "joined_on"), rows.getBoolean("has_access"));
                }, search == null || search.isBlank() ? null : search.trim(), department, team, status, manager, size,
                (int) Math.min((long) page * size, Integer.MAX_VALUE)));
        long count = total.isEmpty() ? 0 : total.getFirst();
        return new PageResponse<>(items, page, size, count, (int) Math.ceil((double) count / size));
    }

    public Employee employee(UUID id) {
        return tx.execute(status -> jdbc.query("SELECT * FROM control_center.employee_get(?)", (rows, row) -> {
            Array roles = rows.getArray("roles");
            return new Employee(uuid(rows, "id"), rows.getString("employee_number"), rows.getString("full_name"),
                    rows.getString("work_email"), rows.getString("designation"), uuid(rows, "department_id"),
                    rows.getString("department_name"), uuid(rows, "team_id"), rows.getString("team_name"),
                    uuid(rows, "manager_id"), rows.getString("manager_name"), rows.getString("status"),
                    date(rows, "joined_on"), date(rows, "exited_on"), rows.getLong("version"),
                    rows.getBoolean("linked"), rows.getBoolean("has_access"), rows.getBoolean("editable"),
                    roles == null ? null : List.of((String[]) roles.getArray()));
        }, id)).stream().findFirst().orElseThrow(() -> new ResourceNotFoundException("Employee", id.toString()));
    }

    /** What is still with an employee, for whoever manages them. */
    public List<OpenWork> openWork(UUID id) {
        employee(id);
        return tx.execute(status -> jdbc.query("SELECT * FROM control_center.employee_work_of(?)", (rows, row) ->
                new OpenWork(rows.getString("kind"), rows.getObject("id", UUID.class), rows.getString("number"),
                        rows.getString("title"), rows.getString("link"), rows.getTimestamp("since").toInstant()), id));
    }

    /** Hands every open item of one kind to someone else. Answers with what is still with them. */
    public List<OpenWork> handOver(UUID id, HandOverRequest request, String address) {
        stepUp.require();
        String outcome = tx.execute(status -> jdbc.queryForObject(
                "SELECT control_center.employee_hand_over(?, ?, ?, ?, ?, ?)", String.class, id, request.kind(),
                request.toEmployeeId(), request.reason(), address, correlation()));
        RuntimeException refusal = switch (String.valueOf(outcome)) {
            case "OK" -> null;
            case "NOT_FOUND" -> new ResourceNotFoundException("Employee", id.toString());
            case "SAME" -> new BusinessRuleException("Choose someone else to hand it to.");
            case "RECIPIENT" -> new BusinessRuleException(
                    "Choose someone who can sign in and works on this: support for tickets, sales for leads and deals, "
                            + "security for vulnerabilities and incidents.");
            case "NOTHING" -> new BusinessRuleException("They have none of this left.");
            case "REASON" -> new BusinessRuleException("Say why, in up to 500 characters.");
            default -> new IllegalStateException("Unexpected outcome " + outcome);
        };
        if (refusal != null) {
            throw refusal;
        }
        return openWork(id);
    }

    /** Everyone has joined, so no history means there is nobody there to be seen. */
    public List<HistoryEntry> history(UUID id) {
        List<HistoryEntry> history = tx.execute(status -> jdbc.query(
                "SELECT * FROM control_center.employee_history_of(?)", (rows, row) -> new HistoryEntry(
                        rows.getLong("sequence"), rows.getString("kind"), date(rows, "effective_on"),
                        rows.getString("full_name"), rows.getString("work_email"), rows.getString("designation"),
                        rows.getString("department_name"), rows.getString("team_name"), rows.getString("manager_name"),
                        rows.getString("status"), rows.getString("reason"), rows.getString("changed_by"),
                        rows.getTimestamp("changed_at").toInstant()), id));
        if (history.isEmpty()) {
            throw new ResourceNotFoundException("Employee", id.toString());
        }
        return history;
    }

    public List<HierarchyEntry> hierarchy() {
        return tx.execute(status -> jdbc.query("SELECT * FROM control_center.hierarchy()", (rows, row) ->
                new HierarchyEntry(uuid(rows, "id"), rows.getString("full_name"), rows.getString("designation"),
                        uuid(rows, "manager_id"), rows.getString("department_name"), rows.getString("team_name"),
                        rows.getString("status"))));
    }

    public Employee create(CreateEmployeeRequest request, String address) {
        return employee(save("Employee", "employee_create(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", request.fullName().trim(),
                request.email().trim(), request.designation(), request.departmentId(), request.teamId(),
                request.managerId(), request.status(), request.joinedOn(), request.reason(), address, correlation()));
    }

    public Employee change(UUID id, ChangeEmployeeRequest request, String address) {
        return employee(save("Employee", "employee_change(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", id,
                request.version(), request.fullName().trim(), request.email().trim(), request.designation(),
                request.departmentId(), request.teamId(), request.managerId(), request.status(), request.effectiveOn(),
                request.reason(), address, correlation()));
    }

    private Department department(UUID id) {
        return departments().stream().filter(department -> department.id().equals(id)).findFirst().orElseThrow();
    }

    private Team team(UUID id) {
        return teams().stream().filter(team -> team.id().equals(id)).findFirst().orElseThrow();
    }

    /** Confirms it is them, then answers with the id of what was saved or explains why it was not. */
    private UUID save(String what, String call, Object... arguments) {
        stepUp.require();
        String outcome = tx.execute(status ->
                jdbc.queryForObject("SELECT control_center." + call, String.class, arguments));
        RuntimeException refusal = switch (outcome) {
            case "NOT_FOUND" -> new ResourceNotFoundException(what, "");
            case "STALE" -> new ConflictException("Someone else changed this. Reload it and try again.");
            case "DUPLICATE" -> new ConflictException("Employee".equals(what)
                    ? "There is already an employee with this email." : "There is already one with this name or code.");
            case "NOT_A_MEMBER" -> new BusinessRuleException("Choose someone who works there.");
            case "NOT_EMPTY" -> new BusinessRuleException("Move its people, and close its teams, first.");
            case "BEYOND_YOURS" -> new BusinessRuleException("You can only place people in your own department or team.");
            case "OWN_RECORD" -> new BusinessRuleException("You cannot change your own record.");
            case "LINKED" -> new BusinessRuleException("The email is the one they sign in with, so it cannot be changed here.");
            case "DATE" -> new BusinessRuleException(
                    "The date cannot be in the future, nor before the last change to this person.");
            case "UNKNOWN_DEPARTMENT" -> new BusinessRuleException("Choose an active department.");
            case "UNKNOWN_TEAM" -> new BusinessRuleException("Choose an active team of the department.");
            case "UNKNOWN_MANAGER" -> new BusinessRuleException("Choose a manager who works here.");
            case "CIRCLE" -> new BusinessRuleException("This manager already reports to them, directly or through others.");
            case "LEADS" -> new BusinessRuleException("They head the department or lead the team. Choose someone else for that first.");
            case "HAS_ACCESS" -> new BusinessRuleException("They can still sign in to the Control Center. Deactivate them under Operators first.");
            case "HAS_REPORTS" -> new BusinessRuleException("People still report to them. Give those another manager first.");
            case "HAS_OPEN_WORK" -> new BusinessRuleException(
                    "Work is still theirs. Hand it over to someone else, under Open work on their page, first.");
            default -> null;
        };
        if (refusal != null) {
            throw refusal;
        }
        return UUID.fromString(outcome);
    }

    private static String correlation() {
        return MDC.get(CorrelationIdFilter.MDC_KEY);
    }

    private static UUID uuid(ResultSet rows, String column) throws SQLException {
        return rows.getObject(column, UUID.class);
    }

    private static LocalDate date(ResultSet rows, String column) throws SQLException {
        return rows.getObject(column, LocalDate.class);
    }
}
