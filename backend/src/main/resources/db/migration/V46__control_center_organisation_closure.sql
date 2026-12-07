-- Slice 6a: closing an organisation, exporting all it holds, and erasing it 90 days after closing.
--
-- Closing waits for a second Super Admin (the 5d hold), locks every member out as a suspension does, cancels the
-- subscription and ends support access. Until it is erased it can be reopened. On day 90 a job erases everything the
-- organisation holds except its billing records (invoices, credit notes, payments, refunds, gateway orders and the
-- subscription they belong to), which tax law keeps; members who belong nowhere else are anonymised.

ALTER TABLE tenants DROP CONSTRAINT ck_tenants_status;
ALTER TABLE tenants
    ADD CONSTRAINT ck_tenants_status CHECK (status IN ('ACTIVE', 'SUSPENDED', 'CLOSED')),
    ADD COLUMN closed_at timestamp with time zone,
    ADD COLUMN closure_reason text,
    ADD COLUMN erase_after timestamp with time zone,
    ADD COLUMN erased_at timestamp with time zone,
    ADD CONSTRAINT ck_tenants_closed CHECK ((status = 'CLOSED') = (closed_at IS NOT NULL AND erase_after IS NOT NULL
                                                                   AND closure_reason IS NOT NULL)),
    ADD CONSTRAINT ck_tenants_erased CHECK (erased_at IS NULL OR status = 'CLOSED'),
    ADD CONSTRAINT ck_tenants_closure_reason CHECK (closure_reason IS NULL OR char_length(closure_reason) BETWEEN 1 AND 500);
CREATE INDEX ix_tenants_erase_after ON tenants (erase_after) WHERE status = 'CLOSED' AND erased_at IS NULL;

-- Which organisation the current transaction is exporting or erasing. A row, not a setting, so that nothing but the
-- functions below, which own this table, can name one.
CREATE TABLE control_center.organisation_data_scope (
    transaction_id text PRIMARY KEY,
    organisation_id uuid NOT NULL
);
ALTER TABLE control_center.organisation_data_scope ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON control_center.organisation_data_scope FROM ${approle};

CREATE FUNCTION control_center.organisation_data() RETURNS uuid
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT organisation_id FROM control_center.organisation_data_scope
    WHERE transaction_id = txid_current_if_assigned()::text;
$$;

CREATE FUNCTION control_center.organisation_data_open(p_tenant uuid) RETURNS void
    LANGUAGE sql SECURITY DEFINER SET search_path TO 'public'
    AS $$
    INSERT INTO control_center.organisation_data_scope (transaction_id, organisation_id)
    VALUES (txid_current()::text, p_tenant)
    ON CONFLICT (transaction_id) DO UPDATE SET organisation_id = EXCLUDED.organisation_id;
$$;

CREATE FUNCTION control_center.organisation_data_close() RETURNS void
    LANGUAGE sql SECURITY DEFINER SET search_path TO 'public'
    AS $$
    DELETE FROM control_center.organisation_data_scope WHERE transaction_id = txid_current()::text;
$$;

-- While one organisation is in scope, the functions below (running as the owner of these tables) reach all of its
-- rows and only its rows. Row security still holds for everyone else, and for the owner at any other time.
DO $$
DECLARE
    item text;
BEGIN
    FOR item IN
        SELECT c.table_name FROM information_schema.columns c
        JOIN information_schema.tables t ON t.table_schema = c.table_schema AND t.table_name = c.table_name
        WHERE c.table_schema = 'public' AND c.column_name = 'tenant_id' AND t.table_type = 'BASE TABLE'
    LOOP
        EXECUTE format('CREATE POLICY organisation_data ON %I TO %I USING (tenant_id = (SELECT control_center.organisation_data())) '
                       'WITH CHECK (tenant_id = (SELECT control_center.organisation_data()))', item, '${flyway:user}');
    END LOOP;
END;
$$;
CREATE POLICY organisation_data ON role_permissions TO "${flyway:user}"
    USING (role_id IN (SELECT r.id FROM roles r WHERE r.tenant_id = (SELECT control_center.organisation_data())));

