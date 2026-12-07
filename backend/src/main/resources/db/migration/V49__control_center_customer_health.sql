-- Slice 6d: customer health, worked out each day from named reasons, followed up by someone, and in the Usage dataset.
--
-- Owner's decisions of 7 December 2026:
-- * A paying organisation is Healthy, Watch or At risk from plain rules, each shown as a reason. A serious reason, or
--   two minor ones, make it At risk; one minor one, Watch. The thresholds are fixed here and documented.
--     Serious: nobody has used it for 14 days; an invoice is overdue; it is cancelled and access ends within 30 days.
--     Minor:   activity down by half on the 30 days before; a support ticket past its target; under a quarter of its
--              seats used.
-- * Customer managers are told in their inbox of an organisation newly at risk, and one of them takes it on: who
--   follows up, with a note. It stays theirs until the organisation is healthy again.
-- * Health and its reasons, as they stood at each month's end, are columns of the Usage dataset.

CREATE TABLE control_center.customer_health (
    organisation_id uuid PRIMARY KEY REFERENCES tenants (id),
    level text NOT NULL,
    reasons text[] NOT NULL DEFAULT '{}',
    level_since timestamp with time zone NOT NULL,
    assessed_at timestamp with time zone NOT NULL,
    follow_up_by uuid REFERENCES control_center.employees (id),
    follow_up_note text,
    follow_up_at timestamp with time zone,
    version bigint NOT NULL DEFAULT 0,
    CONSTRAINT ck_customer_health_level CHECK (level IN ('HEALTHY', 'WATCH', 'AT_RISK')),
    CONSTRAINT ck_customer_health_follow_up CHECK (
        (follow_up_by IS NULL AND follow_up_note IS NULL AND follow_up_at IS NULL)
        OR (follow_up_by IS NOT NULL AND follow_up_at IS NOT NULL)),
    CONSTRAINT ck_customer_health_note CHECK (follow_up_note IS NULL OR length(follow_up_note) BETWEEN 1 AND 1000)
);
CREATE INDEX ix_customer_health_level ON control_center.customer_health (level);
CREATE INDEX ix_customer_health_follow_up ON control_center.customer_health (follow_up_by);
ALTER TABLE control_center.customer_health ENABLE ROW LEVEL SECURITY;

-- The level at the end of each month: the last assessment made in it.
CREATE TABLE control_center.customer_health_months (
    organisation_id uuid NOT NULL REFERENCES tenants (id),
    month date NOT NULL,
    level text NOT NULL,
    reasons text[] NOT NULL DEFAULT '{}',
    PRIMARY KEY (organisation_id, month),
    CONSTRAINT ck_customer_health_months_level CHECK (level IN ('HEALTHY', 'WATCH', 'AT_RISK')),
    CONSTRAINT ck_customer_health_months_month CHECK (month = date_trunc('month', month)::date)
);
CREATE INDEX ix_customer_health_months_month ON control_center.customer_health_months (month);
ALTER TABLE control_center.customer_health_months ENABLE ROW LEVEL SECURITY;

-- Each organisation's last use, read on every assessment.
CREATE INDEX ix_refresh_tokens_tenant_created ON refresh_tokens (tenant_id, created_at DESC);

INSERT INTO control_center.notification_types (code, name, description, position) VALUES
    ('CUSTOMER_AT_RISK', 'A customer is newly at risk', 'An organisation''s health became At risk', 40),
    ('CUSTOMER_FOLLOW_UP', 'A customer to follow up', 'You were asked to follow up an organisation at risk', 41);

