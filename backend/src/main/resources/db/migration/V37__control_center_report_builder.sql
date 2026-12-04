-- Slice 4c: the rest of the report builder. A second grouping column needs nothing here: the application groups a
-- dataset's rows. This adds:
--   * subscription history, kept by a trigger on every change of plan, billing cycle, status or cancellation, so that
--     the Customers and Usage datasets show each organisation's plan as it stood at the end of each month. Months before
--     the history began are rebuilt from paid invoices, and each row says where its plan came from;
--   * report schedules: a person subscribes themselves to a report, weekly or monthly. Each run is an ordinary export,
--     made as the subscriber with their own reason, and they are told by notification and email with a link, never the
--     figures. A subscriber who can no longer read the report has the schedule paused and is told why.

-- Subscription history --------------------------------------------------------------------------------------------------

CREATE TABLE control_center.subscription_history (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    organisation_id uuid NOT NULL REFERENCES tenants (id) ON DELETE CASCADE,
    subscription_id uuid NOT NULL REFERENCES subscriptions (id) ON DELETE CASCADE,
    plan_id uuid NOT NULL REFERENCES subscription_plans (id),
    billing_cycle text,
    status text NOT NULL,
    cancelled_at timestamp with time zone,
    valid_from timestamp with time zone NOT NULL DEFAULT now(),
    -- START: the state when the history began; CHANGE: recorded as it happened.
    source text NOT NULL CHECK (source IN ('START', 'CHANGE'))
);
CREATE INDEX ix_cc_subscription_history_tenant ON control_center.subscription_history (organisation_id, valid_from DESC);
CREATE INDEX ix_cc_subscription_history_subscription ON control_center.subscription_history (subscription_id);
CREATE INDEX ix_cc_subscription_history_plan ON control_center.subscription_history (plan_id);

ALTER TABLE control_center.subscription_history ENABLE ROW LEVEL SECURITY;

-- Whoever changes a subscription, the change is recorded: the trigger runs inside the same transaction.
CREATE FUNCTION control_center.subscription_history_record() RETURNS trigger
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    IF TG_OP = 'INSERT' OR NEW.plan_id IS DISTINCT FROM OLD.plan_id OR NEW.billing_cycle IS DISTINCT FROM OLD.billing_cycle
            OR NEW.status IS DISTINCT FROM OLD.status OR NEW.cancelled_at IS DISTINCT FROM OLD.cancelled_at THEN
        INSERT INTO control_center.subscription_history (organisation_id, subscription_id, plan_id, billing_cycle, status,
            cancelled_at, valid_from, source)
        VALUES (NEW.tenant_id, NEW.id, NEW.plan_id, NEW.billing_cycle, NEW.status, NEW.cancelled_at,
            CASE WHEN TG_OP = 'INSERT' THEN NEW.created_at ELSE now() END, 'CHANGE');
    END IF;
    RETURN NULL;
END;
$$;

CREATE TRIGGER subscription_history AFTER INSERT OR UPDATE ON subscriptions
    FOR EACH ROW EXECUTE FUNCTION control_center.subscription_history_record();

INSERT INTO control_center.subscription_history (organisation_id, subscription_id, plan_id, billing_cycle, status,
    cancelled_at, valid_from, source)
SELECT s.tenant_id, s.id, s.plan_id, s.billing_cycle, s.status, s.cancelled_at, now(), 'START' FROM subscriptions s;

-- An organisation's plan, billing cycle and status at a moment, and where they came from:
--   Recorded       from the history, once it began;
--   From invoices  before it: the latest invoice paid by then, which made it active on that plan;
--   Current        before it, with no invoice paid by then: on trial, on the first plan the history knows.
CREATE FUNCTION control_center.subscription_as_of(p_tenant uuid, p_at timestamp with time zone)
    RETURNS TABLE(plan_id uuid, billing_cycle text, status text, source text)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
DECLARE
    recorded control_center.subscription_history;
    first_known control_center.subscription_history;
    paid subscription_invoices;
