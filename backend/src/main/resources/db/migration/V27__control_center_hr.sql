-- HR: personal records, pay, documents, leave, attendance, and HR roles configured by HR. See docs/CONTROL_CENTER_PLAN.md,
-- slice 3c.
--
-- Personal data is read only with an HR permission, or by the person it is about. Being someone's manager gives their leave
-- and attendance, never their file. Leave is decided by the reporting manager, or by HR when there is none, and never by
-- the person asking: the database refuses it. Attendance is checked in and out by each person, in India time; HR corrects
-- it with a reason. The HR Manager gives and takes HR roles, never their own, and only roles whose permissions they hold.

INSERT INTO control_center.permissions (code, area, description, scopable) VALUES
    ('CC_HR_RECORD_VIEW', 'HR', 'Read employees'' personal records and documents', false),
    ('CC_HR_RECORD_MANAGE', 'HR', 'Change employees'' personal records and documents', false),
    ('CC_HR_PAY_MANAGE', 'HR', 'Read and change pay grades and pay', false),
    ('CC_LEAVE_MANAGE', 'HR', 'Read everyone''s leave, decide it when nobody else can, and keep leave types and holidays', false),
    ('CC_ATTENDANCE_MANAGE', 'HR', 'Read everyone''s attendance and correct it', false),
    ('CC_HR_ROLE_ASSIGN', 'HR', 'Give and take HR roles from others', false);

INSERT INTO control_center.role_permissions (role_id, permission_code)
SELECT r.id, p FROM control_center.roles r,
     LATERAL unnest(CASE r.code
         WHEN 'HR_MANAGER' THEN ARRAY['CC_HR_RECORD_VIEW', 'CC_HR_RECORD_MANAGE', 'CC_HR_PAY_MANAGE', 'CC_LEAVE_MANAGE',
                                      'CC_ATTENDANCE_MANAGE', 'CC_HR_ROLE_ASSIGN']
         WHEN 'SENIOR_HR' THEN ARRAY['CC_HR_RECORD_VIEW', 'CC_HR_RECORD_MANAGE', 'CC_LEAVE_MANAGE', 'CC_ATTENDANCE_MANAGE']
     END) p
WHERE r.code IN ('HR_MANAGER', 'SENIOR_HR')
ON CONFLICT DO NOTHING;

-- The roles HR gives. The HR Manager role itself stays with Super Admins.
ALTER TABLE control_center.roles ADD COLUMN hr_assignable boolean DEFAULT false NOT NULL;
UPDATE control_center.roles SET hr_assignable = true WHERE code IN ('SENIOR_HR', 'RECRUITER', 'RECRUITING_MANAGER');

INSERT INTO control_center.notification_types (code, name, description, position) VALUES
    ('LEAVE_REQUESTED', 'Leave waits for my decision', 'Someone who reports to you, or anyone when you decide for HR, asks for leave.', 13),
    ('LEAVE_DECIDED', 'My leave is decided', 'Your leave is approved, refused or cancelled by someone else.', 14);

-- Records ---------------------------------------------------------------------------------------------------------------

CREATE TABLE control_center.hr_records (
    employee_id uuid PRIMARY KEY REFERENCES control_center.employees (id),
    date_of_birth date,
    personal_email text,
    personal_phone text,
    address text,
    emergency_contact_name text,
    emergency_contact_phone text,
    updated_by uuid REFERENCES control_center.employees (id),
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_cc_hr_records_email CHECK (personal_email IS NULL OR personal_email = lower(personal_email)),
    CONSTRAINT ck_cc_hr_records_address CHECK (address IS NULL OR length(address) <= 1000)
);
CREATE INDEX ix_cc_hr_records_updated_by ON control_center.hr_records (updated_by);

CREATE TABLE control_center.hr_pay (
    employee_id uuid PRIMARY KEY REFERENCES control_center.employees (id),
    pay_grade text,
    annual_ctc numeric(12,2),
    updated_by uuid REFERENCES control_center.employees (id),
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_cc_hr_pay_ctc CHECK (annual_ctc IS NULL OR annual_ctc >= 0)
);
CREATE INDEX ix_cc_hr_pay_updated_by ON control_center.hr_pay (updated_by);

CREATE TABLE control_center.hr_documents (
    id uuid PRIMARY KEY,
    employee_id uuid NOT NULL REFERENCES control_center.employees (id),
    kind text NOT NULL,
    file_name text NOT NULL,
    content_type text NOT NULL,
    size_bytes bigint NOT NULL,
    sha256 text NOT NULL,
    storage_key text NOT NULL UNIQUE,
    uploaded_by uuid NOT NULL REFERENCES control_center.employees (id),
    uploaded_at timestamp with time zone DEFAULT now() NOT NULL,
    removed_by uuid REFERENCES control_center.employees (id),
    removed_at timestamp with time zone,
    CONSTRAINT ck_cc_hr_documents_kind CHECK (kind IN ('OFFER_LETTER', 'CONTRACT', 'ID_PROOF', 'ADDRESS_PROOF',
                                                       'EDUCATION', 'OTHER')),
    CONSTRAINT ck_cc_hr_documents_removed CHECK ((removed_at IS NULL) = (removed_by IS NULL))
);
CREATE INDEX ix_cc_hr_documents_employee ON control_center.hr_documents (employee_id);
CREATE INDEX ix_cc_hr_documents_uploaded_by ON control_center.hr_documents (uploaded_by);
CREATE INDEX ix_cc_hr_documents_removed_by ON control_center.hr_documents (removed_by);

-- Leave -----------------------------------------------------------------------------------------------------------------

CREATE TABLE control_center.hr_holidays (
    holiday_on date PRIMARY KEY,
    name text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT ck_cc_hr_holidays_name CHECK (length(btrim(name)) BETWEEN 1 AND 200)
);
INSERT INTO control_center.hr_holidays (holiday_on, name) VALUES
    ('2026-01-26', 'Republic Day'), ('2026-08-15', 'Independence Day'), ('2026-10-02', 'Gandhi Jayanti'),
    ('2027-01-26', 'Republic Day'), ('2027-08-15', 'Independence Day'), ('2027-10-02', 'Gandhi Jayanti');

