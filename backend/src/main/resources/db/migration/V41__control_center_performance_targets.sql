-- Targets on department performance. A target is set for a department and a measure, at least or at most a figure, from
-- a month on, by someone holding CC_PERFORMANCE_MANAGE who is not in that department. A complete month is recorded with
-- the target it had then and whether it was met; a department that missed any is told, and so is someone outside it.

CREATE TABLE control_center.performance_targets (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    department_id uuid NOT NULL REFERENCES control_center.departments (id),
    measure_code text NOT NULL REFERENCES control_center.performance_measures (code),
    from_month date NOT NULL CHECK (from_month = date_trunc('month', from_month)::date),
    -- NONE: no target from this month on.
    comparison text NOT NULL CHECK (comparison IN ('AT_LEAST', 'AT_MOST', 'NONE')),
    value numeric CHECK (value >= 0),
    reason text NOT NULL CHECK (length(btrim(reason)) BETWEEN 1 AND 500),
    set_by uuid NOT NULL REFERENCES control_center.employees (id),
    set_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT ck_performance_targets_value CHECK ((comparison = 'NONE') = (value IS NULL)),
    CONSTRAINT uq_performance_targets UNIQUE (department_id, measure_code, from_month)
);
CREATE INDEX ix_performance_targets_measure ON control_center.performance_targets (measure_code);
CREATE INDEX ix_performance_targets_set_by ON control_center.performance_targets (set_by);
ALTER TABLE control_center.performance_targets ENABLE ROW LEVEL SECURITY;

-- A recorded month keeps the target it had and whether it was met. A team's figures have no target.
ALTER TABLE control_center.performance_figures
    ADD COLUMN target_comparison text CHECK (target_comparison IN ('AT_LEAST', 'AT_MOST')),
    ADD COLUMN target_value numeric,
    ADD COLUMN met boolean;

INSERT INTO control_center.notification_types (code, name, description, position)
SELECT 'PERFORMANCE_TARGET_MISSED', 'A department missed a target',
       'A department you lead, or whose targets you set, missed a performance target last month.',
       (SELECT max(position) FROM control_center.notification_types) + 1;

-- The target a department had for a measure in a month: the latest set from that month or before. None, or NONE: no target.
CREATE FUNCTION control_center.performance_target_for(p_department uuid, p_measure text, p_month date,
        OUT comparison text, OUT value numeric)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT NULLIF(t.comparison, 'NONE'), t.value
    FROM control_center.performance_targets t
    WHERE t.department_id = p_department AND t.measure_code = p_measure AND t.from_month <= p_month
    ORDER BY t.from_month DESC LIMIT 1;
$$;

-- Whether a figure met its target. Nothing when there was no target or nothing to measure.
CREATE FUNCTION control_center.performance_met(p_comparison text, p_target numeric, p_value numeric) RETURNS boolean
    LANGUAGE sql IMMUTABLE
    AS $$
    SELECT CASE WHEN p_value IS NULL OR p_target IS NULL THEN NULL
                WHEN p_comparison = 'AT_LEAST' THEN p_value >= p_target
                WHEN p_comparison = 'AT_MOST' THEN p_value <= p_target END;
$$;

-- Who is told that a department missed a target: its head, and everyone who sets targets and is not in it. When nobody
-- who sets targets is outside it, the Super Admins (outside it if any are) are told instead, so that someone who did not
-- miss the target always hears of it.
CREATE FUNCTION control_center.performance_miss_recipients(p_department uuid) RETURNS uuid[]
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    outside uuid[];
    supers uuid[];
BEGIN
    SELECT array_agg(e.id) INTO outside
    FROM unnest(control_center.holders_of('CC_PERFORMANCE_MANAGE')) holder
    JOIN control_center.employees e ON e.id = holder
    WHERE e.department_id IS DISTINCT FROM p_department;
    IF COALESCE(cardinality(outside), 0) = 0 THEN
        SELECT array_agg(DISTINCT e.id ORDER BY e.id) FILTER (WHERE e.department_id IS DISTINCT FROM p_department),
               array_agg(DISTINCT e.id ORDER BY e.id)
        INTO outside, supers
        FROM control_center.roles r
        JOIN control_center.employee_roles er ON er.role_id = r.id AND er.ended_at IS NULL
        JOIN control_center.employees e ON e.id = er.employee_id AND e.status <> 'EXITED'
        JOIN platform_admins a ON a.user_id = e.user_id AND a.deactivated_at IS NULL
        WHERE r.is_super AND r.active;
        IF COALESCE(cardinality(outside), 0) = 0 THEN
            outside := supers;
        END IF;
    END IF;
    RETURN array_cat(outside, ARRAY(SELECT d.head_id FROM control_center.departments d
                                   WHERE d.id = p_department AND d.head_id IS NOT NULL));
