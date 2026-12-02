-- Work: tasks, who they are with, their comments, files and history, and the workflows they move through. See
-- docs/CONTROL_CENTER_PLAN.md, slice 2a. As before, the application reaches these tables only through functions that
-- check who is asking.
--
-- Everyone works on the tasks they created or were given, with no permission. CC_TASK_VIEW and CC_TASK_MANAGE open
-- other people's, everywhere or in the holder's own department or team. CC_TASK_CREATE starts new ones.
--
-- A task's version changes with its fields, its state and who has it. Comments and files are added beside it and never
-- change it, so two people working on one task cannot lose each other's notes; two changing its fields at once are told.

INSERT INTO control_center.permissions (code, area, description, scopable) VALUES
    ('CC_TASK_CREATE', 'Work', 'Start tasks and give them to people', false),
    ('CC_TASK_VIEW', 'Work', 'Read other people''s tasks', true),
    ('CC_TASK_MANAGE', 'Work', 'Change, move and reassign other people''s tasks', true),
    ('CC_WORKFLOW_MANAGE', 'Work', 'Create and change workflows', false);

-- Everyone with a default role may start tasks. Reading and changing other people's is for a lead, given over their own
-- department or team, or for Audit, which reads everything.
INSERT INTO control_center.roles (code, name, description)
SELECT 'DEPARTMENT_LEAD', 'Department Lead',
       'Other people''s tasks and employees. Give it over the holder''s department or team.'
WHERE NOT EXISTS (SELECT 1 FROM control_center.roles WHERE code = 'DEPARTMENT_LEAD' OR lower(name) = 'department lead');
INSERT INTO control_center.role_permissions (role_id, permission_code)
SELECT r.id, c FROM control_center.roles r, unnest(ARRAY['CC_TASK_CREATE', 'CC_TASK_VIEW', 'CC_TASK_MANAGE', 'CC_EMPLOYEE_VIEW']) c
WHERE r.code = 'DEPARTMENT_LEAD' AND NOT EXISTS (SELECT 1 FROM control_center.role_permissions rp WHERE rp.role_id = r.id)
ON CONFLICT DO NOTHING;
INSERT INTO control_center.role_permissions (role_id, permission_code)
SELECT r.id, 'CC_TASK_CREATE' FROM control_center.roles r
WHERE r.code IN ('SUPPORT_ENGINEER', 'SENIOR_SUPPORT_ENGINEER', 'SUPPORT_MANAGER', 'SALES_EXECUTIVE',
                 'SENIOR_SALES_EXECUTIVE', 'SALES_MANAGER', 'HR_MANAGER', 'SENIOR_HR', 'RECRUITING_MANAGER', 'RECRUITER',
                 'SECURITY_ENGINEER', 'SENIOR_SECURITY_ENGINEER', 'SECURITY_MANAGER', 'DATA_SCIENTIST',
                 'SENIOR_DATA_SCIENTIST', 'BUSINESS_ADMINISTRATOR', 'BILLING_ADMIN')
ON CONFLICT DO NOTHING;
INSERT INTO control_center.role_permissions (role_id, permission_code)
SELECT r.id, 'CC_TASK_VIEW' FROM control_center.roles r WHERE r.code = 'READ_ONLY_AUDITOR'
ON CONFLICT DO NOTHING;

CREATE TABLE control_center.workflows (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    code text NOT NULL UNIQUE,
    name text NOT NULL,
    description text,
    -- Offered only for tasks of this department. None: for any task.
    department_id uuid REFERENCES control_center.departments (id),
    -- Used when a task names none. There is one, and it is for any task.
    is_default boolean DEFAULT false NOT NULL,
    active boolean DEFAULT true NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT ck_workflows_code CHECK (code ~ '^[A-Z][A-Z0-9_]{1,49}$'),
    CONSTRAINT ck_workflows_default CHECK (NOT is_default OR (active AND department_id IS NULL))
);
CREATE UNIQUE INDEX uq_workflows_name ON control_center.workflows (lower(name));
CREATE UNIQUE INDEX uq_workflows_default ON control_center.workflows (is_default) WHERE is_default;
CREATE INDEX ix_workflows_department ON control_center.workflows (department_id);

-- A state's category is fixed, so that "open" and "done" mean the same whatever a workflow calls them.
CREATE TABLE control_center.workflow_states (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    workflow_id uuid NOT NULL REFERENCES control_center.workflows (id),
    code text NOT NULL,
    name text NOT NULL,
    category text NOT NULL,
    position integer NOT NULL,
    is_initial boolean DEFAULT false NOT NULL,
    CONSTRAINT ck_workflow_states_code CHECK (code ~ '^[A-Z][A-Z0-9_]{0,49}$'),
    CONSTRAINT ck_workflow_states_category CHECK (category IN ('OPEN', 'ACTIVE', 'DONE', 'CANCELLED')),
    CONSTRAINT ck_workflow_states_initial CHECK (NOT is_initial OR category IN ('OPEN', 'ACTIVE')),
    CONSTRAINT uq_workflow_states_code UNIQUE (workflow_id, code),
    -- What a task's state is checked against, with its workflow.
    CONSTRAINT uq_workflow_states_workflow UNIQUE (id, workflow_id)
);
CREATE UNIQUE INDEX uq_workflow_states_initial ON control_center.workflow_states (workflow_id) WHERE is_initial;

CREATE TABLE control_center.workflow_transitions (
    workflow_id uuid NOT NULL REFERENCES control_center.workflows (id),
    from_state uuid NOT NULL,
    to_state uuid NOT NULL,
    PRIMARY KEY (from_state, to_state),
    FOREIGN KEY (from_state, workflow_id) REFERENCES control_center.workflow_states (id, workflow_id),
    FOREIGN KEY (to_state, workflow_id) REFERENCES control_center.workflow_states (id, workflow_id),
    CONSTRAINT ck_workflow_transitions_move CHECK (from_state <> to_state)
);
CREATE INDEX ix_workflow_transitions_workflow ON control_center.workflow_transitions (workflow_id);
CREATE INDEX ix_workflow_transitions_to ON control_center.workflow_transitions (to_state, workflow_id);

