-- The assignment ceiling of access rule 3. See docs/CONTROL_CENTER_PLAN.md, "As built in 1c-2".
--
-- A role is privileged when it is Super Admin, when a Super Admin has marked it so, or when it holds a permission that
-- controls access itself. Only a Super Admin gives a privileged role to someone, takes one away, invites someone into
-- one, or deactivates an operator who holds one; an access review still takes one away, so that reviews keep working.
-- Only a Super Admin changes a privileged role, or makes a role privileged by what it is given. Nobody loses access
-- by this: whoever holds a privileged role given by someone other than a Super Admin is listed for a Super Admin to
-- keep or remove.

ALTER TABLE control_center.permissions ADD COLUMN privileged boolean DEFAULT false NOT NULL;
UPDATE control_center.permissions SET privileged = true
WHERE code IN ('CC_ROLE_MANAGE', 'PLATFORM_OPERATOR_MANAGE', 'CC_HR_ROLE_ASSIGN', 'CC_DECISION_RULE_MANAGE',
               'CC_ACCESS_REVIEW_MANAGE', 'CC_ACCOUNT_SIGN_OUT', 'CC_SECURITY_POLICY_MANAGE', 'PLATFORM_BILLING_MANAGE');

-- Marked privileged by a Super Admin, whatever it holds.
ALTER TABLE control_center.roles ADD COLUMN privileged boolean DEFAULT false NOT NULL;

-- A privileged role given by someone other than a Super Admin, waiting for a Super Admin to keep or remove it.
ALTER TABLE control_center.employee_roles
    ADD COLUMN ceiling_flagged_at timestamp with time zone,
    ADD COLUMN ceiling_kept_by uuid,
    ADD COLUMN ceiling_kept_at timestamp with time zone;
CREATE INDEX ix_employee_roles_ceiling ON control_center.employee_roles (ceiling_flagged_at)
    WHERE ceiling_flagged_at IS NOT NULL AND ceiling_kept_at IS NULL AND ended_at IS NULL;

CREATE FUNCTION control_center.role_privileged(p_role uuid) RETURNS boolean
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT EXISTS (SELECT 1 FROM control_center.roles r WHERE r.id = p_role AND (r.is_super OR r.privileged))
        OR EXISTS (SELECT 1 FROM control_center.role_permissions rp
                   JOIN control_center.permissions p ON p.code = rp.permission_code
                   WHERE rp.role_id = p_role AND p.privileged);
$$;

-- What may_grant was: the actor holds everything the role does. An access review takes a role away on this alone.
CREATE FUNCTION control_center.may_grant_within(p_actor uuid, p_role uuid) RETURNS boolean
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT control_center.is_super(p_actor)
        OR (EXISTS (SELECT 1 FROM control_center.roles WHERE id = p_role AND NOT is_super)
            AND control_center.covers(p_actor, ARRAY(SELECT permission_code FROM control_center.role_permissions
                                                     WHERE role_id = p_role)));
$$;

-- Nobody gives or takes away a permission they do not hold, and only a Super Admin a privileged role.
CREATE OR REPLACE FUNCTION control_center.may_grant(p_actor uuid, p_role uuid) RETURNS boolean
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT control_center.is_super(p_actor)
        OR (NOT control_center.role_privileged(p_role) AND control_center.may_grant_within(p_actor, p_role));
$$;

-- Lists for review the open assignments of a role that were not given by a Super Admin. Given by the system (no one)
-- counts as a Super Admin's: those are the first operators and the installation's own.
CREATE FUNCTION control_center.ceiling_flag(p_role uuid) RETURNS integer
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    flagged integer;
BEGIN
    IF NOT control_center.role_privileged(p_role) THEN
        RETURN 0;
    END IF;
    UPDATE control_center.employee_roles er SET ceiling_flagged_at = now()
    WHERE er.role_id = p_role AND er.ended_at IS NULL AND er.ceiling_flagged_at IS NULL AND er.ceiling_kept_at IS NULL
      AND er.granted_by IS NOT NULL AND NOT control_center.is_super(er.granted_by);
    GET DIAGNOSTICS flagged = ROW_COUNT;
    RETURN flagged;
END;
$$;

SELECT control_center.ceiling_flag(r.id) FROM control_center.roles r;

CREATE OR REPLACE FUNCTION control_center.role_state(p_id uuid) RETURNS jsonb
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT jsonb_build_object('code', r.code, 'name', r.name, 'description', r.description, 'active', r.active,
        'privileged', r.privileged,
        'permissions', ARRAY(SELECT permission_code FROM control_center.role_permissions
                             WHERE role_id = r.id ORDER BY permission_code))
    FROM control_center.roles r WHERE r.id = p_id;
$$;

