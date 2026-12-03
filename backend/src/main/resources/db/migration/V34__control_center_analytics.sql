-- Slice 3e: analytics. Fixed datasets over Control Center data, opened to a role only when the team that owns the data
-- agrees (access rule 7), saved reports over them, and exports that are logged and kept for seven days.
--
-- A dataset is a function returning one JSON object per row, with the columns listed in dataset_columns. No dataset
-- carries a person's name, email or phone: organisations and prospects appear by company name only.

INSERT INTO control_center.permissions (code, area, description, scopable) VALUES
    ('CC_DATASET_REQUEST', 'Analytics', 'Ask for a dataset to be opened to a role, and close one', false);

INSERT INTO control_center.role_permissions (role_id, permission_code)
SELECT r.id, 'CC_DATASET_REQUEST' FROM control_center.roles r
WHERE r.code IN ('SENIOR_DATA_SCIENTIST', 'BUSINESS_ADMINISTRATOR')
ON CONFLICT DO NOTHING;

INSERT INTO control_center.notification_types (code, name, description, position) VALUES
    ('DATASET_ACCESS_REQUESTED', 'A dataset waits to be opened', 'Someone asks for a dataset your team owns to be opened to a role.', 27),
    ('DATASET_ACCESS_DECIDED', 'My dataset request is decided', 'A dataset you asked for is opened to a role, or refused.', 28);

CREATE TABLE control_center.datasets (
    code text PRIMARY KEY,
    name text NOT NULL UNIQUE,
    description text NOT NULL,
    -- Whoever holds it decides who may read the dataset.
    owner_permission text NOT NULL REFERENCES control_center.permissions (code),
    grain text NOT NULL,
    position integer NOT NULL
);
CREATE INDEX ix_cc_datasets_owner ON control_center.datasets (owner_permission);

CREATE TABLE control_center.dataset_columns (
    dataset_code text NOT NULL REFERENCES control_center.datasets (code),
    name text NOT NULL,
    label text NOT NULL,
    type text NOT NULL CHECK (type IN ('TEXT', 'NUMBER', 'MONTH', 'DATE', 'BOOLEAN')),
    description text NOT NULL,
    position integer NOT NULL,
    PRIMARY KEY (dataset_code, name)
);

INSERT INTO control_center.datasets (code, name, description, owner_permission, grain, position) VALUES
    ('CUSTOMERS', 'Customers and revenue', 'What each organisation was invoiced and paid, with its plan and any promotion code.',
     'PLATFORM_BILLING_MANAGE', 'One row per organisation per month', 1),
    ('USAGE', 'Usage', 'What each organisation used at the end of each month, against its plan''s limits.',
     'PLATFORM_CUSTOMER_MANAGE', 'One row per organisation per month', 2),
    ('SUPPORT', 'Support', 'Tickets opened, how fast they were answered and resolved, and whether the targets were met.',
     'CC_SLA_MANAGE', 'One row per ticket', 3),
    ('SALES', 'Sales', 'Opportunities, their stage and value, the proposals made and why deals were lost.',
     'CC_SALES_MANAGE', 'One row per opportunity', 4);

