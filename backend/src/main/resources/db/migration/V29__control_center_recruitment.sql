-- Recruitment: openings approved before recruiting, candidates through fixed stages, interviews with blind scorecards,
-- offers checked against the opening's budget, hiring into an employee, and erasing those not hired. See
-- docs/CONTROL_CENTER_PLAN.md, slice 3c-2.
--
-- An opening is an approval of slice 2b, decided by whoever may approve hiring and never by whoever raises it; nobody
-- adds candidates until it is approved. An interviewer sees the other scorecards of an interview only once they have
-- given their own. An offer above the opening's budget is a second approval. A candidate not hired is erased, down to
-- their stage, a set number of months after they were turned down or withdrew.

INSERT INTO control_center.permissions (code, area, description, scopable) VALUES
    ('CC_RECRUIT_WORK', 'HR', 'Add and move candidates on approved openings, and schedule their interviews', false),
    ('CC_RECRUIT_MANAGE', 'HR', 'Raise and cancel openings, and make and settle offers', false),
    ('CC_HIRING_APPROVE', 'HR', 'Approve openings, and offers above an opening''s budget', false),
    ('CC_RECRUIT_SETTINGS', 'HR', 'Change how long candidates not hired are kept', false);

INSERT INTO control_center.role_permissions (role_id, permission_code)
SELECT r.id, p FROM control_center.roles r,
     LATERAL unnest(CASE r.code
         WHEN 'RECRUITER' THEN ARRAY['CC_RECRUIT_WORK']
         WHEN 'RECRUITING_MANAGER' THEN ARRAY['CC_RECRUIT_WORK', 'CC_RECRUIT_MANAGE']
         WHEN 'HR_MANAGER' THEN ARRAY['CC_RECRUIT_WORK', 'CC_RECRUIT_MANAGE', 'CC_HIRING_APPROVE', 'CC_RECRUIT_SETTINGS']
     END) p
WHERE r.code IN ('RECRUITER', 'RECRUITING_MANAGER', 'HR_MANAGER')
ON CONFLICT DO NOTHING;

INSERT INTO control_center.approval_rules (code, name, description, approver_permission, approvals_needed, self_approval,
                                           asked_directly) VALUES
    ('OPENING', 'Job opening', 'Hiring for a new or replacement position, within a budget.', 'CC_HIRING_APPROVE', 1,
     false, false),
    ('OFFER_ABOVE_BUDGET', 'Offer above budget', 'An offer paying more than its opening''s budget allows.',
     'CC_HIRING_APPROVE', 1, false, false);

INSERT INTO control_center.notification_types (code, name, description, position) VALUES
    ('INTERVIEW_SCHEDULED', 'An interview I am on', 'You are asked to interview a candidate, or the interview changes.', 19),
    ('OFFER_ACCEPTED', 'An offer is accepted', 'A candidate accepts an offer for an opening you hire for, or whom you may make an employee.', 20);

CREATE TABLE control_center.recruitment_settings (
    id boolean PRIMARY KEY DEFAULT true,
    retention_months integer DEFAULT 12 NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_cc_recruitment_settings_one CHECK (id),
    CONSTRAINT ck_cc_recruitment_settings_months CHECK (retention_months BETWEEN 1 AND 60)
);
INSERT INTO control_center.recruitment_settings DEFAULT VALUES;

CREATE SEQUENCE control_center.opening_numbers;

CREATE TABLE control_center.openings (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    number text NOT NULL UNIQUE DEFAULT 'OP-' || lpad(nextval('control_center.opening_numbers')::text, 6, '0'),
    title text NOT NULL,
    description text,
    department_id uuid NOT NULL REFERENCES control_center.departments (id),
    hiring_manager_id uuid REFERENCES control_center.employees (id),
    headcount integer NOT NULL,
    budget_min numeric(14,2),
    budget_max numeric(14,2) NOT NULL,
    status text DEFAULT 'PENDING_APPROVAL' NOT NULL,
    request_id uuid UNIQUE REFERENCES control_center.approval_requests (id),
    raised_by uuid NOT NULL REFERENCES control_center.employees (id),
    closed_at timestamp with time zone,
    close_note text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_cc_openings_title CHECK (length(btrim(title)) BETWEEN 1 AND 200),
    CONSTRAINT ck_cc_openings_headcount CHECK (headcount BETWEEN 1 AND 100),
    CONSTRAINT ck_cc_openings_budget CHECK (budget_max > 0 AND (budget_min IS NULL OR budget_min BETWEEN 0 AND budget_max)),
    CONSTRAINT ck_cc_openings_status CHECK (status IN ('PENDING_APPROVAL', 'OPEN', 'REJECTED', 'FILLED', 'CANCELLED'))
);
CREATE INDEX ix_cc_openings_department ON control_center.openings (department_id);
CREATE INDEX ix_cc_openings_hiring_manager ON control_center.openings (hiring_manager_id);
CREATE INDEX ix_cc_openings_raised_by ON control_center.openings (raised_by);

CREATE SEQUENCE control_center.candidate_numbers;

-- Erasing keeps the row, its stage and its dates, and empties everything that says who they were.
CREATE TABLE control_center.candidates (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    number text NOT NULL UNIQUE DEFAULT 'CA-' || lpad(nextval('control_center.candidate_numbers')::text, 6, '0'),
    opening_id uuid NOT NULL REFERENCES control_center.openings (id),
    full_name text,
    email text,
    phone text,
    source text NOT NULL,
    referred_by uuid REFERENCES control_center.employees (id),
    notes text,
    stage text DEFAULT 'APPLIED' NOT NULL,
    stage_changed_at timestamp with time zone DEFAULT now() NOT NULL,
    closed_at timestamp with time zone,
    close_reason text,
    resume_file_name text,
    resume_content_type text,
    resume_size_bytes bigint,
    resume_sha256 text,
    resume_storage_key text,
    employee_id uuid UNIQUE REFERENCES control_center.employees (id),
    erased_at timestamp with time zone,
    added_by uuid NOT NULL REFERENCES control_center.employees (id),
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_cc_candidates_source CHECK (source IN ('REFERRAL', 'JOB_BOARD', 'WEBSITE', 'AGENCY', 'CAMPUS', 'OTHER')),
    CONSTRAINT ck_cc_candidates_stage CHECK (stage IN ('APPLIED', 'SCREENING', 'INTERVIEW', 'OFFER', 'HIRED', 'REJECTED',
                                                       'WITHDRAWN')),
    CONSTRAINT ck_cc_candidates_closed CHECK ((stage IN ('HIRED', 'REJECTED', 'WITHDRAWN')) = (closed_at IS NOT NULL)),
    CONSTRAINT ck_cc_candidates_named CHECK (erased_at IS NOT NULL OR (length(btrim(full_name)) BETWEEN 1 AND 200)),
    CONSTRAINT ck_cc_candidates_erased CHECK (erased_at IS NULL OR (full_name IS NULL AND email IS NULL AND phone IS NULL
        AND notes IS NULL AND close_reason IS NULL AND resume_storage_key IS NULL AND stage IN ('REJECTED', 'WITHDRAWN'))),
    CONSTRAINT ck_cc_candidates_email CHECK (email IS NULL OR email = lower(email))
);
CREATE UNIQUE INDEX uq_cc_candidates_email ON control_center.candidates (opening_id, email) WHERE email IS NOT NULL;
CREATE INDEX ix_cc_candidates_opening ON control_center.candidates (opening_id, stage);
CREATE INDEX ix_cc_candidates_referred_by ON control_center.candidates (referred_by);
CREATE INDEX ix_cc_candidates_added_by ON control_center.candidates (added_by);
CREATE INDEX ix_cc_candidates_erase ON control_center.candidates (closed_at) WHERE erased_at IS NULL;

