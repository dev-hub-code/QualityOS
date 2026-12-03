-- Sign-in monitoring. See docs/CONTROL_CENTER_PLAN.md, slice 3d-2.
--
-- Every attempt to sign in to any account is recorded with its address and device. Four rules raise an alert for
-- security: an operator signing in from a new address or device, an operator signing in without an authenticator, an
-- account being locked, and one address failing against many accounts. Security acknowledges or dismisses each alert,
-- or makes an incident of it; whoever may sign accounts out ends every session an account holds. Sign-ins are erased
-- after the days security keeps them; alerts stay.

INSERT INTO control_center.permissions (code, area, description, scopable) VALUES
    ('CC_ACCOUNT_SIGN_OUT', 'Security', 'End every session of any account', false);

INSERT INTO control_center.role_permissions (role_id, permission_code)
SELECT r.id, 'CC_ACCOUNT_SIGN_OUT' FROM control_center.roles r WHERE r.code = 'SECURITY_MANAGER'
ON CONFLICT DO NOTHING;

INSERT INTO control_center.notification_types (code, name, description, position) VALUES
    ('SIGN_IN_ALERT', 'A sign-in looks suspicious', 'An operator signs in from somewhere new or without an authenticator, an account is locked, or one address tries many accounts.', 21);

-- Access tokens issued before this are refused, so that signing an account out takes effect at once.
ALTER TABLE users ADD COLUMN sessions_ended_at timestamp with time zone;

-- Every attempt to sign in. Not tenant data: an account signs in before choosing an organisation. The application only
-- adds to it; security reads it through the functions below.
CREATE TABLE sign_ins (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id uuid REFERENCES users (id) ON DELETE CASCADE,
    email text NOT NULL,
    outcome text NOT NULL,
    second_factor boolean DEFAULT false NOT NULL,
    -- This failure locked the account, for an address or everywhere.
    locked_account boolean DEFAULT false NOT NULL,
    address text NOT NULL,
    device text NOT NULL,
    user_agent text,
    occurred_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT ck_sign_ins_outcome CHECK (outcome IN ('SUCCESS', 'WRONG_PASSWORD', 'WRONG_CODE', 'LOCKED', 'DISABLED',
                                                      'UNKNOWN_ACCOUNT')),
    CONSTRAINT ck_sign_ins_account CHECK (outcome = 'UNKNOWN_ACCOUNT' OR user_id IS NOT NULL),
    CONSTRAINT ck_sign_ins_email CHECK (length(email) <= 320),
    CONSTRAINT ck_sign_ins_user_agent CHECK (length(user_agent) <= 500)
);
CREATE INDEX ix_sign_ins_occurred ON sign_ins (occurred_at);
CREATE INDEX ix_sign_ins_user ON sign_ins (user_id, occurred_at);
CREATE INDEX ix_sign_ins_address ON sign_ins (address, occurred_at);
REVOKE ALL ON sign_ins FROM ${approle};
GRANT INSERT ON sign_ins TO ${approle};

CREATE TABLE control_center.sign_in_settings (
    id boolean PRIMARY KEY DEFAULT true,
    retention_days integer DEFAULT 90 NOT NULL,
    stuffing_accounts integer DEFAULT 10 NOT NULL,
    stuffing_minutes integer DEFAULT 15 NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_cc_sign_in_settings_one CHECK (id),
    CONSTRAINT ck_cc_sign_in_settings_retention CHECK (retention_days BETWEEN 7 AND 365),
    CONSTRAINT ck_cc_sign_in_settings_accounts CHECK (stuffing_accounts BETWEEN 3 AND 1000),
    CONSTRAINT ck_cc_sign_in_settings_minutes CHECK (stuffing_minutes BETWEEN 1 AND 1440)
);
INSERT INTO control_center.sign_in_settings DEFAULT VALUES;
ALTER TABLE control_center.sign_in_settings ENABLE ROW LEVEL SECURITY;

CREATE SEQUENCE control_center.sign_in_alert_numbers;

