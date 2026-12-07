-- Phase 4, SLA automation. A ticket warns before it misses a target, and a missed one is escalated like a late task.
-- An escalation nobody marks seen goes up a level, at most three. A task reminds whoever has it the day before it is due
-- and on the day. The jobs that already run (support service levels every five minutes, escalations every fifteen) do
-- the new work, so no job is added.

INSERT INTO control_center.notification_types (code, name, description, position) VALUES
    ('TICKET_SLA_AT_RISK', 'A ticket is close to missing its target',
     'A ticket you have, or nobody has, has used most of its time to respond or resolve.', 29),
    ('TASK_DUE_SOON', 'My task is due', 'A task you have is due tomorrow, or today.', 30);

-- Support's thresholds, per priority, beside its targets. Escalating after a miss counts working minutes; escalating
-- again counts hours on the clock, as escalation rules do. Empty means never.
ALTER TABLE control_center.sla_policies
    ADD COLUMN warn_percent integer NOT NULL DEFAULT 75 CHECK (warn_percent BETWEEN 50 AND 95),
    ADD COLUMN escalate_after_minutes integer DEFAULT 0 CHECK (escalate_after_minutes BETWEEN 0 AND 27000),
    ADD COLUMN escalate_again_hours integer DEFAULT 24 CHECK (escalate_again_hours BETWEEN 1 AND 720);

ALTER TABLE control_center.ticket_sla
    ADD COLUMN first_response_warned_at timestamp with time zone,
    ADD COLUMN resolution_warned_at timestamp with time zone;

-- Approvals and tasks: how long an escalation may wait to be seen before it goes up. Empty, as before, means never.
ALTER TABLE control_center.escalation_rules
    ADD COLUMN again_after_hours integer CHECK (again_after_hours BETWEEN 1 AND 720);

-- Tickets join escalations, and an escalation may continue an earlier one, a level up. A ticket's escalation has no
-- rule: its thresholds are its priority's.
ALTER TABLE control_center.escalations
    ADD COLUMN ticket_id uuid REFERENCES public.support_tickets (id) ON DELETE CASCADE,
    ADD COLUMN level integer NOT NULL DEFAULT 1 CHECK (level BETWEEN 1 AND 3),
    ADD COLUMN previous_id uuid REFERENCES control_center.escalations (id),
    ALTER COLUMN rule_id DROP NOT NULL,
    DROP CONSTRAINT ck_escalations_subject,
    ADD CONSTRAINT ck_escalations_subject CHECK (num_nonnulls(request_id, task_id, ticket_id) = 1),
    ADD CONSTRAINT ck_escalations_rule CHECK (rule_id IS NOT NULL OR ticket_id IS NOT NULL),
    ADD CONSTRAINT ck_escalations_level CHECK ((level = 1) = (previous_id IS NULL));
DROP INDEX control_center.uq_escalations_request;
DROP INDEX control_center.uq_escalations_task;
CREATE UNIQUE INDEX uq_escalations_request ON control_center.escalations (request_id, rule_id, level) WHERE request_id IS NOT NULL;
CREATE UNIQUE INDEX uq_escalations_task ON control_center.escalations (task_id, rule_id, level) WHERE task_id IS NOT NULL;
CREATE UNIQUE INDEX uq_escalations_ticket ON control_center.escalations (ticket_id, level) WHERE ticket_id IS NOT NULL;
CREATE UNIQUE INDEX uq_escalations_previous ON control_center.escalations (previous_id) WHERE previous_id IS NOT NULL;

ALTER TABLE control_center.ticket_activity DROP CONSTRAINT ck_cc_ticket_activity_kind,
    ADD CONSTRAINT ck_cc_ticket_activity_kind CHECK (kind IN ('TRIAGED', 'ASSIGNED', 'UNASSIGNED', 'FIRST_RESPONSE_BREACHED',
        'RESOLUTION_BREACHED', 'FIRST_RESPONSE_AT_RISK', 'RESOLUTION_AT_RISK'));

