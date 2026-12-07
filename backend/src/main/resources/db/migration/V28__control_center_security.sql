-- Security: incidents, vulnerabilities with deadlines and risk exceptions, and access reviews. See
-- docs/CONTROL_CENTER_PLAN.md, slice 3d.
--
-- Anyone in the Control Center reports an incident and follows their own report; the security team works them. A
-- vulnerability is due by its severity's deadline; accepting the risk instead is an approval of slice 2b, decided by
-- whoever may accept risk and never by whoever asks, and it lapses on its expiry date. An access review lists every role
-- every operator holds; each line is kept or revoked by a reviewer, never their own, and revoking ends the role at once.

INSERT INTO control_center.permissions (code, area, description, scopable) VALUES
    ('CC_SECURITY_VIEW', 'Security', 'Read every incident and vulnerability', false),
    ('CC_SECURITY_WORK', 'Security', 'Record and work on incidents and vulnerabilities', false),
    ('CC_SECURITY_MANAGE', 'Security', 'Give incidents and vulnerabilities to others, and close incidents', false),
    ('CC_SECURITY_POLICY_MANAGE', 'Security', 'Change the deadlines for fixing vulnerabilities', false),
    ('CC_RISK_ACCEPT', 'Security', 'Approve accepting the risk of a vulnerability for a time', false),
    ('CC_ACCESS_REVIEW', 'Security', 'Keep or revoke roles in an access review', false),
    ('CC_ACCESS_REVIEW_MANAGE', 'Security', 'Start and close access reviews', false);

INSERT INTO control_center.role_permissions (role_id, permission_code)
SELECT r.id, p FROM control_center.roles r,
     LATERAL unnest(CASE r.code
         WHEN 'SECURITY_ENGINEER' THEN ARRAY['CC_SECURITY_VIEW', 'CC_SECURITY_WORK']
         WHEN 'SENIOR_SECURITY_ENGINEER' THEN ARRAY['CC_SECURITY_VIEW', 'CC_SECURITY_WORK', 'CC_SECURITY_MANAGE',
                                                    'CC_ACCESS_REVIEW']
         WHEN 'SECURITY_MANAGER' THEN ARRAY['CC_SECURITY_VIEW', 'CC_SECURITY_WORK', 'CC_SECURITY_MANAGE',
                                            'CC_SECURITY_POLICY_MANAGE', 'CC_RISK_ACCEPT', 'CC_ACCESS_REVIEW',
                                            'CC_ACCESS_REVIEW_MANAGE']
         WHEN 'READ_ONLY_AUDITOR' THEN ARRAY['CC_SECURITY_VIEW']
     END) p
WHERE r.code IN ('SECURITY_ENGINEER', 'SENIOR_SECURITY_ENGINEER', 'SECURITY_MANAGER', 'READ_ONLY_AUDITOR')
ON CONFLICT DO NOTHING;

INSERT INTO control_center.approval_rules (code, name, description, approver_permission, approvals_needed, self_approval,
                                           asked_directly) VALUES
    ('RISK_EXCEPTION', 'Risk exception', 'Accepting the risk of a vulnerability until a date, instead of fixing it.',
     'CC_RISK_ACCEPT', 1, false, false);

INSERT INTO control_center.notification_types (code, name, description, position) VALUES
    ('INCIDENT_REPORTED', 'An incident is reported', 'Someone reports a security incident.', 15),
    ('SECURITY_ASSIGNED', 'An incident or vulnerability is given to me', 'Someone gives you an incident or a vulnerability.', 16),
    ('VULNERABILITY_OVERDUE', 'A vulnerability is past its deadline', 'A vulnerability you own, or any for whoever sets the deadlines, is not fixed in time, or its accepted risk has lapsed.', 17),
    ('ACCESS_REVIEW_STARTED', 'An access review starts', 'An access review waits for reviewers.', 18);

-- Incidents ---------------------------------------------------------------------------------------------------------------

CREATE SEQUENCE control_center.incident_numbers;

CREATE TABLE control_center.incidents (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    number text NOT NULL UNIQUE DEFAULT 'SI-' || lpad(nextval('control_center.incident_numbers')::text, 6, '0'),
    title text NOT NULL,
    description text NOT NULL,
    category text NOT NULL,
    severity text NOT NULL,
    status text DEFAULT 'OPEN' NOT NULL,
    organisation_id uuid REFERENCES public.tenants (id),
    detected_at timestamp with time zone DEFAULT now() NOT NULL,
    contained_at timestamp with time zone,
    resolved_at timestamp with time zone,
    closed_at timestamp with time zone,
    root_cause text,
    lessons text,
    reported_by uuid NOT NULL REFERENCES control_center.employees (id),
    owner_id uuid REFERENCES control_center.employees (id),
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_cc_incidents_title CHECK (length(btrim(title)) BETWEEN 1 AND 200),
    CONSTRAINT ck_cc_incidents_description CHECK (length(btrim(description)) BETWEEN 1 AND 10000),
    CONSTRAINT ck_cc_incidents_category CHECK (category IN ('UNAUTHORISED_ACCESS', 'DATA_EXPOSURE', 'MALWARE', 'PHISHING',
                                                             'AVAILABILITY', 'LOST_DEVICE', 'OTHER')),
    CONSTRAINT ck_cc_incidents_severity CHECK (severity IN ('SEV1', 'SEV2', 'SEV3', 'SEV4')),
    CONSTRAINT ck_cc_incidents_status CHECK (status IN ('OPEN', 'INVESTIGATING', 'CONTAINED', 'RESOLVED', 'CLOSED')),
    -- Nothing is closed without saying why it happened.
    CONSTRAINT ck_cc_incidents_closed CHECK (status <> 'CLOSED' OR (root_cause IS NOT NULL AND closed_at IS NOT NULL))
);
CREATE INDEX ix_cc_incidents_reported_by ON control_center.incidents (reported_by);
CREATE INDEX ix_cc_incidents_owner ON control_center.incidents (owner_id);
CREATE INDEX ix_cc_incidents_organisation ON control_center.incidents (organisation_id);
CREATE INDEX ix_cc_incidents_status ON control_center.incidents (status, severity);

CREATE TABLE control_center.incident_activity (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    incident_id uuid NOT NULL REFERENCES control_center.incidents (id),
    kind text NOT NULL,
    body text NOT NULL,
    actor_id uuid REFERENCES control_center.employees (id),
    created_at timestamp with time zone DEFAULT clock_timestamp() NOT NULL,
    CONSTRAINT ck_cc_incident_activity_kind CHECK (kind IN ('REPORTED', 'NOTE', 'STATUS', 'SEVERITY', 'OWNER')),
    CONSTRAINT ck_cc_incident_activity_body CHECK (length(btrim(body)) BETWEEN 1 AND 10000)
);
CREATE INDEX ix_cc_incident_activity_incident ON control_center.incident_activity (incident_id, created_at);
CREATE INDEX ix_cc_incident_activity_actor ON control_center.incident_activity (actor_id);

