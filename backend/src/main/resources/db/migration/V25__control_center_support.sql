-- The support desk. See docs/CONTROL_CENTER_PLAN.md, slice 3a.
--
-- Customers' tickets stay where they are, and customers' screens do not change. Beside each ticket, support keeps what
-- only support sees: a number, a category, a priority and a severity, who has it, and its service level clocks.
--
-- Clocks count business time in India: the support desk's working hours, less its holidays. The first response clock
-- runs until support first replies to the customer. The resolution clock stops while the ticket waits for the customer,
-- or is resolved, and runs again when it comes back. Each ticket keeps the targets it was given, so changing a policy
-- changes only tickets that come later, or whose priority changes.

INSERT INTO control_center.permissions (code, area, description, scopable) VALUES
    ('CC_TICKET_ASSIGN', 'Support', 'Give tickets to others, or take them from them', false),
    ('CC_SLA_MANAGE', 'Support', 'Change the support desk''s service levels, working hours and holidays', false);

INSERT INTO control_center.role_permissions (role_id, permission_code)
SELECT r.id, 'CC_TICKET_ASSIGN' FROM control_center.roles r WHERE r.code IN ('SENIOR_SUPPORT_ENGINEER', 'SUPPORT_MANAGER')
ON CONFLICT DO NOTHING;
INSERT INTO control_center.role_permissions (role_id, permission_code)
SELECT r.id, 'CC_SLA_MANAGE' FROM control_center.roles r WHERE r.code = 'SUPPORT_MANAGER'
ON CONFLICT DO NOTHING;

-- One row a working day, in India's time. A day with no row is not worked.
CREATE TABLE control_center.support_hours (
    weekday integer PRIMARY KEY,
    opens time NOT NULL,
    closes time NOT NULL,
    CONSTRAINT ck_cc_support_hours_day CHECK (weekday BETWEEN 1 AND 7),
    CONSTRAINT ck_cc_support_hours_order CHECK (opens < closes)
);
INSERT INTO control_center.support_hours (weekday, opens, closes)
SELECT d, TIME '09:00', TIME '18:00' FROM generate_series(1, 5) d;

CREATE TABLE control_center.support_holidays (
    holiday_on date PRIMARY KEY,
    name text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT ck_cc_support_holidays_name CHECK (length(btrim(name)) BETWEEN 1 AND 200)
);
-- The national holidays whose dates never move. The rest change each year and are the Support Manager's to add.
INSERT INTO control_center.support_holidays (holiday_on, name)
SELECT make_date(y, m, d), n
FROM generate_series(2026, 2027) y,
     (VALUES (1, 26, 'Republic Day'), (8, 15, 'Independence Day'), (10, 2, 'Gandhi Jayanti')) days(m, d, n);

CREATE TABLE control_center.ticket_categories (
    code text PRIMARY KEY,
    name text NOT NULL UNIQUE,
    position integer NOT NULL UNIQUE
);
INSERT INTO control_center.ticket_categories (code, name, position) VALUES
    ('GENERAL', 'General', 1),
    ('ACCOUNT', 'Account and sign-in', 2),
    ('BILLING', 'Billing', 3),
    ('BUG', 'Something is broken', 4),
    ('HOW_TO', 'How do I', 5),
    ('DATA', 'Data and imports', 6),
    ('FEATURE', 'Feature request', 7);

-- Targets in business minutes.
CREATE TABLE control_center.sla_policies (
    priority text PRIMARY KEY,
    first_response_minutes integer NOT NULL,
    resolution_minutes integer NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT ck_cc_sla_priority CHECK (priority IN ('URGENT', 'HIGH', 'MEDIUM', 'LOW')),
    CONSTRAINT ck_cc_sla_first CHECK (first_response_minutes BETWEEN 15 AND 27000),
    CONSTRAINT ck_cc_sla_resolution CHECK (resolution_minutes BETWEEN 15 AND 27000),
    CONSTRAINT ck_cc_sla_order CHECK (first_response_minutes <= resolution_minutes)
);
-- A working day is nine hours.
INSERT INTO control_center.sla_policies (priority, first_response_minutes, resolution_minutes) VALUES
    ('URGENT', 60, 540),
    ('HIGH', 240, 1080),
    ('MEDIUM', 540, 2700),
    ('LOW', 1080, 5400);

CREATE SEQUENCE control_center.ticket_numbers;

CREATE TABLE control_center.ticket_details (
    ticket_id uuid PRIMARY KEY REFERENCES public.support_tickets (id),
    number text NOT NULL UNIQUE DEFAULT 'TK-' || lpad(nextval('control_center.ticket_numbers')::text, 6, '0'),
    category text NOT NULL DEFAULT 'GENERAL' REFERENCES control_center.ticket_categories (code),
    priority text NOT NULL DEFAULT 'MEDIUM',
    severity text NOT NULL DEFAULT 'MINOR',
    triaged_at timestamp with time zone,
    version bigint DEFAULT 0 NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT ck_cc_ticket_priority CHECK (priority IN ('URGENT', 'HIGH', 'MEDIUM', 'LOW')),
    CONSTRAINT ck_cc_ticket_severity CHECK (severity IN ('BLOCKER', 'MAJOR', 'MINOR', 'QUESTION'))
);
CREATE INDEX ix_cc_ticket_details_category ON control_center.ticket_details (category);