CREATE FUNCTION control_center.health_reason_label(p_code text) RETURNS text
    LANGUAGE sql IMMUTABLE SET search_path TO 'public'
    AS $$
    SELECT CASE p_code
        WHEN 'NOT_USED' THEN 'Nobody has used it for 14 days'
        WHEN 'OVERDUE' THEN 'An invoice is overdue'
        WHEN 'CANCELLING' THEN 'Cancelled, and access ends within 30 days'
        WHEN 'ACTIVITY_DOWN' THEN 'Activity down by half on the 30 days before'
        WHEN 'TICKET_LATE' THEN 'A support ticket is past its target'
        WHEN 'FEW_SEATS' THEN 'Under a quarter of its seats used'
        ELSE p_code END;
$$;

-- What each paying, open organisation shows today. Read by the assessment; nothing is written.
CREATE FUNCTION control_center.customer_health_now()
    RETURNS TABLE(tenant_id uuid, level text, reasons text[])
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    WITH paying AS (
        SELECT t.id, t.created_at, s.cancelled_at, s.current_period_ends_at, p.max_users
        FROM tenants t
        JOIN subscriptions s ON s.tenant_id = t.id AND s.status = 'ACTIVE'
        JOIN subscription_plans p ON p.id = s.plan_id
        WHERE t.status = 'ACTIVE'),
    signals AS (
        SELECT p.id,
               -- Sessions renew in use, so the newest one is when the organisation was last used.
               p.created_at < now() - interval '14 days'
                   AND NOT EXISTS (SELECT 1 FROM refresh_tokens r
                                   WHERE r.tenant_id = p.id AND r.created_at >= now() - interval '14 days')
                   AS not_used,
               EXISTS (SELECT 1 FROM subscription_invoices i
                       WHERE i.tenant_id = p.id AND i.status = 'ISSUED' AND i.due_on < current_date) AS overdue,
               p.cancelled_at IS NOT NULL AND p.current_period_ends_at <= now() + interval '30 days' AS cancelling,
               (SELECT count(*) FROM audit_logs l
                WHERE l.tenant_id = p.id AND l.occurred_at >= now() - interval '30 days') AS recent,
               (SELECT count(*) FROM audit_logs l
                WHERE l.tenant_id = p.id AND l.occurred_at >= now() - interval '60 days'
                  AND l.occurred_at < now() - interval '30 days') AS before,
               EXISTS (SELECT 1 FROM support_tickets k
                       JOIN control_center.ticket_sla sla ON sla.ticket_id = k.id
                       WHERE k.tenant_id = p.id AND k.status NOT IN ('RESOLVED', 'CLOSED')
                         AND (sla.first_response_breached_at IS NOT NULL OR sla.resolution_breached_at IS NOT NULL))
                   AS ticket_late,
               p.max_users >= 4 AND (SELECT count(*) FROM tenant_memberships m
                                     WHERE m.tenant_id = p.id AND m.status = 'ACTIVE') * 4 < p.max_users
                   AS few_seats
        FROM paying p),
    named AS (
        SELECT id,
               array_remove(ARRAY[
                   CASE WHEN not_used THEN 'NOT_USED' END,
                   CASE WHEN overdue THEN 'OVERDUE' END,
                   CASE WHEN cancelling THEN 'CANCELLING' END,
                   -- Too little before to halve says nothing.
                   CASE WHEN before >= 20 AND recent * 2 < before THEN 'ACTIVITY_DOWN' END,
                   CASE WHEN ticket_late THEN 'TICKET_LATE' END,
                   CASE WHEN few_seats THEN 'FEW_SEATS' END], NULL) AS reasons
        FROM signals)
    SELECT id,
           CASE WHEN reasons && ARRAY['NOT_USED', 'OVERDUE', 'CANCELLING']
                     OR cardinality(reasons) >= 2 THEN 'AT_RISK'
                WHEN cardinality(reasons) = 1 THEN 'WATCH'
                ELSE 'HEALTHY' END,
           reasons
    FROM named;
$$;