CREATE OR REPLACE FUNCTION control_center.role_create(p_code text, p_name text, p_description text, p_permissions text[], p_reason text, p_ip text, p_correlation text) RETURNS text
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
    IF NOT control_center.is_super(current_app_user_id())
       AND EXISTS (SELECT 1 FROM control_center.permissions WHERE code = ANY (p_permissions) AND privileged) THEN
        RETURN 'PRIVILEGED';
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

CREATE OR REPLACE FUNCTION control_center.role_change(p_id uuid, p_version bigint, p_name text, p_description text, p_active boolean, p_permissions text[], p_reason text, p_ip text, p_correlation text) RETURNS text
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
    -- A privileged role, or one these permissions would make privileged, is a Super Admin's to change.
    IF NOT control_center.is_super(current_app_user_id())
       AND (control_center.role_privileged(p_id)
            OR EXISTS (SELECT 1 FROM control_center.permissions WHERE code = ANY (p_permissions) AND privileged)) THEN
        RETURN 'PRIVILEGED';
    END IF;
    IF EXISTS (SELECT 1 FROM control_center.roles WHERE id <> p_id AND lower(name) = lower(p_name)) THEN
        RETURN 'DUPLICATE';
    END IF;
    previous := control_center.role_state(p_id);
    UPDATE control_center.roles SET name = p_name, description = p_description, active = p_active,
        updated_at = now(), version = version + 1 WHERE id = p_id;
    DELETE FROM control_center.role_permissions WHERE role_id = p_id AND NOT permission_code = ANY (p_permissions);
    INSERT INTO control_center.role_permissions SELECT DISTINCT p_id, c FROM unnest(p_permissions) c ON CONFLICT DO NOTHING;
    PERFORM control_center.ceiling_flag(p_id);
    PERFORM control_center.record_event('ROLE_CHANGED', 'Role', p_id::text, previous, control_center.role_state(p_id),
                                        p_reason, p_ip, p_correlation);
    RETURN 'OK';
END;
$$;