BEGIN
    -- A START row holds from when the history began, so a moment before it is rebuilt.
    SELECT * INTO recorded FROM control_center.subscription_history h
    WHERE h.organisation_id = p_tenant AND h.valid_from <= p_at ORDER BY h.valid_from DESC LIMIT 1;
    SELECT * INTO first_known FROM control_center.subscription_history h
    WHERE h.organisation_id = p_tenant ORDER BY h.valid_from LIMIT 1;
    IF recorded.id IS NOT NULL THEN
        RETURN QUERY SELECT recorded.plan_id, recorded.billing_cycle, recorded.status, 'Recorded'::text;
        RETURN;
    END IF;
    SELECT * INTO paid FROM subscription_invoices v
    WHERE v.tenant_id = p_tenant AND v.status = 'PAID' AND v.paid_at <= p_at
      AND COALESCE(v.period_starts_at, v.issued_on::timestamp with time zone) <= p_at
    ORDER BY v.paid_at DESC LIMIT 1;
    IF paid.id IS NOT NULL THEN
        RETURN QUERY SELECT paid.plan_id, paid.billing_cycle, 'ACTIVE'::text, 'From invoices'::text;
        RETURN;
    END IF;
    RETURN QUERY
    SELECT COALESCE(first_known.plan_id, s.plan_id), NULL::text, 'TRIALING'::text, 'Current'::text
    FROM subscriptions s WHERE s.tenant_id = p_tenant;
END;
$$;

-- A plan's name and limits at a moment: its latest version saved by then, or as it is now when none was.
CREATE FUNCTION control_center.plan_as_of(p_plan uuid, p_at timestamp with time zone)
    RETURNS TABLE(name text, max_users integer, max_facilities integer, max_storage_mb integer,
        max_monthly_inspections integer)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT COALESCE(v.snapshot ->> 'name', p.name),
           CASE WHEN v.id IS NULL THEN p.max_users ELSE (v.snapshot ->> 'maxUsers')::integer END,
           CASE WHEN v.id IS NULL THEN p.max_facilities ELSE (v.snapshot ->> 'maxFacilities')::integer END,
           CASE WHEN v.id IS NULL THEN p.max_storage_mb ELSE (v.snapshot ->> 'maxStorageMb')::integer END,
           CASE WHEN v.id IS NULL THEN p.max_monthly_inspections
                ELSE (v.snapshot ->> 'maxMonthlyInspections')::integer END
    FROM subscription_plans p
    LEFT JOIN LATERAL (
        SELECT * FROM subscription_plan_versions x WHERE x.plan_id = p.id AND x.changed_at <= p_at
        ORDER BY x.version DESC LIMIT 1) v ON true
    WHERE p.id = p_plan;
$$;

-- Datasets: plans as they stood --------------------------------------------------------------------------------------

UPDATE control_center.dataset_columns SET description = 'The plan it was on at the month''s end'
WHERE dataset_code IN ('CUSTOMERS', 'USAGE') AND name = 'plan';
UPDATE control_center.dataset_columns SET description = 'Monthly or annual, at the month''s end'
WHERE dataset_code = 'CUSTOMERS' AND name = 'billingCycle';
UPDATE control_center.dataset_columns SET description = 'Trialing or active, at the month''s end'
WHERE dataset_code = 'CUSTOMERS' AND name = 'subscriptionStatus';
UPDATE control_center.dataset_columns SET description = description || ', as the plan stood at the month''s end'
WHERE dataset_code = 'USAGE' AND name IN ('maxUsers', 'maxFacilities', 'maxStorageMb', 'maxMonthlyInspections');

UPDATE control_center.dataset_columns SET position = position + 1 WHERE dataset_code = 'CUSTOMERS' AND position >= 8;
UPDATE control_center.dataset_columns SET position = position + 1 WHERE dataset_code = 'USAGE' AND position >= 4;
INSERT INTO control_center.dataset_columns (dataset_code, name, label, type, description, position) VALUES
    ('CUSTOMERS', 'planAsOf', 'Plan known from', 'TEXT',
     'Recorded; from invoices, before the history began; or current, when nothing older is known', 8),
    ('USAGE', 'planAsOf', 'Plan known from', 'TEXT',
     'Recorded; from invoices, before the history began; or current, when nothing older is known', 4);

UPDATE control_center.datasets SET description = 'What each organisation was invoiced and paid, with its plan at the time and any promotion code.'
WHERE code = 'CUSTOMERS';

