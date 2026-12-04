-- Slice 4b: forecasts and segments. Forecasts are worked out by the application from a report's own figures, so they
-- need nothing here. This adds:
--   * stage weights, so that the Sales dataset carries a weighted value for a pipeline forecast;
--   * a hidden organisation key on every dataset's rows, so that a segment matches organisations exactly (names are not
--     unique). It is not one of the dataset's columns: it cannot be shown, filtered on, grouped by or exported;
--   * segments: named groups of organisations, defined by conditions on one dataset, read only through dataset_rows.

-- Stage weights ---------------------------------------------------------------------------------------------------------

-- How likely a deal at each open stage is to be won. A won deal counts in full and a lost one not at all.
CREATE TABLE control_center.sales_stage_weights (
    stage text PRIMARY KEY CHECK (stage IN ('PROSPECTING', 'DEMO', 'PROPOSAL', 'NEGOTIATION')),
    weight_percent numeric(5,2) NOT NULL CHECK (weight_percent BETWEEN 0 AND 100),
    position integer NOT NULL UNIQUE,
    version bigint NOT NULL DEFAULT 0,
    updated_at timestamp with time zone NOT NULL DEFAULT now()
);

INSERT INTO control_center.sales_stage_weights (stage, weight_percent, position) VALUES
    ('PROSPECTING', 10, 1), ('DEMO', 25, 2), ('PROPOSAL', 50, 3), ('NEGOTIATION', 75, 4);

ALTER TABLE control_center.sales_stage_weights ENABLE ROW LEVEL SECURITY;

CREATE FUNCTION control_center.sales_stage_weight_list()
    RETURNS TABLE(stage text, weight_percent numeric, version bigint, updated_at timestamp with time zone)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM control_center.require_employee();
    IF NOT (control_center.allowed('CC_SALES_WORK') OR control_center.allowed('CC_SALES_VIEW_ALL')
            OR control_center.allowed('CC_SALES_MANAGE')) THEN
        RETURN;
    END IF;
    RETURN QUERY SELECT w.stage, w.weight_percent, w.version, w.updated_at
    FROM control_center.sales_stage_weights w ORDER BY w.position;
END;
$$;

