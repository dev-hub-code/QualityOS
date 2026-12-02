-- Notifications for ProductionOS's own people. See docs/CONTROL_CENTER_PLAN.md, slice 2c. Customers' notifications belong
-- to a tenant and stay where they are; these belong to an employee and live here, reached only through functions.
--
-- Triggers on the records themselves raise them, in the same transaction as the event: a notification exists exactly
-- when what it announces was committed, and no path that changes a task, a request, an escalation or someone's roles can
-- leave it out. Nobody is told about their own action.
--
-- Every notification is in the inbox. Each person chooses, type by type, whether it is also emailed; a job sends those.

CREATE TABLE control_center.notification_types (
    code text PRIMARY KEY,
    name text NOT NULL,
    description text NOT NULL,
    position integer NOT NULL UNIQUE
);
INSERT INTO control_center.notification_types (code, name, description, position) VALUES
    ('TASK_ASSIGNED', 'A task is given to me', 'Someone gives you a task.', 1),
    ('TASK_COMMENTED', 'A comment on my task', 'Someone comments on a task you started or have.', 2),
    ('TASK_MOVED', 'My task moves', 'Someone moves a task you started or have to another state.', 3),
    ('APPROVAL_REQUESTED', 'A request to decide', 'Someone asks for an approval that your roles decide.', 4),
    ('APPROVAL_DECIDED', 'My request is decided', 'A request you asked for is approved or rejected.', 5),
    ('ESCALATED', 'Something is escalated to me', 'An approval waited, or a task is late, and comes to you.', 6),
    ('ROLES_CHANGED', 'My roles change', 'Someone gives you a role or takes one away.', 7);

CREATE TABLE control_center.notifications (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    employee_id uuid NOT NULL REFERENCES control_center.employees (id),
    type text NOT NULL REFERENCES control_center.notification_types (code),
    title text NOT NULL,
    body text,
    link text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    read_at timestamp with time zone,
    email_status text NOT NULL,
    email_attempts integer DEFAULT 0 NOT NULL,
    email_next_attempt_at timestamp with time zone,
    CONSTRAINT ck_cc_notifications_email CHECK (email_status IN ('NONE', 'PENDING', 'SENT', 'SKIPPED', 'FAILED')),
    CONSTRAINT ck_cc_notifications_link CHECK (link IS NULL OR link LIKE '/platform/%'),
    CONSTRAINT ck_cc_notifications_title CHECK (length(title) BETWEEN 1 AND 300)
);
CREATE INDEX ix_cc_notifications_inbox ON control_center.notifications (employee_id, created_at DESC, id DESC);
CREATE INDEX ix_cc_notifications_unread ON control_center.notifications (employee_id) WHERE read_at IS NULL;
CREATE INDEX ix_cc_notifications_type ON control_center.notifications (type);
CREATE INDEX ix_cc_notifications_email ON control_center.notifications (email_next_attempt_at)
    WHERE email_status = 'PENDING';

-- Only a choice against email is kept; everything is emailed unless someone says otherwise.
CREATE TABLE control_center.notification_preferences (
    employee_id uuid NOT NULL REFERENCES control_center.employees (id),
    type text NOT NULL REFERENCES control_center.notification_types (code),
    email_enabled boolean NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    PRIMARY KEY (employee_id, type)
);
CREATE INDEX ix_cc_notification_preferences_type ON control_center.notification_preferences (type);

ALTER TABLE control_center.notification_types ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.notifications ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.notification_preferences ENABLE ROW LEVEL SECURITY;

-- Tells each recipient once, leaving out whoever acted, anyone who has left, and anyone with no account to read it with.
CREATE FUNCTION control_center.notify(p_recipients uuid[], p_actor uuid, p_type text, p_title text, p_body text, p_link text) RETURNS void
    LANGUAGE sql SECURITY DEFINER SET search_path TO 'public'
    AS $$
    INSERT INTO control_center.notifications (employee_id, type, title, body, link, email_status, email_next_attempt_at)
    SELECT e.id, p_type, left(p_title, 300), left(p_body, 1000), p_link,
           CASE WHEN COALESCE(pr.email_enabled, true) THEN 'PENDING' ELSE 'NONE' END,
           CASE WHEN COALESCE(pr.email_enabled, true) THEN now() END
    FROM (SELECT DISTINCT r FROM unnest(p_recipients) r WHERE r IS NOT NULL) recipient
    JOIN control_center.employees e ON e.id = recipient.r AND e.status <> 'EXITED' AND e.user_id IS NOT NULL
    LEFT JOIN control_center.notification_preferences pr ON pr.employee_id = e.id AND pr.type = p_type
    WHERE e.id IS DISTINCT FROM p_actor;