-- Reminders sent, so each is sent once for each due day a task has had.
CREATE TABLE control_center.task_reminders (
    task_id uuid NOT NULL REFERENCES control_center.tasks (id) ON DELETE CASCADE,
    due_on date NOT NULL,
    kind text NOT NULL CHECK (kind IN ('DAY_BEFORE', 'DUE_DAY')),
    sent_at timestamp with time zone NOT NULL DEFAULT now(),
    PRIMARY KEY (task_id, due_on, kind)
);
ALTER TABLE control_center.task_reminders ENABLE ROW LEVEL SECURITY;

-- Tickets that existed before are not warned at once about time already used.
UPDATE control_center.ticket_sla SET
    first_response_warned_at = CASE WHEN first_responded_at IS NULL AND first_response_due IS NOT NULL THEN now() END,
    resolution_warned_at = CASE WHEN resolved_at IS NULL THEN now() END;

-- Warns once per target, when the working time left is no more than the priority's share of it. Told: whoever has
-- the ticket, or, when nobody does, everyone who gives tickets out.
CREATE FUNCTION control_center.sla_warnings_due() RETURNS integer
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    near record;
    warned integer := 0;
    leads uuid[] := COALESCE(control_center.holders_of('CC_TICKET_ASSIGN'), '{}');
BEGIN
    FOR near IN
        SELECT s.ticket_id, d.number, t.subject, a.employee_id AS holder,
               s.first_response_due IS NOT NULL AND s.first_responded_at IS NULL AND s.first_response_warned_at IS NULL
                   AND s.first_response_breached_at IS NULL AND s.first_response_due > now()
                   AND control_center.business_minutes(now(), s.first_response_due)
                       <= ceil(s.first_response_minutes * (100 - p.warn_percent) / 100.0) AS first,
               s.paused_since IS NULL AND s.resolution_warned_at IS NULL AND s.resolution_breached_at IS NULL
                   AND s.resolution_due > now()
                   AND control_center.business_minutes(now(), s.resolution_due)
                       <= ceil(s.resolution_minutes * (100 - p.warn_percent) / 100.0) AS resolution
        FROM control_center.ticket_sla s
        JOIN support_tickets t ON t.id = s.ticket_id AND t.status NOT IN ('RESOLVED', 'CLOSED')
        JOIN control_center.ticket_details d ON d.ticket_id = s.ticket_id
        JOIN control_center.sla_policies p ON p.priority = d.priority
        LEFT JOIN control_center.ticket_assignments a ON a.ticket_id = s.ticket_id AND a.ended_at IS NULL
        WHERE s.resolved_at IS NULL
          AND ((s.first_response_warned_at IS NULL AND s.first_responded_at IS NULL AND s.first_response_due > now())
               OR (s.resolution_warned_at IS NULL AND s.paused_since IS NULL AND s.resolution_due > now()))
        FOR UPDATE OF s SKIP LOCKED
    LOOP
        IF near.first THEN
            UPDATE control_center.ticket_sla SET first_response_warned_at = now() WHERE ticket_id = near.ticket_id;
            INSERT INTO control_center.ticket_activity (ticket_id, kind) VALUES (near.ticket_id, 'FIRST_RESPONSE_AT_RISK');
            PERFORM control_center.notify(CASE WHEN near.holder IS NULL THEN leads ELSE ARRAY[near.holder] END, NULL,
                'TICKET_SLA_AT_RISK', near.number || ' is close to missing its first response time', near.subject,
                '/platform/support/tickets/' || near.ticket_id);
            warned := warned + 1;
        END IF;
        IF near.resolution THEN
            UPDATE control_center.ticket_sla SET resolution_warned_at = now() WHERE ticket_id = near.ticket_id;
            INSERT INTO control_center.ticket_activity (ticket_id, kind) VALUES (near.ticket_id, 'RESOLUTION_AT_RISK');
            PERFORM control_center.notify(CASE WHEN near.holder IS NULL THEN leads ELSE ARRAY[near.holder] END, NULL,
                'TICKET_SLA_AT_RISK', near.number || ' is close to missing its resolution time', near.subject,
                '/platform/support/tickets/' || near.ticket_id);
            warned := warned + 1;
        END IF;
    END LOOP;
    RETURN warned;