INSERT INTO control_center.dataset_columns (dataset_code, name, label, type, description, position) VALUES
    ('CUSTOMERS', 'month', 'Month', 'MONTH', 'The calendar month', 1),
    ('CUSTOMERS', 'organisation', 'Organisation', 'TEXT', 'The organisation''s name', 2),
    ('CUSTOMERS', 'industry', 'Industry', 'TEXT', 'As the organisation gave it', 3),
    ('CUSTOMERS', 'country', 'Country', 'TEXT', 'Country code', 4),
    ('CUSTOMERS', 'plan', 'Plan', 'TEXT', 'The plan it is on now', 5),
    ('CUSTOMERS', 'billingCycle', 'Billing cycle', 'TEXT', 'Monthly or annual, now', 6),
    ('CUSTOMERS', 'subscriptionStatus', 'Subscription', 'TEXT', 'Trialing or active, now', 7),
    ('CUSTOMERS', 'invoices', 'Invoices raised', 'NUMBER', 'Invoices issued in the month, not voided', 8),
    ('CUSTOMERS', 'invoiced', 'Invoiced', 'NUMBER', 'Total of those invoices, with tax', 9),
    ('CUSTOMERS', 'discount', 'Promotion discount', 'NUMBER', 'Taken off those invoices by promotion codes', 10),
    ('CUSTOMERS', 'promotionCodes', 'Promotion codes', 'TEXT', 'Codes used on those invoices', 11),
    ('CUSTOMERS', 'paid', 'Paid', 'NUMBER', 'Payments received in the month', 12),
    ('CUSTOMERS', 'failedPayments', 'Failed payments', 'NUMBER', 'Payments that failed in the month', 13),
    ('USAGE', 'month', 'Month', 'MONTH', 'The calendar month', 1),
    ('USAGE', 'organisation', 'Organisation', 'TEXT', 'The organisation''s name', 2),
    ('USAGE', 'plan', 'Plan', 'TEXT', 'The plan it is on now', 3),
    ('USAGE', 'users', 'Users', 'NUMBER', 'At the month''s last count', 4),
    ('USAGE', 'maxUsers', 'User limit', 'NUMBER', 'The plan''s limit, empty when there is none', 5),
    ('USAGE', 'facilities', 'Facilities', 'NUMBER', 'At the month''s last count', 6),
    ('USAGE', 'maxFacilities', 'Facility limit', 'NUMBER', 'The plan''s limit', 7),
    ('USAGE', 'storageMb', 'Storage (MB)', 'NUMBER', 'At the month''s last count', 8),
    ('USAGE', 'maxStorageMb', 'Storage limit (MB)', 'NUMBER', 'The plan''s limit', 9),
    ('USAGE', 'inspections', 'Inspections', 'NUMBER', 'In the month, at its last count', 10),
    ('USAGE', 'maxMonthlyInspections', 'Inspection limit', 'NUMBER', 'The plan''s monthly limit', 11),
    ('USAGE', 'attachments', 'Attachments', 'NUMBER', 'At the month''s last count', 12),
    ('USAGE', 'usersUsedPercent', 'Users used (%)', 'NUMBER', 'Users as a share of the limit', 13),
    ('SUPPORT', 'ticket', 'Ticket', 'TEXT', 'The ticket''s number', 1),
    ('SUPPORT', 'month', 'Month opened', 'MONTH', 'When it was opened', 2),
    ('SUPPORT', 'openedOn', 'Opened on', 'DATE', 'When it was opened', 3),
    ('SUPPORT', 'organisation', 'Organisation', 'TEXT', 'Whose ticket it is', 4),
    ('SUPPORT', 'category', 'Category', 'TEXT', 'As triaged', 5),
    ('SUPPORT', 'priority', 'Priority', 'TEXT', 'As triaged', 6),
    ('SUPPORT', 'severity', 'Severity', 'TEXT', 'As triaged', 7),
    ('SUPPORT', 'status', 'Status', 'TEXT', 'Now', 8),
    ('SUPPORT', 'raisedByCustomer', 'Raised by the customer', 'BOOLEAN', 'Or by support for them', 9),
    ('SUPPORT', 'firstResponseMinutes', 'Minutes to first response', 'NUMBER', 'Clock minutes, empty until answered', 10),
    ('SUPPORT', 'resolutionMinutes', 'Minutes to resolve', 'NUMBER', 'Clock minutes, empty until resolved', 11),
    ('SUPPORT', 'firstResponseMissed', 'First response target missed', 'BOOLEAN', 'Against its target', 12),
    ('SUPPORT', 'resolutionMissed', 'Resolution target missed', 'BOOLEAN', 'Against its target', 13),
    ('SUPPORT', 'articlesLinked', 'Articles linked', 'NUMBER', 'Help articles linked to it', 14),
    ('SALES', 'opportunity', 'Opportunity', 'TEXT', 'The opportunity''s number', 1),
    ('SALES', 'month', 'Month created', 'MONTH', 'When it was created', 2),
    ('SALES', 'company', 'Company', 'TEXT', 'The prospect''s company', 3),
    ('SALES', 'source', 'Lead source', 'TEXT', 'Where its lead came from, if it had one', 4),
    ('SALES', 'stage', 'Stage', 'TEXT', 'Now', 5),
    ('SALES', 'won', 'Won', 'BOOLEAN', 'Closed as won', 6),
    ('SALES', 'value', 'Value', 'NUMBER', 'Expected value', 7),
    ('SALES', 'expectedCloseMonth', 'Expected to close', 'MONTH', 'As last forecast', 8),
    ('SALES', 'closedMonth', 'Month closed', 'MONTH', 'Won or lost', 9),
    ('SALES', 'daysToClose', 'Days to close', 'NUMBER', 'From creation, once closed', 10),
    ('SALES', 'lostReason', 'Lost reason', 'TEXT', 'Why it was lost', 11),
    ('SALES', 'proposals', 'Proposals', 'NUMBER', 'Proposals made', 12),
    ('SALES', 'bestDiscountPercent', 'Highest discount (%)', 'NUMBER', 'The largest discount proposed', 13);

