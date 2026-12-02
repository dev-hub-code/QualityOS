-- The company's own departments, teams and people, and roles that reach only part of them. See
-- docs/CONTROL_CENTER_PLAN.md, slice 1b. As in V19, the application reaches these tables only through functions that
-- check who is asking.

CREATE TABLE control_center.departments (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    code text NOT NULL UNIQUE,
    name text NOT NULL,
    description text,
    head_id uuid REFERENCES control_center.employees (id),
    active boolean DEFAULT true NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT ck_departments_code CHECK (code ~ '^[A-Z][A-Z0-9_]{1,49}$')
);
CREATE UNIQUE INDEX uq_departments_name ON control_center.departments (lower(name));
CREATE INDEX ix_departments_head ON control_center.departments (head_id);

CREATE TABLE control_center.teams (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    department_id uuid NOT NULL REFERENCES control_center.departments (id),
    name text NOT NULL,
    description text,
    lead_id uuid REFERENCES control_center.employees (id),
    active boolean DEFAULT true NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    -- What an employee's department and team are checked against together.
    CONSTRAINT uq_teams_department UNIQUE (id, department_id)
);
CREATE UNIQUE INDEX uq_teams_name ON control_center.teams (department_id, lower(name));
CREATE INDEX ix_teams_lead ON control_center.teams (lead_id);

INSERT INTO control_center.departments (code, name) VALUES
    ('SUPPORT', 'Support Management'), ('SALES', 'Sales Management'), ('HR', 'Human Resources'),
    ('SECURITY', 'Security Management'), ('ANALYTICS', 'Business Analytics and Administration');

-- An employee need not have an account. One who is invited keeps this row.
CREATE SEQUENCE control_center.employee_numbers;
ALTER TABLE control_center.employees
    ALTER COLUMN user_id DROP NOT NULL,
    ADD COLUMN employee_number text,
    ADD COLUMN full_name text,
    ADD COLUMN work_email text,
    ADD COLUMN designation text,
    ADD COLUMN department_id uuid REFERENCES control_center.departments (id),
    ADD COLUMN team_id uuid,
    ADD COLUMN manager_id uuid REFERENCES control_center.employees (id),
    ADD COLUMN status text DEFAULT 'ACTIVE' NOT NULL,
    ADD COLUMN joined_on date,
    ADD COLUMN exited_on date,
    ADD COLUMN version bigint DEFAULT 0 NOT NULL,
    ADD COLUMN updated_at timestamp with time zone DEFAULT now() NOT NULL;
UPDATE control_center.employees e
SET full_name = u.full_name, work_email = u.email, joined_on = (e.created_at AT TIME ZONE 'Asia/Kolkata')::date
FROM users u WHERE u.id = e.user_id;
UPDATE control_center.employees e SET employee_number = 'E' || lpad(n.number::text, 4, '0')
FROM (SELECT id, row_number() OVER (ORDER BY created_at, id) AS number FROM control_center.employees) n WHERE n.id = e.id;
SELECT setval('control_center.employee_numbers', (SELECT count(*) FROM control_center.employees) + 1, false);
ALTER TABLE control_center.employees
    ALTER COLUMN employee_number SET DEFAULT 'E' || lpad(nextval('control_center.employee_numbers')::text, 4, '0'),
    ALTER COLUMN employee_number SET NOT NULL,
    ALTER COLUMN full_name SET NOT NULL,
    ALTER COLUMN work_email SET NOT NULL,
    ALTER COLUMN joined_on SET NOT NULL,
    ADD CONSTRAINT uq_employees_number UNIQUE (employee_number),
    ADD CONSTRAINT uq_employees_email UNIQUE (work_email),
    ADD CONSTRAINT ck_employees_email CHECK (work_email = lower(work_email)),
    ADD CONSTRAINT ck_employees_status CHECK (status IN ('PROBATION', 'ACTIVE', 'ON_LEAVE', 'NOTICE_PERIOD', 'EXITED')),
    ADD CONSTRAINT ck_employees_exit CHECK ((status = 'EXITED') = (exited_on IS NOT NULL)),
    ADD CONSTRAINT ck_employees_manager CHECK (manager_id <> id),
    ADD CONSTRAINT ck_employees_team CHECK (team_id IS NULL OR department_id IS NOT NULL),
    ADD CONSTRAINT fk_employees_team FOREIGN KEY (team_id, department_id)
        REFERENCES control_center.teams (id, department_id);
CREATE INDEX ix_employees_department ON control_center.employees (department_id);
CREATE INDEX ix_employees_team ON control_center.employees (team_id, department_id);
CREATE INDEX ix_employees_manager ON control_center.employees (manager_id);

-- The whole of someone's position after each change, so that where they were on a day needs no reconstruction.
CREATE TABLE control_center.employee_history (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    employee_id uuid NOT NULL REFERENCES control_center.employees (id),
    sequence bigint NOT NULL,
    kind text NOT NULL,
    effective_on date NOT NULL,
    full_name text NOT NULL,
    work_email text NOT NULL,
    designation text,
    department_id uuid REFERENCES control_center.departments (id),
    team_id uuid REFERENCES control_center.teams (id),
    manager_id uuid REFERENCES control_center.employees (id),
    status text NOT NULL,
    reason text NOT NULL,
    changed_by uuid,
    changed_at timestamp with time zone DEFAULT clock_timestamp() NOT NULL,
    CONSTRAINT uq_employee_history UNIQUE (employee_id, sequence)
);
CREATE INDEX ix_employee_history_department ON control_center.employee_history (department_id);
CREATE INDEX ix_employee_history_team ON control_center.employee_history (team_id);
CREATE INDEX ix_employee_history_manager ON control_center.employee_history (manager_id);

INSERT INTO control_center.employee_history
    (employee_id, sequence, kind, effective_on, full_name, work_email, status, reason)
SELECT id, 1, 'JOINED', joined_on, full_name, work_email, status, 'Already an operator' FROM control_center.employees;

ALTER TABLE control_center.departments ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.teams ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.employee_history ENABLE ROW LEVEL SECURITY;

-- How far a role reaches. Only a permission marked scopable means anything below the whole organisation.
ALTER TABLE control_center.permissions ADD COLUMN scopable boolean DEFAULT false NOT NULL;
ALTER TABLE control_center.employee_roles ADD COLUMN scope text DEFAULT 'ORGANISATION' NOT NULL;
ALTER TABLE control_center.employee_roles ADD CONSTRAINT ck_employee_roles_scope
    CHECK (scope IN ('ORGANISATION', 'DEPARTMENT', 'TEAM'));
ALTER TABLE platform_invitations ADD COLUMN scope text DEFAULT 'ORGANISATION' NOT NULL;
ALTER TABLE platform_invitations ADD CONSTRAINT ck_platform_invitations_scope
    CHECK (scope IN ('ORGANISATION', 'DEPARTMENT', 'TEAM'));

