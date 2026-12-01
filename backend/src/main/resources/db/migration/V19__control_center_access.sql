-- Control Center access, configurable: permissions, roles and who holds them, in a schema of their own. Nothing here has a
-- tenant, and the application role has no rights on these tables: the functions below decide, and check who is asking.
-- See docs/CONTROL_CENTER_PLAN.md, slice 1a.

-- The levels and the HR role of V18 are replaced. Guessing what their holders should have could only widen access.
DO $check$
BEGIN
    IF EXISTS (SELECT 1 FROM platform_admins WHERE level = 'MEMBER' OR role = 'HR') THEN
        RAISE EXCEPTION 'An operator is a team Member or in HR, which no longer exist. Change their role first.';
    END IF;
    IF EXISTS (SELECT 1 FROM platform_admins)
       AND NOT EXISTS (SELECT 1 FROM platform_admins WHERE role = 'SUPER_ADMIN' AND deactivated_at IS NULL) THEN
        RAISE EXCEPTION 'There is no active Super Admin. Make someone one first.';
    END IF;
END;
$check$;

CREATE SCHEMA control_center;
GRANT USAGE ON SCHEMA control_center TO ${approle};

CREATE TABLE control_center.permissions (
    code text PRIMARY KEY,
    area text NOT NULL,
    description text NOT NULL,
    CONSTRAINT ck_permissions_code CHECK (code ~ '^(PLATFORM|CC)_[A-Z_]+$' AND code <> 'PLATFORM_ADMIN')
);

CREATE TABLE control_center.roles (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    code text NOT NULL UNIQUE,
    name text NOT NULL,
    description text,
    -- Holds every permission, including ones added later. There is one, and it cannot be edited.
    is_super boolean DEFAULT false NOT NULL,
    active boolean DEFAULT true NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_roles_code CHECK (code ~ '^[A-Z][A-Z0-9_]{1,49}$'),
    CONSTRAINT ck_roles_super CHECK (active OR NOT is_super)
);
CREATE UNIQUE INDEX uq_roles_super ON control_center.roles (is_super) WHERE is_super;
CREATE UNIQUE INDEX uq_roles_name ON control_center.roles (lower(name));

CREATE TABLE control_center.role_permissions (
    role_id uuid NOT NULL REFERENCES control_center.roles (id),
    permission_code text NOT NULL REFERENCES control_center.permissions (code),
    PRIMARY KEY (role_id, permission_code)
);
CREATE INDEX ix_role_permissions_permission ON control_center.role_permissions (permission_code);

CREATE TABLE control_center.employees (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id uuid NOT NULL UNIQUE REFERENCES users (id),
    created_at timestamp with time zone DEFAULT now() NOT NULL
);

-- Rows end and are kept, so that who could do what on a given day can be answered.
CREATE TABLE control_center.employee_roles (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    employee_id uuid NOT NULL REFERENCES control_center.employees (id),
    role_id uuid NOT NULL REFERENCES control_center.roles (id),
    granted_by uuid,
    granted_at timestamp with time zone DEFAULT now() NOT NULL,
    ended_by uuid,
    ended_at timestamp with time zone
);
CREATE UNIQUE INDEX uq_employee_roles_open ON control_center.employee_roles (employee_id, role_id) WHERE ended_at IS NULL;
CREATE INDEX ix_employee_roles_employee ON control_center.employee_roles (employee_id);
CREATE INDEX ix_employee_roles_role ON control_center.employee_roles (role_id);

CREATE TABLE control_center.audit_events (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    occurred_at timestamp with time zone DEFAULT clock_timestamp() NOT NULL,
    actor_id uuid NOT NULL,
    action text NOT NULL,
    entity_type text NOT NULL,
    entity_id text NOT NULL,
    previous_state jsonb,
    new_state jsonb,
    reason text NOT NULL,
    ip_address text,
    correlation_id text
);
CREATE INDEX ix_audit_events_time ON control_center.audit_events (occurred_at DESC, id DESC);

-- The second lock, should a table here ever be granted: no policy admits anyone but the owner's functions.
ALTER TABLE control_center.permissions ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.roles ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.role_permissions ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.employees ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.employee_roles ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.audit_events ENABLE ROW LEVEL SECURITY;