-- The month's end, or now for the month under way.
CREATE FUNCTION control_center.month_end(p_starts date) RETURNS timestamp with time zone
    LANGUAGE sql STABLE SET search_path TO 'public'
    AS $$
    SELECT least(((p_starts + interval '1 month')::timestamp AT TIME ZONE 'Asia/Kolkata') - interval '1 microsecond', now());
$$;

CREATE OR REPLACE FUNCTION control_center.ds_customers(p_from date, p_to date) RETURNS SETOF jsonb
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    WITH months AS (
        SELECT m::date AS starts, (m + interval '1 month')::date AS ends
        FROM generate_series(date_trunc('month', p_from), date_trunc('month', p_to), interval '1 month') m)
    SELECT jsonb_build_object(
        'month', to_char(m.starts, 'YYYY-MM'), 'organisation', t.name, 'industry', t.industry,
        'country', t.country_code, 'plan', pl.name, 'billingCycle', a.billing_cycle, 'subscriptionStatus', a.status,
        'planAsOf', a.source,
        'invoices', COALESCE(i.invoices, 0), 'invoiced', COALESCE(i.invoiced, 0), 'discount', COALESCE(i.discount, 0),
        'promotionCodes', i.codes, 'paid', COALESCE(pay.paid, 0), 'failedPayments', COALESCE(pay.failed, 0),
        '_org', t.id)
    FROM months m
    JOIN tenants t ON t.created_at < m.ends
    JOIN subscriptions s ON s.tenant_id = t.id
    CROSS JOIN LATERAL control_center.subscription_as_of(t.id, control_center.month_end(m.starts)) a
    CROSS JOIN LATERAL control_center.plan_as_of(a.plan_id, control_center.month_end(m.starts)) pl
    LEFT JOIN LATERAL (
        SELECT count(*) AS invoices, sum(v.total) AS invoiced, sum(COALESCE(v.promotion_discount, 0)) AS discount,
               string_agg(DISTINCT v.promotion_code, ', ') AS codes
        FROM subscription_invoices v
        WHERE v.tenant_id = t.id AND v.status <> 'VOID' AND v.issued_on >= m.starts AND v.issued_on < m.ends) i ON true
    LEFT JOIN LATERAL (
        SELECT sum(x.amount) FILTER (WHERE x.status = 'SUCCEEDED') AS paid,
               count(*) FILTER (WHERE x.status = 'FAILED') AS failed
        FROM payment_transactions x
        WHERE x.tenant_id = t.id AND x.occurred_at >= m.starts AND x.occurred_at < m.ends) pay ON true
    ORDER BY m.starts, t.name;
$$;

CREATE OR REPLACE FUNCTION control_center.ds_usage(p_from date, p_to date) RETURNS SETOF jsonb
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    WITH months AS (
        SELECT m::date AS starts, (m + interval '1 month')::date AS ends
        FROM generate_series(date_trunc('month', p_from), date_trunc('month', p_to), interval '1 month') m)
    SELECT jsonb_build_object(
        'month', to_char(m.starts, 'YYYY-MM'), 'organisation', t.name, 'plan', pl.name, 'planAsOf', a.source,
        'users', u.users, 'maxUsers', pl.max_users, 'facilities', u.facilities, 'maxFacilities', pl.max_facilities,
        'storageMb', round(u.storage_bytes / 1048576.0, 1), 'maxStorageMb', pl.max_storage_mb,
        'inspections', u.inspections, 'maxMonthlyInspections', pl.max_monthly_inspections,
        'attachments', u.attachments,
        'usersUsedPercent', CASE WHEN pl.max_users > 0 THEN round(u.users * 100.0 / pl.max_users, 1) END,
        '_org', t.id)
    FROM months m
    CROSS JOIN tenants t
    JOIN subscriptions s ON s.tenant_id = t.id
    JOIN LATERAL (
        SELECT * FROM organisation_usage_snapshots h
        WHERE h.tenant_id = t.id AND h.taken_on >= m.starts AND h.taken_on < m.ends
        ORDER BY h.taken_on DESC LIMIT 1) u ON true
    CROSS JOIN LATERAL control_center.subscription_as_of(t.id, control_center.month_end(m.starts)) a
    CROSS JOIN LATERAL control_center.plan_as_of(a.plan_id, control_center.month_end(m.starts)) pl
    ORDER BY m.starts, t.name;