INSERT INTO control_center.permissions (code, area, description, scopable) VALUES
    ('CC_ORG_VIEW', 'Organisation', 'Read departments and teams', false),
    ('CC_ORG_MANAGE', 'Organisation', 'Create and change departments and teams', false),
    ('CC_EMPLOYEE_VIEW', 'Organisation', 'Read employees, the hierarchy and their history', true),
    ('CC_EMPLOYEE_MANAGE', 'Organisation', 'Add employees, and change their position and status', true);
-- Audit reads everything.
INSERT INTO control_center.role_permissions (role_id, permission_code)
SELECT r.id, p.code FROM control_center.roles r, control_center.permissions p
WHERE r.code = 'READ_ONLY_AUDITOR' AND p.code IN ('CC_ORG_VIEW', 'CC_EMPLOYEE_VIEW');

-- What someone may do everywhere. A role held for a department or a team counts for nothing here, so it neither opens
-- an organisation-wide page nor can be passed on.
CREATE OR REPLACE FUNCTION control_center.user_permissions(p_user uuid) RETURNS SETOF text
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public' ROWS 20 SET jit TO off
    AS $$
    SELECT DISTINCT p.code
    FROM platform_admins a
    JOIN control_center.employees e ON e.user_id = a.user_id
    JOIN control_center.employee_roles er ON er.employee_id = e.id AND er.ended_at IS NULL AND er.scope = 'ORGANISATION'
    JOIN control_center.roles r ON r.id = er.role_id AND r.active
    LEFT JOIN control_center.role_permissions rp ON rp.role_id = r.id
    JOIN control_center.permissions p ON r.is_super OR p.code = rp.permission_code
    WHERE a.user_id = p_user AND a.deactivated_at IS NULL;
$$;

-- What the current user may do anywhere at all, for the application to open the right doors. Rows are decided by reach().
CREATE OR REPLACE FUNCTION control_center.my_permissions() RETURNS SETOF text
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public' ROWS 20 SET jit TO off
    AS $$
    SELECT control_center.user_permissions(current_app_user_id())
    UNION
    SELECT p.code
    FROM platform_admins a
    JOIN control_center.employees e ON e.user_id = a.user_id
    JOIN control_center.employee_roles er ON er.employee_id = e.id AND er.ended_at IS NULL AND er.scope <> 'ORGANISATION'
    JOIN control_center.roles r ON r.id = er.role_id AND r.active
    JOIN control_center.role_permissions rp ON rp.role_id = r.id
    JOIN control_center.permissions p ON p.code = rp.permission_code AND p.scopable
    WHERE a.user_id = current_app_user_id() AND a.deactivated_at IS NULL;
$$;

-- Where the current user holds any of these: everywhere, or their own department or team. Raises when nowhere.
CREATE FUNCTION control_center.reach(p_permissions text[], OUT everywhere boolean, OUT department uuid, OUT team uuid)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public' SET jit TO off
    AS $$
BEGIN
    everywhere := p_permissions && ARRAY(SELECT control_center.user_permissions(current_app_user_id()));
    IF NOT everywhere THEN
        -- uuid has no max().
        SELECT (array_agg(e.department_id) FILTER (WHERE er.scope = 'DEPARTMENT'))[1],
               (array_agg(e.team_id) FILTER (WHERE er.scope = 'TEAM'))[1]
        INTO department, team
        FROM platform_admins a
        JOIN control_center.employees e ON e.user_id = a.user_id
        JOIN control_center.employee_roles er ON er.employee_id = e.id AND er.ended_at IS NULL AND er.scope <> 'ORGANISATION'
        JOIN control_center.roles r ON r.id = er.role_id AND r.active
        JOIN control_center.role_permissions rp ON rp.role_id = r.id AND rp.permission_code = ANY (p_permissions)
        JOIN control_center.permissions p ON p.code = rp.permission_code AND p.scopable
        WHERE a.user_id = current_app_user_id() AND a.deactivated_at IS NULL;
        IF department IS NULL AND team IS NULL THEN
            RAISE EXCEPTION 'platform permission required' USING ERRCODE = 'insufficient_privilege';
        END IF;
    END IF;
END;
$$;

CREATE FUNCTION control_center.within(p_everywhere boolean, p_department uuid, p_team uuid, p_of_department uuid, p_of_team uuid) RETURNS boolean
    LANGUAGE sql IMMUTABLE
    AS $$ SELECT COALESCE(p_everywhere OR p_of_department = p_department OR p_of_team = p_team, false) $$;

CREATE FUNCTION control_center.my_employee() RETURNS uuid
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$ SELECT id FROM control_center.employees WHERE user_id = current_app_user_id() $$;

CREATE FUNCTION control_center.write_history(p_employee uuid, p_kind text, p_effective date, p_reason text) RETURNS void
    LANGUAGE sql SECURITY DEFINER SET search_path TO 'public'
    AS $$
    INSERT INTO control_center.employee_history (employee_id, sequence, kind, effective_on, full_name, work_email,
        designation, department_id, team_id, manager_id, status, reason, changed_by)
    SELECT e.id, COALESCE((SELECT max(h.sequence) FROM control_center.employee_history h WHERE h.employee_id = e.id), 0) + 1,
           p_kind, p_effective, e.full_name, e.work_email, e.designation, e.department_id, e.team_id, e.manager_id,
           e.status, p_reason, current_app_user_id()
    FROM control_center.employees e WHERE e.id = p_employee;
$$;

CREATE FUNCTION control_center.today() RETURNS date
    LANGUAGE sql STABLE AS $$ SELECT (now() AT TIME ZONE 'Asia/Kolkata')::date $$;

-- The employee an account belongs to: the one added with its address before it existed, or a new one. Null for
-- someone who has left.
CREATE FUNCTION control_center.link_employee(p_user uuid) RETURNS uuid
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    found control_center.employees%ROWTYPE;
    account users%ROWTYPE;
BEGIN
    SELECT * INTO STRICT account FROM users WHERE id = p_user;
    SELECT * INTO found FROM control_center.employees
    WHERE user_id = p_user OR (user_id IS NULL AND work_email = account.email)
    ORDER BY user_id NULLS LAST LIMIT 1;
    IF found.status = 'EXITED' THEN
        RETURN NULL;
    END IF;
    IF found.id IS NULL THEN
        INSERT INTO control_center.employees (user_id, full_name, work_email, joined_on)
        VALUES (p_user, account.full_name, account.email, control_center.today()) RETURNING id INTO found.id;
        PERFORM control_center.write_history(found.id, 'JOINED', control_center.today(), 'Given access to the Control Center');
    ELSIF found.user_id IS NULL THEN
        UPDATE control_center.employees SET user_id = p_user, updated_at = now(), version = version + 1 WHERE id = found.id;
    END IF;
    RETURN found.id;
END;
$$;