CREATE TABLE control_center.sign_in_alerts (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    number text NOT NULL UNIQUE DEFAULT 'SA-' || lpad(nextval('control_center.sign_in_alert_numbers')::text, 6, '0'),
    rule text NOT NULL,
    user_id uuid REFERENCES users (id) ON DELETE SET NULL,
    email text,
    address text NOT NULL,
    device text,
    detail text NOT NULL,
    status text DEFAULT 'OPEN' NOT NULL,
    note text,
    incident_id uuid REFERENCES control_center.incidents (id),
    decided_by uuid REFERENCES control_center.employees (id),
    decided_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_cc_sign_in_alerts_rule CHECK (rule IN ('NEW_DEVICE', 'NO_SECOND_FACTOR', 'ACCOUNT_LOCKED', 'STUFFING')),
    CONSTRAINT ck_cc_sign_in_alerts_status CHECK (status IN ('OPEN', 'ACKNOWLEDGED', 'DISMISSED', 'ESCALATED')),
    CONSTRAINT ck_cc_sign_in_alerts_decided CHECK (status = 'OPEN' OR decided_at IS NOT NULL),
    -- Nothing is waved away without saying why.
    CONSTRAINT ck_cc_sign_in_alerts_dismissed CHECK (status <> 'DISMISSED' OR note IS NOT NULL),
    CONSTRAINT ck_cc_sign_in_alerts_escalated CHECK (status <> 'ESCALATED' OR incident_id IS NOT NULL)
);
CREATE INDEX ix_cc_sign_in_alerts_status ON control_center.sign_in_alerts (status, created_at);
CREATE INDEX ix_cc_sign_in_alerts_user ON control_center.sign_in_alerts (rule, user_id, created_at);
CREATE INDEX ix_cc_sign_in_alerts_account ON control_center.sign_in_alerts (user_id);
CREATE INDEX ix_cc_sign_in_alerts_incident ON control_center.sign_in_alerts (incident_id);
CREATE INDEX ix_cc_sign_in_alerts_decided_by ON control_center.sign_in_alerts (decided_by);
CREATE INDEX ix_cc_sign_in_alerts_address ON control_center.sign_in_alerts (rule, address, created_at);
ALTER TABLE control_center.sign_in_alerts ENABLE ROW LEVEL SECURITY;

-- Detection ----------------------------------------------------------------------------------------------------------------

CREATE FUNCTION control_center.sign_in_alert_raise(p_rule text, p_sign_in sign_ins, p_detail text) RETURNS void
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    alert control_center.sign_in_alerts%ROWTYPE;
BEGIN
    INSERT INTO control_center.sign_in_alerts (rule, user_id, email, address, device, detail)
    VALUES (p_rule, p_sign_in.user_id, p_sign_in.email, p_sign_in.address, p_sign_in.device, p_detail)
    RETURNING * INTO alert;
    PERFORM control_center.notify(control_center.holders_of('CC_SECURITY_WORK'), NULL, 'SIGN_IN_ALERT',
        alert.number || ': ' || p_detail, 'From ' || p_sign_in.address || ', ' || p_sign_in.device,
        '/platform/security/sign-ins/' || alert.id);
END;
$$;

-- Runs for every sign-in, whoever records it. Each rule raises one open alert at a time for the same account or address.
CREATE FUNCTION control_center.on_sign_in() RETURNS trigger
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    settings control_center.sign_in_settings%ROWTYPE;
    operator boolean;
    new_address boolean;
    new_device boolean;
    accounts integer;
BEGIN
    SELECT * INTO settings FROM control_center.sign_in_settings;
    operator := NEW.user_id IS NOT NULL
        AND EXISTS (SELECT 1 FROM platform_admins a WHERE a.user_id = NEW.user_id AND a.deactivated_at IS NULL);
    IF NEW.outcome = 'SUCCESS' AND operator THEN
        -- An operator's first sign-in on record is where they start from, not a change.
        IF EXISTS (SELECT 1 FROM sign_ins s WHERE s.user_id = NEW.user_id AND s.outcome = 'SUCCESS' AND s.id <> NEW.id) THEN
            new_address := NOT EXISTS (SELECT 1 FROM sign_ins s WHERE s.user_id = NEW.user_id AND s.outcome = 'SUCCESS'
                                       AND s.id <> NEW.id AND s.address = NEW.address);
            new_device := NOT EXISTS (SELECT 1 FROM sign_ins s WHERE s.user_id = NEW.user_id AND s.outcome = 'SUCCESS'
                                      AND s.id <> NEW.id AND s.device = NEW.device);
            IF new_address OR new_device THEN
                PERFORM control_center.sign_in_alert_raise('NEW_DEVICE', NEW, 'Operator ' || NEW.email || ' signed in from '
                    || CASE WHEN new_address AND new_device THEN 'a new address and device'
                            WHEN new_address THEN 'a new address' ELSE 'a new device' END);
            END IF;
        END IF;
        IF NOT NEW.second_factor AND NOT EXISTS (
                SELECT 1 FROM control_center.sign_in_alerts x
                WHERE x.rule = 'NO_SECOND_FACTOR' AND x.user_id = NEW.user_id AND x.status = 'OPEN') THEN
            PERFORM control_center.sign_in_alert_raise('NO_SECOND_FACTOR', NEW,
                'Operator ' || NEW.email || ' signed in without an authenticator');
        END IF;
    END IF;
    IF NEW.locked_account AND NOT EXISTS (
            SELECT 1 FROM control_center.sign_in_alerts x
            WHERE x.rule = 'ACCOUNT_LOCKED' AND x.user_id = NEW.user_id AND x.status = 'OPEN') THEN
        PERFORM control_center.sign_in_alert_raise('ACCOUNT_LOCKED', NEW,
            CASE WHEN operator THEN 'Operator ' ELSE 'Account ' END || NEW.email || ' was locked after wrong attempts');
    END IF;
    IF NEW.outcome <> 'SUCCESS' THEN
        SELECT count(DISTINCT lower(s.email)) INTO accounts FROM sign_ins s
        WHERE s.address = NEW.address AND s.outcome <> 'SUCCESS'
          AND s.occurred_at > now() - make_interval(mins => settings.stuffing_minutes);
        IF accounts >= settings.stuffing_accounts AND NOT EXISTS (
                SELECT 1 FROM control_center.sign_in_alerts x
                WHERE x.rule = 'STUFFING' AND x.address = NEW.address AND x.status = 'OPEN') THEN
            PERFORM control_center.sign_in_alert_raise('STUFFING', NEW, 'One address failed to sign in to ' || accounts
                || ' accounts within ' || settings.stuffing_minutes || ' minutes');
        END IF;
    END IF;
    RETURN NULL;
