-- The sixteen default roles, and the Control Center's first page. See docs/CONTROL_CENTER_PLAN.md, slice 1c.

-- Four of the old roles become the closest new one, in place: holders, invitations and history keep pointing at the same
-- row, and each keeps exactly the permissions it had, so nobody's access changes. Finance and Audit stay as they are.
DO $rename$
BEGIN
    IF EXISTS (SELECT 1 FROM control_center.roles
               WHERE code IN ('SUPPORT_MANAGER', 'SALES_MANAGER', 'SECURITY_MANAGER', 'SENIOR_DATA_SCIENTIST')
                  OR lower(name) IN ('support manager', 'sales manager', 'security manager', 'senior data scientist')) THEN
        RAISE EXCEPTION 'A role already uses a default role''s code or name. Rename it first.';
    END IF;
END;
$rename$;

UPDATE control_center.roles r SET code = renamed.code, name = renamed.name, description = renamed.description,
    updated_at = now(), version = r.version + 1
FROM (VALUES
    ('SUPPORT_ADMIN', 'SUPPORT_MANAGER', 'Support Manager', 'Customers, usage and tickets, and changes to customers.'),
    ('SALES', 'SALES_MANAGER', 'Sales Manager', 'Reads customers, plans and usage.'),
    ('SECURITY_ADMIN', 'SECURITY_MANAGER', 'Security Manager', 'Operators, roles, the audit log and authenticators.'),
    ('DATA_ANALYST', 'SENIOR_DATA_SCIENTIST', 'Senior Data Scientist', 'Dashboards and totals, and their export.')
) AS renamed (was, code, name, description)
WHERE r.code = renamed.was;

-- A default role is a starting point. It can be copied and changed like any other.
INSERT INTO control_center.roles (code, name, description)
SELECT given.code, given.name, given.description
FROM (VALUES
    ('SUPPORT_ENGINEER', 'Support Engineer', 'Reads customers and usage, and works on tickets.'),
    ('SENIOR_SUPPORT_ENGINEER', 'Senior Support Engineer', 'Reads customers and usage, and works on tickets.'),
    ('SALES_EXECUTIVE', 'Sales Executive', 'Reads customers and plans.'),
    ('SENIOR_SALES_EXECUTIVE', 'Senior Sales Executive', 'Reads customers, plans and usage.'),
    ('HR_MANAGER', 'HR Manager', 'Departments, teams and employees.'),
    ('SENIOR_HR', 'Senior HR', 'Employees, and reads departments and teams.'),
    ('RECRUITING_MANAGER', 'Recruiting Manager', 'Reads departments, teams and employees.'),
    ('RECRUITER', 'Recruiter', 'Reads departments and teams.'),
    ('SECURITY_ENGINEER', 'Security Engineer', 'Reads operators and the audit log.'),
    ('SENIOR_SECURITY_ENGINEER', 'Senior Security Engineer', 'Reads operators, roles and the audit log.'),
    ('DATA_SCIENTIST', 'Data Scientist', 'Reads dashboards and totals.'),
    ('BUSINESS_ADMINISTRATOR', 'Business Administrator', 'Reads customers, billing, usage, settings and the organisation.')
) AS given (code, name, description)
WHERE NOT EXISTS (SELECT 1 FROM control_center.roles r WHERE r.code = given.code OR lower(r.name) = lower(given.name));

