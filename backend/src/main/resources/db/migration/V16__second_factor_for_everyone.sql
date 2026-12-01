-- The authenticator app was for operators only. Now any user may set one up, with recovery codes for a lost phone.
-- The application's role still has no rights on these tables, and reaches them only through the functions below.
ALTER TABLE platform_second_factors RENAME TO user_second_factors;
ALTER TABLE user_second_factors RENAME CONSTRAINT platform_second_factors_pkey TO user_second_factors_pkey;
ALTER TABLE user_second_factors RENAME CONSTRAINT fk_platform_second_factors_user TO fk_user_second_factors_user;

-- Hashes only. A code is deleted when it is used, and all of them go with the authenticator.
CREATE TABLE user_recovery_codes (
    user_id uuid NOT NULL,
    code_hash text NOT NULL,
    CONSTRAINT user_recovery_codes_pkey PRIMARY KEY (user_id, code_hash),
    CONSTRAINT fk_user_recovery_codes_factor FOREIGN KEY (user_id) REFERENCES user_second_factors(user_id) ON DELETE CASCADE
);

REVOKE ALL ON TABLE user_second_factors, user_recovery_codes FROM ${approle};

DROP FUNCTION platform_second_factor_begin(bytea);
DROP FUNCTION platform_second_factor_confirm(bigint);
DROP FUNCTION platform_second_factor_for_login(uuid);
DROP FUNCTION platform_second_factor_pending();
DROP FUNCTION platform_second_factor_state();
DROP FUNCTION platform_second_factor_use(uuid, bigint);

-- NONE, PENDING (a secret was issued and no code has confirmed it) or ENROLLED, for the current user.
CREATE FUNCTION second_factor_state() RETURNS text
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT COALESCE((SELECT CASE WHEN confirmed_at IS NULL THEN 'PENDING' ELSE 'ENROLLED' END
                     FROM user_second_factors WHERE user_id = current_app_user_id()), 'NONE');
$$;

CREATE FUNCTION second_factor_recovery_codes_left() RETURNS integer
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT count(*)::int FROM user_recovery_codes WHERE user_id = current_app_user_id();
$$;

CREATE FUNCTION second_factor_begin(p_secret bytea) RETURNS void
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    INSERT INTO user_second_factors (user_id, secret) VALUES (current_app_user_id(), p_secret)
    ON CONFLICT (user_id) DO UPDATE SET secret = EXCLUDED.secret, created_at = now(), last_used_step = NULL
    WHERE user_second_factors.confirmed_at IS NULL;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'second factor already enrolled' USING ERRCODE = 'check_violation';
    END IF;
END;
$$;

-- The current user's unconfirmed secret, to check the first code against. Null once enrolled or before starting.
CREATE FUNCTION second_factor_pending() RETURNS bytea
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT secret FROM user_second_factors WHERE user_id = current_app_user_id() AND confirmed_at IS NULL;
$$;

CREATE FUNCTION second_factor_confirm(p_step bigint) RETURNS boolean
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    UPDATE user_second_factors SET confirmed_at = now(), last_used_step = p_step
    WHERE user_id = current_app_user_id() AND confirmed_at IS NULL;
    RETURN FOUND;
END;
$$;

-- Replaces the current user's recovery codes.
CREATE FUNCTION second_factor_set_recovery_codes(p_hashes text[]) RETURNS void
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    DELETE FROM user_recovery_codes WHERE user_id = current_app_user_id();
    INSERT INTO user_recovery_codes (user_id, code_hash)
    SELECT f.user_id, h FROM user_second_factors f, unnest(p_hashes) h
    WHERE f.user_id = current_app_user_id() AND f.confirmed_at IS NOT NULL;
END;
$$;

CREATE FUNCTION second_factor_disable() RETURNS boolean
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    DELETE FROM user_second_factors WHERE user_id = current_app_user_id();
    RETURN FOUND;
END;
$$;

-- The three below also run at sign-in, with no session yet, so the application says who is signing in and sets
-- them as the current user. Nobody else's factor can be read or spent.
CREATE FUNCTION second_factor_secret() RETURNS bytea
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT secret FROM user_second_factors WHERE user_id = current_app_user_id() AND confirmed_at IS NOT NULL;
$$;

-- Spends a code. False when that step, or a later one, was already used, so a code seen once is no use again.
CREATE FUNCTION second_factor_use(p_step bigint) RETURNS boolean
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    UPDATE user_second_factors SET last_used_step = p_step
    WHERE user_id = current_app_user_id() AND confirmed_at IS NOT NULL
      AND (last_used_step IS NULL OR last_used_step < p_step);
    RETURN FOUND;
END;
$$;

CREATE FUNCTION second_factor_use_recovery_code(p_hash text) RETURNS boolean
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    DELETE FROM user_recovery_codes WHERE user_id = current_app_user_id() AND code_hash = p_hash;
    RETURN FOUND;