INSERT INTO control_center.permissions (code, area, description) VALUES
    ('PLATFORM_CUSTOMER_VIEW', 'Customers', 'Read organisations, subscriptions and trials'),
    ('PLATFORM_CUSTOMER_MANAGE', 'Customers', 'Suspend, reactivate and extend organisations, open support sessions, publish announcements'),
    ('PLATFORM_TRIAL_MANAGE', 'Customers', 'Extend trials'),
    ('PLATFORM_USAGE_VIEW', 'Customers', 'Read each organisation''s usage'),
    ('PLATFORM_PLAN_VIEW', 'Billing', 'Read plans and features'),
    ('PLATFORM_BILLING_VIEW', 'Billing', 'Read invoices, payments and notices'),
    ('PLATFORM_INVOICE_MANAGE', 'Billing', 'Raise invoices and record payments'),
    ('PLATFORM_BILLING_MANAGE', 'Billing', 'Change plans and features, refund, credit, cancel and resume'),
    ('PLATFORM_SUPPORT_VIEW', 'Support', 'Read tickets, announcements and the email log'),
    ('PLATFORM_SUPPORT_WORK', 'Support', 'Work on tickets and send failed emails again'),
    ('PLATFORM_ANALYTICS_VIEW', 'Analytics', 'Read the dashboard, analytics and totals'),
    ('PLATFORM_ANALYTICS_EXPORT', 'Analytics', 'Export analytics'),
    ('PLATFORM_SYSTEM_VIEW', 'Administration', 'Read platform settings and jobs'),
    ('PLATFORM_SETTINGS_MANAGE', 'Administration', 'Change platform settings'),
    ('PLATFORM_AUDIT_VIEW', 'Security', 'Read operators and the audit log'),
    ('PLATFORM_SECOND_FACTOR_RESET', 'Security', 'Reset authenticators'),
    ('PLATFORM_OPERATOR_MANAGE', 'Access', 'Invite, add, deactivate and give roles to operators'),
    ('CC_ROLE_VIEW', 'Access', 'Read roles and what they allow'),
    ('CC_ROLE_MANAGE', 'Access', 'Create and change roles');

INSERT INTO control_center.roles (code, name, description, is_super) VALUES
    ('SUPER_ADMIN', 'Super Admin', 'Everything, including who has which role.', true),
    ('SUPPORT_ADMIN', 'Support', 'Customers, usage and tickets.', false),
    ('SALES', 'Sales', 'Reads customers, plans and usage.', false),
    ('BILLING_ADMIN', 'Finance', 'Plans, invoices and payments.', false),
    ('READ_ONLY_AUDITOR', 'Audit', 'Reads everything, changes nothing.', false),
    ('SECURITY_ADMIN', 'Security', 'Operators, the audit log and authenticators.', false),
    ('DATA_ANALYST', 'Data analytics', 'Dashboards and totals.', false);

-- What each could do before this, and nothing more.
INSERT INTO control_center.role_permissions (role_id, permission_code)
SELECT r.id, p.code
FROM (VALUES
    ('SUPPORT_ADMIN', ARRAY['CUSTOMER_VIEW', 'USAGE_VIEW', 'SUPPORT_VIEW', 'SUPPORT_WORK', 'CUSTOMER_MANAGE']),
    ('SALES', ARRAY['CUSTOMER_VIEW', 'PLAN_VIEW', 'USAGE_VIEW']),
    ('BILLING_ADMIN', ARRAY['CUSTOMER_VIEW', 'PLAN_VIEW', 'BILLING_VIEW', 'INVOICE_MANAGE', 'BILLING_MANAGE']),
    ('READ_ONLY_AUDITOR', ARRAY['CUSTOMER_VIEW', 'PLAN_VIEW', 'BILLING_VIEW', 'USAGE_VIEW', 'ANALYTICS_VIEW',
                                'SUPPORT_VIEW', 'SYSTEM_VIEW', 'AUDIT_VIEW', 'ANALYTICS_EXPORT']),
    ('SECURITY_ADMIN', ARRAY['AUDIT_VIEW', 'SECOND_FACTOR_RESET']),
    ('DATA_ANALYST', ARRAY['ANALYTICS_VIEW', 'ANALYTICS_EXPORT'])
) AS given (role, codes)
JOIN control_center.roles r ON r.code = given.role
JOIN control_center.permissions p ON p.code = ANY (SELECT 'PLATFORM_' || c FROM unnest(given.codes) c);
-- Both already read who has which role.
INSERT INTO control_center.role_permissions (role_id, permission_code)
SELECT id, 'CC_ROLE_VIEW' FROM control_center.roles WHERE code IN ('READ_ONLY_AUDITOR', 'SECURITY_ADMIN');

INSERT INTO control_center.employees (user_id, created_at) SELECT user_id, created_at FROM platform_admins;
INSERT INTO control_center.employee_roles (employee_id, role_id, granted_by, granted_at)
SELECT e.id, r.id, a.added_by, a.created_at
FROM platform_admins a
JOIN control_center.employees e ON e.user_id = a.user_id
JOIN control_center.roles r ON r.code = a.role;