-- Whether someone holding this role over less than everything would have anything by it.
CREATE FUNCTION control_center.scope_fits(p_role uuid, p_scope text, p_department uuid, p_team uuid) RETURNS boolean
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT p_scope = 'ORGANISATION'
        OR (p_scope = 'DEPARTMENT' AND p_department IS NOT NULL OR p_scope = 'TEAM' AND p_team IS NOT NULL)
           AND EXISTS (SELECT 1 FROM control_center.role_permissions rp
                       JOIN control_center.permissions p ON p.code = rp.permission_code AND p.scopable
                       WHERE rp.role_id = p_role)
           AND NOT EXISTS (SELECT 1 FROM control_center.roles WHERE id = p_role AND is_super);
$$;

-- Dropped in the order they are used. What they return differs, so they cannot be replaced in place.
DROP FUNCTION platform_operator_change(uuid, text[], boolean);
DROP FUNCTION platform_operator_add(text, text);
DROP FUNCTION platform_invite(uuid, text, text, text);
DROP FUNCTION platform_operators();
DROP FUNCTION control_center.set_roles(uuid, text[]);
DROP FUNCTION control_center.permission_list();

CREATE FUNCTION control_center.set_roles(p_user uuid, p_codes text[], p_scopes text[]) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    actor uuid := current_app_user_id();
    employee control_center.employees%ROWTYPE;
    wanted_ids uuid[];
    wanted_scopes text[];
    changed boolean;
BEGIN
    SELECT * INTO STRICT employee FROM control_center.employees WHERE user_id = p_user;
    -- Left out, a scope stays as it was for a role already held.
    SELECT COALESCE(array_agg(r.id ORDER BY r.id), '{}'),
           COALESCE(array_agg(COALESCE(w.scope, held.scope, 'ORGANISATION') ORDER BY r.id), '{}')
    INTO wanted_ids, wanted_scopes
    FROM unnest(p_codes, COALESCE(p_scopes, '{}')) AS w (code, scope)
    JOIN control_center.roles r ON r.code = w.code
    LEFT JOIN control_center.employee_roles held
        ON held.role_id = r.id AND held.employee_id = employee.id AND held.ended_at IS NULL
    WHERE r.active OR held.id IS NOT NULL;
    IF cardinality(p_codes) = 0 OR cardinality(wanted_ids) <> cardinality(p_codes)
       OR cardinality(p_codes) <> (SELECT count(DISTINCT c) FROM unnest(p_codes) c) THEN
        RETURN 'UNKNOWN_ROLE';
    END IF;
    SELECT EXISTS (
        (SELECT * FROM unnest(wanted_ids, wanted_scopes)
         EXCEPT SELECT role_id, scope FROM control_center.employee_roles WHERE employee_id = employee.id AND ended_at IS NULL)
        UNION ALL
        (SELECT role_id, scope FROM control_center.employee_roles WHERE employee_id = employee.id AND ended_at IS NULL
         EXCEPT SELECT * FROM unnest(wanted_ids, wanted_scopes))) INTO changed;
    IF NOT changed THEN
        RETURN 'OK';
    END IF;
    IF p_user = actor THEN
        RETURN 'OWN_ROLES';
    END IF;
    -- All they hold, not only what changes: someone with more than you is not yours to change.
    IF EXISTS (SELECT 1 FROM unnest(wanted_ids) r WHERE NOT control_center.may_grant(actor, r))
       OR EXISTS (SELECT 1 FROM control_center.employee_roles er
                  WHERE er.employee_id = employee.id AND er.ended_at IS NULL
                    AND NOT control_center.may_grant(actor, er.role_id)) THEN
        RETURN 'BEYOND_YOURS';
    END IF;
    IF EXISTS (SELECT 1 FROM unnest(wanted_ids, wanted_scopes) AS w (role, scope)
               WHERE NOT control_center.scope_fits(w.role, w.scope, employee.department_id, employee.team_id)) THEN
        RETURN 'SCOPE';
    END IF;
    UPDATE control_center.employee_roles er SET ended_at = now(), ended_by = actor
    WHERE er.employee_id = employee.id AND er.ended_at IS NULL
      AND NOT EXISTS (SELECT 1 FROM unnest(wanted_ids, wanted_scopes) AS w (role, scope)
                      WHERE w.role = er.role_id AND w.scope = er.scope);
    INSERT INTO control_center.employee_roles (employee_id, role_id, scope, granted_by)
    SELECT employee.id, w.role, w.scope, actor FROM unnest(wanted_ids, wanted_scopes) AS w (role, scope)
    WHERE NOT EXISTS (SELECT 1 FROM control_center.employee_roles er
                      WHERE er.employee_id = employee.id AND er.ended_at IS NULL AND er.role_id = w.role);
    RETURN 'OK';
END;
$$;

CREATE OR REPLACE FUNCTION control_center.bootstrap_operator(p_user uuid, p_role text) RETURNS void
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    employee uuid;
    role uuid;
BEGIN
    SELECT id INTO STRICT role FROM control_center.roles WHERE code = p_role AND active;
    employee := control_center.link_employee(p_user);
    IF employee IS NULL THEN
        RAISE EXCEPTION 'this employee has left: change their status first';
    END IF;
    INSERT INTO platform_admins (user_id) VALUES (p_user)
    ON CONFLICT (user_id) DO UPDATE SET deactivated_at = NULL;
    UPDATE control_center.employee_roles SET ended_at = now() WHERE employee_id = employee AND ended_at IS NULL;
    INSERT INTO control_center.employee_roles (employee_id, role_id) VALUES (employee, role);
END;
$$;

CREATE OR REPLACE FUNCTION control_center.roles_of(p_user uuid) RETURNS SETOF text
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    PERFORM control_center.require('PLATFORM_OPERATOR_MANAGE');
    RETURN QUERY SELECT r.code || CASE WHEN er.scope = 'ORGANISATION' THEN '' ELSE ':' || er.scope END
    FROM control_center.employees e
    JOIN control_center.employee_roles er ON er.employee_id = e.id AND er.ended_at IS NULL
    JOIN control_center.roles r ON r.id = er.role_id
    WHERE e.user_id = p_user ORDER BY r.code;
END;
$$;

CREATE FUNCTION control_center.permission_list() RETURNS TABLE(code text, area text, description text, scopable boolean)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    -- Whoever gives roles has to know which of them can be limited.
    IF NOT control_center.allowed('PLATFORM_OPERATOR_MANAGE') THEN
        PERFORM control_center.require('CC_ROLE_VIEW');
    END IF;
    RETURN QUERY SELECT p.code, p.area, p.description, p.scopable FROM control_center.permissions p ORDER BY p.area, p.code;
END;
$$;