-- A dataset opened to a role, or asked to be. One request or opening per dataset and role at a time.
CREATE TABLE control_center.dataset_access (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    dataset_code text NOT NULL REFERENCES control_center.datasets (code),
    role_id uuid NOT NULL REFERENCES control_center.roles (id),
    status text NOT NULL CHECK (status IN ('REQUESTED', 'OPEN', 'REFUSED', 'CLOSED')),
    requested_by uuid NOT NULL REFERENCES control_center.employees (id),
    request_reason text NOT NULL CHECK (btrim(request_reason) <> ''),
    requested_at timestamp with time zone NOT NULL DEFAULT now(),
    decided_by uuid REFERENCES control_center.employees (id),
    decided_at timestamp with time zone,
    decision_note text,
    closed_by uuid REFERENCES control_center.employees (id),
    closed_at timestamp with time zone,
    closed_reason text,
    version bigint NOT NULL DEFAULT 0,
    CHECK (status <> 'REFUSED' OR decision_note IS NOT NULL),
    CHECK (status <> 'CLOSED' OR closed_reason IS NOT NULL)
);
CREATE UNIQUE INDEX ux_cc_dataset_access_live ON control_center.dataset_access (dataset_code, role_id)
    WHERE status IN ('REQUESTED', 'OPEN');
CREATE INDEX ix_cc_dataset_access_dataset ON control_center.dataset_access (dataset_code, status);
CREATE INDEX ix_cc_dataset_access_role ON control_center.dataset_access (role_id);
CREATE INDEX ix_cc_dataset_access_requested_by ON control_center.dataset_access (requested_by);
CREATE INDEX ix_cc_dataset_access_decided_by ON control_center.dataset_access (decided_by);
CREATE INDEX ix_cc_dataset_access_closed_by ON control_center.dataset_access (closed_by);

CREATE SEQUENCE control_center.report_numbers;

-- A saved view of a dataset. The application checks the definition against the dataset's columns.
CREATE TABLE control_center.report_definitions (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    number text NOT NULL UNIQUE DEFAULT 'RP-' || lpad(nextval('control_center.report_numbers')::text, 6, '0'),
    name text NOT NULL CHECK (btrim(name) <> '' AND length(name) <= 120),
    description text CHECK (length(description) <= 1000),
    dataset_code text NOT NULL REFERENCES control_center.datasets (code),
    definition jsonb NOT NULL CHECK (jsonb_typeof(definition) = 'object'),
    shared boolean NOT NULL DEFAULT false,
    owner_id uuid NOT NULL REFERENCES control_center.employees (id),
    created_at timestamp with time zone NOT NULL DEFAULT now(),
    updated_at timestamp with time zone NOT NULL DEFAULT now(),
    deleted_at timestamp with time zone,
    version bigint NOT NULL DEFAULT 0
);
CREATE INDEX ix_cc_report_definitions_dataset ON control_center.report_definitions (dataset_code);
CREATE INDEX ix_cc_report_definitions_owner ON control_center.report_definitions (owner_id);

-- Every export, kept as a record for good. Its file is erased seven days after it is made.
CREATE TABLE control_center.analytics_exports (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    report_id uuid REFERENCES control_center.report_definitions (id),
    report_name text,
    dataset_code text NOT NULL REFERENCES control_center.datasets (code),
    period_from date NOT NULL,
    period_to date NOT NULL,
    exported_by uuid NOT NULL REFERENCES control_center.employees (id),
    reason text NOT NULL CHECK (btrim(reason) <> ''),
    row_count integer NOT NULL CHECK (row_count >= 0),
    file_name text NOT NULL,
    content bytea,
    created_at timestamp with time zone NOT NULL DEFAULT now(),
    expires_at timestamp with time zone NOT NULL DEFAULT now() + interval '7 days',
    erased_at timestamp with time zone,
    CHECK (content IS NOT NULL OR erased_at IS NOT NULL)
);
CREATE INDEX ix_cc_analytics_exports_report ON control_center.analytics_exports (report_id);
CREATE INDEX ix_cc_analytics_exports_dataset ON control_center.analytics_exports (dataset_code);
CREATE INDEX ix_cc_analytics_exports_by ON control_center.analytics_exports (exported_by, created_at DESC);
CREATE INDEX ix_cc_analytics_exports_due ON control_center.analytics_exports (expires_at) WHERE erased_at IS NULL;