-- Who may do what. Every one of these asks the tables above, and none names a role.

CREATE FUNCTION control_center.held_roles(p_user uuid) RETURNS SETOF control_center.roles
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public' ROWS 3 SET jit TO off
    AS $$
    SELECT r.* FROM control_center.employees e
    JOIN control_center.employee_roles er ON er.employee_id = e.id AND er.ended_at IS NULL
    JOIN control_center.roles r ON r.id = er.role_id AND r.active
    WHERE e.user_id = p_user;
$$;

-- Read on every request an operator makes, so it is one join over a handful of rows. The row counts here matter: with
-- the default guess of 1000 the planner compiles the query each time, which takes far longer than running it.
CREATE FUNCTION control_center.user_permissions(p_user uuid) RETURNS SETOF text
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public' ROWS 20 SET jit TO off
    AS $$
    SELECT DISTINCT p.code
    FROM platform_admins a
    JOIN control_center.employees e ON e.user_id = a.user_id
    JOIN control_center.employee_roles er ON er.employee_id = e.id AND er.ended_at IS NULL
    JOIN control_center.roles r ON r.id = er.role_id AND r.active
    LEFT JOIN control_center.role_permissions rp ON rp.role_id = r.id
    JOIN control_center.permissions p ON r.is_super OR p.code = rp.permission_code
    WHERE a.user_id = p_user AND a.deactivated_at IS NULL;
$$;

CREATE FUNCTION control_center.is_super(p_user uuid) RETURNS boolean
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT EXISTS (SELECT 1 FROM platform_admins a, control_center.held_roles(p_user) r
                   WHERE a.user_id = p_user AND a.deactivated_at IS NULL AND r.is_super);
$$;

CREATE FUNCTION control_center.my_permissions() RETURNS SETOF text
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public' ROWS 20 SET jit TO off
    AS $$ SELECT control_center.user_permissions(current_app_user_id()) $$;

CREATE FUNCTION control_center.allowed(p_permission text) RETURNS boolean
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$ SELECT p_permission IN (SELECT control_center.user_permissions(current_app_user_id())) $$;

CREATE FUNCTION control_center.require(p_permission text) RETURNS void
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    -- A misspelt permission must fail loudly, for a Super Admin too.
    IF NOT EXISTS (SELECT 1 FROM control_center.permissions WHERE code = p_permission) THEN
        RAISE EXCEPTION 'unknown permission %', p_permission;
    END IF;
    IF NOT control_center.allowed(p_permission) THEN
        RAISE EXCEPTION 'platform permission required' USING ERRCODE = 'insufficient_privilege';
    END IF;
END;
$$;

-- Nobody gives, or takes away, a permission they do not hold themselves.
CREATE FUNCTION control_center.covers(p_actor uuid, p_codes text[]) RETURNS boolean
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$ SELECT p_codes <@ ARRAY(SELECT control_center.user_permissions(p_actor)) $$;

CREATE FUNCTION control_center.may_grant(p_actor uuid, p_role uuid) RETURNS boolean
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT control_center.is_super(p_actor)
        OR (EXISTS (SELECT 1 FROM control_center.roles WHERE id = p_role AND NOT is_super)
            AND control_center.covers(p_actor, ARRAY(SELECT permission_code FROM control_center.role_permissions
                                                     WHERE role_id = p_role)));
$$;

-- Everything that changes access takes this first, so that two changes at once cannot pass each other's checks.
CREATE FUNCTION control_center.lock_access() RETURNS void
    LANGUAGE sql SECURITY DEFINER SET search_path TO 'public'
    AS $$ SELECT pg_advisory_xact_lock(hashtext('control_center.access')) $$;

-- For the functions below only. Replaces the roles someone holds, after checking that the current user may.
CREATE FUNCTION control_center.set_roles(p_user uuid, p_codes text[]) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    actor uuid := current_app_user_id();
    employee uuid;
    wanted uuid[];
    held uuid[];
