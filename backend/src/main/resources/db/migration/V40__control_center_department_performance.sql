-- Department performance: a fixed set of measures over each department's own records, month by month. A complete month's
-- figures are recorded once, early in the next month, and never worked out again, so a later change to a record does not
-- rewrite a month already reported. The current month is worked out when it is read, and is shown as so far.
-- Months are India time. Figures are for departments and teams only, never for a person.

INSERT INTO control_center.permissions (code, area, description, scopable) VALUES
    ('CC_PERFORMANCE_VIEW', 'Organisation', 'Read departments'' performance, as far as the role reaches', true),
    ('CC_PERFORMANCE_OWN', 'Organisation', 'Read the performance of one''s own department', false),
    ('CC_PERFORMANCE_MANAGE', 'Organisation', 'Read every department''s performance and set its targets', false);

INSERT INTO control_center.role_permissions (role_id, permission_code)
SELECT r.id, p FROM control_center.roles r,
     unnest(ARRAY['CC_PERFORMANCE_VIEW', 'CC_PERFORMANCE_MANAGE']) p
WHERE r.code = 'BUSINESS_ADMINISTRATOR'
ON CONFLICT DO NOTHING;
INSERT INTO control_center.role_permissions (role_id, permission_code)
SELECT r.id, 'CC_PERFORMANCE_OWN' FROM control_center.roles r
WHERE r.code IN ('SUPPORT_MANAGER', 'SALES_MANAGER', 'HR_MANAGER', 'SECURITY_MANAGER')
ON CONFLICT DO NOTHING;
INSERT INTO control_center.role_permissions (role_id, permission_code)
SELECT r.id, 'CC_PERFORMANCE_VIEW' FROM control_center.roles r WHERE r.code IN ('DEPARTMENT_LEAD', 'READ_ONLY_AUDITOR')
ON CONFLICT DO NOTHING;

-- What is measured. A measure with no department is measured for every department and team; one with a department code
-- only for the department with that code, as a whole.
CREATE TABLE control_center.performance_measures (
    code text PRIMARY KEY,
    department_code text,
    name text NOT NULL,
    description text NOT NULL,
    unit text NOT NULL CHECK (unit IN ('COUNT', 'PERCENT', 'HOURS', 'DAYS', 'RUPEES')),
    better text NOT NULL CHECK (better IN ('HIGHER', 'LOWER')),
    position integer NOT NULL
);
ALTER TABLE control_center.performance_measures ENABLE ROW LEVEL SECURITY;