ALTER TABLE control_center.datasets ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.dataset_columns ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.dataset_access ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.report_definitions ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.analytics_exports ENABLE ROW LEVEL SECURITY;

-- Whether the caller may read a dataset: a Super Admin, or someone holding a role it is open to, who reads analytics.
CREATE FUNCTION control_center.dataset_readable(p_code text) RETURNS boolean
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT control_center.is_super(current_app_user_id())
        OR (control_center.allowed('PLATFORM_ANALYTICS_VIEW') AND EXISTS (
            SELECT 1 FROM control_center.dataset_access a
            JOIN control_center.roles r ON r.id = a.role_id AND r.active
            JOIN control_center.employee_roles er ON er.role_id = r.id AND er.ended_at IS NULL
            JOIN control_center.employees e ON e.id = er.employee_id AND e.status <> 'EXITED'
            WHERE a.dataset_code = p_code AND a.status = 'OPEN' AND e.user_id = current_app_user_id()));
$$;

-- Whether the caller decides who reads a dataset.
CREATE FUNCTION control_center.dataset_owns(p_code text) RETURNS boolean
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT EXISTS (SELECT 1 FROM control_center.datasets d WHERE d.code = p_code
                   AND control_center.allowed(d.owner_permission));
$$;

CREATE FUNCTION control_center.dataset_list()
    RETURNS TABLE(code text, name text, description text, grain text, owner_permission text, owner_area text,
        readable boolean, owns boolean, columns jsonb)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM control_center.require_employee();
    RETURN QUERY
    SELECT d.code, d.name, d.description, d.grain, d.owner_permission, p.area,
           control_center.dataset_readable(d.code), control_center.dataset_owns(d.code),
           (SELECT jsonb_agg(jsonb_build_object('name', c.name, 'label', c.label, 'type', c.type,
                   'description', c.description) ORDER BY c.position)
            FROM control_center.dataset_columns c WHERE c.dataset_code = d.code)
    FROM control_center.datasets d JOIN control_center.permissions p ON p.code = d.owner_permission
    ORDER BY d.position;
END;
$$;