CREATE TABLE control_center.ticket_assignments (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    ticket_id uuid NOT NULL REFERENCES public.support_tickets (id),
    employee_id uuid NOT NULL REFERENCES control_center.employees (id),
    assigned_by uuid REFERENCES control_center.employees (id),
    started_at timestamp with time zone DEFAULT now() NOT NULL,
    ended_at timestamp with time zone,
    ended_by uuid REFERENCES control_center.employees (id)
);
CREATE UNIQUE INDEX ux_cc_ticket_assignments_open ON control_center.ticket_assignments (ticket_id) WHERE ended_at IS NULL;
CREATE INDEX ix_cc_ticket_assignments_employee ON control_center.ticket_assignments (employee_id) WHERE ended_at IS NULL;
CREATE INDEX ix_cc_ticket_assignments_ticket ON control_center.ticket_assignments (ticket_id);
CREATE INDEX ix_cc_ticket_assignments_assigned_by ON control_center.ticket_assignments (assigned_by);
CREATE INDEX ix_cc_ticket_assignments_ended_by ON control_center.ticket_assignments (ended_by);

-- A ticket raised by support has no first response clock: there is nobody to answer.
CREATE TABLE control_center.ticket_sla (
    ticket_id uuid PRIMARY KEY REFERENCES public.support_tickets (id),
    started_at timestamp with time zone NOT NULL,
    first_response_minutes integer,
    resolution_minutes integer NOT NULL,
    first_response_due timestamp with time zone,
    first_responded_at timestamp with time zone,
    first_response_breached_at timestamp with time zone,
    resolution_due timestamp with time zone NOT NULL,
    resolved_at timestamp with time zone,
    resolution_breached_at timestamp with time zone,
    paused_since timestamp with time zone,
    paused_minutes integer DEFAULT 0 NOT NULL
);
CREATE INDEX ix_cc_ticket_sla_running ON control_center.ticket_sla (resolution_due) WHERE resolved_at IS NULL;

CREATE TABLE control_center.ticket_activity (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    ticket_id uuid NOT NULL REFERENCES public.support_tickets (id),
    actor_id uuid REFERENCES control_center.employees (id),
    kind text NOT NULL,
    detail jsonb NOT NULL DEFAULT '{}',
    created_at timestamp with time zone DEFAULT clock_timestamp() NOT NULL,
    CONSTRAINT ck_cc_ticket_activity_kind CHECK (kind IN ('TRIAGED', 'ASSIGNED', 'UNASSIGNED',
        'FIRST_RESPONSE_BREACHED', 'RESOLUTION_BREACHED'))
);
CREATE INDEX ix_cc_ticket_activity_ticket ON control_center.ticket_activity (ticket_id, created_at);
CREATE INDEX ix_cc_ticket_activity_actor ON control_center.ticket_activity (actor_id);

ALTER TABLE control_center.support_hours ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.support_holidays ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.ticket_categories ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.sla_policies ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.ticket_details ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.ticket_assignments ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.ticket_sla ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.ticket_activity ENABLE ROW LEVEL SECURITY;

INSERT INTO control_center.notification_types (code, name, description, position) VALUES
    ('TICKET_ASSIGNED', 'A ticket is given to me', 'Someone gives you a support ticket.', 8),
    ('TICKET_REPLIED', 'A customer replies on my ticket', 'The customer writes on a ticket you have.', 9),
    ('TICKET_SLA_BREACHED', 'A ticket misses its target', 'A ticket you have, or lead, misses its first response or resolution time.', 10);

-- Business time -------------------------------------------------------------------------------------------------------

-- The moment p_minutes of working time after p_from. With no working day at all, plain time.
CREATE FUNCTION control_center.business_add(p_from timestamp with time zone, p_minutes integer) RETURNS timestamp with time zone
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    here timestamp := p_from AT TIME ZONE 'Asia/Kolkata';
    remaining numeric := p_minutes;
    on_day date := (p_from AT TIME ZONE 'Asia/Kolkata')::date;
    hours control_center.support_hours%ROWTYPE;
    starts timestamp;
    ends timestamp;
    available numeric;
