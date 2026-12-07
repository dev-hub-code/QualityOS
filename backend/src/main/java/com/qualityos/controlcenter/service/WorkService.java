package com.qualityos.controlcenter.service;

import com.qualityos.common.attachment.AttachmentService;
import com.qualityos.common.attachment.FileStorage;
import com.qualityos.common.attachment.FileTypeDetector;
import com.qualityos.common.config.CorrelationIdFilter;
import com.qualityos.common.exception.BusinessRuleException;
import com.qualityos.common.exception.ConflictException;
import com.qualityos.common.exception.ResourceNotFoundException;
import com.qualityos.common.response.PageResponse;
import com.qualityos.controlcenter.dto.WorkDtos.Activity;
import com.qualityos.controlcenter.dto.WorkDtos.AssignTaskRequest;
import com.qualityos.controlcenter.dto.WorkDtos.Assignee;
import com.qualityos.controlcenter.dto.WorkDtos.Board;
import com.qualityos.controlcenter.dto.WorkDtos.BoardCard;
import com.qualityos.controlcenter.dto.WorkDtos.ChangeTaskRequest;
import com.qualityos.controlcenter.dto.WorkDtos.ChangeWorkflowRequest;
import com.qualityos.controlcenter.dto.WorkDtos.Comment;
import com.qualityos.controlcenter.dto.WorkDtos.CreateTaskRequest;
import com.qualityos.controlcenter.dto.WorkDtos.CreateWorkflowRequest;
import com.qualityos.controlcenter.dto.WorkDtos.MoveTaskRequest;
import com.qualityos.controlcenter.dto.WorkDtos.NextState;
import com.qualityos.controlcenter.dto.WorkDtos.PendingMove;
import com.qualityos.controlcenter.dto.WorkDtos.PersonOption;
import com.qualityos.controlcenter.dto.WorkDtos.Place;
import com.qualityos.controlcenter.dto.WorkDtos.StateRequest;
import com.qualityos.controlcenter.dto.WorkDtos.Task;
import com.qualityos.controlcenter.dto.WorkDtos.TaskEntry;
import com.qualityos.controlcenter.dto.WorkDtos.TaskFile;
import com.qualityos.controlcenter.dto.WorkDtos.Workflow;
import com.qualityos.controlcenter.dto.WorkDtos.WorkflowPermission;
import com.qualityos.controlcenter.dto.WorkDtos.WorkflowState;
import com.qualityos.subscription.service.PlatformStepUp;
import java.io.IOException;
import java.io.InputStream;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Tasks and workflows. Who may see and do what is the database's to decide; this turns its answers into replies. */
@Service
public class WorkService {

    private static final int HEADER_BYTES = 16;

    private final JdbcTemplate jdbc;
    private final JsonMapper json;
    private final FileStorage storage;
    private final PlatformStepUp stepUp;
    private final TransactionTemplate tx;

    WorkService(JdbcTemplate jdbc, JsonMapper json, FileStorage storage, PlatformStepUp stepUp,
            PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.json = json;
        this.storage = storage;
        this.stepUp = stepUp;
        this.tx = new TransactionTemplate(transactionManager);
    }

    public record Download(String fileName, String contentType, long sizeBytes, InputStream content) {
    }

    public PageResponse<TaskEntry> tasks(String view, String search, String category, UUID department, UUID assignee,
            int page, int size) {
        List<Long> total = new ArrayList<>();
        List<TaskEntry> items = tx.execute(status -> jdbc.query(
                "SELECT * FROM control_center.task_page(?, ?, ?, ?, ?, ?, ?)", (rows, row) -> {
                    total.add(rows.getLong("total"));
                    return new TaskEntry(uuid(rows, "id"), rows.getString("number"), rows.getString("title"),
                            rows.getString("priority"), rows.getString("state_name"), rows.getString("state_category"),
                            rows.getString("workflow_name"), rows.getString("department_name"),
                            rows.getString("team_name"), date(rows, "due_on"),
                            List.of((String[]) rows.getArray("assignees").getArray()),
                            rows.getString("created_by_name"), instant(rows, "updated_at"));
                }, view, search == null || search.isBlank() ? null : search.trim(), category, department, assignee, size,
                (int) Math.min((long) page * size, Integer.MAX_VALUE)));
        long count = total.isEmpty() ? 0 : total.getFirst();
        return new PageResponse<>(items, page, size, count, (int) Math.ceil((double) count / size));
    }