-- The daily assessment: each organisation's level and reasons, the month's record, customer managers told of those
-- newly at risk, and a follow-up ended once healthy. Organisations no longer paying or open drop out. Returns how many
-- became At risk.
CREATE FUNCTION control_center.customer_health_assess() RETURNS integer
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    this_month date := date_trunc('month', now() AT TIME ZONE 'Asia/Kolkata')::date;
    newly integer := 0;
    item record;
BEGIN
    CREATE TEMPORARY TABLE IF NOT EXISTS customer_health_today (tenant_id uuid, level text, reasons text[])
        ON COMMIT DROP;
    TRUNCATE customer_health_today;
    INSERT INTO customer_health_today SELECT * FROM control_center.customer_health_now();

    FOR item IN
        SELECT n.tenant_id, t.name
        FROM customer_health_today n
        JOIN tenants t ON t.id = n.tenant_id
        LEFT JOIN control_center.customer_health h ON h.organisation_id = n.tenant_id
        WHERE n.level = 'AT_RISK' AND h.level IS DISTINCT FROM 'AT_RISK'
    LOOP
        newly := newly + 1;
        PERFORM control_center.notify(control_center.holders_of('PLATFORM_CUSTOMER_MANAGE'), NULL, 'CUSTOMER_AT_RISK',
            item.name || ' is at risk',
            'See why, and take it on, on the organisation''s page.',
            '/platform/organisations/' || item.tenant_id);
    END LOOP;

    DELETE FROM control_center.customer_health h
    WHERE NOT EXISTS (SELECT 1 FROM customer_health_today n WHERE n.tenant_id = h.organisation_id);

    INSERT INTO control_center.customer_health AS h (organisation_id, level, reasons, level_since, assessed_at)
    SELECT n.tenant_id, n.level, n.reasons, now(), now() FROM customer_health_today n
    ON CONFLICT (organisation_id) DO UPDATE SET
        level = excluded.level,
        reasons = excluded.reasons,
        level_since = CASE WHEN h.level = excluded.level THEN h.level_since ELSE now() END,
        assessed_at = now(),
        -- Followed up until healthy again.
        follow_up_by = CASE WHEN excluded.level = 'HEALTHY' THEN NULL ELSE h.follow_up_by END,
        follow_up_note = CASE WHEN excluded.level = 'HEALTHY' THEN NULL ELSE h.follow_up_note END,
        follow_up_at = CASE WHEN excluded.level = 'HEALTHY' THEN NULL ELSE h.follow_up_at END,
        version = h.version + 1;

    INSERT INTO control_center.customer_health_months AS m (organisation_id, month, level, reasons)
    SELECT n.tenant_id, this_month, n.level, n.reasons FROM customer_health_today n
    ON CONFLICT (organisation_id, month) DO UPDATE SET level = excluded.level, reasons = excluded.reasons;

    -- An erased organisation's health goes with the rest of what it held.
    DELETE FROM control_center.customer_health_months m
    USING tenants t WHERE t.id = m.organisation_id AND t.erased_at IS NOT NULL;
    RETURN newly;
END;
$$;

