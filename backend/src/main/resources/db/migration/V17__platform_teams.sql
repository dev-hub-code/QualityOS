-- The platform's own teams. The four roles keep their codes: BILLING_ADMIN is Finance, SUPPORT_ADMIN is Support and
-- READ_ONLY_AUDITOR is Audit. Each team now reads only its own area, and the database holds that line too.
ALTER TABLE platform_admins DROP CONSTRAINT ck_platform_admin_role;
ALTER TABLE platform_admins ADD CONSTRAINT ck_platform_admin_role CHECK (role IN (
    'SUPER_ADMIN', 'BILLING_ADMIN', 'SUPPORT_ADMIN', 'READ_ONLY_AUDITOR', 'SALES', 'SECURITY_ADMIN', 'DATA_ANALYST'));

-- Replaces only the check at the top of each function, and stops if a function does not have the one expected.
DO $migration$
DECLARE
    change record;
    definition text;
    changed text;
BEGIN
    FOR change IN SELECT * FROM (VALUES
        -- Customers: Support, Sales, Finance and Audit.
        ('platform_organisation_page', 'require_platform_admin()', $r$'SUPER_ADMIN', 'SUPPORT_ADMIN', 'SALES', 'BILLING_ADMIN', 'READ_ONLY_AUDITOR'$r$),
        ('platform_trial_summary', 'require_platform_admin()', $r$'SUPER_ADMIN', 'SUPPORT_ADMIN', 'SALES', 'BILLING_ADMIN', 'READ_ONLY_AUDITOR'$r$),
        -- Plans and features: Sales, Finance and Audit.
        ('platform_feature_counts', 'require_platform_admin()', $r$'SUPER_ADMIN', 'SALES', 'BILLING_ADMIN', 'READ_ONLY_AUDITOR'$r$),
        ('platform_feature_organisations', 'require_platform_admin()', $r$'SUPER_ADMIN', 'SALES', 'BILLING_ADMIN', 'READ_ONLY_AUDITOR'$r$),
        ('platform_subscriber_count', 'require_platform_admin()', $r$'SUPER_ADMIN', 'SALES', 'BILLING_ADMIN', 'READ_ONLY_AUDITOR'$r$),
        -- Billing: Finance and Audit.
        ('platform_invoice_page', 'require_platform_admin()', $r$'SUPER_ADMIN', 'BILLING_ADMIN', 'READ_ONLY_AUDITOR'$r$),
        ('platform_payment_page', 'require_platform_admin()', $r$'SUPER_ADMIN', 'BILLING_ADMIN', 'READ_ONLY_AUDITOR'$r$),
        ('platform_unapplied_payments', 'require_platform_admin()', $r$'SUPER_ADMIN', 'BILLING_ADMIN', 'READ_ONLY_AUDITOR'$r$),
        ('platform_notification_page', 'require_platform_admin()', $r$'SUPER_ADMIN', 'BILLING_ADMIN', 'READ_ONLY_AUDITOR'$r$),
        ('platform_reference_used_elsewhere', 'require_platform_admin()', $r$'SUPER_ADMIN', 'BILLING_ADMIN'$r$),
        -- Usage by organisation: Support, Sales and Audit.
        ('platform_usage_page', 'require_platform_admin()', $r$'SUPER_ADMIN', 'SUPPORT_ADMIN', 'SALES', 'READ_ONLY_AUDITOR'$r$),
        ('platform_usage_history', 'require_platform_admin()', $r$'SUPER_ADMIN', 'SUPPORT_ADMIN', 'SALES', 'READ_ONLY_AUDITOR'$r$),
        -- Figures for the platform as a whole: Data analytics and Audit. platform_analytics calls this one.
        ('platform_dashboard', 'require_platform_admin()', $r$'SUPER_ADMIN', 'DATA_ANALYST', 'READ_ONLY_AUDITOR'$r$),
        -- Support's own work: Support and Audit.
        ('platform_announcement_list', 'require_platform_admin()', $r$'SUPER_ADMIN', 'SUPPORT_ADMIN', 'READ_ONLY_AUDITOR'$r$),
        ('platform_email_page', 'require_platform_admin()', $r$'SUPER_ADMIN', 'SUPPORT_ADMIN', 'READ_ONLY_AUDITOR'$r$),
        ('platform_support_errors', 'require_platform_admin()', $r$'SUPER_ADMIN', 'SUPPORT_ADMIN', 'READ_ONLY_AUDITOR'$r$),
        ('platform_support_notes', 'require_platform_admin()', $r$'SUPER_ADMIN', 'SUPPORT_ADMIN', 'READ_ONLY_AUDITOR'$r$),
        ('platform_support_tickets', 'require_platform_admin()', $r$'SUPER_ADMIN', 'SUPPORT_ADMIN', 'READ_ONLY_AUDITOR'$r$),
        ('platform_support_ticket_contact', 'require_platform_admin()', $r$'SUPER_ADMIN', 'SUPPORT_ADMIN', 'READ_ONLY_AUDITOR'$r$),
        -- Operators and the audit log: Security and Audit.
        ('platform_operators', $r$require_platform_role(ARRAY['SUPER_ADMIN', 'READ_ONLY_AUDITOR'])$r$, $r$'SUPER_ADMIN', 'SECURITY_ADMIN', 'READ_ONLY_AUDITOR'$r$),
        ('platform_audit_page', $r$require_platform_role(ARRAY['SUPER_ADMIN', 'READ_ONLY_AUDITOR'])$r$, $r$'SUPER_ADMIN', 'SECURITY_ADMIN', 'READ_ONLY_AUDITOR'$r$)
    ) AS listed (name, was, roles) LOOP
        SELECT pg_get_functiondef(p.oid) INTO STRICT definition
        FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace
        WHERE n.nspname = 'public' AND p.proname = change.name;
        changed := replace(definition, change.was, 'require_platform_role(ARRAY[' || change.roles || '])');
        IF changed = definition THEN
            RAISE EXCEPTION '% does not check %', change.name, change.was;
        END IF;
        EXECUTE changed;
    END LOOP;