-- Records kept as history refuse to be deleted, except in erasing the whole organisation they belong to. Every
-- function a delete fires on an organisation's tables lets that through; a test keeps later ones doing the same.
DO $$
DECLARE
    item regprocedure;
    definition text;
    changed text;
BEGIN
    FOR item IN
        SELECT DISTINCT t.tgfoid::regprocedure
        FROM pg_trigger t
        JOIN pg_class c ON c.oid = t.tgrelid
        JOIN pg_namespace n ON n.oid = c.relnamespace
        WHERE n.nspname = 'public' AND NOT t.tgisinternal AND (t.tgtype & 8) <> 0
          AND EXISTS (SELECT 1 FROM information_schema.columns x
                      WHERE x.table_schema = 'public' AND x.table_name = c.relname AND x.column_name = 'tenant_id')
    LOOP
        definition := pg_get_functiondef(item);
        changed := regexp_replace(definition, E'\nBEGIN\n',
            -- Nested, so that nobody but the owner, deleting, ever reaches the function, which only the owner may run.
            E'\nBEGIN\n    IF TG_OP = ''DELETE'' AND current_user = ''${flyway:user}'' THEN\n'
            || E'        IF control_center.organisation_data() IS NOT NULL THEN\n            RETURN OLD;\n'
            || E'        END IF;\n    END IF;\n');
        IF changed = definition THEN
            RAISE EXCEPTION 'could not let erasure through %', item;
        END IF;
        EXECUTE changed;
    END LOOP;
END;
$$;

-- Records that refer to each other, such as an audit finding and the non-conformance raised from it, cannot be
-- erased one before the other: those references are checked at the end of erasing instead. Everywhere else they are
-- checked at once, as before.
DO $$
DECLARE
    item record;
BEGIN
    FOR item IN
        WITH RECURSIVE edges AS (
            SELECT oid, conname, conrelid AS src, confrelid AS dst FROM pg_constraint
            WHERE contype = 'f' AND connamespace = 'public'::regnamespace AND conrelid <> confrelid),
        reach(src, dst) AS (
            SELECT src, dst FROM edges
            UNION SELECT r.src, e.dst FROM reach r JOIN edges e ON e.src = r.dst)
        SELECT e.src::regclass AS tab, e.conname FROM edges e
        JOIN pg_constraint k ON k.oid = e.oid AND NOT k.condeferrable
        WHERE EXISTS (SELECT 1 FROM reach r WHERE r.src = e.dst AND r.dst = e.src)
    LOOP
        EXECUTE format('ALTER TABLE %s ALTER CONSTRAINT %I DEFERRABLE INITIALLY IMMEDIATE', item.tab, item.conname);
    END LOOP;
END;
$$;

-- Only a Super Admin decides on closing an organisation, as on privileged roles.
INSERT INTO control_center.permissions (code, area, description, scopable, privileged) VALUES
    ('CC_ORGANISATION_CLOSE_APPROVE', 'Customers',
     'Approve closing an organisation. Only a Super Admin decides, whichever roles hold it', false, true);
INSERT INTO control_center.approval_rules (code, name, description, approver_permission, approvals_needed, self_approval,
                                           asked_directly) VALUES
    ('ORGANISATION_CLOSURE', 'Closing an organisation',
     'Closing an organisation, which erases its data 90 days later, approved by another Super Admin.',
     'CC_ORGANISATION_CLOSE_APPROVE', 1, false, false);

CREATE FUNCTION control_center.super_decides(p_permission text) RETURNS boolean
    LANGUAGE sql IMMUTABLE
    AS $$
    SELECT p_permission IN ('CC_PRIVILEGED_ROLE_APPROVE', 'CC_ORGANISATION_CLOSE_APPROVE');
$$;

