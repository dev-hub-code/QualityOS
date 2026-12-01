-- Roles inside each of the platform's teams, the HR team, and joining a team by invitation.
ALTER TABLE platform_admins DROP CONSTRAINT ck_platform_admin_role;
ALTER TABLE platform_admins ADD CONSTRAINT ck_platform_admin_role CHECK (role IN (
    'SUPER_ADMIN', 'BILLING_ADMIN', 'SUPPORT_ADMIN', 'READ_ONLY_AUDITOR', 'SALES', 'SECURITY_ADMIN', 'DATA_ANALYST',
    'HR'));

-- Everyone here before this is a manager, so that nobody loses access. Super Admin and Audit have one role only.
ALTER TABLE platform_admins ADD COLUMN level text DEFAULT 'MANAGER' NOT NULL;
ALTER TABLE platform_admins ADD CONSTRAINT ck_platform_admin_level CHECK (
    level = 'MANAGER' OR (level = 'MEMBER' AND role NOT IN ('SUPER_ADMIN', 'READ_ONLY_AUDITOR')));

-- An account signs in to an organisation. Invited team users belong to this one, with no role in it. It has no
-- subscription, so it is the platform's own and counts as no customer.
CREATE FUNCTION platform_staff_tenant() RETURNS uuid
    LANGUAGE sql IMMUTABLE
    AS $$ SELECT '00000000-0000-7000-8000-000000000001'::uuid $$;

SELECT set_config('app.tenant_id', '00000000-0000-7000-8000-000000000001', true);
INSERT INTO tenants (id, name, onboarded_at) VALUES (platform_staff_tenant(), 'Platform team', now());
SELECT set_config('app.tenant_id', '', true);

-- The functions below change a colleague's membership from whichever organisation the Super Admin signed in to.
CREATE POLICY platform_staff ON tenant_memberships FOR UPDATE TO "${flyway:user}"
    USING (tenant_id = platform_staff_tenant()) WITH CHECK (tenant_id = platform_staff_tenant());

CREATE TABLE platform_invitations (
    id uuid PRIMARY KEY,
    email text NOT NULL,
    role text NOT NULL,
    level text NOT NULL,
    token_hash text NOT NULL UNIQUE,
    invited_by uuid NOT NULL REFERENCES users (id),
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    accepted_at timestamp with time zone,
    revoked_at timestamp with time zone
);
CREATE UNIQUE INDEX uq_platform_invitations_open ON platform_invitations (email)
    WHERE accepted_at IS NULL AND revoked_at IS NULL;
CREATE INDEX ix_platform_invitations_invited_by ON platform_invitations (invited_by);
-- Reached only through the functions below.
REVOKE ALL ON TABLE platform_invitations FROM ${approle};

CREATE FUNCTION require_platform_manager(p_roles text[]) RETURNS void
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    PERFORM require_platform_role(p_roles);
    IF NOT EXISTS (SELECT 1 FROM platform_admins WHERE user_id = current_app_user_id() AND level = 'MANAGER') THEN
        RAISE EXCEPTION 'platform manager required' USING ERRCODE = 'insufficient_privilege';
    END IF;
END;
$$;

-- What only a manager may do, where the database is what does it.
DO $migration$
DECLARE
    change record;
    definition text;
    changed text;
BEGIN
    FOR change IN SELECT * FROM (VALUES
        ('platform_announcement_save', $r$require_platform_role(ARRAY['SUPER_ADMIN', 'SUPPORT_ADMIN'])$r$),
        ('may_reset_second_factor', $r$require_platform_role(ARRAY['SUPER_ADMIN', 'SECURITY_ADMIN'])$r$)
    ) AS listed (name, was) LOOP
        SELECT pg_get_functiondef(p.oid) INTO STRICT definition
        FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace
        WHERE n.nspname = 'public' AND p.proname = change.name;
        changed := replace(definition, change.was, replace(change.was, 'require_platform_role', 'require_platform_manager'));
        IF changed = definition THEN
            RAISE EXCEPTION '% does not check %', change.name, change.was;
        END IF;
        EXECUTE changed;
    END LOOP;
END;
$migration$;