BEGIN
    SELECT id INTO employee FROM control_center.employees WHERE user_id = p_user;
    SELECT COALESCE(array_agg(id), '{}') INTO wanted FROM control_center.roles WHERE code = ANY (p_codes);
    SELECT COALESCE(array_agg(role_id), '{}') INTO held FROM control_center.employee_roles
    WHERE employee_id = employee AND ended_at IS NULL;
    IF cardinality(wanted) = 0 OR cardinality(wanted) <> (SELECT count(DISTINCT c) FROM unnest(p_codes) c)
       OR EXISTS (SELECT 1 FROM control_center.roles WHERE id = ANY (wanted) AND NOT active AND NOT id = ANY (held)) THEN
        RETURN 'UNKNOWN_ROLE';
    END IF;
    IF wanted @> held AND held @> wanted THEN
        RETURN 'OK';
    END IF;
    IF p_user = actor THEN
        RETURN 'OWN_ROLES';
    END IF;
    -- All they hold, not only what changes: someone with more than you is not yours to change.
    IF EXISTS (SELECT 1 FROM unnest(wanted || held) r WHERE NOT control_center.may_grant(actor, r)) THEN
        RETURN 'BEYOND_YOURS';
    END IF;
    UPDATE control_center.employee_roles SET ended_at = now(), ended_by = actor
    WHERE employee_id = employee AND ended_at IS NULL AND NOT role_id = ANY (wanted);
    INSERT INTO control_center.employee_roles (employee_id, role_id, granted_by)
    SELECT employee, w, actor FROM unnest(wanted) w WHERE NOT w = ANY (held);
    RETURN 'OK';
END;
$$;

-- How the first operator is made, by whoever administers the database. The application cannot call it.
CREATE FUNCTION control_center.bootstrap_operator(p_user uuid, p_role text) RETURNS void
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    employee uuid;
    role uuid;
BEGIN
    SELECT id INTO STRICT role FROM control_center.roles WHERE code = p_role AND active;
    INSERT INTO platform_admins (user_id) VALUES (p_user)
    ON CONFLICT (user_id) DO UPDATE SET deactivated_at = NULL;
    INSERT INTO control_center.employees (user_id) VALUES (p_user) ON CONFLICT DO NOTHING;
    SELECT id INTO STRICT employee FROM control_center.employees WHERE user_id = p_user;
    UPDATE control_center.employee_roles SET ended_at = now() WHERE employee_id = employee AND ended_at IS NULL;
    INSERT INTO control_center.employee_roles (employee_id, role_id) VALUES (employee, role);
END;
$$;

-- Every function that named roles asks for a permission instead: the one its endpoint already asks for.
DO $migration$
DECLARE
    change record;
    definition text;
    changed text;
BEGIN
    FOR change IN SELECT * FROM (VALUES
        ('platform_announcement_list', 'PLATFORM_SUPPORT_VIEW'),
        ('platform_announcement_save', 'PLATFORM_CUSTOMER_MANAGE'),
        ('platform_audit_page', 'PLATFORM_AUDIT_VIEW'),
        ('platform_dashboard', 'PLATFORM_ANALYTICS_VIEW'),
        ('platform_email_page', 'PLATFORM_SUPPORT_VIEW'),
        ('platform_feature_counts', 'PLATFORM_PLAN_VIEW'),
        ('platform_feature_organisations', 'PLATFORM_PLAN_VIEW'),
        ('platform_invoice_page', 'PLATFORM_BILLING_VIEW'),
        ('platform_notification_page', 'PLATFORM_BILLING_VIEW'),
        ('platform_organisation_page', 'PLATFORM_CUSTOMER_VIEW'),
        ('platform_payment_page', 'PLATFORM_BILLING_VIEW'),
        ('platform_reference_used_elsewhere', 'PLATFORM_INVOICE_MANAGE'),
        ('platform_settings_save', 'PLATFORM_SETTINGS_MANAGE'),
        ('platform_subscriber_count', 'PLATFORM_PLAN_VIEW'),
        ('platform_support_errors', 'PLATFORM_SUPPORT_VIEW'),
        ('platform_support_note', 'PLATFORM_SUPPORT_WORK'),
        ('platform_support_notes', 'PLATFORM_SUPPORT_VIEW'),
        ('platform_support_open', 'PLATFORM_SUPPORT_WORK'),
        ('platform_support_status', 'PLATFORM_SUPPORT_WORK'),
        ('platform_support_ticket_contact', 'PLATFORM_SUPPORT_VIEW'),
        ('platform_support_tickets', 'PLATFORM_SUPPORT_VIEW'),
        ('platform_trial_summary', 'PLATFORM_CUSTOMER_VIEW'),
        ('platform_unapplied_payments', 'PLATFORM_BILLING_VIEW'),
        ('platform_usage_history', 'PLATFORM_USAGE_VIEW'),
        ('platform_usage_page', 'PLATFORM_USAGE_VIEW'),
        ('platform_usage_totals', 'PLATFORM_ANALYTICS_VIEW')
    ) AS listed (name, permission) LOOP
        SELECT pg_get_functiondef(p.oid) INTO STRICT definition
        FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace
        WHERE n.nspname = 'public' AND p.proname = change.name;
        changed := regexp_replace(definition, 'require_platform_(role|manager)\(ARRAY\[[^\]]*\]\)',
                                  format('control_center.require(%L)', change.permission));
        IF changed = definition OR changed ~ 'require_platform_(role|manager)' THEN
            RAISE EXCEPTION '% was not converted', change.name;
        END IF;
        EXECUTE changed;
    END LOOP;