END;
$$;

CREATE TRIGGER trg_sign_ins_watch AFTER INSERT ON sign_ins FOR EACH ROW EXECUTE FUNCTION control_center.on_sign_in();

-- Reading -------------------------------------------------------------------------------------------------------------------

CREATE FUNCTION control_center.sign_in_page(p_user uuid, p_address text, p_outcome text, p_search text, p_limit integer,
        p_offset integer) RETURNS TABLE(id uuid, user_id uuid, email text, outcome text, second_factor boolean,
        locked_account boolean, address text, device text, operator boolean, occurred_at timestamp with time zone,
        total bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
DECLARE
    needle text := NULLIF(lower(btrim(p_search)), '');
BEGIN
    IF NOT control_center.security_reads() THEN
        RETURN;
    END IF;
    RETURN QUERY
    SELECT s.id, s.user_id, s.email, s.outcome, s.second_factor, s.locked_account, s.address, s.device,
           EXISTS (SELECT 1 FROM platform_admins a WHERE a.user_id = s.user_id AND a.deactivated_at IS NULL),
           s.occurred_at, count(*) OVER ()
    FROM sign_ins s
    WHERE (p_user IS NULL OR s.user_id = p_user)
      AND (p_address IS NULL OR s.address = p_address)
      AND (p_outcome IS NULL OR (p_outcome = 'FAILED' AND s.outcome <> 'SUCCESS') OR s.outcome = p_outcome)
      AND (needle IS NULL OR position(needle IN lower(s.email)) > 0 OR s.address = needle)
    ORDER BY s.occurred_at DESC, s.id
    LIMIT p_limit OFFSET p_offset;
END;
$$;

CREATE FUNCTION control_center.sign_in_alert_rows() RETURNS TABLE(id uuid, number text, rule text, user_id uuid,
        email text, address text, device text, detail text, status text, note text, incident_id uuid,
        incident_number text, decided_by text, decided_at timestamp with time zone, created_at timestamp with time zone,
        version bigint)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT x.id, x.number, x.rule, x.user_id, x.email, x.address, x.device, x.detail, x.status, x.note, x.incident_id,
           i.number, control_center.employee_name(x.decided_by), x.decided_at, x.created_at, x.version
    FROM control_center.sign_in_alerts x LEFT JOIN control_center.incidents i ON i.id = x.incident_id;
$$;

-- OPEN: waiting for security. ALL: every alert.
CREATE FUNCTION control_center.sign_in_alert_page(p_view text, p_limit integer, p_offset integer) RETURNS TABLE(id uuid,
        number text, rule text, user_id uuid, email text, address text, device text, detail text, status text,
        note text, incident_id uuid, incident_number text, decided_by text, decided_at timestamp with time zone,
        created_at timestamp with time zone, version bigint, total bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    IF NOT control_center.security_reads() THEN
        RETURN;
    END IF;
    RETURN QUERY
    SELECT r.*, count(*) OVER () FROM control_center.sign_in_alert_rows() r
    WHERE COALESCE(p_view, 'OPEN') <> 'OPEN' OR r.status = 'OPEN'
    ORDER BY r.created_at DESC, r.id
    LIMIT p_limit OFFSET p_offset;
END;
$$;

CREATE FUNCTION control_center.sign_in_alert_get(p_id uuid) RETURNS TABLE(id uuid, number text, rule text, user_id uuid,
        email text, address text, device text, detail text, status text, note text, incident_id uuid,
        incident_number text, decided_by text, decided_at timestamp with time zone, created_at timestamp with time zone,
        version bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    IF NOT control_center.security_reads() THEN
        RETURN;
    END IF;
    RETURN QUERY SELECT r.* FROM control_center.sign_in_alert_rows() r WHERE r.id = p_id;
END;
$$;

-- What security may know of an account: never anything of an organisation's data, only how many it belongs to.
CREATE FUNCTION control_center.sign_in_account(p_user uuid) RETURNS TABLE(id uuid, email text, status text,
        operator boolean, organisations bigint, second_factor boolean, last_sign_in timestamp with time zone,
        sessions bigint, sessions_ended_at timestamp with time zone)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    IF NOT control_center.security_reads() THEN
        RETURN;
    END IF;
    RETURN QUERY
    SELECT u.id, u.email, u.status,
           EXISTS (SELECT 1 FROM platform_admins a WHERE a.user_id = u.id AND a.deactivated_at IS NULL),
           (SELECT count(*) FROM tenant_memberships m WHERE m.user_id = u.id AND m.status = 'ACTIVE'),
           EXISTS (SELECT 1 FROM user_second_factors f WHERE f.user_id = u.id AND f.confirmed_at IS NOT NULL),
           (SELECT max(s.occurred_at) FROM sign_ins s WHERE s.user_id = u.id AND s.outcome = 'SUCCESS'),
           (SELECT count(*) FROM refresh_tokens t WHERE t.user_id = u.id AND t.revoked_at IS NULL
                AND t.consumed_at IS NULL AND t.expires_at > now()),
           u.sessions_ended_at
    FROM users u WHERE u.id = p_user;
END;
$$;

-- Working alerts ------------------------------------------------------------------------------------------------------------

CREATE FUNCTION control_center.sign_in_alert_decide(p_id uuid, p_version bigint, p_decision text, p_note text)
        RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    alert control_center.sign_in_alerts%ROWTYPE;
BEGIN
    PERFORM control_center.require('CC_SECURITY_WORK');
    SELECT * INTO alert FROM control_center.sign_in_alerts WHERE id = p_id FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF alert.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    IF alert.status <> 'OPEN' THEN
        RETURN 'DECIDED';
    END IF;
    IF p_decision NOT IN ('ACKNOWLEDGED', 'DISMISSED') THEN
        RETURN 'DECISION';
    END IF;
    IF p_decision = 'DISMISSED' AND NULLIF(btrim(p_note), '') IS NULL THEN
        RETURN 'NOTE';
    END IF;
    UPDATE control_center.sign_in_alerts SET status = p_decision, note = NULLIF(btrim(p_note), ''), decided_by = me,
        decided_at = now(), version = version + 1
    WHERE id = p_id;
    RETURN 'OK';
END;
$$;

-- Makes an incident of it, which the whole security team is told of. Answers the incident's id.
CREATE FUNCTION control_center.sign_in_alert_escalate(p_id uuid, p_version bigint, p_severity text, p_note text)
        RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    alert control_center.sign_in_alerts%ROWTYPE;
    outcome text;
BEGIN
    PERFORM control_center.require('CC_SECURITY_WORK');
    SELECT * INTO alert FROM control_center.sign_in_alerts WHERE id = p_id FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF alert.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    IF alert.status <> 'OPEN' THEN
        RETURN 'DECIDED';
    END IF;
    outcome := control_center.incident_report(left('Sign-in alert ' || alert.number || ': ' || alert.detail, 200),
        alert.detail || E'\nAccount: ' || COALESCE(alert.email, 'none') || E'\nFrom: ' || alert.address
            || COALESCE(', ' || alert.device, '')
            || COALESCE(E'\n\n' || NULLIF(btrim(p_note), ''), ''),
        'UNAUTHORISED_ACCESS', p_severity, NULL, alert.created_at);
    IF outcome !~ '^[0-9a-f-]{36}$' THEN
        RETURN outcome;
    END IF;
    UPDATE control_center.sign_in_alerts SET status = 'ESCALATED', incident_id = outcome::uuid,
        note = NULLIF(btrim(p_note), ''), decided_by = me, decided_at = now(), version = version + 1
    WHERE id = p_id;
    RETURN outcome;
END;
$$;

-- Ends every session the account holds: refresh tokens are revoked, and access tokens issued before now are refused.
CREATE FUNCTION control_center.account_sign_out(p_user uuid, p_reason text, p_ip text, p_correlation text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    ended integer;
BEGIN
    PERFORM control_center.require('CC_ACCOUNT_SIGN_OUT');
    IF NULLIF(btrim(p_reason), '') IS NULL THEN
        RETURN 'REASON';
    END IF;
    UPDATE users SET sessions_ended_at = now() WHERE id = p_user;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    UPDATE refresh_tokens SET revoked_at = now(), updated_at = now()
    WHERE user_id = p_user AND revoked_at IS NULL AND consumed_at IS NULL AND expires_at > now();
    GET DIAGNOSTICS ended = ROW_COUNT;
    PERFORM control_center.record_event('ACCOUNT_SIGNED_OUT', 'User', p_user::text, NULL,
        jsonb_build_object('sessions', ended), btrim(p_reason), p_ip, p_correlation);
    RETURN 'OK';
END;
$$;

-- Settings and retention ----------------------------------------------------------------------------------------------------

CREATE FUNCTION control_center.sign_in_settings_get() RETURNS TABLE(retention_days integer, stuffing_accounts integer,
        stuffing_minutes integer, version bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    IF NOT control_center.security_reads() THEN
        RETURN;
    END IF;
    RETURN QUERY SELECT s.retention_days, s.stuffing_accounts, s.stuffing_minutes, s.version
    FROM control_center.sign_in_settings s;
END;
$$;

CREATE FUNCTION control_center.sign_in_settings_save(p_version bigint, p_retention integer, p_accounts integer,
        p_minutes integer, p_reason text, p_ip text, p_correlation text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    old control_center.sign_in_settings%ROWTYPE;
BEGIN
    PERFORM control_center.require('CC_SECURITY_POLICY_MANAGE');
    SELECT * INTO old FROM control_center.sign_in_settings FOR UPDATE;
    IF old.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    IF p_retention IS NULL OR p_retention NOT BETWEEN 7 AND 365 THEN
        RETURN 'RETENTION';
    END IF;
    IF p_accounts IS NULL OR p_accounts NOT BETWEEN 3 AND 1000 THEN
        RETURN 'ACCOUNTS';
    END IF;
    IF p_minutes IS NULL OR p_minutes NOT BETWEEN 1 AND 1440 THEN
        RETURN 'MINUTES';
    END IF;
    IF NULLIF(btrim(p_reason), '') IS NULL THEN
        RETURN 'REASON';
    END IF;
    UPDATE control_center.sign_in_settings SET retention_days = p_retention, stuffing_accounts = p_accounts,
        stuffing_minutes = p_minutes, version = version + 1, updated_at = now();
    PERFORM control_center.record_event('SIGN_IN_SETTINGS_CHANGED', 'SignInSettings', 'sign-ins',
        jsonb_build_object('retentionDays', old.retention_days, 'stuffingAccounts', old.stuffing_accounts,
                           'stuffingMinutes', old.stuffing_minutes),
        jsonb_build_object('retentionDays', p_retention, 'stuffingAccounts', p_accounts, 'stuffingMinutes', p_minutes),
        btrim(p_reason), p_ip, p_correlation);
    RETURN 'OK';
END;
$$;

-- For the daily job: sign-ins older than security keeps them. Alerts stay.
CREATE FUNCTION control_center.sign_in_erase_due() RETURNS integer
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    erased integer;
BEGIN
    DELETE FROM sign_ins
    WHERE occurred_at < now() - make_interval(days => (SELECT retention_days FROM control_center.sign_in_settings));
    GET DIAGNOSTICS erased = ROW_COUNT;
    RETURN erased;
END;
$$;

REVOKE ALL ON ALL FUNCTIONS IN SCHEMA control_center FROM PUBLIC;
GRANT EXECUTE ON FUNCTION
    control_center.sign_in_page(uuid, text, text, text, integer, integer),
    control_center.sign_in_alert_page(text, integer, integer), control_center.sign_in_alert_get(uuid),
    control_center.sign_in_account(uuid), control_center.sign_in_alert_decide(uuid, bigint, text, text),
    control_center.sign_in_alert_escalate(uuid, bigint, text, text),
    control_center.account_sign_out(uuid, text, text, text), control_center.sign_in_settings_get(),
    control_center.sign_in_settings_save(bigint, integer, integer, integer, text, text, text),
    control_center.sign_in_erase_due()
TO ${approle};
