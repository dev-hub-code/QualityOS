-- Decisions: approvals that a second person gives, and escalation of what has waited too long. See
-- docs/CONTROL_CENTER_PLAN.md, slice 2b. As before, the application reaches these tables only through functions that check
-- who is asking.
--
-- An approval rule is data: which permission approves, how many different people must, and whether whoever asked may be
-- one of them. The rule is copied onto each request, so changing a rule never changes a request already made.
--
-- Rule 4 of the plan, that whoever asks cannot approve where the rule says so, is held by a trigger on the decisions
-- themselves. It refuses such a row from any caller, the functions below included, and decisions are never changed or removed.
--
-- An escalation rule says how long an approval may wait, or a task may be late, before it goes to the person's manager, or
-- failing that to the head of the department. A job asks escalate_due() every few minutes; each thing escalates once per rule.

INSERT INTO control_center.permissions (code, area, description, scopable) VALUES
    ('CC_APPROVAL_REQUEST', 'Decisions', 'Ask for approvals', false),
    ('CC_APPROVE', 'Decisions', 'Approve or reject requests whose rule names this permission', true),
    ('CC_APPROVAL_VIEW', 'Decisions', 'Read other people''s approval requests', true),
    ('CC_DECISION_RULE_MANAGE', 'Decisions', 'Create and change approval and escalation rules', false);

-- Everyone with a default role may ask. Department managers and leads approve, the leads within the department or team
-- they are given the role over. Audit reads every request.
INSERT INTO control_center.role_permissions (role_id, permission_code)
SELECT r.id, 'CC_APPROVAL_REQUEST' FROM control_center.roles r
WHERE r.code IN ('SUPPORT_ENGINEER', 'SENIOR_SUPPORT_ENGINEER', 'SUPPORT_MANAGER', 'SALES_EXECUTIVE',
                 'SENIOR_SALES_EXECUTIVE', 'SALES_MANAGER', 'HR_MANAGER', 'SENIOR_HR', 'RECRUITING_MANAGER', 'RECRUITER',
                 'SECURITY_ENGINEER', 'SENIOR_SECURITY_ENGINEER', 'SECURITY_MANAGER', 'DATA_SCIENTIST',
                 'SENIOR_DATA_SCIENTIST', 'BUSINESS_ADMINISTRATOR', 'BILLING_ADMIN', 'DEPARTMENT_LEAD')
ON CONFLICT DO NOTHING;
INSERT INTO control_center.role_permissions (role_id, permission_code)
SELECT r.id, 'CC_APPROVE' FROM control_center.roles r
WHERE r.code IN ('SUPPORT_MANAGER', 'SALES_MANAGER', 'HR_MANAGER', 'SECURITY_MANAGER', 'DEPARTMENT_LEAD')
ON CONFLICT DO NOTHING;
INSERT INTO control_center.role_permissions (role_id, permission_code)
SELECT r.id, 'CC_APPROVAL_VIEW' FROM control_center.roles r WHERE r.code = 'READ_ONLY_AUDITOR'
ON CONFLICT DO NOTHING;

CREATE TABLE control_center.approval_rules (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    code text NOT NULL UNIQUE,
    name text NOT NULL,
    description text,
    department_id uuid REFERENCES control_center.departments (id),
    approver_permission text NOT NULL REFERENCES control_center.permissions (code),
    approvals_needed integer DEFAULT 1 NOT NULL,
    self_approval boolean DEFAULT false NOT NULL,
    active boolean DEFAULT true NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_approval_rules_code CHECK (code ~ '^[A-Z][A-Z0-9_]{1,49}$'),
    CONSTRAINT ck_approval_rules_name CHECK (length(btrim(name)) BETWEEN 1 AND 100),
    CONSTRAINT ck_approval_rules_needed CHECK (approvals_needed BETWEEN 1 AND 5)
);
CREATE UNIQUE INDEX uq_approval_rules_name ON control_center.approval_rules (lower(name));
CREATE INDEX ix_approval_rules_department ON control_center.approval_rules (department_id);
CREATE INDEX ix_approval_rules_permission ON control_center.approval_rules (approver_permission);

CREATE SEQUENCE control_center.approval_numbers;