INSERT INTO control_center.role_permissions (role_id, permission_code)
SELECT r.id, given.code
FROM (VALUES
    ('SUPPORT_ENGINEER', ARRAY['PLATFORM_CUSTOMER_VIEW', 'PLATFORM_USAGE_VIEW', 'PLATFORM_SUPPORT_VIEW', 'PLATFORM_SUPPORT_WORK']),
    ('SENIOR_SUPPORT_ENGINEER', ARRAY['PLATFORM_CUSTOMER_VIEW', 'PLATFORM_USAGE_VIEW', 'PLATFORM_SUPPORT_VIEW', 'PLATFORM_SUPPORT_WORK']),
    ('SALES_EXECUTIVE', ARRAY['PLATFORM_CUSTOMER_VIEW', 'PLATFORM_PLAN_VIEW']),
    ('SENIOR_SALES_EXECUTIVE', ARRAY['PLATFORM_CUSTOMER_VIEW', 'PLATFORM_PLAN_VIEW', 'PLATFORM_USAGE_VIEW']),
    ('HR_MANAGER', ARRAY['CC_ORG_VIEW', 'CC_ORG_MANAGE', 'CC_EMPLOYEE_VIEW', 'CC_EMPLOYEE_MANAGE']),
    ('SENIOR_HR', ARRAY['CC_ORG_VIEW', 'CC_EMPLOYEE_VIEW', 'CC_EMPLOYEE_MANAGE']),
    ('RECRUITING_MANAGER', ARRAY['CC_ORG_VIEW', 'CC_EMPLOYEE_VIEW']),
    ('RECRUITER', ARRAY['CC_ORG_VIEW']),
    ('SECURITY_ENGINEER', ARRAY['PLATFORM_AUDIT_VIEW']),
    ('SENIOR_SECURITY_ENGINEER', ARRAY['PLATFORM_AUDIT_VIEW', 'CC_ROLE_VIEW']),
    ('DATA_SCIENTIST', ARRAY['PLATFORM_ANALYTICS_VIEW']),
    ('BUSINESS_ADMINISTRATOR', ARRAY['PLATFORM_CUSTOMER_VIEW', 'PLATFORM_PLAN_VIEW', 'PLATFORM_BILLING_VIEW',
                                     'PLATFORM_USAGE_VIEW', 'PLATFORM_ANALYTICS_VIEW', 'PLATFORM_SYSTEM_VIEW', 'CC_ORG_VIEW'])
) AS seeded (role, codes)
JOIN control_center.roles r ON r.code = seeded.role
CROSS JOIN LATERAL unnest(seeded.codes) AS given (code)
-- Only into a role made just now: one an earlier run left in place is someone's to change.
WHERE NOT EXISTS (SELECT 1 FROM control_center.role_permissions rp WHERE rp.role_id = r.id)
ON CONFLICT DO NOTHING;

-- The Control Center's first page, for every operator. Each part is there only for someone who may read what it counts,
-- everywhere: a role held over a department or a team opens none of it. Every figure is counted from records, now.
CREATE FUNCTION control_center.overview() RETURNS jsonb
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public' SET jit TO off
    AS $$
DECLARE
    held text[];
    month_start date := date_trunc('month', control_center.today())::date;
    result jsonb := '{}';