END;
$$;

-- A priority change sets new targets: their warnings are owed again.
CREATE FUNCTION control_center.on_sla_retimed() RETURNS trigger
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    IF NEW.first_response_due IS DISTINCT FROM OLD.first_response_due THEN
        NEW.first_response_warned_at := NULL;
    END IF;
    IF NEW.resolution_due IS DISTINCT FROM OLD.resolution_due AND NEW.resolution_minutes IS DISTINCT FROM OLD.resolution_minutes THEN
        NEW.resolution_warned_at := NULL;
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER sla_retimed BEFORE UPDATE OF first_response_due, resolution_due ON control_center.ticket_sla
    FOR EACH ROW EXECUTE FUNCTION control_center.on_sla_retimed();

-- Kept as the support job's one call: it now warns as well as records misses.
CREATE OR REPLACE FUNCTION control_center.sla_breaches_due() RETURNS integer
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    late record;
    missed integer := 0;
    leads uuid[] := control_center.holders_of('CC_TICKET_ASSIGN');
BEGIN
    FOR late IN
        SELECT s.ticket_id, d.number, t.subject, a.employee_id AS holder,
               s.first_response_due IS NOT NULL AND s.first_responded_at IS NULL AND s.first_response_breached_at IS NULL
                   AND s.first_response_due <= now() AS first,
               s.paused_since IS NULL AND s.resolution_breached_at IS NULL AND s.resolution_due <= now() AS resolution
        FROM control_center.ticket_sla s
        JOIN support_tickets t ON t.id = s.ticket_id
        JOIN control_center.ticket_details d ON d.ticket_id = s.ticket_id
        LEFT JOIN control_center.ticket_assignments a ON a.ticket_id = s.ticket_id AND a.ended_at IS NULL
        WHERE s.resolved_at IS NULL
          AND ((s.first_response_due IS NOT NULL AND s.first_responded_at IS NULL AND s.first_response_breached_at IS NULL
                AND s.first_response_due <= now())
               OR (s.paused_since IS NULL AND s.resolution_breached_at IS NULL AND s.resolution_due <= now()))
        FOR UPDATE OF s SKIP LOCKED
    LOOP
        IF late.first THEN
            UPDATE control_center.ticket_sla SET first_response_breached_at = now() WHERE ticket_id = late.ticket_id;
            INSERT INTO control_center.ticket_activity (ticket_id, kind) VALUES (late.ticket_id, 'FIRST_RESPONSE_BREACHED');
            PERFORM control_center.notify(array_append(COALESCE(leads, '{}'), late.holder), NULL, 'TICKET_SLA_BREACHED',
                late.number || ' missed its first response time', late.subject, '/platform/support/tickets/' || late.ticket_id);
            missed := missed + 1;
        END IF;
        IF late.resolution THEN
            UPDATE control_center.ticket_sla SET resolution_breached_at = now() WHERE ticket_id = late.ticket_id;
            INSERT INTO control_center.ticket_activity (ticket_id, kind) VALUES (late.ticket_id, 'RESOLUTION_BREACHED');
            PERFORM control_center.notify(array_append(COALESCE(leads, '{}'), late.holder), NULL, 'TICKET_SLA_BREACHED',
                late.number || ' missed its resolution time', late.subject, '/platform/support/tickets/' || late.ticket_id);
            missed := missed + 1;
        END IF;
    END LOOP;
    RETURN missed + control_center.sla_warnings_due();
END;
$$;

