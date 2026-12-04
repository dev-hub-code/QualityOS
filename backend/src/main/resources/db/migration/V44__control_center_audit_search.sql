-- Searching the Control Center audit log, and exporting what a search finds. An export needs a reason and the password
-- again, is itself audited, and its file is kept for seven days for whoever made it; the record of it stays.

CREATE TABLE control_center.audit_exports (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    filters jsonb NOT NULL,
    exported_by uuid NOT NULL REFERENCES control_center.employees (id),
    reason text NOT NULL CHECK (btrim(reason) <> ''),
    row_count integer NOT NULL CHECK (row_count >= 0),
    file_name text NOT NULL,
    content bytea,
    created_at timestamp with time zone NOT NULL DEFAULT now(),
    expires_at timestamp with time zone NOT NULL DEFAULT now() + interval '7 days',
    erased_at timestamp with time zone,
    CHECK (content IS NOT NULL OR erased_at IS NOT NULL)
);
CREATE INDEX ix_audit_exports_exported_by ON control_center.audit_exports (exported_by, created_at DESC);
CREATE INDEX ix_audit_exports_due ON control_center.audit_exports (expires_at) WHERE erased_at IS NULL;
ALTER TABLE control_center.audit_exports ENABLE ROW LEVEL SECURITY;

CREATE INDEX ix_audit_events_action ON control_center.audit_events (action, occurred_at DESC);
CREATE INDEX ix_audit_events_entity ON control_center.audit_events (entity_id, occurred_at DESC);
CREATE INDEX ix_audit_events_actor ON control_center.audit_events (actor_id, occurred_at DESC);

-- Who acted, as the log shows it: their email, or "System" for the all-zero actor of a job.
CREATE FUNCTION control_center.audit_actor(p_actor uuid) RETURNS text
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT CASE WHEN p_actor = '00000000-0000-0000-0000-000000000000' THEN 'System'
                ELSE (SELECT email FROM users WHERE id = p_actor) END;
$$;