$$;

-- Report schedules ------------------------------------------------------------------------------------------------------

INSERT INTO control_center.notification_types (code, name, description, position)
SELECT x.code, x.name, x.description, (SELECT max(position) FROM control_center.notification_types) + x.n
FROM (VALUES
    (1, 'REPORT_DELIVERED', 'My scheduled report is ready', 'A report you subscribed to has run; its file is under Exports on the Reports page.'),
    (2, 'REPORT_SCHEDULE_PAUSED', 'My report schedule is paused',
     'A report you subscribed to could not run for you, and why.')) AS x(n, code, name, description);

CREATE TABLE control_center.report_schedules (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    report_id uuid NOT NULL REFERENCES control_center.report_definitions (id),
    employee_id uuid NOT NULL REFERENCES control_center.employees (id),
    frequency text NOT NULL CHECK (frequency IN ('WEEKLY', 'MONTHLY')),
    -- How many complete months each run covers, ending with the last one. A weekly run covers one.
    months integer NOT NULL CHECK (months BETWEEN 1 AND 12 AND (frequency = 'MONTHLY' OR months = 1)),
    reason text NOT NULL CHECK (btrim(reason) <> ''),
    status text NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'PAUSED')),
    paused_reason text,
    paused_at timestamp with time zone,
    next_run_at timestamp with time zone NOT NULL,
    last_run_at timestamp with time zone,
    last_export_id uuid REFERENCES control_center.analytics_exports (id),
    created_at timestamp with time zone NOT NULL DEFAULT now(),
    updated_at timestamp with time zone NOT NULL DEFAULT now(),
    version bigint NOT NULL DEFAULT 0,
    UNIQUE (report_id, employee_id),
    CHECK ((status = 'PAUSED') = (paused_reason IS NOT NULL))
);
CREATE INDEX ix_cc_report_schedules_due ON control_center.report_schedules (next_run_at) WHERE status = 'ACTIVE';
CREATE INDEX ix_cc_report_schedules_employee ON control_center.report_schedules (employee_id);
CREATE INDEX ix_cc_report_schedules_export ON control_center.report_schedules (last_export_id);

ALTER TABLE control_center.report_schedules ENABLE ROW LEVEL SECURITY;

-- The next run after a moment: Mondays, or the first of the month, at 09:00 India time.
CREATE FUNCTION control_center.report_schedule_next(p_frequency text, p_after timestamp with time zone)
    RETURNS timestamp with time zone
    LANGUAGE plpgsql STABLE SET search_path TO 'public'
    AS $$
DECLARE
    local timestamp := p_after AT TIME ZONE 'Asia/Kolkata';
    candidate timestamp;
BEGIN
    IF p_frequency = 'WEEKLY' THEN
        candidate := date_trunc('week', local) + interval '9 hours';
        IF candidate <= local THEN
            candidate := candidate + interval '7 days';
        END IF;
    ELSE
        candidate := date_trunc('month', local) + interval '9 hours';
        IF candidate <= local THEN
            candidate := candidate + interval '1 month';
        END IF;
    END IF;
    RETURN candidate AT TIME ZONE 'Asia/Kolkata';
END;
$$;