$$;

-- Whoever started a task and whoever has it now.
CREATE FUNCTION control_center.task_people_of(p_task uuid) RETURNS uuid[]
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT array_agg(DISTINCT p) FROM (
        SELECT created_by AS p FROM control_center.tasks WHERE id = p_task
        UNION ALL
        SELECT employee_id FROM control_center.task_assignments WHERE task_id = p_task AND ended_at IS NULL
    ) people;
$$;

-- Everyone whose roles decide a request: they hold its permission, through a role that is not Super Admin's (which holds
-- everything and would be told of every request), over the whole organisation or the request's department or team.
CREATE FUNCTION control_center.deciders_of(p_request uuid) RETURNS uuid[]
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT array_agg(DISTINCT e.id)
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
      AND (e.id <> q.requested_by OR q.self_approval);
$$;

CREATE FUNCTION control_center.on_task_assigned() RETURNS trigger
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    task control_center.tasks%ROWTYPE;
BEGIN
    SELECT * INTO task FROM control_center.tasks WHERE id = NEW.task_id;
    PERFORM control_center.notify(ARRAY[NEW.employee_id], NEW.assigned_by, 'TASK_ASSIGNED',
        task.number || ' was given to you', task.title, '/platform/tasks/' || task.id);
    RETURN NULL;
END;
$$;
CREATE TRIGGER trg_task_assignments_notify AFTER INSERT ON control_center.task_assignments
    FOR EACH ROW EXECUTE FUNCTION control_center.on_task_assigned();

CREATE FUNCTION control_center.on_task_commented() RETURNS trigger
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    task control_center.tasks%ROWTYPE;
BEGIN
    SELECT * INTO task FROM control_center.tasks WHERE id = NEW.task_id;
    PERFORM control_center.notify(control_center.task_people_of(task.id), NEW.author_id, 'TASK_COMMENTED',
        control_center.employee_name(NEW.author_id) || ' commented on ' || task.number, NEW.body,
        '/platform/tasks/' || task.id);
    RETURN NULL;
END;
$$;
CREATE TRIGGER trg_task_comments_notify AFTER INSERT ON control_center.task_comments
    FOR EACH ROW EXECUTE FUNCTION control_center.on_task_commented();

CREATE FUNCTION control_center.on_task_moved() RETURNS trigger
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    task control_center.tasks%ROWTYPE;
BEGIN
    SELECT * INTO task FROM control_center.tasks WHERE id = NEW.task_id;
    PERFORM control_center.notify(control_center.task_people_of(task.id), NEW.actor_id, 'TASK_MOVED',
        task.number || ' moved to ' || COALESCE(NEW.after ->> 'state', 'another state'), task.title,
        '/platform/tasks/' || task.id);
    RETURN NULL;
END;
$$;
CREATE TRIGGER trg_task_activity_notify AFTER INSERT ON control_center.task_activity
    FOR EACH ROW WHEN (NEW.kind = 'MOVED') EXECUTE FUNCTION control_center.on_task_moved();

CREATE FUNCTION control_center.on_approval_requested() RETURNS trigger
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    PERFORM control_center.notify(control_center.deciders_of(NEW.id), NEW.requested_by, 'APPROVAL_REQUESTED',
        control_center.employee_name(NEW.requested_by) || ' asks for approval: ' || NEW.number, NEW.title,
        '/platform/approvals/' || NEW.id);
    RETURN NULL;
END;
$$;
CREATE TRIGGER trg_approval_requests_notify_new AFTER INSERT ON control_center.approval_requests
    FOR EACH ROW EXECUTE FUNCTION control_center.on_approval_requested();

-- Whoever decided last is the one acting.
CREATE FUNCTION control_center.on_approval_decided() RETURNS trigger
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    last control_center.approval_actions%ROWTYPE;
BEGIN
    SELECT * INTO last FROM control_center.approval_actions WHERE request_id = NEW.id ORDER BY id DESC LIMIT 1;
    PERFORM control_center.notify(ARRAY[NEW.requested_by], last.actor_id, 'APPROVAL_DECIDED',
        NEW.number || ' was ' || lower(NEW.status), COALESCE(NEW.title || CASE WHEN last.note IS NULL THEN '' ELSE ': ' || last.note END, NEW.title),
        '/platform/approvals/' || NEW.id);
    RETURN NULL;