CREATE OR REPLACE FUNCTION control_center.deciders_of(p_request uuid) RETURNS uuid[]
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT array_agg(DISTINCT d.id) FROM (
        SELECT e.id
        FROM control_center.approval_requests q
        JOIN control_center.role_permissions rp ON rp.permission_code = q.approver_permission
        JOIN control_center.roles r ON r.id = rp.role_id AND r.active AND NOT r.is_super
        JOIN control_center.employee_roles er ON er.role_id = r.id AND er.ended_at IS NULL
        JOIN control_center.employees e ON e.id = er.employee_id
        JOIN platform_admins a ON a.user_id = e.user_id AND a.deactivated_at IS NULL
        JOIN control_center.permissions p ON p.code = q.approver_permission
        WHERE q.id = p_request
          AND (er.scope = 'ORGANISATION'
               OR (p.scopable AND er.scope = 'DEPARTMENT' AND e.department_id = q.department_id)
               OR (p.scopable AND er.scope = 'TEAM' AND e.team_id = q.team_id))
          AND (e.id <> q.requested_by OR q.self_approval)
          AND NOT control_center.super_decides(q.approver_permission)
        UNION ALL
        SELECT e.id
        FROM control_center.approval_requests q
        JOIN control_center.employees e ON control_center.is_super(e.user_id)
        JOIN platform_admins a ON a.user_id = e.user_id AND a.deactivated_at IS NULL
        WHERE q.id = p_request AND e.id <> q.requested_by AND control_center.super_decides(q.approver_permission)
    ) d
    WHERE NOT control_center.approval_about(p_request, d.id);
$$;

-- A decision waiting about you is not yours to make.
CREATE OR REPLACE FUNCTION control_center.approval_access(p_request uuid) RETURNS text
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public' SET jit TO off
    AS $$
DECLARE
    request control_center.approval_requests%ROWTYPE;
    me uuid := control_center.my_employee();
    reach record;
BEGIN
    IF me IS NULL OR NOT EXISTS (SELECT 1 FROM platform_admins WHERE user_id = current_app_user_id() AND deactivated_at IS NULL) THEN
        RETURN 'NONE';
    END IF;
    SELECT * INTO request FROM control_center.approval_requests WHERE id = p_request;
    IF NOT FOUND THEN
        RETURN 'NONE';
    END IF;
    reach := control_center.reach_quiet(ARRAY[request.approver_permission]);
    IF control_center.within(reach.everywhere, reach.department, reach.team, request.department_id, request.team_id)
       AND (request.requested_by <> me OR request.self_approval)
       AND NOT control_center.approval_about(p_request, me)
       AND (NOT control_center.super_decides(request.approver_permission) OR control_center.is_super(current_app_user_id())) THEN
        RETURN 'DECIDE';
    END IF;
    IF request.requested_by = me THEN
        RETURN 'ASKED';
    END IF;
    reach := control_center.reach_quiet(ARRAY['CC_APPROVAL_VIEW']);
    IF control_center.within(reach.everywhere, reach.department, reach.team, request.department_id, request.team_id)
       OR EXISTS (SELECT 1 FROM control_center.escalations x WHERE x.request_id = p_request AND x.escalated_to = me)
       OR EXISTS (SELECT 1 FROM control_center.approval_actions a WHERE a.request_id = p_request AND a.actor_id = me) THEN
        RETURN 'VIEW';
    END IF;
    RETURN 'NONE';
END;
$$;

ALTER TABLE control_center.held_actions DROP CONSTRAINT ck_held_actions_kind;
ALTER TABLE control_center.held_actions ADD CONSTRAINT ck_held_actions_kind
    CHECK (kind IN ('CREDIT_NOTE', 'REFUND_PAYMENT', 'PLAN_SAVE', 'ORG_CLOSE'));