-- annual_days null: no limit, such as unpaid leave.
CREATE TABLE control_center.leave_types (
    code text PRIMARY KEY,
    name text NOT NULL,
    annual_days numeric(5,1),
    paid boolean DEFAULT true NOT NULL,
    active boolean DEFAULT true NOT NULL,
    position integer NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_cc_leave_types_code CHECK (code ~ '^[A-Z][A-Z_]{1,29}$'),
    CONSTRAINT ck_cc_leave_types_name CHECK (length(btrim(name)) BETWEEN 1 AND 100),
    CONSTRAINT ck_cc_leave_types_days CHECK (annual_days IS NULL OR annual_days BETWEEN 0 AND 365)
);
INSERT INTO control_center.leave_types (code, name, annual_days, paid, position) VALUES
    ('CASUAL', 'Casual leave', 12, true, 1),
    ('SICK', 'Sick leave', 12, true, 2),
    ('EARNED', 'Earned leave', 15, true, 3),
    ('UNPAID', 'Unpaid leave', NULL, false, 4);

-- HR's additions to, or deductions from, someone's entitlement for a year.
CREATE TABLE control_center.leave_adjustments (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    employee_id uuid NOT NULL REFERENCES control_center.employees (id),
    leave_type text NOT NULL REFERENCES control_center.leave_types (code),
    year integer NOT NULL,
    days numeric(5,1) NOT NULL,
    reason text NOT NULL,
    adjusted_by uuid NOT NULL REFERENCES control_center.employees (id),
    adjusted_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT ck_cc_leave_adjustments_days CHECK (days <> 0 AND days BETWEEN -365 AND 365),
    CONSTRAINT ck_cc_leave_adjustments_self CHECK (adjusted_by <> employee_id)
);
CREATE INDEX ix_cc_leave_adjustments_employee ON control_center.leave_adjustments (employee_id, year);
CREATE INDEX ix_cc_leave_adjustments_type ON control_center.leave_adjustments (leave_type);
CREATE INDEX ix_cc_leave_adjustments_by ON control_center.leave_adjustments (adjusted_by);

CREATE SEQUENCE control_center.leave_numbers;

CREATE TABLE control_center.leave_requests (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    number text NOT NULL UNIQUE DEFAULT 'LV-' || lpad(nextval('control_center.leave_numbers')::text, 6, '0'),
    employee_id uuid NOT NULL REFERENCES control_center.employees (id),
    leave_type text NOT NULL REFERENCES control_center.leave_types (code),
    starts_on date NOT NULL,
    ends_on date NOT NULL,
    half_day boolean DEFAULT false NOT NULL,
    days numeric(5,1) NOT NULL,
    reason text,
    status text DEFAULT 'PENDING' NOT NULL,
    -- Who decides: the reporting manager when asked. Nobody named: HR.
    approver_id uuid REFERENCES control_center.employees (id),
    decided_by uuid REFERENCES control_center.employees (id),
    decided_at timestamp with time zone,
    decision_note text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_cc_leave_requests_dates CHECK (ends_on >= starts_on
        AND extract(year FROM starts_on) = extract(year FROM ends_on)),
    CONSTRAINT ck_cc_leave_requests_half CHECK (NOT half_day OR starts_on = ends_on),
    CONSTRAINT ck_cc_leave_requests_days CHECK (days > 0),
    CONSTRAINT ck_cc_leave_requests_status CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'CANCELLED')),
    CONSTRAINT ck_cc_leave_requests_decided CHECK ((status = 'PENDING') = (decided_at IS NULL)),
    -- Nobody decides their own leave, whoever writes it.
    CONSTRAINT ck_cc_leave_requests_self CHECK (decided_by IS DISTINCT FROM employee_id OR status = 'CANCELLED'),
    CONSTRAINT ck_cc_leave_requests_approver CHECK (approver_id IS DISTINCT FROM employee_id)
);
CREATE INDEX ix_cc_leave_requests_employee ON control_center.leave_requests (employee_id, starts_on);
CREATE INDEX ix_cc_leave_requests_approver ON control_center.leave_requests (approver_id, status);
CREATE INDEX ix_cc_leave_requests_type ON control_center.leave_requests (leave_type);
CREATE INDEX ix_cc_leave_requests_decided_by ON control_center.leave_requests (decided_by);

-- Attendance ------------------------------------------------------------------------------------------------------------

CREATE TABLE control_center.attendance (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    employee_id uuid NOT NULL REFERENCES control_center.employees (id),
    work_date date NOT NULL,
    checked_in_at timestamp with time zone NOT NULL,
    checked_out_at timestamp with time zone,
    corrected_by uuid REFERENCES control_center.employees (id),
    corrected_reason text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    UNIQUE (employee_id, work_date),
    CONSTRAINT ck_cc_attendance_out CHECK (checked_out_at IS NULL OR checked_out_at > checked_in_at),
    CONSTRAINT ck_cc_attendance_corrected CHECK ((corrected_by IS NULL) = (corrected_reason IS NULL)),
    CONSTRAINT ck_cc_attendance_self CHECK (corrected_by IS DISTINCT FROM employee_id)
);
CREATE INDEX ix_cc_attendance_corrected_by ON control_center.attendance (corrected_by);

ALTER TABLE control_center.hr_records ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.hr_pay ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.hr_documents ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.hr_holidays ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.leave_types ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.leave_adjustments ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.leave_requests ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.attendance ENABLE ROW LEVEL SECURITY;

-- Helpers ---------------------------------------------------------------------------------------------------------------

CREATE FUNCTION control_center.hr_today() RETURNS date
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$ SELECT (now() AT TIME ZONE 'Asia/Kolkata')::date $$;

-- Monday to Friday, less HR's holidays.
CREATE FUNCTION control_center.hr_working_days(p_from date, p_to date) RETURNS integer
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT count(*)::integer FROM generate_series(p_from::timestamp, p_to::timestamp, INTERVAL '1 day') d
    WHERE extract(isodow FROM d) < 6
      AND NOT EXISTS (SELECT 1 FROM control_center.hr_holidays h WHERE h.holiday_on = d::date);
$$;

-- The person themselves, whoever may read their personal file.
CREATE FUNCTION control_center.hr_file_readable(p_employee uuid) RETURNS boolean
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT p_employee = control_center.my_employee() OR control_center.allowed('CC_HR_RECORD_VIEW')
        OR control_center.allowed('CC_HR_RECORD_MANAGE');
$$;

-- The person, their manager, and whoever keeps it for HR.
CREATE FUNCTION control_center.hr_work_readable(p_employee uuid, p_permission text) RETURNS boolean
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT control_center.my_employee() IS NOT NULL
       AND (p_employee = control_center.my_employee()
            OR EXISTS (SELECT 1 FROM control_center.employees e
                       WHERE e.id = p_employee AND e.manager_id = control_center.my_employee())
            OR control_center.allowed(p_permission));
$$;

CREATE FUNCTION control_center.require_employee() RETURNS uuid
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.my_employee();
BEGIN
    PERFORM require_platform_admin();
    IF me IS NULL THEN
        RAISE EXCEPTION 'platform permission required' USING ERRCODE = 'insufficient_privilege';
    END IF;
    RETURN me;