CREATE FUNCTION platform_operators() RETURNS TABLE(user_id uuid, email text, full_name text, role_codes text[], role_names text[], role_scopes text[], super_admin boolean, added_at timestamp with time zone, deactivated_at timestamp with time zone, added_by text, last_activity timestamp with time zone, second_factor text)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM control_center.require('PLATFORM_AUDIT_VIEW');
    RETURN QUERY
    SELECT a.user_id, u.email, u.full_name, COALESCE(held.codes, '{}'), COALESCE(held.names, '{}'),
           COALESCE(held.scopes, '{}'), COALESCE(held.super, false), a.created_at, a.deactivated_at, b.email,
           (SELECT max(l.occurred_at) FROM audit_logs l WHERE l.user_id = a.user_id),
           CASE WHEN f.user_id IS NULL THEN 'NONE' WHEN f.confirmed_at IS NULL THEN 'PENDING' ELSE 'ENROLLED' END
    FROM platform_admins a
    JOIN users u ON u.id = a.user_id
    LEFT JOIN users b ON b.id = a.added_by
    LEFT JOIN user_second_factors f ON f.user_id = a.user_id
    LEFT JOIN LATERAL (
        SELECT array_agg(r.code ORDER BY r.name) AS codes, array_agg(r.name ORDER BY r.name) AS names,
               array_agg(er.scope ORDER BY r.name) AS scopes, bool_or(r.is_super) AS super
        FROM control_center.employees e
        JOIN control_center.employee_roles er ON er.employee_id = e.id AND er.ended_at IS NULL
        JOIN control_center.roles r ON r.id = er.role_id
        WHERE e.user_id = a.user_id) held ON true
    ORDER BY a.deactivated_at IS NOT NULL, u.email;
END;
$$;