END;
$migration$;

-- Security resets a lost authenticator for anyone but a Super Admin, or whoever could reset one could become one.
CREATE FUNCTION may_reset_second_factor(p_user uuid) RETURNS boolean
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    PERFORM require_platform_role(ARRAY['SUPER_ADMIN', 'SECURITY_ADMIN']);
    RETURN EXISTS (SELECT 1 FROM platform_admins WHERE user_id = current_app_user_id() AND role = 'SUPER_ADMIN')
        OR (p_user IS DISTINCT FROM current_app_user_id()
            AND NOT EXISTS (SELECT 1 FROM platform_admins WHERE user_id = p_user AND role = 'SUPER_ADMIN'));
END;
$$;

CREATE OR REPLACE FUNCTION platform_second_factor_reset(p_user uuid) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    IF NOT may_reset_second_factor(p_user) THEN
        RETURN 'REFUSED';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM platform_admins WHERE user_id = p_user) THEN
        RETURN 'NOT_FOUND';
    END IF;
    DELETE FROM user_second_factors WHERE user_id = p_user;
    RETURN 'OK';
END;
$$;

-- Null when no other account with this address has an authenticator that the caller may reset.
CREATE OR REPLACE FUNCTION platform_account_second_factor_reset(p_email text) RETURNS uuid
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    target uuid;
BEGIN
    SELECT id INTO target FROM users WHERE email = lower(p_email);
    IF NOT may_reset_second_factor(target) THEN
        RETURN NULL;
    END IF;
    DELETE FROM user_second_factors
    WHERE user_id = target AND confirmed_at IS NOT NULL AND user_id <> current_app_user_id();
    RETURN CASE WHEN FOUND THEN target END;
END;
$$;

-- For Data analytics, which sees the platform's totals and no organisation's own.
CREATE FUNCTION platform_usage_totals() RETURNS TABLE(organisations bigint, users bigint, facilities bigint, storage_bytes bigint, inspections bigint, attachments bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    PERFORM require_platform_role(ARRAY['SUPER_ADMIN', 'DATA_ANALYST', 'READ_ONLY_AUDITOR']);
    RETURN QUERY
    SELECT count(*), COALESCE(sum(u.users), 0)::bigint, COALESCE(sum(u.facilities), 0)::bigint,
           COALESCE(sum(u.storage_bytes), 0)::bigint, COALESCE(sum(u.inspections), 0)::bigint,
           COALESCE(sum(u.attachments), 0)::bigint
    FROM organisation_usage_now() u;
END;
$$;

REVOKE ALL ON FUNCTION may_reset_second_factor(uuid), platform_usage_totals() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION platform_usage_totals() TO ${approle};