CREATE TABLE control_center.approval_requests (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    number text NOT NULL UNIQUE DEFAULT 'A-' || lpad(nextval('control_center.approval_numbers')::text, 6, '0'),
    rule_id uuid NOT NULL REFERENCES control_center.approval_rules (id),
    -- The rule as it was when asked.
    approver_permission text NOT NULL REFERENCES control_center.permissions (code),
    approvals_needed integer NOT NULL,
    self_approval boolean NOT NULL,
    title text NOT NULL,
    details text,
    department_id uuid REFERENCES control_center.departments (id),
    team_id uuid,
    requested_by uuid NOT NULL REFERENCES control_center.employees (id),
    status text DEFAULT 'PENDING' NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    decided_at timestamp with time zone,
    CONSTRAINT ck_approval_requests_title CHECK (length(btrim(title)) BETWEEN 1 AND 200),
    CONSTRAINT ck_approval_requests_details CHECK (details IS NULL OR length(details) <= 5000),
    CONSTRAINT ck_approval_requests_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'WITHDRAWN')),
    CONSTRAINT ck_approval_requests_decided CHECK ((status = 'PENDING') = (decided_at IS NULL)),
    CONSTRAINT ck_approval_requests_needed CHECK (approvals_needed BETWEEN 1 AND 5),
    CONSTRAINT ck_approval_requests_team CHECK (team_id IS NULL OR department_id IS NOT NULL),
    FOREIGN KEY (team_id, department_id) REFERENCES control_center.teams (id, department_id)
);
CREATE INDEX ix_approval_requests_rule ON control_center.approval_requests (rule_id);
CREATE INDEX ix_approval_requests_permission ON control_center.approval_requests (approver_permission);
CREATE INDEX ix_approval_requests_department ON control_center.approval_requests (department_id);
CREATE INDEX ix_approval_requests_team ON control_center.approval_requests (team_id, department_id);
CREATE INDEX ix_approval_requests_requested_by ON control_center.approval_requests (requested_by);
CREATE INDEX ix_approval_requests_pending ON control_center.approval_requests (created_at) WHERE status = 'PENDING';
CREATE INDEX ix_approval_requests_created ON control_center.approval_requests (created_at DESC, id DESC);

-- Every decision, and the withdrawal of a request. Only ever added to.
CREATE TABLE control_center.approval_actions (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    request_id uuid NOT NULL REFERENCES control_center.approval_requests (id),
    actor_id uuid NOT NULL REFERENCES control_center.employees (id),
    action text NOT NULL,
    note text,
    acted_at timestamp with time zone DEFAULT clock_timestamp() NOT NULL,
    CONSTRAINT ck_approval_actions_action CHECK (action IN ('APPROVED', 'REJECTED', 'WITHDRAWN')),
    CONSTRAINT ck_approval_actions_note CHECK (note IS NULL OR length(note) <= 2000),
    CONSTRAINT ck_approval_actions_reject CHECK (action <> 'REJECTED' OR length(btrim(COALESCE(note, ''))) > 0)
);
CREATE INDEX ix_approval_actions_request ON control_center.approval_actions (request_id, id);
CREATE INDEX ix_approval_actions_actor ON control_center.approval_actions (actor_id);
-- One person counts once towards the approvals a request needs.
CREATE UNIQUE INDEX uq_approval_actions_once ON control_center.approval_actions (request_id, actor_id)
    WHERE action IN ('APPROVED', 'REJECTED');

CREATE FUNCTION control_center.approval_action_guard() RETURNS trigger
    LANGUAGE plpgsql SET search_path TO 'public'
    AS $$
DECLARE
    request control_center.approval_requests%ROWTYPE;
BEGIN
    IF TG_OP <> 'INSERT' THEN
        RAISE EXCEPTION 'approval decisions are never changed or removed' USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    SELECT * INTO request FROM control_center.approval_requests WHERE id = NEW.request_id;
    IF request.status <> 'PENDING' THEN
        RAISE EXCEPTION 'approval request % is already %', request.number, lower(request.status)
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    IF NEW.action = 'WITHDRAWN' AND NEW.actor_id <> request.requested_by THEN
        RAISE EXCEPTION 'only whoever asked withdraws a request' USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    IF NEW.action IN ('APPROVED', 'REJECTED') AND NEW.actor_id = request.requested_by AND NOT request.self_approval THEN
        RAISE EXCEPTION 'whoever asked for % cannot decide it', request.number
            USING ERRCODE = 'integrity_constraint_violation', HINT = 'SELF_APPROVAL';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER trg_approval_actions_guard BEFORE INSERT OR UPDATE OR DELETE ON control_center.approval_actions
    FOR EACH ROW EXECUTE FUNCTION control_center.approval_action_guard();

-- A decided request stays decided.
CREATE FUNCTION control_center.approval_request_guard() RETURNS trigger
    LANGUAGE plpgsql SET search_path TO 'public'
    AS $$
BEGIN
    IF TG_OP = 'DELETE' OR OLD.status <> 'PENDING'
       OR (NEW.requested_by, NEW.approver_permission, NEW.approvals_needed, NEW.self_approval, NEW.rule_id)
          IS DISTINCT FROM (OLD.requested_by, OLD.approver_permission, OLD.approvals_needed, OLD.self_approval, OLD.rule_id) THEN
        RAISE EXCEPTION 'approval request % cannot be changed', OLD.number USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER trg_approval_requests_guard BEFORE UPDATE OR DELETE ON control_center.approval_requests
    FOR EACH ROW EXECUTE FUNCTION control_center.approval_request_guard();

