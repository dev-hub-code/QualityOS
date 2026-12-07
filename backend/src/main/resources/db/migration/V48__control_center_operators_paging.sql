-- Slice 6c: the Operators page, searched and paged on the server.
--
-- Each operator's last action was found by reading the whole audit log once for every operator: with 1,300 operators
-- and 38,000 entries that took nearly six seconds. An index on who acted and when makes it one short read each.

CREATE INDEX ix_audit_logs_user_time ON audit_logs (user_id, occurred_at DESC);

DROP FUNCTION platform_operators();

-- A page of operators, active first then by email, narrowed by a name or email and by whether they are active; with
-- how many there are in all, and whether whoever asks is a Super Admin.
CREATE FUNCTION platform_operator_page(p_search text, p_state text, p_limit integer, p_offset integer)
    RETURNS TABLE(user_id uuid, email text, full_name text, role_codes text[], role_names text[], role_scopes text[],
                  super_admin boolean, added_at timestamp with time zone, deactivated_at timestamp with time zone,
                  added_by text, last_activity timestamp with time zone, second_factor text, total bigint,
                  viewer_super boolean)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
DECLARE
    pattern text := '%' || replace(replace(replace(COALESCE(trim(p_search), ''), '\', '\\'), '%', '\%'), '_', '\_') || '%';
    viewer boolean;
BEGIN
    PERFORM control_center.require('PLATFORM_AUDIT_VIEW');
    viewer := control_center.is_super(current_app_user_id());
    RETURN QUERY
    WITH chosen AS (
        SELECT a.user_id, u.email, u.full_name, a.created_at, a.deactivated_at, a.added_by, count(*) OVER () AS total
        FROM platform_admins a
        JOIN users u ON u.id = a.user_id
        WHERE (p_search IS NULL OR trim(p_search) = '' OR u.email ILIKE pattern OR u.full_name ILIKE pattern)
          AND (p_state IS NULL OR (p_state = 'ACTIVE') = (a.deactivated_at IS NULL))
        ORDER BY a.deactivated_at IS NOT NULL, u.email
        LIMIT p_limit OFFSET p_offset
    )
    SELECT c.user_id, c.email, c.full_name, COALESCE(held.codes, '{}'), COALESCE(held.names, '{}'),
           COALESCE(held.scopes, '{}'), COALESCE(held.super, false), c.created_at, c.deactivated_at, b.email,
           (SELECT max(l.occurred_at) FROM audit_logs l WHERE l.user_id = c.user_id),
           CASE WHEN f.user_id IS NULL THEN 'NONE' WHEN f.confirmed_at IS NULL THEN 'PENDING' ELSE 'ENROLLED' END,
           c.total, viewer
    FROM chosen c
    LEFT JOIN users b ON b.id = c.added_by
    LEFT JOIN user_second_factors f ON f.user_id = c.user_id
    LEFT JOIN LATERAL (
        SELECT array_agg(r.code ORDER BY r.name) AS codes, array_agg(r.name ORDER BY r.name) AS names,
               array_agg(er.scope ORDER BY r.name) AS scopes, bool_or(r.is_super) AS super
        FROM control_center.employees e
        JOIN control_center.employee_roles er ON er.employee_id = e.id AND er.ended_at IS NULL
        JOIN control_center.roles r ON r.id = er.role_id
        WHERE e.user_id = c.user_id) held ON true
    ORDER BY c.deactivated_at IS NOT NULL, c.email;
END;
$$;

REVOKE ALL ON FUNCTION platform_operator_page(text, text, integer, integer) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION platform_operator_page(text, text, integer, integer) TO ${approle};