END;
$$;
CREATE TRIGGER trg_approval_requests_notify_decided AFTER UPDATE OF status ON control_center.approval_requests
    FOR EACH ROW WHEN (OLD.status = 'PENDING' AND NEW.status IN ('APPROVED', 'REJECTED'))
    EXECUTE FUNCTION control_center.on_approval_decided();

CREATE FUNCTION control_center.on_escalated() RETURNS trigger
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    number text;
    title text;
    link text;
BEGIN
    IF NEW.request_id IS NOT NULL THEN
        SELECT r.number, r.title, '/platform/approvals/' || r.id INTO number, title, link
        FROM control_center.approval_requests r WHERE r.id = NEW.request_id;
        title := number || ' has waited too long for a decision: ' || title;
    ELSE
        SELECT t.number, t.title, '/platform/tasks/' || t.id INTO number, title, link
        FROM control_center.tasks t WHERE t.id = NEW.task_id;
        title := number || ' is late: ' || title;
    END IF;
    PERFORM control_center.notify(ARRAY[NEW.escalated_to], NULL, 'ESCALATED', 'Escalated to you: ' || title,
        CASE WHEN NEW.waiting_on IS NULL THEN 'Nobody has it.'
             ELSE 'It is with ' || control_center.employee_name(NEW.waiting_on) || '.' END,
        link);
    RETURN NULL;
END;
$$;
CREATE TRIGGER trg_escalations_notify AFTER INSERT ON control_center.escalations
    FOR EACH ROW EXECUTE FUNCTION control_center.on_escalated();

-- One notice for every change made in one go, however many roles it gave or ended.
CREATE FUNCTION control_center.on_roles_changed() RETURNS trigger
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    -- A user, not an employee.
    actor uuid := CASE WHEN TG_OP = 'INSERT' THEN NEW.granted_by ELSE NEW.ended_by END;
BEGIN
    IF NOT EXISTS (SELECT 1 FROM control_center.notifications
                   WHERE employee_id = NEW.employee_id AND type = 'ROLES_CHANGED' AND created_at = now()) THEN
        PERFORM control_center.notify(ARRAY[NEW.employee_id],
            (SELECT id FROM control_center.employees WHERE user_id = actor), 'ROLES_CHANGED',
            'Your Control Center roles changed',
            'Your roles are now: ' || COALESCE((SELECT string_agg(r.name, ', ' ORDER BY r.name)
                FROM control_center.employee_roles er JOIN control_center.roles r ON r.id = er.role_id
                WHERE er.employee_id = NEW.employee_id AND er.ended_at IS NULL), 'none') || '.',
            '/platform/inbox');
    END IF;
    RETURN NULL;
END;
$$;
-- At commit, so the notice lists the roles as they end up, not as they were halfway through the change.
CREATE CONSTRAINT TRIGGER trg_employee_roles_notify_given AFTER INSERT ON control_center.employee_roles
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION control_center.on_roles_changed();
CREATE CONSTRAINT TRIGGER trg_employee_roles_notify_ended AFTER UPDATE OF ended_at ON control_center.employee_roles
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (OLD.ended_at IS NULL AND NEW.ended_at IS NOT NULL)
    EXECUTE FUNCTION control_center.on_roles_changed();