-- A page of organisations' health, worst first, narrowed by level, a name, or those someone follows up; or one
-- organisation's.
CREATE FUNCTION control_center.customer_health_page(p_tenant uuid, p_level text, p_search text, p_follow_up text,
        p_limit integer, p_offset integer)
    RETURNS TABLE(tenant_id uuid, organisation text, plan text, level text, reasons text[], reason_labels text[],
                  level_since timestamp with time zone,
                  assessed_at timestamp with time zone, follow_up_by uuid, follow_up_name text, follow_up_note text,
                  follow_up_at timestamp with time zone, version bigint, total bigint, healthy bigint, watch bigint,
                  at_risk bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
DECLARE
    pattern text := '%' || replace(replace(replace(COALESCE(trim(p_search), ''), '\', '\\'), '%', '\%'), '_', '\_') || '%';
    me uuid := (SELECT e.id FROM control_center.employees e WHERE e.user_id = current_app_user_id());
BEGIN
    PERFORM control_center.require('PLATFORM_CUSTOMER_VIEW');
    RETURN QUERY
    WITH counts AS (
        SELECT count(*) FILTER (WHERE h.level = 'HEALTHY') AS healthy,
               count(*) FILTER (WHERE h.level = 'WATCH') AS watch,
               count(*) FILTER (WHERE h.level = 'AT_RISK') AS at_risk
        FROM control_center.customer_health h)
    SELECT h.organisation_id, t.name, p.name, h.level, h.reasons,
           ARRAY(SELECT control_center.health_reason_label(r) FROM unnest(h.reasons) r), h.level_since, h.assessed_at, h.follow_up_by,
           e.full_name, h.follow_up_note, h.follow_up_at, h.version, count(*) OVER (), c.healthy, c.watch, c.at_risk
    FROM control_center.customer_health h
    JOIN tenants t ON t.id = h.organisation_id
    LEFT JOIN subscriptions s ON s.tenant_id = h.organisation_id
    LEFT JOIN subscription_plans p ON p.id = s.plan_id
    LEFT JOIN control_center.employees e ON e.id = h.follow_up_by
    CROSS JOIN counts c
    WHERE (p_tenant IS NULL OR h.organisation_id = p_tenant)
      AND (p_level IS NULL OR h.level = p_level)
      AND (p_search IS NULL OR trim(p_search) = '' OR t.name ILIKE pattern)
      AND (p_follow_up IS NULL
           OR (p_follow_up = 'MINE' AND h.follow_up_by = me)
           OR (p_follow_up = 'NOBODY' AND h.follow_up_by IS NULL))
    ORDER BY CASE h.level WHEN 'AT_RISK' THEN 0 WHEN 'WATCH' THEN 1 ELSE 2 END, h.level_since, t.name
    LIMIT p_limit OFFSET p_offset;
END;
$$;

-- Who may be named to follow an organisation up: active operators who may see customers.
CREATE FUNCTION control_center.customer_follow_up_choices() RETURNS TABLE(employee_id uuid, full_name text)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    PERFORM control_center.require('PLATFORM_CUSTOMER_MANAGE');
    RETURN QUERY
    SELECT e.id, e.full_name FROM control_center.employees e
    JOIN platform_admins a ON a.user_id = e.user_id AND a.deactivated_at IS NULL
    WHERE e.status <> 'EXITED' AND 'PLATFORM_CUSTOMER_VIEW' IN (SELECT control_center.user_permissions(e.user_id))
    ORDER BY e.full_name;
END;
$$;

-- Who follows an organisation up, with a note: a customer manager names anyone who may see customers, themselves
-- included, or no one. Only for an organisation that is not healthy.
CREATE FUNCTION control_center.customer_follow_up(p_tenant uuid, p_employee uuid, p_note text, p_version bigint,
        p_ip text, p_correlation text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    actor uuid := current_app_user_id();
    me uuid := (SELECT e.id FROM control_center.employees e WHERE e.user_id = actor);
    current control_center.customer_health%ROWTYPE;
    note text := NULLIF(trim(p_note), '');
    name text;
BEGIN
    PERFORM control_center.require('PLATFORM_CUSTOMER_MANAGE');
    SELECT * INTO current FROM control_center.customer_health WHERE organisation_id = p_tenant FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'UNKNOWN';
    END IF;
    IF current.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    IF current.level = 'HEALTHY' AND p_employee IS NOT NULL THEN
        RETURN 'HEALTHY';
    END IF;
    IF note IS NOT NULL AND length(note) > 1000 THEN
        RETURN 'NOTE';
    END IF;
    IF p_employee IS NOT NULL AND NOT EXISTS (
            SELECT 1 FROM control_center.employees e
            JOIN platform_admins a ON a.user_id = e.user_id AND a.deactivated_at IS NULL
            WHERE e.id = p_employee AND e.status <> 'EXITED'
              AND 'PLATFORM_CUSTOMER_VIEW' IN (SELECT control_center.user_permissions(e.user_id))) THEN
        RETURN 'EMPLOYEE';
    END IF;
    UPDATE control_center.customer_health SET
        follow_up_by = p_employee,
        follow_up_note = CASE WHEN p_employee IS NULL THEN NULL ELSE note END,
        follow_up_at = CASE WHEN p_employee IS NULL THEN NULL ELSE now() END,
        version = version + 1
    WHERE organisation_id = p_tenant;
    SELECT t.name INTO name FROM tenants t WHERE t.id = p_tenant;
    IF p_employee IS NOT NULL AND p_employee IS DISTINCT FROM current.follow_up_by THEN
        PERFORM control_center.notify(ARRAY[p_employee], me, 'CUSTOMER_FOLLOW_UP', 'Follow up ' || name,
            COALESCE(note, 'It is ' || lower(replace(current.level, '_', ' ')) || '.'),
            '/platform/organisations/' || p_tenant);
    END IF;
    PERFORM control_center.record_event('CUSTOMER_FOLLOW_UP_SET', 'Organisation', p_tenant::text,
        jsonb_build_object('followUpBy', current.follow_up_by, 'note', current.follow_up_note),
        jsonb_build_object('followUpBy', p_employee, 'note', note, 'level', current.level),
        COALESCE(note, CASE WHEN p_employee IS NULL THEN 'Nobody follows it up' ELSE 'Followed up' END), p_ip,
        p_correlation);
    RETURN 'OK';
END;
$$;

-- The Usage dataset gains health and its reasons, as they stood at each month's end.
INSERT INTO control_center.dataset_columns (dataset_code, name, label, type, description, position) VALUES
    ('USAGE', 'health', 'Health', 'TEXT', 'Healthy, Watch or At risk, at the month''s last assessment; empty before '
        || 'December 2026 and for trials', 15),
    ('USAGE', 'healthReasons', 'Health reasons', 'TEXT', 'Why, at the month''s last assessment', 16);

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
        'health', CASE hm.level WHEN 'HEALTHY' THEN 'Healthy' WHEN 'WATCH' THEN 'Watch' WHEN 'AT_RISK' THEN 'At risk' END,
        'healthReasons', (SELECT string_agg(control_center.health_reason_label(r), '; ')
                          FROM unnest(hm.reasons) r),
        '_org', t.id)
    FROM months m
    CROSS JOIN tenants t
    JOIN subscriptions s ON s.tenant_id = t.id
    JOIN LATERAL (
        SELECT * FROM organisation_usage_snapshots h
        WHERE h.tenant_id = t.id AND h.taken_on >= m.starts AND h.taken_on < m.ends
        ORDER BY h.taken_on DESC LIMIT 1) u ON true
    LEFT JOIN control_center.customer_health_months hm ON hm.organisation_id = t.id AND hm.month = m.starts
    CROSS JOIN LATERAL control_center.subscription_as_of(t.id, control_center.month_end(m.starts)) a
    CROSS JOIN LATERAL control_center.plan_as_of(a.plan_id, control_center.month_end(m.starts)) pl
    ORDER BY m.starts, t.name;
$$;

REVOKE ALL ON ALL FUNCTIONS IN SCHEMA control_center FROM PUBLIC;
GRANT EXECUTE ON FUNCTION control_center.customer_health_assess() TO ${approle};
GRANT EXECUTE ON FUNCTION control_center.customer_health_page(uuid, text, text, text, integer, integer) TO ${approle};
GRANT EXECUTE ON FUNCTION control_center.customer_follow_up_choices() TO ${approle};
GRANT EXECUTE ON FUNCTION control_center.customer_follow_up(uuid, uuid, text, bigint, text, text) TO ${approle};
GRANT EXECUTE ON FUNCTION control_center.health_reason_label(text) TO ${approle};