CREATE OR REPLACE FUNCTION control_center.held_action_ask(p_kind text, p_tenant uuid, p_subject uuid, p_amount numeric,
        p_payload jsonb, p_summary text, p_reason text, p_ip text, p_correlation text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    rule control_center.approval_rules%ROWTYPE;
    request uuid;
    made uuid;
BEGIN
    PERFORM control_center.require('PLATFORM_BILLING_MANAGE');
    IF p_kind = 'ORG_CLOSE' AND NOT control_center.is_super(current_app_user_id()) THEN
        RETURN 'NOT_SUPER';
    END IF;
    IF EXISTS (SELECT 1 FROM control_center.held_actions WHERE subject_id = p_subject AND status = 'WAITING') THEN
        RETURN 'WAITING';
    END IF;
    SELECT * INTO STRICT rule FROM control_center.approval_rules
    WHERE code = CASE p_kind WHEN 'PLAN_SAVE' THEN 'PLAN_CHANGE' WHEN 'ORG_CLOSE' THEN 'ORGANISATION_CLOSURE'
                    ELSE 'REFUND_ABOVE_LIMIT' END;
    INSERT INTO control_center.approval_requests (rule_id, approver_permission, approvals_needed, self_approval, title,
                                                  details, requested_by)
    VALUES (rule.id, rule.approver_permission, rule.approvals_needed, rule.self_approval, left(p_summary, 200),
            left(NULLIF(btrim(p_reason), ''), 5000), me)
    RETURNING id INTO request;
    INSERT INTO control_center.held_actions (kind, organisation_id, subject_id, amount, payload, summary, requested_by,
                                             request_id)
    VALUES (p_kind, p_tenant, p_subject, p_amount, p_payload, left(p_summary, 200), me, request)
    RETURNING id INTO made;
    PERFORM control_center.record_event('ACTION_HELD', 'HeldAction', made::text, NULL,
        jsonb_build_object('kind', p_kind, 'amount', p_amount, 'summary', p_summary,
                           'approval', (SELECT number FROM control_center.approval_requests WHERE id = request)),
        COALESCE(NULLIF(btrim(p_reason), ''), p_summary), p_ip, p_correlation);
    RETURN 'OK:' || made || ':' || request || ':' || (SELECT number FROM control_center.approval_requests WHERE id = request);
END;
$$;

-- Closes it, for the Super Admin who approved it: members are locked out, the subscription is cancelled, support
-- access ends, and it is erased 90 days on unless reopened.
CREATE FUNCTION control_center.organisation_close(p_tenant uuid, p_reason text, p_ip text, p_correlation text)
    RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    org tenants%ROWTYPE;
BEGIN
    IF NOT control_center.is_super(current_app_user_id()) THEN
        RETURN 'NOT_SUPER';
    END IF;
    IF p_reason IS NULL OR char_length(btrim(p_reason)) NOT BETWEEN 1 AND 500 THEN
        RETURN 'REASON';
    END IF;
    SELECT * INTO org FROM tenants WHERE id = p_tenant FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'UNKNOWN';
    ELSIF org.status = 'CLOSED' THEN
        RETURN 'CLOSED';
    ELSIF EXISTS (SELECT 1 FROM tenant_memberships m JOIN platform_admins a ON a.user_id = m.user_id
                  WHERE m.tenant_id = p_tenant AND m.user_id = current_app_user_id()) THEN
        RETURN 'OWN';
    END IF;
    UPDATE tenants SET status = 'CLOSED', closed_at = now(), closure_reason = btrim(p_reason),
           erase_after = now() + INTERVAL '90 days', updated_at = now(), version = version + 1
    WHERE id = p_tenant;
    PERFORM control_center.organisation_data_open(p_tenant);
    UPDATE subscriptions SET cancelled_at = now() WHERE tenant_id = p_tenant AND cancelled_at IS NULL;
    UPDATE support_access_grants SET revoked_at = now(), revoked_by = current_app_user_id()
    WHERE tenant_id = p_tenant AND revoked_at IS NULL AND expires_at > now();
    PERFORM control_center.organisation_data_close();
    PERFORM control_center.record_event('ORGANISATION_CLOSED', 'Organisation', p_tenant::text,
        jsonb_build_object('status', org.status),
        jsonb_build_object('name', org.name, 'eraseAfter', now() + INTERVAL '90 days'), btrim(p_reason), p_ip,
        p_correlation);
    RETURN 'OK';
END;
$$;

-- Undoes a closing, until the data is erased. A suspended organisation goes back to being suspended; the subscription
-- stays cancelled until the organisation or billing resumes it.
CREATE FUNCTION control_center.organisation_reopen(p_tenant uuid, p_reason text, p_ip text, p_correlation text)
    RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    org tenants%ROWTYPE;
BEGIN
    IF NOT control_center.is_super(current_app_user_id()) THEN
        RETURN 'NOT_SUPER';
    END IF;
    IF p_reason IS NULL OR char_length(btrim(p_reason)) NOT BETWEEN 1 AND 500 THEN
        RETURN 'REASON';
    END IF;
    SELECT * INTO org FROM tenants WHERE id = p_tenant FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'UNKNOWN';
    ELSIF org.status <> 'CLOSED' THEN
        RETURN 'NOT_CLOSED';
    ELSIF org.erased_at IS NOT NULL THEN
        RETURN 'ERASED';
    END IF;
    UPDATE tenants SET status = CASE WHEN suspended_at IS NULL THEN 'ACTIVE' ELSE 'SUSPENDED' END, closed_at = NULL,
           closure_reason = NULL, erase_after = NULL, updated_at = now(), version = version + 1
    WHERE id = p_tenant;
    PERFORM control_center.record_event('ORGANISATION_REOPENED', 'Organisation', p_tenant::text,
        jsonb_build_object('closedAt', org.closed_at, 'closureReason', org.closure_reason),
        jsonb_build_object('name', org.name), btrim(p_reason), p_ip, p_correlation);
    RETURN 'OK';
END;
$$;

-- What an organisation's data is kept in: every table with its tenant_id, but the billing records kept after erasure.
CREATE FUNCTION control_center.organisation_tables(p_kept boolean) RETURNS SETOF text
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT c.table_name::text FROM information_schema.columns c
    JOIN information_schema.tables t ON t.table_schema = c.table_schema AND t.table_name = c.table_name
    WHERE c.table_schema = 'public' AND c.column_name = 'tenant_id' AND t.table_type = 'BASE TABLE'
      AND (p_kept OR c.table_name NOT IN ('subscriptions', 'subscription_invoices', 'credit_notes',
                                           'payment_transactions', 'refunds', 'gateway_orders'))
    ORDER BY 1;
$$;

-- May the caller have all of an organisation's data: its own people with the right to (checked by the application),
-- or a Super Admin.
CREATE FUNCTION control_center.organisation_export_allowed(p_tenant uuid) RETURNS boolean
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT p_tenant = current_tenant_id() OR control_center.is_super(current_app_user_id());
$$;

CREATE FUNCTION control_center.organisation_export_tables() RETURNS SETOF text
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT control_center.organisation_tables(true);
$$;

-- One table's rows, as JSON, without secrets: password and key hashes, tokens and sealed values.
CREATE FUNCTION control_center.organisation_export_rows(p_tenant uuid, p_table text) RETURNS SETOF text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    secrets text[];
BEGIN
    IF NOT control_center.organisation_export_allowed(p_tenant) THEN
        RAISE EXCEPTION 'not allowed' USING ERRCODE = 'insufficient_privilege';
    END IF;
    IF p_table NOT IN (SELECT control_center.organisation_tables(true)) THEN
        RAISE EXCEPTION 'unknown table %', p_table;
    END IF;
    SELECT COALESCE(array_agg(column_name::text), '{}') INTO secrets FROM information_schema.columns
    WHERE table_schema = 'public' AND table_name = p_table
      AND column_name ~ '(secret|password|_hash$|token|sealed|recovery)';
    PERFORM control_center.organisation_data_open(p_tenant);
    RETURN QUERY EXECUTE format('SELECT (to_jsonb(t) - $2)::text FROM %I t WHERE tenant_id = $1', p_table)
        USING p_tenant, secrets;
    PERFORM control_center.organisation_data_close();
END;
$$;

-- The organisation itself and its members, as they are now.
CREATE FUNCTION control_center.organisation_export_profile(p_tenant uuid) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    profile jsonb;
BEGIN
    IF NOT control_center.organisation_export_allowed(p_tenant) THEN
        RAISE EXCEPTION 'not allowed' USING ERRCODE = 'insufficient_privilege';
    END IF;
    PERFORM control_center.organisation_data_open(p_tenant);
    SELECT jsonb_build_object(
        'organisation', (SELECT to_jsonb(t) FROM tenants t WHERE t.id = p_tenant),
        'members', COALESCE((SELECT jsonb_agg(jsonb_build_object('userId', u.id, 'email', u.email,
                                                                 'fullName', u.full_name, 'status', m.status,
                                                                 'joinedAt', m.created_at) ORDER BY m.created_at)
                             FROM tenant_memberships m JOIN users u ON u.id = m.user_id
                             WHERE m.tenant_id = p_tenant), '[]'::jsonb),
        'exportedAt', now())
    INTO profile;
    PERFORM control_center.organisation_data_close();
    RETURN profile::text;
END;
$$;

-- An operator's export is audited here; an organisation's own, in its own audit log.
CREATE FUNCTION control_center.organisation_export_record(p_tenant uuid, p_reason text, p_ip text, p_correlation text)
    RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    IF NOT control_center.is_super(current_app_user_id()) THEN
        RETURN 'NOT_SUPER';
    END IF;
    IF p_reason IS NULL OR char_length(btrim(p_reason)) NOT BETWEEN 1 AND 500 THEN
        RETURN 'REASON';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM tenants WHERE id = p_tenant) THEN
        RETURN 'UNKNOWN';
    END IF;
    PERFORM control_center.record_event('ORGANISATION_EXPORTED', 'Organisation', p_tenant::text, NULL, NULL,
        btrim(p_reason), p_ip, p_correlation);
    RETURN 'OK';