INSERT INTO control_center.performance_measures (code, department_code, name, description, unit, better, position) VALUES
    ('TASKS_FINISHED', NULL, 'Tasks finished', 'Tasks moved to a finished state in the month.', 'COUNT', 'HIGHER', 1),
    ('TASKS_ON_TIME', NULL, 'Tasks finished on time',
     'Of the tasks finished in the month that had a due date, the share finished by it.', 'PERCENT', 'HIGHER', 2),
    ('TASKS_OVERDUE', NULL, 'Tasks overdue at month end',
     'Tasks not finished or cancelled when the month ended, whose due date had passed.', 'COUNT', 'LOWER', 3),
    ('APPROVALS_DECIDED', NULL, 'Approvals decided', 'Approval requests approved or refused in the month.', 'COUNT',
     'HIGHER', 4),
    ('APPROVAL_HOURS', NULL, 'Hours to decide an approval',
     'The median time from asking to deciding, for approvals decided in the month.', 'HOURS', 'LOWER', 5),
    ('ESCALATIONS', NULL, 'Escalations', 'Approvals and tasks escalated in the month because they waited too long.',
     'COUNT', 'LOWER', 6),
    ('TICKETS_RESOLVED', 'SUPPORT', 'Tickets resolved', 'Customers'' tickets resolved in the month.', 'COUNT', 'HIGHER', 10),
    ('FIRST_RESPONSE_MET', 'SUPPORT', 'First responses on time',
     'Of the tickets first answered in the month, the share answered within their target.', 'PERCENT', 'HIGHER', 11),
    ('RESOLUTION_MET', 'SUPPORT', 'Resolutions on time',
     'Of the tickets resolved in the month, the share resolved within their target.', 'PERCENT', 'HIGHER', 12),
    ('DEALS_WON', 'SALES', 'Deals won', 'Deals won in the month.', 'COUNT', 'HIGHER', 20),
    ('WON_VALUE', 'SALES', 'Value won', 'The yearly value of the deals won in the month.', 'RUPEES', 'HIGHER', 21),
    ('WIN_RATE', 'SALES', 'Win rate', 'Of the deals closed in the month, the share won.', 'PERCENT', 'HIGHER', 22),
    ('DAYS_TO_CLOSE', 'SALES', 'Days to win a deal',
     'The median time from opening a deal to winning it, for deals won in the month.', 'DAYS', 'LOWER', 23),
    ('PIPELINE_VALUE', 'SALES', 'Open pipeline at month end', 'The yearly value of the deals open when the month ended.',
     'RUPEES', 'HIGHER', 24),
    ('HIRES', 'HR', 'Hires', 'Candidates hired in the month.', 'COUNT', 'HIGHER', 30),
    ('DAYS_TO_HIRE', 'HR', 'Days to hire',
     'The median time from a candidate being added to being hired, for hires in the month.', 'DAYS', 'LOWER', 31),
    ('OPENINGS_FILLED', 'HR', 'Openings filled', 'Openings filled in the month.', 'COUNT', 'HIGHER', 32),
    ('LEAVE_ON_TIME', 'HR', 'Leave decided on time',
     'Of the leave requests decided in the month, the share decided within two working days.', 'PERCENT', 'HIGHER', 33),
    ('VULNERABILITIES_ON_TIME', 'SECURITY', 'Vulnerabilities fixed on time',
     'Of the vulnerabilities fixed in the month, the share fixed by their due date.', 'PERCENT', 'HIGHER', 40),
    ('VULNERABILITIES_OVERDUE', 'SECURITY', 'Vulnerabilities overdue at month end',
     'Vulnerabilities still to fix when the month ended, whose due date had passed.', 'COUNT', 'LOWER', 41),
    ('INCIDENTS_CLOSED', 'SECURITY', 'Incidents closed', 'Security incidents closed in the month.', 'COUNT', 'HIGHER', 42),
    ('REVIEWS_ON_TIME', 'SECURITY', 'Access reviews on time',
     'Of the access reviews closed in the month, the share closed by their due date.', 'PERCENT', 'HIGHER', 43),
    ('DATASET_REQUESTS_DECIDED', 'ANALYTICS', 'Dataset requests decided',
     'Requests to open a dataset to a role, opened or refused in the month.', 'COUNT', 'HIGHER', 50),
    ('DATASET_REQUEST_DAYS', 'ANALYTICS', 'Days to decide a dataset request',
     'The median time from asking to deciding, for dataset requests decided in the month.', 'DAYS', 'LOWER', 51);

-- Complete months' figures, as they were when recorded. A team's row has its team; a department's has none.
CREATE TABLE control_center.performance_figures (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    month date NOT NULL CHECK (month = date_trunc('month', month)::date),
    department_id uuid NOT NULL REFERENCES control_center.departments (id),
    team_id uuid REFERENCES control_center.teams (id),
    measure_code text NOT NULL REFERENCES control_center.performance_measures (code),
    -- No value when there was nothing to measure, such as a share of no tasks.
    value numeric,
    -- How many records a share or a median is of.
    basis bigint,
    recorded_at timestamp with time zone DEFAULT now() NOT NULL
);
CREATE UNIQUE INDEX uq_performance_figures ON control_center.performance_figures (month, department_id, team_id, measure_code)
    NULLS NOT DISTINCT;
CREATE INDEX ix_performance_figures_department ON control_center.performance_figures (department_id, month);
CREATE INDEX ix_performance_figures_team ON control_center.performance_figures (team_id);
CREATE INDEX ix_performance_figures_measure ON control_center.performance_figures (measure_code);
ALTER TABLE control_center.performance_figures ENABLE ROW LEVEL SECURITY;

-- The day a number of working days after another: weekdays that are not HR's holidays.
CREATE FUNCTION control_center.working_day_after(p_day date, p_days integer) RETURNS date
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT d::date FROM generate_series(p_day + 1, p_day + 60, interval '1 day') d
    WHERE extract(isodow FROM d) < 6
      AND NOT EXISTS (SELECT 1 FROM control_center.hr_holidays h WHERE h.holiday_on = d::date)
    ORDER BY d OFFSET greatest(p_days, 1) - 1 LIMIT 1;
$$;