END;
$$;

-- Records every complete month of the last twelve not yet recorded, each figure with the target it had then, and tells
-- each department that missed a target in the latest month recorded. Returns how many months it recorded.
CREATE OR REPLACE FUNCTION control_center.performance_record_due() RETURNS integer
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public' SET jit TO off
    AS $$
DECLARE
    this_month date := date_trunc('month', now() AT TIME ZONE 'Asia/Kolkata')::date;
    last_month date := (date_trunc('month', now() AT TIME ZONE 'Asia/Kolkata') - interval '1 month')::date;
    due_month date;
    recorded integer := 0;
    missed record;
BEGIN
    FOR due_month IN SELECT generate_series(this_month - interval '12 months', this_month - interval '1 month',
                                            interval '1 month')::date LOOP
        CONTINUE WHEN EXISTS (SELECT 1 FROM control_center.performance_figures f WHERE f.month = due_month);
        INSERT INTO control_center.performance_figures (month, department_id, team_id, measure_code, value, basis,
            target_comparison, target_value, met)
        SELECT due_month, c.department_id, c.team_id, c.measure_code, c.value, c.basis,
               t.comparison, t.value, control_center.performance_met(t.comparison, t.value, c.value)
        FROM control_center.performance_compute(due_month) c
        LEFT JOIN LATERAL control_center.performance_target_for(c.department_id, c.measure_code, due_month) t
               ON c.team_id IS NULL
        ON CONFLICT DO NOTHING;
        recorded := recorded + 1;
        -- Only last month is news; months recorded the first time are history.
        CONTINUE WHEN due_month <> last_month;
        FOR missed IN
            SELECT d.id, d.name, string_agg(m.name, ', ' ORDER BY m.position) AS measures, count(*) AS n
            FROM control_center.performance_figures f
            JOIN control_center.departments d ON d.id = f.department_id
            JOIN control_center.performance_measures m ON m.code = f.measure_code
            WHERE f.month = due_month AND f.team_id IS NULL AND f.met = false
            GROUP BY d.id, d.name
        LOOP
            PERFORM control_center.notify(control_center.performance_miss_recipients(missed.id), NULL,
                'PERFORMANCE_TARGET_MISSED',
                format('%s missed %s %s in %s', missed.name, missed.n,
                       CASE WHEN missed.n = 1 THEN 'target' ELSE 'targets' END, to_char(due_month, 'Mon YYYY')),
                format('Missed: %s.', missed.measures),
                '/platform/performance?department=' || missed.id);
        END LOOP;
    END LOOP;
    RETURN recorded;
END;
$$;