-- Requests and openings, for those who ask for them and those who decide them.
CREATE FUNCTION control_center.dataset_access_list()
    RETURNS TABLE(id uuid, dataset_code text, dataset_name text, role_id uuid, role_code text, role_name text,
        status text, requested_by text, request_reason text, requested_at timestamp with time zone,
        decided_by text, decided_at timestamp with time zone, decision_note text, closed_by text,
        closed_at timestamp with time zone, closed_reason text, may_decide boolean, may_close boolean, version bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
DECLARE
    me uuid := control_center.require_employee();
    asks boolean := control_center.allowed('CC_DATASET_REQUEST');
BEGIN
    RETURN QUERY
    SELECT a.id, a.dataset_code, d.name, a.role_id, r.code, r.name, a.status, rq.full_name, a.request_reason,
           a.requested_at, dc.full_name, a.decided_at, a.decision_note, cl.full_name, a.closed_at, a.closed_reason,
           a.status = 'REQUESTED' AND control_center.dataset_owns(a.dataset_code) AND a.requested_by <> me,
           a.status = 'OPEN' AND (asks OR control_center.dataset_owns(a.dataset_code)),
           a.version
    FROM control_center.dataset_access a
    JOIN control_center.datasets d ON d.code = a.dataset_code
    JOIN control_center.roles r ON r.id = a.role_id
    JOIN control_center.employees rq ON rq.id = a.requested_by
    LEFT JOIN control_center.employees dc ON dc.id = a.decided_by
    LEFT JOIN control_center.employees cl ON cl.id = a.closed_by
    WHERE asks OR control_center.dataset_owns(a.dataset_code)
    ORDER BY CASE a.status WHEN 'REQUESTED' THEN 0 WHEN 'OPEN' THEN 1 ELSE 2 END, d.position, r.name, a.requested_at DESC;
END;
$$;

-- The roles a dataset can be asked for, for those who ask: they need not read the Roles page.
CREATE FUNCTION control_center.dataset_roles() RETURNS TABLE(id uuid, code text, name text)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM control_center.require_employee();
    IF NOT control_center.allowed('CC_DATASET_REQUEST') THEN
        RETURN;
    END IF;
    RETURN QUERY SELECT r.id, r.code, r.name FROM control_center.roles r WHERE r.active AND NOT r.is_super ORDER BY r.name;
END;
$$;

CREATE FUNCTION control_center.dataset_access_request(p_code text, p_role uuid, p_reason text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    ds control_center.datasets%ROWTYPE;
    role control_center.roles%ROWTYPE;
    created uuid;
BEGIN
    PERFORM control_center.require('CC_DATASET_REQUEST');
    SELECT * INTO ds FROM control_center.datasets WHERE code = p_code;
    SELECT * INTO role FROM control_center.roles WHERE id = p_role;
    IF ds.code IS NULL OR role.id IS NULL THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF NULLIF(btrim(p_reason), '') IS NULL THEN
        RETURN 'REASON';
    END IF;
    IF role.is_super THEN
        RETURN 'SUPER_ROLE';
    END IF;
    IF NOT role.active THEN
        RETURN 'INACTIVE_ROLE';
    END IF;
    IF EXISTS (SELECT 1 FROM control_center.dataset_access a WHERE a.dataset_code = p_code AND a.role_id = p_role
               AND a.status IN ('REQUESTED', 'OPEN')) THEN
        RETURN 'ALREADY';
    END IF;
    INSERT INTO control_center.dataset_access (dataset_code, role_id, status, requested_by, request_reason)
    VALUES (p_code, p_role, 'REQUESTED', me, btrim(p_reason))
    RETURNING id INTO created;
    PERFORM control_center.record_event('DATASET_ACCESS_REQUESTED', 'DatasetAccess', created::text, NULL,
        jsonb_build_object('dataset', p_code, 'role', role.code), btrim(p_reason), NULL, NULL);
    PERFORM control_center.notify(
        ARRAY(SELECT h FROM unnest(COALESCE(control_center.holders_of(ds.owner_permission), '{}')) h WHERE h <> me),
        me, 'DATASET_ACCESS_REQUESTED', ds.name || ' asked for ' || role.name, btrim(p_reason), '/platform/datasets');
    RETURN 'OK:' || created;
END;
$$;

CREATE FUNCTION control_center.dataset_access_decide(p_id uuid, p_version bigint, p_decision text, p_note text)
    RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    access control_center.dataset_access%ROWTYPE;
    ds control_center.datasets%ROWTYPE;
    role_code text;
BEGIN
    SELECT * INTO access FROM control_center.dataset_access WHERE id = p_id FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    SELECT * INTO ds FROM control_center.datasets WHERE code = access.dataset_code;
    IF NOT control_center.allowed(ds.owner_permission) THEN
        RETURN 'NOT_OWNER';
    END IF;
    IF access.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    IF access.status <> 'REQUESTED' THEN
        RETURN 'DECIDED';
    END IF;
    IF access.requested_by = me THEN
        RETURN 'OWN_REQUEST';
    END IF;
    IF p_decision = 'OPEN' THEN
        UPDATE control_center.dataset_access SET status = 'OPEN', decided_by = me, decided_at = now(),
            decision_note = NULLIF(btrim(p_note), ''), version = version + 1
        WHERE id = p_id;
    ELSIF p_decision = 'REFUSE' THEN
        IF NULLIF(btrim(p_note), '') IS NULL THEN
            RETURN 'NOTE';
        END IF;
        UPDATE control_center.dataset_access SET status = 'REFUSED', decided_by = me, decided_at = now(),
            decision_note = btrim(p_note), version = version + 1
        WHERE id = p_id;
    ELSE
        RETURN 'DECISION';
    END IF;
    SELECT code INTO role_code FROM control_center.roles WHERE id = access.role_id;
    PERFORM control_center.record_event(CASE WHEN p_decision = 'OPEN' THEN 'DATASET_OPENED' ELSE 'DATASET_REFUSED' END,
        'DatasetAccess', p_id::text, jsonb_build_object('status', access.status),
        jsonb_build_object('dataset', access.dataset_code, 'role', role_code),
        COALESCE(NULLIF(btrim(p_note), ''), 'Opened'), NULL, NULL);
    PERFORM control_center.notify(ARRAY[access.requested_by], me, 'DATASET_ACCESS_DECIDED',
        ds.name || CASE WHEN p_decision = 'OPEN' THEN ' is open to ' ELSE ' is refused for ' END || role_code,
        NULLIF(btrim(p_note), ''), '/platform/datasets');
    RETURN 'OK';
END;
$$;

-- Closes an opening. Taking access away is open to the team that owns the data and to those who ask for it.
CREATE FUNCTION control_center.dataset_access_close(p_id uuid, p_version bigint, p_reason text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    access control_center.dataset_access%ROWTYPE;
    role_code text;
BEGIN
    SELECT * INTO access FROM control_center.dataset_access WHERE id = p_id FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF NOT (control_center.allowed('CC_DATASET_REQUEST') OR control_center.dataset_owns(access.dataset_code)) THEN
        RETURN 'NOT_OWNER';
    END IF;
    IF access.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    IF access.status <> 'OPEN' THEN
        RETURN 'CLOSED';
    END IF;
    IF NULLIF(btrim(p_reason), '') IS NULL THEN
        RETURN 'REASON';
    END IF;
    UPDATE control_center.dataset_access SET status = 'CLOSED', closed_by = me, closed_at = now(),
        closed_reason = btrim(p_reason), version = version + 1
    WHERE id = p_id;
    SELECT code INTO role_code FROM control_center.roles WHERE id = access.role_id;
    PERFORM control_center.record_event('DATASET_CLOSED', 'DatasetAccess', p_id::text, jsonb_build_object('status', 'OPEN'),
        jsonb_build_object('dataset', access.dataset_code, 'role', role_code), btrim(p_reason), NULL, NULL);
    RETURN 'OK';
END;
$$;

-- The datasets themselves. Not callable by the application: dataset_rows checks the caller first.
CREATE FUNCTION control_center.ds_customers(p_from date, p_to date) RETURNS SETOF jsonb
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
        'promotionCodes', i.codes, 'paid', COALESCE(pay.paid, 0), 'failedPayments', COALESCE(pay.failed, 0))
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

CREATE FUNCTION control_center.ds_usage(p_from date, p_to date) RETURNS SETOF jsonb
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
        'usersUsedPercent', CASE WHEN p.max_users > 0 THEN round(u.users * 100.0 / p.max_users, 1) END)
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

CREATE FUNCTION control_center.ds_support(p_from date, p_to date) RETURNS SETOF jsonb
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
        'articlesLinked', (SELECT count(*) FROM control_center.kb_ticket_links l WHERE l.ticket_id = k.id))
    FROM support_tickets k
    JOIN tenants t ON t.id = k.tenant_id
    LEFT JOIN control_center.ticket_details d ON d.ticket_id = k.id
    LEFT JOIN control_center.ticket_categories c ON c.code = d.category
    LEFT JOIN control_center.ticket_sla s ON s.ticket_id = k.id
    WHERE (k.created_at AT TIME ZONE 'Asia/Kolkata')::date BETWEEN date_trunc('month', p_from)::date
          AND (date_trunc('month', p_to) + interval '1 month - 1 day')::date
    ORDER BY k.created_at;