-- Reminds whoever has an unfinished task (or whoever started it, when nobody has it) from 9:00 India time the day
-- before it is due and on the day. A task given a new due day is reminded again.
-- The moment is a parameter so that a test can be at 9:00 whenever it runs.
CREATE FUNCTION control_center.task_reminders_due(p_now timestamp with time zone DEFAULT now()) RETURNS integer
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    here timestamp := p_now AT TIME ZONE 'Asia/Kolkata';
    today date := (p_now AT TIME ZONE 'Asia/Kolkata')::date;
    due record;
    sent integer := 0;
BEGIN
    IF here::time < time '09:00' THEN
        RETURN 0;
    END IF;
    FOR due IN
        SELECT t.id, t.number, t.title, t.due_on, CASE WHEN t.due_on = today THEN 'DUE_DAY' ELSE 'DAY_BEFORE' END AS kind,
               COALESCE((SELECT array_agg(a.employee_id) FROM control_center.task_assignments a
                         WHERE a.task_id = t.id AND a.ended_at IS NULL), ARRAY[t.created_by]) AS people
        FROM control_center.tasks t
        JOIN control_center.workflow_states s ON s.id = t.state_id AND s.category IN ('OPEN', 'ACTIVE')
        WHERE t.due_on IN (today, today + 1)
          AND NOT EXISTS (SELECT 1 FROM control_center.task_reminders r WHERE r.task_id = t.id AND r.due_on = t.due_on
                          AND r.kind = CASE WHEN t.due_on = today THEN 'DUE_DAY' ELSE 'DAY_BEFORE' END)
    LOOP
        INSERT INTO control_center.task_reminders (task_id, due_on, kind) VALUES (due.id, due.due_on, due.kind)
        ON CONFLICT DO NOTHING;
        IF FOUND THEN
            PERFORM control_center.notify(due.people, NULL, 'TASK_DUE_SOON',
                due.number || CASE WHEN due.kind = 'DUE_DAY' THEN ' is due today: ' ELSE ' is due tomorrow: ' END || due.title,
                NULL, '/platform/tasks/' || due.id);
            sent := sent + 1;
        END IF;
    END LOOP;
    RETURN sent;
END;
$$;