CREATE FUNCTION platform_operator_add(p_email text, p_role text, p_scope text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    target uuid;
    outcome text;
BEGIN
    PERFORM control_center.require('PLATFORM_OPERATOR_MANAGE');
    PERFORM control_center.lock_access();
    PERFORM control_center.require('PLATFORM_OPERATOR_MANAGE');
    SELECT id INTO target FROM users WHERE email = lower(p_email) AND status = 'ACTIVE';
    IF target IS NULL THEN
        RETURN 'NO_ACCOUNT';
    END IF;
    IF EXISTS (SELECT 1 FROM platform_admins WHERE user_id = target) THEN
        RETURN 'ALREADY_OPERATOR';
    END IF;
    BEGIN
        IF control_center.link_employee(target) IS NULL THEN
            RETURN 'EXITED';
        END IF;
        INSERT INTO platform_admins (user_id, added_by) VALUES (target, current_app_user_id());
        outcome := control_center.set_roles(target, ARRAY[p_role], ARRAY[p_scope]);
        IF outcome <> 'OK' THEN
            -- Undoes everything in this block, whether or not the caller rolls back.
            RAISE EXCEPTION SQLSTATE 'CC001';
        END IF;
    EXCEPTION WHEN SQLSTATE 'CC001' THEN
        RETURN outcome;
    END;
    -- An invitation left open would be a second, older answer to which role they have.
    UPDATE platform_invitations SET revoked_at = now()
    WHERE email = lower(p_email) AND accepted_at IS NULL AND revoked_at IS NULL;
    RETURN target::text;
END;
$$;

CREATE FUNCTION platform_operator_change(p_user uuid, p_roles text[], p_scopes text[], p_active boolean) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    outcome text;
    was_active boolean;
BEGIN
    PERFORM control_center.require('PLATFORM_OPERATOR_MANAGE');
    PERFORM control_center.lock_access();
    PERFORM control_center.require('PLATFORM_OPERATOR_MANAGE');
    SELECT deactivated_at IS NULL INTO was_active FROM platform_admins WHERE user_id = p_user FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF p_active AND EXISTS (SELECT 1 FROM control_center.employees WHERE user_id = p_user AND status = 'EXITED') THEN
        RETURN 'EXITED';
    END IF;
    IF control_center.is_super(p_user)
       AND (NOT p_active OR (p_roles IS NOT NULL AND NOT EXISTS (
               SELECT 1 FROM control_center.roles WHERE code = ANY (p_roles) AND is_super)))
       AND NOT EXISTS (SELECT 1 FROM platform_admins a WHERE a.user_id <> p_user AND control_center.is_super(a.user_id)) THEN
        RETURN 'LAST_SUPER_ADMIN';
    END IF;
    -- Leaving is one's own choice. Anyone else's access is changed only by someone with at least as much.
    IF p_active <> was_active AND p_user <> current_app_user_id()
       AND EXISTS (SELECT 1 FROM control_center.employees e
                   JOIN control_center.employee_roles er ON er.employee_id = e.id AND er.ended_at IS NULL
                   WHERE e.user_id = p_user AND NOT control_center.may_grant(current_app_user_id(), er.role_id)) THEN
        RETURN 'BEYOND_YOURS';
    END IF;
    IF p_roles IS NOT NULL THEN
        outcome := control_center.set_roles(p_user, p_roles, p_scopes);
        IF outcome <> 'OK' THEN
            RETURN outcome;
        END IF;
    END IF;
    UPDATE platform_admins
    SET deactivated_at = CASE WHEN p_active THEN NULL ELSE COALESCE(deactivated_at, now()) END,
        reauthenticated_until = CASE WHEN p_active THEN reauthenticated_until END
    WHERE user_id = p_user;
    -- An invited user has nowhere else to be, so leaving ends their session and their sign-in.
    UPDATE tenant_memberships SET status = CASE WHEN p_active THEN 'ACTIVE' ELSE 'INACTIVE' END
    WHERE tenant_id = platform_staff_tenant() AND user_id = p_user;
    RETURN 'OK';
END;
$$;

CREATE FUNCTION platform_invite(p_id uuid, p_email text, p_role text, p_scope text, p_hash text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    role uuid;
    employee control_center.employees%ROWTYPE;
BEGIN
    PERFORM control_center.require('PLATFORM_OPERATOR_MANAGE');
    PERFORM control_center.lock_access();
    SELECT id INTO role FROM control_center.roles WHERE code = p_role AND active;
    IF role IS NULL THEN
        RETURN 'UNKNOWN_ROLE';
    END IF;
    IF NOT control_center.may_grant(current_app_user_id(), role) THEN
        RETURN 'BEYOND_YOURS';
    END IF;
    IF EXISTS (SELECT 1 FROM platform_admins a JOIN users u ON u.id = a.user_id WHERE u.email = lower(p_email)) THEN
        RETURN 'ALREADY_OPERATOR';
    END IF;
    SELECT * INTO employee FROM control_center.employees WHERE work_email = lower(p_email);
    IF employee.status = 'EXITED' THEN
        RETURN 'EXITED';
    END IF;
    IF NOT control_center.scope_fits(role, COALESCE(p_scope, 'ORGANISATION'), employee.department_id, employee.team_id) THEN
        RETURN 'SCOPE';
    END IF;
    UPDATE platform_invitations SET revoked_at = now()
    WHERE email = lower(p_email) AND accepted_at IS NULL AND revoked_at IS NULL AND expires_at <= now();
    IF EXISTS (SELECT 1 FROM platform_invitations
               WHERE email = lower(p_email) AND accepted_at IS NULL AND revoked_at IS NULL) THEN
        RETURN 'ALREADY_INVITED';
    END IF;
    INSERT INTO platform_invitations (id, email, role_id, scope, token_hash, invited_by, expires_at)
    VALUES (p_id, lower(p_email), role, COALESCE(p_scope, 'ORGANISATION'), p_hash, current_app_user_id(),
            now() + interval '7 days');
    RETURN 'OK';
END;
$$;

CREATE OR REPLACE FUNCTION platform_invitation_accept(p_hash text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    invitation platform_invitations%ROWTYPE;
    employee uuid;
BEGIN
    PERFORM control_center.lock_access();
    SELECT * INTO invitation FROM platform_invitations WHERE token_hash = p_hash FOR UPDATE;
    IF NOT EXISTS (SELECT 1 FROM platform_invitation_by_hash(p_hash))
       OR NOT EXISTS (SELECT 1 FROM users WHERE id = current_app_user_id() AND email = invitation.email) THEN
        RETURN 'INVALID';
    END IF;
    IF EXISTS (SELECT 1 FROM platform_admins WHERE user_id = current_app_user_id()) THEN
        RETURN 'ALREADY_OPERATOR';
    END IF;
    employee := control_center.link_employee(current_app_user_id());
    IF employee IS NULL THEN
        RETURN 'INVALID';
    END IF;
    INSERT INTO platform_admins (user_id, added_by) VALUES (current_app_user_id(), invitation.invited_by);
    INSERT INTO control_center.employee_roles (employee_id, role_id, scope, granted_by)
    VALUES (employee, invitation.role_id, invitation.scope, invitation.invited_by);
    UPDATE platform_invitations SET accepted_at = now() WHERE id = invitation.id;
    RETURN 'OK';
END;
$$;

-- Which department an event is about. No foreign key: an event outlives whatever it describes.
ALTER TABLE control_center.audit_events ADD COLUMN department_id uuid;
CREATE OR REPLACE FUNCTION control_center.record_event(p_action text, p_type text, p_id text, p_previous jsonb, p_new jsonb, p_reason text, p_ip text, p_correlation text) RETURNS void
    LANGUAGE sql SECURITY DEFINER SET search_path TO 'public'
    AS $$
    INSERT INTO control_center.audit_events (actor_id, action, entity_type, entity_id, department_id, previous_state,
                                             new_state, reason, ip_address, correlation_id)
    VALUES (current_app_user_id(), p_action, p_type, p_id,
            CASE WHEN p_type = 'Department' THEN p_id::uuid
                 ELSE COALESCE(p_new ->> 'department_id', p_previous ->> 'department_id')::uuid END,
            p_previous, p_new, p_reason, p_ip, p_correlation);
$$;

DROP FUNCTION control_center.audit_page(integer, integer);
CREATE FUNCTION control_center.audit_page(p_limit integer, p_offset integer) RETURNS TABLE(id uuid, occurred_at timestamp with time zone, actor text, action text, department text, entity_type text, entity_id text, previous_state text, new_state text, reason text, ip_address text, correlation_id text, total bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM control_center.require('PLATFORM_AUDIT_VIEW');
    RETURN QUERY
    SELECT a.id, a.occurred_at, u.email, a.action, d.name, a.entity_type, a.entity_id, a.previous_state::text,
           a.new_state::text, a.reason, a.ip_address, a.correlation_id, count(*) OVER ()
    FROM control_center.audit_events a LEFT JOIN users u ON u.id = a.actor_id
    LEFT JOIN control_center.departments d ON d.id = a.department_id
    ORDER BY a.occurred_at DESC, a.id DESC LIMIT p_limit OFFSET p_offset;
END;
$$;

-- Departments and teams.

CREATE FUNCTION control_center.require_org_view() RETURNS void
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    -- Whoever works with employees has to be able to name where they are.
    IF NOT EXISTS (SELECT 1 FROM control_center.my_permissions() p
                   WHERE p IN ('CC_ORG_VIEW', 'CC_ORG_MANAGE', 'CC_EMPLOYEE_VIEW', 'CC_EMPLOYEE_MANAGE')) THEN
        RAISE EXCEPTION 'platform permission required' USING ERRCODE = 'insufficient_privilege';
    END IF;
END;
$$;

CREATE FUNCTION control_center.department_list() RETURNS TABLE(id uuid, code text, name text, description text, head_id uuid, head_name text, active boolean, version bigint, employees bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM control_center.require_org_view();
    RETURN QUERY SELECT d.id, d.code, d.name, d.description, d.head_id, h.full_name, d.active, d.version,
        (SELECT count(*) FROM control_center.employees e WHERE e.department_id = d.id AND e.status <> 'EXITED')
    FROM control_center.departments d LEFT JOIN control_center.employees h ON h.id = d.head_id
    ORDER BY NOT d.active, d.name;
END;
$$;

CREATE FUNCTION control_center.team_list() RETURNS TABLE(id uuid, department_id uuid, name text, description text, lead_id uuid, lead_name text, active boolean, version bigint, employees bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM control_center.require_org_view();
    RETURN QUERY SELECT t.id, t.department_id, t.name, t.description, t.lead_id, l.full_name, t.active, t.version,
        (SELECT count(*) FROM control_center.employees e WHERE e.team_id = t.id AND e.status <> 'EXITED')
    FROM control_center.teams t LEFT JOIN control_center.employees l ON l.id = t.lead_id
    ORDER BY NOT t.active, t.name;
END;
$$;

-- Creates when there is no id. Its answer is the id, or why not.
CREATE FUNCTION control_center.department_save(p_id uuid, p_version bigint, p_code text, p_name text, p_description text, p_head uuid, p_active boolean, p_reason text, p_ip text, p_correlation text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    was control_center.departments%ROWTYPE;
    saved control_center.departments%ROWTYPE;
BEGIN
    PERFORM control_center.require('CC_ORG_MANAGE');
    PERFORM control_center.lock_access();
    PERFORM control_center.require('CC_ORG_MANAGE');
    IF p_id IS NOT NULL THEN
        SELECT * INTO was FROM control_center.departments WHERE id = p_id FOR UPDATE;
        IF NOT FOUND THEN
            RETURN 'NOT_FOUND';
        ELSIF was.version IS DISTINCT FROM p_version THEN
            RETURN 'STALE';
        END IF;
    END IF;
    IF EXISTS (SELECT 1 FROM control_center.departments
               WHERE id IS DISTINCT FROM p_id AND (lower(name) = lower(p_name) OR (p_id IS NULL AND code = p_code))) THEN
        RETURN 'DUPLICATE';
    END IF;
    IF p_head IS NOT NULL AND NOT EXISTS (SELECT 1 FROM control_center.employees
               WHERE id = p_head AND department_id = p_id AND status <> 'EXITED') THEN
        RETURN 'NOT_A_MEMBER';
    END IF;
    IF NOT p_active AND p_id IS NOT NULL AND (
           EXISTS (SELECT 1 FROM control_center.employees WHERE department_id = p_id AND status <> 'EXITED')
           OR EXISTS (SELECT 1 FROM control_center.teams WHERE department_id = p_id AND active)) THEN
        RETURN 'NOT_EMPTY';
    END IF;
    IF p_id IS NULL THEN
        INSERT INTO control_center.departments (code, name, description, active)
        VALUES (p_code, p_name, p_description, p_active) RETURNING * INTO saved;
    ELSE
        UPDATE control_center.departments SET name = p_name, description = p_description, head_id = p_head,
            active = p_active, version = version + 1, updated_at = now() WHERE id = p_id RETURNING * INTO saved;
    END IF;
    PERFORM control_center.record_event(CASE WHEN p_id IS NULL THEN 'DEPARTMENT_CREATED' ELSE 'DEPARTMENT_CHANGED' END,
        'Department', saved.id::text, CASE WHEN p_id IS NOT NULL THEN to_jsonb(was) END, to_jsonb(saved),
        p_reason, p_ip, p_correlation);
    RETURN saved.id::text;
END;
$$;

CREATE FUNCTION control_center.team_save(p_id uuid, p_version bigint, p_department uuid, p_name text, p_description text, p_lead uuid, p_active boolean, p_reason text, p_ip text, p_correlation text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    was control_center.teams%ROWTYPE;
    saved control_center.teams%ROWTYPE;
    department uuid := p_department;
BEGIN
    PERFORM control_center.require('CC_ORG_MANAGE');
    PERFORM control_center.lock_access();
    PERFORM control_center.require('CC_ORG_MANAGE');
    IF p_id IS NOT NULL THEN
        SELECT * INTO was FROM control_center.teams WHERE id = p_id FOR UPDATE;
        IF NOT FOUND THEN
            RETURN 'NOT_FOUND';
        ELSIF was.version IS DISTINCT FROM p_version THEN
            RETURN 'STALE';
        END IF;
        -- A team stays in its department: moving it would move everyone in it without a line in their history.
        department := was.department_id;
    END IF;
    IF (p_id IS NULL OR p_active AND NOT was.active)
       AND NOT EXISTS (SELECT 1 FROM control_center.departments WHERE id = department AND active) THEN
        RETURN 'UNKNOWN_DEPARTMENT';
    END IF;
    IF EXISTS (SELECT 1 FROM control_center.teams
               WHERE id IS DISTINCT FROM p_id AND department_id = department AND lower(name) = lower(p_name)) THEN
        RETURN 'DUPLICATE';
    END IF;
    IF p_lead IS NOT NULL AND NOT EXISTS (SELECT 1 FROM control_center.employees
               WHERE id = p_lead AND team_id = p_id AND status <> 'EXITED') THEN
        RETURN 'NOT_A_MEMBER';
    END IF;
    IF NOT p_active AND EXISTS (SELECT 1 FROM control_center.employees WHERE team_id = p_id AND status <> 'EXITED') THEN
        RETURN 'NOT_EMPTY';
    END IF;
    IF p_id IS NULL THEN
        INSERT INTO control_center.teams (department_id, name, description, active)
        VALUES (department, p_name, p_description, p_active) RETURNING * INTO saved;
    ELSE
        UPDATE control_center.teams SET name = p_name, description = p_description, lead_id = p_lead, active = p_active,
            version = version + 1, updated_at = now() WHERE id = p_id RETURNING * INTO saved;
    END IF;
    PERFORM control_center.record_event(CASE WHEN p_id IS NULL THEN 'TEAM_CREATED' ELSE 'TEAM_CHANGED' END,
        'Team', saved.id::text, CASE WHEN p_id IS NOT NULL THEN to_jsonb(was) END, to_jsonb(saved),
        p_reason, p_ip, p_correlation);
    RETURN saved.id::text;
END;
$$;

-- Employees.

CREATE FUNCTION control_center.employee_page(p_search text, p_department uuid, p_team uuid, p_status text, p_manager uuid, p_limit integer, p_offset integer) RETURNS TABLE(id uuid, employee_number text, full_name text, work_email text, designation text, department_id uuid, department_name text, team_id uuid, team_name text, manager_id uuid, manager_name text, status text, joined_on date, has_access boolean, total bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public' SET jit TO off
    AS $$
#variable_conflict use_column
DECLARE
    mine record;
    pattern text := '%' || replace(replace(replace(COALESCE(p_search, ''), '\', '\\'), '%', '\%'), '_', '\_') || '%';
BEGIN
    mine := control_center.reach(ARRAY['CC_EMPLOYEE_VIEW', 'CC_EMPLOYEE_MANAGE']);
    RETURN QUERY
    SELECT e.id, e.employee_number, e.full_name, e.work_email, e.designation, e.department_id, d.name, e.team_id, t.name,
           e.manager_id, m.full_name, e.status, e.joined_on, a.user_id IS NOT NULL, count(*) OVER ()
    FROM control_center.employees e
    LEFT JOIN control_center.departments d ON d.id = e.department_id
    LEFT JOIN control_center.teams t ON t.id = e.team_id
    LEFT JOIN control_center.employees m ON m.id = e.manager_id
    LEFT JOIN platform_admins a ON a.user_id = e.user_id AND a.deactivated_at IS NULL
    WHERE control_center.within(mine.everywhere, mine.department, mine.team, e.department_id, e.team_id)
      AND (p_search IS NULL OR e.full_name ILIKE pattern OR e.work_email ILIKE pattern
           OR e.employee_number ILIKE pattern OR e.designation ILIKE pattern)
      AND (p_department IS NULL OR e.department_id = p_department)
      AND (p_team IS NULL OR e.team_id = p_team)
      AND (p_manager IS NULL OR e.manager_id = p_manager)
      AND CASE WHEN p_status IS NULL THEN e.status <> 'EXITED' ELSE p_status = 'ANY' OR e.status = p_status END
    ORDER BY e.full_name, e.id LIMIT p_limit OFFSET p_offset;
END;
$$;

-- Whether an employee is within what the current user may see. Nothing is returned otherwise, as if there were none.
CREATE FUNCTION control_center.employee_visible(p_id uuid) RETURNS boolean
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    mine record;
BEGIN
    mine := control_center.reach(ARRAY['CC_EMPLOYEE_VIEW', 'CC_EMPLOYEE_MANAGE']);
    RETURN EXISTS (SELECT 1 FROM control_center.employees e WHERE e.id = p_id
        AND control_center.within(mine.everywhere, mine.department, mine.team, e.department_id, e.team_id));
END;
$$;

CREATE FUNCTION control_center.employee_get(p_id uuid) RETURNS TABLE(id uuid, employee_number text, full_name text, work_email text, designation text, department_id uuid, department_name text, team_id uuid, team_name text, manager_id uuid, manager_name text, status text, joined_on date, exited_on date, version bigint, linked boolean, has_access boolean, editable boolean, roles text[])
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
DECLARE
    manage record;
BEGIN
    IF NOT control_center.employee_visible(p_id) THEN
        RETURN;
    END IF;
    IF EXISTS (SELECT 1 FROM control_center.my_permissions() p WHERE p = 'CC_EMPLOYEE_MANAGE') THEN
        manage := control_center.reach(ARRAY['CC_EMPLOYEE_MANAGE']);
    ELSE
        SELECT false AS everywhere, NULL::uuid AS department, NULL::uuid AS team INTO manage;
    END IF;
    RETURN QUERY
    SELECT e.id, e.employee_number, e.full_name, e.work_email, e.designation, e.department_id, d.name, e.team_id, t.name,
           e.manager_id, m.full_name, e.status, e.joined_on, e.exited_on, e.version, e.user_id IS NOT NULL,
           a.user_id IS NOT NULL,
           e.id IS DISTINCT FROM control_center.my_employee()
               AND control_center.within(manage.everywhere, manage.department, manage.team, e.department_id, e.team_id),
           -- Who can do what is for those who may read roles, and for oneself.
           CASE WHEN control_center.allowed('CC_ROLE_VIEW') OR e.id = control_center.my_employee() THEN
               ARRAY(SELECT r.name || CASE er.scope WHEN 'DEPARTMENT' THEN ' (own department)'
                                                    WHEN 'TEAM' THEN ' (own team)' ELSE '' END
                     FROM control_center.employee_roles er JOIN control_center.roles r ON r.id = er.role_id
                     WHERE er.employee_id = e.id AND er.ended_at IS NULL ORDER BY r.name) END
    FROM control_center.employees e
    LEFT JOIN control_center.departments d ON d.id = e.department_id
    LEFT JOIN control_center.teams t ON t.id = e.team_id
    LEFT JOIN control_center.employees m ON m.id = e.manager_id
    LEFT JOIN platform_admins a ON a.user_id = e.user_id AND a.deactivated_at IS NULL
    WHERE e.id = p_id;
END;
$$;

CREATE FUNCTION control_center.employee_history_of(p_id uuid) RETURNS TABLE(sequence bigint, kind text, effective_on date, full_name text, work_email text, designation text, department_name text, team_name text, manager_name text, status text, reason text, changed_by text, changed_at timestamp with time zone)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    IF NOT control_center.employee_visible(p_id) THEN
        RETURN;
    END IF;
    RETURN QUERY
    SELECT h.sequence, h.kind, h.effective_on, h.full_name, h.work_email, h.designation, d.name, t.name, m.full_name,
           h.status, h.reason, u.full_name, h.changed_at
    FROM control_center.employee_history h
    LEFT JOIN control_center.departments d ON d.id = h.department_id
    LEFT JOIN control_center.teams t ON t.id = h.team_id
    LEFT JOIN control_center.employees m ON m.id = h.manager_id
    LEFT JOIN users u ON u.id = h.changed_by
    WHERE h.employee_id = p_id ORDER BY h.sequence DESC;
END;
$$;

CREATE FUNCTION control_center.hierarchy() RETURNS TABLE(id uuid, full_name text, designation text, manager_id uuid, department_name text, team_name text, status text)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public' SET jit TO off
    AS $$
#variable_conflict use_column
DECLARE
    mine record;
BEGIN
    mine := control_center.reach(ARRAY['CC_EMPLOYEE_VIEW', 'CC_EMPLOYEE_MANAGE']);
    RETURN QUERY
    SELECT e.id, e.full_name, e.designation, e.manager_id, d.name, t.name, e.status
    FROM control_center.employees e
    LEFT JOIN control_center.departments d ON d.id = e.department_id
    LEFT JOIN control_center.teams t ON t.id = e.team_id
    WHERE e.status <> 'EXITED'
      AND control_center.within(mine.everywhere, mine.department, mine.team, e.department_id, e.team_id)
    ORDER BY e.full_name, e.id;
END;
$$;

-- Why a place or a manager cannot be given, or null. Places already held are not asked about again.
CREATE FUNCTION control_center.position_problem(p_employee uuid, p_department uuid, p_team uuid, p_manager uuid) RETURNS text
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    was control_center.employees%ROWTYPE;
BEGIN
    SELECT * INTO was FROM control_center.employees WHERE id = p_employee;
    IF p_department IS NOT NULL AND p_department IS DISTINCT FROM was.department_id
       AND NOT EXISTS (SELECT 1 FROM control_center.departments WHERE id = p_department AND active) THEN
        RETURN 'UNKNOWN_DEPARTMENT';
    END IF;
    IF p_team IS NOT NULL AND NOT EXISTS (SELECT 1 FROM control_center.teams
            WHERE id = p_team AND department_id = p_department AND (active OR id = was.team_id)) THEN
        RETURN 'UNKNOWN_TEAM';
    END IF;
    IF p_manager IS NOT NULL AND p_manager IS DISTINCT FROM was.manager_id THEN
        IF NOT EXISTS (SELECT 1 FROM control_center.employees WHERE id = p_manager AND status <> 'EXITED') THEN
            RETURN 'UNKNOWN_MANAGER';
        END IF;
        IF p_employee IS NOT NULL AND EXISTS (
            WITH RECURSIVE above (id) AS (
                SELECT p_manager
                UNION
                SELECT e.manager_id FROM control_center.employees e JOIN above ON e.id = above.id
                WHERE e.manager_id IS NOT NULL)
            SELECT 1 FROM above WHERE id = p_employee) THEN
            RETURN 'CIRCLE';
        END IF;
    END IF;
    RETURN NULL;
END;
$$;

CREATE FUNCTION control_center.employee_create(p_name text, p_email text, p_designation text, p_department uuid, p_team uuid, p_manager uuid, p_status text, p_joined date, p_reason text, p_ip text, p_correlation text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    mine record;
    problem text;
    saved control_center.employees%ROWTYPE;
BEGIN
    PERFORM control_center.reach(ARRAY['CC_EMPLOYEE_MANAGE']);
    PERFORM control_center.lock_access();
    mine := control_center.reach(ARRAY['CC_EMPLOYEE_MANAGE']);
    IF NOT control_center.within(mine.everywhere, mine.department, mine.team, p_department, p_team) THEN
        RETURN 'BEYOND_YOURS';
    END IF;
    IF EXISTS (SELECT 1 FROM control_center.employees WHERE work_email = lower(p_email)) THEN
        RETURN 'DUPLICATE';
    END IF;
    IF p_status = 'EXITED' OR p_joined > control_center.today() THEN
        RETURN 'DATE';
    END IF;
    problem := control_center.position_problem(NULL, p_department, p_team, p_manager);
    IF problem IS NOT NULL THEN
        RETURN problem;
    END IF;
    INSERT INTO control_center.employees (full_name, work_email, designation, department_id, team_id, manager_id, status, joined_on)
    VALUES (p_name, lower(p_email), p_designation, p_department, p_team, p_manager, p_status, p_joined) RETURNING * INTO saved;
    PERFORM control_center.write_history(saved.id, 'JOINED', p_joined, p_reason);
    PERFORM control_center.record_event('EMPLOYEE_ADDED', 'Employee', saved.id::text, NULL, to_jsonb(saved),
                                        p_reason, p_ip, p_correlation);
    RETURN saved.id::text;
END;
$$;

CREATE FUNCTION control_center.employee_change(p_id uuid, p_version bigint, p_name text, p_email text, p_designation text, p_department uuid, p_team uuid, p_manager uuid, p_status text, p_effective date, p_reason text, p_ip text, p_correlation text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    mine record;
    was control_center.employees%ROWTYPE;
    saved control_center.employees%ROWTYPE;
    problem text;
    moved boolean;
    new_team boolean;
BEGIN
    PERFORM control_center.reach(ARRAY['CC_EMPLOYEE_MANAGE']);
    PERFORM control_center.lock_access();
    mine := control_center.reach(ARRAY['CC_EMPLOYEE_MANAGE']);
    SELECT * INTO was FROM control_center.employees WHERE id = p_id FOR UPDATE;
    IF NOT FOUND OR NOT control_center.within(mine.everywhere, mine.department, mine.team, was.department_id, was.team_id) THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF p_id = control_center.my_employee() THEN
        RETURN 'OWN_RECORD';
    END IF;
    IF was.version IS DISTINCT FROM p_version THEN
        RETURN 'STALE';
    END IF;
    -- Neither out of their own part of the organisation, nor into another.
    IF NOT control_center.within(mine.everywhere, mine.department, mine.team, p_department, p_team) THEN
        RETURN 'BEYOND_YOURS';
    END IF;
    IF lower(p_email) <> was.work_email THEN
        IF was.user_id IS NOT NULL THEN
            RETURN 'LINKED';
        ELSIF EXISTS (SELECT 1 FROM control_center.employees WHERE work_email = lower(p_email)) THEN
            RETURN 'DUPLICATE';
        END IF;
    END IF;
    IF p_effective > control_center.today() OR p_effective < (SELECT max(effective_on) FROM control_center.employee_history
                                                              WHERE employee_id = p_id) THEN
        RETURN 'DATE';
    END IF;
    problem := control_center.position_problem(p_id, p_department, p_team, p_manager);
    IF problem IS NOT NULL THEN
        RETURN problem;
    END IF;
    moved := p_department IS DISTINCT FROM was.department_id;
    new_team := p_team IS DISTINCT FROM was.team_id;
    IF ((moved OR p_status = 'EXITED') AND EXISTS (SELECT 1 FROM control_center.departments WHERE head_id = p_id))
       OR ((new_team OR p_status = 'EXITED') AND EXISTS (SELECT 1 FROM control_center.teams WHERE lead_id = p_id)) THEN
        RETURN 'LEADS';
    END IF;
    IF p_status = 'EXITED' AND was.status <> 'EXITED' THEN
        -- Taking access away is for whoever gives it. This cannot become a way round that.
        IF EXISTS (SELECT 1 FROM platform_admins WHERE user_id = was.user_id AND deactivated_at IS NULL) THEN
            RETURN 'HAS_ACCESS';
        END IF;
        IF EXISTS (SELECT 1 FROM control_center.employees WHERE manager_id = p_id AND status <> 'EXITED') THEN
            RETURN 'HAS_REPORTS';
        END IF;
    END IF;
    UPDATE control_center.employees
    SET full_name = p_name, work_email = lower(p_email), designation = p_designation, department_id = p_department,
        team_id = p_team, manager_id = p_manager, status = p_status,
        exited_on = CASE WHEN p_status <> 'EXITED' THEN NULL ELSE COALESCE(exited_on, p_effective) END,
        version = version + 1, updated_at = now()
    WHERE id = p_id RETURNING * INTO saved;
    IF moved OR new_team THEN
        -- A role over one's own department or team would otherwise become one over the new one.
        UPDATE control_center.employee_roles SET ended_at = now(), ended_by = current_app_user_id()
        WHERE employee_id = p_id AND ended_at IS NULL AND (scope = 'TEAM' OR (moved AND scope = 'DEPARTMENT'));
    END IF;
    UPDATE platform_invitations SET revoked_at = now()
    WHERE email = was.work_email AND accepted_at IS NULL AND revoked_at IS NULL
      AND (p_status = 'EXITED' OR saved.work_email <> was.work_email
           OR ((moved OR new_team) AND scope <> 'ORGANISATION'));
    PERFORM control_center.write_history(p_id, CASE
        WHEN p_status = 'EXITED' AND was.status <> 'EXITED' THEN 'EXITED'
        WHEN was.status = 'EXITED' AND p_status <> 'EXITED' THEN 'REJOINED'
        WHEN moved OR new_team THEN 'TRANSFERRED'
        WHEN p_manager IS DISTINCT FROM was.manager_id THEN 'MANAGER_CHANGED'
        WHEN p_status <> was.status THEN 'STATUS_CHANGED'
        WHEN p_designation IS DISTINCT FROM was.designation THEN 'DESIGNATION_CHANGED'
        ELSE 'DETAILS_CHANGED' END, p_effective, p_reason);
    PERFORM control_center.record_event('EMPLOYEE_CHANGED', 'Employee', p_id::text, to_jsonb(was), to_jsonb(saved),
                                        p_reason, p_ip, p_correlation);
    RETURN p_id::text;
END;
$$;

REVOKE ALL ON ALL FUNCTIONS IN SCHEMA control_center FROM PUBLIC;
GRANT EXECUTE ON FUNCTION control_center.audit_page(integer, integer), control_center.permission_list(), control_center.department_list(), control_center.team_list(),
    control_center.department_save(uuid, bigint, text, text, text, uuid, boolean, text, text, text),
    control_center.team_save(uuid, bigint, uuid, text, text, uuid, boolean, text, text, text),
    control_center.employee_page(text, uuid, uuid, text, uuid, integer, integer), control_center.employee_get(uuid),
    control_center.employee_history_of(uuid), control_center.hierarchy(),
    control_center.employee_create(text, text, text, uuid, uuid, uuid, text, date, text, text, text),
    control_center.employee_change(uuid, bigint, text, text, text, uuid, uuid, uuid, text, date, text, text, text)
    TO ${approle};
REVOKE ALL ON FUNCTION platform_operators(), platform_operator_add(text, text, text),
    platform_operator_change(uuid, text[], text[], boolean), platform_invite(uuid, text, text, text, text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION platform_operators(), platform_operator_add(text, text, text),
    platform_operator_change(uuid, text[], text[], boolean), platform_invite(uuid, text, text, text, text) TO ${approle};
