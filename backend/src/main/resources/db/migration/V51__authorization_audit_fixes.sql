-- Found by the authorization matrix (AuthorizationMatrixIT, docs/AUTHORIZATION_MATRIX.md).
--
-- 1. Three yes-or-no checks answered NULL, not false, when what they compare was missing. After "IF NOT", NULL lets
--    the caller through. None could be reached that way today: an incident always has its reporter, the export
--    always has the caller's organisation, and an HR file read for nobody finds nothing. They now answer false.
-- 2. The list of who may own security work was slow (below).

CREATE OR REPLACE FUNCTION control_center.organisation_export_allowed(p_tenant uuid) RETURNS boolean
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT COALESCE(p_tenant = current_tenant_id(), false) OR control_center.is_super(current_app_user_id());
$$;

CREATE OR REPLACE FUNCTION control_center.incident_visible(p_reporter uuid) RETURNS boolean
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT control_center.security_reads() OR COALESCE(p_reporter = control_center.my_employee(), false);
$$;

CREATE OR REPLACE FUNCTION control_center.hr_file_readable(p_employee uuid) RETURNS boolean
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT COALESCE(p_employee = control_center.my_employee(), false) OR control_center.allowed('CC_HR_RECORD_VIEW')
        OR control_center.allowed('CC_HR_RECORD_MANAGE');
$$;

-- The people who may own a security incident or vulnerability were found by asking security_person() of every
-- employee, and each call listed everyone holding CC_SECURITY_WORK again: about two seconds with 1,700 employees,
-- slow enough that saving an incident waited on it. The list is now worked out once per call. Who is on it is
-- unchanged: anyone holding CC_SECURITY_WORK, and every active Super Admin.
CREATE OR REPLACE FUNCTION control_center.security_people() RETURNS TABLE(id uuid, full_name text, me boolean)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
DECLARE
    holders uuid[];
    myself uuid := control_center.my_employee();
BEGIN
    PERFORM control_center.require('CC_SECURITY_WORK');
    holders := COALESCE(control_center.holders_of('CC_SECURITY_WORK'), '{}');
    RETURN QUERY
    SELECT e.id, e.full_name, e.id = myself
    FROM control_center.employees e
    WHERE e.id = ANY (holders)
       OR (e.status <> 'EXITED'
           AND EXISTS (SELECT 1 FROM platform_admins a WHERE a.user_id = e.user_id AND a.deactivated_at IS NULL)
           AND control_center.is_super(e.user_id))
    ORDER BY e.full_name, e.id;
END;
$$;