-- Kept as the escalation job's one call. Approvals and late tasks as before; then missed tickets; then anything not
-- seen in time goes a level up, to the manager of whoever it went to, or their department's head; then task reminders.
CREATE OR REPLACE FUNCTION control_center.escalate_due() RETURNS integer
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public' SET jit TO 'off'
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
    added := added + more;

    -- Missed tickets, still open, the priority's working minutes after their first miss.
    INSERT INTO control_center.escalations (ticket_id, waiting_on, escalated_to)
    SELECT s.ticket_id, a.employee_id, CASE WHEN a.employee_id IS NOT NULL THEN control_center.escalation_target(a.employee_id, NULL) END
    FROM control_center.ticket_sla s
    JOIN support_tickets t ON t.id = s.ticket_id AND t.status NOT IN ('RESOLVED', 'CLOSED')
    JOIN control_center.ticket_details d ON d.ticket_id = s.ticket_id
    JOIN control_center.sla_policies p ON p.priority = d.priority AND p.escalate_after_minutes IS NOT NULL
    LEFT JOIN control_center.ticket_assignments a ON a.ticket_id = s.ticket_id AND a.ended_at IS NULL
    WHERE s.resolved_at IS NULL
      AND COALESCE(s.first_response_breached_at, s.resolution_breached_at) IS NOT NULL
      -- At once means at the miss, even out of hours; otherwise in working minutes after it.
      AND CASE WHEN p.escalate_after_minutes = 0 THEN LEAST(s.first_response_breached_at, s.resolution_breached_at)
               ELSE control_center.business_add(LEAST(s.first_response_breached_at, s.resolution_breached_at),
                                                p.escalate_after_minutes) END <= now()
    ON CONFLICT DO NOTHING;
    GET DIAGNOSTICS more = ROW_COUNT;
    added := added + more;

    -- A level up: not seen in time, still waiting, and someone above to take it.
    INSERT INTO control_center.escalations (rule_id, request_id, task_id, ticket_id, level, previous_id, waiting_on, escalated_to)
    SELECT x.rule_id, x.request_id, x.task_id, x.ticket_id, x.level + 1, x.id, x.waiting_on, up.target
    FROM control_center.escalations x
    LEFT JOIN control_center.escalation_rules rule ON rule.id = x.rule_id
    LEFT JOIN control_center.ticket_details d ON d.ticket_id = x.ticket_id
    LEFT JOIN control_center.sla_policies p ON p.priority = d.priority
    CROSS JOIN LATERAL (SELECT control_center.escalation_target(x.escalated_to, NULL) AS target) up
    WHERE x.acknowledged_at IS NULL AND x.escalated_to IS NOT NULL AND x.level < 3
      AND COALESCE(rule.active, true)
      AND x.escalated_at + make_interval(hours => COALESCE(rule.again_after_hours, p.escalate_again_hours)) <= now()
      AND up.target IS NOT NULL AND up.target IS DISTINCT FROM x.waiting_on
      AND NOT EXISTS (SELECT 1 FROM control_center.escalations n WHERE n.previous_id = x.id)
      AND (x.request_id IS NULL OR EXISTS (SELECT 1 FROM control_center.approval_requests r
                                           WHERE r.id = x.request_id AND r.status = 'PENDING'))
      AND (x.task_id IS NULL OR EXISTS (SELECT 1 FROM control_center.tasks t
                                        JOIN control_center.workflow_states s ON s.id = t.state_id
                                        WHERE t.id = x.task_id AND s.category IN ('OPEN', 'ACTIVE')))
      AND (x.ticket_id IS NULL OR EXISTS (SELECT 1 FROM support_tickets t
                                          WHERE t.id = x.ticket_id AND t.status NOT IN ('RESOLVED', 'CLOSED')))
    ON CONFLICT DO NOTHING;
    GET DIAGNOSTICS more = ROW_COUNT;
    added := added + more;

    RETURN added + control_center.task_reminders_due();
END;
$$;

CREATE OR REPLACE FUNCTION control_center.on_escalated() RETURNS trigger
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    number text;
    title text;
    link text;
    body text;
BEGIN
    IF NEW.request_id IS NOT NULL THEN
        SELECT r.number, r.title, '/platform/approvals/' || r.id INTO number, title, link
        FROM control_center.approval_requests r WHERE r.id = NEW.request_id;
        title := number || ' has waited too long for a decision: ' || title;
    ELSIF NEW.task_id IS NOT NULL THEN
        SELECT t.number, t.title, '/platform/tasks/' || t.id INTO number, title, link
        FROM control_center.tasks t WHERE t.id = NEW.task_id;
        title := number || ' is late: ' || title;
    ELSE
        SELECT d.number, t.subject, '/platform/support/tickets/' || t.id INTO number, title, link
        FROM support_tickets t JOIN control_center.ticket_details d ON d.ticket_id = t.id WHERE t.id = NEW.ticket_id;
        title := number || ' missed its service level: ' || title;
    END IF;
    body := CASE WHEN NEW.waiting_on IS NULL THEN 'Nobody has it.'
                 ELSE 'It is with ' || control_center.employee_name(NEW.waiting_on) || '.' END;
    IF NEW.previous_id IS NOT NULL THEN
        body := body || ' ' || (SELECT control_center.employee_name(p.escalated_to) FROM control_center.escalations p
                                WHERE p.id = NEW.previous_id) || ' did not mark it seen in time.';
    END IF;
    PERFORM control_center.notify(ARRAY[NEW.escalated_to], NULL, 'ESCALATED', 'Escalated to you: ' || title, body, link);
    RETURN NULL;
END;
$$;