-- The platform's own organisations are no customers, here as in every other figure.
CREATE OR REPLACE FUNCTION platform_usage_totals() RETURNS TABLE(organisations bigint, users bigint, facilities bigint, storage_bytes bigint, inspections bigint, attachments bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    PERFORM require_platform_role(ARRAY['SUPER_ADMIN', 'DATA_ANALYST', 'READ_ONLY_AUDITOR']);
    RETURN QUERY
    SELECT count(*), COALESCE(sum(u.users), 0)::bigint, COALESCE(sum(u.facilities), 0)::bigint,
           COALESCE(sum(u.storage_bytes), 0)::bigint, COALESCE(sum(u.inspections), 0)::bigint,
           COALESCE(sum(u.attachments), 0)::bigint
    FROM organisation_usage_now() u
    WHERE EXISTS (SELECT 1 FROM subscriptions s WHERE s.tenant_id = u.tenant_id);
END;
$$;

DROP FUNCTION platform_operators();
CREATE FUNCTION platform_operators() RETURNS TABLE(user_id uuid, email text, full_name text, role text, level text, added_at timestamp with time zone, deactivated_at timestamp with time zone, added_by text, last_activity timestamp with time zone, second_factor text)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM require_platform_role(ARRAY['SUPER_ADMIN', 'SECURITY_ADMIN', 'READ_ONLY_AUDITOR']);
    RETURN QUERY
    SELECT a.user_id, u.email, u.full_name, a.role, a.level, a.created_at, a.deactivated_at, b.email,
           (SELECT max(l.occurred_at) FROM audit_logs l WHERE l.user_id = a.user_id),
           CASE WHEN f.user_id IS NULL THEN 'NONE' WHEN f.confirmed_at IS NULL THEN 'PENDING' ELSE 'ENROLLED' END
    FROM platform_admins a
    JOIN users u ON u.id = a.user_id
    LEFT JOIN users b ON b.id = a.added_by
    LEFT JOIN user_second_factors f ON f.user_id = a.user_id
    ORDER BY a.deactivated_at IS NOT NULL, u.email;
END;
$$;

-- The staff directory: who is in which team, and nothing about how they sign in or what they did.
CREATE FUNCTION platform_staff() RETURNS TABLE(user_id uuid, email text, full_name text, role text, level text, added_at timestamp with time zone, deactivated_at timestamp with time zone)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM require_platform_role(ARRAY['SUPER_ADMIN', 'HR', 'SECURITY_ADMIN', 'READ_ONLY_AUDITOR']);
    RETURN QUERY
    SELECT a.user_id, u.email, u.full_name, a.role, a.level, a.created_at, a.deactivated_at
    FROM platform_admins a JOIN users u ON u.id = a.user_id
    ORDER BY a.deactivated_at IS NOT NULL, u.full_name, u.email;
END;
$$;

CREATE FUNCTION platform_open_invitations() RETURNS TABLE(id uuid, email text, role text, level text, expires_at timestamp with time zone)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM require_platform_role(ARRAY['SUPER_ADMIN', 'HR', 'SECURITY_ADMIN', 'READ_ONLY_AUDITOR']);
    RETURN QUERY SELECT i.id, i.email, i.role, i.level, i.expires_at FROM platform_invitations i
    WHERE i.accepted_at IS NULL AND i.revoked_at IS NULL ORDER BY i.email;
END;
$$;

DROP FUNCTION platform_operator_add(text, text);
CREATE FUNCTION platform_operator_add(p_email text, p_role text, p_level text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    target uuid;
BEGIN
    PERFORM require_platform_role(ARRAY['SUPER_ADMIN']);
    SELECT id INTO target FROM users WHERE email = lower(p_email) AND status = 'ACTIVE';
    IF target IS NULL THEN
        RETURN 'NO_ACCOUNT';
    END IF;
    IF EXISTS (SELECT 1 FROM platform_admins WHERE user_id = target) THEN
        RETURN 'ALREADY_OPERATOR';
    END IF;
    INSERT INTO platform_admins (user_id, role, level, added_by) VALUES (target, p_role, p_level, current_app_user_id());
    -- An invitation left open would be a second, older answer to which team they are in.
    UPDATE platform_invitations SET revoked_at = now()
    WHERE email = lower(p_email) AND accepted_at IS NULL AND revoked_at IS NULL;
    RETURN target::text;
END;
$$;

-- Locks every active SUPER_ADMIN, so that two of them removing each other at once cannot leave none.
DROP FUNCTION platform_operator_change(uuid, text, boolean);
CREATE FUNCTION platform_operator_change(p_user uuid, p_role text, p_level text, p_active boolean) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    current_row platform_admins%ROWTYPE;
    remaining bigint;
BEGIN
    PERFORM require_platform_role(ARRAY['SUPER_ADMIN']);
    PERFORM 1 FROM platform_admins WHERE role = 'SUPER_ADMIN' AND deactivated_at IS NULL ORDER BY user_id FOR UPDATE;
    SELECT * INTO current_row FROM platform_admins WHERE user_id = p_user FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    SELECT count(*) INTO remaining FROM platform_admins
    WHERE role = 'SUPER_ADMIN' AND deactivated_at IS NULL AND user_id <> p_user;
    IF remaining = 0 AND current_row.role = 'SUPER_ADMIN' AND current_row.deactivated_at IS NULL
       AND (NOT p_active OR p_role <> 'SUPER_ADMIN') THEN
        RETURN 'LAST_SUPER_ADMIN';
    END IF;
    UPDATE platform_admins
    SET role = p_role,
        -- Left out, it stays as it was for someone staying in their team, and a newcomer starts as a member.
        level = CASE WHEN p_role IN ('SUPER_ADMIN', 'READ_ONLY_AUDITOR') THEN 'MANAGER'
                     WHEN p_level IS NOT NULL THEN p_level
                     WHEN current_row.role = p_role THEN current_row.level
                     ELSE 'MEMBER' END,
        deactivated_at = CASE WHEN p_active THEN NULL ELSE COALESCE(deactivated_at, now()) END,
        reauthenticated_until = CASE WHEN p_active THEN reauthenticated_until END
    WHERE user_id = p_user;
    -- An invited user has nowhere else to be, so leaving the team ends their session and their sign-in.
    UPDATE tenant_memberships SET status = CASE WHEN p_active THEN 'ACTIVE' ELSE 'INACTIVE' END
    WHERE tenant_id = platform_staff_tenant() AND user_id = p_user;
    RETURN 'OK';
END;
$$;

CREATE FUNCTION platform_invite(p_id uuid, p_email text, p_role text, p_level text, p_hash text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    PERFORM require_platform_role(ARRAY['SUPER_ADMIN']);
    IF EXISTS (SELECT 1 FROM platform_admins a JOIN users u ON u.id = a.user_id WHERE u.email = lower(p_email)) THEN
        RETURN 'ALREADY_OPERATOR';
    END IF;
    UPDATE platform_invitations SET revoked_at = now()
    WHERE email = lower(p_email) AND accepted_at IS NULL AND revoked_at IS NULL AND expires_at <= now();
    IF EXISTS (SELECT 1 FROM platform_invitations
               WHERE email = lower(p_email) AND accepted_at IS NULL AND revoked_at IS NULL) THEN
        RETURN 'ALREADY_INVITED';
    END IF;
    INSERT INTO platform_invitations (id, email, role, level, token_hash, invited_by, expires_at)
    VALUES (p_id, lower(p_email), p_role, p_level, p_hash, current_app_user_id(), now() + interval '7 days');
    RETURN 'OK';
END;
$$;

-- A new link for an open invitation, which replaces the old one. Null when there is none.
CREATE FUNCTION platform_invitation_renew(p_id uuid, p_hash text) RETURNS TABLE(email text, role text, level text)
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM require_platform_role(ARRAY['SUPER_ADMIN']);
    RETURN QUERY UPDATE platform_invitations i
    SET token_hash = p_hash, expires_at = now() + interval '7 days', invited_by = current_app_user_id()
    WHERE i.id = p_id AND i.accepted_at IS NULL AND i.revoked_at IS NULL
    RETURNING i.email, i.role, i.level;
END;
$$;

CREATE FUNCTION platform_invitation_revoke(p_id uuid) RETURNS boolean
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    PERFORM require_platform_role(ARRAY['SUPER_ADMIN']);
    UPDATE platform_invitations SET revoked_at = now() WHERE id = p_id AND accepted_at IS NULL AND revoked_at IS NULL;
    RETURN FOUND;
END;
$$;

-- For whoever holds the link, who is not signed in. It works only while the Super Admin who sent it still is one.
CREATE FUNCTION platform_invitation_by_hash(p_hash text) RETURNS TABLE(id uuid, email text, role text, level text)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT i.id, i.email, i.role, i.level FROM platform_invitations i
    JOIN platform_admins a ON a.user_id = i.invited_by AND a.role = 'SUPER_ADMIN' AND a.deactivated_at IS NULL
    WHERE i.token_hash = p_hash AND i.accepted_at IS NULL AND i.revoked_at IS NULL AND i.expires_at > now();
$$;

-- Puts the current user in the team the invitation names, if it was sent to their address.
CREATE FUNCTION platform_invitation_accept(p_hash text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    invitation platform_invitations%ROWTYPE;
BEGIN
    SELECT * INTO invitation FROM platform_invitations WHERE token_hash = p_hash FOR UPDATE;
    IF NOT EXISTS (SELECT 1 FROM platform_invitation_by_hash(p_hash))
       OR NOT EXISTS (SELECT 1 FROM users WHERE id = current_app_user_id() AND email = invitation.email) THEN
        RETURN 'INVALID';
    END IF;
    IF EXISTS (SELECT 1 FROM platform_admins WHERE user_id = current_app_user_id()) THEN
        RETURN 'ALREADY_OPERATOR';
    END IF;
    INSERT INTO platform_admins (user_id, role, level, added_by)
    VALUES (current_app_user_id(), invitation.role, invitation.level, invitation.invited_by);
    UPDATE platform_invitations SET accepted_at = now() WHERE id = invitation.id;
    RETURN 'OK';
END;
$$;

REVOKE ALL ON FUNCTION require_platform_manager(text[]) FROM PUBLIC;
REVOKE ALL ON FUNCTION platform_operators(), platform_staff(), platform_open_invitations(),
    platform_operator_add(text, text, text), platform_operator_change(uuid, text, text, boolean),
    platform_invite(uuid, text, text, text, text), platform_invitation_renew(uuid, text),
    platform_invitation_revoke(uuid), platform_invitation_by_hash(text), platform_invitation_accept(text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION platform_operators(), platform_staff(), platform_open_invitations(),
    platform_operator_add(text, text, text), platform_operator_change(uuid, text, text, boolean),
    platform_invite(uuid, text, text, text, text), platform_invitation_renew(uuid, text),
    platform_invitation_revoke(uuid), platform_invitation_by_hash(text), platform_invitation_accept(text) TO ${approle};