END;
$$;

-- Records ---------------------------------------------------------------------------------------------------------------

-- p_employee null: the caller. Pay is shown to the person and to whoever manages pay; to other HR it is null and pay_visible false.
CREATE FUNCTION control_center.hr_record_get(p_employee uuid) RETURNS TABLE(employee_id uuid, full_name text,
        date_of_birth date, personal_email text, personal_phone text, address text, emergency_contact_name text,
        emergency_contact_phone text, version bigint, updated_at timestamp with time zone, pay_visible boolean,
        pay_grade text, annual_ctc numeric, pay_version bigint, editable boolean, pay_editable boolean)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
DECLARE
    whom uuid := COALESCE(p_employee, control_center.my_employee());
    sees_pay boolean := whom = control_center.my_employee() OR control_center.allowed('CC_HR_PAY_MANAGE');
BEGIN
    PERFORM control_center.require_employee();
    IF whom IS NULL OR NOT control_center.hr_file_readable(whom) THEN
        RETURN;
    END IF;
    RETURN QUERY
    SELECT e.id, e.full_name, r.date_of_birth, r.personal_email, r.personal_phone, r.address, r.emergency_contact_name,
           r.emergency_contact_phone, COALESCE(r.version, 0), r.updated_at, sees_pay,
           CASE WHEN sees_pay THEN p.pay_grade END, CASE WHEN sees_pay THEN p.annual_ctc END,
           CASE WHEN sees_pay THEN COALESCE(p.version, 0) END,
           control_center.allowed('CC_HR_RECORD_MANAGE'),
           control_center.allowed('CC_HR_PAY_MANAGE') AND e.id <> control_center.my_employee()
    FROM control_center.employees e
    LEFT JOIN control_center.hr_records r ON r.employee_id = e.id
    LEFT JOIN control_center.hr_pay p ON p.employee_id = e.id
    WHERE e.id = whom;
END;
$$;