BEGIN
    IF p_minutes IS NULL THEN
        RETURN NULL;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM control_center.support_hours) THEN
        RETURN p_from + make_interval(mins => p_minutes);
    END IF;
    FOR i IN 1..4000 LOOP
        SELECT * INTO hours FROM control_center.support_hours WHERE weekday = extract(isodow FROM on_day);
        IF FOUND AND NOT EXISTS (SELECT 1 FROM control_center.support_holidays WHERE holiday_on = on_day) THEN
            starts := greatest(on_day + hours.opens, here);
            ends := on_day + hours.closes;
            IF starts < ends THEN
                available := extract(epoch FROM ends - starts) / 60;
                IF available >= remaining THEN
                    RETURN (starts + make_interval(secs => remaining * 60)) AT TIME ZONE 'Asia/Kolkata';
                END IF;
                remaining := remaining - available;
            END IF;
        END IF;
        on_day := on_day + 1;
    END LOOP;
    RAISE EXCEPTION 'no working time within 4000 days of %', p_from;
END;
$$;

-- Whole minutes of working time between two moments.
CREATE FUNCTION control_center.business_minutes(p_from timestamp with time zone, p_to timestamp with time zone) RETURNS integer
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT COALESCE(floor(sum(greatest(0, extract(epoch FROM
               least(g.day::date + h.closes, p_to AT TIME ZONE 'Asia/Kolkata')
             - greatest(g.day::date + h.opens, p_from AT TIME ZONE 'Asia/Kolkata')) / 60))), 0)::integer
    FROM generate_series((p_from AT TIME ZONE 'Asia/Kolkata')::date::timestamp,
                         (p_to AT TIME ZONE 'Asia/Kolkata')::date::timestamp, INTERVAL '1 day') g(day)
    JOIN control_center.support_hours h ON h.weekday = extract(isodow FROM g.day)
    WHERE p_to > p_from
      AND NOT EXISTS (SELECT 1 FROM control_center.support_holidays WHERE holiday_on = g.day::date);
$$;

-- Who holds a permission through a role that is not Super Admin's, and can still sign in.
CREATE FUNCTION control_center.holders_of(p_permission text) RETURNS uuid[]
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT array_agg(DISTINCT e.id)
    FROM control_center.role_permissions rp
    JOIN control_center.roles r ON r.id = rp.role_id AND r.active AND NOT r.is_super
    JOIN control_center.employee_roles er ON er.role_id = r.id AND er.ended_at IS NULL
    JOIN control_center.employees e ON e.id = er.employee_id AND e.status <> 'EXITED'
    JOIN platform_admins a ON a.user_id = e.user_id AND a.deactivated_at IS NULL
    WHERE rp.permission_code = p_permission;
$$;

-- Clocks ---------------------------------------------------------------------------------------------------------------

CREATE FUNCTION control_center.ticket_stopped(p_status text) RETURNS boolean
    LANGUAGE sql IMMUTABLE
    AS $$ SELECT p_status IN ('WAITING_FOR_CUSTOMER', 'RESOLVED', 'CLOSED') $$;

-- Every new ticket, from a customer or from support, gets its details and its clocks.
CREATE FUNCTION control_center.on_ticket_opened() RETURNS trigger
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    policy control_center.sla_policies%ROWTYPE;
BEGIN
    INSERT INTO control_center.ticket_details (ticket_id) VALUES (NEW.id);
    SELECT * INTO policy FROM control_center.sla_policies WHERE priority = 'MEDIUM';
    INSERT INTO control_center.ticket_sla (ticket_id, started_at, first_response_minutes, resolution_minutes,
                                           first_response_due, resolution_due)
    VALUES (NEW.id, NEW.created_at,
            CASE WHEN NEW.raised_by_customer THEN policy.first_response_minutes END, policy.resolution_minutes,
            CASE WHEN NEW.raised_by_customer THEN control_center.business_add(NEW.created_at, policy.first_response_minutes) END,
            control_center.business_add(NEW.created_at, policy.resolution_minutes));
    RETURN NULL;
END;
$$;
CREATE TRIGGER trg_support_tickets_desk AFTER INSERT ON public.support_tickets
    FOR EACH ROW EXECUTE FUNCTION control_center.on_ticket_opened();

-- Waiting for the customer, resolved or closed stops the resolution clock; coming back starts it again, and the time it
-- stood still moves its due time on.
CREATE FUNCTION control_center.on_ticket_status() RETURNS trigger
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    clock control_center.ticket_sla%ROWTYPE;
    paused integer;
BEGIN
    SELECT * INTO clock FROM control_center.ticket_sla WHERE ticket_id = NEW.id FOR UPDATE;
    IF NOT FOUND THEN
        RETURN NULL;
    END IF;
    IF NOT control_center.ticket_stopped(OLD.status) AND control_center.ticket_stopped(NEW.status) THEN
        UPDATE control_center.ticket_sla SET paused_since = now(),
            resolved_at = CASE WHEN NEW.status IN ('RESOLVED', 'CLOSED') THEN now() END
        WHERE ticket_id = NEW.id;
    ELSIF control_center.ticket_stopped(OLD.status) AND NOT control_center.ticket_stopped(NEW.status) THEN
        paused := clock.paused_minutes + control_center.business_minutes(COALESCE(clock.paused_since, now()), now());
        UPDATE control_center.ticket_sla SET paused_since = NULL, resolved_at = NULL, paused_minutes = paused,
            resolution_due = control_center.business_add(started_at, resolution_minutes + paused)
        WHERE ticket_id = NEW.id;
        UPDATE control_center.ticket_sla SET resolution_breached_at = NULL
        WHERE ticket_id = NEW.id AND resolution_due > now();
    ELSIF NEW.status IN ('RESOLVED', 'CLOSED') AND clock.resolved_at IS NULL THEN
        UPDATE control_center.ticket_sla SET resolved_at = now() WHERE ticket_id = NEW.id;
    ELSIF NEW.status = 'WAITING_FOR_CUSTOMER' THEN
        UPDATE control_center.ticket_sla SET resolved_at = NULL WHERE ticket_id = NEW.id;
    END IF;
    RETURN NULL;
