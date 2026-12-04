-- Privileged roles approved by a second Super Admin, and held for 90 days at a time.
--
-- A privileged role (see V33) given by anyone, by any path (an operator's roles, HR, an invitation), is not held at once:
-- the grant waits, as an approval request, for a Super Admin other than whoever gave it and whoever it is for. Roles given
-- by the database itself (the first operators) are held at once. Every privileged role but Super Admin is held for 90
-- days; its holder and the Super Admins are told 14 and 3 days before, and renewing is approved the same way.

INSERT INTO control_center.permissions (code, area, description, scopable, privileged) VALUES
    ('CC_PRIVILEGED_ROLE_APPROVE', 'Access', 'Approve giving, or renewing, a privileged role. Only a Super Admin decides, whichever roles hold it',
     false, true);

INSERT INTO control_center.approval_rules (code, name, description, approver_permission, approvals_needed, self_approval,
                                           asked_directly)
VALUES ('PRIVILEGED_ROLE', 'Privileged role', 'Giving or renewing a privileged role, approved by another Super Admin.',
        'CC_PRIVILEGED_ROLE_APPROVE', 1, false, false);

INSERT INTO control_center.notification_types (code, name, description, position)
SELECT code, name, description, (SELECT max(position) FROM control_center.notification_types) + n
FROM (VALUES (1, 'ROLE_EXPIRING', 'A privileged role is ending soon', 'A privileged role you hold, or one a Super Admin oversees, ends in 14 or 3 days unless renewed.'),
             (2, 'ROLE_EXPIRED', 'A privileged role ended', 'A privileged role reached the end of its 90 days and was not renewed.')) t (n, code, name, description);

ALTER TABLE control_center.employee_roles ADD COLUMN expires_at timestamp with time zone;
ALTER TABLE control_center.employee_roles ADD COLUMN warned_days integer;
CREATE INDEX ix_employee_roles_expiring ON control_center.employee_roles (expires_at) WHERE ended_at IS NULL;

-- A privileged role waiting to be given, or renewed.
CREATE TABLE control_center.role_grants (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    kind text NOT NULL,
    employee_id uuid NOT NULL REFERENCES control_center.employees (id),
    role_id uuid NOT NULL REFERENCES control_center.roles (id),
    scope text NOT NULL,
    -- What a renewal renews.
    assignment_id uuid REFERENCES control_center.employee_roles (id),
    -- A user, as employee_roles.granted_by is.
    granted_by uuid NOT NULL,
    request_id uuid NOT NULL REFERENCES control_center.approval_requests (id),
    outcome text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    resolved_at timestamp with time zone,
    CONSTRAINT ck_role_grants_kind CHECK (kind IN ('GRANT', 'RENEW')),
    CONSTRAINT ck_role_grants_outcome CHECK (outcome IN ('GIVEN', 'RENEWED', 'REFUSED', 'WITHDRAWN', 'LAPSED')),
    CONSTRAINT ck_role_grants_renews CHECK ((kind = 'RENEW') = (assignment_id IS NOT NULL))
);
CREATE UNIQUE INDEX uq_role_grants_waiting ON control_center.role_grants (employee_id, role_id) WHERE resolved_at IS NULL;
CREATE INDEX ix_role_grants_role ON control_center.role_grants (role_id);
CREATE INDEX ix_role_grants_assignment ON control_center.role_grants (assignment_id);
CREATE INDEX ix_role_grants_request ON control_center.role_grants (request_id);
ALTER TABLE control_center.role_grants ENABLE ROW LEVEL SECURITY;

ALTER TABLE control_center.employee_roles ADD COLUMN grant_id uuid REFERENCES control_center.role_grants (id);
CREATE INDEX ix_employee_roles_grant ON control_center.employee_roles (grant_id);

-- How long a privileged role is held: Super Admin for good, so that nobody is ever locked out; the rest for 90 days.
CREATE FUNCTION control_center.role_term(p_role uuid) RETURNS interval
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT CASE WHEN NOT control_center.role_privileged(p_role)
                     OR (SELECT is_super FROM control_center.roles WHERE id = p_role) THEN NULL
                ELSE interval '90 days' END;
$$;

-- Whether an approval request is about giving a role to this employee, who then does not decide it.
CREATE FUNCTION control_center.approval_about(p_request uuid, p_employee uuid) RETURNS boolean
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT EXISTS (SELECT 1 FROM control_center.role_grants WHERE request_id = p_request AND employee_id = p_employee);
$$;

-- Asks for a privileged role to be given or renewed. Answers the waiting grant, or null when one already waits.
CREATE FUNCTION control_center.role_grant_ask(p_kind text, p_employee uuid, p_role uuid, p_scope text,
        p_assignment uuid, p_granted_by uuid, p_reason text) RETURNS uuid
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    rule control_center.approval_rules%ROWTYPE;
    asker uuid := (SELECT id FROM control_center.employees WHERE user_id = p_granted_by);
    request uuid;
    made uuid;
    role_name text := (SELECT name FROM control_center.roles WHERE id = p_role);
BEGIN
    IF EXISTS (SELECT 1 FROM control_center.role_grants WHERE employee_id = p_employee AND role_id = p_role
                                                          AND resolved_at IS NULL) THEN
        RETURN NULL;
    END IF;
    SELECT * INTO STRICT rule FROM control_center.approval_rules WHERE code = 'PRIVILEGED_ROLE';
    INSERT INTO control_center.approval_requests (rule_id, approver_permission, approvals_needed, self_approval, title,
                                                  details, requested_by)
    VALUES (rule.id, rule.approver_permission, rule.approvals_needed, rule.self_approval,
            left(CASE p_kind WHEN 'RENEW' THEN 'Renew ' ELSE 'Give ' END || role_name || ' to '
                 || control_center.employee_name(p_employee), 200),
            left(CASE p_kind WHEN 'RENEW' THEN 'For another 90 days.'
                             ELSE 'A privileged role, held' || COALESCE(' for ' || CASE WHEN control_center.role_term(p_role)
                                  IS NULL THEN NULL ELSE '90 days' END, ' until taken away') || ', scope '
                                  || lower(p_scope) || '.' END
                 || COALESCE(' ' || NULLIF(btrim(p_reason), ''), ''), 5000),
            asker)
    RETURNING id INTO request;
    INSERT INTO control_center.role_grants (kind, employee_id, role_id, scope, assignment_id, granted_by, request_id)
    VALUES (p_kind, p_employee, p_role, p_scope, p_assignment, p_granted_by, request)
    RETURNING id INTO made;
    PERFORM control_center.record_event('PRIVILEGED_ROLE_REQUESTED', 'EMPLOYEE', p_employee::text, NULL,
        jsonb_build_object('role', (SELECT code FROM control_center.roles WHERE id = p_role), 'kind', p_kind,
                           'approval', (SELECT number FROM control_center.approval_requests WHERE id = request)),
        COALESCE(NULLIF(btrim(p_reason), ''), 'Given a privileged role, which waits for approval'), NULL, NULL);
    RETURN made;
END;
$$;

-- Every path that gives a role inserts it; a privileged one given by someone waits for approval instead.
CREATE FUNCTION control_center.on_role_given() RETURNS trigger
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    was control_center.employee_roles%ROWTYPE;
BEGIN
    -- The same role, ended just now, held as widely or more: a narrower scope, kept until it would have ended.
    SELECT * INTO was FROM control_center.employee_roles
    WHERE employee_id = NEW.employee_id AND role_id = NEW.role_id AND ended_at = now()
    ORDER BY granted_at DESC LIMIT 1;
    IF FOUND AND array_position(ARRAY['TEAM', 'DEPARTMENT', 'ORGANISATION'], NEW.scope)
                 <= array_position(ARRAY['TEAM', 'DEPARTMENT', 'ORGANISATION'], was.scope) THEN
        NEW.expires_at := was.expires_at;
        NEW.warned_days := was.warned_days;
        NEW.grant_id := was.grant_id;
        RETURN NEW;
    END IF;
    IF NEW.granted_by IS NULL OR NEW.grant_id IS NOT NULL OR NOT control_center.role_privileged(NEW.role_id) THEN
        NEW.expires_at := COALESCE(NEW.expires_at, now() + control_center.role_term(NEW.role_id));
        RETURN NEW;
    END IF;
    PERFORM control_center.role_grant_ask('GRANT', NEW.employee_id, NEW.role_id, NEW.scope, NULL, NEW.granted_by, NULL);
    RETURN NULL;
END;
$$;
CREATE TRIGGER trg_employee_roles_approval BEFORE INSERT ON control_center.employee_roles
    FOR EACH ROW EXECUTE FUNCTION control_center.on_role_given();

-- Decided: given, or renewed, as asked; or not.
CREATE FUNCTION control_center.on_role_grant_decided() RETURNS trigger
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    waiting control_center.role_grants%ROWTYPE;
    result text;
BEGIN
    SELECT * INTO waiting FROM control_center.role_grants WHERE request_id = NEW.id AND resolved_at IS NULL FOR UPDATE;
    IF NOT FOUND THEN
        RETURN NULL;
    END IF;
    PERFORM control_center.lock_access();
    IF NEW.status <> 'APPROVED' THEN
        result := CASE NEW.status WHEN 'REJECTED' THEN 'REFUSED' ELSE 'WITHDRAWN' END;
    ELSIF waiting.kind = 'RENEW' THEN
        UPDATE control_center.employee_roles SET expires_at = now() + interval '90 days', warned_days = NULL
        WHERE id = waiting.assignment_id AND ended_at IS NULL;
        result := CASE WHEN FOUND THEN 'RENEWED' ELSE 'LAPSED' END;
    ELSIF EXISTS (SELECT 1 FROM control_center.employee_roles WHERE employee_id = waiting.employee_id
                                                                AND role_id = waiting.role_id AND ended_at IS NULL)
          OR NOT EXISTS (SELECT 1 FROM control_center.employees e
                         JOIN platform_admins a ON a.user_id = e.user_id AND a.deactivated_at IS NULL
                         JOIN control_center.roles r ON r.id = waiting.role_id AND r.active
                         WHERE e.id = waiting.employee_id AND e.status <> 'EXITED') THEN
        -- Held already, or nobody to give it to any more.
        result := 'LAPSED';
    ELSE
        INSERT INTO control_center.employee_roles (employee_id, role_id, scope, granted_by, grant_id)
        VALUES (waiting.employee_id, waiting.role_id, waiting.scope, waiting.granted_by, waiting.id);
        result := 'GIVEN';
    END IF;
    UPDATE control_center.role_grants SET outcome = result, resolved_at = now() WHERE id = waiting.id;
    PERFORM control_center.record_event('PRIVILEGED_ROLE_' || result, 'EMPLOYEE', waiting.employee_id::text, NULL,
        jsonb_build_object('role', (SELECT code FROM control_center.roles WHERE id = waiting.role_id),
                           'approval', NEW.number),
        'Decided in ' || NEW.number, NULL, NULL);
    RETURN NULL;
END;
$$;
CREATE TRIGGER trg_approval_requests_role_grant AFTER UPDATE OF status ON control_center.approval_requests
    FOR EACH ROW WHEN (OLD.status = 'PENDING' AND NEW.status <> 'PENDING')
    EXECUTE FUNCTION control_center.on_role_grant_decided();

-- Whoever may decide: holders of the permission; for a privileged role, the Super Admins only, whatever role is given
-- the permission. Never whoever asked, nor whoever a role is for.
CREATE OR REPLACE FUNCTION control_center.deciders_of(p_request uuid) RETURNS uuid[]
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT array_agg(DISTINCT d.id) FROM (
        SELECT e.id
        FROM control_center.approval_requests q
        JOIN control_center.role_permissions rp ON rp.permission_code = q.approver_permission
        JOIN control_center.roles r ON r.id = rp.role_id AND r.active AND NOT r.is_super
        JOIN control_center.employee_roles er ON er.role_id = r.id AND er.ended_at IS NULL
        JOIN control_center.employees e ON e.id = er.employee_id
        JOIN platform_admins a ON a.user_id = e.user_id AND a.deactivated_at IS NULL
        JOIN control_center.permissions p ON p.code = q.approver_permission
        WHERE q.id = p_request
          AND (er.scope = 'ORGANISATION'
               OR (p.scopable AND er.scope = 'DEPARTMENT' AND e.department_id = q.department_id)
               OR (p.scopable AND er.scope = 'TEAM' AND e.team_id = q.team_id))
          AND (e.id <> q.requested_by OR q.self_approval)
          AND q.approver_permission <> 'CC_PRIVILEGED_ROLE_APPROVE'
        UNION ALL
        SELECT e.id
        FROM control_center.approval_requests q
        JOIN control_center.employees e ON control_center.is_super(e.user_id)
        JOIN platform_admins a ON a.user_id = e.user_id AND a.deactivated_at IS NULL
        WHERE q.id = p_request AND e.id <> q.requested_by AND q.approver_permission = 'CC_PRIVILEGED_ROLE_APPROVE'
    ) d
    WHERE NOT control_center.approval_about(p_request, d.id);
$$;

-- A role waiting for you is not yours to decide.
CREATE OR REPLACE FUNCTION control_center.approval_access(p_request uuid) RETURNS text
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
       AND (request.requested_by <> me OR request.self_approval)
       AND NOT control_center.approval_about(p_request, me)
       AND (request.approver_permission <> 'CC_PRIVILEGED_ROLE_APPROVE' OR control_center.is_super(current_app_user_id())) THEN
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

-- Every 15 minutes: privileged roles get their 90 days (a role made privileged later, or held before this), their
-- holders and the Super Admins are told 14 and 3 days before the end, and a role past its end is taken away.
CREATE FUNCTION control_center.privileged_roles_due() RETURNS integer
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    item record;
    supers uuid[];
    ended integer := 0;
BEGIN
    PERFORM control_center.lock_access();
    UPDATE control_center.employee_roles er SET expires_at = now() + control_center.role_term(er.role_id)
    WHERE er.ended_at IS NULL AND er.expires_at IS NULL AND control_center.role_term(er.role_id) IS NOT NULL;
    -- No longer privileged: held until taken away, as any other role.
    UPDATE control_center.employee_roles er SET expires_at = NULL, warned_days = NULL
    WHERE er.ended_at IS NULL AND er.expires_at IS NOT NULL AND control_center.role_term(er.role_id) IS NULL;
    SELECT array_agg(e.id) INTO supers FROM control_center.employees e WHERE control_center.is_super(e.user_id);

    FOR item IN
        SELECT er.id, er.employee_id, er.expires_at, r.name, w.days
        FROM control_center.employee_roles er
        JOIN control_center.roles r ON r.id = er.role_id
        CROSS JOIN LATERAL (SELECT CASE WHEN er.expires_at <= now() + interval '3 days' THEN 3 ELSE 14 END AS days) w
        WHERE er.ended_at IS NULL AND er.expires_at > now() AND er.expires_at <= now() + interval '14 days'
          AND (er.warned_days IS NULL OR er.warned_days > w.days)
    LOOP
        UPDATE control_center.employee_roles SET warned_days = item.days WHERE id = item.id;
        PERFORM control_center.notify(array_append(supers, item.employee_id), NULL, 'ROLE_EXPIRING',
            format('%s for %s ends in %s days', item.name, control_center.employee_name(item.employee_id), item.days),
            'Renew it on the Roles page, with another Super Admin''s approval, or let it end.', '/platform/roles');
    END LOOP;

    FOR item IN
        SELECT er.id, er.employee_id, r.code, r.name
        FROM control_center.employee_roles er
        JOIN control_center.roles r ON r.id = er.role_id
        WHERE er.ended_at IS NULL AND er.expires_at <= now()
        FOR UPDATE OF er
    LOOP
        UPDATE control_center.employee_roles SET ended_at = now() WHERE id = item.id;
        PERFORM control_center.notify(array_append(supers, item.employee_id), NULL, 'ROLE_EXPIRED',
            format('%s for %s has ended', item.name, control_center.employee_name(item.employee_id)),
            'It was not renewed within its 90 days.', '/platform/roles');
        -- Nobody acts: the all-zero actor is the system.
        INSERT INTO control_center.audit_events (actor_id, action, entity_type, entity_id, department_id, previous_state,
                                                 reason)
        SELECT '00000000-0000-0000-0000-000000000000', 'PRIVILEGED_ROLE_EXPIRED', 'EMPLOYEE', item.employee_id::text,
               e.department_id, jsonb_build_object('role', item.code), 'Its 90 days ended without renewal'
        FROM control_center.employees e WHERE e.id = item.employee_id;
        ended := ended + 1;
    END LOOP;
    RETURN ended;
END;
$$;

-- For a Super Admin: privileged roles held for a time, soonest to end first, and those waiting for approval.
CREATE FUNCTION control_center.privileged_role_list() RETURNS TABLE(id uuid, employee_id uuid, employee_name text,
        role_code text, role_name text, scope text, granted_at timestamp with time zone,
        expires_at timestamp with time zone, waiting_kind text, waiting_approval_id uuid, waiting_approval text)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    IF NOT control_center.is_super(current_app_user_id()) THEN
        RETURN;
    END IF;
    RETURN QUERY
    SELECT er.id, e.id, control_center.employee_name(e.id), r.code, r.name, er.scope, er.granted_at, er.expires_at,
           g.kind, q.id, q.number
    FROM control_center.employee_roles er
    JOIN control_center.employees e ON e.id = er.employee_id
    JOIN control_center.roles r ON r.id = er.role_id
    LEFT JOIN control_center.role_grants g ON g.assignment_id = er.id AND g.resolved_at IS NULL
    LEFT JOIN control_center.approval_requests q ON q.id = g.request_id
    WHERE er.ended_at IS NULL AND er.expires_at IS NOT NULL
    UNION ALL
    SELECT NULL, e.id, control_center.employee_name(e.id), r.code, r.name, g.scope, NULL, NULL, g.kind, q.id, q.number
    FROM control_center.role_grants g
    JOIN control_center.employees e ON e.id = g.employee_id
    JOIN control_center.roles r ON r.id = g.role_id
    JOIN control_center.approval_requests q ON q.id = g.request_id
    WHERE g.resolved_at IS NULL AND g.kind = 'GRANT'
    ORDER BY 8 NULLS FIRST, 3, 5;
END;
$$;

-- Asks for a privileged role held for a time to be held for another 90 days from approval.
CREATE FUNCTION control_center.role_renew(p_assignment uuid, p_reason text, p_ip text, p_correlation text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    actor uuid := current_app_user_id();
    assignment control_center.employee_roles%ROWTYPE;
BEGIN
    IF NOT control_center.is_super(actor) THEN
        RETURN 'NOT_SUPER';
    END IF;
    SELECT * INTO assignment FROM control_center.employee_roles WHERE id = p_assignment;
    IF NOT FOUND OR assignment.ended_at IS NOT NULL OR assignment.expires_at IS NULL THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF (SELECT user_id FROM control_center.employees WHERE id = assignment.employee_id) = actor THEN
        RETURN 'OWN_ROLES';
    END IF;
    IF p_reason IS NULL OR length(btrim(p_reason)) NOT BETWEEN 1 AND 500 THEN
        RETURN 'REASON';
    END IF;
    IF control_center.role_grant_ask('RENEW', assignment.employee_id, assignment.role_id, assignment.scope,
                                     assignment.id, actor, p_reason) IS NULL THEN
        RETURN 'WAITING';
    END IF;
    RETURN 'OK';
END;
$$;

-- Roles held for 90 days from today, including those given before this.
UPDATE control_center.employee_roles er SET expires_at = now() + control_center.role_term(er.role_id)
WHERE er.ended_at IS NULL AND control_center.role_term(er.role_id) IS NOT NULL;

REVOKE ALL ON ALL FUNCTIONS IN SCHEMA control_center FROM PUBLIC;
GRANT EXECUTE ON FUNCTION control_center.privileged_roles_due() TO ${approle};
GRANT EXECUTE ON FUNCTION control_center.privileged_role_list() TO ${approle};
GRANT EXECUTE ON FUNCTION control_center.role_renew(uuid, text, text, text) TO ${approle};