-- One month's figures, worked out from the records as they are now: for every active department and team, the measures
-- for everyone, and for each department its own.
CREATE FUNCTION control_center.performance_compute(p_month date)
    RETURNS TABLE(department_id uuid, team_id uuid, measure_code text, value numeric, basis bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public' SET jit TO off
    AS $$
#variable_conflict use_column
DECLARE
    month_start date := date_trunc('month', p_month)::date;
    next_month date := (date_trunc('month', p_month) + interval '1 month')::date;
    from_at timestamp with time zone := month_start::timestamp AT TIME ZONE 'Asia/Kolkata';
    to_at timestamp with time zone := next_month::timestamp AT TIME ZONE 'Asia/Kolkata';
BEGIN
    -- For everyone: tasks, approvals and escalations, which carry their department and team.
    RETURN QUERY
    WITH units AS (
        SELECT d.id AS dep, NULL::uuid AS team FROM control_center.departments d WHERE d.active
        UNION ALL
        SELECT t.department_id, t.id FROM control_center.teams t
        JOIN control_center.departments d ON d.id = t.department_id AND d.active WHERE t.active
    ),
    finished AS (
        SELECT u.dep, u.team, count(*) AS n,
               count(*) FILTER (WHERE k.due_on IS NOT NULL) AS dated,
               count(*) FILTER (WHERE (k.closed_at AT TIME ZONE 'Asia/Kolkata')::date <= k.due_on) AS on_time
        FROM units u
        JOIN control_center.tasks k ON k.department_id = u.dep AND (u.team IS NULL OR k.team_id = u.team)
        JOIN control_center.workflow_states s ON s.id = k.state_id AND s.category = 'DONE'
        WHERE k.closed_at >= from_at AND k.closed_at < to_at
        GROUP BY u.dep, u.team
    ),
    overdue AS (
        SELECT u.dep, u.team, count(*) AS n
        FROM units u
        JOIN control_center.tasks k ON k.department_id = u.dep AND (u.team IS NULL OR k.team_id = u.team)
        WHERE k.created_at < to_at AND k.due_on < next_month AND (k.closed_at IS NULL OR k.closed_at >= to_at)
        GROUP BY u.dep, u.team
    ),
    decided AS (
        SELECT u.dep, u.team, count(*) AS n,
               percentile_cont(0.5) WITHIN GROUP (ORDER BY extract(epoch FROM q.decided_at - q.created_at) / 3600) AS hours
        FROM units u
        JOIN control_center.approval_requests q ON q.department_id = u.dep AND (u.team IS NULL OR q.team_id = u.team)
        WHERE q.status IN ('APPROVED', 'REJECTED') AND q.decided_at >= from_at AND q.decided_at < to_at
        GROUP BY u.dep, u.team
    ),
    escalated AS (
        SELECT u.dep, u.team, count(*) AS n
        FROM units u
        JOIN (SELECT COALESCE(q.department_id, k.department_id) AS dep, COALESCE(q.team_id, k.team_id) AS team
              FROM control_center.escalations e
              LEFT JOIN control_center.approval_requests q ON q.id = e.request_id
              LEFT JOIN control_center.tasks k ON k.id = e.task_id
              WHERE e.escalated_at >= from_at AND e.escalated_at < to_at) x
          ON x.dep = u.dep AND (u.team IS NULL OR x.team = u.team)
        GROUP BY u.dep, u.team
    )
    SELECT u.dep, u.team, m.code,
           CASE m.code
               WHEN 'TASKS_FINISHED' THEN COALESCE(f.n, 0)
               WHEN 'TASKS_ON_TIME' THEN CASE WHEN f.dated > 0 THEN round(100.0 * f.on_time / f.dated, 1) END
               WHEN 'TASKS_OVERDUE' THEN COALESCE(o.n, 0)
               WHEN 'APPROVALS_DECIDED' THEN COALESCE(a.n, 0)
               WHEN 'APPROVAL_HOURS' THEN round(a.hours::numeric, 1)
               WHEN 'ESCALATIONS' THEN COALESCE(e.n, 0)
           END,
           CASE m.code
               WHEN 'TASKS_ON_TIME' THEN COALESCE(f.dated, 0)
               WHEN 'APPROVAL_HOURS' THEN COALESCE(a.n, 0)
           END
    FROM units u
    CROSS JOIN control_center.performance_measures m
    LEFT JOIN finished f ON f.dep = u.dep AND f.team IS NOT DISTINCT FROM u.team
    LEFT JOIN overdue o ON o.dep = u.dep AND o.team IS NOT DISTINCT FROM u.team
    LEFT JOIN decided a ON a.dep = u.dep AND a.team IS NOT DISTINCT FROM u.team
    LEFT JOIN escalated e ON e.dep = u.dep AND e.team IS NOT DISTINCT FROM u.team
    WHERE m.department_code IS NULL;

    -- Each department's own measures, for the department as a whole.
    RETURN QUERY
    WITH support AS (
        SELECT count(*) FILTER (WHERE s.resolved_at >= from_at AND s.resolved_at < to_at) AS resolved,
               count(*) FILTER (WHERE s.resolved_at >= from_at AND s.resolved_at < to_at
                   AND s.resolution_breached_at IS NULL) AS resolved_on_time,
               count(*) FILTER (WHERE s.first_responded_at >= from_at AND s.first_responded_at < to_at) AS answered,
               count(*) FILTER (WHERE s.first_responded_at >= from_at AND s.first_responded_at < to_at
                   AND s.first_response_breached_at IS NULL) AS answered_on_time
        FROM control_center.ticket_sla s
    ),
    sales AS (
        SELECT count(*) FILTER (WHERE o.stage = 'WON' AND o.closed_at >= from_at AND o.closed_at < to_at) AS won,
               count(*) FILTER (WHERE o.stage = 'LOST' AND o.closed_at >= from_at AND o.closed_at < to_at) AS lost,
               COALESCE(sum(o.value) FILTER (WHERE o.stage = 'WON' AND o.closed_at >= from_at AND o.closed_at < to_at), 0)
                   AS won_value,
               percentile_cont(0.5) WITHIN GROUP (ORDER BY extract(epoch FROM o.closed_at - o.created_at) / 86400)
                   FILTER (WHERE o.stage = 'WON' AND o.closed_at >= from_at AND o.closed_at < to_at) AS days,
               COALESCE(sum(o.value) FILTER (WHERE o.created_at < to_at AND (o.closed_at IS NULL OR o.closed_at >= to_at)), 0)
                   AS open_value
        FROM control_center.opportunities o
    ),
    hires AS (
        SELECT count(*) AS n,
               percentile_cont(0.5) WITHIN GROUP (ORDER BY extract(epoch FROM c.stage_changed_at - c.created_at) / 86400)
                   AS days
        FROM control_center.candidates c
        WHERE c.stage = 'HIRED' AND c.stage_changed_at >= from_at AND c.stage_changed_at < to_at
    ),
    leave AS (
        SELECT count(*) AS n,
               count(*) FILTER (WHERE (l.decided_at AT TIME ZONE 'Asia/Kolkata')::date
                   <= control_center.working_day_after((l.created_at AT TIME ZONE 'Asia/Kolkata')::date, 2)) AS on_time
        FROM control_center.leave_requests l
        WHERE l.status IN ('APPROVED', 'REJECTED') AND l.decided_at >= from_at AND l.decided_at < to_at
    ),
    vulnerabilities AS (
        SELECT count(*) FILTER (WHERE v.fixed_at >= from_at AND v.fixed_at < to_at) AS fixed,
               count(*) FILTER (WHERE v.fixed_at >= from_at AND v.fixed_at < to_at
                   AND (v.fixed_at AT TIME ZONE 'Asia/Kolkata')::date <= v.due_on) AS fixed_on_time,
               count(*) FILTER (WHERE v.created_at < to_at AND v.due_on < next_month
                   AND (v.fixed_at IS NULL OR v.fixed_at >= to_at) AND v.status NOT IN ('ACCEPTED', 'FALSE_POSITIVE'))
                   AS overdue
        FROM control_center.vulnerabilities v
    ),
    reviews AS (
        SELECT count(*) AS n, count(*) FILTER (WHERE (r.closed_at AT TIME ZONE 'Asia/Kolkata')::date <= r.due_on) AS on_time
        FROM control_center.access_reviews r
        WHERE r.closed_at >= from_at AND r.closed_at < to_at
    ),
    requests AS (
        SELECT count(*) AS n,
               percentile_cont(0.5) WITHIN GROUP (ORDER BY extract(epoch FROM a.decided_at - a.requested_at) / 86400) AS days
        FROM control_center.dataset_access a
        WHERE a.decided_at >= from_at AND a.decided_at < to_at
    )
    SELECT d.id, NULL::uuid, m.code,
           CASE m.code
               WHEN 'TICKETS_RESOLVED' THEN su.resolved
               WHEN 'FIRST_RESPONSE_MET' THEN CASE WHEN su.answered > 0
                   THEN round(100.0 * su.answered_on_time / su.answered, 1) END
               WHEN 'RESOLUTION_MET' THEN CASE WHEN su.resolved > 0
                   THEN round(100.0 * su.resolved_on_time / su.resolved, 1) END
               WHEN 'DEALS_WON' THEN sa.won
               WHEN 'WON_VALUE' THEN sa.won_value
               WHEN 'WIN_RATE' THEN CASE WHEN sa.won + sa.lost > 0 THEN round(100.0 * sa.won / (sa.won + sa.lost), 1) END
               WHEN 'DAYS_TO_CLOSE' THEN round(sa.days::numeric, 1)
               WHEN 'PIPELINE_VALUE' THEN sa.open_value
               WHEN 'HIRES' THEN h.n
               WHEN 'DAYS_TO_HIRE' THEN round(h.days::numeric, 1)
               WHEN 'OPENINGS_FILLED' THEN (SELECT count(*) FROM control_center.openings p
                   WHERE p.status = 'FILLED' AND p.closed_at >= from_at AND p.closed_at < to_at)
               WHEN 'LEAVE_ON_TIME' THEN CASE WHEN lv.n > 0 THEN round(100.0 * lv.on_time / lv.n, 1) END
               WHEN 'VULNERABILITIES_ON_TIME' THEN CASE WHEN vu.fixed > 0
                   THEN round(100.0 * vu.fixed_on_time / vu.fixed, 1) END
               WHEN 'VULNERABILITIES_OVERDUE' THEN vu.overdue
               WHEN 'INCIDENTS_CLOSED' THEN (SELECT count(*) FROM control_center.incidents i
                   WHERE i.closed_at >= from_at AND i.closed_at < to_at)
               WHEN 'REVIEWS_ON_TIME' THEN CASE WHEN rv.n > 0 THEN round(100.0 * rv.on_time / rv.n, 1) END
               WHEN 'DATASET_REQUESTS_DECIDED' THEN rq.n
               WHEN 'DATASET_REQUEST_DAYS' THEN round(rq.days::numeric, 1)
           END,
           CASE m.code
               WHEN 'FIRST_RESPONSE_MET' THEN su.answered
               WHEN 'RESOLUTION_MET' THEN su.resolved
               WHEN 'WIN_RATE' THEN sa.won + sa.lost
               WHEN 'DAYS_TO_CLOSE' THEN sa.won
               WHEN 'DAYS_TO_HIRE' THEN h.n
               WHEN 'LEAVE_ON_TIME' THEN lv.n
               WHEN 'VULNERABILITIES_ON_TIME' THEN vu.fixed
               WHEN 'REVIEWS_ON_TIME' THEN rv.n
               WHEN 'DATASET_REQUEST_DAYS' THEN rq.n
           END
    FROM control_center.departments d
    JOIN control_center.performance_measures m ON m.department_code = d.code
    CROSS JOIN support su CROSS JOIN sales sa CROSS JOIN hires h CROSS JOIN leave lv CROSS JOIN vulnerabilities vu
    CROSS JOIN reviews rv CROSS JOIN requests rq
    WHERE d.active;
END;
$$;

-- Records every complete month of the last twelve that is not yet recorded. Returns how many months it recorded.
CREATE FUNCTION control_center.performance_record_due() RETURNS integer
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public' SET jit TO off
    AS $$
DECLARE
    this_month date := date_trunc('month', now() AT TIME ZONE 'Asia/Kolkata')::date;
    due_month date;
    recorded integer := 0;
BEGIN
    FOR due_month IN SELECT generate_series(this_month - interval '12 months', this_month - interval '1 month',
                                        interval '1 month')::date LOOP
        CONTINUE WHEN EXISTS (SELECT 1 FROM control_center.performance_figures f WHERE f.month = due_month);
        INSERT INTO control_center.performance_figures (month, department_id, team_id, measure_code, value, basis)
        SELECT due_month, c.department_id, c.team_id, c.measure_code, c.value, c.basis
        FROM control_center.performance_compute(due_month) c
        ON CONFLICT DO NOTHING;
        recorded := recorded + 1;
    END LOOP;
    RETURN recorded;
END;
$$;

-- What the reader may see: whole departments (no team) and, within them or alone, teams. A role reaching everywhere sees
-- every department; one given over a department or a team sees that; one's own department needs CC_PERFORMANCE_OWN.
CREATE FUNCTION control_center.performance_units()
    RETURNS TABLE(department_id uuid, department_code text, department_name text, team_id uuid, team_name text)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public' SET jit TO off
    AS $$
#variable_conflict use_column
DECLARE
    reach record;
    own uuid;
BEGIN
    IF NOT EXISTS (SELECT 1 FROM platform_admins WHERE user_id = current_app_user_id() AND deactivated_at IS NULL) THEN
        RETURN;
    END IF;
    SELECT * INTO reach FROM control_center.reach_quiet(ARRAY['CC_PERFORMANCE_VIEW', 'CC_PERFORMANCE_MANAGE']);
    IF control_center.allowed('CC_PERFORMANCE_OWN') THEN
        SELECT e.department_id INTO own FROM control_center.employees e WHERE e.id = control_center.my_employee();
    END IF;
    RETURN QUERY
    WITH whole AS (
        SELECT d.id FROM control_center.departments d
        WHERE d.active AND (COALESCE(reach.everywhere, false) OR d.id = reach.department OR d.id = own)
    )
    SELECT d.id, d.code, d.name, NULL::uuid, NULL::text
    FROM control_center.departments d WHERE d.id IN (SELECT id FROM whole)
    UNION ALL
    SELECT d.id, d.code, d.name, t.id, t.name
    FROM control_center.teams t JOIN control_center.departments d ON d.id = t.department_id AND d.active
    WHERE t.active AND (t.department_id IN (SELECT id FROM whole) OR t.id = reach.team)
    ORDER BY 2, 5 NULLS FIRST;
END;
$$;

CREATE FUNCTION control_center.performance_measure_list()
    RETURNS TABLE(code text, department_code text, name text, description text, unit text, better text)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT m.code, m.department_code, m.name, m.description, m.unit, m.better
    FROM control_center.performance_measures m
    WHERE EXISTS (SELECT 1 FROM platform_admins a WHERE a.user_id = current_app_user_id() AND a.deactivated_at IS NULL)
    ORDER BY m.position;
$$;

-- A department's, or one of its teams', figures for the last p_months complete months as recorded, and the current month
-- so far. Nothing for a department or team the reader does not see.
CREATE FUNCTION control_center.performance_scorecard(p_department uuid, p_team uuid, p_months integer)
    RETURNS TABLE(month date, so_far boolean, measure_code text, value numeric, basis bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public' SET jit TO off
    AS $$
#variable_conflict use_column
DECLARE
    this_month date := date_trunc('month', now() AT TIME ZONE 'Asia/Kolkata')::date;
    months integer := least(greatest(COALESCE(p_months, 12), 1), 12);
BEGIN
    IF NOT EXISTS (SELECT 1 FROM control_center.performance_units() u
                   WHERE u.department_id = p_department AND u.team_id IS NOT DISTINCT FROM p_team) THEN
        RETURN;
    END IF;
    RETURN QUERY
    SELECT f.month, false, f.measure_code, f.value, f.basis
    FROM control_center.performance_figures f
    WHERE f.department_id = p_department AND f.team_id IS NOT DISTINCT FROM p_team
      AND f.month >= (this_month - make_interval(months => months))::date AND f.month < this_month
    UNION ALL
    SELECT this_month, true, c.measure_code, c.value, c.basis
    FROM control_center.performance_compute(this_month) c
    WHERE c.department_id = p_department AND c.team_id IS NOT DISTINCT FROM p_team
    ORDER BY 1, 3;
END;
$$;

REVOKE ALL ON ALL FUNCTIONS IN SCHEMA control_center FROM PUBLIC;
GRANT EXECUTE ON FUNCTION control_center.performance_record_due() TO ${approle};
GRANT EXECUTE ON FUNCTION control_center.performance_units() TO ${approle};
GRANT EXECUTE ON FUNCTION control_center.performance_measure_list() TO ${approle};
GRANT EXECUTE ON FUNCTION control_center.performance_scorecard(uuid, uuid, integer) TO ${approle};