END;
$$;

-- Files the organisation stored: its attachments, which an export includes, and report exports, which only erasure
-- needs.
CREATE FUNCTION control_center.organisation_files(p_tenant uuid)
    RETURNS TABLE(kind text, id uuid, storage_key text, file_name text)
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    IF NOT control_center.organisation_export_allowed(p_tenant)
       AND NOT EXISTS (SELECT 1 FROM tenants WHERE id = p_tenant AND status = 'CLOSED' AND erase_after <= now()) THEN
        RAISE EXCEPTION 'not allowed' USING ERRCODE = 'insufficient_privilege';
    END IF;
    PERFORM control_center.organisation_data_open(p_tenant);
    RETURN QUERY
    SELECT 'ATTACHMENT', a.id, a.storage_key, a.file_name FROM attachments a WHERE a.tenant_id = p_tenant
    UNION ALL
    SELECT 'REPORT_EXPORT', r.id, r.storage_key, NULL FROM report_exports r
    WHERE r.tenant_id = p_tenant AND r.storage_key IS NOT NULL;
    PERFORM control_center.organisation_data_close();
END;
$$;

-- Organisations closed 90 days or more ago, not yet erased.
CREATE FUNCTION control_center.organisation_erase_due() RETURNS SETOF uuid
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT id FROM tenants WHERE status = 'CLOSED' AND erased_at IS NULL AND erase_after <= now() ORDER BY erase_after;
$$;