-- Vulnerabilities ---------------------------------------------------------------------------------------------------------

-- Days to fix each severity, counted from when it was found.
CREATE TABLE control_center.vulnerability_policies (
    severity text PRIMARY KEY,
    fix_days integer NOT NULL,
    position integer NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_cc_vulnerability_policies_severity CHECK (severity IN ('CRITICAL', 'HIGH', 'MEDIUM', 'LOW')),
    CONSTRAINT ck_cc_vulnerability_policies_days CHECK (fix_days BETWEEN 1 AND 365)
);
INSERT INTO control_center.vulnerability_policies (severity, fix_days, position) VALUES
    ('CRITICAL', 7, 1), ('HIGH', 30, 2), ('MEDIUM', 90, 3), ('LOW', 180, 4);

CREATE SEQUENCE control_center.vulnerability_numbers;

CREATE TABLE control_center.vulnerabilities (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    number text NOT NULL UNIQUE DEFAULT 'VN-' || lpad(nextval('control_center.vulnerability_numbers')::text, 6, '0'),
    title text NOT NULL,
    description text,
    severity text NOT NULL,
    cvss numeric(3,1),
    asset text NOT NULL,
    source text NOT NULL,
    status text DEFAULT 'OPEN' NOT NULL,
    found_on date NOT NULL,
    due_on date NOT NULL,
    fixed_at timestamp with time zone,
    fix_note text,
    -- When the miss of its deadline was told, once.
    overdue_noticed_at timestamp with time zone,
    owner_id uuid REFERENCES control_center.employees (id),
    reported_by uuid NOT NULL REFERENCES control_center.employees (id),
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_cc_vulnerabilities_title CHECK (length(btrim(title)) BETWEEN 1 AND 200),
    CONSTRAINT ck_cc_vulnerabilities_severity CHECK (severity IN ('CRITICAL', 'HIGH', 'MEDIUM', 'LOW')),
    CONSTRAINT ck_cc_vulnerabilities_cvss CHECK (cvss IS NULL OR cvss BETWEEN 0 AND 10),
    CONSTRAINT ck_cc_vulnerabilities_asset CHECK (length(btrim(asset)) BETWEEN 1 AND 200),
    CONSTRAINT ck_cc_vulnerabilities_source CHECK (source IN ('SCAN', 'PENTEST', 'REPORT', 'ADVISORY', 'OTHER')),
    CONSTRAINT ck_cc_vulnerabilities_status CHECK (status IN ('OPEN', 'IN_PROGRESS', 'FIXED', 'ACCEPTED', 'FALSE_POSITIVE')),
    CONSTRAINT ck_cc_vulnerabilities_fixed CHECK ((status = 'FIXED') = (fixed_at IS NOT NULL))
);
CREATE INDEX ix_cc_vulnerabilities_owner ON control_center.vulnerabilities (owner_id);
CREATE INDEX ix_cc_vulnerabilities_reported_by ON control_center.vulnerabilities (reported_by);
CREATE INDEX ix_cc_vulnerabilities_due ON control_center.vulnerabilities (status, due_on);

-- Accepting a risk for a time. It holds only while APPROVED and unexpired.
CREATE TABLE control_center.risk_exceptions (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    vulnerability_id uuid NOT NULL REFERENCES control_center.vulnerabilities (id),
    request_id uuid NOT NULL UNIQUE REFERENCES control_center.approval_requests (id),
    expires_on date NOT NULL,
    reason text NOT NULL,
    status text DEFAULT 'PENDING' NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT ck_cc_risk_exceptions_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'WITHDRAWN', 'EXPIRED'))
);
CREATE INDEX ix_cc_risk_exceptions_vulnerability ON control_center.risk_exceptions (vulnerability_id);
-- At most one asked or holding for a vulnerability at a time.
CREATE UNIQUE INDEX uq_cc_risk_exceptions_live ON control_center.risk_exceptions (vulnerability_id)
    WHERE status IN ('PENDING', 'APPROVED');

CREATE TABLE control_center.vulnerability_activity (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    vulnerability_id uuid NOT NULL REFERENCES control_center.vulnerabilities (id),
    body text NOT NULL,
    actor_id uuid REFERENCES control_center.employees (id),
    created_at timestamp with time zone DEFAULT clock_timestamp() NOT NULL
);
CREATE INDEX ix_cc_vulnerability_activity_vulnerability ON control_center.vulnerability_activity (vulnerability_id, created_at);
CREATE INDEX ix_cc_vulnerability_activity_actor ON control_center.vulnerability_activity (actor_id);

-- Access reviews ----------------------------------------------------------------------------------------------------------

CREATE SEQUENCE control_center.access_review_numbers;

CREATE TABLE control_center.access_reviews (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    number text NOT NULL UNIQUE DEFAULT 'AR-' || lpad(nextval('control_center.access_review_numbers')::text, 6, '0'),
    name text NOT NULL,
    status text DEFAULT 'OPEN' NOT NULL,
    due_on date,
    started_by uuid NOT NULL REFERENCES control_center.employees (id),
    started_at timestamp with time zone DEFAULT now() NOT NULL,
    closed_by uuid REFERENCES control_center.employees (id),
    closed_at timestamp with time zone,
    CONSTRAINT ck_cc_access_reviews_name CHECK (length(btrim(name)) BETWEEN 1 AND 200),
    CONSTRAINT ck_cc_access_reviews_status CHECK (status IN ('OPEN', 'CLOSED')),
    CONSTRAINT ck_cc_access_reviews_closed CHECK ((status = 'CLOSED') = (closed_at IS NOT NULL))
);
-- One review at a time.
CREATE UNIQUE INDEX uq_cc_access_reviews_open ON control_center.access_reviews ((true)) WHERE status = 'OPEN';
CREATE INDEX ix_cc_access_reviews_started_by ON control_center.access_reviews (started_by);
CREATE INDEX ix_cc_access_reviews_closed_by ON control_center.access_reviews (closed_by);

CREATE TABLE control_center.access_review_items (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    review_id uuid NOT NULL REFERENCES control_center.access_reviews (id),
    employee_id uuid NOT NULL REFERENCES control_center.employees (id),
    role_id uuid NOT NULL REFERENCES control_center.roles (id),
    scope text NOT NULL,
    decision text,
    note text,
    decided_by uuid REFERENCES control_center.employees (id),
    decided_at timestamp with time zone,
    UNIQUE (review_id, employee_id, role_id),
    CONSTRAINT ck_cc_access_review_items_decision CHECK (decision IS NULL OR decision IN ('KEEP', 'REVOKE')),
    CONSTRAINT ck_cc_access_review_items_decided CHECK ((decision IS NULL) = (decided_at IS NULL)),
    -- Nobody reviews their own access, whoever writes it.
    CONSTRAINT ck_cc_access_review_items_self CHECK (decided_by IS DISTINCT FROM employee_id),
    CONSTRAINT ck_cc_access_review_items_revoke CHECK (decision IS DISTINCT FROM 'REVOKE' OR note IS NOT NULL)
);
CREATE INDEX ix_cc_access_review_items_employee ON control_center.access_review_items (employee_id);
CREATE INDEX ix_cc_access_review_items_role ON control_center.access_review_items (role_id);
CREATE INDEX ix_cc_access_review_items_decided_by ON control_center.access_review_items (decided_by);