-- The log, newest first, narrowed by: who acted (part of their email or name, or "system"), the action (its start, so
-- PRIVILEGED_ROLE finds every step), the record (its type, and its id exactly), the department, and the days from and to
-- (inclusive, in India time).
DROP FUNCTION control_center.audit_page(integer, integer);
CREATE FUNCTION control_center.audit_search(p_actor text, p_action text, p_entity_type text, p_entity_id text,
        p_department uuid, p_from date, p_to date, p_limit integer, p_offset integer)
    RETURNS TABLE(id uuid, occurred_at timestamp with time zone, actor text, action text, department text,
        entity_type text, entity_id text, previous_state text, new_state text, reason text, ip_address text,
        correlation_id text, total bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
DECLARE
    who text := lower(NULLIF(btrim(p_actor), ''));
BEGIN
    PERFORM control_center.require('PLATFORM_AUDIT_VIEW');
    RETURN QUERY
    SELECT a.id, a.occurred_at, control_center.audit_actor(a.actor_id), a.action, d.name, a.entity_type, a.entity_id,
           a.previous_state::text, a.new_state::text, a.reason, a.ip_address, a.correlation_id, count(*) OVER ()
    FROM control_center.audit_events a
    LEFT JOIN users u ON u.id = a.actor_id
    LEFT JOIN control_center.departments d ON d.id = a.department_id
    WHERE (who IS NULL
           OR (who = 'system' AND a.actor_id = '00000000-0000-0000-0000-000000000000')
           OR strpos(lower(u.email), who) > 0 OR strpos(lower(COALESCE(u.full_name, '')), who) > 0)
      AND (NULLIF(btrim(p_action), '') IS NULL OR a.action LIKE upper(btrim(p_action)) || '%')
      AND (NULLIF(btrim(p_entity_type), '') IS NULL OR lower(a.entity_type) = lower(btrim(p_entity_type)))
      AND (NULLIF(btrim(p_entity_id), '') IS NULL OR a.entity_id = btrim(p_entity_id))
      AND (p_department IS NULL OR a.department_id = p_department)
      AND (p_from IS NULL OR a.occurred_at >= p_from::timestamp AT TIME ZONE 'Asia/Kolkata')
      AND (p_to IS NULL OR a.occurred_at < (p_to + 1)::timestamp AT TIME ZONE 'Asia/Kolkata')
    ORDER BY a.occurred_at DESC, a.id DESC
    LIMIT p_limit OFFSET p_offset;
END;
$$;

-- Keeps an export's file, and audits it.
CREATE FUNCTION control_center.audit_export_record(p_filters jsonb, p_reason text, p_rows integer, p_file_name text,
        p_content bytea, p_ip text, p_correlation text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    created uuid;
BEGIN
    PERFORM control_center.require('PLATFORM_AUDIT_VIEW');
    IF p_reason IS NULL OR length(btrim(p_reason)) NOT BETWEEN 1 AND 500 THEN
        RETURN 'REASON';
    END IF;
    INSERT INTO control_center.audit_exports (filters, exported_by, reason, row_count, file_name, content)
    VALUES (COALESCE(p_filters, '{}'), me, btrim(p_reason), p_rows, p_file_name, p_content)
    RETURNING id INTO created;
    PERFORM control_center.record_event('AUDIT_EXPORTED', 'AuditExport', created::text, NULL,
        jsonb_build_object('rows', p_rows, 'filters', COALESCE(p_filters, '{}')), btrim(p_reason), p_ip, p_correlation);
    RETURN 'OK:' || created;
END;
$$;

-- One's own exports; a Super Admin sees everyone's.
CREATE FUNCTION control_center.audit_export_list()
    RETURNS TABLE(id uuid, filters text, exported_by text, reason text, row_count integer, file_name text,
        created_at timestamp with time zone, expires_at timestamp with time zone, available boolean, mine boolean)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
DECLARE
    me uuid := control_center.require_employee();
    everyone boolean := control_center.is_super(current_app_user_id());
BEGIN
    PERFORM control_center.require('PLATFORM_AUDIT_VIEW');
    RETURN QUERY
    SELECT x.id, x.filters::text, control_center.employee_name(x.exported_by), x.reason, x.row_count, x.file_name,
           x.created_at, x.expires_at, x.erased_at IS NULL AND x.expires_at > now(), x.exported_by = me
    FROM control_center.audit_exports x
    WHERE everyone OR x.exported_by = me
    ORDER BY x.created_at DESC
    LIMIT 100;
END;
$$;

-- An export's file, only for whoever made it, and only while it is kept.
CREATE FUNCTION control_center.audit_export_file(p_id uuid) RETURNS TABLE(file_name text, content bytea)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
DECLARE
    me uuid := control_center.require_employee();
BEGIN
    PERFORM control_center.require('PLATFORM_AUDIT_VIEW');
    RETURN QUERY
    SELECT x.file_name, x.content FROM control_center.audit_exports x
    WHERE x.id = p_id AND x.exported_by = me AND x.erased_at IS NULL AND x.expires_at > now();
END;
$$;

-- For the daily job, with analytics exports: erases files past their seven days.
CREATE FUNCTION control_center.audit_export_erase_due() RETURNS integer
    LANGUAGE sql SECURITY DEFINER SET search_path TO 'public'
    AS $$
    WITH erased AS (
        UPDATE control_center.audit_exports SET content = NULL, erased_at = now()
        WHERE erased_at IS NULL AND expires_at <= now()
        RETURNING 1)
    SELECT count(*)::integer FROM erased;
$$;

REVOKE ALL ON ALL FUNCTIONS IN SCHEMA control_center FROM PUBLIC;
GRANT EXECUTE ON FUNCTION
    control_center.audit_search(text, text, text, text, uuid, date, date, integer, integer),
    control_center.audit_export_record(jsonb, text, integer, text, bytea, text, text),
    control_center.audit_export_list(), control_center.audit_export_file(uuid),
    control_center.audit_export_erase_due()
    TO ${approle};