-- Erases a closed organisation whose 90 days are over, and nothing else. Its billing records stay; so do its name,
-- GSTIN and address, which those records print. Members who belong to no other organisation, and are not the company's
-- own people, are anonymised and signed out everywhere. Returns what was erased, or NULL when it is not due.
CREATE FUNCTION control_center.organisation_erase(p_tenant uuid) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    org tenants%ROWTYPE;
    people uuid[];
    remaining text[];
    item text;
    progress boolean;
    counted bigint;
    total bigint := 0;
    erased jsonb := '{}';
    attempts integer := 0;
    failure text;
BEGIN
    SELECT * INTO org FROM tenants WHERE id = p_tenant FOR UPDATE;
    IF NOT FOUND OR org.status <> 'CLOSED' OR org.erased_at IS NOT NULL OR org.erase_after > now() THEN
        RETURN NULL;
    END IF;
    PERFORM control_center.organisation_data_open(p_tenant);
    SET CONSTRAINTS ALL DEFERRED;
    SELECT COALESCE(array_agg(DISTINCT m.user_id), '{}') INTO people
    FROM tenant_memberships m
    WHERE m.tenant_id = p_tenant
      AND NOT EXISTS (SELECT 1 FROM tenant_memberships o WHERE o.user_id = m.user_id AND o.tenant_id <> p_tenant)
      AND NOT EXISTS (SELECT 1 FROM platform_admins a WHERE a.user_id = m.user_id)
      AND NOT EXISTS (SELECT 1 FROM control_center.employees e WHERE e.user_id = m.user_id);

    DELETE FROM role_permissions WHERE role_id IN (SELECT r.id FROM roles r WHERE r.tenant_id = p_tenant);
    -- Its support tickets go, with what Support kept about them.
    DELETE FROM support_notes WHERE ticket_id IN (SELECT t.id FROM support_tickets t WHERE t.tenant_id = p_tenant);
    DELETE FROM control_center.ticket_activity WHERE ticket_id IN (SELECT t.id FROM support_tickets t WHERE t.tenant_id = p_tenant);
    DELETE FROM control_center.ticket_sla WHERE ticket_id IN (SELECT t.id FROM support_tickets t WHERE t.tenant_id = p_tenant);
    DELETE FROM control_center.ticket_assignments WHERE ticket_id IN (SELECT t.id FROM support_tickets t WHERE t.tenant_id = p_tenant);
    DELETE FROM control_center.ticket_details WHERE ticket_id IN (SELECT t.id FROM support_tickets t WHERE t.tenant_id = p_tenant);
    -- Children before parents: a table its rows are still referred to waits for the next pass.
    remaining := ARRAY(SELECT control_center.organisation_tables(false));
    LOOP
        attempts := attempts + 1;
        progress := false;
        FOREACH item IN ARRAY remaining LOOP
            BEGIN
                EXECUTE format('DELETE FROM %I WHERE tenant_id = $1', item) USING p_tenant;
                GET DIAGNOSTICS counted = ROW_COUNT;
                remaining := array_remove(remaining, item);
                progress := true;
                total := total + counted;
                IF counted > 0 THEN
                    erased := erased || jsonb_build_object(item, counted);
                END IF;
            EXCEPTION WHEN foreign_key_violation THEN
                failure := SQLERRM;
            END;
        END LOOP;
        EXIT WHEN cardinality(remaining) = 0 OR NOT progress;
    END LOOP;
    IF cardinality(remaining) > 0 THEN
        RAISE EXCEPTION 'could not erase % of organisation %: %', remaining, p_tenant, failure;
    END IF;
    -- References checked at the end are checked now, before anything is kept.
    SET CONSTRAINTS ALL IMMEDIATE;

    IF cardinality(people) > 0 THEN
        DELETE FROM refresh_tokens WHERE user_id = ANY (people);
        DELETE FROM user_second_factors WHERE user_id = ANY (people);
        DELETE FROM user_recovery_codes WHERE user_id = ANY (people);
        DELETE FROM account_tokens WHERE user_id = ANY (people);
        DELETE FROM sign_ins WHERE user_id = ANY (people);
        UPDATE users SET email = 'erased-' || id || '@erased.invalid', full_name = 'Erased member',
               password_hash = '!erased', status = 'DISABLED', email_verified_at = NULL, last_login_at = NULL,
               locked_until = NULL, failed_login_count = 0, sessions_ended_at = now(), updated_at = now(),
               version = version + 1
        WHERE id = ANY (people);
    END IF;
    UPDATE tenants SET erased_at = now(), contact_phone = NULL, updated_at = now(), version = version + 1
    WHERE id = p_tenant;
    PERFORM control_center.organisation_data_close();
    INSERT INTO control_center.audit_events (actor_id, action, entity_type, entity_id, new_state, reason)
    VALUES ('00000000-0000-0000-0000-000000000000', 'ORGANISATION_ERASED', 'Organisation', p_tenant::text,
            jsonb_build_object('name', org.name, 'rows', total, 'tables', erased, 'peopleAnonymised',
                               cardinality(people), 'passes', attempts),
            'Erased 90 days after it was closed');
    RETURN jsonb_build_object('rows', total, 'peopleAnonymised', cardinality(people))::text;
END;
$$;

REVOKE ALL ON ALL FUNCTIONS IN SCHEMA control_center FROM PUBLIC;
GRANT EXECUTE ON FUNCTION
    control_center.organisation_close(uuid, text, text, text),
    control_center.organisation_reopen(uuid, text, text, text),
    control_center.organisation_export_tables(), control_center.organisation_export_rows(uuid, text),
    control_center.organisation_export_profile(uuid), control_center.organisation_export_record(uuid, text, text, text),
    control_center.organisation_files(uuid), control_center.organisation_erase_due(),
    control_center.organisation_erase(uuid)
    TO ${approle};