ALTER TABLE control_center.incidents ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.incident_activity ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.vulnerability_policies ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.vulnerabilities ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.risk_exceptions ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.vulnerability_activity ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.access_reviews ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.access_review_items ENABLE ROW LEVEL SECURITY;

-- Helpers -----------------------------------------------------------------------------------------------------------------

CREATE FUNCTION control_center.security_reads() RETURNS boolean
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT control_center.allowed('CC_SECURITY_VIEW') OR control_center.allowed('CC_SECURITY_WORK')
        OR control_center.allowed('CC_SECURITY_MANAGE');
$$;

-- Who works on security, and so may own an incident or vulnerability.
CREATE FUNCTION control_center.security_person(p_employee uuid) RETURNS boolean
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT p_employee = ANY (COALESCE(control_center.holders_of('CC_SECURITY_WORK'), '{}'))
        OR EXISTS (SELECT 1 FROM control_center.employees e
                   JOIN platform_admins a ON a.user_id = e.user_id AND a.deactivated_at IS NULL
                   WHERE e.id = p_employee AND e.status <> 'EXITED' AND control_center.is_super(e.user_id));
$$;

CREATE FUNCTION control_center.security_people() RETURNS TABLE(id uuid, full_name text, me boolean)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM control_center.require('CC_SECURITY_WORK');
    RETURN QUERY
    SELECT e.id, e.full_name, e.id = control_center.my_employee() FROM control_center.employees e
    WHERE control_center.security_person(e.id) ORDER BY e.full_name, e.id;
END;
$$;

-- Incidents ---------------------------------------------------------------------------------------------------------------

CREATE FUNCTION control_center.incident_rows() RETURNS TABLE(id uuid, number text, title text, description text,
        category text, severity text, status text, organisation_id uuid, organisation text,
        detected_at timestamp with time zone, contained_at timestamp with time zone, resolved_at timestamp with time zone,
        closed_at timestamp with time zone, root_cause text, lessons text, reported_by uuid, reported_by_name text,
        owner_id uuid, owner_name text, created_at timestamp with time zone, updated_at timestamp with time zone,
        version bigint)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT i.id, i.number, i.title, i.description, i.category, i.severity, i.status, i.organisation_id, t.name,
           i.detected_at, i.contained_at, i.resolved_at, i.closed_at, i.root_cause, i.lessons, i.reported_by,
           control_center.employee_name(i.reported_by), i.owner_id, control_center.employee_name(i.owner_id),
           i.created_at, i.updated_at, i.version
    FROM control_center.incidents i LEFT JOIN tenants t ON t.id = i.organisation_id;
$$;

-- Whoever reported it follows it; the security team reads all.
CREATE FUNCTION control_center.incident_visible(p_reporter uuid) RETURNS boolean
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT control_center.security_reads() OR p_reporter = control_center.my_employee();
$$;