CREATE SEQUENCE control_center.task_numbers;

CREATE TABLE control_center.tasks (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    number text NOT NULL UNIQUE DEFAULT 'T-' || lpad(nextval('control_center.task_numbers')::text, 6, '0'),
    title text NOT NULL,
    description text,
    workflow_id uuid NOT NULL REFERENCES control_center.workflows (id),
    state_id uuid NOT NULL,
    priority text DEFAULT 'MEDIUM' NOT NULL,
    department_id uuid REFERENCES control_center.departments (id),
    team_id uuid,
    due_on date,
    created_by uuid NOT NULL REFERENCES control_center.employees (id),
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    closed_at timestamp with time zone,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_tasks_title CHECK (length(btrim(title)) BETWEEN 1 AND 200),
    CONSTRAINT ck_tasks_priority CHECK (priority IN ('LOW', 'MEDIUM', 'HIGH', 'URGENT')),
    CONSTRAINT ck_tasks_team CHECK (team_id IS NULL OR department_id IS NOT NULL),
    FOREIGN KEY (state_id, workflow_id) REFERENCES control_center.workflow_states (id, workflow_id),
    FOREIGN KEY (team_id, department_id) REFERENCES control_center.teams (id, department_id)
);
CREATE INDEX ix_tasks_workflow ON control_center.tasks (workflow_id);
CREATE INDEX ix_tasks_state ON control_center.tasks (state_id, workflow_id);
CREATE INDEX ix_tasks_department ON control_center.tasks (department_id);
CREATE INDEX ix_tasks_team ON control_center.tasks (team_id, department_id);
CREATE INDEX ix_tasks_created_by ON control_center.tasks (created_by);
CREATE INDEX ix_tasks_updated ON control_center.tasks (updated_at DESC, id DESC);

-- Rows end and are kept, as with roles, so who had a task on a day can be answered.
CREATE TABLE control_center.task_assignments (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    task_id uuid NOT NULL REFERENCES control_center.tasks (id),
    employee_id uuid NOT NULL REFERENCES control_center.employees (id),
    assigned_by uuid NOT NULL REFERENCES control_center.employees (id),
    assigned_at timestamp with time zone DEFAULT now() NOT NULL,
    ended_by uuid REFERENCES control_center.employees (id),
    ended_at timestamp with time zone
);
CREATE UNIQUE INDEX uq_task_assignments_open ON control_center.task_assignments (task_id, employee_id) WHERE ended_at IS NULL;
CREATE INDEX ix_task_assignments_employee ON control_center.task_assignments (employee_id) WHERE ended_at IS NULL;
CREATE INDEX ix_task_assignments_assigned_by ON control_center.task_assignments (assigned_by);
CREATE INDEX ix_task_assignments_ended_by ON control_center.task_assignments (ended_by);

-- Never changed or removed: what was said stays said.
CREATE TABLE control_center.task_comments (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    task_id uuid NOT NULL REFERENCES control_center.tasks (id),
    author_id uuid NOT NULL REFERENCES control_center.employees (id),
    body text NOT NULL,
    created_at timestamp with time zone DEFAULT clock_timestamp() NOT NULL,
    CONSTRAINT ck_task_comments_body CHECK (length(btrim(body)) BETWEEN 1 AND 5000)
);
CREATE INDEX ix_task_comments_task ON control_center.task_comments (task_id, created_at);
CREATE INDEX ix_task_comments_author ON control_center.task_comments (author_id);

-- Outside any customer's storage prefix. A removed file is hidden and kept.
CREATE TABLE control_center.task_files (
    id uuid PRIMARY KEY,
    task_id uuid NOT NULL REFERENCES control_center.tasks (id),
    file_name text NOT NULL,
    content_type text NOT NULL,
    size_bytes bigint NOT NULL,
    sha256 text NOT NULL,
    storage_key text NOT NULL UNIQUE,
    uploaded_by uuid NOT NULL REFERENCES control_center.employees (id),
    uploaded_at timestamp with time zone DEFAULT now() NOT NULL,
    removed_by uuid REFERENCES control_center.employees (id),
    removed_at timestamp with time zone,
    CONSTRAINT ck_task_files_key CHECK (storage_key LIKE 'control-center/%')
);
CREATE INDEX ix_task_files_task ON control_center.task_files (task_id);
CREATE INDEX ix_task_files_uploaded_by ON control_center.task_files (uploaded_by);
CREATE INDEX ix_task_files_removed_by ON control_center.task_files (removed_by);

-- Everything that happened to a task, in order. Written by the change it describes, in the same step.
CREATE TABLE control_center.task_activity (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    task_id uuid NOT NULL REFERENCES control_center.tasks (id),
    actor_id uuid NOT NULL REFERENCES control_center.employees (id),
    kind text NOT NULL,
    before jsonb,
    after jsonb,
    occurred_at timestamp with time zone DEFAULT clock_timestamp() NOT NULL,
    CONSTRAINT ck_task_activity_kind CHECK (kind IN ('CREATED', 'CHANGED', 'MOVED', 'ASSIGNED', 'COMMENTED',
                                                     'FILE_ADDED', 'FILE_REMOVED'))
);
CREATE INDEX ix_task_activity_task ON control_center.task_activity (task_id, id);
CREATE INDEX ix_task_activity_actor ON control_center.task_activity (actor_id);

ALTER TABLE control_center.workflows ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.workflow_states ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.workflow_transitions ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.tasks ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.task_assignments ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.task_comments ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.task_files ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.task_activity ENABLE ROW LEVEL SECURITY;