CREATE TABLE control_center.interviews (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    candidate_id uuid NOT NULL REFERENCES control_center.candidates (id),
    round text NOT NULL,
    mode text NOT NULL,
    scheduled_at timestamp with time zone NOT NULL,
    duration_minutes integer DEFAULT 60 NOT NULL,
    status text DEFAULT 'SCHEDULED' NOT NULL,
    scheduled_by uuid NOT NULL REFERENCES control_center.employees (id),
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_cc_interviews_round CHECK (length(btrim(round)) BETWEEN 1 AND 100),
    CONSTRAINT ck_cc_interviews_mode CHECK (mode IN ('ONSITE', 'VIDEO', 'PHONE')),
    CONSTRAINT ck_cc_interviews_duration CHECK (duration_minutes BETWEEN 15 AND 480),
    CONSTRAINT ck_cc_interviews_status CHECK (status IN ('SCHEDULED', 'DONE', 'CANCELLED'))
);
CREATE INDEX ix_cc_interviews_candidate ON control_center.interviews (candidate_id);
CREATE INDEX ix_cc_interviews_scheduled_by ON control_center.interviews (scheduled_by);

-- Who interviews, and what each of them thought. A scorecard is given once and not changed.
CREATE TABLE control_center.interview_panel (
    interview_id uuid NOT NULL REFERENCES control_center.interviews (id),
    employee_id uuid NOT NULL REFERENCES control_center.employees (id),
    rating integer,
    recommendation text,
    notes text,
    submitted_at timestamp with time zone,
    PRIMARY KEY (interview_id, employee_id),
    CONSTRAINT ck_cc_interview_panel_rating CHECK (rating IS NULL OR rating BETWEEN 1 AND 5),
    CONSTRAINT ck_cc_interview_panel_recommendation CHECK (recommendation IS NULL
        OR recommendation IN ('STRONG_YES', 'YES', 'NO', 'STRONG_NO')),
    CONSTRAINT ck_cc_interview_panel_submitted CHECK ((submitted_at IS NULL)
        = (rating IS NULL AND recommendation IS NULL))
);
CREATE INDEX ix_cc_interview_panel_employee ON control_center.interview_panel (employee_id);

CREATE TABLE control_center.offers (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    candidate_id uuid NOT NULL REFERENCES control_center.candidates (id),
    annual_ctc numeric(14,2) NOT NULL,
    joins_on date NOT NULL,
    status text NOT NULL,
    request_id uuid UNIQUE REFERENCES control_center.approval_requests (id),
    made_by uuid NOT NULL REFERENCES control_center.employees (id),
    settled_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_cc_offers_ctc CHECK (annual_ctc > 0),
    CONSTRAINT ck_cc_offers_status CHECK (status IN ('PENDING_APPROVAL', 'APPROVED', 'REFUSED', 'ACCEPTED', 'DECLINED',
                                                     'WITHDRAWN'))
);
CREATE INDEX ix_cc_offers_candidate ON control_center.offers (candidate_id);
CREATE INDEX ix_cc_offers_made_by ON control_center.offers (made_by);
-- One offer waiting, approved or accepted for a candidate at a time.
CREATE UNIQUE INDEX uq_cc_offers_live ON control_center.offers (candidate_id)
    WHERE status IN ('PENDING_APPROVAL', 'APPROVED', 'ACCEPTED');

CREATE TABLE control_center.candidate_activity (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    candidate_id uuid NOT NULL REFERENCES control_center.candidates (id),
    body text NOT NULL,
    actor_id uuid REFERENCES control_center.employees (id),
    created_at timestamp with time zone DEFAULT clock_timestamp() NOT NULL
);
CREATE INDEX ix_cc_candidate_activity_candidate ON control_center.candidate_activity (candidate_id, created_at);
CREATE INDEX ix_cc_candidate_activity_actor ON control_center.candidate_activity (actor_id);

ALTER TABLE control_center.recruitment_settings ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.openings ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.candidates ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.interviews ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.interview_panel ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.offers ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.candidate_activity ENABLE ROW LEVEL SECURITY;

-- Helpers -----------------------------------------------------------------------------------------------------------------

CREATE FUNCTION control_center.recruits() RETURNS boolean
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT control_center.allowed('CC_RECRUIT_WORK') OR control_center.allowed('CC_RECRUIT_MANAGE')
        OR control_center.allowed('CC_HIRING_APPROVE');
$$;

-- Recruiting reads every opening; its hiring manager and whoever raised it read theirs.
CREATE FUNCTION control_center.opening_readable(p_opening uuid) RETURNS boolean
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT control_center.recruits() OR EXISTS (
        SELECT 1 FROM control_center.openings o WHERE o.id = p_opening
          AND control_center.my_employee() IN (o.hiring_manager_id, o.raised_by));
$$;

-- Recruiting and the opening's hiring manager read a candidate; an interviewer reads only whom they interview.
CREATE FUNCTION control_center.candidate_readable(p_candidate uuid) RETURNS boolean
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT control_center.recruits()
        OR EXISTS (SELECT 1 FROM control_center.candidates c JOIN control_center.openings o ON o.id = c.opening_id
                   WHERE c.id = p_candidate AND o.hiring_manager_id = control_center.my_employee())
        OR EXISTS (SELECT 1 FROM control_center.interviews i
                   JOIN control_center.interview_panel p ON p.interview_id = i.id
                   WHERE i.candidate_id = p_candidate AND p.employee_id = control_center.my_employee());
$$;

CREATE FUNCTION control_center.candidate_note(p_candidate uuid, p_body text, p_actor uuid) RETURNS void
    LANGUAGE sql SECURITY DEFINER SET search_path TO 'public'
    AS $$
    INSERT INTO control_center.candidate_activity (candidate_id, body, actor_id) VALUES (p_candidate, p_body, p_actor);
$$;

CREATE FUNCTION control_center.recruitment_people() RETURNS TABLE(id uuid, full_name text, department text)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    IF NOT control_center.recruits() THEN
        RETURN;
    END IF;
    RETURN QUERY
    SELECT e.id, e.full_name, d.name FROM control_center.employees e
    LEFT JOIN control_center.departments d ON d.id = e.department_id
    WHERE e.status <> 'EXITED' ORDER BY e.full_name, e.id;
END;
$$;

-- Openings ----------------------------------------------------------------------------------------------------------------

CREATE FUNCTION control_center.opening_rows() RETURNS TABLE(id uuid, number text, title text, description text,
        department_id uuid, department text, hiring_manager_id uuid, hiring_manager text, headcount integer, hired bigint,
        budget_min numeric, budget_max numeric, status text, request_id uuid, raised_by text, closed_at timestamp with time zone,
        close_note text, candidates bigint, active_candidates bigint, created_at timestamp with time zone, version bigint)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT o.id, o.number, o.title, o.description, o.department_id, d.name, o.hiring_manager_id,
           control_center.employee_name(o.hiring_manager_id), o.headcount,
           (SELECT count(*) FROM control_center.candidates c WHERE c.opening_id = o.id AND c.stage = 'HIRED'),
           o.budget_min, o.budget_max, o.status, o.request_id, control_center.employee_name(o.raised_by), o.closed_at,
           o.close_note,
           (SELECT count(*) FROM control_center.candidates c WHERE c.opening_id = o.id),
           (SELECT count(*) FROM control_center.candidates c WHERE c.opening_id = o.id AND c.closed_at IS NULL),
           o.created_at, o.version
    FROM control_center.openings o JOIN control_center.departments d ON d.id = o.department_id;