END;
$migration$;

-- Invitations were left out of the log.
DO $migration$
DECLARE
    definition text := pg_get_functiondef('platform_audit_page'::regproc);
    changed text := replace(definition, '''SupportTicket''', '''SupportTicket'', ''PlatformInvitation''');
BEGIN
    IF changed = definition THEN
        RAISE EXCEPTION 'platform_audit_page was not changed';
    END IF;
    EXECUTE changed;
END;
$migration$;

CREATE OR REPLACE FUNCTION may_reset_second_factor(p_user uuid) RETURNS boolean
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    PERFORM control_center.require('PLATFORM_SECOND_FACTOR_RESET');
    RETURN control_center.is_super(current_app_user_id())
        OR (p_user IS DISTINCT FROM current_app_user_id()
            -- Deactivated or not: a Super Admin's account is a Super Admin's to help.
            AND NOT EXISTS (SELECT 1 FROM control_center.held_roles(p_user) r WHERE r.is_super));
END;
$$;

DROP FUNCTION platform_staff();
DROP FUNCTION platform_open_invitations();
DROP FUNCTION platform_operators();
DROP FUNCTION platform_operator_add(text, text, text);
DROP FUNCTION platform_operator_change(uuid, text, text, boolean);
DROP FUNCTION platform_invite(uuid, text, text, text, text);
DROP FUNCTION platform_invitation_renew(uuid, text);
DROP FUNCTION platform_invitation_by_hash(text);

UPDATE platform_invitations SET revoked_at = now() WHERE accepted_at IS NULL AND revoked_at IS NULL;
ALTER TABLE platform_invitations ADD COLUMN role_id uuid REFERENCES control_center.roles (id);
UPDATE platform_invitations i SET role_id = r.id FROM control_center.roles r WHERE r.code = i.role;
ALTER TABLE platform_invitations ADD CONSTRAINT ck_platform_invitations_role
    CHECK (role_id IS NOT NULL OR accepted_at IS NOT NULL OR revoked_at IS NOT NULL);
ALTER TABLE platform_invitations DROP COLUMN role, DROP COLUMN level;
CREATE INDEX ix_platform_invitations_role ON platform_invitations (role_id);
ALTER TABLE platform_admins DROP COLUMN role, DROP COLUMN level;

CREATE FUNCTION platform_operators() RETURNS TABLE(user_id uuid, email text, full_name text, role_codes text[], role_names text[], super_admin boolean, added_at timestamp with time zone, deactivated_at timestamp with time zone, added_by text, last_activity timestamp with time zone, second_factor text)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM control_center.require('PLATFORM_AUDIT_VIEW');
    RETURN QUERY
    SELECT a.user_id, u.email, u.full_name, COALESCE(held.codes, '{}'), COALESCE(held.names, '{}'),
           COALESCE(held.super, false), a.created_at, a.deactivated_at, b.email,
           (SELECT max(l.occurred_at) FROM audit_logs l WHERE l.user_id = a.user_id),
           CASE WHEN f.user_id IS NULL THEN 'NONE' WHEN f.confirmed_at IS NULL THEN 'PENDING' ELSE 'ENROLLED' END
    FROM platform_admins a
    JOIN users u ON u.id = a.user_id
    LEFT JOIN users b ON b.id = a.added_by
    LEFT JOIN user_second_factors f ON f.user_id = a.user_id
    LEFT JOIN LATERAL (
        SELECT array_agg(r.code ORDER BY r.name) AS codes, array_agg(r.name ORDER BY r.name) AS names,
               bool_or(r.is_super) AS super
        FROM control_center.employees e
        JOIN control_center.employee_roles er ON er.employee_id = e.id AND er.ended_at IS NULL
        JOIN control_center.roles r ON r.id = er.role_id
        WHERE e.user_id = a.user_id) held ON true
    ORDER BY a.deactivated_at IS NOT NULL, u.email;
END;
$$;