CREATE TABLE control_center.escalation_rules (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    subject text NOT NULL,
    department_id uuid REFERENCES control_center.departments (id),
    after_hours integer NOT NULL,
    active boolean DEFAULT true NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_escalation_rules_subject CHECK (subject IN ('APPROVAL', 'TASK')),
    CONSTRAINT ck_escalation_rules_hours CHECK (after_hours BETWEEN 1 AND 2160)
);
-- One rule for each subject everywhere, and at most one for each subject and department.
CREATE UNIQUE INDEX uq_escalation_rules_place ON control_center.escalation_rules
    (subject, COALESCE(department_id, '00000000-0000-0000-0000-000000000000'::uuid));
CREATE INDEX ix_escalation_rules_department ON control_center.escalation_rules (department_id);

CREATE TABLE control_center.escalations (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    rule_id uuid NOT NULL REFERENCES control_center.escalation_rules (id),
    request_id uuid REFERENCES control_center.approval_requests (id),
    task_id uuid REFERENCES control_center.tasks (id),
    -- Whose wait it is: whoever asked, or whoever has the task. Nobody, for a task nobody has.
    waiting_on uuid REFERENCES control_center.employees (id),
    -- Their manager, or the department's head. Nobody, when there is neither: it is still recorded.
    escalated_to uuid REFERENCES control_center.employees (id),
    escalated_at timestamp with time zone DEFAULT now() NOT NULL,
    acknowledged_at timestamp with time zone,
    acknowledged_by uuid REFERENCES control_center.employees (id),
    CONSTRAINT ck_escalations_subject CHECK ((request_id IS NULL) <> (task_id IS NULL)),
    CONSTRAINT ck_escalations_acknowledged CHECK ((acknowledged_at IS NULL) = (acknowledged_by IS NULL))
);
CREATE UNIQUE INDEX uq_escalations_request ON control_center.escalations (request_id, rule_id) WHERE request_id IS NOT NULL;
CREATE UNIQUE INDEX uq_escalations_task ON control_center.escalations (task_id, rule_id) WHERE task_id IS NOT NULL;
CREATE INDEX ix_escalations_rule ON control_center.escalations (rule_id);
CREATE INDEX ix_escalations_to ON control_center.escalations (escalated_to, acknowledged_at);
CREATE INDEX ix_escalations_waiting ON control_center.escalations (waiting_on);
CREATE INDEX ix_escalations_acknowledged_by ON control_center.escalations (acknowledged_by);
CREATE INDEX ix_escalations_at ON control_center.escalations (escalated_at DESC, id DESC);

ALTER TABLE control_center.approval_rules ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.approval_requests ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.approval_actions ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.escalation_rules ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.escalations ENABLE ROW LEVEL SECURITY;

INSERT INTO control_center.approval_rules (code, name, description, approver_permission)
VALUES ('GENERAL', 'General approval', 'Anything that needs one other person to agree.', 'CC_APPROVE');
INSERT INTO control_center.escalation_rules (subject, after_hours) VALUES ('APPROVAL', 48), ('TASK', 24);

-- Someone who has been escalated a task may read it. Otherwise as in V22.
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
       OR EXISTS (SELECT 1 FROM control_center.escalations x WHERE x.task_id = p_task AND x.escalated_to = me) THEN
        RETURN 'VIEW';
    END IF;
    RETURN 'NONE';
END;
$$;

-- What the current user may do with a request: NONE, VIEW, ASKED (they asked for it) or DECIDE (it is theirs to decide,
-- or would be if it were still pending). Whoever asked and may also decide, under a rule that allows it, is DECIDE.
CREATE FUNCTION control_center.approval_access(p_request uuid) RETURNS text
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public' SET jit TO off
    AS $$
DECLARE
    request control_center.approval_requests%ROWTYPE;
    me uuid := control_center.my_employee();
    reach record;
BEGIN
    IF me IS NULL OR NOT EXISTS (SELECT 1 FROM platform_admins WHERE user_id = current_app_user_id() AND deactivated_at IS NULL) THEN
        RETURN 'NONE';
    END IF;
    SELECT * INTO request FROM control_center.approval_requests WHERE id = p_request;
    IF NOT FOUND THEN
        RETURN 'NONE';
    END IF;
    reach := control_center.reach_quiet(ARRAY[request.approver_permission]);
    IF control_center.within(reach.everywhere, reach.department, reach.team, request.department_id, request.team_id)
       AND (request.requested_by <> me OR request.self_approval) THEN
        RETURN 'DECIDE';
    END IF;
    IF request.requested_by = me THEN
        RETURN 'ASKED';
    END IF;
    reach := control_center.reach_quiet(ARRAY['CC_APPROVAL_VIEW']);
    IF control_center.within(reach.everywhere, reach.department, reach.team, request.department_id, request.team_id)
       OR EXISTS (SELECT 1 FROM control_center.escalations x WHERE x.request_id = p_request AND x.escalated_to = me)
       OR EXISTS (SELECT 1 FROM control_center.approval_actions a WHERE a.request_id = p_request AND a.actor_id = me) THEN
        RETURN 'VIEW';
    END IF;
    RETURN 'NONE';