-- The audit names the fields that changed, never their values.
CREATE FUNCTION control_center.hr_record_save(p_employee uuid, p_version bigint, p_birth date, p_email text, p_phone text,
        p_address text, p_contact_name text, p_contact_phone text, p_reason text, p_ip text, p_correlation text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    old control_center.hr_records%ROWTYPE;
    changed text[];
BEGIN
    PERFORM control_center.require('CC_HR_RECORD_MANAGE');
    IF NOT EXISTS (SELECT 1 FROM control_center.employees WHERE id = p_employee) THEN
        RETURN 'NOT_FOUND';
    END IF;
    SELECT * INTO old FROM control_center.hr_records WHERE employee_id = p_employee FOR UPDATE;
    IF COALESCE(old.version, 0) <> p_version THEN
        RETURN 'STALE';
    END IF;
    IF p_birth IS NOT NULL AND (p_birth > control_center.hr_today() - INTERVAL '14 years' OR p_birth < DATE '1900-01-01') THEN
        RETURN 'BIRTH';
    END IF;
    IF p_address IS NOT NULL AND length(p_address) > 1000 THEN
        RETURN 'ADDRESS';
    END IF;
    changed := ARRAY(SELECT f FROM (VALUES
        ('dateOfBirth', old.date_of_birth::text IS DISTINCT FROM p_birth::text),
        ('personalEmail', old.personal_email IS DISTINCT FROM NULLIF(lower(btrim(p_email)), '')),
        ('personalPhone', old.personal_phone IS DISTINCT FROM NULLIF(btrim(p_phone), '')),
        ('address', old.address IS DISTINCT FROM NULLIF(btrim(p_address), '')),
        ('emergencyContactName', old.emergency_contact_name IS DISTINCT FROM NULLIF(btrim(p_contact_name), '')),
        ('emergencyContactPhone', old.emergency_contact_phone IS DISTINCT FROM NULLIF(btrim(p_contact_phone), ''))) v(f, c)
        WHERE c);
    IF cardinality(changed) = 0 THEN
        RETURN 'OK';
    END IF;
    INSERT INTO control_center.hr_records AS r (employee_id, date_of_birth, personal_email, personal_phone, address,
                                                emergency_contact_name, emergency_contact_phone, updated_by, version)
    VALUES (p_employee, p_birth, NULLIF(lower(btrim(p_email)), ''), NULLIF(btrim(p_phone), ''), NULLIF(btrim(p_address), ''),
            NULLIF(btrim(p_contact_name), ''), NULLIF(btrim(p_contact_phone), ''), control_center.my_employee(), 1)
    ON CONFLICT (employee_id) DO UPDATE SET date_of_birth = EXCLUDED.date_of_birth,
        personal_email = EXCLUDED.personal_email, personal_phone = EXCLUDED.personal_phone, address = EXCLUDED.address,
        emergency_contact_name = EXCLUDED.emergency_contact_name,
        emergency_contact_phone = EXCLUDED.emergency_contact_phone, updated_by = EXCLUDED.updated_by,
        updated_at = now(), version = r.version + 1;
    PERFORM control_center.record_event('HR_RECORD_CHANGED', 'Employee', p_employee::text, '{}'::jsonb,
        jsonb_build_object('fields', to_jsonb(changed)), p_reason, p_ip, p_correlation);
    RETURN 'OK';
END;
$$;

CREATE FUNCTION control_center.hr_pay_save(p_employee uuid, p_version bigint, p_grade text, p_ctc numeric, p_reason text,
        p_ip text, p_correlation text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    old control_center.hr_pay%ROWTYPE;
    changed text[];
BEGIN
    PERFORM control_center.require('CC_HR_PAY_MANAGE');
    IF NOT EXISTS (SELECT 1 FROM control_center.employees WHERE id = p_employee) THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF p_employee = control_center.my_employee() THEN
        RETURN 'OWN_PAY';
    END IF;
    SELECT * INTO old FROM control_center.hr_pay WHERE employee_id = p_employee FOR UPDATE;
    IF COALESCE(old.version, 0) <> p_version THEN
        RETURN 'STALE';
    END IF;
    IF p_ctc IS NOT NULL AND p_ctc < 0 THEN
        RETURN 'PAY';
    END IF;
    changed := ARRAY(SELECT f FROM (VALUES
        ('payGrade', old.pay_grade IS DISTINCT FROM NULLIF(btrim(p_grade), '')),
        ('annualCtc', old.annual_ctc IS DISTINCT FROM p_ctc)) v(f, c) WHERE c);
    IF cardinality(changed) = 0 THEN
        RETURN 'OK';
    END IF;
    INSERT INTO control_center.hr_pay AS p (employee_id, pay_grade, annual_ctc, updated_by, version)
    VALUES (p_employee, NULLIF(btrim(p_grade), ''), p_ctc, control_center.my_employee(), 1)
    ON CONFLICT (employee_id) DO UPDATE SET pay_grade = EXCLUDED.pay_grade, annual_ctc = EXCLUDED.annual_ctc,
        updated_by = EXCLUDED.updated_by, updated_at = now(), version = p.version + 1;
    PERFORM control_center.record_event('PAY_CHANGED', 'Employee', p_employee::text, '{}'::jsonb,
        jsonb_build_object('fields', to_jsonb(changed)), p_reason, p_ip, p_correlation);
    RETURN 'OK';
END;
$$;

CREATE FUNCTION control_center.hr_documents_of(p_employee uuid) RETURNS TABLE(id uuid, kind text, file_name text,
        content_type text, size_bytes bigint, uploaded_by text, uploaded_at timestamp with time zone)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM control_center.require_employee();
    IF NOT control_center.hr_file_readable(p_employee) THEN
        RETURN;
    END IF;
    RETURN QUERY
    SELECT d.id, d.kind, d.file_name, d.content_type, d.size_bytes, control_center.employee_name(d.uploaded_by), d.uploaded_at
    FROM control_center.hr_documents d
    WHERE d.employee_id = p_employee AND d.removed_at IS NULL
    ORDER BY d.uploaded_at DESC, d.id;
END;
$$;

-- Called before the bytes are kept, and again to record them.
CREATE FUNCTION control_center.hr_document_add(p_employee uuid, p_id uuid, p_kind text, p_name text, p_type text,
        p_size bigint, p_sha text, p_key text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    PERFORM control_center.require('CC_HR_RECORD_MANAGE');
    IF NOT EXISTS (SELECT 1 FROM control_center.employees WHERE id = p_employee) THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF p_kind NOT IN ('OFFER_LETTER', 'CONTRACT', 'ID_PROOF', 'ADDRESS_PROOF', 'EDUCATION', 'OTHER') THEN
        RETURN 'KIND';
    END IF;
    IF p_id IS NULL THEN
        RETURN 'OK';
    END IF;
    INSERT INTO control_center.hr_documents (id, employee_id, kind, file_name, content_type, size_bytes, sha256,
                                             storage_key, uploaded_by)
    VALUES (p_id, p_employee, p_kind, p_name, p_type, p_size, p_sha, p_key, control_center.my_employee());
    PERFORM control_center.record_event('HR_DOCUMENT_ADDED', 'Employee', p_employee::text, '{}'::jsonb,
        jsonb_build_object('document', p_id, 'kind', p_kind), 'Document added', NULL, NULL);
    RETURN 'OK';
END;
$$;

CREATE FUNCTION control_center.hr_document_get(p_id uuid) RETURNS TABLE(file_name text, content_type text, size_bytes bigint,
        storage_key text)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM control_center.require_employee();
    RETURN QUERY
    SELECT d.file_name, d.content_type, d.size_bytes, d.storage_key FROM control_center.hr_documents d
    WHERE d.id = p_id AND d.removed_at IS NULL AND control_center.hr_file_readable(d.employee_id);
END;
$$;

CREATE FUNCTION control_center.hr_document_remove(p_id uuid, p_reason text, p_ip text, p_correlation text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    document control_center.hr_documents%ROWTYPE;
BEGIN
    PERFORM control_center.require('CC_HR_RECORD_MANAGE');
    SELECT * INTO document FROM control_center.hr_documents WHERE id = p_id AND removed_at IS NULL FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    UPDATE control_center.hr_documents SET removed_at = now(), removed_by = control_center.my_employee() WHERE id = p_id;
    PERFORM control_center.record_event('HR_DOCUMENT_REMOVED', 'Employee', document.employee_id::text,
        jsonb_build_object('document', p_id, 'kind', document.kind), '{}'::jsonb, p_reason, p_ip, p_correlation);
    RETURN 'OK';
END;
$$;

-- Holidays and leave types ------------------------------------------------------------------------------------------------

CREATE FUNCTION control_center.hr_holiday_list(p_year integer) RETURNS TABLE(holiday_on date, name text)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM control_center.require_employee();
    RETURN QUERY SELECT h.holiday_on, h.name FROM control_center.hr_holidays h
    WHERE p_year IS NULL OR extract(year FROM h.holiday_on) = p_year ORDER BY h.holiday_on;
END;
$$;

CREATE FUNCTION control_center.hr_holiday_add(p_day date, p_name text, p_reason text, p_ip text, p_correlation text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    PERFORM control_center.require('CC_LEAVE_MANAGE');
    IF p_name IS NULL OR length(btrim(p_name)) NOT BETWEEN 1 AND 200 THEN
        RETURN 'NAME';
    END IF;
    IF EXISTS (SELECT 1 FROM control_center.hr_holidays WHERE holiday_on = p_day) THEN
        RETURN 'DUPLICATE';
    END IF;
    INSERT INTO control_center.hr_holidays (holiday_on, name) VALUES (p_day, btrim(p_name));
    PERFORM control_center.record_event('HR_HOLIDAY_ADDED', 'HrHoliday', p_day::text, '{}'::jsonb,
        jsonb_build_object('name', btrim(p_name)), p_reason, p_ip, p_correlation);
    RETURN 'OK';
END;
$$;

CREATE FUNCTION control_center.hr_holiday_remove(p_day date, p_reason text, p_ip text, p_correlation text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    old_name text;
BEGIN
    PERFORM control_center.require('CC_LEAVE_MANAGE');
    DELETE FROM control_center.hr_holidays WHERE holiday_on = p_day RETURNING name INTO old_name;
    IF old_name IS NULL THEN
        RETURN 'NOT_FOUND';
    END IF;
    PERFORM control_center.record_event('HR_HOLIDAY_REMOVED', 'HrHoliday', p_day::text,
        jsonb_build_object('name', old_name), '{}'::jsonb, p_reason, p_ip, p_correlation);
    RETURN 'OK';
END;
$$;

CREATE FUNCTION control_center.leave_type_list() RETURNS TABLE(code text, name text, annual_days numeric, paid boolean,
        active boolean, "position" integer, version bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM control_center.require_employee();
    RETURN QUERY SELECT t.code, t.name, t.annual_days, t.paid, t.active, t.position, t.version
    FROM control_center.leave_types t ORDER BY t.active DESC, t.position, t.code;
END;
$$;

-- p_version null: a new type.
CREATE FUNCTION control_center.leave_type_save(p_code text, p_version bigint, p_name text, p_days numeric, p_paid boolean,
        p_active boolean, p_reason text, p_ip text, p_correlation text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    old control_center.leave_types%ROWTYPE;
BEGIN
    PERFORM control_center.require('CC_LEAVE_MANAGE');
    IF p_name IS NULL OR length(btrim(p_name)) NOT BETWEEN 1 AND 100 THEN
        RETURN 'NAME';
    END IF;
    IF p_days IS NOT NULL AND (p_days < 0 OR p_days > 365) THEN
        RETURN 'DAYS';
    END IF;
    SELECT * INTO old FROM control_center.leave_types WHERE code = p_code FOR UPDATE;
    IF p_version IS NULL THEN
        IF FOUND THEN
            RETURN 'DUPLICATE';
        END IF;
        IF p_code IS NULL OR p_code !~ '^[A-Z][A-Z_]{1,29}$' THEN
            RETURN 'CODE';
        END IF;
        INSERT INTO control_center.leave_types (code, name, annual_days, paid, active, position)
        VALUES (p_code, btrim(p_name), p_days, p_paid, p_active,
                COALESCE((SELECT max(position) FROM control_center.leave_types), 0) + 1);
    ELSE
        IF NOT FOUND THEN
            RETURN 'NOT_FOUND';
        END IF;
        IF old.version <> p_version THEN
            RETURN 'STALE';
        END IF;
        UPDATE control_center.leave_types SET name = btrim(p_name), annual_days = p_days, paid = p_paid, active = p_active,
            updated_at = now(), version = version + 1
        WHERE code = p_code;
    END IF;
    PERFORM control_center.record_event('LEAVE_TYPE_SAVED', 'LeaveType', p_code,
        CASE WHEN old.code IS NULL THEN '{}'::jsonb ELSE jsonb_build_object('name', old.name, 'annualDays', old.annual_days,
             'paid', old.paid, 'active', old.active) END,
        jsonb_build_object('name', btrim(p_name), 'annualDays', p_days, 'paid', p_paid, 'active', p_active),
        p_reason, p_ip, p_correlation);
    RETURN 'OK';
END;
$$;

-- Balances ----------------------------------------------------------------------------------------------------------------

CREATE FUNCTION control_center.leave_balance_rows(p_employee uuid, p_year integer) RETURNS TABLE(leave_type text, name text,
        paid boolean, entitled numeric, adjusted numeric, taken numeric, pending numeric, remaining numeric)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT t.code, t.name, t.paid, t.annual_days, a.days, k.days, w.days,
           CASE WHEN t.annual_days IS NOT NULL THEN t.annual_days + a.days - k.days - w.days END
    FROM control_center.leave_types t,
         LATERAL (SELECT COALESCE(sum(x.days), 0) days FROM control_center.leave_adjustments x
                  WHERE x.employee_id = p_employee AND x.leave_type = t.code AND x.year = p_year) a,
         LATERAL (SELECT COALESCE(sum(r.days), 0) days FROM control_center.leave_requests r
                  WHERE r.employee_id = p_employee AND r.leave_type = t.code AND r.status = 'APPROVED'
                    AND extract(year FROM r.starts_on) = p_year) k,
         LATERAL (SELECT COALESCE(sum(r.days), 0) days FROM control_center.leave_requests r
                  WHERE r.employee_id = p_employee AND r.leave_type = t.code AND r.status = 'PENDING'
                    AND extract(year FROM r.starts_on) = p_year) w
    WHERE t.active OR a.days <> 0 OR k.days <> 0 OR w.days <> 0
    ORDER BY t.position, t.code;
$$;

-- p_employee null: the caller.
CREATE FUNCTION control_center.leave_balances(p_employee uuid, p_year integer) RETURNS TABLE(leave_type text, name text,
        paid boolean, entitled numeric, adjusted numeric, taken numeric, pending numeric, remaining numeric)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    whom uuid := COALESCE(p_employee, control_center.require_employee());
BEGIN
    PERFORM control_center.require_employee();
    IF NOT control_center.hr_work_readable(whom, 'CC_LEAVE_MANAGE') THEN
        RETURN;
    END IF;
    RETURN QUERY SELECT * FROM control_center.leave_balance_rows(whom, COALESCE(p_year, extract(year FROM control_center.hr_today())::integer));
END;
$$;

CREATE FUNCTION control_center.leave_adjust(p_employee uuid, p_type text, p_year integer, p_days numeric, p_reason text,
        p_ip text, p_correlation text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    PERFORM control_center.require('CC_LEAVE_MANAGE');
    IF NOT EXISTS (SELECT 1 FROM control_center.employees WHERE id = p_employee) THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF p_employee = control_center.my_employee() THEN
        RETURN 'OWN_LEAVE';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM control_center.leave_types WHERE code = p_type AND annual_days IS NOT NULL) THEN
        RETURN 'LEAVE_TYPE';
    END IF;
    IF p_days IS NULL OR p_days = 0 OR p_days NOT BETWEEN -365 AND 365 OR p_days * 2 <> trunc(p_days * 2) THEN
        RETURN 'DAYS';
    END IF;
    IF p_year IS NULL OR p_year NOT BETWEEN 2000 AND 2100 THEN
        RETURN 'YEAR';
    END IF;
    IF p_reason IS NULL OR length(btrim(p_reason)) = 0 THEN
        RETURN 'REASON';
    END IF;
    INSERT INTO control_center.leave_adjustments (employee_id, leave_type, year, days, reason, adjusted_by)
    VALUES (p_employee, p_type, p_year, p_days, btrim(p_reason), control_center.my_employee());
    PERFORM control_center.record_event('LEAVE_ADJUSTED', 'Employee', p_employee::text, '{}'::jsonb,
        jsonb_build_object('leaveType', p_type, 'year', p_year, 'days', p_days), p_reason, p_ip, p_correlation);
    RETURN 'OK';
END;
$$;

-- Requests ----------------------------------------------------------------------------------------------------------------

CREATE FUNCTION control_center.leave_rows() RETURNS TABLE(id uuid, number text, employee_id uuid, employee_name text,
        leave_type text, leave_type_name text, starts_on date, ends_on date, half_day boolean, days numeric, reason text,
        status text, approver_id uuid, approver_name text, decided_by_name text, decided_at timestamp with time zone,
        decision_note text, created_at timestamp with time zone, version bigint)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT r.id, r.number, r.employee_id, control_center.employee_name(r.employee_id), r.leave_type, t.name, r.starts_on,
           r.ends_on, r.half_day, r.days, r.reason, r.status, r.approver_id, control_center.employee_name(r.approver_id),
           control_center.employee_name(r.decided_by), r.decided_at, r.decision_note, r.created_at, r.version
    FROM control_center.leave_requests r JOIN control_center.leave_types t ON t.code = r.leave_type;
$$;

-- Whether the caller decides this request: its approver, or HR when nobody is named. Never the person asking.
CREATE FUNCTION control_center.leave_decides(p_request uuid) RETURNS boolean
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT EXISTS (SELECT 1 FROM control_center.leave_requests r
                   WHERE r.id = p_request AND r.employee_id <> control_center.my_employee()
                     AND (r.approver_id = control_center.my_employee()
                          OR (r.approver_id IS NULL AND control_center.allowed('CC_LEAVE_MANAGE'))));
$$;

-- MINE: my own. DECIDE: waiting for me. TEAM: those who report to me. ALL: everyone's, for HR.
CREATE FUNCTION control_center.leave_page(p_view text, p_status text, p_employee uuid, p_limit integer, p_offset integer)
    RETURNS TABLE(id uuid, number text, employee_id uuid, employee_name text, leave_type text, leave_type_name text,
        starts_on date, ends_on date, half_day boolean, days numeric, reason text, status text, approver_id uuid,
        approver_name text, decided_by_name text, decided_at timestamp with time zone, decision_note text,
        created_at timestamp with time zone, version bigint, decidable boolean, total bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
DECLARE
    me uuid := control_center.require_employee();
BEGIN
    IF p_view = 'ALL' AND NOT control_center.allowed('CC_LEAVE_MANAGE') THEN
        PERFORM control_center.require('CC_LEAVE_MANAGE');
    END IF;
    RETURN QUERY
    SELECT r.*, r.status = 'PENDING' AND control_center.leave_decides(r.id), count(*) OVER ()
    FROM control_center.leave_rows() r
    WHERE CASE COALESCE(p_view, 'MINE')
              WHEN 'MINE' THEN r.employee_id = me
              WHEN 'DECIDE' THEN r.status = 'PENDING' AND control_center.leave_decides(r.id)
              WHEN 'TEAM' THEN EXISTS (SELECT 1 FROM control_center.employees e WHERE e.id = r.employee_id AND e.manager_id = me)
              ELSE true END
      AND (p_status IS NULL OR r.status = p_status)
      AND (p_employee IS NULL OR r.employee_id = p_employee)
      AND control_center.hr_work_readable(r.employee_id, 'CC_LEAVE_MANAGE')
    ORDER BY r.status <> 'PENDING', r.starts_on DESC, r.id
    LIMIT p_limit OFFSET p_offset;
END;
$$;

CREATE FUNCTION control_center.leave_create(p_type text, p_starts date, p_ends date, p_half boolean, p_reason text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    employee control_center.employees%ROWTYPE;
    kind control_center.leave_types%ROWTYPE;
    days numeric;
    left_over numeric;
    approver uuid;
    request uuid;
    request_number text;
BEGIN
    SELECT * INTO employee FROM control_center.employees WHERE id = me;
    SELECT * INTO kind FROM control_center.leave_types WHERE code = p_type AND active;
    IF NOT FOUND THEN
        RETURN 'LEAVE_TYPE';
    END IF;
    IF p_starts IS NULL OR p_ends IS NULL OR p_ends < p_starts OR extract(year FROM p_starts) <> extract(year FROM p_ends) THEN
        RETURN 'DATES';
    END IF;
    IF p_starts < control_center.hr_today() - 30 THEN
        RETURN 'TOO_LATE';
    END IF;
    IF COALESCE(p_half, false) AND p_starts <> p_ends THEN
        RETURN 'HALF_DAY';
    END IF;
    days := control_center.hr_working_days(p_starts, p_ends);
    IF days = 0 THEN
        RETURN 'NO_WORKING_DAYS';
    END IF;
    IF COALESCE(p_half, false) THEN
        days := 0.5;
    END IF;
    IF EXISTS (SELECT 1 FROM control_center.leave_requests r
               WHERE r.employee_id = me AND r.status IN ('PENDING', 'APPROVED')
                 AND daterange(r.starts_on, r.ends_on, '[]') && daterange(p_starts, p_ends, '[]')) THEN
        RETURN 'OVERLAP';
    END IF;
    IF kind.annual_days IS NOT NULL THEN
        SELECT b.remaining INTO left_over FROM control_center.leave_balance_rows(me, extract(year FROM p_starts)::integer) b
        WHERE b.leave_type = p_type;
        IF COALESCE(left_over, 0) < days THEN
            RETURN 'BALANCE';
        END IF;
    END IF;
    -- The reporting manager, while they can still decide. Otherwise HR.
    SELECT m.id INTO approver FROM control_center.employees m
    JOIN platform_admins a ON a.user_id = m.user_id AND a.deactivated_at IS NULL
    WHERE m.id = employee.manager_id AND m.status <> 'EXITED';
    INSERT INTO control_center.leave_requests (employee_id, leave_type, starts_on, ends_on, half_day, days, reason, approver_id)
    VALUES (me, p_type, p_starts, p_ends, COALESCE(p_half, false), days, NULLIF(btrim(p_reason), ''), approver)
    RETURNING id, number INTO request, request_number;
    PERFORM control_center.notify(
        CASE WHEN approver IS NOT NULL THEN ARRAY[approver]
             ELSE ARRAY(SELECT h FROM unnest(control_center.holders_of('CC_LEAVE_MANAGE')) h WHERE h <> me) END,
        me, 'LEAVE_REQUESTED', employee.full_name || ' asks for ' || kind.name || ' (' || request_number || ')',
        days || ' day' || CASE WHEN days = 1 THEN '' ELSE 's' END || ', ' || to_char(p_starts, 'DD Mon')
            || CASE WHEN p_ends <> p_starts THEN ' to ' || to_char(p_ends, 'DD Mon') ELSE '' END,
        '/platform/leave');
    RETURN request::text;
END;
$$;

CREATE FUNCTION control_center.leave_decide(p_id uuid, p_version bigint, p_decision text, p_note text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    request control_center.leave_requests%ROWTYPE;
BEGIN
    SELECT * INTO request FROM control_center.leave_requests WHERE id = p_id FOR UPDATE;
    IF NOT FOUND OR NOT control_center.hr_work_readable(request.employee_id, 'CC_LEAVE_MANAGE') THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF request.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    IF request.status <> 'PENDING' THEN
        RETURN 'DECIDED';
    END IF;
    IF NOT control_center.leave_decides(p_id) THEN
        RETURN 'NOT_YOURS';
    END IF;
    IF p_decision NOT IN ('APPROVED', 'REJECTED') THEN
        RETURN 'DECISION';
    END IF;
    IF p_decision = 'REJECTED' AND (p_note IS NULL OR length(btrim(p_note)) = 0) THEN
        RETURN 'NOTE';
    END IF;
    UPDATE control_center.leave_requests SET status = p_decision, decided_by = me, decided_at = now(),
        decision_note = NULLIF(btrim(p_note), ''), updated_at = now(), version = version + 1
    WHERE id = p_id;
    PERFORM control_center.notify(ARRAY[request.employee_id], me, 'LEAVE_DECIDED',
        request.number || CASE p_decision WHEN 'APPROVED' THEN ': approved' ELSE ': refused' END,
        COALESCE(NULLIF(btrim(p_note), ''), request.days || ' day(s) from ' || to_char(request.starts_on, 'DD Mon')),
        '/platform/leave');
    RETURN 'OK';
END;
$$;

-- The person cancels while it waits, or before an approved leave starts. HR cancels any, saying why.
CREATE FUNCTION control_center.leave_cancel(p_id uuid, p_version bigint, p_note text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    request control_center.leave_requests%ROWTYPE;
    own boolean;
BEGIN
    SELECT * INTO request FROM control_center.leave_requests WHERE id = p_id FOR UPDATE;
    IF NOT FOUND OR NOT control_center.hr_work_readable(request.employee_id, 'CC_LEAVE_MANAGE') THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF request.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    IF request.status NOT IN ('PENDING', 'APPROVED') THEN
        RETURN 'DECIDED';
    END IF;
    own := request.employee_id = me;
    IF own AND (request.status = 'PENDING' OR request.starts_on > control_center.hr_today()) THEN
        NULL;
    ELSIF control_center.allowed('CC_LEAVE_MANAGE') AND NOT own THEN
        IF p_note IS NULL OR length(btrim(p_note)) = 0 THEN
            RETURN 'NOTE';
        END IF;
    ELSIF own THEN
        RETURN 'STARTED';
    ELSE
        RETURN 'NOT_YOURS';
    END IF;
    UPDATE control_center.leave_requests SET status = 'CANCELLED', decided_by = me, decided_at = now(),
        decision_note = NULLIF(btrim(p_note), ''), updated_at = now(), version = version + 1
    WHERE id = p_id;
    IF NOT own THEN
        PERFORM control_center.notify(ARRAY[request.employee_id], me, 'LEAVE_DECIDED', request.number || ': cancelled',
            btrim(p_note), '/platform/leave');
    END IF;
    RETURN 'OK';
END;
$$;

-- Attendance --------------------------------------------------------------------------------------------------------------

CREATE FUNCTION control_center.attendance_check(p_action text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    today date := control_center.hr_today();
    entry control_center.attendance%ROWTYPE;
BEGIN
    SELECT * INTO entry FROM control_center.attendance WHERE employee_id = me AND work_date = today FOR UPDATE;
    IF p_action = 'IN' THEN
        IF FOUND THEN
            RETURN 'CHECKED_IN';
        END IF;
        INSERT INTO control_center.attendance (employee_id, work_date, checked_in_at) VALUES (me, today, now());
    ELSIF p_action = 'OUT' THEN
        IF NOT FOUND THEN
            RETURN 'NOT_IN';
        END IF;
        IF entry.checked_out_at IS NOT NULL THEN
            RETURN 'CHECKED_OUT';
        END IF;
        UPDATE control_center.attendance SET checked_out_at = greatest(now(), entry.checked_in_at + INTERVAL '1 second'),
            updated_at = now(), version = version + 1
        WHERE id = entry.id;
    ELSE
        RETURN 'ACTION';
    END IF;
    RETURN 'OK';
END;
$$;

-- Each day of a month: PRESENT, LEAVE, HOLIDAY, WEEKEND, ABSENT, TODAY (nothing yet), FUTURE or BEFORE_JOINING.
CREATE FUNCTION control_center.attendance_month(p_employee uuid, p_month date) RETURNS TABLE(day date, kind text,
        checked_in_at timestamp with time zone, checked_out_at timestamp with time zone, worked_minutes integer,
        corrected boolean, corrected_reason text, leave_number text, holiday text, version bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
DECLARE
    whom uuid := COALESCE(p_employee, control_center.require_employee());
    month_start date := date_trunc('month', COALESCE(p_month, control_center.hr_today()))::date;
    today date := control_center.hr_today();
    joined date;
BEGIN
    PERFORM control_center.require_employee();
    IF NOT control_center.hr_work_readable(whom, 'CC_ATTENDANCE_MANAGE') THEN
        RETURN;
    END IF;
    SELECT COALESCE(e.joined_on, e.created_at::date) INTO joined FROM control_center.employees e WHERE e.id = whom;
    RETURN QUERY
    SELECT d::date,
           CASE WHEN a.id IS NOT NULL THEN 'PRESENT'
                WHEN h.holiday_on IS NOT NULL THEN 'HOLIDAY'
                WHEN extract(isodow FROM d) >= 6 THEN 'WEEKEND'
                WHEN l.number IS NOT NULL THEN 'LEAVE'
                WHEN d::date < joined THEN 'BEFORE_JOINING'
                WHEN d::date > today THEN 'FUTURE'
                WHEN d::date = today THEN 'TODAY'
                ELSE 'ABSENT' END,
           a.checked_in_at, a.checked_out_at,
           (extract(epoch FROM a.checked_out_at - a.checked_in_at) / 60)::integer,
           a.corrected_by IS NOT NULL, a.corrected_reason, l.number, h.name, a.version
    FROM generate_series(month_start::timestamp, (month_start + INTERVAL '1 month' - INTERVAL '1 day'), INTERVAL '1 day') d
    LEFT JOIN control_center.attendance a ON a.employee_id = whom AND a.work_date = d::date
    LEFT JOIN control_center.hr_holidays h ON h.holiday_on = d::date
    LEFT JOIN LATERAL (SELECT r.number FROM control_center.leave_requests r
                       WHERE r.employee_id = whom AND r.status = 'APPROVED' AND d::date BETWEEN r.starts_on AND r.ends_on
                       LIMIT 1) l ON true
    ORDER BY d;
END;
$$;

-- HR sets a day's times. Never their own.
CREATE FUNCTION control_center.attendance_correct(p_employee uuid, p_day date, p_in timestamp with time zone,
        p_out timestamp with time zone, p_reason text, p_ip text, p_correlation text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    old control_center.attendance%ROWTYPE;
BEGIN
    PERFORM control_center.require('CC_ATTENDANCE_MANAGE');
    IF NOT EXISTS (SELECT 1 FROM control_center.employees WHERE id = p_employee) THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF p_employee = me THEN
        RETURN 'OWN_ATTENDANCE';
    END IF;
    IF p_day IS NULL OR p_day > control_center.hr_today() THEN
        RETURN 'FUTURE';
    END IF;
    IF p_in IS NULL OR (p_in AT TIME ZONE 'Asia/Kolkata')::date <> p_day OR (p_out IS NOT NULL AND p_out <= p_in)
       OR p_in > now() OR p_out > now() THEN
        RETURN 'TIMES';
    END IF;
    IF p_reason IS NULL OR length(btrim(p_reason)) = 0 THEN
        RETURN 'REASON';
    END IF;
    SELECT * INTO old FROM control_center.attendance WHERE employee_id = p_employee AND work_date = p_day FOR UPDATE;
    INSERT INTO control_center.attendance AS a (employee_id, work_date, checked_in_at, checked_out_at, corrected_by,
                                                corrected_reason)
    VALUES (p_employee, p_day, p_in, p_out, me, btrim(p_reason))
    ON CONFLICT (employee_id, work_date) DO UPDATE SET checked_in_at = EXCLUDED.checked_in_at,
        checked_out_at = EXCLUDED.checked_out_at, corrected_by = EXCLUDED.corrected_by,
        corrected_reason = EXCLUDED.corrected_reason, updated_at = now(), version = a.version + 1;
    PERFORM control_center.record_event('ATTENDANCE_CORRECTED', 'Employee', p_employee::text,
        CASE WHEN old.id IS NULL THEN jsonb_build_object('day', p_day)
             ELSE jsonb_build_object('day', p_day, 'in', old.checked_in_at, 'out', old.checked_out_at) END,
        jsonb_build_object('day', p_day, 'in', p_in, 'out', p_out), p_reason, p_ip, p_correlation);
    RETURN 'OK';
END;
$$;

-- HR roles ----------------------------------------------------------------------------------------------------------------

CREATE FUNCTION control_center.hr_roles_of(p_employee uuid) RETURNS TABLE(code text, name text, held boolean,
        changeable boolean)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
DECLARE
    target control_center.employees%ROWTYPE;
BEGIN
    PERFORM control_center.require('CC_HR_ROLE_ASSIGN');
    SELECT * INTO target FROM control_center.employees WHERE id = p_employee;
    IF NOT FOUND THEN
        RETURN;
    END IF;
    RETURN QUERY
    SELECT r.code, r.name,
           EXISTS (SELECT 1 FROM control_center.employee_roles er
                   WHERE er.employee_id = target.id AND er.role_id = r.id AND er.ended_at IS NULL),
           target.user_id IS DISTINCT FROM current_app_user_id() AND control_center.may_grant(current_app_user_id(), r.id)
    FROM control_center.roles r
    WHERE r.hr_assignable AND r.active
    ORDER BY r.name;
END;
$$;

CREATE FUNCTION control_center.hr_role_set(p_employee uuid, p_role text, p_hold boolean, p_reason text, p_ip text,
        p_correlation text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    actor uuid := current_app_user_id();
    target control_center.employees%ROWTYPE;
    role control_center.roles%ROWTYPE;
    held uuid;
BEGIN
    PERFORM control_center.require('CC_HR_ROLE_ASSIGN');
    SELECT * INTO target FROM control_center.employees WHERE id = p_employee FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF target.user_id = actor THEN
        RETURN 'OWN_ROLES';
    END IF;
    IF target.status = 'EXITED' OR NOT EXISTS (SELECT 1 FROM platform_admins a
                                               WHERE a.user_id = target.user_id AND a.deactivated_at IS NULL) THEN
        RETURN 'NO_ACCESS';
    END IF;
    SELECT * INTO role FROM control_center.roles WHERE code = p_role AND hr_assignable AND active;
    IF NOT FOUND THEN
        RETURN 'NOT_HR_ROLE';
    END IF;
    IF NOT control_center.may_grant(actor, role.id) THEN
        RETURN 'BEYOND_YOURS';
    END IF;
    SELECT id INTO held FROM control_center.employee_roles
    WHERE employee_id = target.id AND role_id = role.id AND ended_at IS NULL FOR UPDATE;
    IF p_hold AND held IS NULL THEN
        INSERT INTO control_center.employee_roles (employee_id, role_id, granted_by) VALUES (target.id, role.id, actor);
    ELSIF NOT p_hold AND held IS NOT NULL THEN
        IF NOT EXISTS (SELECT 1 FROM control_center.employee_roles
                       WHERE employee_id = target.id AND ended_at IS NULL AND id <> held) THEN
            RETURN 'LAST_ROLE';
        END IF;
        UPDATE control_center.employee_roles SET ended_at = now(), ended_by = actor WHERE id = held;
    ELSE
        RETURN 'OK';
    END IF;
    PERFORM control_center.record_event(CASE WHEN p_hold THEN 'HR_ROLE_GRANTED' ELSE 'HR_ROLE_REMOVED' END, 'Employee',
        target.id::text, '{}'::jsonb, jsonb_build_object('role', role.code), p_reason, p_ip, p_correlation);
    RETURN 'OK';
END;
$$;

REVOKE ALL ON ALL FUNCTIONS IN SCHEMA control_center FROM PUBLIC;
GRANT EXECUTE ON FUNCTION
    control_center.hr_record_get(uuid),
    control_center.hr_record_save(uuid, bigint, date, text, text, text, text, text, text, text, text),
    control_center.hr_pay_save(uuid, bigint, text, numeric, text, text, text),
    control_center.hr_documents_of(uuid),
    control_center.hr_document_add(uuid, uuid, text, text, text, bigint, text, text),
    control_center.hr_document_get(uuid), control_center.hr_document_remove(uuid, text, text, text),
    control_center.hr_holiday_list(integer), control_center.hr_holiday_add(date, text, text, text, text),
    control_center.hr_holiday_remove(date, text, text, text),
    control_center.leave_type_list(),
    control_center.leave_type_save(text, bigint, text, numeric, boolean, boolean, text, text, text),
    control_center.leave_balances(uuid, integer),
    control_center.leave_adjust(uuid, text, integer, numeric, text, text, text),
    control_center.leave_page(text, text, uuid, integer, integer),
    control_center.leave_create(text, date, date, boolean, text),
    control_center.leave_decide(uuid, bigint, text, text), control_center.leave_cancel(uuid, bigint, text),
    control_center.attendance_check(text), control_center.attendance_month(uuid, date),
    control_center.attendance_correct(uuid, date, timestamp with time zone, timestamp with time zone, text, text, text),
    control_center.hr_roles_of(uuid), control_center.hr_role_set(uuid, text, boolean, text, text, text)
TO ${approle};