END;
$$;

-- Which members of the current organisation have an authenticator set up.
CREATE FUNCTION member_second_factors() RETURNS SETOF uuid
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT f.user_id FROM user_second_factors f
    JOIN tenant_memberships m ON m.user_id = f.user_id
    WHERE m.tenant_id = current_tenant_id() AND f.confirmed_at IS NOT NULL
      AND EXISTS (SELECT 1 FROM tenant_memberships me
                  WHERE me.tenant_id = m.tenant_id AND me.user_id = current_app_user_id() AND me.status = 'ACTIVE');
$$;

-- One organisation may not weaken an account that another organisation, or the Control Center, also relies on.
CREATE FUNCTION member_second_factor_reset(p_user uuid) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    IF p_user = current_app_user_id()
       OR NOT EXISTS (SELECT 1 FROM tenant_memberships
                      WHERE tenant_id = current_tenant_id() AND user_id = current_app_user_id() AND status = 'ACTIVE')
       OR NOT EXISTS (SELECT 1 FROM tenant_memberships
                      WHERE tenant_id = current_tenant_id() AND user_id = p_user) THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF EXISTS (SELECT 1 FROM platform_admins WHERE user_id = p_user)
       OR EXISTS (SELECT 1 FROM tenant_memberships WHERE user_id = p_user AND tenant_id <> current_tenant_id()) THEN
        RETURN 'SHARED';
    END IF;
    DELETE FROM user_second_factors WHERE user_id = p_user AND confirmed_at IS NOT NULL;
    RETURN CASE WHEN FOUND THEN 'OK' ELSE 'NONE' END;
END;
$$;

-- For a lost device. A Super Admin takes the factor away, and the operator may set up another.
CREATE OR REPLACE FUNCTION platform_second_factor_reset(p_user uuid) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    PERFORM require_platform_role(ARRAY['SUPER_ADMIN']);
    IF NOT EXISTS (SELECT 1 FROM platform_admins WHERE user_id = p_user) THEN
        RETURN 'NOT_FOUND';
    END IF;
    DELETE FROM user_second_factors WHERE user_id = p_user;
    RETURN 'OK';
END;
$$;

-- For anyone whose own organisation cannot help, such as its only owner. Null when no such account has one.
CREATE FUNCTION platform_account_second_factor_reset(p_email text) RETURNS uuid
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    found_user uuid;
BEGIN
    PERFORM require_platform_role(ARRAY['SUPER_ADMIN']);
    DELETE FROM user_second_factors f USING users u
    WHERE u.id = f.user_id AND u.email = lower(p_email) AND f.confirmed_at IS NOT NULL
      AND f.user_id <> current_app_user_id()
    RETURNING f.user_id INTO found_user;
    RETURN found_user;
END;
$$;

CREATE OR REPLACE FUNCTION platform_operators() RETURNS TABLE(user_id uuid, email text, full_name text, role text, added_at timestamp with time zone, deactivated_at timestamp with time zone, added_by text, last_activity timestamp with time zone, second_factor text)
    LANGUAGE plpgsql STABLE SECURITY DEFINER
    SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM require_platform_role(ARRAY['SUPER_ADMIN', 'READ_ONLY_AUDITOR']);
    RETURN QUERY
    SELECT a.user_id, u.email, u.full_name, a.role, a.created_at, a.deactivated_at, b.email,
           (SELECT max(l.occurred_at) FROM audit_logs l WHERE l.user_id = a.user_id),
           CASE WHEN f.user_id IS NULL THEN 'NONE' WHEN f.confirmed_at IS NULL THEN 'PENDING' ELSE 'ENROLLED' END
    FROM platform_admins a
    JOIN users u ON u.id = a.user_id
    LEFT JOIN users b ON b.id = a.added_by
    LEFT JOIN user_second_factors f ON f.user_id = a.user_id
    ORDER BY a.deactivated_at IS NOT NULL, u.email;
END;
$$;

REVOKE ALL ON FUNCTION second_factor_state(), second_factor_recovery_codes_left(), second_factor_begin(bytea),
    second_factor_pending(), second_factor_confirm(bigint), second_factor_set_recovery_codes(text[]),
    second_factor_disable(), second_factor_secret(), second_factor_use(bigint),
    second_factor_use_recovery_code(text), member_second_factors(), member_second_factor_reset(uuid),
    platform_account_second_factor_reset(text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION second_factor_state(), second_factor_recovery_codes_left(), second_factor_begin(bytea),
    second_factor_pending(), second_factor_confirm(bigint), second_factor_set_recovery_codes(text[]),
    second_factor_disable(), second_factor_secret(), second_factor_use(bigint),
    second_factor_use_recovery_code(text), member_second_factors(), member_second_factor_reset(uuid),
    platform_account_second_factor_reset(text) TO ${approle};