-- Sets a department's target for a measure from a month on, this month or later. NONE takes the target away from then.
CREATE FUNCTION control_center.performance_target_save(p_department uuid, p_measure text, p_comparison text,
        p_value numeric, p_from_month date, p_reason text, p_ip text, p_correlation text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    department control_center.departments%ROWTYPE;
    measure control_center.performance_measures%ROWTYPE;
    me uuid := control_center.my_employee();
    this_month date := date_trunc('month', now() AT TIME ZONE 'Asia/Kolkata')::date;
    starts date := date_trunc('month', p_from_month)::date;
    before control_center.performance_targets%ROWTYPE;
    saved control_center.performance_targets%ROWTYPE;
BEGIN
    PERFORM control_center.require('CC_PERFORMANCE_MANAGE');
    SELECT * INTO department FROM control_center.departments WHERE id = p_department AND active;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    -- Nobody sets the targets their own department is measured against.
    IF EXISTS (SELECT 1 FROM control_center.employees e WHERE e.id = me AND e.department_id = p_department) THEN
        RETURN 'OWN_DEPARTMENT';
    END IF;
    SELECT * INTO measure FROM control_center.performance_measures
    WHERE code = p_measure AND (department_code IS NULL OR department_code = department.code);
    IF NOT FOUND THEN
        RETURN 'MEASURE';
    END IF;
    IF p_comparison IS NULL OR p_comparison NOT IN ('AT_LEAST', 'AT_MOST', 'NONE') THEN
        RETURN 'COMPARISON';
    END IF;
    IF (p_comparison = 'NONE') <> (p_value IS NULL) OR p_value < 0
       OR (measure.unit = 'PERCENT' AND p_value > 100) THEN
        RETURN 'VALUE';
    END IF;
    IF starts IS NULL OR starts < this_month THEN
        RETURN 'PAST';
    END IF;
    IF p_reason IS NULL OR length(btrim(p_reason)) NOT BETWEEN 1 AND 500 THEN
        RETURN 'REASON';
    END IF;
    SELECT * INTO before FROM control_center.performance_targets
    WHERE department_id = p_department AND measure_code = p_measure AND performance_targets.from_month = starts;
    INSERT INTO control_center.performance_targets (department_id, measure_code, from_month, comparison, value, reason,
        set_by)
    VALUES (p_department, p_measure, starts, p_comparison, p_value, btrim(p_reason), me)
    ON CONFLICT ON CONSTRAINT uq_performance_targets DO UPDATE
        SET comparison = EXCLUDED.comparison, value = EXCLUDED.value, reason = EXCLUDED.reason,
            set_by = EXCLUDED.set_by, set_at = now()
    RETURNING * INTO saved;
    PERFORM control_center.record_event('PERFORMANCE_TARGET_SET', 'PERFORMANCE_TARGET', saved.id::text,
        CASE WHEN before.id IS NULL THEN NULL
             ELSE jsonb_build_object('comparison', before.comparison, 'value', before.value) END,
        jsonb_build_object('department', department.name, 'measure', p_measure, 'fromMonth', starts,
                           'comparison', saved.comparison, 'value', saved.value),
        btrim(p_reason), p_ip, p_correlation);
    RETURN 'OK';
END;
$$;

-- A department's targets, every one set and from when, for whoever sees the department as a whole.
CREATE FUNCTION control_center.performance_targets_of(p_department uuid)
    RETURNS TABLE(measure_code text, comparison text, value numeric, from_month date, set_by text,
        set_at timestamp with time zone, reason text)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    IF NOT EXISTS (SELECT 1 FROM control_center.performance_units() u
                   WHERE u.department_id = p_department AND u.team_id IS NULL) THEN
        RETURN;
    END IF;
    RETURN QUERY
    SELECT t.measure_code, t.comparison, t.value, t.from_month, control_center.employee_name(t.set_by), t.set_at, t.reason
    FROM control_center.performance_targets t
    JOIN control_center.performance_measures m ON m.code = t.measure_code
    WHERE t.department_id = p_department
    ORDER BY m.position, t.from_month;
END;
$$;

-- The scorecard, now with each figure's target and whether it was met: as recorded for a complete month, as it stands for
-- the current one.
DROP FUNCTION control_center.performance_scorecard(uuid, uuid, integer);
CREATE FUNCTION control_center.performance_scorecard(p_department uuid, p_team uuid, p_months integer)
    RETURNS TABLE(month date, so_far boolean, measure_code text, value numeric, basis bigint, target_comparison text,
        target_value numeric, met boolean)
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
    SELECT f.month, false, f.measure_code, f.value, f.basis, f.target_comparison, f.target_value, f.met
    FROM control_center.performance_figures f
    WHERE f.department_id = p_department AND f.team_id IS NOT DISTINCT FROM p_team
      AND f.month >= (this_month - make_interval(months => months))::date AND f.month < this_month
    UNION ALL
    SELECT this_month, true, c.measure_code, c.value, c.basis, t.comparison, t.value,
           control_center.performance_met(t.comparison, t.value, c.value)
    FROM control_center.performance_compute(this_month) c
    LEFT JOIN LATERAL control_center.performance_target_for(c.department_id, c.measure_code, this_month) t
           ON c.team_id IS NULL
    WHERE c.department_id = p_department AND c.team_id IS NOT DISTINCT FROM p_team
    ORDER BY 1, 3;
END;
$$;

-- The Department performance dataset: complete months as recorded, for each department and team.
INSERT INTO control_center.datasets (code, name, description, owner_permission, grain, position) VALUES
    ('PERFORMANCE', 'Department performance',
     'Each department''s and team''s measures for each complete month, as recorded, with the target and whether it was met.',
     'CC_PERFORMANCE_MANAGE', 'One row per department or team, measure and month',
     (SELECT max(position) + 1 FROM control_center.datasets));

INSERT INTO control_center.dataset_columns (dataset_code, name, label, type, description, position) VALUES
    ('PERFORMANCE', 'month', 'Month', 'MONTH', 'The month measured', 1),
    ('PERFORMANCE', 'department', 'Department', 'TEXT', 'The department, or the team''s department', 2),
    ('PERFORMANCE', 'team', 'Team', 'TEXT', 'The team, or empty for the department as a whole', 3),
    ('PERFORMANCE', 'measure', 'Measure', 'TEXT', 'What was measured', 4),
    ('PERFORMANCE', 'unit', 'Unit', 'TEXT', 'Count, percent, hours, days or rupees', 5),
    ('PERFORMANCE', 'value', 'Value', 'NUMBER', 'Empty when there was nothing to measure', 6),
    ('PERFORMANCE', 'basis', 'Of how many', 'NUMBER', 'How many records a share or a median is of', 7),
    ('PERFORMANCE', 'target', 'Target', 'NUMBER', 'The target it had, if any', 8),
    ('PERFORMANCE', 'targetMet', 'Target met', 'BOOLEAN', 'Empty without a target or a value', 9);

CREATE FUNCTION control_center.ds_performance(p_from date, p_to date) RETURNS SETOF jsonb
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT jsonb_build_object(
        'month', to_char(f.month, 'YYYY-MM'), 'department', d.name, 'team', t.name, 'measure', m.name,
        'unit', initcap(m.unit), 'value', f.value, 'basis', f.basis, 'target', f.target_value, 'targetMet', f.met)
    FROM control_center.performance_figures f
    JOIN control_center.departments d ON d.id = f.department_id
    LEFT JOIN control_center.teams t ON t.id = f.team_id
    JOIN control_center.performance_measures m ON m.code = f.measure_code
    WHERE f.month BETWEEN date_trunc('month', p_from)::date AND date_trunc('month', p_to)::date
    ORDER BY f.month, d.name, t.name NULLS FIRST, m.position;
$$;

CREATE OR REPLACE FUNCTION control_center.dataset_rows(p_code text, p_from date, p_to date) RETURNS SETOF jsonb
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    PERFORM control_center.require_employee();
    IF NOT control_center.dataset_readable(p_code) OR p_from IS NULL OR p_to IS NULL OR p_from > p_to THEN
        RETURN;
    END IF;
    IF p_code = 'CUSTOMERS' THEN
        RETURN QUERY SELECT * FROM control_center.ds_customers(p_from, p_to);
    ELSIF p_code = 'USAGE' THEN
        RETURN QUERY SELECT * FROM control_center.ds_usage(p_from, p_to);
    ELSIF p_code = 'SUPPORT' THEN
        RETURN QUERY SELECT * FROM control_center.ds_support(p_from, p_to);
    ELSIF p_code = 'SALES' THEN
        RETURN QUERY SELECT * FROM control_center.ds_sales(p_from, p_to);
    ELSIF p_code = 'PERFORMANCE' THEN
        RETURN QUERY SELECT * FROM control_center.ds_performance(p_from, p_to);
    END IF;
END;
$$;

REVOKE ALL ON ALL FUNCTIONS IN SCHEMA control_center FROM PUBLIC;
GRANT EXECUTE ON FUNCTION control_center.performance_scorecard(uuid, uuid, integer) TO ${approle};
GRANT EXECUTE ON FUNCTION control_center.performance_target_save(uuid, text, text, numeric, date, text, text, text)
    TO ${approle};
GRANT EXECUTE ON FUNCTION control_center.performance_targets_of(uuid) TO ${approle};