-- One's own schedules; a Super Admin sees everyone's.
CREATE FUNCTION control_center.report_schedule_list()
    RETURNS TABLE(id uuid, report_id uuid, report_number text, report_name text, dataset_code text, dataset_name text,
        subscriber text, mine boolean, frequency text, months integer, reason text, status text, paused_reason text,
        paused_at timestamp with time zone, next_run_at timestamp with time zone, last_run_at timestamp with time zone,
        last_export_id uuid, created_at timestamp with time zone, version bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
DECLARE
    me uuid := control_center.require_employee();
    super boolean := control_center.is_super(current_app_user_id());
BEGIN
    RETURN QUERY
    SELECT s.id, r.id, r.number, r.name, r.dataset_code, d.name, e.full_name, s.employee_id = me, s.frequency, s.months,
           s.reason, s.status, s.paused_reason, s.paused_at, s.next_run_at, s.last_run_at, s.last_export_id,
           s.created_at, s.version
    FROM control_center.report_schedules s
    JOIN control_center.report_definitions r ON r.id = s.report_id
    JOIN control_center.datasets d ON d.code = r.dataset_code
    JOIN control_center.employees e ON e.id = s.employee_id
    WHERE s.employee_id = me OR super
    ORDER BY s.employee_id = me DESC, r.name, e.full_name;
END;
$$;

-- Subscribes the caller to a report, or changes their schedule (p_version given), which also resumes a paused one. Only
-- for oneself, to a report one sees, over a dataset open to one, and only by someone who may export.
CREATE FUNCTION control_center.report_schedule_save(p_report uuid, p_version bigint, p_frequency text,
        p_months integer, p_reason text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    report control_center.report_definitions;
    current control_center.report_schedules;
    span integer := CASE WHEN p_frequency = 'WEEKLY' THEN 1 ELSE p_months END;
    saved uuid;
BEGIN
    PERFORM control_center.require('PLATFORM_ANALYTICS_EXPORT');
    SELECT * INTO report FROM control_center.report_definitions WHERE id = p_report AND deleted_at IS NULL;
    IF report.id IS NULL OR NOT (report.owner_id = me OR report.shared) THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF NOT control_center.dataset_readable(report.dataset_code) THEN
        RETURN 'NOT_OPEN';
    END IF;
    IF p_frequency IS NULL OR p_frequency NOT IN ('WEEKLY', 'MONTHLY') THEN
        RETURN 'FREQUENCY';
    END IF;
    IF span IS NULL OR span NOT BETWEEN 1 AND 12 THEN
        RETURN 'MONTHS';
    END IF;
    IF NULLIF(btrim(p_reason), '') IS NULL THEN
        RETURN 'REASON';
    END IF;
    SELECT * INTO current FROM control_center.report_schedules WHERE report_id = p_report AND employee_id = me FOR UPDATE;
    IF p_version IS NULL THEN
        IF current.id IS NOT NULL THEN
            RETURN 'SUBSCRIBED';
        END IF;
        INSERT INTO control_center.report_schedules (report_id, employee_id, frequency, months, reason, next_run_at)
        VALUES (p_report, me, p_frequency, span, btrim(p_reason), control_center.report_schedule_next(p_frequency, now()))
        RETURNING id INTO saved;
        PERFORM control_center.record_event('REPORT_SCHEDULED', 'ReportSchedule', saved::text, NULL,
            jsonb_build_object('report', report.number, 'frequency', p_frequency, 'months', span), btrim(p_reason),
            NULL, NULL);
        RETURN 'OK:' || saved;
    END IF;
    IF current.id IS NULL THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF current.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    UPDATE control_center.report_schedules SET frequency = p_frequency, months = span, reason = btrim(p_reason),
        status = 'ACTIVE', paused_reason = NULL, paused_at = NULL,
        next_run_at = control_center.report_schedule_next(p_frequency, now()), updated_at = now(), version = version + 1
    WHERE id = current.id;
    PERFORM control_center.record_event('REPORT_SCHEDULE_CHANGED', 'ReportSchedule', current.id::text,
        jsonb_build_object('frequency', current.frequency, 'months', current.months, 'status', current.status),
        jsonb_build_object('report', report.number, 'frequency', p_frequency, 'months', span, 'status', 'ACTIVE'),
        btrim(p_reason), NULL, NULL);
    RETURN 'OK:' || current.id;
END;
$$;

-- Only the subscriber stops their own schedule.
CREATE FUNCTION control_center.report_schedule_delete(p_id uuid, p_version bigint) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    current control_center.report_schedules;
BEGIN
    SELECT * INTO current FROM control_center.report_schedules WHERE id = p_id FOR UPDATE;
    IF current.id IS NULL THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF current.employee_id <> me THEN
        RETURN 'NOT_YOURS';
    END IF;
    IF current.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    DELETE FROM control_center.report_schedules WHERE id = p_id;
    PERFORM control_center.record_event('REPORT_SCHEDULE_STOPPED', 'ReportSchedule', p_id::text,
        jsonb_build_object('report', current.report_id, 'frequency', current.frequency, 'months', current.months),
        NULL, 'Schedule stopped', NULL, NULL);
    RETURN 'OK';
END;
$$;

-- For the job: schedules due to run, with whom to run them as. Nothing of the report or its rows.
CREATE FUNCTION control_center.report_schedules_due(p_limit integer)
    RETURNS TABLE(id uuid, report_id uuid, dataset_code text, user_id uuid, months integer, reason text,
        due_at timestamp with time zone, version bigint)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT s.id, s.report_id, r.dataset_code, e.user_id, s.months, s.reason, s.next_run_at, s.version
    FROM control_center.report_schedules s
    JOIN control_center.report_definitions r ON r.id = s.report_id
    JOIN control_center.employees e ON e.id = s.employee_id
    WHERE s.status = 'ACTIVE' AND s.next_run_at <= now()
    ORDER BY s.next_run_at
    LIMIT p_limit;
$$;

-- After a run, made as the subscriber: the export is theirs and of this schedule's report. Moves the schedule on and
-- tells them.
CREATE FUNCTION control_center.report_schedule_ran(p_id uuid, p_version bigint, p_export uuid) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    current control_center.report_schedules;
    report control_center.report_definitions;
BEGIN
    SELECT * INTO current FROM control_center.report_schedules WHERE id = p_id FOR UPDATE;
    IF current.id IS NULL OR current.employee_id <> me OR NOT EXISTS (
            SELECT 1 FROM control_center.analytics_exports x
            WHERE x.id = p_export AND x.exported_by = me AND x.report_id = current.report_id) THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF current.version <> p_version OR current.status <> 'ACTIVE' THEN
        RETURN 'STALE';
    END IF;
    SELECT * INTO report FROM control_center.report_definitions WHERE id = current.report_id;
    UPDATE control_center.report_schedules SET last_run_at = now(), last_export_id = p_export,
        next_run_at = control_center.report_schedule_next(frequency, greatest(next_run_at, now())),
        version = version + 1
    WHERE id = p_id;
    PERFORM control_center.notify(ARRAY[me], NULL, 'REPORT_DELIVERED', report.number || ' ' || report.name || ' is ready',
        'Your scheduled run of this report has made a file. It can be downloaded under Exports on the Reports page for seven days.',
        '/platform/reports');
    RETURN 'OK';
END;
$$;

-- For the job: pauses a schedule that could not run for its subscriber, and tells them why. The reason names no figure.
CREATE FUNCTION control_center.report_schedule_pause(p_id uuid, p_version bigint, p_reason text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    current control_center.report_schedules;
    report control_center.report_definitions;
BEGIN
    SELECT * INTO current FROM control_center.report_schedules WHERE id = p_id FOR UPDATE;
    IF current.id IS NULL OR current.version <> p_version OR current.status <> 'ACTIVE' THEN
        RETURN 'STALE';
    END IF;
    SELECT * INTO report FROM control_center.report_definitions WHERE id = current.report_id;
    UPDATE control_center.report_schedules SET status = 'PAUSED', paused_reason = left(btrim(p_reason), 1000),
        paused_at = now(), version = version + 1
    WHERE id = p_id;
    -- Run as the subscriber when they still have an account; the audit needs someone to name.
    IF current_app_user_id() IS NOT NULL THEN
        PERFORM control_center.record_event('REPORT_SCHEDULE_PAUSED', 'ReportSchedule', p_id::text,
            jsonb_build_object('status', 'ACTIVE'), jsonb_build_object('status', 'PAUSED', 'report', report.number),
            left(btrim(p_reason), 1000), NULL, NULL);
    END IF;
    PERFORM control_center.notify(ARRAY[current.employee_id], NULL, 'REPORT_SCHEDULE_PAUSED',
        'Your schedule for ' || report.number || ' ' || report.name || ' is paused', left(btrim(p_reason), 1000),
        '/platform/report-schedules');
    RETURN 'OK';
END;
$$;

REVOKE ALL ON ALL FUNCTIONS IN SCHEMA control_center FROM PUBLIC;
GRANT EXECUTE ON FUNCTION
    control_center.report_schedule_list(),
    control_center.report_schedule_save(uuid, bigint, text, integer, text),
    control_center.report_schedule_delete(uuid, bigint),
    control_center.report_schedules_due(integer),
    control_center.report_schedule_ran(uuid, bigint, uuid),
    control_center.report_schedule_pause(uuid, bigint, text)
TO ${approle};