-- The default workflow.
WITH workflow AS (
    INSERT INTO control_center.workflows (code, name, description, is_default)
    VALUES ('STANDARD', 'Standard', 'To do, in progress, blocked, then done or cancelled.', true)
    RETURNING id
), states AS (
    INSERT INTO control_center.workflow_states (workflow_id, code, name, category, position, is_initial)
    SELECT workflow.id, s.code, s.name, s.category, s.position, s.code = 'TODO'
    FROM workflow, (VALUES ('TODO', 'To do', 'OPEN', 1), ('IN_PROGRESS', 'In progress', 'ACTIVE', 2),
                           ('BLOCKED', 'Blocked', 'ACTIVE', 3), ('DONE', 'Done', 'DONE', 4),
                           ('CANCELLED', 'Cancelled', 'CANCELLED', 5)) AS s (code, name, category, position)
    RETURNING id, workflow_id, code
)
INSERT INTO control_center.workflow_transitions (workflow_id, from_state, to_state)
SELECT f.workflow_id, f.id, t.id
FROM states f JOIN states t ON (f.code, t.code) IN (
    ('TODO', 'IN_PROGRESS'), ('TODO', 'CANCELLED'),
    ('IN_PROGRESS', 'BLOCKED'), ('IN_PROGRESS', 'DONE'), ('IN_PROGRESS', 'TODO'), ('IN_PROGRESS', 'CANCELLED'),
    ('BLOCKED', 'IN_PROGRESS'), ('BLOCKED', 'CANCELLED'),
    ('DONE', 'IN_PROGRESS'), ('CANCELLED', 'TODO'));

-- Where the current user holds any of these, as reach() says, but nowhere is an answer rather than a refusal.
CREATE FUNCTION control_center.reach_quiet(p_permissions text[], OUT everywhere boolean, OUT department uuid, OUT team uuid)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public' SET jit TO off
    AS $$
BEGIN
    BEGIN
        SELECT r.everywhere, r.department, r.team INTO everywhere, department, team FROM control_center.reach(p_permissions) r;
    EXCEPTION WHEN insufficient_privilege THEN
        everywhere := false;
    END;
END;
$$;

CREATE FUNCTION control_center.employee_name(p_employee uuid) RETURNS text
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT COALESCE(e.full_name, u.full_name, e.work_email)
    FROM control_center.employees e LEFT JOIN users u ON u.id = e.user_id WHERE e.id = p_employee;
$$;

-- What the current user may do with a task: NONE, VIEW, WORK (they started it or have it) or MANAGE.
CREATE FUNCTION control_center.task_access(p_task uuid) RETURNS text
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public' SET jit TO off
    AS $$
DECLARE
    task control_center.tasks%ROWTYPE;
    me uuid := control_center.my_employee();
    reach record;
BEGIN
    IF NOT EXISTS (SELECT 1 FROM platform_admins WHERE user_id = current_app_user_id() AND deactivated_at IS NULL) THEN
        RETURN 'NONE';
    END IF;
    SELECT * INTO task FROM control_center.tasks WHERE id = p_task;
    IF NOT FOUND THEN
        RETURN 'NONE';
    END IF;
    reach := control_center.reach_quiet(ARRAY['CC_TASK_MANAGE']);
    IF control_center.within(reach.everywhere, reach.department, reach.team, task.department_id, task.team_id) THEN
        RETURN 'MANAGE';
    END IF;
    IF task.created_by = me OR EXISTS (SELECT 1 FROM control_center.task_assignments a
                                       WHERE a.task_id = p_task AND a.employee_id = me AND a.ended_at IS NULL) THEN
        RETURN 'WORK';
    END IF;
    reach := control_center.reach_quiet(ARRAY['CC_TASK_VIEW']);
    IF control_center.within(reach.everywhere, reach.department, reach.team, task.department_id, task.team_id) THEN
        RETURN 'VIEW';
    END IF;
    RETURN 'NONE';
END;
$$;

CREATE FUNCTION control_center.task_note(p_task uuid, p_kind text, p_before jsonb, p_after jsonb) RETURNS void
    LANGUAGE sql SECURITY DEFINER SET search_path TO 'public'
    AS $$
    INSERT INTO control_center.task_activity (task_id, actor_id, kind, before, after)
    VALUES (p_task, control_center.my_employee(), p_kind, p_before, p_after);
$$;

CREATE FUNCTION control_center.task_fields(p_task uuid) RETURNS jsonb
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT jsonb_build_object('title', t.title, 'description', t.description, 'priority', t.priority,
        'department', d.name, 'team', tm.name, 'dueOn', t.due_on)
    FROM control_center.tasks t
    LEFT JOIN control_center.departments d ON d.id = t.department_id
    LEFT JOIN control_center.teams tm ON tm.id = t.team_id
    WHERE t.id = p_task;
$$;

CREATE FUNCTION control_center.task_assignees(p_task uuid) RETURNS jsonb
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT COALESCE(jsonb_agg(control_center.employee_name(a.employee_id) ORDER BY control_center.employee_name(a.employee_id)), '[]')
    FROM control_center.task_assignments a WHERE a.task_id = p_task AND a.ended_at IS NULL;
$$;

-- For the functions below only: whether a place and the people named are ones a task can have.
CREATE FUNCTION control_center.task_place_problem(p_department uuid, p_team uuid) RETURNS text
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT CASE
        WHEN p_department IS NOT NULL AND NOT EXISTS (
            SELECT 1 FROM control_center.departments WHERE id = p_department AND active) THEN 'UNKNOWN_DEPARTMENT'
        WHEN p_team IS NOT NULL AND NOT EXISTS (
            SELECT 1 FROM control_center.teams WHERE id = p_team AND department_id = p_department AND active) THEN 'UNKNOWN_TEAM'
    END;
$$;

CREATE FUNCTION control_center.set_assignees(p_task uuid, p_people uuid[]) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.my_employee();
    wanted uuid[] := ARRAY(SELECT DISTINCT p FROM unnest(COALESCE(p_people, '{}')) p);