$$;

CREATE FUNCTION control_center.ds_sales(p_from date, p_to date) RETURNS SETOF jsonb
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT jsonb_build_object(
        'opportunity', o.number, 'month', to_char(o.created_at AT TIME ZONE 'Asia/Kolkata', 'YYYY-MM'),
        'company', o.company, 'source', l.source, 'stage', o.stage, 'won', o.stage = 'WON', 'value', o.value,
        'expectedCloseMonth', to_char(o.expected_close_on, 'YYYY-MM'),
        'closedMonth', to_char(o.closed_at AT TIME ZONE 'Asia/Kolkata', 'YYYY-MM'),
        'daysToClose', CASE WHEN o.closed_at IS NOT NULL
            THEN (o.closed_at AT TIME ZONE 'Asia/Kolkata')::date - (o.created_at AT TIME ZONE 'Asia/Kolkata')::date END,
        'lostReason', o.lost_reason,
        'proposals', (SELECT count(*) FROM control_center.proposals p WHERE p.opportunity_id = o.id),
        'bestDiscountPercent', (SELECT max(p.discount_percent) FROM control_center.proposals p WHERE p.opportunity_id = o.id))
    FROM control_center.opportunities o
    LEFT JOIN control_center.leads l ON l.id = o.lead_id
    WHERE (o.created_at AT TIME ZONE 'Asia/Kolkata')::date BETWEEN date_trunc('month', p_from)::date
          AND (date_trunc('month', p_to) + interval '1 month - 1 day')::date
    ORDER BY o.created_at;