END;
$$;
CREATE TRIGGER trg_support_tickets_desk_status AFTER UPDATE OF status ON public.support_tickets
    FOR EACH ROW WHEN (OLD.status IS DISTINCT FROM NEW.status) EXECUTE FUNCTION control_center.on_ticket_status();

-- Support's first reply the customer sees answers the first response clock. A customer's reply tells whoever has it.
CREATE FUNCTION control_center.on_ticket_note() RETURNS trigger
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    ticket support_tickets%ROWTYPE;
    holder uuid;
BEGIN
    SELECT * INTO ticket FROM support_tickets WHERE id = NEW.ticket_id;
    IF EXISTS (SELECT 1 FROM tenant_memberships WHERE tenant_id = ticket.tenant_id AND user_id = NEW.author_id) THEN
        SELECT employee_id INTO holder FROM control_center.ticket_assignments WHERE ticket_id = ticket.id AND ended_at IS NULL;
        IF holder IS NOT NULL AND NEW.id <> (SELECT n.id FROM support_notes n WHERE n.ticket_id = ticket.id
                                              ORDER BY n.created_at, n.id LIMIT 1) THEN
            PERFORM control_center.notify(ARRAY[holder], NULL, 'TICKET_REPLIED',
                (SELECT number FROM control_center.ticket_details WHERE ticket_id = ticket.id) || ': the customer replied',
                ticket.subject, '/platform/support/tickets/' || ticket.id);
        END IF;
    ELSE
        UPDATE control_center.ticket_sla SET first_responded_at = NEW.created_at
        WHERE ticket_id = ticket.id AND first_responded_at IS NULL AND first_response_minutes IS NOT NULL;
    END IF;
    RETURN NULL;
END;
$$;
CREATE TRIGGER trg_support_notes_desk AFTER INSERT ON public.support_notes
    FOR EACH ROW WHEN (NEW.shared) EXECUTE FUNCTION control_center.on_ticket_note();

CREATE FUNCTION control_center.on_ticket_assigned() RETURNS trigger
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    PERFORM control_center.notify(ARRAY[NEW.employee_id], NEW.assigned_by, 'TICKET_ASSIGNED',
        d.number || ' was given to you', t.subject, '/platform/support/tickets/' || t.id)
    FROM support_tickets t JOIN control_center.ticket_details d ON d.ticket_id = t.id
    WHERE t.id = NEW.ticket_id;
    RETURN NULL;
END;
$$;
CREATE TRIGGER trg_ticket_assignments_notify AFTER INSERT ON control_center.ticket_assignments
    FOR EACH ROW EXECUTE FUNCTION control_center.on_ticket_assigned();

-- Tickets that existed before: numbered in the order they were opened, and timed from now, so that none is late at once.
INSERT INTO control_center.ticket_details (ticket_id)
SELECT id FROM support_tickets ORDER BY created_at, id;
INSERT INTO control_center.ticket_sla (ticket_id, started_at, first_response_minutes, resolution_minutes,
                                       first_response_due, first_responded_at, resolution_due, resolved_at, paused_since)
SELECT t.id, now(),
       CASE WHEN t.raised_by_customer THEN p.first_response_minutes END, p.resolution_minutes,
       CASE WHEN t.raised_by_customer THEN control_center.business_add(now(), p.first_response_minutes) END,
       (SELECT min(n.created_at) FROM support_notes n
        WHERE n.ticket_id = t.id AND n.shared
          AND NOT EXISTS (SELECT 1 FROM tenant_memberships m WHERE m.tenant_id = t.tenant_id AND m.user_id = n.author_id)),
       control_center.business_add(now(), p.resolution_minutes),
       CASE WHEN t.status IN ('RESOLVED', 'CLOSED') THEN t.updated_at END,
       CASE WHEN control_center.ticket_stopped(t.status) THEN now() END
FROM support_tickets t
JOIN control_center.sla_policies p ON p.priority = 'MEDIUM';

-- Reading ---------------------------------------------------------------------------------------------------------------