DROP FUNCTION control_center.escalation_page(text, boolean, integer, integer);
CREATE FUNCTION control_center.escalation_page(p_view text, p_open boolean, p_limit integer, p_offset integer)
    RETURNS TABLE(id uuid, subject text, request_id uuid, task_id uuid, ticket_id uuid, number text, title text,
        level integer, waiting_on_name text, escalated_to_name text, escalated_at timestamp with time zone,
        acknowledged_at timestamp with time zone, acknowledged_by_name text, may_acknowledge boolean, total bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public' SET jit TO 'off'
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
    SELECT x.id, CASE WHEN x.request_id IS NOT NULL THEN 'APPROVAL' WHEN x.task_id IS NOT NULL THEN 'TASK' ELSE 'TICKET' END,
           x.request_id, x.task_id, x.ticket_id, COALESCE(r.number, t.number, d.number),
           COALESCE(r.title, t.title, k.subject), x.level, control_center.employee_name(x.waiting_on),
           control_center.employee_name(x.escalated_to), x.escalated_at, x.acknowledged_at,
           control_center.employee_name(x.acknowledged_by), x.escalated_to = me AND x.acknowledged_at IS NULL,
           count(*) OVER ()
    FROM control_center.escalations x
    LEFT JOIN control_center.approval_requests r ON r.id = x.request_id
    LEFT JOIN control_center.tasks t ON t.id = x.task_id
    LEFT JOIN support_tickets k ON k.id = x.ticket_id
    LEFT JOIN control_center.ticket_details d ON d.ticket_id = x.ticket_id
    WHERE (p_view = 'ALL' OR x.escalated_to = me)
      AND (NOT COALESCE(p_open, false) OR x.acknowledged_at IS NULL)
    ORDER BY x.escalated_at DESC, x.id DESC
    LIMIT p_limit OFFSET p_offset;
END;
$$;

DROP FUNCTION control_center.sla_policy_list();
CREATE FUNCTION control_center.sla_policy_list()
    RETURNS TABLE(priority text, first_response_minutes integer, resolution_minutes integer, warn_percent integer,
        escalate_after_minutes integer, escalate_again_hours integer, version bigint, updated_at timestamp with time zone)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM control_center.require('PLATFORM_SUPPORT_VIEW');
    RETURN QUERY
    SELECT p.priority, p.first_response_minutes, p.resolution_minutes, p.warn_percent, p.escalate_after_minutes,
           p.escalate_again_hours, p.version, p.updated_at
    FROM control_center.sla_policies p
    ORDER BY array_position(ARRAY['URGENT', 'HIGH', 'MEDIUM', 'LOW'], p.priority);
END;
$$;

DROP FUNCTION control_center.sla_policy_save(text, bigint, integer, integer, text, text, text);
CREATE FUNCTION control_center.sla_policy_save(p_priority text, p_version bigint, p_first integer, p_resolution integer,
        p_warn integer, p_escalate_after integer, p_escalate_again integer, p_reason text, p_ip text, p_correlation text)
    RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    policy control_center.sla_policies%ROWTYPE;
BEGIN
    PERFORM control_center.require('CC_SLA_MANAGE');
    SELECT * INTO policy FROM control_center.sla_policies WHERE priority = p_priority FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF policy.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    IF p_first IS NULL OR p_resolution IS NULL OR p_first NOT BETWEEN 15 AND 27000 OR p_resolution NOT BETWEEN 15 AND 27000 THEN
        RETURN 'TARGET';
    END IF;
    IF p_first > p_resolution THEN
        RETURN 'ORDER';
    END IF;
    IF p_warn IS NULL OR p_warn NOT BETWEEN 50 AND 95 OR p_escalate_after NOT BETWEEN 0 AND 27000
       OR p_escalate_again NOT BETWEEN 1 AND 720 THEN
        RETURN 'THRESHOLD';
    END IF;
    UPDATE control_center.sla_policies SET first_response_minutes = p_first, resolution_minutes = p_resolution,
        warn_percent = p_warn, escalate_after_minutes = p_escalate_after, escalate_again_hours = p_escalate_again,
        version = version + 1, updated_at = now()
    WHERE priority = p_priority;
    PERFORM control_center.record_event('SLA_POLICY_CHANGED', 'SlaPolicy', p_priority,
        jsonb_build_object('firstResponseMinutes', policy.first_response_minutes, 'resolutionMinutes', policy.resolution_minutes,
            'warnPercent', policy.warn_percent, 'escalateAfterMinutes', policy.escalate_after_minutes,
            'escalateAgainHours', policy.escalate_again_hours),
        jsonb_build_object('firstResponseMinutes', p_first, 'resolutionMinutes', p_resolution, 'warnPercent', p_warn,
            'escalateAfterMinutes', p_escalate_after, 'escalateAgainHours', p_escalate_again),
        p_reason, p_ip, p_correlation);
    RETURN 'OK';
END;
$$;

DROP FUNCTION control_center.escalation_rule_list();
CREATE FUNCTION control_center.escalation_rule_list()
    RETURNS TABLE(id uuid, subject text, department_id uuid, department_name text, after_hours integer,
        again_after_hours integer, active boolean, version bigint, escalations bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM control_center.require('CC_DECISION_RULE_MANAGE');
    RETURN QUERY
    SELECT r.id, r.subject, r.department_id, d.name, r.after_hours, r.again_after_hours, r.active, r.version,
           (SELECT count(*) FROM control_center.escalations x WHERE x.rule_id = r.id)
    FROM control_center.escalation_rules r LEFT JOIN control_center.departments d ON d.id = r.department_id
    ORDER BY r.subject, d.name NULLS FIRST;
END;
$$;

DROP FUNCTION control_center.escalation_rule_save(uuid, bigint, text, uuid, integer, boolean, text, text, text);
CREATE FUNCTION control_center.escalation_rule_save(p_id uuid, p_version bigint, p_subject text, p_department uuid,
        p_hours integer, p_again integer, p_active boolean, p_reason text, p_ip text, p_correlation text)
    RETURNS text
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
    IF p_again IS NOT NULL AND p_again NOT BETWEEN 1 AND 720 THEN
        RETURN 'AGAIN';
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
        INSERT INTO control_center.escalation_rules (subject, department_id, after_hours, again_after_hours)
        VALUES (p_subject, p_department, p_hours, p_again) RETURNING * INTO rule;
    ELSE
        SELECT * INTO rule FROM control_center.escalation_rules WHERE id = p_id FOR UPDATE;
        IF NOT FOUND THEN
            RETURN 'NOT_FOUND';
        END IF;
        IF rule.version <> p_version THEN
            RETURN 'STALE';
        END IF;
        previous := jsonb_build_object('afterHours', rule.after_hours, 'againAfterHours', rule.again_after_hours,
            'active', rule.active);
        UPDATE control_center.escalation_rules SET after_hours = p_hours, again_after_hours = p_again, active = p_active,
            updated_at = now(), version = version + 1
        WHERE id = p_id RETURNING * INTO rule;
    END IF;
    PERFORM control_center.record_event(CASE WHEN p_id IS NULL THEN 'ESCALATION_RULE_CREATED' ELSE 'ESCALATION_RULE_CHANGED' END,
        'EscalationRule', rule.id::text, previous,
        jsonb_build_object('subject', rule.subject, 'department', rule.department_id, 'afterHours', rule.after_hours,
                           'againAfterHours', rule.again_after_hours, 'active', rule.active),
        p_reason, p_ip, p_correlation);
    RETURN rule.id::text;
END;
$$;

REVOKE ALL ON ALL FUNCTIONS IN SCHEMA control_center FROM PUBLIC;
GRANT EXECUTE ON FUNCTION
    control_center.escalation_page(text, boolean, integer, integer), control_center.sla_policy_list(),
    control_center.sla_policy_save(text, bigint, integer, integer, integer, integer, integer, text, text, text),
    control_center.escalation_rule_list(),
    control_center.escalation_rule_save(uuid, bigint, text, uuid, integer, integer, boolean, text, text, text)
TO ${approle};