-- A Super Admin marks a role privileged, or no longer; what a role holds can make it privileged anyway.
CREATE FUNCTION control_center.role_privilege_set(p_id uuid, p_version bigint, p_privileged boolean, p_reason text,
        p_ip text, p_correlation text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    role control_center.roles%ROWTYPE;
    previous jsonb;
BEGIN
    IF NOT control_center.is_super(current_app_user_id()) THEN
        RETURN 'NOT_SUPER';
    END IF;
    PERFORM control_center.lock_access();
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
    IF role.privileged = p_privileged THEN
        RETURN 'OK';
    END IF;
    previous := control_center.role_state(p_id);
    UPDATE control_center.roles SET privileged = p_privileged, updated_at = now(), version = version + 1 WHERE id = p_id;
    PERFORM control_center.ceiling_flag(p_id);
    PERFORM control_center.record_event('ROLE_CHANGED', 'Role', p_id::text, previous, control_center.role_state(p_id),
                                        p_reason, p_ip, p_correlation);
    RETURN 'OK';
END;
$$;

DROP FUNCTION control_center.role_list();
CREATE FUNCTION control_center.role_list() RETURNS TABLE(id uuid, code text, name text, description text, is_super boolean, active boolean, version bigint, holders bigint, permissions text[], may_grant boolean, held boolean, privileged boolean, marked_privileged boolean)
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
           control_center.may_grant(current_app_user_id(), r.id),
           EXISTS (SELECT 1 FROM control_center.employees e
                   JOIN control_center.employee_roles er ON er.employee_id = e.id AND er.ended_at IS NULL
                   WHERE e.user_id = current_app_user_id() AND er.role_id = r.id),
           control_center.role_privileged(r.id), r.privileged
    FROM control_center.roles r
    ORDER BY NOT r.is_super, r.name;
END;
$$;

DROP FUNCTION control_center.permission_list();
CREATE FUNCTION control_center.permission_list() RETURNS TABLE(code text, area text, description text, scopable boolean, privileged boolean)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    -- Whoever gives roles has to know which of them can be limited.
    IF NOT control_center.allowed('PLATFORM_OPERATOR_MANAGE') THEN
        PERFORM control_center.require('CC_ROLE_VIEW');
    END IF;
    RETURN QUERY SELECT p.code, p.area, p.description, p.scopable, p.privileged
    FROM control_center.permissions p ORDER BY p.area, p.code;
END;
$$;

-- Privileged roles given by someone other than a Super Admin, waiting to be kept or removed. For Super Admins.
CREATE FUNCTION control_center.ceiling_review_list() RETURNS TABLE(id uuid, employee_id uuid, employee_name text,
        email text, role_code text, role_name text, scope text, granted_by text, granted_at timestamp with time zone,
        flagged_at timestamp with time zone)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    IF NOT control_center.is_super(current_app_user_id()) THEN
        RETURN;
    END IF;
    RETURN QUERY
    SELECT er.id, e.id, e.full_name, u.email, r.code, r.name, er.scope,
           (SELECT COALESCE(NULLIF(btrim(g.full_name), ''), g.email) FROM users g WHERE g.id = er.granted_by),
           er.granted_at, er.ceiling_flagged_at
    FROM control_center.employee_roles er
    JOIN control_center.employees e ON e.id = er.employee_id
    JOIN users u ON u.id = e.user_id
    JOIN control_center.roles r ON r.id = er.role_id
    WHERE er.ceiling_flagged_at IS NOT NULL AND er.ceiling_kept_at IS NULL AND er.ended_at IS NULL
    ORDER BY er.ceiling_flagged_at, e.full_name, r.name;
END;
$$;

-- KEEP or REMOVE a listed assignment. Removing someone's only role is refused: deactivate them instead.
CREATE FUNCTION control_center.ceiling_review_decide(p_assignment uuid, p_decision text, p_reason text, p_ip text,
        p_correlation text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    actor uuid := current_app_user_id();
    assignment control_center.employee_roles%ROWTYPE;
    target uuid;
    role_code text;
BEGIN
    IF NOT control_center.is_super(current_app_user_id()) THEN
        RETURN 'NOT_SUPER';
    END IF;
    PERFORM control_center.lock_access();
    SELECT * INTO assignment FROM control_center.employee_roles WHERE id = p_assignment FOR UPDATE;
    IF NOT FOUND OR assignment.ceiling_flagged_at IS NULL THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF assignment.ended_at IS NOT NULL OR assignment.ceiling_kept_at IS NOT NULL THEN
        RETURN 'DECIDED';
    END IF;
    SELECT user_id INTO target FROM control_center.employees WHERE id = assignment.employee_id;
    IF target = actor THEN
        RETURN 'OWN_ROLES';
    END IF;
    IF NULLIF(btrim(p_reason), '') IS NULL THEN
        RETURN 'REASON';
    END IF;
    SELECT code INTO role_code FROM control_center.roles WHERE id = assignment.role_id;
    IF p_decision = 'KEEP' THEN
        UPDATE control_center.employee_roles SET ceiling_kept_by = actor, ceiling_kept_at = now() WHERE id = p_assignment;
        PERFORM control_center.record_event('PRIVILEGED_ROLE_KEPT', 'Employee', assignment.employee_id::text,
            NULL, jsonb_build_object('role', role_code), btrim(p_reason), p_ip, p_correlation);
    ELSIF p_decision = 'REMOVE' THEN
        IF NOT EXISTS (SELECT 1 FROM control_center.employee_roles
                       WHERE employee_id = assignment.employee_id AND ended_at IS NULL AND id <> p_assignment) THEN
            RETURN 'LAST_ROLE';
        END IF;
        UPDATE control_center.employee_roles SET ended_at = now(), ended_by = actor WHERE id = p_assignment;
        PERFORM control_center.record_event('PRIVILEGED_ROLE_REMOVED', 'Employee', assignment.employee_id::text,
            jsonb_build_object('role', role_code), '{}'::jsonb, btrim(p_reason), p_ip, p_correlation);
    ELSE
        RETURN 'DECISION';
    END IF;
    RETURN 'OK';
END;
$$;

-- Access reviews take a role away on what the reviewer holds, privileged or not.
CREATE OR REPLACE FUNCTION control_center.access_review_items_of(p_review uuid) RETURNS TABLE(id uuid, employee_id uuid,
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
           control_center.may_grant_within(current_app_user_id(), i.role_id)
    FROM control_center.access_review_items i
    JOIN control_center.employees e ON e.id = i.employee_id
    LEFT JOIN control_center.departments d ON d.id = e.department_id
    JOIN control_center.roles ro ON ro.id = i.role_id
    WHERE i.review_id = p_review
    ORDER BY i.decision IS NOT NULL, e.full_name, ro.name;
END;
$$;

CREATE OR REPLACE FUNCTION control_center.access_review_decide(p_item uuid, p_decision text, p_note text, p_ip text,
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
        IF NOT control_center.may_grant_within(current_app_user_id(), item.role_id) THEN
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

REVOKE ALL ON ALL FUNCTIONS IN SCHEMA control_center FROM PUBLIC;
GRANT EXECUTE ON FUNCTION
    control_center.role_list(), control_center.permission_list(),
    control_center.role_privilege_set(uuid, bigint, boolean, text, text, text),
    control_center.ceiling_review_list(), control_center.ceiling_review_decide(uuid, text, text, text, text)
TO ${approle};