BEGIN
    IF cardinality(wanted) > 20 THEN
        RETURN 'TOO_MANY';
    END IF;
    IF EXISTS (SELECT 1 FROM unnest(wanted) p WHERE NOT EXISTS (
            SELECT 1 FROM control_center.employees e WHERE e.id = p AND e.status <> 'EXITED')) THEN
        -- Who is already on it may stay, even if they have left since.
        IF EXISTS (SELECT 1 FROM unnest(wanted) p WHERE NOT EXISTS (
                SELECT 1 FROM control_center.employees e WHERE e.id = p AND e.status <> 'EXITED')
            AND NOT EXISTS (SELECT 1 FROM control_center.task_assignments a
                            WHERE a.task_id = p_task AND a.employee_id = p AND a.ended_at IS NULL)) THEN
            RETURN 'UNKNOWN_ASSIGNEE';
        END IF;
    END IF;
    UPDATE control_center.task_assignments SET ended_at = now(), ended_by = me
    WHERE task_id = p_task AND ended_at IS NULL AND NOT employee_id = ANY (wanted);
    INSERT INTO control_center.task_assignments (task_id, employee_id, assigned_by)
    SELECT p_task, p, me FROM unnest(wanted) p
    WHERE NOT EXISTS (SELECT 1 FROM control_center.task_assignments a
                      WHERE a.task_id = p_task AND a.employee_id = p AND a.ended_at IS NULL);
    RETURN 'OK';
END;
$$;

CREATE FUNCTION control_center.task_create(p_title text, p_description text, p_workflow uuid, p_priority text, p_department uuid, p_team uuid, p_due date, p_assignees uuid[]) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    workflow control_center.workflows%ROWTYPE;
    initial uuid;
    task uuid;
    problem text;
BEGIN
    PERFORM require_platform_admin();
    PERFORM control_center.require('CC_TASK_CREATE');
    IF control_center.my_employee() IS NULL THEN
        RAISE EXCEPTION 'platform permission required' USING ERRCODE = 'insufficient_privilege';
    END IF;
    problem := control_center.task_place_problem(p_department, p_team);
    IF problem IS NOT NULL THEN
        RETURN problem;
    END IF;
    SELECT * INTO workflow FROM control_center.workflows
    WHERE active AND (id = p_workflow OR (p_workflow IS NULL AND is_default));
    IF NOT FOUND OR (workflow.department_id IS NOT NULL AND workflow.department_id IS DISTINCT FROM p_department) THEN
        RETURN 'UNKNOWN_WORKFLOW';
    END IF;
    SELECT id INTO STRICT initial FROM control_center.workflow_states WHERE workflow_id = workflow.id AND is_initial;
    INSERT INTO control_center.tasks (title, description, workflow_id, state_id, priority, department_id, team_id, due_on,
                                      created_by)
    VALUES (btrim(p_title), NULLIF(btrim(p_description), ''), workflow.id, initial, COALESCE(p_priority, 'MEDIUM'),
            p_department, p_team, p_due, control_center.my_employee())
    RETURNING id INTO task;
    problem := control_center.set_assignees(task, p_assignees);
    IF problem <> 'OK' THEN
        RAISE EXCEPTION USING MESSAGE = problem, ERRCODE = 'P0001';
    END IF;
    PERFORM control_center.task_note(task, 'CREATED', NULL,
        control_center.task_fields(task) || jsonb_build_object('assignees', control_center.task_assignees(task)));
    RETURN task::text;
EXCEPTION WHEN raise_exception THEN
    IF SQLERRM IN ('TOO_MANY', 'UNKNOWN_ASSIGNEE') THEN
        RETURN SQLERRM;
    END IF;
    RAISE;
END;
$$;

-- Fields only. Being refused for a stale version is how the second of two people changing one task is told.
CREATE FUNCTION control_center.task_change(p_id uuid, p_version bigint, p_title text, p_description text, p_priority text, p_department uuid, p_team uuid, p_due date) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    task control_center.tasks%ROWTYPE;
    access text := control_center.task_access(p_id);
    previous jsonb;
    problem text;
BEGIN
    IF access IN ('NONE', 'VIEW') THEN
        RETURN CASE access WHEN 'NONE' THEN 'NOT_FOUND' ELSE 'READ_ONLY' END;
    END IF;
    SELECT * INTO task FROM control_center.tasks WHERE id = p_id FOR UPDATE;
    IF task.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    problem := control_center.task_place_problem(p_department, p_team);
    IF problem IS NOT NULL THEN
        RETURN problem;
    END IF;
    IF EXISTS (SELECT 1 FROM control_center.workflows w WHERE w.id = task.workflow_id
               AND w.department_id IS NOT NULL AND w.department_id IS DISTINCT FROM p_department) THEN
        RETURN 'WORKFLOW_DEPARTMENT';
    END IF;
    previous := control_center.task_fields(p_id);
    UPDATE control_center.tasks SET title = btrim(p_title), description = NULLIF(btrim(p_description), ''),
        priority = p_priority, department_id = p_department, team_id = p_team, due_on = p_due,
        updated_at = now(), version = version + 1
    WHERE id = p_id;
    IF previous IS DISTINCT FROM control_center.task_fields(p_id) THEN
        PERFORM control_center.task_note(p_id, 'CHANGED',
            (SELECT jsonb_object_agg(k, previous -> k) FROM jsonb_object_keys(previous) k
             WHERE previous -> k IS DISTINCT FROM control_center.task_fields(p_id) -> k),
            (SELECT jsonb_object_agg(k, control_center.task_fields(p_id) -> k) FROM jsonb_object_keys(previous) k
             WHERE previous -> k IS DISTINCT FROM control_center.task_fields(p_id) -> k));
    END IF;
    RETURN p_id::text;
END;
$$;

