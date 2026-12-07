-- Slice 4d-1: rules on a workflow's moves, and a board of tasks.
--
--   * a move may need a permission (within the task's department or team), a note, or an approval;
--   * a move needing approval waits as an approval request, and is made only when the request is approved, and only if
--     the task is still where it was and the move is still allowed; while it waits the task makes no other move;
--   * a state may name a permission whose holders, reaching the task's department or team, are told when a task
--     arrives in it;
--   * task_board lists one workflow's tasks by state.

-- Rules -----------------------------------------------------------------------------------------------------------------

ALTER TABLE control_center.workflow_transitions
    ADD COLUMN needs_permission text REFERENCES control_center.permissions (code),
    ADD COLUMN needs_note boolean DEFAULT false NOT NULL,
    ADD COLUMN approval_rule_id uuid REFERENCES control_center.approval_rules (id);
CREATE INDEX ix_workflow_transitions_permission ON control_center.workflow_transitions (needs_permission);
CREATE INDEX ix_workflow_transitions_rule ON control_center.workflow_transitions (approval_rule_id);

ALTER TABLE control_center.workflow_states
    ADD COLUMN notify_permission text REFERENCES control_center.permissions (code);
CREATE INDEX ix_workflow_states_notify ON control_center.workflow_states (notify_permission);

ALTER TABLE control_center.task_activity DROP CONSTRAINT ck_task_activity_kind;
ALTER TABLE control_center.task_activity ADD CONSTRAINT ck_task_activity_kind CHECK (kind IN ('CREATED', 'CHANGED',
    'MOVED', 'ASSIGNED', 'COMMENTED', 'FILE_ADDED', 'FILE_REMOVED', 'MOVE_REQUESTED', 'MOVE_REFUSED', 'MOVE_WITHDRAWN',
    'MOVE_LAPSED'));

-- A move asked for and waiting for, or decided by, its approval. The states are kept by id and name, not by key, so that
-- a state removed later leaves the record of what was asked.
CREATE TABLE control_center.task_move_requests (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    task_id uuid NOT NULL REFERENCES control_center.tasks (id),
    from_state uuid NOT NULL,
    to_state uuid NOT NULL,
    to_name text NOT NULL,
    request_id uuid NOT NULL UNIQUE REFERENCES control_center.approval_requests (id),
    note text,
    requested_by uuid NOT NULL REFERENCES control_center.employees (id),
    requested_at timestamp with time zone DEFAULT now() NOT NULL,
    outcome text,
    resolved_at timestamp with time zone,
    CONSTRAINT ck_cc_task_move_requests_outcome CHECK (outcome IN ('MOVED', 'REFUSED', 'WITHDRAWN', 'LAPSED')),
    CONSTRAINT ck_cc_task_move_requests_resolved CHECK ((outcome IS NULL) = (resolved_at IS NULL))
);
CREATE INDEX ix_cc_task_move_requests_task ON control_center.task_move_requests (task_id);
CREATE INDEX ix_cc_task_move_requests_by ON control_center.task_move_requests (requested_by);
-- One move at a time waits for a task.
CREATE UNIQUE INDEX uq_cc_task_move_requests_waiting ON control_center.task_move_requests (task_id) WHERE resolved_at IS NULL;
ALTER TABLE control_center.task_move_requests ENABLE ROW LEVEL SECURITY;

INSERT INTO control_center.notification_types (code, name, description, position)
SELECT x.code, x.name, x.description, (SELECT max(position) FROM control_center.notification_types) + x.n
FROM (VALUES
    ('TASK_ARRIVED', 'A task arrives where I look after it',
     'A task in your department or team arrives in a state your roles are told about.', 1),
    ('TASK_MOVE_LAPSED', 'A move I asked for could not be made',
     'A task''s move was approved, but the task had moved on or the move was no longer allowed.', 2)
) AS x (code, name, description, n);

-- Who holds a permission reaching a task's department or team, through a role other than Super Admin's.
CREATE FUNCTION control_center.holders_for_task(p_permission text, p_task uuid) RETURNS uuid[]
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT array_agg(DISTINCT e.id)
    FROM control_center.tasks t
    JOIN control_center.role_permissions rp ON rp.permission_code = p_permission
    JOIN control_center.roles r ON r.id = rp.role_id AND r.active AND NOT r.is_super
    JOIN control_center.employee_roles er ON er.role_id = r.id AND er.ended_at IS NULL
    JOIN control_center.employees e ON e.id = er.employee_id
    JOIN platform_admins a ON a.user_id = e.user_id AND a.deactivated_at IS NULL
    JOIN control_center.permissions p ON p.code = p_permission
    WHERE t.id = p_task
      AND (er.scope = 'ORGANISATION'
           OR (p.scopable AND er.scope = 'DEPARTMENT' AND e.department_id = t.department_id)
           OR (p.scopable AND er.scope = 'TEAM' AND e.team_id = t.team_id));
$$;

-- Access ----------------------------------------------------------------------------------------------------------------

-- Whoever decides, or decided, a move's approval reads the task it moves.
CREATE OR REPLACE FUNCTION control_center.task_access(p_task uuid) RETURNS text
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
    IF control_center.within(reach.everywhere, reach.department, reach.team, task.department_id, task.team_id)
       OR EXISTS (SELECT 1 FROM control_center.escalations x WHERE x.task_id = p_task AND x.escalated_to = me)
       OR EXISTS (SELECT 1 FROM control_center.task_move_requests m
                  WHERE m.task_id = p_task
                    AND ((m.resolved_at IS NULL AND control_center.approval_access(m.request_id) = 'DECIDE')
                         OR EXISTS (SELECT 1 FROM control_center.approval_actions a
                                    WHERE a.request_id = m.request_id AND a.actor_id = me))) THEN
        RETURN 'VIEW';
    END IF;
    RETURN 'NONE';
END;
$$;

-- Moving ----------------------------------------------------------------------------------------------------------------

-- Puts a task in a state and tells those who look after it there. The caller has checked the move.
CREATE FUNCTION control_center.task_apply_move(p_task uuid, p_state uuid, p_note text, p_approval text) RETURNS void
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    task control_center.tasks%ROWTYPE;
    target control_center.workflow_states%ROWTYPE;
    was text;
BEGIN
    SELECT * INTO task FROM control_center.tasks WHERE id = p_task;
    SELECT * INTO target FROM control_center.workflow_states WHERE id = p_state;
    SELECT name INTO was FROM control_center.workflow_states WHERE id = task.state_id;
    UPDATE control_center.tasks SET state_id = p_state, updated_at = now(), version = version + 1,
        closed_at = CASE WHEN target.category IN ('DONE', 'CANCELLED') THEN now() END
    WHERE id = p_task;
    PERFORM control_center.task_note(p_task, 'MOVED', jsonb_build_object('state', was),
        jsonb_strip_nulls(jsonb_build_object('state', target.name, 'note', NULLIF(btrim(p_note), ''),
                                             'approval', p_approval)));
    IF target.notify_permission IS NOT NULL THEN
        PERFORM control_center.notify(control_center.holders_for_task(target.notify_permission, p_task),
            control_center.my_employee(), 'TASK_ARRIVED', task.number || ' is now ' || target.name, task.title,
            '/platform/tasks/' || task.id);
    END IF;
END;
$$;

-- Moves a task, or asks for the move's approval. Answers the task's id, or why not: MOVE_PENDING while another move
-- waits, MOVE_PERMISSION, MOVE_NOTE, MOVE_RULE_OFF when the move's approval rule no longer applies to the task.
CREATE OR REPLACE FUNCTION control_center.task_move(p_id uuid, p_version bigint, p_state uuid, p_note text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    task control_center.tasks%ROWTYPE;
    access text := control_center.task_access(p_id);
    target control_center.workflow_states%ROWTYPE;
    move control_center.workflow_transitions%ROWTYPE;
    rule control_center.approval_rules%ROWTYPE;
    reach record;
    me uuid := control_center.my_employee();
    was text;
    request control_center.approval_requests%ROWTYPE;
BEGIN
    IF access IN ('NONE', 'VIEW') THEN
        RETURN CASE access WHEN 'NONE' THEN 'NOT_FOUND' ELSE 'READ_ONLY' END;
    END IF;
    SELECT * INTO task FROM control_center.tasks WHERE id = p_id FOR UPDATE;
    IF task.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    IF EXISTS (SELECT 1 FROM control_center.task_move_requests WHERE task_id = p_id AND resolved_at IS NULL) THEN
        RETURN 'MOVE_PENDING';
    END IF;
    SELECT * INTO target FROM control_center.workflow_states WHERE id = p_state AND workflow_id = task.workflow_id;
    SELECT * INTO move FROM control_center.workflow_transitions WHERE from_state = task.state_id AND to_state = p_state;
    IF target.id IS NULL OR move.from_state IS NULL THEN
        RETURN 'NOT_ALLOWED';
    END IF;
    IF move.needs_permission IS NOT NULL THEN
        reach := control_center.reach_quiet(ARRAY[move.needs_permission]);
        IF NOT control_center.within(reach.everywhere, reach.department, reach.team, task.department_id, task.team_id) THEN
            RETURN 'MOVE_PERMISSION';
        END IF;
    END IF;
    IF move.needs_note AND length(btrim(COALESCE(p_note, ''))) = 0 THEN
        RETURN 'MOVE_NOTE';
    END IF;
    IF move.approval_rule_id IS NULL THEN
        PERFORM control_center.task_apply_move(p_id, p_state, p_note, NULL);
        RETURN p_id::text;
    END IF;

    SELECT * INTO rule FROM control_center.approval_rules WHERE id = move.approval_rule_id;
    IF NOT rule.active OR (rule.department_id IS NOT NULL AND rule.department_id IS DISTINCT FROM task.department_id) THEN
        RETURN 'MOVE_RULE_OFF';
    END IF;
    IF me IS NULL THEN
        RAISE EXCEPTION 'platform permission required' USING ERRCODE = 'insufficient_privilege';
    END IF;
    SELECT name INTO was FROM control_center.workflow_states WHERE id = task.state_id;
    INSERT INTO control_center.approval_requests (rule_id, approver_permission, approvals_needed, self_approval, title,
                                                  details, department_id, team_id, requested_by)
    VALUES (rule.id, rule.approver_permission, rule.approvals_needed, rule.self_approval,
            left('Move ' || task.number || ' to ' || target.name || ': ' || task.title, 200),
            left('From ' || was || ' to ' || target.name || '.'
                 || COALESCE(' ' || NULLIF(btrim(p_note), ''), ''), 5000),
            task.department_id, task.team_id, me)
    RETURNING * INTO request;
    INSERT INTO control_center.task_move_requests (task_id, from_state, to_state, to_name, request_id, note, requested_by)
    VALUES (p_id, task.state_id, p_state, target.name, request.id, NULLIF(btrim(p_note), ''), me);
    UPDATE control_center.tasks SET updated_at = now(), version = version + 1 WHERE id = p_id;
    PERFORM control_center.task_note(p_id, 'MOVE_REQUESTED', jsonb_build_object('state', was),
        jsonb_strip_nulls(jsonb_build_object('state', target.name, 'approval', request.number,
                                             'note', NULLIF(btrim(p_note), ''))));
    RETURN p_id::text;
END;
$$;

-- When a move's approval is decided: approved, the task moves if it is still where it was and the move still allowed;
-- otherwise the move lapses and whoever asked is told. Refused or withdrawn, the task stays.
CREATE FUNCTION control_center.on_task_move_decided() RETURNS trigger
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    waiting control_center.task_move_requests%ROWTYPE;
    task control_center.tasks%ROWTYPE;
    result text;
BEGIN
    SELECT * INTO waiting FROM control_center.task_move_requests
    WHERE request_id = NEW.id AND resolved_at IS NULL FOR UPDATE;
    IF NOT FOUND THEN
        RETURN NULL;
    END IF;
    SELECT * INTO task FROM control_center.tasks WHERE id = waiting.task_id FOR UPDATE;
    IF NEW.status = 'APPROVED' THEN
        result := CASE WHEN task.state_id = waiting.from_state
                             AND EXISTS (SELECT 1 FROM control_center.workflow_transitions x
                                         JOIN control_center.workflow_states s ON s.id = x.to_state
                                                                              AND s.workflow_id = task.workflow_id
                                         WHERE x.from_state = waiting.from_state AND x.to_state = waiting.to_state)
                        THEN 'MOVED' ELSE 'LAPSED' END;
    ELSE
        result := CASE NEW.status WHEN 'REJECTED' THEN 'REFUSED' ELSE 'WITHDRAWN' END;
    END IF;
    UPDATE control_center.task_move_requests SET outcome = result, resolved_at = now()
    WHERE id = waiting.id;
    IF result = 'MOVED' THEN
        PERFORM control_center.task_apply_move(task.id, waiting.to_state, waiting.note, NEW.number);
    ELSE
        UPDATE control_center.tasks SET updated_at = now(), version = version + 1 WHERE id = task.id;
        PERFORM control_center.task_note(task.id, 'MOVE_' || result, '{}'::jsonb,
            jsonb_build_object('state', waiting.to_name, 'approval', NEW.number));
        IF result = 'LAPSED' THEN
            PERFORM control_center.notify(ARRAY[waiting.requested_by], NULL, 'TASK_MOVE_LAPSED',
                task.number || ' was not moved to ' || waiting.to_name,
                NEW.number || ' was approved, but the task had moved on or the move is no longer allowed.',
                '/platform/tasks/' || task.id);
        END IF;
    END IF;
    RETURN NULL;
END;
$$;
CREATE TRIGGER trg_approval_requests_task_move AFTER UPDATE OF status ON control_center.approval_requests
    FOR EACH ROW WHEN (OLD.status = 'PENDING' AND NEW.status <> 'PENDING')
    EXECUTE FUNCTION control_center.on_task_move_decided();

-- Reading ---------------------------------------------------------------------------------------------------------------

DROP FUNCTION control_center.task_get(uuid);
CREATE FUNCTION control_center.task_get(p_id uuid) RETURNS TABLE(id uuid, number text, title text, description text, priority text, workflow_id uuid, workflow_name text, state_id uuid, state_name text, state_category text, department_id uuid, department_name text, team_id uuid, team_name text, due_on date, created_by uuid, created_by_name text, created_at timestamp with time zone, updated_at timestamp with time zone, closed_at timestamp with time zone, version bigint, access text, may_assign boolean, assignees jsonb, next_states jsonb, pending_move jsonb)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
DECLARE
    access text := control_center.task_access(p_id);
    me uuid := control_center.my_employee();
BEGIN
    IF access = 'NONE' THEN
        RETURN;
    END IF;
    RETURN QUERY
    SELECT t.id, t.number, t.title, t.description, t.priority, t.workflow_id, w.name, t.state_id, s.name, s.category,
           t.department_id, d.name, t.team_id, tm.name, t.due_on, t.created_by, control_center.employee_name(t.created_by),
           t.created_at, t.updated_at, t.closed_at, t.version, access,
           access = 'MANAGE' OR t.created_by = me,
           (SELECT COALESCE(jsonb_agg(jsonb_build_object('id', a.employee_id,
                    'name', control_center.employee_name(a.employee_id), 'since', a.assigned_at)
                    ORDER BY control_center.employee_name(a.employee_id)), '[]')
            FROM control_center.task_assignments a WHERE a.task_id = t.id AND a.ended_at IS NULL),
           (SELECT COALESCE(jsonb_agg(jsonb_build_object('id', n.id, 'name', n.name, 'category', n.category,
                    'permission', x.needs_permission, 'noteRequired', x.needs_note,
                    'approvalRule', (SELECT r.name FROM control_center.approval_rules r WHERE r.id = x.approval_rule_id),
                    'allowed', x.needs_permission IS NULL OR (SELECT control_center.within(q.everywhere, q.department,
                                   q.team, t.department_id, t.team_id)
                                   FROM control_center.reach_quiet(ARRAY[x.needs_permission]) q))
                    ORDER BY n.position), '[]')
            FROM control_center.workflow_transitions x JOIN control_center.workflow_states n ON n.id = x.to_state
            WHERE x.from_state = t.state_id),
           (SELECT jsonb_build_object('stateName', m.to_name, 'requestId', m.request_id, 'requestNumber', q.number,
                       'requestedBy', control_center.employee_name(m.requested_by), 'requestedAt', m.requested_at,
                       'note', m.note, 'mine', m.requested_by = me)
            FROM control_center.task_move_requests m JOIN control_center.approval_requests q ON q.id = m.request_id
            WHERE m.task_id = t.id AND m.resolved_at IS NULL)
    FROM control_center.tasks t
    JOIN control_center.workflow_states s ON s.id = t.state_id
    JOIN control_center.workflows w ON w.id = t.workflow_id
    LEFT JOIN control_center.departments d ON d.id = t.department_id
    LEFT JOIN control_center.teams tm ON tm.id = t.team_id
    WHERE t.id = p_id;
END;
$$;

-- A workflow's tasks that the reader sees, for a board: those not finished, and those finished in the last fortnight.
CREATE FUNCTION control_center.task_board(p_workflow uuid, p_view text, p_department uuid, p_search text, p_limit integer)
    RETURNS TABLE(id uuid, number text, title text, priority text, state_id uuid, due_on date, assignees text[],
                  department_name text, version bigint, waiting_for text, closed_at timestamp with time zone, total bigint)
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
    SELECT t.id, t.number, t.title, t.priority, t.state_id, t.due_on,
           ARRAY(SELECT control_center.employee_name(a.employee_id) FROM control_center.task_assignments a
                 WHERE a.task_id = t.id AND a.ended_at IS NULL ORDER BY 1),
           d.name, t.version,
           (SELECT m.to_name FROM control_center.task_move_requests m WHERE m.task_id = t.id AND m.resolved_at IS NULL),
           t.closed_at, count(*) OVER ()
    FROM control_center.tasks t
    LEFT JOIN control_center.departments d ON d.id = t.department_id
    WHERE t.workflow_id = p_workflow
      AND (t.closed_at IS NULL OR t.closed_at > now() - interval '14 days')
      AND (t.created_by = me
           OR EXISTS (SELECT 1 FROM control_center.task_assignments a
                      WHERE a.task_id = t.id AND a.employee_id = me AND a.ended_at IS NULL)
           OR control_center.within(view_reach.everywhere, view_reach.department, view_reach.team, t.department_id, t.team_id))
      AND (p_view IS DISTINCT FROM 'MINE' OR EXISTS (SELECT 1 FROM control_center.task_assignments a
                                                     WHERE a.task_id = t.id AND a.employee_id = me AND a.ended_at IS NULL))
      AND (p_view IS DISTINCT FROM 'CREATED' OR t.created_by = me)
      AND (p_department IS NULL OR t.department_id = p_department)
      AND (p_search IS NULL OR t.title ILIKE pattern OR t.number ILIKE pattern)
    ORDER BY t.due_on NULLS LAST, CASE t.priority WHEN 'URGENT' THEN 0 WHEN 'HIGH' THEN 1 WHEN 'MEDIUM' THEN 2 ELSE 3 END,
             t.updated_at DESC, t.id
    LIMIT p_limit;
END;
$$;

-- Workflows, with their rules ------------------------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION control_center.workflow_list() RETURNS TABLE(id uuid, code text, name text, description text, department_id uuid, department_name text, is_default boolean, active boolean, version bigint, tasks bigint, states jsonb)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM require_platform_admin();
    RETURN QUERY
    SELECT w.id, w.code, w.name, w.description, w.department_id, d.name, w.is_default, w.active, w.version,
           (SELECT count(*) FROM control_center.tasks t WHERE t.workflow_id = w.id),
           (SELECT COALESCE(jsonb_agg(jsonb_build_object('id', s.id, 'code', s.code, 'name', s.name,
                    'category', s.category, 'initial', s.is_initial, 'notifyPermission', s.notify_permission,
                    'tasks', (SELECT count(*) FROM control_center.tasks t WHERE t.state_id = s.id),
                    'next', ARRAY(SELECT n.code FROM control_center.workflow_transitions x
                                  JOIN control_center.workflow_states n ON n.id = x.to_state
                                  WHERE x.from_state = s.id ORDER BY n.position),
                    'rules', (SELECT COALESCE(jsonb_agg(jsonb_build_object('to', n.code, 'permission', x.needs_permission,
                                     'noteRequired', x.needs_note, 'approvalRuleId', x.approval_rule_id,
                                     'approvalRuleName', r.name) ORDER BY n.position), '[]')
                              FROM control_center.workflow_transitions x
                              JOIN control_center.workflow_states n ON n.id = x.to_state
                              LEFT JOIN control_center.approval_rules r ON r.id = x.approval_rule_id
                              WHERE x.from_state = s.id
                                AND (x.needs_permission IS NOT NULL OR x.needs_note OR x.approval_rule_id IS NOT NULL)))
                    ORDER BY s.position), '[]')
            FROM control_center.workflow_states s WHERE s.workflow_id = w.id)
    FROM control_center.workflows w LEFT JOIN control_center.departments d ON d.id = w.department_id
    ORDER BY NOT w.is_default, w.name;
END;
$$;

CREATE OR REPLACE FUNCTION control_center.workflow_state(p_id uuid) RETURNS jsonb
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT jsonb_build_object('code', w.code, 'name', w.name, 'description', w.description, 'department_id', w.department_id,
        'active', w.active,
        'states', (SELECT jsonb_agg(jsonb_strip_nulls(jsonb_build_object('code', s.code, 'name', s.name,
                       'category', s.category, 'initial', s.is_initial, 'notify_permission', s.notify_permission,
                       'next', ARRAY(SELECT n.code FROM control_center.workflow_transitions x
                           JOIN control_center.workflow_states n ON n.id = x.to_state WHERE x.from_state = s.id
                           ORDER BY n.code),
                       'rules', (SELECT jsonb_agg(jsonb_strip_nulls(jsonb_build_object('to', n.code,
                                        'permission', x.needs_permission, 'note', NULLIF(x.needs_note, false),
                                        'approval_rule', x.approval_rule_id)) ORDER BY n.code)
                                 FROM control_center.workflow_transitions x
                                 JOIN control_center.workflow_states n ON n.id = x.to_state
                                 WHERE x.from_state = s.id
                                   AND (x.needs_permission IS NOT NULL OR x.needs_note OR x.approval_rule_id IS NOT NULL))))
                   ORDER BY s.position) FROM control_center.workflow_states s WHERE s.workflow_id = w.id))
    FROM control_center.workflows w WHERE w.id = p_id;
$$;

-- Saves a workflow whole. p_states is an ordered array of {code, name, category, initial, next: [codes],
-- notifyPermission, rules: [{to, permission, noteRequired, approvalRuleId}]}. A state that tasks are in cannot be
-- removed, nor have its category changed under them; a move waiting for approval cannot be taken away.
CREATE OR REPLACE FUNCTION control_center.workflow_save(p_id uuid, p_version bigint, p_code text, p_name text, p_description text, p_department uuid, p_active boolean, p_states jsonb, p_reason text, p_ip text, p_correlation text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    workflow control_center.workflows%ROWTYPE;
    previous jsonb;
    codes text[];
    position integer := 0;
    state jsonb;
    target text;
    rule jsonb;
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
    -- A rule is for a move the state makes, at most one for each; it names a permission there is and, for an
    -- approval, a rule asked for directly that is active and for this workflow's department or for any.
    IF EXISTS (SELECT 1 FROM jsonb_array_elements(p_states) s
               WHERE (s ->> 'notifyPermission') IS NOT NULL
                 AND NOT EXISTS (SELECT 1 FROM control_center.permissions p WHERE p.code = s ->> 'notifyPermission'))
       OR EXISTS (SELECT 1 FROM jsonb_array_elements(p_states) s, jsonb_array_elements(COALESCE(s -> 'rules', '[]')) r
                  WHERE NOT COALESCE(s -> 'next', '[]') ? COALESCE(r ->> 'to', '')
                     OR ((r ->> 'permission') IS NOT NULL
                         AND NOT EXISTS (SELECT 1 FROM control_center.permissions p WHERE p.code = r ->> 'permission'))
                     OR ((r ->> 'approvalRuleId') IS NOT NULL
                         AND NOT EXISTS (SELECT 1 FROM control_center.approval_rules a
                                         WHERE a.id::text = r ->> 'approvalRuleId' AND a.active AND a.asked_directly
                                           AND (a.department_id IS NULL OR a.department_id = p_department))))
       OR EXISTS (SELECT 1 FROM jsonb_array_elements(p_states) s
                  WHERE (SELECT count(*) FROM jsonb_array_elements(COALESCE(s -> 'rules', '[]')) r)
                     <> (SELECT count(DISTINCT r ->> 'to') FROM jsonb_array_elements(COALESCE(s -> 'rules', '[]')) r)) THEN
        RETURN 'MOVE_RULES';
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
        IF EXISTS (SELECT 1 FROM control_center.task_move_requests m
                   JOIN control_center.workflow_states f ON f.id = m.from_state AND f.workflow_id = p_id
                   JOIN control_center.workflow_states t ON t.id = m.to_state
                   WHERE m.resolved_at IS NULL
                     AND NOT EXISTS (SELECT 1 FROM jsonb_array_elements(p_states) n
                                     WHERE n ->> 'code' = f.code AND COALESCE(n -> 'next', '[]') ? t.code)) THEN
            RETURN 'PENDING_MOVE';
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
        INSERT INTO control_center.workflow_states (workflow_id, code, name, category, position, is_initial, notify_permission)
        VALUES (workflow.id, state ->> 'code', btrim(state ->> 'name'), state ->> 'category', position,
                COALESCE((state ->> 'initial')::boolean, false), state ->> 'notifyPermission')
        ON CONFLICT (workflow_id, code) DO UPDATE SET name = EXCLUDED.name, category = EXCLUDED.category,
            position = EXCLUDED.position, is_initial = EXCLUDED.is_initial, notify_permission = EXCLUDED.notify_permission;
    END LOOP;
    FOR state IN SELECT * FROM jsonb_array_elements(p_states) LOOP
        FOR target IN SELECT * FROM jsonb_array_elements_text(COALESCE(state -> 'next', '[]')) LOOP
            SELECT r INTO rule FROM jsonb_array_elements(COALESCE(state -> 'rules', '[]')) r WHERE r ->> 'to' = target;
            INSERT INTO control_center.workflow_transitions (workflow_id, from_state, to_state, needs_permission,
                                                             needs_note, approval_rule_id)
            SELECT workflow.id, f.id, t.id, rule ->> 'permission', COALESCE((rule ->> 'noteRequired')::boolean, false),
                   (rule ->> 'approvalRuleId')::uuid
            FROM control_center.workflow_states f, control_center.workflow_states t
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

-- The permissions a move or a state can name, for whoever manages workflows.
CREATE FUNCTION control_center.workflow_permissions() RETURNS TABLE(code text, area text, description text, scopable boolean)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM control_center.require('CC_WORKFLOW_MANAGE');
    RETURN QUERY SELECT p.code, p.area, p.description, p.scopable FROM control_center.permissions p ORDER BY p.area, p.code;
END;
$$;

REVOKE ALL ON ALL FUNCTIONS IN SCHEMA control_center FROM PUBLIC;
GRANT EXECUTE ON FUNCTION
    control_center.task_get(uuid),
    control_center.task_board(uuid, text, uuid, text, integer),
    control_center.workflow_permissions()
TO ${approle};