-- A later stage is never weighted below an earlier one.
CREATE FUNCTION control_center.sales_stage_weight_save(p_stage text, p_version bigint, p_weight numeric, p_reason text,
        p_ip text, p_correlation text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    weight control_center.sales_stage_weights%ROWTYPE;
BEGIN
    PERFORM control_center.require('CC_SALES_MANAGE');
    SELECT * INTO weight FROM control_center.sales_stage_weights WHERE stage = p_stage FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF weight.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    IF p_weight IS NULL OR p_weight < 0 OR p_weight > 100 THEN
        RETURN 'WEIGHT';
    END IF;
    IF NULLIF(btrim(p_reason), '') IS NULL THEN
        RETURN 'REASON';
    END IF;
    IF EXISTS (SELECT 1 FROM control_center.sales_stage_weights o
               WHERE (o.position < weight.position AND o.weight_percent > p_weight)
                  OR (o.position > weight.position AND o.weight_percent < p_weight)) THEN
        RETURN 'ORDER';
    END IF;
    UPDATE control_center.sales_stage_weights SET weight_percent = p_weight, version = version + 1, updated_at = now()
    WHERE stage = p_stage;
    PERFORM control_center.record_event('SALES_STAGE_WEIGHT_CHANGED', 'SalesStageWeight', p_stage,
        jsonb_build_object('weightPercent', weight.weight_percent), jsonb_build_object('weightPercent', p_weight),
        btrim(p_reason), p_ip, p_correlation);
    RETURN 'OK';
END;
$$;

-- Datasets: the hidden organisation key, and the Sales dataset's new columns ----------------------------------------------

UPDATE control_center.dataset_columns SET position = position + 1 WHERE dataset_code = 'SALES' AND position >= 4;
UPDATE control_center.dataset_columns SET position = position + 1 WHERE dataset_code = 'SALES' AND position >= 9;
INSERT INTO control_center.dataset_columns (dataset_code, name, label, type, description, position) VALUES
    ('SALES', 'organisation', 'Organisation', 'TEXT', 'The customer it is for, empty for a prospect', 4),
    ('SALES', 'weightedValue', 'Weighted value', 'NUMBER',
     'Value times its stage''s weight: in full when won, nothing when lost', 9);

UPDATE control_center.datasets SET description = description || ' Weighted by stage for a pipeline forecast.'
WHERE code = 'SALES';

CREATE OR REPLACE FUNCTION control_center.ds_customers(p_from date, p_to date) RETURNS SETOF jsonb
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    WITH months AS (
        SELECT m::date AS starts, (m + interval '1 month')::date AS ends
        FROM generate_series(date_trunc('month', p_from), date_trunc('month', p_to), interval '1 month') m),
    orgs AS (
        SELECT t.id, t.name, t.industry, t.country_code, t.created_at, p.name AS plan, s.billing_cycle, s.status
        FROM tenants t JOIN subscriptions s ON s.tenant_id = t.id JOIN subscription_plans p ON p.id = s.plan_id)
    SELECT jsonb_build_object(
        'month', to_char(m.starts, 'YYYY-MM'), 'organisation', o.name, 'industry', o.industry,
        'country', o.country_code, 'plan', o.plan, 'billingCycle', o.billing_cycle, 'subscriptionStatus', o.status,
        'invoices', COALESCE(i.invoices, 0), 'invoiced', COALESCE(i.invoiced, 0), 'discount', COALESCE(i.discount, 0),
        'promotionCodes', i.codes, 'paid', COALESCE(pay.paid, 0), 'failedPayments', COALESCE(pay.failed, 0),
        '_org', o.id)
    FROM months m
    JOIN orgs o ON o.created_at < m.ends
    LEFT JOIN LATERAL (
        SELECT count(*) AS invoices, sum(v.total) AS invoiced, sum(COALESCE(v.promotion_discount, 0)) AS discount,
               string_agg(DISTINCT v.promotion_code, ', ') AS codes
        FROM subscription_invoices v
        WHERE v.tenant_id = o.id AND v.status <> 'VOID' AND v.issued_on >= m.starts AND v.issued_on < m.ends) i ON true
    LEFT JOIN LATERAL (
        SELECT sum(x.amount) FILTER (WHERE x.status = 'SUCCEEDED') AS paid,
               count(*) FILTER (WHERE x.status = 'FAILED') AS failed
        FROM payment_transactions x
        WHERE x.tenant_id = o.id AND x.occurred_at >= m.starts AND x.occurred_at < m.ends) pay ON true
    ORDER BY m.starts, o.name;
$$;

CREATE OR REPLACE FUNCTION control_center.ds_usage(p_from date, p_to date) RETURNS SETOF jsonb
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    WITH months AS (
        SELECT m::date AS starts, (m + interval '1 month')::date AS ends
        FROM generate_series(date_trunc('month', p_from), date_trunc('month', p_to), interval '1 month') m)
    SELECT jsonb_build_object(
        'month', to_char(m.starts, 'YYYY-MM'), 'organisation', t.name, 'plan', p.name,
        'users', u.users, 'maxUsers', p.max_users, 'facilities', u.facilities, 'maxFacilities', p.max_facilities,
        'storageMb', round(u.storage_bytes / 1048576.0, 1), 'maxStorageMb', p.max_storage_mb,
        'inspections', u.inspections, 'maxMonthlyInspections', p.max_monthly_inspections,
        'attachments', u.attachments,
        'usersUsedPercent', CASE WHEN p.max_users > 0 THEN round(u.users * 100.0 / p.max_users, 1) END,
        '_org', t.id)
    FROM months m
    CROSS JOIN tenants t
    JOIN subscriptions s ON s.tenant_id = t.id
    JOIN subscription_plans p ON p.id = s.plan_id
    JOIN LATERAL (
        SELECT * FROM organisation_usage_snapshots h
        WHERE h.tenant_id = t.id AND h.taken_on >= m.starts AND h.taken_on < m.ends
        ORDER BY h.taken_on DESC LIMIT 1) u ON true
    ORDER BY m.starts, t.name;
$$;

CREATE OR REPLACE FUNCTION control_center.ds_support(p_from date, p_to date) RETURNS SETOF jsonb
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT jsonb_build_object(
        'ticket', d.number, 'month', to_char(k.created_at AT TIME ZONE 'Asia/Kolkata', 'YYYY-MM'),
        'openedOn', to_char(k.created_at AT TIME ZONE 'Asia/Kolkata', 'YYYY-MM-DD'),
        'organisation', t.name, 'category', COALESCE(c.name, d.category), 'priority', d.priority,
        'severity', d.severity, 'status', k.status, 'raisedByCustomer', k.raised_by_customer,
        'firstResponseMinutes', CASE WHEN s.first_responded_at IS NOT NULL
            THEN round(extract(epoch FROM s.first_responded_at - s.started_at) / 60) END,
        'resolutionMinutes', CASE WHEN s.resolved_at IS NOT NULL
            THEN round(extract(epoch FROM s.resolved_at - s.started_at) / 60) END,
        'firstResponseMissed', s.first_response_breached_at IS NOT NULL,
        'resolutionMissed', s.resolution_breached_at IS NOT NULL,
        'articlesLinked', (SELECT count(*) FROM control_center.kb_ticket_links l WHERE l.ticket_id = k.id),
        '_org', t.id)
    FROM support_tickets k
    JOIN tenants t ON t.id = k.tenant_id
    LEFT JOIN control_center.ticket_details d ON d.ticket_id = k.id
    LEFT JOIN control_center.ticket_categories c ON c.code = d.category
    LEFT JOIN control_center.ticket_sla s ON s.ticket_id = k.id
    WHERE (k.created_at AT TIME ZONE 'Asia/Kolkata')::date BETWEEN date_trunc('month', p_from)::date
          AND (date_trunc('month', p_to) + interval '1 month - 1 day')::date
    ORDER BY k.created_at;
$$;

CREATE OR REPLACE FUNCTION control_center.ds_sales(p_from date, p_to date) RETURNS SETOF jsonb
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT jsonb_build_object(
        'opportunity', o.number, 'month', to_char(o.created_at AT TIME ZONE 'Asia/Kolkata', 'YYYY-MM'),
        'company', o.company, 'organisation', t.name, 'source', l.source, 'stage', o.stage, 'won', o.stage = 'WON',
        'value', o.value,
        'weightedValue', CASE o.stage WHEN 'WON' THEN o.value WHEN 'LOST' THEN 0
            ELSE round(o.value * COALESCE(w.weight_percent, 0) / 100, 2) END,
        'expectedCloseMonth', to_char(o.expected_close_on, 'YYYY-MM'),
        'closedMonth', to_char(o.closed_at AT TIME ZONE 'Asia/Kolkata', 'YYYY-MM'),
        'daysToClose', CASE WHEN o.closed_at IS NOT NULL
            THEN (o.closed_at AT TIME ZONE 'Asia/Kolkata')::date - (o.created_at AT TIME ZONE 'Asia/Kolkata')::date END,
        'lostReason', o.lost_reason,
        'proposals', (SELECT count(*) FROM control_center.proposals p WHERE p.opportunity_id = o.id),
        'bestDiscountPercent', (SELECT max(p.discount_percent) FROM control_center.proposals p WHERE p.opportunity_id = o.id),
        '_org', o.organisation_id)
    FROM control_center.opportunities o
    LEFT JOIN control_center.leads l ON l.id = o.lead_id
    LEFT JOIN tenants t ON t.id = o.organisation_id
    LEFT JOIN control_center.sales_stage_weights w ON w.stage = o.stage
    WHERE (o.created_at AT TIME ZONE 'Asia/Kolkata')::date BETWEEN date_trunc('month', p_from)::date
          AND (date_trunc('month', p_to) + interval '1 month - 1 day')::date
    ORDER BY o.created_at;
$$;

-- Segments --------------------------------------------------------------------------------------------------------------

CREATE SEQUENCE control_center.segment_numbers;

-- A named group of organisations: in a month, those with a row of the dataset that meets every condition. The
-- application checks the conditions against the dataset's columns.
CREATE TABLE control_center.segments (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    number text NOT NULL UNIQUE DEFAULT 'SG-' || lpad(nextval('control_center.segment_numbers')::text, 6, '0'),
    name text NOT NULL CHECK (btrim(name) <> '' AND length(name) <= 120),
    description text CHECK (length(description) <= 1000),
    dataset_code text NOT NULL REFERENCES control_center.datasets (code),
    conditions jsonb NOT NULL CHECK (jsonb_typeof(conditions) = 'array' AND jsonb_array_length(conditions) BETWEEN 1 AND 20),
    shared boolean NOT NULL DEFAULT false,
    owner_id uuid NOT NULL REFERENCES control_center.employees (id),
    created_at timestamp with time zone NOT NULL DEFAULT now(),
    updated_at timestamp with time zone NOT NULL DEFAULT now(),
    deleted_at timestamp with time zone,
    version bigint NOT NULL DEFAULT 0
);
CREATE INDEX ix_cc_segments_dataset ON control_center.segments (dataset_code);
CREATE INDEX ix_cc_segments_owner ON control_center.segments (owner_id);

ALTER TABLE control_center.segments ENABLE ROW LEVEL SECURITY;

-- Segments the caller may see: their own, and those shared over a dataset they can read.
CREATE FUNCTION control_center.segment_list()
    RETURNS TABLE(id uuid, number text, name text, description text, dataset_code text, dataset_name text,
        conditions jsonb, shared boolean, owner text, mine boolean, readable boolean,
        created_at timestamp with time zone, updated_at timestamp with time zone, version bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
DECLARE
    me uuid := control_center.require_employee();
BEGIN
    IF NOT control_center.allowed('PLATFORM_ANALYTICS_VIEW') THEN
        RETURN;
    END IF;
    RETURN QUERY
    SELECT s.id, s.number, s.name, s.description, s.dataset_code, d.name, s.conditions, s.shared, e.full_name,
           s.owner_id = me, control_center.dataset_readable(s.dataset_code), s.created_at, s.updated_at, s.version
    FROM control_center.segments s
    JOIN control_center.datasets d ON d.code = s.dataset_code
    JOIN control_center.employees e ON e.id = s.owner_id
    WHERE s.deleted_at IS NULL
      AND (s.owner_id = me OR (s.shared AND control_center.dataset_readable(s.dataset_code)))
    ORDER BY s.name;
END;
$$;

CREATE FUNCTION control_center.segment_create(p_name text, p_description text, p_dataset text, p_conditions jsonb,
        p_shared boolean) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    created uuid;
BEGIN
    PERFORM control_center.require('PLATFORM_ANALYTICS_VIEW');
    IF NOT EXISTS (SELECT 1 FROM control_center.datasets WHERE code = p_dataset) THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF NOT control_center.dataset_readable(p_dataset) THEN
        RETURN 'NOT_OPEN';
    END IF;
    IF NULLIF(btrim(p_name), '') IS NULL THEN
        RETURN 'NAME';
    END IF;
    IF p_conditions IS NULL OR jsonb_typeof(p_conditions) <> 'array' OR jsonb_array_length(p_conditions) = 0 THEN
        RETURN 'CONDITIONS';
    END IF;
    INSERT INTO control_center.segments (name, description, dataset_code, conditions, shared, owner_id)
    VALUES (btrim(p_name), NULLIF(btrim(p_description), ''), p_dataset, p_conditions, COALESCE(p_shared, false), me)
    RETURNING id INTO created;
    PERFORM control_center.record_event('SEGMENT_CREATED', 'Segment', created::text, NULL,
        jsonb_build_object('name', btrim(p_name), 'dataset', p_dataset, 'conditions', p_conditions,
            'shared', COALESCE(p_shared, false)), 'Segment made', NULL, NULL);
    RETURN 'OK:' || created;
END;
$$;

CREATE FUNCTION control_center.segment_save(p_id uuid, p_version bigint, p_name text, p_description text,
        p_conditions jsonb, p_shared boolean) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    segment control_center.segments%ROWTYPE;
BEGIN
    PERFORM control_center.require('PLATFORM_ANALYTICS_VIEW');
    SELECT * INTO segment FROM control_center.segments WHERE id = p_id AND deleted_at IS NULL FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF segment.owner_id <> me THEN
        RETURN 'NOT_YOURS';
    END IF;
    IF segment.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    IF NOT control_center.dataset_readable(segment.dataset_code) THEN
        RETURN 'NOT_OPEN';
    END IF;
    IF NULLIF(btrim(p_name), '') IS NULL THEN
        RETURN 'NAME';
    END IF;
    IF p_conditions IS NULL OR jsonb_typeof(p_conditions) <> 'array' OR jsonb_array_length(p_conditions) = 0 THEN
        RETURN 'CONDITIONS';
    END IF;
    UPDATE control_center.segments SET name = btrim(p_name), description = NULLIF(btrim(p_description), ''),
        conditions = p_conditions, shared = COALESCE(p_shared, false), updated_at = now(), version = version + 1
    WHERE id = p_id;
    PERFORM control_center.record_event('SEGMENT_CHANGED', 'Segment', p_id::text,
        jsonb_build_object('name', segment.name, 'conditions', segment.conditions, 'shared', segment.shared),
        jsonb_build_object('name', btrim(p_name), 'conditions', p_conditions, 'shared', COALESCE(p_shared, false)),
        'Segment changed', NULL, NULL);
    RETURN 'OK';
END;
$$;

CREATE FUNCTION control_center.segment_delete(p_id uuid, p_version bigint) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    segment control_center.segments%ROWTYPE;
BEGIN
    SELECT * INTO segment FROM control_center.segments WHERE id = p_id AND deleted_at IS NULL FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF segment.owner_id <> me THEN
        RETURN 'NOT_YOURS';
    END IF;
    IF segment.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    UPDATE control_center.segments SET deleted_at = now(), updated_at = now(), version = version + 1 WHERE id = p_id;
    PERFORM control_center.record_event('SEGMENT_DELETED', 'Segment', p_id::text,
        jsonb_build_object('name', segment.name), NULL, 'Segment deleted', NULL, NULL);
    RETURN 'OK';
END;
$$;

REVOKE ALL ON ALL FUNCTIONS IN SCHEMA control_center FROM PUBLIC;
GRANT EXECUTE ON FUNCTION
    control_center.sales_stage_weight_list(),
    control_center.sales_stage_weight_save(text, bigint, numeric, text, text, text),
    control_center.segment_list(), control_center.segment_create(text, text, text, jsonb, boolean),
    control_center.segment_save(uuid, bigint, text, text, jsonb, boolean), control_center.segment_delete(uuid, bigint)
TO ${approle};