-- Every ticket with what support keeps beside it. Not callable by the application: the functions below filter it.
CREATE FUNCTION control_center.ticket_rows() RETURNS TABLE(id uuid, number text, tenant_id uuid, organisation text, subject text,
        status text, raised_by_customer boolean, opened_by text, category text, category_name text, priority text,
        severity text, triaged boolean, assignee_id uuid, assignee_name text, first_response_due timestamp with time zone,
        first_responded_at timestamp with time zone, first_response_breached boolean,
        resolution_due timestamp with time zone, resolved_at timestamp with time zone, resolution_breached boolean,
        paused boolean, created_at timestamp with time zone, updated_at timestamp with time zone, ticket_version bigint,
        details_version bigint)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT t.id, d.number, t.tenant_id, o.name, t.subject, t.status, t.raised_by_customer, u.email, d.category, c.name,
           d.priority, d.severity, d.triaged_at IS NOT NULL, a.employee_id, control_center.employee_name(a.employee_id),
           s.first_response_due, s.first_responded_at,
           s.first_response_due IS NOT NULL AND COALESCE(s.first_responded_at, s.resolved_at, now()) > s.first_response_due,
           s.resolution_due, s.resolved_at,
           COALESCE(s.resolved_at, s.paused_since, now()) > s.resolution_due,
           s.paused_since IS NOT NULL, t.created_at, t.updated_at, t.version, d.version
    FROM support_tickets t
    JOIN tenants o ON o.id = t.tenant_id
    JOIN users u ON u.id = t.opened_by
    JOIN control_center.ticket_details d ON d.ticket_id = t.id
    JOIN control_center.ticket_categories c ON c.code = d.category
    JOIN control_center.ticket_sla s ON s.ticket_id = t.id
    LEFT JOIN control_center.ticket_assignments a ON a.ticket_id = t.id AND a.ended_at IS NULL;
$$;