-- The caller's own inbox. Being an operator is all it needs: it is only ever their own.
CREATE FUNCTION control_center.notification_page(p_unread boolean, p_limit integer, p_offset integer) RETURNS TABLE(id uuid, type text, title text, body text, link text, created_at timestamp with time zone, read boolean, total bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM require_platform_admin();
    RETURN QUERY
    SELECT n.id, n.type, n.title, n.body, n.link, n.created_at, n.read_at IS NOT NULL, count(*) OVER ()
    FROM control_center.notifications n
    WHERE n.employee_id = control_center.my_employee() AND (NOT COALESCE(p_unread, false) OR n.read_at IS NULL)
    ORDER BY n.created_at DESC, n.id DESC
    LIMIT p_limit OFFSET p_offset;
END;
$$;

CREATE FUNCTION control_center.notification_unread() RETURNS bigint
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    PERFORM require_platform_admin();
    RETURN (SELECT count(*) FROM control_center.notifications
            WHERE employee_id = control_center.my_employee() AND read_at IS NULL);
END;
$$;

-- One notification, or every one when p_id is null.
CREATE FUNCTION control_center.notification_read(p_id uuid) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    PERFORM require_platform_admin();
    UPDATE control_center.notifications SET read_at = now()
    WHERE employee_id = control_center.my_employee() AND read_at IS NULL AND (p_id IS NULL OR id = p_id);
    IF p_id IS NOT NULL AND NOT EXISTS (SELECT 1 FROM control_center.notifications
                                        WHERE id = p_id AND employee_id = control_center.my_employee()) THEN
        RETURN 'NOT_FOUND';
    END IF;
    RETURN 'OK';
END;
$$;

CREATE FUNCTION control_center.notification_preferences() RETURNS TABLE(type text, name text, description text, email_enabled boolean)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM require_platform_admin();
    RETURN QUERY
    SELECT t.code, t.name, t.description, COALESCE(p.email_enabled, true)
    FROM control_center.notification_types t
    LEFT JOIN control_center.notification_preferences p ON p.type = t.code AND p.employee_id = control_center.my_employee()
    ORDER BY t.position;
END;
$$;

CREATE FUNCTION control_center.notification_preference_set(p_type text, p_email boolean) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.my_employee();
BEGIN
    PERFORM require_platform_admin();
    IF me IS NULL THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM control_center.notification_types WHERE code = p_type) THEN
        RETURN 'UNKNOWN_TYPE';
    END IF;
    INSERT INTO control_center.notification_preferences (employee_id, type, email_enabled)
    VALUES (me, p_type, p_email)
    ON CONFLICT (employee_id, type) DO UPDATE SET email_enabled = EXCLUDED.email_enabled, updated_at = now();
    RETURN 'OK';
END;
$$;

-- For the email job, which has no user. Takes up to p_limit due emails and holds them for ten minutes, so two instances
-- never send one twice. The address is read now, and is empty for anyone who has since lost access or left: skip it.
CREATE FUNCTION control_center.notification_emails_due(p_limit integer) RETURNS TABLE(id uuid, email text, full_name text, title text, body text, link text)
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    RETURN QUERY
    WITH due AS (
        SELECT n.id FROM control_center.notifications n
        WHERE n.email_status = 'PENDING' AND n.email_next_attempt_at <= now()
        ORDER BY n.email_next_attempt_at
        LIMIT p_limit
        FOR UPDATE SKIP LOCKED
    ), held AS (
        UPDATE control_center.notifications n SET email_next_attempt_at = now() + INTERVAL '10 minutes'
        FROM due WHERE n.id = due.id
        RETURNING n.*
    )
    SELECT h.id, CASE WHEN a.user_id IS NOT NULL AND e.status <> 'EXITED' THEN u.email END,
           control_center.employee_name(h.employee_id), h.title, h.body, h.link
    FROM held h
    JOIN control_center.employees e ON e.id = h.employee_id
    LEFT JOIN users u ON u.id = e.user_id
    LEFT JOIN platform_admins a ON a.user_id = e.user_id AND a.deactivated_at IS NULL;
END;
$$;

-- SENT, SKIPPED (nobody to send to any more), or FAILED: tried again after 5, 30 and 120 minutes, then given up.
CREATE FUNCTION control_center.notification_email_result(p_id uuid, p_outcome text) RETURNS void
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    IF p_outcome IN ('SENT', 'SKIPPED') THEN
        UPDATE control_center.notifications SET email_status = p_outcome, email_next_attempt_at = NULL,
            email_attempts = email_attempts + CASE WHEN p_outcome = 'SENT' THEN 1 ELSE 0 END
        WHERE id = p_id AND email_status = 'PENDING';
    ELSIF p_outcome = 'FAILED' THEN
        UPDATE control_center.notifications SET email_attempts = email_attempts + 1,
            email_status = CASE WHEN email_attempts + 1 >= 4 THEN 'FAILED' ELSE 'PENDING' END,
            email_next_attempt_at = CASE email_attempts + 1 WHEN 1 THEN now() + INTERVAL '5 minutes'
                                                            WHEN 2 THEN now() + INTERVAL '30 minutes'
                                                            WHEN 3 THEN now() + INTERVAL '120 minutes' END
        WHERE id = p_id AND email_status = 'PENDING';
    ELSE
        RAISE EXCEPTION 'unknown outcome %', p_outcome;
    END IF;
END;
$$;

REVOKE ALL ON ALL FUNCTIONS IN SCHEMA control_center FROM PUBLIC;
GRANT EXECUTE ON FUNCTION
    control_center.notification_page(boolean, integer, integer), control_center.notification_unread(),
    control_center.notification_read(uuid), control_center.notification_preferences(),
    control_center.notification_preference_set(text, boolean), control_center.notification_emails_due(integer),
    control_center.notification_email_result(uuid, text)
TO ${approle};