$$;

-- ACTIVE: waiting for approval or open. ALL: everything the caller may read.
CREATE FUNCTION control_center.opening_page(p_view text, p_search text, p_limit integer, p_offset integer)
        RETURNS TABLE(id uuid, number text, title text, description text, department_id uuid, department text,
        hiring_manager_id uuid, hiring_manager text, headcount integer, hired bigint, budget_min numeric,
        budget_max numeric, status text, request_id uuid, raised_by text, closed_at timestamp with time zone,
        close_note text, candidates bigint, active_candidates bigint, created_at timestamp with time zone, version bigint,
        total bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
DECLARE
    needle text := NULLIF(lower(btrim(p_search)), '');
BEGIN
    PERFORM control_center.require_employee();
    RETURN QUERY
    SELECT r.*, count(*) OVER () FROM control_center.opening_rows() r
    WHERE control_center.opening_readable(r.id)
      AND (COALESCE(p_view, 'ACTIVE') <> 'ACTIVE' OR r.status IN ('PENDING_APPROVAL', 'OPEN'))
      AND (needle IS NULL OR lower(r.number) = needle OR position(needle IN lower(r.title)) > 0)
    ORDER BY r.status NOT IN ('PENDING_APPROVAL', 'OPEN'), r.created_at DESC, r.id
    LIMIT p_limit OFFSET p_offset;
END;
$$;

CREATE FUNCTION control_center.opening_get(p_id uuid) RETURNS TABLE(id uuid, number text, title text, description text,
        department_id uuid, department text, hiring_manager_id uuid, hiring_manager text, headcount integer, hired bigint,
        budget_min numeric, budget_max numeric, status text, request_id uuid, raised_by text, closed_at timestamp with time zone,
        close_note text, candidates bigint, active_candidates bigint, created_at timestamp with time zone, version bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM control_center.require_employee();
    RETURN QUERY SELECT r.* FROM control_center.opening_rows() r WHERE r.id = p_id AND control_center.opening_readable(r.id);
END;
$$;

-- Raised for approval at once.
CREATE FUNCTION control_center.opening_raise(p_title text, p_description text, p_department uuid, p_manager uuid,
        p_headcount integer, p_budget_min numeric, p_budget_max numeric) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    rule control_center.approval_rules%ROWTYPE;
    department_name text;
    opening control_center.openings%ROWTYPE;
    request uuid;
BEGIN
    PERFORM control_center.require('CC_RECRUIT_MANAGE');
    IF p_title IS NULL OR length(btrim(p_title)) NOT BETWEEN 1 AND 200 THEN
        RETURN 'TITLE';
    END IF;
    SELECT name INTO department_name FROM control_center.departments WHERE id = p_department AND active;
    IF department_name IS NULL THEN
        RETURN 'DEPARTMENT';
    END IF;
    IF p_manager IS NOT NULL AND NOT EXISTS (SELECT 1 FROM control_center.employees WHERE id = p_manager AND status <> 'EXITED') THEN
        RETURN 'MANAGER';
    END IF;
    IF p_headcount IS NULL OR p_headcount NOT BETWEEN 1 AND 100 THEN
        RETURN 'HEADCOUNT';
    END IF;
    IF p_budget_max IS NULL OR p_budget_max <= 0 OR (p_budget_min IS NOT NULL AND p_budget_min NOT BETWEEN 0 AND p_budget_max) THEN
        RETURN 'BUDGET';
    END IF;
    SELECT * INTO rule FROM control_center.approval_rules WHERE code = 'OPENING' AND active;
    IF NOT FOUND THEN
        RETURN 'UNKNOWN_RULE';
    END IF;
    INSERT INTO control_center.openings (title, description, department_id, hiring_manager_id, headcount, budget_min,
                                         budget_max, raised_by)
    VALUES (btrim(p_title), NULLIF(btrim(p_description), ''), p_department, p_manager, p_headcount, p_budget_min,
            p_budget_max, me)
    RETURNING * INTO opening;
    INSERT INTO control_center.approval_requests (rule_id, approver_permission, approvals_needed, self_approval, title,
                                                  details, department_id, requested_by)
    VALUES (rule.id, rule.approver_permission, rule.approvals_needed, rule.self_approval,
            left('Hire ' || p_headcount || ' ' || btrim(p_title) || ' for ' || department_name || ' (' || opening.number || ')', 200),
            left('Budget ' || COALESCE(p_budget_min || ' to ', 'up to ') || p_budget_max || ' a year each.'
                 || COALESCE(' ' || NULLIF(btrim(p_description), ''), ''), 5000),
            p_department, me)
    RETURNING id INTO request;
    UPDATE control_center.openings SET request_id = request WHERE id = opening.id;
    RETURN opening.id::text;
END;
$$;

-- Cancelling withdraws one still waiting; an open one stops taking candidates, and those still in progress are closed.
CREATE FUNCTION control_center.opening_cancel(p_id uuid, p_version bigint, p_note text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    opening control_center.openings%ROWTYPE;
    waiting record;
BEGIN
    PERFORM control_center.require('CC_RECRUIT_MANAGE');
    SELECT * INTO opening FROM control_center.openings WHERE id = p_id FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF opening.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    IF opening.status NOT IN ('PENDING_APPROVAL', 'OPEN') THEN
        RETURN 'CLOSED';
    END IF;
    IF p_note IS NULL OR length(btrim(p_note)) = 0 THEN
        RETURN 'NOTE';
    END IF;
    IF EXISTS (SELECT 1 FROM control_center.candidates WHERE opening_id = p_id AND stage = 'OFFER') THEN
        RETURN 'OFFER_OUT';
    END IF;
    UPDATE control_center.openings SET status = 'CANCELLED', closed_at = now(), close_note = btrim(p_note),
        version = version + 1, updated_at = now()
    WHERE id = p_id;
    FOR waiting IN
        SELECT q.id FROM control_center.approval_requests q WHERE q.id = opening.request_id AND q.status = 'PENDING'
        FOR UPDATE
    LOOP
        INSERT INTO control_center.approval_actions (request_id, actor_id, action, note)
        VALUES (waiting.id, me, 'WITHDRAWN', btrim(p_note));
        UPDATE control_center.approval_requests SET status = 'WITHDRAWN', decided_at = now() WHERE id = waiting.id;
    END LOOP;
    UPDATE control_center.candidates SET stage = 'WITHDRAWN', closed_at = now(), close_reason = 'The opening was cancelled.',
        stage_changed_at = now(), version = version + 1, updated_at = now()
    WHERE opening_id = p_id AND closed_at IS NULL;
    RETURN 'OK';
END;
$$;

-- Settings ----------------------------------------------------------------------------------------------------------------

CREATE FUNCTION control_center.recruitment_settings_get() RETURNS TABLE(retention_months integer, version bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    IF NOT control_center.recruits() THEN
        RETURN;
    END IF;
    RETURN QUERY SELECT s.retention_months, s.version FROM control_center.recruitment_settings s;
END;
$$;

CREATE FUNCTION control_center.recruitment_settings_save(p_version bigint, p_months integer, p_reason text, p_ip text,
        p_correlation text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    old control_center.recruitment_settings%ROWTYPE;
BEGIN
    PERFORM control_center.require('CC_RECRUIT_SETTINGS');
    SELECT * INTO old FROM control_center.recruitment_settings FOR UPDATE;
    IF old.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    IF p_months IS NULL OR p_months NOT BETWEEN 1 AND 60 THEN
        RETURN 'MONTHS';
    END IF;
    UPDATE control_center.recruitment_settings SET retention_months = p_months, version = version + 1, updated_at = now();
    PERFORM control_center.record_event('RECRUITMENT_RETENTION_CHANGED', 'RecruitmentSettings', 'retention',
        jsonb_build_object('months', old.retention_months), jsonb_build_object('months', p_months), p_reason, p_ip,
        p_correlation);
    RETURN 'OK';
END;
$$;

-- Candidates --------------------------------------------------------------------------------------------------------------

CREATE FUNCTION control_center.candidate_rows() RETURNS TABLE(id uuid, number text, opening_id uuid, opening_number text,
        opening_title text, full_name text, email text, phone text, source text, referred_by uuid, referred_by_name text,
        notes text, stage text, stage_changed_at timestamp with time zone, closed_at timestamp with time zone,
        close_reason text, resume_file_name text, resume_size_bytes bigint, employee_id uuid,
        erased_at timestamp with time zone, added_by text, created_at timestamp with time zone, version bigint)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT c.id, c.number, c.opening_id, o.number, o.title, c.full_name, c.email, c.phone, c.source, c.referred_by,
           control_center.employee_name(c.referred_by), c.notes, c.stage, c.stage_changed_at, c.closed_at, c.close_reason,
           c.resume_file_name, c.resume_size_bytes, c.employee_id, c.erased_at, control_center.employee_name(c.added_by),
           c.created_at, c.version
    FROM control_center.candidates c JOIN control_center.openings o ON o.id = c.opening_id;
$$;

-- An opening's candidates, or with no opening, every candidate the caller may read.
CREATE FUNCTION control_center.candidate_page(p_opening uuid, p_stage text, p_search text, p_limit integer, p_offset integer)
        RETURNS TABLE(id uuid, number text, opening_id uuid, opening_number text, opening_title text, full_name text,
        email text, phone text, source text, referred_by uuid, referred_by_name text, notes text, stage text,
        stage_changed_at timestamp with time zone, closed_at timestamp with time zone, close_reason text,
        resume_file_name text, resume_size_bytes bigint, employee_id uuid, erased_at timestamp with time zone,
        added_by text, created_at timestamp with time zone, version bigint, total bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
DECLARE
    needle text := NULLIF(lower(btrim(p_search)), '');
BEGIN
    PERFORM control_center.require_employee();
    RETURN QUERY
    SELECT r.*, count(*) OVER () FROM control_center.candidate_rows() r
    WHERE control_center.candidate_readable(r.id)
      AND (p_opening IS NULL OR r.opening_id = p_opening)
      AND (p_stage IS NULL OR r.stage = p_stage)
      AND (needle IS NULL OR lower(r.number) = needle OR position(needle IN lower(COALESCE(r.full_name, ''))) > 0
           OR lower(r.email) = needle)
    ORDER BY r.closed_at IS NOT NULL, array_position(ARRAY['OFFER', 'INTERVIEW', 'SCREENING', 'APPLIED', 'HIRED',
             'REJECTED', 'WITHDRAWN'], r.stage), r.stage_changed_at DESC, r.id
    LIMIT p_limit OFFSET p_offset;
END;
$$;

CREATE FUNCTION control_center.candidate_get(p_id uuid) RETURNS TABLE(id uuid, number text, opening_id uuid,
        opening_number text, opening_title text, full_name text, email text, phone text, source text, referred_by uuid,
        referred_by_name text, notes text, stage text, stage_changed_at timestamp with time zone,
        closed_at timestamp with time zone, close_reason text, resume_file_name text, resume_size_bytes bigint,
        employee_id uuid, erased_at timestamp with time zone, added_by text, created_at timestamp with time zone,
        version bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM control_center.require_employee();
    RETURN QUERY SELECT r.* FROM control_center.candidate_rows() r WHERE r.id = p_id AND control_center.candidate_readable(r.id);
END;
$$;

CREATE FUNCTION control_center.candidate_activity_of(p_id uuid) RETURNS TABLE(body text, actor text,
        created_at timestamp with time zone)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    IF NOT control_center.candidate_readable(p_id) THEN
        RETURN;
    END IF;
    RETURN QUERY SELECT a.body, control_center.employee_name(a.actor_id), a.created_at
    FROM control_center.candidate_activity a WHERE a.candidate_id = p_id ORDER BY a.created_at, a.id;
END;
$$;

CREATE FUNCTION control_center.candidate_add(p_opening uuid, p_name text, p_email text, p_phone text, p_source text,
        p_referred_by uuid, p_notes text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    created uuid;
BEGIN
    PERFORM control_center.require('CC_RECRUIT_WORK');
    IF NOT EXISTS (SELECT 1 FROM control_center.openings WHERE id = p_opening) THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM control_center.openings WHERE id = p_opening AND status = 'OPEN') THEN
        RETURN 'NOT_OPEN';
    END IF;
    IF p_name IS NULL OR length(btrim(p_name)) NOT BETWEEN 1 AND 200 THEN
        RETURN 'NAME';
    END IF;
    IF p_source NOT IN ('REFERRAL', 'JOB_BOARD', 'WEBSITE', 'AGENCY', 'CAMPUS', 'OTHER') THEN
        RETURN 'SOURCE';
    END IF;
    IF p_referred_by IS NOT NULL AND NOT EXISTS (SELECT 1 FROM control_center.employees WHERE id = p_referred_by) THEN
        RETURN 'REFERRER';
    END IF;
    IF p_email IS NOT NULL AND EXISTS (SELECT 1 FROM control_center.candidates WHERE opening_id = p_opening
                                       AND email = lower(btrim(p_email))) THEN
        RETURN 'DUPLICATE';
    END IF;
    INSERT INTO control_center.candidates (opening_id, full_name, email, phone, source, referred_by, notes, added_by)
    VALUES (p_opening, btrim(p_name), lower(NULLIF(btrim(p_email), '')), NULLIF(btrim(p_phone), ''), p_source,
            p_referred_by, NULLIF(btrim(p_notes), ''), me)
    RETURNING id INTO created;
    PERFORM control_center.candidate_note(created, 'Added', me);
    RETURN created::text;
END;
$$;

CREATE FUNCTION control_center.candidate_change(p_id uuid, p_version bigint, p_name text, p_email text, p_phone text,
        p_notes text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    candidate control_center.candidates%ROWTYPE;
BEGIN
    PERFORM control_center.require('CC_RECRUIT_WORK');
    SELECT * INTO candidate FROM control_center.candidates WHERE id = p_id FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF candidate.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    IF candidate.erased_at IS NOT NULL THEN
        RETURN 'ERASED';
    END IF;
    IF p_name IS NULL OR length(btrim(p_name)) NOT BETWEEN 1 AND 200 THEN
        RETURN 'NAME';
    END IF;
    IF p_email IS NOT NULL AND EXISTS (SELECT 1 FROM control_center.candidates WHERE opening_id = candidate.opening_id
                                       AND email = lower(btrim(p_email)) AND id <> p_id) THEN
        RETURN 'DUPLICATE';
    END IF;
    UPDATE control_center.candidates SET full_name = btrim(p_name), email = lower(NULLIF(btrim(p_email), '')),
        phone = NULLIF(btrim(p_phone), ''), notes = NULLIF(btrim(p_notes), ''), version = version + 1, updated_at = now()
    WHERE id = p_id;
    RETURN 'OK';
END;
$$;

-- Forward through screening, interview and offer, or out. An offer, and hiring, come only from an offer.
CREATE FUNCTION control_center.candidate_move(p_id uuid, p_version bigint, p_stage text, p_reason text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    candidate control_center.candidates%ROWTYPE;
    labels constant jsonb := '{"APPLIED":"Applied","SCREENING":"Screening","INTERVIEW":"Interview","OFFER":"Offer",
        "HIRED":"Hired","REJECTED":"Turned down","WITHDRAWN":"Withdrew"}';
BEGIN
    PERFORM control_center.require('CC_RECRUIT_WORK');
    SELECT * INTO candidate FROM control_center.candidates WHERE id = p_id FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF candidate.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    IF candidate.closed_at IS NOT NULL THEN
        RETURN 'CLOSED';
    END IF;
    IF p_stage NOT IN ('APPLIED', 'SCREENING', 'INTERVIEW', 'REJECTED', 'WITHDRAWN') THEN
        RETURN 'STAGE';
    END IF;
    IF candidate.stage = 'OFFER' AND p_stage NOT IN ('REJECTED', 'WITHDRAWN') THEN
        RETURN 'STAGE';
    END IF;
    IF p_stage IN ('REJECTED', 'WITHDRAWN') AND (p_reason IS NULL OR length(btrim(p_reason)) = 0) THEN
        RETURN 'REASON';
    END IF;
    IF p_stage = candidate.stage THEN
        RETURN 'OK';
    END IF;
    UPDATE control_center.candidates SET stage = p_stage, stage_changed_at = now(),
        closed_at = CASE WHEN p_stage IN ('REJECTED', 'WITHDRAWN') THEN now() END,
        close_reason = CASE WHEN p_stage IN ('REJECTED', 'WITHDRAWN') THEN btrim(p_reason) END,
        version = version + 1, updated_at = now()
    WHERE id = p_id;
    IF p_stage IN ('REJECTED', 'WITHDRAWN') THEN
        PERFORM control_center.offer_withdraw_live(p_id, 'The candidate is out.');
        UPDATE control_center.interviews SET status = 'CANCELLED', version = version + 1
        WHERE candidate_id = p_id AND status = 'SCHEDULED';
    END IF;
    PERFORM control_center.candidate_note(p_id, (labels ->> candidate.stage) || ' to ' || (labels ->> p_stage)
        || COALESCE(': ' || NULLIF(btrim(p_reason), ''), ''), me);
    RETURN 'OK';
END;
$$;

-- Checked before the bytes are kept (p_key null), then recorded; answers the key of a resume it replaces.
CREATE FUNCTION control_center.candidate_resume_set(p_id uuid, p_name text, p_type text, p_size bigint, p_sha text,
        p_key text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    candidate control_center.candidates%ROWTYPE;
BEGIN
    PERFORM control_center.require('CC_RECRUIT_WORK');
    SELECT * INTO candidate FROM control_center.candidates WHERE id = p_id FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF candidate.erased_at IS NOT NULL THEN
        RETURN 'ERASED';
    END IF;
    IF p_key IS NULL THEN
        RETURN 'OK';
    END IF;
    UPDATE control_center.candidates SET resume_file_name = p_name, resume_content_type = p_type,
        resume_size_bytes = p_size, resume_sha256 = p_sha, resume_storage_key = p_key, updated_at = now()
    WHERE id = p_id;
    PERFORM control_center.candidate_note(p_id, 'Resume added: ' || p_name, control_center.my_employee());
    RETURN COALESCE(candidate.resume_storage_key, 'OK');
END;
$$;

CREATE FUNCTION control_center.candidate_resume_get(p_id uuid) RETURNS TABLE(file_name text, content_type text,
        size_bytes bigint, storage_key text)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM control_center.require_employee();
    RETURN QUERY SELECT c.resume_file_name, c.resume_content_type, c.resume_size_bytes, c.resume_storage_key
    FROM control_center.candidates c
    WHERE c.id = p_id AND c.resume_storage_key IS NOT NULL AND control_center.candidate_readable(c.id);
END;
$$;

-- Interviews --------------------------------------------------------------------------------------------------------------

-- Each interview of a candidate with its panel. Scores of others show to recruiting, and to an interviewer once they
-- have given their own.
CREATE FUNCTION control_center.interviews_of(p_candidate uuid) RETURNS TABLE(id uuid, round text, mode text,
        scheduled_at timestamp with time zone, duration_minutes integer, status text, version bigint,
        employee_id uuid, employee_name text, rating integer, recommendation text, notes text,
        submitted_at timestamp with time zone, me boolean, hidden boolean)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
DECLARE
    me uuid := control_center.my_employee();
    sees_all boolean := control_center.recruits();
BEGIN
    IF NOT control_center.candidate_readable(p_candidate) THEN
        RETURN;
    END IF;
    RETURN QUERY
    SELECT i.id, i.round, i.mode, i.scheduled_at, i.duration_minutes, i.status, i.version, p.employee_id,
           control_center.employee_name(p.employee_id),
           CASE WHEN shown THEN p.rating END, CASE WHEN shown THEN p.recommendation END, CASE WHEN shown THEN p.notes END,
           p.submitted_at, p.employee_id = me, NOT shown AND p.submitted_at IS NOT NULL
    FROM control_center.interviews i
    JOIN control_center.interview_panel p ON p.interview_id = i.id
    CROSS JOIN LATERAL (SELECT p.employee_id = me OR sees_all OR EXISTS (
        SELECT 1 FROM control_center.interview_panel mine
        WHERE mine.interview_id = i.id AND mine.employee_id = me AND mine.submitted_at IS NOT NULL)
        OR (NOT EXISTS (SELECT 1 FROM control_center.interview_panel mine WHERE mine.interview_id = i.id AND mine.employee_id = me))
        AS shown) s
    WHERE i.candidate_id = p_candidate
    ORDER BY i.scheduled_at, i.id, control_center.employee_name(p.employee_id);
END;
$$;

-- Interviews the caller is on, soonest first; with p_upcoming only those still to come or awaiting their scorecard.
CREATE FUNCTION control_center.my_interviews(p_upcoming boolean) RETURNS TABLE(id uuid, candidate_id uuid,
        candidate_number text, candidate_name text, opening_title text, round text, mode text,
        scheduled_at timestamp with time zone, duration_minutes integer, status text, submitted boolean)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
DECLARE
    me uuid := control_center.require_employee();
BEGIN
    RETURN QUERY
    SELECT i.id, c.id, c.number, c.full_name, o.title, i.round, i.mode, i.scheduled_at, i.duration_minutes, i.status,
           p.submitted_at IS NOT NULL
    FROM control_center.interview_panel p
    JOIN control_center.interviews i ON i.id = p.interview_id
    JOIN control_center.candidates c ON c.id = i.candidate_id
    JOIN control_center.openings o ON o.id = c.opening_id
    WHERE p.employee_id = me
      AND (NOT COALESCE(p_upcoming, false) OR (i.status <> 'CANCELLED' AND p.submitted_at IS NULL))
    ORDER BY i.scheduled_at, i.id
    LIMIT 200;
END;
$$;

CREATE FUNCTION control_center.interview_schedule(p_candidate uuid, p_round text, p_mode text,
        p_at timestamp with time zone, p_minutes integer, p_panel uuid[]) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    candidate control_center.candidates%ROWTYPE;
    created uuid;
    panel uuid[] := ARRAY(SELECT DISTINCT unnest(p_panel));
BEGIN
    PERFORM control_center.require('CC_RECRUIT_WORK');
    SELECT * INTO candidate FROM control_center.candidates WHERE id = p_candidate FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF candidate.closed_at IS NOT NULL THEN
        RETURN 'CLOSED';
    END IF;
    IF p_round IS NULL OR length(btrim(p_round)) NOT BETWEEN 1 AND 100 THEN
        RETURN 'ROUND';
    END IF;
    IF p_mode NOT IN ('ONSITE', 'VIDEO', 'PHONE') THEN
        RETURN 'MODE';
    END IF;
    IF p_at IS NULL OR p_at < now() - INTERVAL '1 day' THEN
        RETURN 'WHEN';
    END IF;
    IF p_minutes IS NULL OR p_minutes NOT BETWEEN 15 AND 480 THEN
        RETURN 'DURATION';
    END IF;
    IF cardinality(panel) NOT BETWEEN 1 AND 10 THEN
        RETURN 'PANEL';
    END IF;
    IF EXISTS (SELECT 1 FROM unnest(panel) person WHERE NOT EXISTS (
        SELECT 1 FROM control_center.employees e WHERE e.id = person AND e.status <> 'EXITED')) THEN
        RETURN 'PANEL';
    END IF;
    INSERT INTO control_center.interviews (candidate_id, round, mode, scheduled_at, duration_minutes, scheduled_by)
    VALUES (p_candidate, btrim(p_round), p_mode, p_at, p_minutes, me)
    RETURNING id INTO created;
    INSERT INTO control_center.interview_panel (interview_id, employee_id) SELECT created, unnest(panel);
    IF candidate.stage IN ('APPLIED', 'SCREENING') THEN
        UPDATE control_center.candidates SET stage = 'INTERVIEW', stage_changed_at = now(), version = version + 1,
            updated_at = now()
        WHERE id = p_candidate;
    END IF;
    PERFORM control_center.candidate_note(p_candidate, btrim(p_round) || ' interview scheduled for '
        || to_char(p_at AT TIME ZONE 'Asia/Kolkata', 'DD Mon YYYY HH24:MI') || ' IST', me);
    PERFORM control_center.notify(panel, me, 'INTERVIEW_SCHEDULED',
        btrim(p_round) || ' interview: ' || candidate.number,
        to_char(p_at AT TIME ZONE 'Asia/Kolkata', 'DD Mon YYYY HH24:MI') || ' IST, ' || lower(p_mode),
        '/platform/recruitment/candidates/' || p_candidate);
    RETURN created::text;
END;
$$;

CREATE FUNCTION control_center.interview_cancel(p_id uuid, p_version bigint) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    interview control_center.interviews%ROWTYPE;
BEGIN
    PERFORM control_center.require('CC_RECRUIT_WORK');
    SELECT * INTO interview FROM control_center.interviews WHERE id = p_id FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF interview.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    IF interview.status <> 'SCHEDULED' THEN
        RETURN 'NOT_SCHEDULED';
    END IF;
    UPDATE control_center.interviews SET status = 'CANCELLED', version = version + 1 WHERE id = p_id;
    PERFORM control_center.candidate_note(interview.candidate_id, interview.round || ' interview cancelled',
        control_center.my_employee());
    PERFORM control_center.notify(ARRAY(SELECT employee_id FROM control_center.interview_panel WHERE interview_id = p_id),
        control_center.my_employee(), 'INTERVIEW_SCHEDULED', interview.round || ' interview cancelled', NULL,
        '/platform/recruitment/candidates/' || interview.candidate_id);
    RETURN 'OK';
END;
$$;

-- Only someone on the panel gives a scorecard, once. The last one marks the interview done.
CREATE FUNCTION control_center.scorecard_submit(p_interview uuid, p_rating integer, p_recommendation text, p_notes text)
        RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    interview control_center.interviews%ROWTYPE;
    seat control_center.interview_panel%ROWTYPE;
BEGIN
    SELECT * INTO interview FROM control_center.interviews WHERE id = p_interview FOR UPDATE;
    SELECT * INTO seat FROM control_center.interview_panel WHERE interview_id = p_interview AND employee_id = me;
    IF interview.id IS NULL OR seat.employee_id IS NULL THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF interview.status = 'CANCELLED' THEN
        RETURN 'NOT_SCHEDULED';
    END IF;
    IF seat.submitted_at IS NOT NULL THEN
        RETURN 'SUBMITTED';
    END IF;
    IF interview.scheduled_at > now() THEN
        RETURN 'TOO_EARLY';
    END IF;
    IF p_rating IS NULL OR p_rating NOT BETWEEN 1 AND 5 THEN
        RETURN 'RATING';
    END IF;
    IF p_recommendation NOT IN ('STRONG_YES', 'YES', 'NO', 'STRONG_NO') THEN
        RETURN 'RECOMMENDATION';
    END IF;
    UPDATE control_center.interview_panel SET rating = p_rating, recommendation = p_recommendation,
        notes = NULLIF(btrim(p_notes), ''), submitted_at = now()
    WHERE interview_id = p_interview AND employee_id = me;
    IF NOT EXISTS (SELECT 1 FROM control_center.interview_panel WHERE interview_id = p_interview AND submitted_at IS NULL) THEN
        UPDATE control_center.interviews SET status = 'DONE', version = version + 1 WHERE id = p_interview;
    END IF;
    PERFORM control_center.candidate_note(interview.candidate_id, interview.round || ' scorecard from '
        || control_center.employee_name(me), me);
    RETURN 'OK';
END;
$$;

-- Offers ------------------------------------------------------------------------------------------------------------------

CREATE FUNCTION control_center.offers_of(p_candidate uuid) RETURNS TABLE(id uuid, annual_ctc numeric, joins_on date,
        status text, request_id uuid, made_by text, settled_at timestamp with time zone, created_at timestamp with time zone,
        version bigint, above_budget boolean)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    IF NOT control_center.recruits() AND NOT EXISTS (
        SELECT 1 FROM control_center.candidates c JOIN control_center.openings o ON o.id = c.opening_id
        WHERE c.id = p_candidate AND o.hiring_manager_id = control_center.my_employee()) THEN
        RETURN;
    END IF;
    RETURN QUERY
    SELECT f.id, f.annual_ctc, f.joins_on, f.status, f.request_id, control_center.employee_name(f.made_by), f.settled_at,
           f.created_at, f.version, f.annual_ctc > o.budget_max
    FROM control_center.offers f JOIN control_center.candidates c ON c.id = f.candidate_id
    JOIN control_center.openings o ON o.id = c.opening_id
    WHERE f.candidate_id = p_candidate ORDER BY f.created_at DESC;
END;
$$;

CREATE FUNCTION control_center.offer_withdraw_live(p_candidate uuid, p_note text) RETURNS void
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    waiting record;
BEGIN
    FOR waiting IN
        SELECT q.id, q.requested_by FROM control_center.approval_requests q
        JOIN control_center.offers f ON f.request_id = q.id
        WHERE f.candidate_id = p_candidate AND q.status = 'PENDING'
        FOR UPDATE OF q
    LOOP
        INSERT INTO control_center.approval_actions (request_id, actor_id, action, note)
        VALUES (waiting.id, waiting.requested_by, 'WITHDRAWN', p_note);
        UPDATE control_center.approval_requests SET status = 'WITHDRAWN', decided_at = now() WHERE id = waiting.id;
    END LOOP;
    UPDATE control_center.offers SET status = 'WITHDRAWN', settled_at = now(), version = version + 1
    WHERE candidate_id = p_candidate AND status IN ('PENDING_APPROVAL', 'APPROVED');
END;
$$;

-- Within the opening's budget it is approved at once; above it, it waits for whoever may approve hiring.
CREATE FUNCTION control_center.offer_make(p_candidate uuid, p_ctc numeric, p_joins date) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    candidate control_center.candidates%ROWTYPE;
    opening control_center.openings%ROWTYPE;
    rule control_center.approval_rules%ROWTYPE;
    request uuid;
    above boolean;
BEGIN
    PERFORM control_center.require('CC_RECRUIT_MANAGE');
    SELECT * INTO candidate FROM control_center.candidates WHERE id = p_candidate FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF candidate.closed_at IS NOT NULL THEN
        RETURN 'CLOSED';
    END IF;
    SELECT * INTO opening FROM control_center.openings WHERE id = candidate.opening_id FOR UPDATE;
    IF opening.status <> 'OPEN' THEN
        RETURN 'NOT_OPEN';
    END IF;
    IF EXISTS (SELECT 1 FROM control_center.offers WHERE candidate_id = p_candidate
               AND status IN ('PENDING_APPROVAL', 'APPROVED', 'ACCEPTED')) THEN
        RETURN 'DUPLICATE';
    END IF;
    IF p_ctc IS NULL OR p_ctc <= 0 THEN
        RETURN 'PAY';
    END IF;
    IF p_joins IS NULL OR p_joins < control_center.hr_today() THEN
        RETURN 'JOINS';
    END IF;
    above := p_ctc > opening.budget_max;
    IF above THEN
        SELECT * INTO rule FROM control_center.approval_rules WHERE code = 'OFFER_ABOVE_BUDGET' AND active;
        IF NOT FOUND THEN
            RETURN 'UNKNOWN_RULE';
        END IF;
        INSERT INTO control_center.approval_requests (rule_id, approver_permission, approvals_needed, self_approval,
                                                      title, details, department_id, requested_by)
        VALUES (rule.id, rule.approver_permission, rule.approvals_needed, rule.self_approval,
                left('Offer ' || p_ctc || ' a year for ' || opening.title || ' (' || candidate.number || ', '
                     || opening.number || ')', 200),
                'The opening''s budget is ' || COALESCE(opening.budget_min || ' to ', 'up to ') || opening.budget_max
                    || ' a year. Joining ' || to_char(p_joins, 'DD Mon YYYY') || '.',
                opening.department_id, me)
        RETURNING id INTO request;
    END IF;
    INSERT INTO control_center.offers (candidate_id, annual_ctc, joins_on, status, request_id, made_by)
    VALUES (p_candidate, p_ctc, p_joins, CASE WHEN above THEN 'PENDING_APPROVAL' ELSE 'APPROVED' END, request, me);
    UPDATE control_center.candidates SET stage = 'OFFER', stage_changed_at = now(), version = version + 1, updated_at = now()
    WHERE id = p_candidate;
    PERFORM control_center.candidate_note(p_candidate, 'Offer of ' || p_ctc || ' a year, joining '
        || to_char(p_joins, 'DD Mon YYYY') || CASE WHEN above THEN ': above budget, waiting for approval' ELSE '' END, me);
    RETURN COALESCE(request::text, 'OK');
END;
$$;

CREATE FUNCTION control_center.on_recruitment_decided() RETURNS trigger
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    offer control_center.offers%ROWTYPE;
BEGIN
    UPDATE control_center.openings SET
        status = CASE NEW.status WHEN 'APPROVED' THEN 'OPEN' WHEN 'REJECTED' THEN 'REJECTED' ELSE 'CANCELLED' END,
        closed_at = CASE WHEN NEW.status = 'APPROVED' THEN NULL ELSE now() END,
        version = version + 1, updated_at = now()
    WHERE request_id = NEW.id AND status = 'PENDING_APPROVAL';
    SELECT * INTO offer FROM control_center.offers WHERE request_id = NEW.id AND status = 'PENDING_APPROVAL' FOR UPDATE;
    IF FOUND THEN
        UPDATE control_center.offers SET
            status = CASE NEW.status WHEN 'APPROVED' THEN 'APPROVED' WHEN 'REJECTED' THEN 'REFUSED' ELSE 'WITHDRAWN' END,
            settled_at = CASE WHEN NEW.status = 'APPROVED' THEN NULL ELSE now() END, version = version + 1
        WHERE id = offer.id;
        PERFORM control_center.candidate_note(offer.candidate_id, CASE NEW.status WHEN 'APPROVED' THEN 'Offer above budget approved'
            WHEN 'REJECTED' THEN 'Offer above budget refused' ELSE 'Offer withdrawn' END, NULL);
        IF NEW.status <> 'APPROVED' THEN
            UPDATE control_center.candidates SET stage = 'INTERVIEW', stage_changed_at = now(), version = version + 1,
                updated_at = now()
            WHERE id = offer.candidate_id AND stage = 'OFFER';
        END IF;
    END IF;
    RETURN NULL;
END;
$$;
CREATE TRIGGER trg_approval_requests_recruitment AFTER UPDATE OF status ON control_center.approval_requests
    FOR EACH ROW WHEN (OLD.status = 'PENDING' AND NEW.status <> 'PENDING')
    EXECUTE FUNCTION control_center.on_recruitment_decided();

-- An approved offer is accepted or declined, or withdrawn. Accepting hires; the last hire fills the opening.
CREATE FUNCTION control_center.offer_settle(p_offer uuid, p_version bigint, p_outcome text, p_note text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    offer control_center.offers%ROWTYPE;
    candidate control_center.candidates%ROWTYPE;
    opening control_center.openings%ROWTYPE;
BEGIN
    PERFORM control_center.require('CC_RECRUIT_MANAGE');
    SELECT * INTO offer FROM control_center.offers WHERE id = p_offer FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF offer.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    IF p_outcome NOT IN ('ACCEPTED', 'DECLINED', 'WITHDRAWN') THEN
        RETURN 'OUTCOME';
    END IF;
    IF offer.status <> 'APPROVED' AND NOT (offer.status = 'PENDING_APPROVAL' AND p_outcome = 'WITHDRAWN') THEN
        RETURN 'NOT_APPROVED';
    END IF;
    SELECT * INTO candidate FROM control_center.candidates WHERE id = offer.candidate_id FOR UPDATE;
    SELECT * INTO opening FROM control_center.openings WHERE id = candidate.opening_id FOR UPDATE;
    IF p_outcome = 'ACCEPTED' AND opening.status <> 'OPEN' THEN
        RETURN 'NOT_OPEN';
    END IF;
    IF p_outcome = 'WITHDRAWN' THEN
        PERFORM control_center.offer_withdraw_live(candidate.id, COALESCE(NULLIF(btrim(p_note), ''), 'Offer withdrawn.'));
    ELSE
        UPDATE control_center.offers SET status = p_outcome, settled_at = now(), version = version + 1 WHERE id = p_offer;
    END IF;
    IF p_outcome = 'ACCEPTED' THEN
        UPDATE control_center.candidates SET stage = 'HIRED', stage_changed_at = now(), closed_at = now(),
            version = version + 1, updated_at = now()
        WHERE id = candidate.id;
        IF (SELECT count(*) FROM control_center.candidates WHERE opening_id = opening.id AND stage = 'HIRED') >= opening.headcount THEN
            UPDATE control_center.openings SET status = 'FILLED', closed_at = now(), version = version + 1, updated_at = now()
            WHERE id = opening.id;
            UPDATE control_center.candidates SET stage = 'WITHDRAWN', closed_at = now(),
                close_reason = 'The opening was filled.', stage_changed_at = now(), version = version + 1, updated_at = now()
            WHERE opening_id = opening.id AND closed_at IS NULL AND stage <> 'OFFER';
        END IF;
        PERFORM control_center.notify(
            ARRAY(SELECT DISTINCT r FROM unnest(COALESCE(control_center.holders_of('CC_EMPLOYEE_MANAGE'), '{}')
                  || opening.hiring_manager_id) r WHERE r IS NOT NULL), me,
            'OFFER_ACCEPTED', candidate.full_name || ' accepted: ' || opening.title,
            'Joining ' || to_char(offer.joins_on, 'DD Mon YYYY') || '.', '/platform/recruitment/candidates/' || candidate.id);
    ELSE
        UPDATE control_center.candidates SET stage = 'INTERVIEW', stage_changed_at = now(), version = version + 1,
            updated_at = now()
        WHERE id = candidate.id AND stage = 'OFFER';
    END IF;
    PERFORM control_center.candidate_note(candidate.id, CASE p_outcome WHEN 'ACCEPTED' THEN 'Offer accepted: hired'
        WHEN 'DECLINED' THEN 'Offer declined' ELSE 'Offer withdrawn' END || COALESCE(': ' || NULLIF(btrim(p_note), ''), ''), me);
    RETURN 'OK';
END;
$$;

-- From the joining day, whoever may add employees makes the hire one, with their personal details and, for whoever may
-- set pay, the accepted pay.
CREATE FUNCTION control_center.candidate_make_employee(p_candidate uuid, p_email text, p_reason text, p_ip text,
        p_correlation text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    candidate control_center.candidates%ROWTYPE;
    opening control_center.openings%ROWTYPE;
    offer control_center.offers%ROWTYPE;
    outcome text;
    employee uuid;
BEGIN
    PERFORM control_center.require('CC_EMPLOYEE_MANAGE');
    SELECT * INTO candidate FROM control_center.candidates WHERE id = p_candidate FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF candidate.stage <> 'HIRED' THEN
        RETURN 'NOT_HIRED';
    END IF;
    IF candidate.employee_id IS NOT NULL THEN
        RETURN 'ALREADY_EMPLOYEE';
    END IF;
    SELECT * INTO offer FROM control_center.offers WHERE candidate_id = p_candidate AND status = 'ACCEPTED';
    IF offer.joins_on > control_center.hr_today() THEN
        RETURN 'TOO_EARLY';
    END IF;
    IF p_email IS NULL OR p_email !~ '^[^@\s]+@[^@\s]+\.[^@\s]+$' THEN
        RETURN 'EMAIL';
    END IF;
    SELECT * INTO opening FROM control_center.openings WHERE id = candidate.opening_id;
    outcome := control_center.employee_create(candidate.full_name, p_email, opening.title, opening.department_id, NULL,
        opening.hiring_manager_id, 'PROBATION', offer.joins_on, COALESCE(NULLIF(btrim(p_reason), ''),
        'Hired through ' || opening.number), p_ip, p_correlation);
    IF outcome !~ '^[0-9a-f-]{36}$' THEN
        RETURN outcome;
    END IF;
    employee := outcome::uuid;
    INSERT INTO control_center.hr_records (employee_id, personal_email, personal_phone, updated_by, version)
    VALUES (employee, candidate.email, candidate.phone, me, 1);
    IF control_center.allowed('CC_HR_PAY_MANAGE') THEN
        INSERT INTO control_center.hr_pay (employee_id, annual_ctc, updated_by, version) VALUES (employee, offer.annual_ctc, me, 1);
    END IF;
    UPDATE control_center.candidates SET employee_id = employee, version = version + 1, updated_at = now()
    WHERE id = p_candidate;
    PERFORM control_center.candidate_note(p_candidate, 'Made an employee', me);
    RETURN employee::text;
END;
$$;

-- Retention ---------------------------------------------------------------------------------------------------------------

-- Called by the job with no user. Answers the resume files to delete.
CREATE FUNCTION control_center.candidate_erase_due() RETURNS TABLE(storage_key text)
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
DECLARE
    months integer := (SELECT retention_months FROM control_center.recruitment_settings);
    due uuid[];
BEGIN
    due := ARRAY(SELECT c.id FROM control_center.candidates c
                 WHERE c.erased_at IS NULL AND c.stage IN ('REJECTED', 'WITHDRAWN')
                   AND c.closed_at < now() - make_interval(months => months)
                 ORDER BY c.closed_at LIMIT 500);
    RETURN QUERY SELECT c.resume_storage_key FROM control_center.candidates c
                 WHERE c.id = ANY (due) AND c.resume_storage_key IS NOT NULL;
    UPDATE control_center.interview_panel p SET notes = NULL
    FROM control_center.interviews i WHERE i.id = p.interview_id AND i.candidate_id = ANY (due);
    DELETE FROM control_center.candidate_activity WHERE candidate_id = ANY (due);
    UPDATE control_center.candidates SET full_name = NULL, email = NULL, phone = NULL, notes = NULL, close_reason = NULL,
        resume_file_name = NULL, resume_content_type = NULL, resume_size_bytes = NULL, resume_sha256 = NULL,
        resume_storage_key = NULL, referred_by = NULL, erased_at = now(), updated_at = now()
    WHERE id = ANY (due);
END;
$$;

REVOKE ALL ON ALL FUNCTIONS IN SCHEMA control_center FROM PUBLIC;
GRANT EXECUTE ON FUNCTION
    control_center.recruitment_people(),
    control_center.opening_page(text, text, integer, integer), control_center.opening_get(uuid),
    control_center.opening_raise(text, text, uuid, uuid, integer, numeric, numeric),
    control_center.opening_cancel(uuid, bigint, text),
    control_center.recruitment_settings_get(), control_center.recruitment_settings_save(bigint, integer, text, text, text),
    control_center.candidate_page(uuid, text, text, integer, integer), control_center.candidate_get(uuid),
    control_center.candidate_activity_of(uuid),
    control_center.candidate_add(uuid, text, text, text, text, uuid, text),
    control_center.candidate_change(uuid, bigint, text, text, text, text),
    control_center.candidate_move(uuid, bigint, text, text),
    control_center.candidate_resume_set(uuid, text, text, bigint, text, text), control_center.candidate_resume_get(uuid),
    control_center.interviews_of(uuid), control_center.my_interviews(boolean),
    control_center.interview_schedule(uuid, text, text, timestamp with time zone, integer, uuid[]),
    control_center.interview_cancel(uuid, bigint), control_center.scorecard_submit(uuid, integer, text, text),
    control_center.offers_of(uuid), control_center.offer_make(uuid, numeric, date),
    control_center.offer_settle(uuid, bigint, text, text),
    control_center.candidate_make_employee(uuid, text, text, text, text), control_center.candidate_erase_due()
TO ${approle};