CREATE FUNCTION platform_operator_add(p_email text, p_role text) RETURNS text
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
    INSERT INTO platform_admins (user_id, added_by) VALUES (target, current_app_user_id());
    INSERT INTO control_center.employees (user_id) VALUES (target) ON CONFLICT DO NOTHING;
    outcome := control_center.set_roles(target, ARRAY[p_role]);
    IF outcome <> 'OK' THEN
        -- The caller rolls back on anything but an id, and this does not depend on it.
        DELETE FROM control_center.employees WHERE user_id = target;
        DELETE FROM platform_admins WHERE user_id = target;
        RETURN outcome;
    END IF;
    -- An invitation left open would be a second, older answer to which role they have.
    UPDATE platform_invitations SET revoked_at = now()
    WHERE email = lower(p_email) AND accepted_at IS NULL AND revoked_at IS NULL;
    RETURN target::text;
END;
$$;

-- Leaves the roles alone when none are given.
CREATE FUNCTION platform_operator_change(p_user uuid, p_roles text[], p_active boolean) RETURNS text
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
        outcome := control_center.set_roles(p_user, p_roles);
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

CREATE FUNCTION platform_open_invitations() RETURNS TABLE(id uuid, email text, role_name text, expires_at timestamp with time zone)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM control_center.require('PLATFORM_AUDIT_VIEW');
    RETURN QUERY SELECT i.id, i.email, r.name, i.expires_at
    FROM platform_invitations i JOIN control_center.roles r ON r.id = i.role_id
    WHERE i.accepted_at IS NULL AND i.revoked_at IS NULL ORDER BY i.email;
END;
$$;