    public Task task(UUID id) {
        return tx.execute(status -> jdbc.query("SELECT * FROM control_center.task_get(?)", (rows, row) -> new Task(
                uuid(rows, "id"), rows.getString("number"), rows.getString("title"), rows.getString("description"),
                rows.getString("priority"), uuid(rows, "workflow_id"), rows.getString("workflow_name"),
                uuid(rows, "state_id"), rows.getString("state_name"), rows.getString("state_category"),
                uuid(rows, "department_id"), rows.getString("department_name"), uuid(rows, "team_id"),
                rows.getString("team_name"), date(rows, "due_on"), uuid(rows, "created_by"),
                rows.getString("created_by_name"), instant(rows, "created_at"), instant(rows, "updated_at"),
                instant(rows, "closed_at"), rows.getLong("version"), rows.getString("access"),
                rows.getBoolean("may_assign"),
                json.readValue(rows.getString("assignees"), new TypeReference<List<Assignee>>() { }),
                json.readValue(rows.getString("next_states"), new TypeReference<List<NextState>>() { }),
                rows.getString("pending_move") == null ? null
                        : json.readValue(rows.getString("pending_move"), PendingMove.class)), id))
                .stream().findFirst().orElseThrow(() -> new ResourceNotFoundException("Task", id.toString()));
    }

    public Task create(CreateTaskRequest request) {
        return task(UUID.fromString(answer(tx.execute(status -> jdbc.queryForObject(
                "SELECT control_center.task_create(?, ?, ?, ?, ?, ?, ?, ?::uuid[])", String.class, request.title(),
                request.description(), request.workflowId(), request.priority(), request.departmentId(),
                request.teamId(), request.dueOn(),
                ids(request.assigneeIds() == null ? List.of() : request.assigneeIds()))))));
    }

    public Task change(UUID id, ChangeTaskRequest request) {
        answer(tx.execute(status -> jdbc.queryForObject(
                "SELECT control_center.task_change(?, ?, ?, ?, ?, ?, ?, ?)", String.class, id, request.version(),
                request.title(), request.description(), request.priority(), request.departmentId(), request.teamId(),
                request.dueOn())));
        return task(id);
    }

    public Task move(UUID id, MoveTaskRequest request) {
        answer(tx.execute(status -> jdbc.queryForObject("SELECT control_center.task_move(?, ?, ?, ?)", String.class,
                id, request.version(), request.stateId(), request.note())));
        return task(id);
    }

    /** At most this many cards are shown on a board; the list carries the rest. */
    static final int BOARD_CARDS = 300;

    public Board board(UUID workflowId, String view, UUID department, String search) {
        Workflow workflow = workflows().stream()
                .filter(candidate -> workflowId == null ? candidate.isDefault() : candidate.id().equals(workflowId))
                .findFirst().orElseThrow(() -> new ResourceNotFoundException("Workflow", String.valueOf(workflowId)));
        List<Long> total = new ArrayList<>();
        List<BoardCard> cards = tx.execute(status -> jdbc.query(
                "SELECT * FROM control_center.task_board(?, ?, ?, ?, ?)", (rows, row) -> {
                    total.add(rows.getLong("total"));
                    return new BoardCard(uuid(rows, "id"), rows.getString("number"), rows.getString("title"),
                            rows.getString("priority"), uuid(rows, "state_id"), date(rows, "due_on"),
                            List.of((String[]) rows.getArray("assignees").getArray()),
                            rows.getString("department_name"), rows.getLong("version"),
                            rows.getString("waiting_for"), instant(rows, "closed_at"));
                }, workflow.id(), view, department, search == null || search.isBlank() ? null : search.trim(),
                BOARD_CARDS));
        return new Board(workflow, cards, !total.isEmpty() && total.getFirst() > cards.size());
    }

    public List<WorkflowPermission> workflowPermissions() {
        return tx.execute(status -> jdbc.query("SELECT * FROM control_center.workflow_permissions()", (rows, row) ->
                new WorkflowPermission(rows.getString("code"), rows.getString("area"), rows.getString("description"),
                        rows.getBoolean("scopable"))));
    }

    public Task assign(UUID id, AssignTaskRequest request) {
        answer(tx.execute(status -> jdbc.queryForObject("SELECT control_center.task_assign(?, ?, ?::uuid[])", String.class,
                id, request.version(), ids(request.assigneeIds()))));
        return task(id);
    }

    public List<Comment> comments(UUID id) {
        task(id);
        return tx.execute(status -> jdbc.query("SELECT * FROM control_center.task_comments_of(?)", (rows, row) ->
                new Comment(uuid(rows, "id"), rows.getString("author"), rows.getString("body"),
                        instant(rows, "created_at")), id));
    }

    public Comment comment(UUID id, String body) {
        UUID comment = UUID.fromString(answer(tx.execute(status -> jdbc.queryForObject(
                "SELECT control_center.task_comment(?, ?)", String.class, id, body))));
        return comments(id).stream().filter(entry -> entry.id().equals(comment)).findFirst().orElseThrow();
    }