$$;

-- A dataset's rows over whole months, or none for someone it is not open to.
CREATE FUNCTION control_center.dataset_rows(p_code text, p_from date, p_to date) RETURNS SETOF jsonb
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
    END IF;
END;
$$;

-- Reports the caller may see: their own, and those shared over a dataset they can read.
CREATE FUNCTION control_center.report_list()
    RETURNS TABLE(id uuid, number text, name text, description text, dataset_code text, dataset_name text,
        definition jsonb, shared boolean, owner text, mine boolean, readable boolean,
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
    SELECT r.id, r.number, r.name, r.description, r.dataset_code, d.name, r.definition, r.shared, e.full_name,
           r.owner_id = me, control_center.dataset_readable(r.dataset_code), r.created_at, r.updated_at, r.version
    FROM control_center.report_definitions r
    JOIN control_center.datasets d ON d.code = r.dataset_code
    JOIN control_center.employees e ON e.id = r.owner_id
    WHERE r.deleted_at IS NULL
      AND (r.owner_id = me OR (r.shared AND control_center.dataset_readable(r.dataset_code)))
    ORDER BY r.name;
END;
$$;

CREATE FUNCTION control_center.report_create(p_name text, p_description text, p_dataset text, p_definition jsonb,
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
    INSERT INTO control_center.report_definitions (name, description, dataset_code, definition, shared, owner_id)
    VALUES (btrim(p_name), NULLIF(btrim(p_description), ''), p_dataset, p_definition, COALESCE(p_shared, false), me)
    RETURNING id INTO created;
    RETURN 'OK:' || created;
END;
$$;

CREATE FUNCTION control_center.report_save(p_id uuid, p_version bigint, p_name text, p_description text,
        p_definition jsonb, p_shared boolean) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    report control_center.report_definitions%ROWTYPE;
BEGIN
    PERFORM control_center.require('PLATFORM_ANALYTICS_VIEW');
    SELECT * INTO report FROM control_center.report_definitions WHERE id = p_id AND deleted_at IS NULL FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF report.owner_id <> me THEN
        RETURN 'NOT_YOURS';
    END IF;
    IF report.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    IF NOT control_center.dataset_readable(report.dataset_code) THEN
        RETURN 'NOT_OPEN';
    END IF;
    IF NULLIF(btrim(p_name), '') IS NULL THEN
        RETURN 'NAME';
    END IF;
    UPDATE control_center.report_definitions SET name = btrim(p_name), description = NULLIF(btrim(p_description), ''),
        definition = p_definition, shared = COALESCE(p_shared, false), updated_at = now(), version = version + 1
    WHERE id = p_id;
    RETURN 'OK';
END;
$$;

CREATE FUNCTION control_center.report_delete(p_id uuid, p_version bigint) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    report control_center.report_definitions%ROWTYPE;
BEGIN
    SELECT * INTO report FROM control_center.report_definitions WHERE id = p_id AND deleted_at IS NULL FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF report.owner_id <> me THEN
        RETURN 'NOT_YOURS';
    END IF;
    IF report.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    UPDATE control_center.report_definitions SET deleted_at = now(), updated_at = now(), version = version + 1
    WHERE id = p_id;
    RETURN 'OK';
END;
$$;

-- Keeps an export the application made from rows it read through dataset_rows, with who made it and why.
CREATE FUNCTION control_center.analytics_export_record(p_report uuid, p_dataset text, p_from date, p_to date,
        p_reason text, p_rows integer, p_file_name text, p_content bytea) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    report_name text;
    created uuid;
BEGIN
    PERFORM control_center.require('PLATFORM_ANALYTICS_EXPORT');
    IF NOT control_center.dataset_readable(p_dataset) THEN
        RETURN 'NOT_OPEN';
    END IF;
    IF NULLIF(btrim(p_reason), '') IS NULL THEN
        RETURN 'REASON';
    END IF;
    IF p_report IS NOT NULL THEN
        SELECT name INTO report_name FROM control_center.report_definitions
        WHERE id = p_report AND deleted_at IS NULL AND dataset_code = p_dataset;
        IF report_name IS NULL THEN
            RETURN 'NOT_FOUND';
        END IF;
    END IF;
    INSERT INTO control_center.analytics_exports (report_id, report_name, dataset_code, period_from, period_to,
        exported_by, reason, row_count, file_name, content)
    VALUES (p_report, report_name, p_dataset, p_from, p_to, me, btrim(p_reason), p_rows, p_file_name, p_content)
    RETURNING id INTO created;
    PERFORM control_center.record_event('ANALYTICS_EXPORTED', 'AnalyticsExport', created::text, NULL,
        jsonb_build_object('dataset', p_dataset, 'report', report_name, 'rows', p_rows, 'from', p_from, 'to', p_to),
        btrim(p_reason), NULL, NULL);
    RETURN 'OK:' || created;
END;
$$;

-- One's own exports; a Super Admin sees everyone's.
CREATE FUNCTION control_center.analytics_export_list()
    RETURNS TABLE(id uuid, report_id uuid, report_name text, dataset_code text, dataset_name text, period_from date,
        period_to date, exported_by text, reason text, row_count integer, file_name text,
        created_at timestamp with time zone, expires_at timestamp with time zone, available boolean, mine boolean)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
DECLARE
    me uuid := control_center.require_employee();
    everyone boolean := control_center.is_super(current_app_user_id());
BEGIN
    RETURN QUERY
    SELECT x.id, x.report_id, x.report_name, x.dataset_code, d.name, x.period_from, x.period_to, e.full_name, x.reason,
           x.row_count, x.file_name, x.created_at, x.expires_at,
           x.erased_at IS NULL AND x.expires_at > now(), x.exported_by = me
    FROM control_center.analytics_exports x
    JOIN control_center.datasets d ON d.code = x.dataset_code
    JOIN control_center.employees e ON e.id = x.exported_by
    WHERE everyone OR x.exported_by = me
    ORDER BY x.created_at DESC
    LIMIT 200;
END;
$$;

-- An export's file, only for whoever made it, and only while it is kept and its dataset is still open to them.
CREATE FUNCTION control_center.analytics_export_file(p_id uuid) RETURNS TABLE(file_name text, content bytea)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
DECLARE
    me uuid := control_center.require_employee();
BEGIN
    RETURN QUERY
    SELECT x.file_name, x.content FROM control_center.analytics_exports x
    WHERE x.id = p_id AND x.exported_by = me AND x.erased_at IS NULL AND x.expires_at > now()
      AND control_center.dataset_readable(x.dataset_code);
END;
$$;

-- For the daily job: erases files past their seven days. The record of each export stays.
CREATE FUNCTION control_center.analytics_export_erase_due() RETURNS integer
    LANGUAGE sql SECURITY DEFINER SET search_path TO 'public'
    AS $$
    WITH erased AS (
        UPDATE control_center.analytics_exports SET content = NULL, erased_at = now()
        WHERE erased_at IS NULL AND expires_at <= now()
        RETURNING 1)
    SELECT count(*)::integer FROM erased;
$$;

REVOKE ALL ON ALL FUNCTIONS IN SCHEMA control_center FROM PUBLIC;
GRANT EXECUTE ON FUNCTION
    control_center.dataset_readable(text), control_center.dataset_list(), control_center.dataset_access_list(),
    control_center.dataset_access_request(text, uuid, text), control_center.dataset_roles(),
    control_center.dataset_access_decide(uuid, bigint, text, text),
    control_center.dataset_access_close(uuid, bigint, text),
    control_center.dataset_rows(text, date, date),
    control_center.report_list(), control_center.report_create(text, text, text, jsonb, boolean),
    control_center.report_save(uuid, bigint, text, text, jsonb, boolean), control_center.report_delete(uuid, bigint),
    control_center.analytics_export_record(uuid, text, date, date, text, integer, text, bytea),
    control_center.analytics_export_list(), control_center.analytics_export_file(uuid),
    control_center.analytics_export_erase_due()
TO ${approle};