CREATE FUNCTION platform_invite(p_id uuid, p_email text, p_role text, p_hash text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    role uuid;
BEGIN
    PERFORM control_center.require('PLATFORM_OPERATOR_MANAGE');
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
    UPDATE platform_invitations SET revoked_at = now()
    WHERE email = lower(p_email) AND accepted_at IS NULL AND revoked_at IS NULL AND expires_at <= now();
    IF EXISTS (SELECT 1 FROM platform_invitations
               WHERE email = lower(p_email) AND accepted_at IS NULL AND revoked_at IS NULL) THEN
        RETURN 'ALREADY_INVITED';
    END IF;
    INSERT INTO platform_invitations (id, email, role_id, token_hash, invited_by, expires_at)
    VALUES (p_id, lower(p_email), role, p_hash, current_app_user_id(), now() + interval '7 days');
    RETURN 'OK';
END;
$$;

-- A new link for an open invitation, which replaces the old one and is now this person's. Nothing when there is none.
CREATE FUNCTION platform_invitation_renew(p_id uuid, p_hash text) RETURNS TABLE(email text, role_name text)
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM control_center.require('PLATFORM_OPERATOR_MANAGE');
    RETURN QUERY UPDATE platform_invitations i
    SET token_hash = p_hash, expires_at = now() + interval '7 days', invited_by = current_app_user_id()
    FROM control_center.roles r
    WHERE i.id = p_id AND i.accepted_at IS NULL AND i.revoked_at IS NULL AND r.id = i.role_id AND r.active
      AND control_center.may_grant(current_app_user_id(), r.id)
    RETURNING i.email, r.name;
END;
$$;

CREATE OR REPLACE FUNCTION platform_invitation_revoke(p_id uuid) RETURNS boolean
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    PERFORM control_center.require('PLATFORM_OPERATOR_MANAGE');
    UPDATE platform_invitations SET revoked_at = now() WHERE id = p_id AND accepted_at IS NULL AND revoked_at IS NULL;
    RETURN FOUND;
END;
$$;

-- For whoever holds the link, who is not signed in. It works only while its sender could still send it.
CREATE FUNCTION platform_invitation_by_hash(p_hash text) RETURNS TABLE(id uuid, email text, role_name text)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT i.id, i.email, r.name FROM platform_invitations i
    JOIN control_center.roles r ON r.id = i.role_id AND r.active
    WHERE i.token_hash = p_hash AND i.accepted_at IS NULL AND i.revoked_at IS NULL AND i.expires_at > now()
      AND 'PLATFORM_OPERATOR_MANAGE' IN (SELECT control_center.user_permissions(i.invited_by))
      AND control_center.may_grant(i.invited_by, r.id);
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
    INSERT INTO platform_admins (user_id, added_by) VALUES (current_app_user_id(), invitation.invited_by);
    INSERT INTO control_center.employees (user_id) VALUES (current_app_user_id()) ON CONFLICT DO NOTHING;
    SELECT id INTO STRICT employee FROM control_center.employees WHERE user_id = current_app_user_id();
    INSERT INTO control_center.employee_roles (employee_id, role_id, granted_by)
    VALUES (employee, invitation.role_id, invitation.invited_by);
    UPDATE platform_invitations SET accepted_at = now() WHERE id = invitation.id;
    RETURN 'OK';
END;
$$;

DROP FUNCTION require_platform_manager(text[]);
DROP FUNCTION require_platform_role(text[]);

-- For the audit trail: what someone held before a change.
CREATE FUNCTION control_center.roles_of(p_user uuid) RETURNS SETOF text
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    PERFORM control_center.require('PLATFORM_OPERATOR_MANAGE');
    RETURN QUERY SELECT r.code FROM control_center.employees e
    JOIN control_center.employee_roles er ON er.employee_id = e.id AND er.ended_at IS NULL
    JOIN control_center.roles r ON r.id = er.role_id
    WHERE e.user_id = p_user ORDER BY r.code;
END;
$$;

-- Roles, as the role editor and the pickers see them.

CREATE FUNCTION control_center.role_list() RETURNS TABLE(id uuid, code text, name text, description text, is_super boolean, active boolean, version bigint, holders bigint, permissions text[], may_grant boolean)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    -- Whoever gives roles has to be able to choose one.
    IF NOT control_center.allowed('PLATFORM_OPERATOR_MANAGE') THEN
        PERFORM control_center.require('CC_ROLE_VIEW');
    END IF;
    RETURN QUERY
    SELECT r.id, r.code, r.name, r.description, r.is_super, r.active, r.version,
           (SELECT count(*) FROM control_center.employee_roles er
            JOIN control_center.employees e ON e.id = er.employee_id
            JOIN platform_admins a ON a.user_id = e.user_id AND a.deactivated_at IS NULL
            WHERE er.role_id = r.id AND er.ended_at IS NULL),
           CASE WHEN r.is_super THEN ARRAY(SELECT p.code FROM control_center.permissions p ORDER BY p.code)
                ELSE ARRAY(SELECT rp.permission_code FROM control_center.role_permissions rp
                           WHERE rp.role_id = r.id ORDER BY rp.permission_code) END,
           control_center.may_grant(current_app_user_id(), r.id)
    FROM control_center.roles r
    ORDER BY NOT r.is_super, r.name;
END;
$$;

CREATE FUNCTION control_center.permission_list() RETURNS TABLE(code text, area text, description text)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM control_center.require('CC_ROLE_VIEW');
    RETURN QUERY SELECT p.code, p.area, p.description FROM control_center.permissions p ORDER BY p.area, p.code;
END;
$$;

-- For the functions below only: an event is written by the change it describes, in the same step.
CREATE FUNCTION control_center.record_event(p_action text, p_type text, p_id text, p_previous jsonb, p_new jsonb, p_reason text, p_ip text, p_correlation text) RETURNS void
    LANGUAGE sql SECURITY DEFINER SET search_path TO 'public'
    AS $$
    INSERT INTO control_center.audit_events
        (actor_id, action, entity_type, entity_id, previous_state, new_state, reason, ip_address, correlation_id)
    VALUES (current_app_user_id(), p_action, p_type, p_id, p_previous, p_new, p_reason, p_ip, p_correlation);
$$;

CREATE FUNCTION control_center.role_state(p_id uuid) RETURNS jsonb
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT jsonb_build_object('code', r.code, 'name', r.name, 'description', r.description, 'active', r.active,
        'permissions', ARRAY(SELECT permission_code FROM control_center.role_permissions
                             WHERE role_id = r.id ORDER BY permission_code))
    FROM control_center.roles r WHERE r.id = p_id;
$$;

CREATE FUNCTION control_center.role_create(p_code text, p_name text, p_description text, p_permissions text[], p_reason text, p_ip text, p_correlation text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    role uuid;
BEGIN
    PERFORM control_center.require('CC_ROLE_MANAGE');
    PERFORM control_center.lock_access();
    PERFORM control_center.require('CC_ROLE_MANAGE');
    IF EXISTS (SELECT 1 FROM unnest(p_permissions) c WHERE c NOT IN (SELECT code FROM control_center.permissions)) THEN
        RETURN 'UNKNOWN_PERMISSION';
    END IF;
    IF NOT control_center.covers(current_app_user_id(), p_permissions) THEN
        RETURN 'BEYOND_YOURS';
    END IF;
    IF EXISTS (SELECT 1 FROM control_center.roles WHERE code = p_code OR lower(name) = lower(p_name)) THEN
        RETURN 'DUPLICATE';
    END IF;
    INSERT INTO control_center.roles (code, name, description) VALUES (p_code, p_name, p_description) RETURNING id INTO role;
    INSERT INTO control_center.role_permissions SELECT DISTINCT role, c FROM unnest(p_permissions) c;
    PERFORM control_center.record_event('ROLE_CREATED', 'Role', role::text, NULL, control_center.role_state(role),
                                        p_reason, p_ip, p_correlation);
    RETURN role::text;
END;
$$;

CREATE FUNCTION control_center.role_change(p_id uuid, p_version bigint, p_name text, p_description text, p_active boolean, p_permissions text[], p_reason text, p_ip text, p_correlation text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    role control_center.roles%ROWTYPE;
    was text[];
    previous jsonb;
BEGIN
    PERFORM control_center.require('CC_ROLE_MANAGE');
    PERFORM control_center.lock_access();
    PERFORM control_center.require('CC_ROLE_MANAGE');
    SELECT * INTO role FROM control_center.roles WHERE id = p_id FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF role.is_super THEN
        RETURN 'PROTECTED';
    END IF;
    IF role.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    IF EXISTS (SELECT 1 FROM control_center.employees e
               JOIN control_center.employee_roles er ON er.employee_id = e.id AND er.ended_at IS NULL
               WHERE e.user_id = current_app_user_id() AND er.role_id = p_id) THEN
        RETURN 'OWN_ROLES';
    END IF;
    IF EXISTS (SELECT 1 FROM unnest(p_permissions) c WHERE c NOT IN (SELECT code FROM control_center.permissions)) THEN
        RETURN 'UNKNOWN_PERMISSION';
    END IF;
    was := ARRAY(SELECT permission_code FROM control_center.role_permissions WHERE role_id = p_id);
    IF NOT control_center.covers(current_app_user_id(), was || p_permissions) THEN
        RETURN 'BEYOND_YOURS';
    END IF;
    IF EXISTS (SELECT 1 FROM control_center.roles WHERE id <> p_id AND lower(name) = lower(p_name)) THEN
        RETURN 'DUPLICATE';
    END IF;
    previous := control_center.role_state(p_id);
    UPDATE control_center.roles SET name = p_name, description = p_description, active = p_active,
        updated_at = now(), version = version + 1 WHERE id = p_id;
    DELETE FROM control_center.role_permissions WHERE role_id = p_id AND NOT permission_code = ANY (p_permissions);
    INSERT INTO control_center.role_permissions SELECT DISTINCT p_id, c FROM unnest(p_permissions) c ON CONFLICT DO NOTHING;
    PERFORM control_center.record_event('ROLE_CHANGED', 'Role', p_id::text, previous, control_center.role_state(p_id),
                                        p_reason, p_ip, p_correlation);
    RETURN 'OK';
END;
$$;

CREATE FUNCTION control_center.audit_page(p_limit integer, p_offset integer) RETURNS TABLE(id uuid, occurred_at timestamp with time zone, actor text, action text, entity_type text, entity_id text, previous_state text, new_state text, reason text, ip_address text, correlation_id text, total bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM control_center.require('PLATFORM_AUDIT_VIEW');
    RETURN QUERY
    SELECT a.id, a.occurred_at, u.email, a.action, a.entity_type, a.entity_id, a.previous_state::text,
           a.new_state::text, a.reason, a.ip_address, a.correlation_id, count(*) OVER ()
    FROM control_center.audit_events a LEFT JOIN users u ON u.id = a.actor_id
    ORDER BY a.occurred_at DESC, a.id DESC LIMIT p_limit OFFSET p_offset;
END;
$$;

-- New functions are open to everyone until this. The application gets only what it calls, so it can neither ask
-- about another person nor write an event or a role past the checks.
REVOKE ALL ON ALL FUNCTIONS IN SCHEMA control_center FROM PUBLIC;
GRANT EXECUTE ON FUNCTION control_center.my_permissions(), control_center.roles_of(uuid), control_center.role_list(), control_center.permission_list(),
    control_center.role_create(text, text, text, text[], text, text, text),
    control_center.role_change(uuid, bigint, text, text, boolean, text[], text, text, text),
    control_center.audit_page(integer, integer) TO ${approle};
REVOKE ALL ON FUNCTION platform_operators(), platform_open_invitations(), platform_operator_add(text, text),
    platform_operator_change(uuid, text[], boolean), platform_invite(uuid, text, text, text),
    platform_invitation_renew(uuid, text), platform_invitation_by_hash(text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION platform_operators(), platform_open_invitations(), platform_operator_add(text, text),
    platform_operator_change(uuid, text[], boolean), platform_invite(uuid, text, text, text),
    platform_invitation_renew(uuid, text), platform_invitation_by_hash(text) TO ${approle};