    public List<TaskFile> files(UUID id) {
        task(id);
        return tx.execute(status -> jdbc.query("SELECT * FROM control_center.task_files_of(?)", (rows, row) ->
                new TaskFile(uuid(rows, "id"), rows.getString("file_name"), rows.getString("content_type"),
                        rows.getLong("size_bytes"), rows.getString("uploaded_by"), instant(rows, "uploaded_at"),
                        rows.getBoolean("removable")), id));
    }

    /** Checked before the bytes are kept, so that nobody can fill the storage with files for tasks they cannot touch. */
    public TaskFile upload(UUID id, MultipartFile file) {
        String access = task(id).access();
        if ("VIEW".equals(access)) {
            throw new AccessDeniedException("Read only");
        }
        if (file.isEmpty()) {
            throw new BusinessRuleException("The file is empty.");
        }
        String contentType = detectType(file);
        UUID fileId = UUID.randomUUID();
        String key = "control-center/tasks/" + id + "/" + fileId;
        String sha256 = store(key, file);
        try {
            answer(tx.execute(status -> jdbc.queryForObject(
                    "SELECT control_center.task_file_add(?, ?, ?, ?, ?, ?, ?)", String.class, id, fileId,
                    AttachmentService.sanitize(file.getOriginalFilename()), contentType, file.getSize(), sha256, key)));
        } catch (RuntimeException refused) {
            forget(key);
            throw refused;
        }
        return files(id).stream().filter(entry -> entry.id().equals(fileId)).findFirst().orElseThrow();
    }