CREATE FUNCTION control_center.task_move(p_id uuid, p_version bigint, p_state uuid, p_note text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    task control_center.tasks%ROWTYPE;
    access text := control_center.task_access(p_id);
    target control_center.workflow_states%ROWTYPE;
    was text;
BEGIN
    IF access IN ('NONE', 'VIEW') THEN
        RETURN CASE access WHEN 'NONE' THEN 'NOT_FOUND' ELSE 'READ_ONLY' END;
    END IF;
    SELECT * INTO task FROM control_center.tasks WHERE id = p_id FOR UPDATE;
    IF task.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    SELECT * INTO target FROM control_center.workflow_states WHERE id = p_state AND workflow_id = task.workflow_id;
    IF NOT FOUND OR NOT EXISTS (SELECT 1 FROM control_center.workflow_transitions
                                WHERE from_state = task.state_id AND to_state = p_state) THEN
        RETURN 'NOT_ALLOWED';
    END IF;
    SELECT name INTO was FROM control_center.workflow_states WHERE id = task.state_id;
    UPDATE control_center.tasks SET state_id = p_state, updated_at = now(), version = version + 1,
        closed_at = CASE WHEN target.category IN ('DONE', 'CANCELLED') THEN now() END
    WHERE id = p_id;
    PERFORM control_center.task_note(p_id, 'MOVED', jsonb_build_object('state', was),
        jsonb_build_object('state', target.name) || CASE WHEN NULLIF(btrim(p_note), '') IS NULL THEN '{}'::jsonb
                                                       ELSE jsonb_build_object('note', btrim(p_note)) END);
    RETURN p_id::text;
END;
$$;

-- Who has a task is changed by whoever started it, or by someone who manages it.
CREATE FUNCTION control_center.task_assign(p_id uuid, p_version bigint, p_assignees uuid[]) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    task control_center.tasks%ROWTYPE;
    access text := control_center.task_access(p_id);
    previous jsonb;
    outcome text;
BEGIN
    IF access = 'NONE' THEN
        RETURN 'NOT_FOUND';
    END IF;
    SELECT * INTO task FROM control_center.tasks WHERE id = p_id FOR UPDATE;
    IF access <> 'MANAGE' AND task.created_by IS DISTINCT FROM control_center.my_employee() THEN
        RETURN 'NOT_YOURS';
    END IF;
    IF task.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    previous := control_center.task_assignees(p_id);
    outcome := control_center.set_assignees(p_id, p_assignees);
    IF outcome <> 'OK' THEN
        RETURN outcome;
    END IF;
    IF previous IS DISTINCT FROM control_center.task_assignees(p_id) THEN
        UPDATE control_center.tasks SET updated_at = now(), version = version + 1 WHERE id = p_id;
        PERFORM control_center.task_note(p_id, 'ASSIGNED', jsonb_build_object('assignees', previous),
                                         jsonb_build_object('assignees', control_center.task_assignees(p_id)));
    END IF;
    RETURN p_id::text;
END;
$$;

CREATE FUNCTION control_center.task_comment(p_id uuid, p_body text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    access text := control_center.task_access(p_id);
    comment uuid;
BEGIN
    IF access IN ('NONE', 'VIEW') THEN
        RETURN CASE access WHEN 'NONE' THEN 'NOT_FOUND' ELSE 'READ_ONLY' END;
    END IF;
    INSERT INTO control_center.task_comments (task_id, author_id, body)
    VALUES (p_id, control_center.my_employee(), btrim(p_body)) RETURNING id INTO comment;
    PERFORM control_center.task_note(p_id, 'COMMENTED', NULL, jsonb_build_object('comment', comment));
    RETURN comment::text;
END;
$$;

CREATE FUNCTION control_center.task_file_add(p_id uuid, p_file uuid, p_name text, p_type text, p_size bigint, p_sha256 text, p_key text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    access text := control_center.task_access(p_id);
BEGIN
    IF access IN ('NONE', 'VIEW') THEN
        RETURN CASE access WHEN 'NONE' THEN 'NOT_FOUND' ELSE 'READ_ONLY' END;
    END IF;
    INSERT INTO control_center.task_files (id, task_id, file_name, content_type, size_bytes, sha256, storage_key, uploaded_by)
    VALUES (p_file, p_id, p_name, p_type, p_size, p_sha256, p_key, control_center.my_employee());
    PERFORM control_center.task_note(p_id, 'FILE_ADDED', NULL, jsonb_build_object('file', p_name));
    RETURN p_file::text;
END;
$$;

-- Whoever added it, or someone who manages the task. The file is hidden and kept.
CREATE FUNCTION control_center.task_file_remove(p_file uuid) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    file control_center.task_files%ROWTYPE;
    access text;
BEGIN
    SELECT * INTO file FROM control_center.task_files WHERE id = p_file AND removed_at IS NULL FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    access := control_center.task_access(file.task_id);
    IF access = 'NONE' THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF access <> 'MANAGE' AND file.uploaded_by IS DISTINCT FROM control_center.my_employee() THEN
        RETURN 'NOT_YOURS';
    END IF;
    UPDATE control_center.task_files SET removed_at = now(), removed_by = control_center.my_employee() WHERE id = p_file;
    PERFORM control_center.task_note(file.task_id, 'FILE_REMOVED', jsonb_build_object('file', file.file_name), NULL);
    RETURN file.task_id::text;
END;
$$;

-- Tasks the current user may see. MINE: given to them. CREATED: started by them. Anything else: all they may see.
CREATE FUNCTION control_center.task_page(p_view text, p_search text, p_category text, p_department uuid, p_assignee uuid, p_limit integer, p_offset integer) RETURNS TABLE(id uuid, number text, title text, priority text, state_name text, state_category text, workflow_name text, department_name text, team_name text, due_on date, assignees text[], created_by_name text, updated_at timestamp with time zone, total bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public' SET jit TO off
    AS $$
#variable_conflict use_column
DECLARE
    me uuid := control_center.my_employee();
    view_reach record := control_center.reach_quiet(ARRAY['CC_TASK_VIEW', 'CC_TASK_MANAGE']);
    pattern text := '%' || replace(replace(replace(COALESCE(p_search, ''), '\', '\\'), '%', '\%'), '_', '\_') || '%';
BEGIN
    PERFORM require_platform_admin();
    RETURN QUERY
    SELECT t.id, t.number, t.title, t.priority, s.name, s.category, w.name, d.name, tm.name, t.due_on,
           ARRAY(SELECT control_center.employee_name(a.employee_id) FROM control_center.task_assignments a
                 WHERE a.task_id = t.id AND a.ended_at IS NULL ORDER BY 1),
           control_center.employee_name(t.created_by), t.updated_at, count(*) OVER ()
    FROM control_center.tasks t
    JOIN control_center.workflow_states s ON s.id = t.state_id
    JOIN control_center.workflows w ON w.id = t.workflow_id
    LEFT JOIN control_center.departments d ON d.id = t.department_id
    LEFT JOIN control_center.teams tm ON tm.id = t.team_id
    WHERE (t.created_by = me
           OR EXISTS (SELECT 1 FROM control_center.task_assignments a
                      WHERE a.task_id = t.id AND a.employee_id = me AND a.ended_at IS NULL)
           OR control_center.within(view_reach.everywhere, view_reach.department, view_reach.team, t.department_id, t.team_id))
      AND (p_view IS DISTINCT FROM 'MINE' OR EXISTS (SELECT 1 FROM control_center.task_assignments a
                                                     WHERE a.task_id = t.id AND a.employee_id = me AND a.ended_at IS NULL))
      AND (p_view IS DISTINCT FROM 'CREATED' OR t.created_by = me)
      AND (p_search IS NULL OR t.title ILIKE pattern OR t.number ILIKE pattern)
      AND (p_category IS NULL OR (p_category = 'UNFINISHED' AND s.category IN ('OPEN', 'ACTIVE')) OR s.category = p_category)
      AND (p_department IS NULL OR t.department_id = p_department)
      AND (p_assignee IS NULL OR EXISTS (SELECT 1 FROM control_center.task_assignments a
                                         WHERE a.task_id = t.id AND a.employee_id = p_assignee AND a.ended_at IS NULL))
    ORDER BY s.category IN ('DONE', 'CANCELLED'), t.due_on NULLS LAST,
             CASE t.priority WHEN 'URGENT' THEN 0 WHEN 'HIGH' THEN 1 WHEN 'MEDIUM' THEN 2 ELSE 3 END,
             t.updated_at DESC, t.id
    LIMIT p_limit OFFSET p_offset;
END;
$$;

CREATE FUNCTION control_center.task_get(p_id uuid) RETURNS TABLE(id uuid, number text, title text, description text, priority text, workflow_id uuid, workflow_name text, state_id uuid, state_name text, state_category text, department_id uuid, department_name text, team_id uuid, team_name text, due_on date, created_by uuid, created_by_name text, created_at timestamp with time zone, updated_at timestamp with time zone, closed_at timestamp with time zone, version bigint, access text, may_assign boolean, assignees jsonb, next_states jsonb)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
DECLARE
    access text := control_center.task_access(p_id);
BEGIN
    IF access = 'NONE' THEN
        RETURN;
    END IF;
    RETURN QUERY
    SELECT t.id, t.number, t.title, t.description, t.priority, t.workflow_id, w.name, t.state_id, s.name, s.category,
           t.department_id, d.name, t.team_id, tm.name, t.due_on, t.created_by, control_center.employee_name(t.created_by),
           t.created_at, t.updated_at, t.closed_at, t.version, access,
           access = 'MANAGE' OR t.created_by = control_center.my_employee(),
           (SELECT COALESCE(jsonb_agg(jsonb_build_object('id', a.employee_id,
                    'name', control_center.employee_name(a.employee_id), 'since', a.assigned_at)
                    ORDER BY control_center.employee_name(a.employee_id)), '[]')
            FROM control_center.task_assignments a WHERE a.task_id = t.id AND a.ended_at IS NULL),
           (SELECT COALESCE(jsonb_agg(jsonb_build_object('id', n.id, 'name', n.name, 'category', n.category)
                    ORDER BY n.position), '[]')
            FROM control_center.workflow_transitions x JOIN control_center.workflow_states n ON n.id = x.to_state
            WHERE x.from_state = t.state_id)
    FROM control_center.tasks t
    JOIN control_center.workflow_states s ON s.id = t.state_id
    JOIN control_center.workflows w ON w.id = t.workflow_id
    LEFT JOIN control_center.departments d ON d.id = t.department_id
    LEFT JOIN control_center.teams tm ON tm.id = t.team_id
    WHERE t.id = p_id;
END;
$$;

CREATE FUNCTION control_center.task_comments_of(p_id uuid) RETURNS TABLE(id uuid, author text, body text, created_at timestamp with time zone)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    IF control_center.task_access(p_id) = 'NONE' THEN
        RETURN;
    END IF;
    RETURN QUERY SELECT c.id, control_center.employee_name(c.author_id), c.body, c.created_at
    FROM control_center.task_comments c WHERE c.task_id = p_id ORDER BY c.created_at, c.id;
END;
$$;

CREATE FUNCTION control_center.task_files_of(p_id uuid) RETURNS TABLE(id uuid, file_name text, content_type text, size_bytes bigint, uploaded_by text, uploaded_at timestamp with time zone, removable boolean)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
DECLARE
    access text := control_center.task_access(p_id);
BEGIN
    IF access = 'NONE' THEN
        RETURN;
    END IF;
    RETURN QUERY SELECT f.id, f.file_name, f.content_type, f.size_bytes, control_center.employee_name(f.uploaded_by),
           f.uploaded_at, access = 'MANAGE' OR f.uploaded_by = control_center.my_employee()
    FROM control_center.task_files f WHERE f.task_id = p_id AND f.removed_at IS NULL ORDER BY f.uploaded_at DESC, f.id;
END;
$$;

-- Where a file is kept, for someone who may read its task. Nothing otherwise.
CREATE FUNCTION control_center.task_file_get(p_file uuid) RETURNS TABLE(file_name text, content_type text, size_bytes bigint, storage_key text)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    RETURN QUERY SELECT f.file_name, f.content_type, f.size_bytes, f.storage_key
    FROM control_center.task_files f
    WHERE f.id = p_file AND f.removed_at IS NULL AND control_center.task_access(f.task_id) <> 'NONE';
END;
$$;

CREATE FUNCTION control_center.task_activity_of(p_id uuid) RETURNS TABLE(id bigint, kind text, actor text, before jsonb, after jsonb, occurred_at timestamp with time zone)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    IF control_center.task_access(p_id) = 'NONE' THEN
        RETURN;
    END IF;
    RETURN QUERY SELECT a.id, a.kind, control_center.employee_name(a.actor_id), a.before, a.after, a.occurred_at
    FROM control_center.task_activity a WHERE a.task_id = p_id ORDER BY a.id;
END;
$$;

-- People a task can be given to: everyone who works here and has not left. Names only.
CREATE FUNCTION control_center.task_people(p_search text) RETURNS TABLE(id uuid, full_name text, department_name text)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
DECLARE
    pattern text := '%' || replace(replace(replace(COALESCE(p_search, ''), '\', '\\'), '%', '\%'), '_', '\_') || '%';
BEGIN
    PERFORM require_platform_admin();
    RETURN QUERY SELECT e.id, control_center.employee_name(e.id), d.name
    FROM control_center.employees e LEFT JOIN control_center.departments d ON d.id = e.department_id
    WHERE e.status <> 'EXITED' AND (p_search IS NULL OR control_center.employee_name(e.id) ILIKE pattern)
    ORDER BY 2, e.id LIMIT 50;
END;
$$;

-- Where a task can be placed: active departments and their active teams. Names only.
CREATE FUNCTION control_center.task_places() RETURNS TABLE(department_id uuid, department_name text, team_id uuid, team_name text)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM require_platform_admin();
    RETURN QUERY SELECT d.id, d.name, t.id, t.name
    FROM control_center.departments d
    LEFT JOIN control_center.teams t ON t.department_id = d.id AND t.active
    WHERE d.active ORDER BY d.name, t.name NULLS FIRST;
END;
$$;

-- Every workflow, its states in order and where each may go. Every operator reads them, to start and move tasks.
CREATE FUNCTION control_center.workflow_list() RETURNS TABLE(id uuid, code text, name text, description text, department_id uuid, department_name text, is_default boolean, active boolean, version bigint, tasks bigint, states jsonb)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM require_platform_admin();
    RETURN QUERY
    SELECT w.id, w.code, w.name, w.description, w.department_id, d.name, w.is_default, w.active, w.version,
           (SELECT count(*) FROM control_center.tasks t WHERE t.workflow_id = w.id),
           (SELECT COALESCE(jsonb_agg(jsonb_build_object('id', s.id, 'code', s.code, 'name', s.name,
                    'category', s.category, 'initial', s.is_initial,
                    'tasks', (SELECT count(*) FROM control_center.tasks t WHERE t.state_id = s.id),
                    'next', ARRAY(SELECT n.code FROM control_center.workflow_transitions x
                                  JOIN control_center.workflow_states n ON n.id = x.to_state
                                  WHERE x.from_state = s.id ORDER BY n.position)) ORDER BY s.position), '[]')
            FROM control_center.workflow_states s WHERE s.workflow_id = w.id)
    FROM control_center.workflows w LEFT JOIN control_center.departments d ON d.id = w.department_id
    ORDER BY NOT w.is_default, w.name;
END;
$$;

CREATE FUNCTION control_center.workflow_state(p_id uuid) RETURNS jsonb
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT jsonb_build_object('code', w.code, 'name', w.name, 'description', w.description, 'department_id', w.department_id,
        'active', w.active,
        'states', (SELECT jsonb_agg(jsonb_build_object('code', s.code, 'name', s.name, 'category', s.category,
                       'initial', s.is_initial, 'next', ARRAY(SELECT n.code FROM control_center.workflow_transitions x
                           JOIN control_center.workflow_states n ON n.id = x.to_state WHERE x.from_state = s.id
                           ORDER BY n.code))
                   ORDER BY s.position) FROM control_center.workflow_states s WHERE s.workflow_id = w.id))
    FROM control_center.workflows w WHERE w.id = p_id;
$$;

-- Saves a workflow whole. p_states is an ordered array of {code, name, category, initial, next: [codes]}. A state that
-- tasks are in cannot be removed, nor have its category changed under them.
CREATE FUNCTION control_center.workflow_save(p_id uuid, p_version bigint, p_code text, p_name text, p_description text, p_department uuid, p_active boolean, p_states jsonb, p_reason text, p_ip text, p_correlation text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    workflow control_center.workflows%ROWTYPE;
    previous jsonb;
    codes text[];
    position integer := 0;
    state jsonb;
    target text;
BEGIN
    PERFORM control_center.require('CC_WORKFLOW_MANAGE');
    IF jsonb_typeof(p_states) <> 'array' OR jsonb_array_length(p_states) NOT BETWEEN 2 AND 20 THEN
        RETURN 'STATES';
    END IF;
    codes := ARRAY(SELECT s ->> 'code' FROM jsonb_array_elements(p_states) s);
    IF EXISTS (SELECT 1 FROM unnest(codes) c WHERE c IS NULL OR c !~ '^[A-Z][A-Z0-9_]{0,49}$')
       OR cardinality(codes) <> (SELECT count(DISTINCT c) FROM unnest(codes) c)
       OR EXISTS (SELECT 1 FROM jsonb_array_elements(p_states) s
                  WHERE COALESCE(btrim(s ->> 'name'), '') = ''
                     OR (s ->> 'category') IS NULL OR (s ->> 'category') NOT IN ('OPEN', 'ACTIVE', 'DONE', 'CANCELLED'))
       OR (SELECT count(*) FROM jsonb_array_elements(p_states) s WHERE (s ->> 'initial')::boolean) <> 1
       OR EXISTS (SELECT 1 FROM jsonb_array_elements(p_states) s
                  WHERE (s ->> 'initial')::boolean AND s ->> 'category' NOT IN ('OPEN', 'ACTIVE'))
       OR NOT EXISTS (SELECT 1 FROM jsonb_array_elements(p_states) s WHERE s ->> 'category' IN ('DONE', 'CANCELLED')) THEN
        RETURN 'STATES';
    END IF;
    IF EXISTS (SELECT 1 FROM jsonb_array_elements(p_states) s, jsonb_array_elements_text(COALESCE(s -> 'next', '[]')) n
               WHERE NOT n = ANY (codes) OR n = s ->> 'code') THEN
        RETURN 'TRANSITIONS';
    END IF;
    IF p_department IS NOT NULL AND NOT EXISTS (SELECT 1 FROM control_center.departments WHERE id = p_department AND active) THEN
        RETURN 'UNKNOWN_DEPARTMENT';
    END IF;

    IF p_id IS NULL THEN
        IF EXISTS (SELECT 1 FROM control_center.workflows WHERE code = p_code OR lower(name) = lower(p_name)) THEN
            RETURN 'DUPLICATE';
        END IF;
        INSERT INTO control_center.workflows (code, name, description, department_id, active)
        VALUES (p_code, btrim(p_name), NULLIF(btrim(p_description), ''), p_department, true) RETURNING * INTO workflow;
    ELSE
        SELECT * INTO workflow FROM control_center.workflows WHERE id = p_id FOR UPDATE;
        IF NOT FOUND THEN
            RETURN 'NOT_FOUND';
        END IF;
        IF workflow.version <> p_version THEN
            RETURN 'STALE';
        END IF;
        IF workflow.is_default AND (NOT p_active OR p_department IS NOT NULL) THEN
            RETURN 'DEFAULT';
        END IF;
        IF EXISTS (SELECT 1 FROM control_center.workflows WHERE id <> p_id AND lower(name) = lower(p_name)) THEN
            RETURN 'DUPLICATE';
        END IF;
        -- Tasks of another department would be left in a workflow not offered for them.
        IF p_department IS NOT NULL AND EXISTS (SELECT 1 FROM control_center.tasks
                                                WHERE workflow_id = p_id AND department_id IS DISTINCT FROM p_department) THEN
            RETURN 'IN_USE';
        END IF;
        IF EXISTS (SELECT 1 FROM control_center.workflow_states s
                   JOIN control_center.tasks t ON t.state_id = s.id
                   WHERE s.workflow_id = p_id
                     AND NOT EXISTS (SELECT 1 FROM jsonb_array_elements(p_states) n
                                     WHERE n ->> 'code' = s.code AND n ->> 'category' = s.category)) THEN
            RETURN 'IN_USE';
        END IF;
        previous := control_center.workflow_state(p_id);
        UPDATE control_center.workflows SET name = btrim(p_name), description = NULLIF(btrim(p_description), ''),
            department_id = p_department, active = p_active, updated_at = now(), version = version + 1
        WHERE id = p_id;
        DELETE FROM control_center.workflow_transitions WHERE workflow_id = p_id;
        -- Clears the initial mark first, so that it can move from one state to another.
        UPDATE control_center.workflow_states SET is_initial = false WHERE workflow_id = p_id;
        DELETE FROM control_center.workflow_states s WHERE s.workflow_id = p_id AND NOT s.code = ANY (codes);
    END IF;

    FOR state IN SELECT * FROM jsonb_array_elements(p_states) LOOP
        position := position + 1;
        INSERT INTO control_center.workflow_states (workflow_id, code, name, category, position, is_initial)
        VALUES (workflow.id, state ->> 'code', btrim(state ->> 'name'), state ->> 'category', position,
                COALESCE((state ->> 'initial')::boolean, false))
        ON CONFLICT (workflow_id, code) DO UPDATE SET name = EXCLUDED.name, category = EXCLUDED.category,
            position = EXCLUDED.position, is_initial = EXCLUDED.is_initial;
    END LOOP;
    FOR state IN SELECT * FROM jsonb_array_elements(p_states) LOOP
        FOR target IN SELECT * FROM jsonb_array_elements_text(COALESCE(state -> 'next', '[]')) LOOP
            INSERT INTO control_center.workflow_transitions (workflow_id, from_state, to_state)
            SELECT workflow.id, f.id, t.id FROM control_center.workflow_states f, control_center.workflow_states t
            WHERE f.workflow_id = workflow.id AND f.code = state ->> 'code'
              AND t.workflow_id = workflow.id AND t.code = target
            ON CONFLICT DO NOTHING;
        END LOOP;
    END LOOP;
    PERFORM control_center.record_event(CASE WHEN p_id IS NULL THEN 'WORKFLOW_CREATED' ELSE 'WORKFLOW_CHANGED' END,
        'Workflow', workflow.id::text, previous, control_center.workflow_state(workflow.id), p_reason, p_ip, p_correlation);
    RETURN workflow.id::text;
END;
$$;

REVOKE ALL ON ALL FUNCTIONS IN SCHEMA control_center FROM PUBLIC;
GRANT EXECUTE ON FUNCTION
    control_center.task_page(text, text, text, uuid, uuid, integer, integer), control_center.task_get(uuid),
    control_center.task_create(text, text, uuid, text, uuid, uuid, date, uuid[]),
    control_center.task_change(uuid, bigint, text, text, text, uuid, uuid, date),
    control_center.task_move(uuid, bigint, uuid, text), control_center.task_assign(uuid, bigint, uuid[]),
    control_center.task_comment(uuid, text), control_center.task_comments_of(uuid),
    control_center.task_file_add(uuid, uuid, text, text, bigint, text, text), control_center.task_file_remove(uuid),
    control_center.task_files_of(uuid), control_center.task_file_get(uuid), control_center.task_activity_of(uuid),
    control_center.task_people(text), control_center.task_places(), control_center.workflow_list(),
    control_center.workflow_save(uuid, bigint, text, text, text, uuid, boolean, jsonb, text, text, text)
    TO ${approle};