-- MINE: reported by or given to me. OPEN: not closed. ALL: everything the caller may read.
CREATE FUNCTION control_center.incident_page(p_view text, p_status text, p_severity text, p_search text, p_limit integer,
        p_offset integer) RETURNS TABLE(id uuid, number text, title text, description text, category text, severity text,
        status text, organisation_id uuid, organisation text, detected_at timestamp with time zone,
        contained_at timestamp with time zone, resolved_at timestamp with time zone, closed_at timestamp with time zone,
        root_cause text, lessons text, reported_by uuid, reported_by_name text, owner_id uuid, owner_name text,
        created_at timestamp with time zone, updated_at timestamp with time zone, version bigint, total bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
DECLARE
    me uuid := control_center.require_employee();
    needle text := NULLIF(lower(btrim(p_search)), '');
BEGIN
    RETURN QUERY
    SELECT r.*, count(*) OVER () FROM control_center.incident_rows() r
    WHERE control_center.incident_visible(r.reported_by)
      AND (COALESCE(p_view, 'ALL') <> 'MINE' OR r.reported_by = me OR r.owner_id = me)
      AND (COALESCE(p_view, 'ALL') <> 'OPEN' OR r.status <> 'CLOSED')
      AND (p_status IS NULL OR r.status = p_status)
      AND (p_severity IS NULL OR r.severity = p_severity)
      AND (needle IS NULL OR lower(r.number) = needle OR position(needle IN lower(r.title)) > 0)
    ORDER BY r.status = 'CLOSED', r.severity, r.detected_at DESC, r.id
    LIMIT p_limit OFFSET p_offset;
END;
$$;

-- Mine: the caller reported it, and so may add notes to it.
CREATE FUNCTION control_center.incident_get(p_id uuid) RETURNS TABLE(id uuid, number text, title text, description text,
        category text, severity text, status text, organisation_id uuid, organisation text,
        detected_at timestamp with time zone, contained_at timestamp with time zone, resolved_at timestamp with time zone,
        closed_at timestamp with time zone, root_cause text, lessons text, reported_by uuid, reported_by_name text,
        owner_id uuid, owner_name text, created_at timestamp with time zone, updated_at timestamp with time zone,
        version bigint, mine boolean)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
DECLARE
    me uuid := control_center.require_employee();
BEGIN
    RETURN QUERY SELECT r.*, r.reported_by = me FROM control_center.incident_rows() r
    WHERE r.id = p_id AND control_center.incident_visible(r.reported_by);
END;
$$;

CREATE FUNCTION control_center.incident_activity_of(p_id uuid) RETURNS TABLE(kind text, body text, actor text,
        created_at timestamp with time zone)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM control_center.require_employee();
    IF NOT EXISTS (SELECT 1 FROM control_center.incidents i WHERE i.id = p_id AND control_center.incident_visible(i.reported_by)) THEN
        RETURN;
    END IF;
    RETURN QUERY
    SELECT a.kind, a.body, control_center.employee_name(a.actor_id), a.created_at
    FROM control_center.incident_activity a WHERE a.incident_id = p_id ORDER BY a.created_at, a.id;
END;
$$;

-- Anyone in the Control Center reports one.
CREATE FUNCTION control_center.incident_report(p_title text, p_description text, p_category text, p_severity text,
        p_organisation uuid, p_detected timestamp with time zone) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    incident control_center.incidents%ROWTYPE;
BEGIN
    IF p_title IS NULL OR length(btrim(p_title)) NOT BETWEEN 1 AND 200 THEN
        RETURN 'TITLE';
    END IF;
    IF p_description IS NULL OR length(btrim(p_description)) NOT BETWEEN 1 AND 10000 THEN
        RETURN 'DESCRIPTION';
    END IF;
    IF p_category NOT IN ('UNAUTHORISED_ACCESS', 'DATA_EXPOSURE', 'MALWARE', 'PHISHING', 'AVAILABILITY', 'LOST_DEVICE', 'OTHER') THEN
        RETURN 'CATEGORY';
    END IF;
    IF p_severity NOT IN ('SEV1', 'SEV2', 'SEV3', 'SEV4') THEN
        RETURN 'SEVERITY';
    END IF;
    IF p_organisation IS NOT NULL AND NOT EXISTS (SELECT 1 FROM tenants WHERE id = p_organisation) THEN
        RETURN 'UNKNOWN_ORGANISATION';
    END IF;
    IF p_detected IS NOT NULL AND p_detected > now() + INTERVAL '5 minutes' THEN
        RETURN 'FUTURE';
    END IF;
    INSERT INTO control_center.incidents (title, description, category, severity, organisation_id, detected_at, reported_by)
    VALUES (btrim(p_title), btrim(p_description), p_category, p_severity, p_organisation, COALESCE(p_detected, now()), me)
    RETURNING * INTO incident;
    INSERT INTO control_center.incident_activity (incident_id, kind, body, actor_id)
    VALUES (incident.id, 'REPORTED', 'Reported as ' || p_severity, me);
    PERFORM control_center.notify(control_center.holders_of('CC_SECURITY_WORK'), me, 'INCIDENT_REPORTED',
        incident.number || ' (' || p_severity || '): ' || incident.title, left(incident.description, 300),
        '/platform/security/incidents/' || incident.id);
    RETURN incident.id::text;
END;
$$;

-- The security team moves it on. Closing needs the root cause and CC_SECURITY_MANAGE; a closed incident stays closed.
CREATE FUNCTION control_center.incident_change(p_id uuid, p_version bigint, p_severity text, p_status text,
        p_root_cause text, p_lessons text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    incident control_center.incidents%ROWTYPE;
BEGIN
    PERFORM control_center.require('CC_SECURITY_WORK');
    SELECT * INTO incident FROM control_center.incidents WHERE id = p_id FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF incident.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    IF incident.status = 'CLOSED' THEN
        RETURN 'CLOSED';
    END IF;
    IF p_severity NOT IN ('SEV1', 'SEV2', 'SEV3', 'SEV4') THEN
        RETURN 'SEVERITY';
    END IF;
    IF p_status NOT IN ('OPEN', 'INVESTIGATING', 'CONTAINED', 'RESOLVED', 'CLOSED') THEN
        RETURN 'STATUS';
    END IF;
    IF p_status = 'CLOSED' AND NOT control_center.allowed('CC_SECURITY_MANAGE') THEN
        RETURN 'NOT_YOURS';
    END IF;
    IF p_status = 'CLOSED' AND (p_root_cause IS NULL OR length(btrim(p_root_cause)) = 0) THEN
        RETURN 'ROOT_CAUSE';
    END IF;
    UPDATE control_center.incidents SET severity = p_severity, status = p_status,
        root_cause = NULLIF(btrim(p_root_cause), ''), lessons = NULLIF(btrim(p_lessons), ''),
        contained_at = CASE WHEN p_status IN ('CONTAINED', 'RESOLVED', 'CLOSED') THEN COALESCE(contained_at, now()) END,
        resolved_at = CASE WHEN p_status IN ('RESOLVED', 'CLOSED') THEN COALESCE(resolved_at, now()) END,
        closed_at = CASE WHEN p_status = 'CLOSED' THEN now() END,
        owner_id = COALESCE(owner_id, CASE WHEN p_status <> 'OPEN' THEN me END),
        version = version + 1, updated_at = now()
    WHERE id = p_id;
    IF incident.severity <> p_severity THEN
        INSERT INTO control_center.incident_activity (incident_id, kind, body, actor_id)
        VALUES (p_id, 'SEVERITY', 'Severity ' || incident.severity || ' to ' || p_severity, me);
    END IF;
    IF incident.status <> p_status THEN
        INSERT INTO control_center.incident_activity (incident_id, kind, body, actor_id)
        VALUES (p_id, 'STATUS', initcap(incident.status) || ' to ' || initcap(p_status), me);
    END IF;
    RETURN 'OK';
END;
$$;

CREATE FUNCTION control_center.incident_note(p_id uuid, p_body text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    incident control_center.incidents%ROWTYPE;
BEGIN
    SELECT * INTO incident FROM control_center.incidents WHERE id = p_id;
    IF NOT FOUND OR NOT control_center.incident_visible(incident.reported_by) THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF NOT control_center.allowed('CC_SECURITY_WORK') AND incident.reported_by <> me THEN
        RETURN 'READ_ONLY';
    END IF;
    IF p_body IS NULL OR length(btrim(p_body)) NOT BETWEEN 1 AND 10000 THEN
        RETURN 'BODY';
    END IF;
    INSERT INTO control_center.incident_activity (incident_id, kind, body, actor_id) VALUES (p_id, 'NOTE', btrim(p_body), me);
    RETURN 'OK';
END;
$$;

-- p_kind INCIDENT or VULNERABILITY. Taking an unowned one needs CC_SECURITY_WORK; anything else CC_SECURITY_MANAGE.
CREATE FUNCTION control_center.security_assign(p_kind text, p_id uuid, p_owner uuid) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    current_owner uuid;
    found_it boolean;
    label text;
BEGIN
    PERFORM control_center.require('CC_SECURITY_WORK');
    IF p_kind = 'INCIDENT' THEN
        SELECT owner_id, true, number INTO current_owner, found_it, label FROM control_center.incidents
        WHERE id = p_id AND status <> 'CLOSED' FOR UPDATE;
    ELSE
        SELECT owner_id, true, number INTO current_owner, found_it, label FROM control_center.vulnerabilities
        WHERE id = p_id FOR UPDATE;
    END IF;
    IF found_it IS NULL THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF NOT (p_owner = me AND current_owner IS NULL) AND NOT control_center.allowed('CC_SECURITY_MANAGE') THEN
        RETURN 'NOT_YOURS';
    END IF;
    IF p_owner IS NOT NULL AND NOT control_center.security_person(p_owner) THEN
        RETURN 'NOT_SECURITY';
    END IF;
    IF current_owner IS NOT DISTINCT FROM p_owner THEN
        RETURN 'OK';
    END IF;
    IF p_kind = 'INCIDENT' THEN
        UPDATE control_center.incidents SET owner_id = p_owner, version = version + 1, updated_at = now() WHERE id = p_id;
        INSERT INTO control_center.incident_activity (incident_id, kind, body, actor_id)
        VALUES (p_id, 'OWNER', COALESCE('Given to ' || control_center.employee_name(p_owner), 'Nobody has it'), me);
    ELSE
        UPDATE control_center.vulnerabilities SET owner_id = p_owner, version = version + 1, updated_at = now() WHERE id = p_id;
        INSERT INTO control_center.vulnerability_activity (vulnerability_id, body, actor_id)
        VALUES (p_id, COALESCE('Given to ' || control_center.employee_name(p_owner), 'Nobody has it'), me);
    END IF;
    IF p_owner IS NOT NULL THEN
        PERFORM control_center.notify(ARRAY[p_owner], me, 'SECURITY_ASSIGNED', label || ' is yours', NULL,
            '/platform/security/' || CASE WHEN p_kind = 'INCIDENT' THEN 'incidents/' ELSE 'vulnerabilities/' END || p_id);
    END IF;
    RETURN 'OK';
END;
$$;

-- Vulnerabilities ---------------------------------------------------------------------------------------------------------

CREATE FUNCTION control_center.vulnerability_rows() RETURNS TABLE(id uuid, number text, title text, description text,
        severity text, cvss numeric, asset text, source text, status text, found_on date, due_on date, overdue boolean,
        fixed_at timestamp with time zone, fix_note text, owner_id uuid, owner_name text, reported_by_name text,
        exception_status text, exception_expires_on date, created_at timestamp with time zone, version bigint)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT v.id, v.number, v.title, v.description, v.severity, v.cvss, v.asset, v.source, v.status, v.found_on, v.due_on,
           v.status IN ('OPEN', 'IN_PROGRESS') AND v.due_on < control_center.hr_today(), v.fixed_at, v.fix_note,
           v.owner_id, control_center.employee_name(v.owner_id), control_center.employee_name(v.reported_by),
           x.status, x.expires_on, v.created_at, v.version
    FROM control_center.vulnerabilities v
    LEFT JOIN LATERAL (SELECT e.status, e.expires_on FROM control_center.risk_exceptions e
                       WHERE e.vulnerability_id = v.id ORDER BY e.created_at DESC LIMIT 1) x ON true;
$$;

-- MINE: given to me. OPEN: not fixed, accepted or false. OVERDUE: past the deadline.
CREATE FUNCTION control_center.vulnerability_page(p_view text, p_severity text, p_search text, p_limit integer,
        p_offset integer) RETURNS TABLE(id uuid, number text, title text, description text, severity text, cvss numeric,
        asset text, source text, status text, found_on date, due_on date, overdue boolean,
        fixed_at timestamp with time zone, fix_note text, owner_id uuid, owner_name text, reported_by_name text,
        exception_status text, exception_expires_on date, created_at timestamp with time zone, version bigint,
        total bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
DECLARE
    needle text := NULLIF(lower(btrim(p_search)), '');
BEGIN
    IF NOT control_center.security_reads() THEN
        PERFORM control_center.require('CC_SECURITY_VIEW');
    END IF;
    RETURN QUERY
    SELECT r.*, count(*) OVER () FROM control_center.vulnerability_rows() r
    WHERE CASE COALESCE(p_view, 'OPEN')
              WHEN 'MINE' THEN r.owner_id = control_center.my_employee() AND r.status IN ('OPEN', 'IN_PROGRESS')
              WHEN 'OPEN' THEN r.status IN ('OPEN', 'IN_PROGRESS')
              WHEN 'OVERDUE' THEN r.overdue
              ELSE true END
      AND (p_severity IS NULL OR r.severity = p_severity)
      AND (needle IS NULL OR lower(r.number) = needle OR position(needle IN lower(r.title)) > 0
           OR position(needle IN lower(r.asset)) > 0)
    ORDER BY r.status NOT IN ('OPEN', 'IN_PROGRESS'), r.due_on, r.id
    LIMIT p_limit OFFSET p_offset;
END;
$$;

-- Empty to whoever may not read security's work.
CREATE FUNCTION control_center.vulnerability_get(p_id uuid) RETURNS TABLE(id uuid, number text, title text,
        description text, severity text, cvss numeric, asset text, source text, status text, found_on date, due_on date,
        overdue boolean, fixed_at timestamp with time zone, fix_note text, owner_id uuid, owner_name text,
        reported_by_name text, exception_status text, exception_expires_on date, created_at timestamp with time zone,
        version bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    IF NOT control_center.security_reads() THEN
        RETURN;
    END IF;
    RETURN QUERY SELECT r.* FROM control_center.vulnerability_rows() r WHERE r.id = p_id;
END;
$$;

CREATE FUNCTION control_center.vulnerability_activity_of(p_id uuid) RETURNS TABLE(body text, actor text,
        created_at timestamp with time zone)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    IF NOT control_center.security_reads() THEN
        RETURN;
    END IF;
    RETURN QUERY SELECT a.body, control_center.employee_name(a.actor_id), a.created_at
    FROM control_center.vulnerability_activity a WHERE a.vulnerability_id = p_id ORDER BY a.created_at, a.id;
END;
$$;

CREATE FUNCTION control_center.vulnerability_record(p_title text, p_description text, p_severity text, p_cvss numeric,
        p_asset text, p_source text, p_found date) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    found date := COALESCE(p_found, control_center.hr_today());
    days integer;
    created uuid;
BEGIN
    PERFORM control_center.require('CC_SECURITY_WORK');
    IF p_title IS NULL OR length(btrim(p_title)) NOT BETWEEN 1 AND 200 THEN
        RETURN 'TITLE';
    END IF;
    SELECT fix_days INTO days FROM control_center.vulnerability_policies WHERE severity = p_severity;
    IF days IS NULL THEN
        RETURN 'SEVERITY';
    END IF;
    IF p_cvss IS NOT NULL AND (p_cvss < 0 OR p_cvss > 10) THEN
        RETURN 'CVSS';
    END IF;
    IF p_asset IS NULL OR length(btrim(p_asset)) NOT BETWEEN 1 AND 200 THEN
        RETURN 'ASSET';
    END IF;
    IF p_source NOT IN ('SCAN', 'PENTEST', 'REPORT', 'ADVISORY', 'OTHER') THEN
        RETURN 'SOURCE';
    END IF;
    IF found > control_center.hr_today() THEN
        RETURN 'FUTURE';
    END IF;
    INSERT INTO control_center.vulnerabilities (title, description, severity, cvss, asset, source, found_on, due_on, reported_by)
    VALUES (btrim(p_title), NULLIF(btrim(p_description), ''), p_severity, p_cvss, btrim(p_asset), p_source, found,
            found + days, me)
    RETURNING id INTO created;
    INSERT INTO control_center.vulnerability_activity (vulnerability_id, body, actor_id)
    VALUES (created, 'Recorded as ' || lower(p_severity) || ', due ' || to_char(found + days, 'DD Mon YYYY'), me);
    RETURN created::text;
END;
$$;

-- A new severity takes today's deadline for it, counted from when it was found.
CREATE FUNCTION control_center.vulnerability_change(p_id uuid, p_version bigint, p_severity text, p_cvss numeric,
        p_status text, p_note text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    vulnerability control_center.vulnerabilities%ROWTYPE;
    days integer;
BEGIN
    PERFORM control_center.require('CC_SECURITY_WORK');
    SELECT * INTO vulnerability FROM control_center.vulnerabilities WHERE id = p_id FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF vulnerability.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    SELECT fix_days INTO days FROM control_center.vulnerability_policies WHERE severity = p_severity;
    IF days IS NULL THEN
        RETURN 'SEVERITY';
    END IF;
    IF p_cvss IS NOT NULL AND (p_cvss < 0 OR p_cvss > 10) THEN
        RETURN 'CVSS';
    END IF;
    -- Accepted comes only from an approved exception.
    IF p_status NOT IN ('OPEN', 'IN_PROGRESS', 'FIXED', 'FALSE_POSITIVE')
       OR (vulnerability.status = 'ACCEPTED' AND p_status <> 'FIXED' AND p_status <> 'ACCEPTED') THEN
        RETURN 'STATUS';
    END IF;
    IF p_status IN ('FIXED', 'FALSE_POSITIVE') AND p_status <> vulnerability.status
       AND (p_note IS NULL OR length(btrim(p_note)) = 0) THEN
        RETURN 'NOTE';
    END IF;
    UPDATE control_center.vulnerabilities SET severity = p_severity, cvss = p_cvss, status = p_status,
        due_on = CASE WHEN p_severity <> vulnerability.severity THEN found_on + days ELSE due_on END,
        overdue_noticed_at = CASE WHEN p_severity <> vulnerability.severity THEN NULL ELSE overdue_noticed_at END,
        fixed_at = CASE WHEN p_status = 'FIXED' THEN COALESCE(fixed_at, now()) END,
        fix_note = CASE WHEN p_status IN ('FIXED', 'FALSE_POSITIVE') THEN COALESCE(NULLIF(btrim(p_note), ''), fix_note) END,
        owner_id = COALESCE(owner_id, CASE WHEN p_status = 'IN_PROGRESS' THEN me END),
        version = version + 1, updated_at = now()
    WHERE id = p_id;
    IF p_status IN ('FIXED', 'FALSE_POSITIVE') THEN
        PERFORM control_center.withdraw_risk_exception(p_id, 'The vulnerability is closed.');
    END IF;
    IF vulnerability.severity <> p_severity THEN
        INSERT INTO control_center.vulnerability_activity (vulnerability_id, body, actor_id)
        VALUES (p_id, 'Severity ' || lower(vulnerability.severity) || ' to ' || lower(p_severity) || ', now due '
                || to_char(vulnerability.found_on + days, 'DD Mon YYYY'), me);
    END IF;
    IF vulnerability.status <> p_status THEN
        INSERT INTO control_center.vulnerability_activity (vulnerability_id, body, actor_id)
        VALUES (p_id, initcap(replace(vulnerability.status, '_', ' ')) || ' to ' || initcap(replace(p_status, '_', ' '))
                || COALESCE(': ' || NULLIF(btrim(p_note), ''), ''), me);
    END IF;
    RETURN 'OK';
END;
$$;

CREATE FUNCTION control_center.withdraw_risk_exception(p_vulnerability uuid, p_note text) RETURNS void
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    waiting record;
BEGIN
    FOR waiting IN
        SELECT q.id, q.requested_by FROM control_center.approval_requests q
        JOIN control_center.risk_exceptions x ON x.request_id = q.id
        WHERE x.vulnerability_id = p_vulnerability AND q.status = 'PENDING'
        FOR UPDATE OF q
    LOOP
        INSERT INTO control_center.approval_actions (request_id, actor_id, action, note)
        VALUES (waiting.id, waiting.requested_by, 'WITHDRAWN', p_note);
        UPDATE control_center.approval_requests SET status = 'WITHDRAWN', decided_at = now() WHERE id = waiting.id;
    END LOOP;
    UPDATE control_center.risk_exceptions SET status = 'WITHDRAWN'
    WHERE vulnerability_id = p_vulnerability AND status = 'APPROVED';
END;
$$;

-- Asks to accept the risk until a date, at most a year away.
CREATE FUNCTION control_center.risk_exception_ask(p_id uuid, p_expires date, p_reason text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    vulnerability control_center.vulnerabilities%ROWTYPE;
    rule control_center.approval_rules%ROWTYPE;
    request uuid;
BEGIN
    PERFORM control_center.require('CC_SECURITY_WORK');
    SELECT * INTO vulnerability FROM control_center.vulnerabilities WHERE id = p_id FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF vulnerability.status NOT IN ('OPEN', 'IN_PROGRESS') THEN
        RETURN 'NOT_OPEN';
    END IF;
    IF EXISTS (SELECT 1 FROM control_center.risk_exceptions WHERE vulnerability_id = p_id AND status IN ('PENDING', 'APPROVED')) THEN
        RETURN 'DUPLICATE';
    END IF;
    IF p_expires IS NULL OR p_expires <= control_center.hr_today() OR p_expires > control_center.hr_today() + 365 THEN
        RETURN 'EXPIRY';
    END IF;
    IF p_reason IS NULL OR length(btrim(p_reason)) = 0 THEN
        RETURN 'REASON';
    END IF;
    SELECT * INTO rule FROM control_center.approval_rules WHERE code = 'RISK_EXCEPTION' AND active;
    IF NOT FOUND THEN
        RETURN 'UNKNOWN_RULE';
    END IF;
    INSERT INTO control_center.approval_requests (rule_id, approver_permission, approvals_needed, self_approval, title,
                                                  details, department_id, requested_by)
    VALUES (rule.id, rule.approver_permission, rule.approvals_needed, rule.self_approval,
            left('Accept the risk of ' || vulnerability.number || ' until ' || to_char(p_expires, 'DD Mon YYYY'), 200),
            left(vulnerability.title || ' (' || lower(vulnerability.severity) || ', ' || vulnerability.asset || '). '
                 || btrim(p_reason), 5000),
            (SELECT department_id FROM control_center.employees WHERE id = me), me)
    RETURNING id INTO request;
    INSERT INTO control_center.risk_exceptions (vulnerability_id, request_id, expires_on, reason)
    VALUES (p_id, request, p_expires, btrim(p_reason));
    INSERT INTO control_center.vulnerability_activity (vulnerability_id, body, actor_id)
    VALUES (p_id, 'Asked to accept the risk until ' || to_char(p_expires, 'DD Mon YYYY'), me);
    RETURN request::text;
END;
$$;

-- An approved exception accepts the risk; a refused or withdrawn one leaves the vulnerability as it was.
CREATE FUNCTION control_center.on_risk_decided() RETURNS trigger
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    exception_row control_center.risk_exceptions%ROWTYPE;
BEGIN
    SELECT * INTO exception_row FROM control_center.risk_exceptions WHERE request_id = NEW.id FOR UPDATE;
    IF NOT FOUND OR exception_row.status <> 'PENDING' THEN
        RETURN NULL;
    END IF;
    UPDATE control_center.risk_exceptions SET status = NEW.status WHERE id = exception_row.id;
    IF NEW.status = 'APPROVED' THEN
        UPDATE control_center.vulnerabilities SET status = 'ACCEPTED', version = version + 1, updated_at = now()
        WHERE id = exception_row.vulnerability_id AND status IN ('OPEN', 'IN_PROGRESS');
    END IF;
    INSERT INTO control_center.vulnerability_activity (vulnerability_id, body, actor_id)
    VALUES (exception_row.vulnerability_id,
            CASE NEW.status WHEN 'APPROVED' THEN 'Risk accepted until ' || to_char(exception_row.expires_on, 'DD Mon YYYY')
                            WHEN 'REJECTED' THEN 'Risk not accepted'
                            ELSE 'Risk exception withdrawn' END, NULL);
    RETURN NULL;
END;
$$;
CREATE TRIGGER trg_approval_requests_risk AFTER UPDATE OF status ON control_center.approval_requests
    FOR EACH ROW WHEN (OLD.status = 'PENDING' AND NEW.status <> 'PENDING')
    EXECUTE FUNCTION control_center.on_risk_decided();

-- Called by the job with no user: lapses exceptions past their date, reopening their vulnerabilities, and tells each
-- miss of a deadline once.
CREATE FUNCTION control_center.vulnerability_sweep() RETURNS integer
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    today date := control_center.hr_today();
    leads uuid[] := COALESCE(control_center.holders_of('CC_SECURITY_POLICY_MANAGE'), '{}');
    lapsed record;
    late record;
    done integer := 0;
BEGIN
    FOR lapsed IN
        UPDATE control_center.risk_exceptions x SET status = 'EXPIRED'
        WHERE x.status = 'APPROVED' AND x.expires_on < today
        RETURNING x.vulnerability_id, x.expires_on
    LOOP
        UPDATE control_center.vulnerabilities SET status = 'OPEN', overdue_noticed_at = NULL, version = version + 1,
            updated_at = now()
        WHERE id = lapsed.vulnerability_id AND status = 'ACCEPTED';
        INSERT INTO control_center.vulnerability_activity (vulnerability_id, body)
        VALUES (lapsed.vulnerability_id, 'The accepted risk lapsed on ' || to_char(lapsed.expires_on, 'DD Mon YYYY')
                || ': open again');
        done := done + 1;
    END LOOP;
    FOR late IN
        UPDATE control_center.vulnerabilities v SET overdue_noticed_at = now()
        WHERE v.status IN ('OPEN', 'IN_PROGRESS') AND v.due_on < today AND v.overdue_noticed_at IS NULL
        RETURNING v.id, v.number, v.title, v.severity, v.due_on, v.owner_id
    LOOP
        PERFORM control_center.notify(
            ARRAY(SELECT DISTINCT r FROM unnest(leads || late.owner_id) r WHERE r IS NOT NULL), NULL,
            'VULNERABILITY_OVERDUE', late.number || ' (' || lower(late.severity) || ') was due '
                || to_char(late.due_on, 'DD Mon YYYY'),
            late.title, '/platform/security/vulnerabilities/' || late.id);
        done := done + 1;
    END LOOP;
    RETURN done;
END;
$$;

CREATE FUNCTION control_center.vulnerability_policy_list() RETURNS TABLE(severity text, fix_days integer, version bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    IF NOT control_center.security_reads() THEN
        PERFORM control_center.require('CC_SECURITY_VIEW');
    END IF;
    RETURN QUERY SELECT p.severity, p.fix_days, p.version FROM control_center.vulnerability_policies p ORDER BY p.position;
END;
$$;

-- Applies to vulnerabilities found or re-graded from now on: deadlines already set do not move.
CREATE FUNCTION control_center.vulnerability_policy_save(p_severity text, p_version bigint, p_days integer, p_reason text,
        p_ip text, p_correlation text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    old control_center.vulnerability_policies%ROWTYPE;
BEGIN
    PERFORM control_center.require('CC_SECURITY_POLICY_MANAGE');
    SELECT * INTO old FROM control_center.vulnerability_policies WHERE severity = p_severity FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF old.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    IF p_days IS NULL OR p_days NOT BETWEEN 1 AND 365 THEN
        RETURN 'DAYS';
    END IF;
    IF (SELECT bool_or(CASE WHEN p.position < old.position THEN p.fix_days > p_days
                            WHEN p.position > old.position THEN p.fix_days < p_days END)
        FROM control_center.vulnerability_policies p WHERE p.severity <> p_severity) THEN
        RETURN 'ORDER';
    END IF;
    UPDATE control_center.vulnerability_policies SET fix_days = p_days, version = version + 1, updated_at = now()
    WHERE severity = p_severity;
    PERFORM control_center.record_event('VULNERABILITY_POLICY_CHANGED', 'VulnerabilityPolicy', p_severity,
        jsonb_build_object('fixDays', old.fix_days), jsonb_build_object('fixDays', p_days), p_reason, p_ip, p_correlation);
    RETURN 'OK';
END;
$$;

-- Access reviews ----------------------------------------------------------------------------------------------------------

CREATE FUNCTION control_center.access_review_list() RETURNS TABLE(id uuid, number text, name text, status text, due_on date,
        started_by text, started_at timestamp with time zone, closed_at timestamp with time zone, items bigint,
        decided bigint, revoked bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    IF NOT (control_center.allowed('CC_ACCESS_REVIEW') OR control_center.allowed('CC_ACCESS_REVIEW_MANAGE')) THEN
        PERFORM control_center.require('CC_ACCESS_REVIEW');
    END IF;
    RETURN QUERY
    SELECT r.id, r.number, r.name, r.status, r.due_on, control_center.employee_name(r.started_by), r.started_at, r.closed_at,
           count(i.id), count(i.decision), count(i.id) FILTER (WHERE i.decision = 'REVOKE')
    FROM control_center.access_reviews r LEFT JOIN control_center.access_review_items i ON i.review_id = r.id
    GROUP BY r.id ORDER BY r.status = 'CLOSED', r.started_at DESC;
END;
$$;

-- Each line, and whether the caller may decide it: not their own, and a revoke only of a role they could give.
CREATE FUNCTION control_center.access_review_items_of(p_review uuid) RETURNS TABLE(id uuid, employee_id uuid,
        employee_name text, department text, role_code text, role_name text, scope text, granted_at timestamp with time zone,
        decision text, note text, decided_by text, decided_at timestamp with time zone, decidable boolean,
        revocable boolean)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
DECLARE
    me uuid := control_center.my_employee();
    open_review boolean;
BEGIN
    IF NOT (control_center.allowed('CC_ACCESS_REVIEW') OR control_center.allowed('CC_ACCESS_REVIEW_MANAGE')) THEN
        PERFORM control_center.require('CC_ACCESS_REVIEW');
    END IF;
    SELECT r.status = 'OPEN' INTO open_review FROM control_center.access_reviews r WHERE r.id = p_review;
    RETURN QUERY
    SELECT i.id, i.employee_id, e.full_name, d.name, ro.code, ro.name, i.scope,
           (SELECT max(er.granted_at) FROM control_center.employee_roles er
            WHERE er.employee_id = i.employee_id AND er.role_id = i.role_id),
           i.decision, i.note, control_center.employee_name(i.decided_by), i.decided_at,
           COALESCE(open_review, false) AND i.decision IS NULL AND i.employee_id <> me
               AND control_center.allowed('CC_ACCESS_REVIEW'),
           control_center.may_grant(current_app_user_id(), i.role_id)
    FROM control_center.access_review_items i
    JOIN control_center.employees e ON e.id = i.employee_id
    LEFT JOIN control_center.departments d ON d.id = e.department_id
    JOIN control_center.roles ro ON ro.id = i.role_id
    WHERE i.review_id = p_review
    ORDER BY i.decision IS NOT NULL, e.full_name, ro.name;
END;
$$;

-- Lists every role every operator with access holds now.
CREATE FUNCTION control_center.access_review_start(p_name text, p_due date) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    review uuid;
    review_number text;
BEGIN
    PERFORM control_center.require('CC_ACCESS_REVIEW_MANAGE');
    IF p_name IS NULL OR length(btrim(p_name)) NOT BETWEEN 1 AND 200 THEN
        RETURN 'NAME';
    END IF;
    IF p_due IS NOT NULL AND p_due < control_center.hr_today() THEN
        RETURN 'DUE';
    END IF;
    IF EXISTS (SELECT 1 FROM control_center.access_reviews WHERE status = 'OPEN') THEN
        RETURN 'ALREADY_OPEN';
    END IF;
    INSERT INTO control_center.access_reviews (name, due_on, started_by) VALUES (btrim(p_name), p_due, me)
    RETURNING id, number INTO review, review_number;
    INSERT INTO control_center.access_review_items (review_id, employee_id, role_id, scope)
    SELECT review, er.employee_id, er.role_id, er.scope
    FROM control_center.employee_roles er
    JOIN control_center.employees e ON e.id = er.employee_id AND e.status <> 'EXITED'
    JOIN platform_admins a ON a.user_id = e.user_id AND a.deactivated_at IS NULL
    WHERE er.ended_at IS NULL;
    PERFORM control_center.notify(
        ARRAY(SELECT r FROM unnest(COALESCE(control_center.holders_of('CC_ACCESS_REVIEW'), '{}')) r WHERE r <> me), me,
        'ACCESS_REVIEW_STARTED', review_number || ': ' || btrim(p_name),
        COALESCE('Due ' || to_char(p_due, 'DD Mon YYYY'), NULL), '/platform/access-reviews/' || review);
    RETURN review::text;
END;
$$;

-- Keeping says the role is still needed; revoking ends it now. Never one's own line.
CREATE FUNCTION control_center.access_review_decide(p_item uuid, p_decision text, p_note text, p_ip text,
        p_correlation text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    item control_center.access_review_items%ROWTYPE;
    role_code text;
BEGIN
    PERFORM control_center.require('CC_ACCESS_REVIEW');
    SELECT i.* INTO item FROM control_center.access_review_items i
    JOIN control_center.access_reviews r ON r.id = i.review_id AND r.status = 'OPEN'
    WHERE i.id = p_item FOR UPDATE OF i;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF item.employee_id = me THEN
        RETURN 'OWN_ACCESS';
    END IF;
    IF item.decision IS NOT NULL THEN
        RETURN 'DECIDED';
    END IF;
    IF p_decision NOT IN ('KEEP', 'REVOKE') THEN
        RETURN 'DECISION';
    END IF;
    IF p_decision = 'REVOKE' THEN
        IF p_note IS NULL OR length(btrim(p_note)) = 0 THEN
            RETURN 'NOTE';
        END IF;
        IF NOT control_center.may_grant(current_app_user_id(), item.role_id) THEN
            RETURN 'BEYOND_YOURS';
        END IF;
        UPDATE control_center.employee_roles SET ended_at = now(), ended_by = current_app_user_id()
        WHERE employee_id = item.employee_id AND role_id = item.role_id AND ended_at IS NULL;
        SELECT code INTO role_code FROM control_center.roles WHERE id = item.role_id;
        PERFORM control_center.record_event('ACCESS_REVOKED', 'Employee', item.employee_id::text,
            jsonb_build_object('role', role_code), '{}'::jsonb, btrim(p_note), p_ip, p_correlation);
    END IF;
    UPDATE control_center.access_review_items SET decision = p_decision, note = NULLIF(btrim(p_note), ''),
        decided_by = me, decided_at = now()
    WHERE id = p_item;
    RETURN 'OK';
END;
$$;

CREATE FUNCTION control_center.access_review_close(p_review uuid) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
BEGIN
    PERFORM control_center.require('CC_ACCESS_REVIEW_MANAGE');
    IF NOT EXISTS (SELECT 1 FROM control_center.access_reviews WHERE id = p_review AND status = 'OPEN') THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF EXISTS (SELECT 1 FROM control_center.access_review_items WHERE review_id = p_review AND decision IS NULL) THEN
        RETURN 'UNDECIDED';
    END IF;
    UPDATE control_center.access_reviews SET status = 'CLOSED', closed_by = me, closed_at = now() WHERE id = p_review;
    RETURN 'OK';
END;
$$;

REVOKE ALL ON ALL FUNCTIONS IN SCHEMA control_center FROM PUBLIC;
GRANT EXECUTE ON FUNCTION
    control_center.security_people(),
    control_center.incident_page(text, text, text, text, integer, integer), control_center.incident_get(uuid),
    control_center.incident_activity_of(uuid),
    control_center.incident_report(text, text, text, text, uuid, timestamp with time zone),
    control_center.incident_change(uuid, bigint, text, text, text, text), control_center.incident_note(uuid, text),
    control_center.security_assign(text, uuid, uuid),
    control_center.vulnerability_page(text, text, text, integer, integer), control_center.vulnerability_get(uuid),
    control_center.vulnerability_activity_of(uuid),
    control_center.vulnerability_record(text, text, text, numeric, text, text, date),
    control_center.vulnerability_change(uuid, bigint, text, numeric, text, text),
    control_center.risk_exception_ask(uuid, date, text), control_center.vulnerability_sweep(),
    control_center.vulnerability_policy_list(),
    control_center.vulnerability_policy_save(text, bigint, integer, text, text, text),
    control_center.access_review_list(), control_center.access_review_items_of(uuid),
    control_center.access_review_start(text, date), control_center.access_review_decide(uuid, text, text, text, text),
    control_center.access_review_close(uuid)
TO ${approle};