-- MINE: given to me. UNASSIGNED: nobody has it and it is not finished. ALL: everything.
-- What is still running comes first, soonest due first; what is finished follows, newest first.
CREATE FUNCTION control_center.support_ticket_page(p_view text, p_search text, p_status text, p_priority text,
        p_category text, p_breached boolean, p_tenant uuid, p_limit integer, p_offset integer)
    RETURNS TABLE(id uuid, number text, tenant_id uuid, organisation text, subject text, status text,
        raised_by_customer boolean, category text, category_name text, priority text, severity text, triaged boolean,
        assignee_id uuid, assignee_name text, first_response_due timestamp with time zone,
        first_responded_at timestamp with time zone, first_response_breached boolean,
        resolution_due timestamp with time zone, resolved_at timestamp with time zone, resolution_breached boolean,
        paused boolean, updated_at timestamp with time zone, total bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
DECLARE
    me uuid := control_center.my_employee();
    needle text := NULLIF(lower(btrim(p_search)), '');
BEGIN
    PERFORM control_center.require('PLATFORM_SUPPORT_VIEW');
    RETURN QUERY
    SELECT r.id, r.number, r.tenant_id, r.organisation, r.subject, r.status, r.raised_by_customer, r.category,
           r.category_name, r.priority, r.severity, r.triaged, r.assignee_id, r.assignee_name, r.first_response_due,
           r.first_responded_at, r.first_response_breached, r.resolution_due, r.resolved_at, r.resolution_breached,
           r.paused, r.updated_at, count(*) OVER ()
    FROM control_center.ticket_rows() r
    WHERE CASE COALESCE(p_view, 'ALL')
              WHEN 'MINE' THEN r.assignee_id = me
              WHEN 'UNASSIGNED' THEN r.assignee_id IS NULL AND r.status NOT IN ('RESOLVED', 'CLOSED')
              ELSE true END
      AND (p_status IS NULL OR r.status = p_status)
      AND (p_priority IS NULL OR r.priority = p_priority)
      AND (p_category IS NULL OR r.category = p_category)
      AND (p_tenant IS NULL OR r.tenant_id = p_tenant)
      AND (NOT COALESCE(p_breached, false) OR r.first_response_breached OR r.resolution_breached)
      AND (needle IS NULL OR lower(r.number) = needle OR position(needle IN lower(r.subject)) > 0
           OR position(needle IN lower(r.organisation)) > 0)
    ORDER BY r.status IN ('RESOLVED', 'CLOSED'),
             CASE WHEN r.status NOT IN ('RESOLVED', 'CLOSED') THEN
                 least(CASE WHEN r.first_responded_at IS NULL THEN r.first_response_due END,
                       CASE WHEN NOT r.paused THEN r.resolution_due END) END NULLS LAST,
             r.updated_at DESC, r.id
    LIMIT p_limit OFFSET p_offset;
END;
$$;

CREATE FUNCTION control_center.support_ticket_get(p_id uuid) RETURNS TABLE(id uuid, number text, tenant_id uuid,
        organisation text, subject text, status text, raised_by_customer boolean, opened_by text, category text,
        category_name text, priority text, severity text, triaged boolean, assignee_id uuid, assignee_name text,
        first_response_due timestamp with time zone, first_responded_at timestamp with time zone,
        first_response_breached boolean, resolution_due timestamp with time zone, resolved_at timestamp with time zone,
        resolution_breached boolean, paused boolean, created_at timestamp with time zone,
        updated_at timestamp with time zone, ticket_version bigint, details_version bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    PERFORM control_center.require('PLATFORM_SUPPORT_VIEW');
    RETURN QUERY SELECT * FROM control_center.ticket_rows() r WHERE r.id = p_id;
END;
$$;

CREATE FUNCTION control_center.support_ticket_activity(p_id uuid) RETURNS TABLE(kind text, actor text, detail jsonb,
        created_at timestamp with time zone)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM control_center.require('PLATFORM_SUPPORT_VIEW');
    RETURN QUERY
    SELECT a.kind, control_center.employee_name(a.actor_id), a.detail, a.created_at
    FROM control_center.ticket_activity a WHERE a.ticket_id = p_id
    ORDER BY a.created_at, a.id;
END;
$$;

CREATE FUNCTION control_center.support_categories() RETURNS TABLE(code text, name text)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM control_center.require('PLATFORM_SUPPORT_VIEW');
    RETURN QUERY SELECT c.code, c.name FROM control_center.ticket_categories c ORDER BY c.position;
END;
$$;

-- Who a ticket can be given to: anyone who may work on tickets, with how many unfinished ones they have, and which
-- of them is the caller.
CREATE FUNCTION control_center.support_assignees() RETURNS TABLE(id uuid, full_name text, open_tickets bigint, me boolean)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM control_center.require('PLATFORM_SUPPORT_WORK');
    RETURN QUERY
    SELECT e.id, e.full_name,
           (SELECT count(*) FROM control_center.ticket_assignments a JOIN support_tickets t ON t.id = a.ticket_id
            WHERE a.employee_id = e.id AND a.ended_at IS NULL AND t.status NOT IN ('RESOLVED', 'CLOSED')),
           e.id = control_center.my_employee()
    FROM control_center.employees e
    JOIN platform_admins p ON p.user_id = e.user_id AND p.deactivated_at IS NULL
    WHERE e.status <> 'EXITED'
      AND 'PLATFORM_SUPPORT_WORK' IN (SELECT control_center.user_permissions(e.user_id))
    ORDER BY e.full_name, e.id;
END;
$$;

-- Working -------------------------------------------------------------------------------------------------------------

-- A new priority takes today's policy for it, timed from when the ticket was opened.
CREATE FUNCTION control_center.support_ticket_triage(p_id uuid, p_version bigint, p_category text, p_priority text,
        p_severity text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    ticket support_tickets%ROWTYPE;
    details control_center.ticket_details%ROWTYPE;
    policy control_center.sla_policies%ROWTYPE;
BEGIN
    PERFORM control_center.require('PLATFORM_SUPPORT_WORK');
    SELECT * INTO ticket FROM support_tickets WHERE id = p_id FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF ticket.status = 'CLOSED' THEN
        RETURN 'CLOSED';
    END IF;
    SELECT * INTO details FROM control_center.ticket_details WHERE ticket_id = p_id FOR UPDATE;
    IF details.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM control_center.ticket_categories WHERE code = p_category) THEN
        RETURN 'UNKNOWN_CATEGORY';
    END IF;
    IF p_priority NOT IN ('URGENT', 'HIGH', 'MEDIUM', 'LOW') OR p_severity NOT IN ('BLOCKER', 'MAJOR', 'MINOR', 'QUESTION') THEN
        RETURN 'LEVEL';
    END IF;
    UPDATE control_center.ticket_details SET category = p_category, priority = p_priority, severity = p_severity,
        triaged_at = COALESCE(triaged_at, now()), version = version + 1, updated_at = now()
    WHERE ticket_id = p_id;
    IF details.priority <> p_priority THEN
        SELECT * INTO policy FROM control_center.sla_policies WHERE priority = p_priority;
        UPDATE control_center.ticket_sla SET
            first_response_minutes = CASE WHEN first_response_minutes IS NOT NULL THEN policy.first_response_minutes END,
            first_response_due = CASE WHEN first_response_minutes IS NOT NULL
                                      THEN control_center.business_add(started_at, policy.first_response_minutes) END,
            resolution_minutes = policy.resolution_minutes,
            resolution_due = control_center.business_add(started_at, policy.resolution_minutes + paused_minutes)
        WHERE ticket_id = p_id;
        UPDATE control_center.ticket_sla SET
            first_response_breached_at = CASE WHEN first_response_due > now() THEN NULL ELSE first_response_breached_at END,
            resolution_breached_at = CASE WHEN resolution_due > now() THEN NULL ELSE resolution_breached_at END
        WHERE ticket_id = p_id;
    END IF;
    IF (details.category, details.priority, details.severity) IS DISTINCT FROM (p_category, p_priority, p_severity) THEN
        INSERT INTO control_center.ticket_activity (ticket_id, actor_id, kind, detail)
        VALUES (p_id, control_center.my_employee(), 'TRIAGED', jsonb_build_object(
            'before', jsonb_build_object('category', details.category, 'priority', details.priority, 'severity', details.severity),
            'after', jsonb_build_object('category', p_category, 'priority', p_priority, 'severity', p_severity)));
    END IF;
    UPDATE support_tickets SET updated_at = now() WHERE id = p_id;
    RETURN 'OK';
END;
$$;

-- Anyone who works on tickets takes a free one, or gives up their own. Giving one to someone else, or taking it from
-- them, needs CC_TICKET_ASSIGN. p_employee null leaves it with nobody.
CREATE FUNCTION control_center.support_ticket_assign(p_id uuid, p_employee uuid) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.my_employee();
    ticket support_tickets%ROWTYPE;
    holder uuid;
BEGIN
    PERFORM control_center.require('PLATFORM_SUPPORT_WORK');
    SELECT * INTO ticket FROM support_tickets WHERE id = p_id FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF ticket.status = 'CLOSED' THEN
        RETURN 'CLOSED';
    END IF;
    SELECT employee_id INTO holder FROM control_center.ticket_assignments WHERE ticket_id = p_id AND ended_at IS NULL;
    IF holder IS NOT DISTINCT FROM p_employee THEN
        RETURN 'OK';
    END IF;
    IF NOT control_center.allowed('CC_TICKET_ASSIGN')
       AND NOT ((p_employee = me AND holder IS NULL) OR (p_employee IS NULL AND holder = me)) THEN
        RETURN 'NOT_YOURS';
    END IF;
    IF p_employee IS NOT NULL AND NOT EXISTS (
            SELECT 1 FROM control_center.employees e JOIN platform_admins a ON a.user_id = e.user_id AND a.deactivated_at IS NULL
            WHERE e.id = p_employee AND e.status <> 'EXITED'
              AND 'PLATFORM_SUPPORT_WORK' IN (SELECT control_center.user_permissions(e.user_id))) THEN
        RETURN 'NOT_SUPPORT';
    END IF;
    UPDATE control_center.ticket_assignments SET ended_at = now(), ended_by = me
    WHERE ticket_id = p_id AND ended_at IS NULL;
    IF p_employee IS NOT NULL THEN
        INSERT INTO control_center.ticket_assignments (ticket_id, employee_id, assigned_by) VALUES (p_id, p_employee, me);
    END IF;
    INSERT INTO control_center.ticket_activity (ticket_id, actor_id, kind, detail)
    VALUES (p_id, me, CASE WHEN p_employee IS NULL THEN 'UNASSIGNED' ELSE 'ASSIGNED' END,
            jsonb_build_object('from', control_center.employee_name(holder), 'to', control_center.employee_name(p_employee)));
    UPDATE support_tickets SET updated_at = now() WHERE id = p_id;
    RETURN 'OK';
END;
$$;

-- For the service level job, which has no user. Records each miss once, and tells whoever has the ticket and everyone who
-- may give tickets out.
CREATE FUNCTION control_center.sla_breaches_due() RETURNS integer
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
    RETURN missed;
END;
$$;

-- Settings ------------------------------------------------------------------------------------------------------------

CREATE FUNCTION control_center.sla_policy_list() RETURNS TABLE(priority text, first_response_minutes integer,
        resolution_minutes integer, version bigint, updated_at timestamp with time zone)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM control_center.require('PLATFORM_SUPPORT_VIEW');
    RETURN QUERY
    SELECT p.priority, p.first_response_minutes, p.resolution_minutes, p.version, p.updated_at
    FROM control_center.sla_policies p
    ORDER BY array_position(ARRAY['URGENT', 'HIGH', 'MEDIUM', 'LOW'], p.priority);
END;
$$;

CREATE FUNCTION control_center.sla_policy_save(p_priority text, p_version bigint, p_first integer, p_resolution integer,
        p_reason text, p_ip text, p_correlation text) RETURNS text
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
    UPDATE control_center.sla_policies SET first_response_minutes = p_first, resolution_minutes = p_resolution,
        version = version + 1, updated_at = now()
    WHERE priority = p_priority;
    PERFORM control_center.record_event('SLA_POLICY_CHANGED', 'SlaPolicy', p_priority,
        jsonb_build_object('firstResponseMinutes', policy.first_response_minutes, 'resolutionMinutes', policy.resolution_minutes),
        jsonb_build_object('firstResponseMinutes', p_first, 'resolutionMinutes', p_resolution), p_reason, p_ip, p_correlation);
    RETURN 'OK';
END;
$$;

CREATE FUNCTION control_center.support_hours_list() RETURNS TABLE(weekday integer, opens time, closes time)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM control_center.require('PLATFORM_SUPPORT_VIEW');
    RETURN QUERY SELECT h.weekday, h.opens, h.closes FROM control_center.support_hours h ORDER BY h.weekday;
END;
$$;

-- The whole week at once: [{"weekday": 1, "opens": "09:00", "closes": "18:00"}, ...]. A day left out is not worked.
CREATE FUNCTION control_center.support_hours_save(p_days jsonb, p_reason text, p_ip text, p_correlation text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    previous jsonb;
BEGIN
    PERFORM control_center.require('CC_SLA_MANAGE');
    IF jsonb_typeof(p_days) <> 'array' OR jsonb_array_length(p_days) = 0 THEN
        RETURN 'NO_DAYS';
    END IF;
    IF EXISTS (SELECT 1 FROM jsonb_array_elements(p_days) d
               WHERE (d ->> 'weekday')::integer NOT BETWEEN 1 AND 7
                  OR (d ->> 'opens')::time >= (d ->> 'closes')::time)
       OR (SELECT count(DISTINCT d ->> 'weekday') FROM jsonb_array_elements(p_days) d) <> jsonb_array_length(p_days) THEN
        RETURN 'HOURS';
    END IF;
    -- The audit keeps an object, never a bare list.
    SELECT jsonb_build_object('days', COALESCE(jsonb_agg(jsonb_build_object('weekday', weekday, 'opens', opens,
               'closes', closes) ORDER BY weekday), '[]'))
    INTO previous FROM control_center.support_hours;
    DELETE FROM control_center.support_hours;
    INSERT INTO control_center.support_hours (weekday, opens, closes)
    SELECT (d ->> 'weekday')::integer, (d ->> 'opens')::time, (d ->> 'closes')::time FROM jsonb_array_elements(p_days) d;
    PERFORM control_center.record_event('SUPPORT_HOURS_CHANGED', 'SupportHours', 'week', previous,
        (SELECT jsonb_build_object('days', jsonb_agg(jsonb_build_object('weekday', weekday, 'opens', opens,
             'closes', closes) ORDER BY weekday)) FROM control_center.support_hours), p_reason, p_ip, p_correlation);
    RETURN 'OK';
EXCEPTION WHEN invalid_datetime_format OR invalid_text_representation OR datetime_field_overflow THEN
    RETURN 'HOURS';
END;
$$;

CREATE FUNCTION control_center.support_holiday_list() RETURNS TABLE(holiday_on date, name text)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM control_center.require('PLATFORM_SUPPORT_VIEW');
    RETURN QUERY
    SELECT h.holiday_on, h.name FROM control_center.support_holidays h
    WHERE h.holiday_on >= (now() AT TIME ZONE 'Asia/Kolkata')::date - 365
    ORDER BY h.holiday_on;
END;
$$;

CREATE FUNCTION control_center.support_holiday_add(p_on date, p_name text, p_reason text, p_ip text, p_correlation text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    PERFORM control_center.require('CC_SLA_MANAGE');
    IF EXISTS (SELECT 1 FROM control_center.support_holidays WHERE holiday_on = p_on) THEN
        RETURN 'DUPLICATE';
    END IF;
    INSERT INTO control_center.support_holidays (holiday_on, name) VALUES (p_on, btrim(p_name));
    PERFORM control_center.record_event('SUPPORT_HOLIDAY_ADDED', 'SupportHoliday', p_on::text, NULL,
        jsonb_build_object('name', btrim(p_name)), p_reason, p_ip, p_correlation);
    RETURN 'OK';
END;
$$;

CREATE FUNCTION control_center.support_holiday_remove(p_on date, p_reason text, p_ip text, p_correlation text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    removed text;
BEGIN
    PERFORM control_center.require('CC_SLA_MANAGE');
    DELETE FROM control_center.support_holidays WHERE holiday_on = p_on RETURNING name INTO removed;
    IF removed IS NULL THEN
        RETURN 'NOT_FOUND';
    END IF;
    PERFORM control_center.record_event('SUPPORT_HOLIDAY_REMOVED', 'SupportHoliday', p_on::text,
        jsonb_build_object('name', removed), NULL, p_reason, p_ip, p_correlation);
    RETURN 'OK';
END;
$$;

REVOKE ALL ON ALL FUNCTIONS IN SCHEMA control_center FROM PUBLIC;
GRANT EXECUTE ON FUNCTION
    control_center.support_ticket_page(text, text, text, text, text, boolean, uuid, integer, integer),
    control_center.support_ticket_get(uuid), control_center.support_ticket_activity(uuid),
    control_center.support_categories(), control_center.support_assignees(),
    control_center.support_ticket_triage(uuid, bigint, text, text, text), control_center.support_ticket_assign(uuid, uuid),
    control_center.sla_breaches_due(), control_center.sla_policy_list(),
    control_center.sla_policy_save(text, bigint, integer, integer, text, text, text),
    control_center.support_hours_list(), control_center.support_hours_save(jsonb, text, text, text),
    control_center.support_holiday_list(), control_center.support_holiday_add(date, text, text, text, text),
    control_center.support_holiday_remove(date, text, text, text)
TO ${approle};