END;
$$;

CREATE FUNCTION control_center.approval_create(p_rule uuid, p_title text, p_details text, p_department uuid, p_team uuid) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    rule control_center.approval_rules%ROWTYPE;
    problem text;
    request uuid;
BEGIN
    PERFORM require_platform_admin();
    PERFORM control_center.require('CC_APPROVAL_REQUEST');
    IF control_center.my_employee() IS NULL THEN
        RAISE EXCEPTION 'platform permission required' USING ERRCODE = 'insufficient_privilege';
    END IF;
    problem := control_center.task_place_problem(p_department, p_team);
    IF problem IS NOT NULL THEN
        RETURN problem;
    END IF;
    SELECT * INTO rule FROM control_center.approval_rules WHERE id = p_rule AND active;
    IF NOT FOUND OR (rule.department_id IS NOT NULL AND rule.department_id IS DISTINCT FROM p_department) THEN
        RETURN 'UNKNOWN_RULE';
    END IF;
    INSERT INTO control_center.approval_requests (rule_id, approver_permission, approvals_needed, self_approval, title,
                                                  details, department_id, team_id, requested_by)
    VALUES (rule.id, rule.approver_permission, rule.approvals_needed, rule.self_approval, btrim(p_title),
            NULLIF(btrim(p_details), ''), p_department, p_team, control_center.my_employee())
    RETURNING id INTO request;
    RETURN request::text;
END;
$$;