BEGIN
    PERFORM require_platform_admin();
    held := ARRAY(SELECT control_center.user_permissions(current_app_user_id()));

    IF 'PLATFORM_CUSTOMER_VIEW' = ANY (held) THEN
        result := result || jsonb_build_object('customers', (
            SELECT jsonb_build_object(
                'organisations', count(*),
                'active', count(*) FILTER (WHERE x.state = 'ACTIVE'),
                'trials', count(*) FILTER (WHERE x.state = 'TRIAL'),
                'grace', count(*) FILTER (WHERE x.state = 'GRACE'),
                'readOnly', count(*) FILTER (WHERE x.state = 'READ_ONLY'))
            FROM (SELECT platform_state(s.status, s.current_period_ends_at, p.grace_days, now()) AS state
                  FROM subscriptions s JOIN subscription_plans p ON p.id = s.plan_id) x));
    END IF;

    IF 'PLATFORM_BILLING_VIEW' = ANY (held) THEN
        result := result || jsonb_build_object('billing', (
            SELECT jsonb_build_object(
                'unpaidInvoices', count(*),
                'unpaid', COALESCE(sum(total), 0),
                'overdueInvoices', count(*) FILTER (WHERE due_on < control_center.today()))
            FROM subscription_invoices WHERE status = 'ISSUED'));
    END IF;

    IF 'PLATFORM_SUPPORT_VIEW' = ANY (held) THEN
        result := result || jsonb_build_object('support', (
            SELECT jsonb_build_object(
                'open', count(*) FILTER (WHERE status = 'OPEN'),
                'inProgress', count(*) FILTER (WHERE status = 'IN_PROGRESS'),
                'waitingForCustomer', count(*) FILTER (WHERE status = 'WAITING_FOR_CUSTOMER'))
            FROM support_tickets WHERE status NOT IN ('RESOLVED', 'CLOSED')));
    END IF;

    IF 'CC_EMPLOYEE_VIEW' = ANY (held) OR 'CC_EMPLOYEE_MANAGE' = ANY (held) THEN
        result := result || jsonb_build_object('people', (
            SELECT jsonb_build_object(
                'employees', count(*) FILTER (WHERE e.status <> 'EXITED'),
                'onProbation', count(*) FILTER (WHERE e.status = 'PROBATION'),
                'onLeave', count(*) FILTER (WHERE e.status = 'ON_LEAVE'),
                'onNotice', count(*) FILTER (WHERE e.status = 'NOTICE_PERIOD'),
                'unplaced', count(*) FILTER (WHERE e.status <> 'EXITED' AND e.department_id IS NULL),
                'joinedThisMonth', count(*) FILTER (WHERE e.joined_on >= month_start),
                'leftThisMonth', count(*) FILTER (WHERE e.status = 'EXITED' AND e.exited_on >= month_start),
                'departments', (
                    SELECT COALESCE(jsonb_agg(jsonb_build_object('id', d.id, 'name', d.name, 'count', d.n)
                                              ORDER BY d.n DESC, d.name), '[]')
                    FROM (SELECT dep.id, dep.name, count(m.id) AS n
                          FROM control_center.departments dep
                          LEFT JOIN control_center.employees m ON m.department_id = dep.id AND m.status <> 'EXITED'
                          WHERE dep.active GROUP BY dep.id, dep.name) d))
            FROM control_center.employees e));
    END IF;

    IF 'CC_ORG_VIEW' = ANY (held) OR 'CC_ORG_MANAGE' = ANY (held) THEN
        result := result || jsonb_build_object('organisation', jsonb_build_object(
            'departments', (SELECT count(*) FROM control_center.departments WHERE active),
            'departmentsWithoutHead', (SELECT count(*) FROM control_center.departments WHERE active AND head_id IS NULL),
            'teams', (SELECT count(*) FROM control_center.teams WHERE active),
            'teamsWithoutLead', (SELECT count(*) FROM control_center.teams WHERE active AND lead_id IS NULL)));
    END IF;

    IF 'CC_ROLE_VIEW' = ANY (held) THEN
        result := result || jsonb_build_object('access', (
            SELECT jsonb_build_object(
                'roles', count(*) FILTER (WHERE r.active),
                'inactiveRoles', count(*) FILTER (WHERE NOT r.active),
                'unusedRoles', count(*) FILTER (WHERE r.active AND NOT EXISTS (
                    SELECT 1 FROM control_center.employee_roles er
                    JOIN control_center.employees e ON e.id = er.employee_id
                    JOIN platform_admins a ON a.user_id = e.user_id AND a.deactivated_at IS NULL
                    WHERE er.role_id = r.id AND er.ended_at IS NULL)),
                'permissions', (SELECT count(*) FROM control_center.permissions))
            FROM control_center.roles r));
    END IF;

    IF 'PLATFORM_AUDIT_VIEW' = ANY (held) THEN
        result := result || jsonb_build_object('security', jsonb_build_object(
            'operators', (SELECT count(*) FROM platform_admins WHERE deactivated_at IS NULL),
            'withoutAuthenticator', (SELECT count(*) FROM platform_admins a
                                     WHERE a.deactivated_at IS NULL AND NOT EXISTS (
                                         SELECT 1 FROM user_second_factors f
                                         WHERE f.user_id = a.user_id AND f.confirmed_at IS NOT NULL)),
            'openInvitations', (SELECT count(*) FROM platform_invitations
                                WHERE accepted_at IS NULL AND revoked_at IS NULL AND expires_at > now()),
            'changesThisWeek', (SELECT count(*) FROM control_center.audit_events
                                      WHERE occurred_at >= now() - interval '7 days')));
    END IF;
    RETURN result;
END;
$$;

REVOKE ALL ON FUNCTION control_center.overview() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION control_center.overview() TO ${approle};

-- The role list also says which roles the reader holds, so that a screen does not offer a change that would be refused.
DROP FUNCTION control_center.role_list();
CREATE FUNCTION control_center.role_list() RETURNS TABLE(id uuid, code text, name text, description text, is_super boolean, active boolean, version bigint, holders bigint, permissions text[], may_grant boolean, held boolean)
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
                   WHERE e.user_id = current_app_user_id() AND er.role_id = r.id)
    FROM control_center.roles r
    ORDER BY NOT r.is_super, r.name;
END;
$$;
REVOKE ALL ON FUNCTION control_center.role_list() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION control_center.role_list() TO ${approle};