    public Download download(UUID file) throws IOException {
        Map<String, Object> found = tx.execute(status -> jdbc.queryForList(
                "SELECT * FROM control_center.task_file_get(?)", file)).stream().findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("File", file.toString()));
        return new Download((String) found.get("file_name"), (String) found.get("content_type"),
                ((Number) found.get("size_bytes")).longValue(), storage.open((String) found.get("storage_key")));
    }

    public void remove(UUID file) {
        answer(tx.execute(status -> jdbc.queryForObject("SELECT control_center.task_file_remove(?)", String.class, file)));
    }

    public List<Activity> activity(UUID id) {
        task(id);
        return tx.execute(status -> jdbc.query("SELECT * FROM control_center.task_activity_of(?)", (rows, row) ->
                new Activity(rows.getLong("id"), rows.getString("kind"), rows.getString("actor"),
                        map(rows.getString("before")), map(rows.getString("after")), instant(rows, "occurred_at")), id));
    }

    public List<PersonOption> people(String search) {
        return tx.execute(status -> jdbc.query("SELECT * FROM control_center.task_people(?)", (rows, row) ->
                new PersonOption(uuid(rows, "id"), rows.getString("full_name"), rows.getString("department_name")),
                search == null || search.isBlank() ? null : search.trim()));
    }

    public List<Place> places() {
        return tx.execute(status -> jdbc.query("SELECT * FROM control_center.task_places()", (rows, row) ->
                new Place(uuid(rows, "department_id"), rows.getString("department_name"), uuid(rows, "team_id"),
                        rows.getString("team_name"))));
    }

    public List<Workflow> workflows() {
        return tx.execute(status -> jdbc.query("SELECT * FROM control_center.workflow_list()", (rows, row) ->
                new Workflow(uuid(rows, "id"), rows.getString("code"), rows.getString("name"),
                        rows.getString("description"), uuid(rows, "department_id"), rows.getString("department_name"),
                        rows.getBoolean("is_default"), rows.getBoolean("active"), rows.getLong("version"),
                        rows.getLong("tasks"),
                        json.readValue(rows.getString("states"), new TypeReference<List<WorkflowState>>() { }))));
    }

    public Workflow create(CreateWorkflowRequest request, String address) {
        return workflow(saveWorkflow(null, null, request.code(), request.name(), request.description(),
                request.departmentId(), true, request.states(), request.reason(), address));
    }

    public Workflow change(UUID id, ChangeWorkflowRequest request, String address) {
        return workflow(saveWorkflow(id, request.version(), null, request.name(), request.description(),
                request.departmentId(), request.active(), request.states(), request.reason(), address));
    }

    private UUID saveWorkflow(UUID id, Long version, String code, String name, String description, UUID department,
            boolean active, List<StateRequest> states, String reason, String address) {
        stepUp.require();
        List<Map<String, Object>> given = states.stream().map(state -> {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("code", state.code());
            entry.put("name", state.name());
            entry.put("category", state.category());
            entry.put("initial", state.initial());
            entry.put("next", state.next());
            entry.put("notifyPermission", blankToNull(state.notifyPermission()));
            entry.put("rules", state.rules() == null ? List.of() : state.rules().stream()
                    .filter(rule -> blankToNull(rule.permission()) != null || Boolean.TRUE.equals(rule.noteRequired())
                            || rule.approvalRuleId() != null)
                    .map(rule -> {
                        Map<String, Object> moveRule = new LinkedHashMap<>();
                        moveRule.put("to", rule.to());
                        moveRule.put("permission", blankToNull(rule.permission()));
                        moveRule.put("noteRequired", Boolean.TRUE.equals(rule.noteRequired()));
                        moveRule.put("approvalRuleId", rule.approvalRuleId());
                        return moveRule;
                    }).toList());
            return entry;
        }).toList();
        String written = json.writeValueAsString(given);
        return UUID.fromString(answer(tx.execute(status -> jdbc.queryForObject(
                "SELECT control_center.workflow_save(?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?)", String.class, id, version,
                code, name, description, department, active, written, reason, address,
                MDC.get(CorrelationIdFilter.MDC_KEY)))));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private Workflow workflow(UUID id) {
        return workflows().stream().filter(workflow -> workflow.id().equals(id)).findFirst().orElseThrow();
    }

    /** The database's answer: the id of what changed, or why nothing did. */
    private static String answer(String outcome) {
        RuntimeException refusal = switch (outcome) {
            case "NOT_FOUND" -> new ResourceNotFoundException("Task", "");
            case "READ_ONLY" -> new AccessDeniedException("You can read this task but not change it.");
            case "NOT_YOURS" -> new AccessDeniedException("Only whoever started it, or someone who manages it, may do this.");
            case "STALE" -> new ConflictException("Someone else changed this while you were working on it. "
                    + "Nothing of theirs or yours was saved over: reload to see their change, then make yours again.");
            case "DUPLICATE" -> new ConflictException("There is already a workflow with this code or name.");
            case "NOT_ALLOWED" -> new BusinessRuleException("The workflow does not allow that move from where the task is.");
            case "UNKNOWN_DEPARTMENT" -> new BusinessRuleException("Choose an active department.");
            case "UNKNOWN_TEAM" -> new BusinessRuleException("Choose an active team of the department.");
            case "UNKNOWN_WORKFLOW" -> new BusinessRuleException("Choose an active workflow offered for this department.");
            case "WORKFLOW_DEPARTMENT" -> new BusinessRuleException(
                    "This task's workflow is only for its department, so the task cannot move to another.");
            case "UNKNOWN_ASSIGNEE" -> new BusinessRuleException("Choose people who work here.");
            case "TOO_MANY" -> new BusinessRuleException("A task can be with at most 20 people.");
            case "STATES" -> new BusinessRuleException("A workflow needs 2 to 20 states with different codes, exactly one "
                    + "of them to start in, which is open or in progress, and at least one that finishes.");
            case "TRANSITIONS" -> new BusinessRuleException("A move can only go to another state of the workflow.");
            case "IN_USE" -> new BusinessRuleException("Tasks are in a state this would remove or change, or belong to "
                    + "another department. Move them first.");
            case "MOVE_PENDING" -> new ConflictException("A move of this task is waiting for approval. It makes no "
                    + "other move until that is decided, or withdrawn by whoever asked.");
            case "MOVE_PERMISSION" -> new AccessDeniedException(
                    "This move needs a permission your roles do not give you for this task's department or team.");
            case "MOVE_NOTE" -> new BusinessRuleException("This move needs a note saying why.");
            case "MOVE_RULE_OFF" -> new BusinessRuleException("The approval rule this move needs is switched off, or is "
                    + "for another department. Ask whoever manages workflows to choose another.");
            case "MOVE_RULES" -> new BusinessRuleException("Each rule must be for a move the state makes, at most one for "
                    + "each, naming a permission there is and, for an approval, an active rule that is asked for "
                    + "directly and is for this workflow's department or for any.");
            case "PENDING_MOVE" -> new BusinessRuleException(
                    "A task is waiting for approval to make a move this would take away. Let it be decided first.");
            case "DEFAULT" -> new BusinessRuleException(
                    "The default workflow is for every task, so it cannot be switched off or limited to a department.");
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
            throw new IllegalStateException("Could not store a task file", ex);
        }
    }

    private void forget(String key) {
        try {
            storage.delete(key);
        } catch (IOException ignored) {
            // Kept bytes nobody can reach are harmless; the refusal is what matters.
        }
    }

    private static String[] ids(List<UUID> values) {
        return values.stream().map(UUID::toString).toArray(String[]::new);
    }

    private Map<String, Object> map(String value) {
        return value == null ? null : json.readValue(value, new TypeReference<>() { });
    }

    private static UUID uuid(ResultSet rows, String column) throws SQLException {
        return rows.getObject(column, UUID.class);
    }

    private static LocalDate date(ResultSet rows, String column) throws SQLException {
        return rows.getObject(column, LocalDate.class);
    }

    private static Instant instant(ResultSet rows, String column) throws SQLException {
        java.sql.Timestamp value = rows.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