-- Approves or rejects. The first rejection decides; enough different approvals decide. Two people deciding at once are
-- taken one after the other, so both count, and a decision on a request decided meanwhile is refused.
CREATE FUNCTION control_center.approval_decide(p_request uuid, p_decision text, p_note text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    request control_center.approval_requests%ROWTYPE;
    me uuid := control_center.my_employee();
    access text;
BEGIN
    PERFORM require_platform_admin();
    IF p_decision NOT IN ('APPROVED', 'REJECTED') THEN
        RETURN 'DECISION';
    END IF;
    SELECT * INTO request FROM control_center.approval_requests WHERE id = p_request FOR UPDATE;
    access := control_center.approval_access(p_request);
    IF access = 'NONE' THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF request.requested_by = me AND NOT request.self_approval THEN
        RETURN 'SELF';
    END IF;
    IF access <> 'DECIDE' THEN
        RETURN 'READ_ONLY';
    END IF;
    IF request.status <> 'PENDING' THEN
        RETURN 'DECIDED';
    END IF;
    IF EXISTS (SELECT 1 FROM control_center.approval_actions WHERE request_id = p_request AND actor_id = me
                                                               AND action IN ('APPROVED', 'REJECTED')) THEN
        RETURN 'ALREADY';
    END IF;
    IF p_decision = 'REJECTED' AND length(btrim(COALESCE(p_note, ''))) = 0 THEN
        RETURN 'NOTE';
    END IF;
    INSERT INTO control_center.approval_actions (request_id, actor_id, action, note)
    VALUES (p_request, me, p_decision, NULLIF(btrim(p_note), ''));
    IF p_decision = 'REJECTED' THEN
        UPDATE control_center.approval_requests SET status = 'REJECTED', decided_at = now() WHERE id = p_request;
    ELSIF (SELECT count(*) FROM control_center.approval_actions
           WHERE request_id = p_request AND action = 'APPROVED') >= request.approvals_needed THEN
        UPDATE control_center.approval_requests SET status = 'APPROVED', decided_at = now() WHERE id = p_request;
    END IF;
    RETURN 'OK';
END;
$$;

CREATE FUNCTION control_center.approval_withdraw(p_request uuid, p_note text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    request control_center.approval_requests%ROWTYPE;
BEGIN
    PERFORM require_platform_admin();
    SELECT * INTO request FROM control_center.approval_requests WHERE id = p_request FOR UPDATE;
    IF control_center.approval_access(p_request) = 'NONE' THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF request.requested_by IS DISTINCT FROM control_center.my_employee() THEN
        RETURN 'NOT_YOURS';
    END IF;
    IF request.status <> 'PENDING' THEN
        RETURN 'DECIDED';
    END IF;
    INSERT INTO control_center.approval_actions (request_id, actor_id, action, note)
    VALUES (p_request, request.requested_by, 'WITHDRAWN', NULLIF(btrim(p_note), ''));
    UPDATE control_center.approval_requests SET status = 'WITHDRAWN', decided_at = now() WHERE id = p_request;
    RETURN 'OK';
END;
$$;

-- MINE: asked by me. DECIDE: pending, mine to decide and not yet decided by me. ALL: every request I can read.
CREATE FUNCTION control_center.approval_page(p_view text, p_search text, p_status text, p_limit integer, p_offset integer) RETURNS TABLE(id uuid, number text, title text, rule_name text, status text, department_name text, team_name text, requested_by_name text, approvals integer, approvals_needed integer, created_at timestamp with time zone, decided_at timestamp with time zone, total bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public' SET jit TO off
    AS $$
#variable_conflict use_column
DECLARE
    me uuid := control_center.my_employee();
    pattern text := '%' || replace(replace(replace(COALESCE(p_search, ''), '\', '\\'), '%', '\%'), '_', '\_') || '%';
BEGIN
    PERFORM require_platform_admin();
    RETURN QUERY
    WITH visible AS (
        SELECT r.*, control_center.approval_access(r.id) AS access FROM control_center.approval_requests r
        WHERE (p_view IS DISTINCT FROM 'MINE' OR r.requested_by = me)
          AND (p_status IS NULL OR r.status = p_status)
          AND (p_search IS NULL OR r.title ILIKE pattern OR r.number ILIKE pattern)
    )
    SELECT v.id, v.number, v.title, ru.name, v.status, d.name, t.name, control_center.employee_name(v.requested_by),
           (SELECT count(*)::integer FROM control_center.approval_actions a WHERE a.request_id = v.id AND a.action = 'APPROVED'),
           v.approvals_needed, v.created_at, v.decided_at, count(*) OVER ()
    FROM visible v
    JOIN control_center.approval_rules ru ON ru.id = v.rule_id
    LEFT JOIN control_center.departments d ON d.id = v.department_id
    LEFT JOIN control_center.teams t ON t.id = v.team_id
    WHERE v.access <> 'NONE'
      AND (p_view IS DISTINCT FROM 'DECIDE'
           OR (v.access = 'DECIDE' AND v.status = 'PENDING'
               AND NOT EXISTS (SELECT 1 FROM control_center.approval_actions a WHERE a.request_id = v.id AND a.actor_id = me)))
    ORDER BY v.created_at DESC, v.id DESC
    LIMIT p_limit OFFSET p_offset;
END;
$$;

CREATE FUNCTION control_center.approval_get(p_request uuid) RETURNS TABLE(id uuid, number text, title text, details text, rule_id uuid, rule_name text, approver_permission text, approvals_needed integer, self_approval boolean, status text, department_id uuid, department_name text, team_id uuid, team_name text, requested_by uuid, requested_by_name text, created_at timestamp with time zone, decided_at timestamp with time zone, access text, may_decide boolean, may_withdraw boolean, actions jsonb, escalations jsonb)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public' SET jit TO off
    AS $$
#variable_conflict use_column
DECLARE
    me uuid := control_center.my_employee();
    access text;
BEGIN
    PERFORM require_platform_admin();
    access := control_center.approval_access(p_request);
    IF access = 'NONE' THEN
        RETURN;
    END IF;
    RETURN QUERY
    SELECT r.id, r.number, r.title, r.details, r.rule_id, ru.name, r.approver_permission, r.approvals_needed, r.self_approval,
           r.status, r.department_id, d.name, r.team_id, t.name, r.requested_by, control_center.employee_name(r.requested_by),
           r.created_at, r.decided_at, access,
           access = 'DECIDE' AND r.status = 'PENDING'
               AND NOT EXISTS (SELECT 1 FROM control_center.approval_actions a WHERE a.request_id = r.id AND a.actor_id = me
                                                                                AND a.action IN ('APPROVED', 'REJECTED')),
           r.requested_by = me AND r.status = 'PENDING',
           (SELECT COALESCE(jsonb_agg(jsonb_build_object('action', a.action, 'actor', control_center.employee_name(a.actor_id),
                                                         'note', a.note, 'actedAt', a.acted_at) ORDER BY a.id), '[]')
            FROM control_center.approval_actions a WHERE a.request_id = r.id),
           (SELECT COALESCE(jsonb_agg(jsonb_build_object('escalatedTo', control_center.employee_name(x.escalated_to),
                                                         'escalatedAt', x.escalated_at, 'acknowledgedAt', x.acknowledged_at)
                                      ORDER BY x.escalated_at), '[]')
            FROM control_center.escalations x WHERE x.request_id = r.id)
    FROM control_center.approval_requests r
    JOIN control_center.approval_rules ru ON ru.id = r.rule_id
    LEFT JOIN control_center.departments d ON d.id = r.department_id
    LEFT JOIN control_center.teams t ON t.id = r.team_id
    WHERE r.id = p_request;
END;
$$;

-- Rules, for whoever asks: which to choose, and what each needs.
CREATE FUNCTION control_center.approval_rule_list() RETURNS TABLE(id uuid, code text, name text, description text, department_id uuid, department_name text, approver_permission text, approvals_needed integer, self_approval boolean, active boolean, version bigint, requests bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM require_platform_admin();
    RETURN QUERY
    SELECT r.id, r.code, r.name, r.description, r.department_id, d.name, r.approver_permission, r.approvals_needed,
           r.self_approval, r.active, r.version,
           (SELECT count(*) FROM control_center.approval_requests q WHERE q.rule_id = r.id)
    FROM control_center.approval_rules r LEFT JOIN control_center.departments d ON d.id = r.department_id
    ORDER BY r.active DESC, r.name;
END;
$$;

-- The permissions a rule can name as the one that decides it, for whoever writes rules without reading roles.
CREATE FUNCTION control_center.approver_permissions() RETURNS TABLE(code text, area text, description text, scopable boolean)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM control_center.require('CC_DECISION_RULE_MANAGE');
    RETURN QUERY SELECT p.code, p.area, p.description, p.scopable FROM control_center.permissions p ORDER BY p.area, p.code;
END;
$$;

CREATE FUNCTION control_center.approval_rule_state(p_id uuid) RETURNS jsonb
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT jsonb_build_object('code', code, 'name', name, 'description', description, 'department', department_id,
                              'approverPermission', approver_permission, 'approvalsNeeded', approvals_needed,
                              'selfApproval', self_approval, 'active', active)
    FROM control_center.approval_rules WHERE id = p_id;
$$;

CREATE FUNCTION control_center.approval_rule_save(p_id uuid, p_version bigint, p_code text, p_name text, p_description text, p_department uuid, p_permission text, p_needed integer, p_self boolean, p_active boolean, p_reason text, p_ip text, p_correlation text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    rule control_center.approval_rules%ROWTYPE;
    previous jsonb;
BEGIN
    PERFORM control_center.require('CC_DECISION_RULE_MANAGE');
    IF NOT EXISTS (SELECT 1 FROM control_center.permissions WHERE code = p_permission) THEN
        RETURN 'UNKNOWN_PERMISSION';
    END IF;
    IF p_department IS NOT NULL AND NOT EXISTS (SELECT 1 FROM control_center.departments WHERE id = p_department AND active) THEN
        RETURN 'UNKNOWN_DEPARTMENT';
    END IF;
    IF p_needed IS NULL OR p_needed NOT BETWEEN 1 AND 5 THEN
        RETURN 'NEEDED';
    END IF;
    IF p_id IS NULL THEN
        IF EXISTS (SELECT 1 FROM control_center.approval_rules WHERE code = p_code OR lower(name) = lower(btrim(p_name))) THEN
            RETURN 'DUPLICATE';
        END IF;
        INSERT INTO control_center.approval_rules (code, name, description, department_id, approver_permission,
                                                   approvals_needed, self_approval)
        VALUES (p_code, btrim(p_name), NULLIF(btrim(p_description), ''), p_department, p_permission, p_needed,
                COALESCE(p_self, false))
        RETURNING * INTO rule;
    ELSE
        SELECT * INTO rule FROM control_center.approval_rules WHERE id = p_id FOR UPDATE;
        IF NOT FOUND THEN
            RETURN 'NOT_FOUND';
        END IF;
        IF rule.version <> p_version THEN
            RETURN 'STALE';
        END IF;
        IF EXISTS (SELECT 1 FROM control_center.approval_rules WHERE id <> p_id AND lower(name) = lower(btrim(p_name))) THEN
            RETURN 'DUPLICATE';
        END IF;
        previous := control_center.approval_rule_state(p_id);
        UPDATE control_center.approval_rules SET name = btrim(p_name), description = NULLIF(btrim(p_description), ''),
            department_id = p_department, approver_permission = p_permission, approvals_needed = p_needed,
            self_approval = COALESCE(p_self, false), active = p_active, updated_at = now(), version = version + 1
        WHERE id = p_id;
    END IF;
    PERFORM control_center.record_event(CASE WHEN p_id IS NULL THEN 'APPROVAL_RULE_CREATED' ELSE 'APPROVAL_RULE_CHANGED' END,
        'ApprovalRule', rule.id::text, previous, control_center.approval_rule_state(rule.id), p_reason, p_ip, p_correlation);
    RETURN rule.id::text;
END;
$$;

CREATE FUNCTION control_center.escalation_rule_list() RETURNS TABLE(id uuid, subject text, department_id uuid, department_name text, after_hours integer, active boolean, version bigint, escalations bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM control_center.require('CC_DECISION_RULE_MANAGE');
    RETURN QUERY
    SELECT r.id, r.subject, r.department_id, d.name, r.after_hours, r.active, r.version,
           (SELECT count(*) FROM control_center.escalations x WHERE x.rule_id = r.id)
    FROM control_center.escalation_rules r LEFT JOIN control_center.departments d ON d.id = r.department_id
    ORDER BY r.subject, d.name NULLS FIRST;
END;
$$;

CREATE FUNCTION control_center.escalation_rule_save(p_id uuid, p_version bigint, p_subject text, p_department uuid, p_hours integer, p_active boolean, p_reason text, p_ip text, p_correlation text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    rule control_center.escalation_rules%ROWTYPE;
    previous jsonb;
BEGIN
    PERFORM control_center.require('CC_DECISION_RULE_MANAGE');
    IF p_hours IS NULL OR p_hours NOT BETWEEN 1 AND 2160 THEN
        RETURN 'HOURS';
    END IF;
    IF p_department IS NOT NULL AND NOT EXISTS (SELECT 1 FROM control_center.departments WHERE id = p_department AND active) THEN
        RETURN 'UNKNOWN_DEPARTMENT';
    END IF;
    IF p_id IS NULL THEN
        IF p_subject NOT IN ('APPROVAL', 'TASK') THEN
            RETURN 'SUBJECT';
        END IF;
        IF EXISTS (SELECT 1 FROM control_center.escalation_rules
                   WHERE subject = p_subject AND department_id IS NOT DISTINCT FROM p_department) THEN
            RETURN 'DUPLICATE';
        END IF;
        INSERT INTO control_center.escalation_rules (subject, department_id, after_hours)
        VALUES (p_subject, p_department, p_hours) RETURNING * INTO rule;
    ELSE
        SELECT * INTO rule FROM control_center.escalation_rules WHERE id = p_id FOR UPDATE;
        IF NOT FOUND THEN
            RETURN 'NOT_FOUND';
        END IF;
        IF rule.version <> p_version THEN
            RETURN 'STALE';
        END IF;
        previous := jsonb_build_object('afterHours', rule.after_hours, 'active', rule.active);
        UPDATE control_center.escalation_rules SET after_hours = p_hours, active = p_active, updated_at = now(),
            version = version + 1
        WHERE id = p_id RETURNING * INTO rule;
    END IF;
    PERFORM control_center.record_event(CASE WHEN p_id IS NULL THEN 'ESCALATION_RULE_CREATED' ELSE 'ESCALATION_RULE_CHANGED' END,
        'EscalationRule', rule.id::text, previous,
        jsonb_build_object('subject', rule.subject, 'department', rule.department_id, 'afterHours', rule.after_hours,
                           'active', rule.active),
        p_reason, p_ip, p_correlation);
    RETURN rule.id::text;
END;
$$;

-- Who something goes to: the person's manager, or the head of the department, never the person themselves.
CREATE FUNCTION control_center.escalation_target(p_person uuid, p_department uuid) RETURNS uuid
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT candidate FROM (
        SELECT 1 AS rank, m.id AS candidate FROM control_center.employees e
        JOIN control_center.employees m ON m.id = e.manager_id AND m.status <> 'EXITED'
        WHERE e.id = p_person
        UNION ALL
        SELECT 2, d.head_id FROM control_center.departments d
        JOIN control_center.employees h ON h.id = d.head_id AND h.status <> 'EXITED'
        WHERE d.id = COALESCE(p_department, (SELECT department_id FROM control_center.employees WHERE id = p_person))
    ) c
    WHERE candidate IS DISTINCT FROM p_person
    ORDER BY rank LIMIT 1;
$$;

-- The rule for a subject in a department: the department's own, else the one for everywhere.
CREATE FUNCTION control_center.escalation_rule_for(p_subject text, p_department uuid) RETURNS uuid
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT id FROM control_center.escalation_rules
    WHERE subject = p_subject AND (department_id = p_department OR department_id IS NULL)
    ORDER BY department_id NULLS LAST LIMIT 1;
$$;

-- Called by the escalation job, with no user. It reads no input and only records escalations that are due, each once.
CREATE FUNCTION control_center.escalate_due() RETURNS integer
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public' SET jit TO off
    AS $$
DECLARE
    added integer := 0;
    more integer;
BEGIN
    INSERT INTO control_center.escalations (rule_id, request_id, waiting_on, escalated_to)
    SELECT rule.id, r.id, r.requested_by, control_center.escalation_target(r.requested_by, r.department_id)
    FROM control_center.approval_requests r
    JOIN control_center.escalation_rules rule ON rule.id = control_center.escalation_rule_for('APPROVAL', r.department_id)
    WHERE r.status = 'PENDING' AND rule.active AND r.created_at + make_interval(hours => rule.after_hours) <= now()
    ON CONFLICT DO NOTHING;
    GET DIAGNOSTICS added = ROW_COUNT;

    -- Late: unfinished, and the due day ended (in India) the rule's hours ago.
    INSERT INTO control_center.escalations (rule_id, task_id, waiting_on, escalated_to)
    SELECT rule.id, t.id, holder.employee_id,
           control_center.escalation_target(COALESCE(holder.employee_id, t.created_by), t.department_id)
    FROM control_center.tasks t
    JOIN control_center.workflow_states s ON s.id = t.state_id AND s.category IN ('OPEN', 'ACTIVE')
    JOIN control_center.escalation_rules rule ON rule.id = control_center.escalation_rule_for('TASK', t.department_id)
    LEFT JOIN LATERAL (SELECT a.employee_id FROM control_center.task_assignments a
                       WHERE a.task_id = t.id AND a.ended_at IS NULL ORDER BY a.assigned_at, a.id LIMIT 1) holder ON true
    WHERE t.due_on IS NOT NULL AND rule.active
      AND ((t.due_on + 1)::timestamp AT TIME ZONE 'Asia/Kolkata') + make_interval(hours => rule.after_hours) <= now()
    ON CONFLICT DO NOTHING;
    GET DIAGNOSTICS more = ROW_COUNT;
    RETURN added + more;
END;
$$;

-- MINE: escalated to me. ALL: every escalation, for whoever manages the rules.
CREATE FUNCTION control_center.escalation_page(p_view text, p_open boolean, p_limit integer, p_offset integer) RETURNS TABLE(id uuid, subject text, request_id uuid, task_id uuid, number text, title text, waiting_on_name text, escalated_to_name text, escalated_at timestamp with time zone, acknowledged_at timestamp with time zone, acknowledged_by_name text, may_acknowledge boolean, total bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public' SET jit TO off
    AS $$
#variable_conflict use_column
DECLARE
    me uuid := control_center.my_employee();
BEGIN
    PERFORM require_platform_admin();
    IF p_view = 'ALL' THEN
        PERFORM control_center.require('CC_DECISION_RULE_MANAGE');
    END IF;
    RETURN QUERY
    SELECT x.id, CASE WHEN x.request_id IS NULL THEN 'TASK' ELSE 'APPROVAL' END, x.request_id, x.task_id,
           COALESCE(r.number, t.number), COALESCE(r.title, t.title), control_center.employee_name(x.waiting_on),
           control_center.employee_name(x.escalated_to), x.escalated_at, x.acknowledged_at,
           control_center.employee_name(x.acknowledged_by), x.escalated_to = me AND x.acknowledged_at IS NULL,
           count(*) OVER ()
    FROM control_center.escalations x
    LEFT JOIN control_center.approval_requests r ON r.id = x.request_id
    LEFT JOIN control_center.tasks t ON t.id = x.task_id
    WHERE (p_view = 'ALL' OR x.escalated_to = me)
      AND (NOT COALESCE(p_open, false) OR x.acknowledged_at IS NULL)
    ORDER BY x.escalated_at DESC, x.id DESC
    LIMIT p_limit OFFSET p_offset;
END;
$$;

CREATE FUNCTION control_center.escalation_acknowledge(p_id uuid) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    escalation control_center.escalations%ROWTYPE;
    me uuid := control_center.my_employee();
BEGIN
    PERFORM require_platform_admin();
    SELECT * INTO escalation FROM control_center.escalations WHERE id = p_id FOR UPDATE;
    IF NOT FOUND OR escalation.escalated_to IS DISTINCT FROM me THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF escalation.acknowledged_at IS NULL THEN
        UPDATE control_center.escalations SET acknowledged_at = now(), acknowledged_by = me WHERE id = p_id;
    END IF;
    RETURN 'OK';
END;
$$;

-- A task's escalations, for whoever can read the task.
CREATE FUNCTION control_center.task_escalations_of(p_task uuid) RETURNS TABLE(escalated_to text, escalated_at timestamp with time zone, acknowledged_at timestamp with time zone)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    IF control_center.task_access(p_task) = 'NONE' THEN
        RETURN;
    END IF;
    RETURN QUERY SELECT control_center.employee_name(x.escalated_to), x.escalated_at, x.acknowledged_at
    FROM control_center.escalations x WHERE x.task_id = p_task ORDER BY x.escalated_at;
END;
$$;

REVOKE ALL ON ALL FUNCTIONS IN SCHEMA control_center FROM PUBLIC;
GRANT EXECUTE ON FUNCTION
    control_center.approval_create(uuid, text, text, uuid, uuid), control_center.approval_decide(uuid, text, text),
    control_center.approval_withdraw(uuid, text), control_center.approval_page(text, text, text, integer, integer),
    control_center.approval_get(uuid), control_center.approval_rule_list(), control_center.approver_permissions(),
    control_center.approval_rule_save(uuid, bigint, text, text, text, uuid, text, integer, boolean, boolean, text, text, text),
    control_center.escalation_rule_list(),
    control_center.escalation_rule_save(uuid, bigint, text, uuid, integer, boolean, text, text, text),
    control_center.escalate_due(), control_center.escalation_page(text, boolean, integer, integer),
    control_center.escalation_acknowledge(uuid), control_center.task_escalations_of(uuid)
TO ${approle};
