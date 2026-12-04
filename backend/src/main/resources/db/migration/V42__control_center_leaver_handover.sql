-- Handing over a leaver's open work. Whoever manages an employee sees the work still with them (tasks, tickets, leads,
-- deals, vulnerabilities, incidents, openings they hire for, interviews they are to give and escalations waiting on them)
-- and hands each kind to one other person able to do it. An employee cannot leave while any of it is still theirs.

INSERT INTO control_center.notification_types (code, name, description, position)
SELECT 'WORK_HANDED_OVER', 'Work handed over to me', 'Someone who is leaving, or away, had work that is now yours.',
       (SELECT max(position) FROM control_center.notification_types) + 1;

-- The work still with an employee, newest first within each kind.
CREATE FUNCTION control_center.employee_open_work(p_employee uuid)
    RETURNS TABLE(kind text, id uuid, number text, title text, link text, since timestamp with time zone)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT 'TASK', t.id, t.number, t.title, '/platform/tasks/' || t.id, a.assigned_at
    FROM control_center.task_assignments a
    JOIN control_center.tasks t ON t.id = a.task_id
    JOIN control_center.workflow_states s ON s.id = t.state_id AND s.category IN ('OPEN', 'ACTIVE')
    WHERE a.employee_id = p_employee AND a.ended_at IS NULL
    UNION ALL
    SELECT 'TICKET', k.id, d.number, k.subject, '/platform/support/tickets/' || k.id, a.started_at
    FROM control_center.ticket_assignments a
    JOIN support_tickets k ON k.id = a.ticket_id AND k.status NOT IN ('RESOLVED', 'CLOSED')
    LEFT JOIN control_center.ticket_details d ON d.ticket_id = k.id
    WHERE a.employee_id = p_employee AND a.ended_at IS NULL
    UNION ALL
    SELECT 'LEAD', l.id, l.number, l.company, '/platform/sales/leads/' || l.id, l.created_at
    FROM control_center.leads l
    WHERE l.owner_id = p_employee AND l.status IN ('NEW', 'CONTACTED', 'QUALIFIED')
    UNION ALL
    SELECT 'DEAL', o.id, o.number, o.name, '/platform/sales/opportunities/' || o.id, o.created_at
    FROM control_center.opportunities o
    WHERE o.owner_id = p_employee AND o.closed_at IS NULL
    UNION ALL
    SELECT 'VULNERABILITY', v.id, v.number, v.title, '/platform/security/vulnerabilities/' || v.id, v.created_at
    FROM control_center.vulnerabilities v
    WHERE v.owner_id = p_employee AND v.status IN ('OPEN', 'IN_PROGRESS')
    UNION ALL
    SELECT 'INCIDENT', i.id, i.number, i.title, '/platform/security/incidents/' || i.id, i.created_at
    FROM control_center.incidents i
    WHERE i.owner_id = p_employee AND i.status <> 'CLOSED'
    UNION ALL
    SELECT 'OPENING', p.id, p.number, p.title, '/platform/recruitment/' || p.id, p.created_at
    FROM control_center.openings p
    WHERE p.hiring_manager_id = p_employee AND p.status IN ('PENDING_APPROVAL', 'OPEN')
    UNION ALL
    SELECT 'INTERVIEW', v.id, c.number, v.round || ' with ' || COALESCE(c.full_name, c.number),
           '/platform/recruitment/candidates/' || c.id, v.scheduled_at
    FROM control_center.interview_panel p
    JOIN control_center.interviews v ON v.id = p.interview_id AND v.status = 'SCHEDULED'
    JOIN control_center.candidates c ON c.id = v.candidate_id
    WHERE p.employee_id = p_employee AND p.submitted_at IS NULL
    UNION ALL
    SELECT 'ESCALATION', e.id, COALESCE(q.number, t.number, d.number),
           COALESCE(q.title, t.title, k.subject), '/platform/escalations', e.escalated_at
    FROM control_center.escalations e
    LEFT JOIN control_center.approval_requests q ON q.id = e.request_id
    LEFT JOIN control_center.tasks t ON t.id = e.task_id
    LEFT JOIN support_tickets k ON k.id = e.ticket_id
    LEFT JOIN control_center.ticket_details d ON d.ticket_id = e.ticket_id
    WHERE e.escalated_to = p_employee AND e.acknowledged_at IS NULL
    ORDER BY 1, 6 DESC;
$$;

-- What an employee manager sees of someone's open work: nothing for someone beyond their reach.
CREATE FUNCTION control_center.employee_work_of(p_employee uuid)
    RETURNS TABLE(kind text, id uuid, number text, title text, link text, since timestamp with time zone)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    mine record;
BEGIN
    mine := control_center.reach_quiet(ARRAY['CC_EMPLOYEE_MANAGE']);
    IF NOT EXISTS (SELECT 1 FROM control_center.employees e WHERE e.id = p_employee
                   AND control_center.within(mine.everywhere, mine.department, mine.team, e.department_id, e.team_id)) THEN
        RETURN;
    END IF;
    RETURN QUERY SELECT * FROM control_center.employee_open_work(p_employee);
END;
$$;

-- Whether someone may be given work of a kind: still here, able to sign in, and, for desk work, working that desk.
CREATE FUNCTION control_center.may_take_over(p_kind text, p_employee uuid) RETURNS boolean
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT EXISTS (SELECT 1 FROM control_center.employees e
                   JOIN platform_admins a ON a.user_id = e.user_id AND a.deactivated_at IS NULL
                   WHERE e.id = p_employee AND e.status <> 'EXITED')
       AND CASE p_kind
               WHEN 'TICKET' THEN 'PLATFORM_SUPPORT_WORK' IN (SELECT control_center.user_permissions(
                   (SELECT user_id FROM control_center.employees WHERE id = p_employee)))
               WHEN 'LEAD' THEN control_center.sales_person(p_employee)
               WHEN 'DEAL' THEN control_center.sales_person(p_employee)
               WHEN 'VULNERABILITY' THEN control_center.security_person(p_employee)
               WHEN 'INCIDENT' THEN control_center.security_person(p_employee)
               ELSE true
           END;
$$;

-- Hands every open item of one kind from an employee to another. Each item's own history says so, the new holder is
-- told, and the handover is audited.
CREATE FUNCTION control_center.employee_hand_over(p_employee uuid, p_kind text, p_to uuid, p_reason text, p_ip text,
        p_correlation text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    mine record;
    me uuid := control_center.my_employee();
    leaver control_center.employees%ROWTYPE;
    items uuid[];
    item uuid;
    handed integer;
    kind_name text;
BEGIN
    mine := control_center.reach(ARRAY['CC_EMPLOYEE_MANAGE']);
    SELECT * INTO leaver FROM control_center.employees WHERE id = p_employee;
    IF NOT FOUND OR NOT control_center.within(mine.everywhere, mine.department, mine.team, leaver.department_id,
                                              leaver.team_id) THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF p_kind IS NULL OR p_kind NOT IN ('TASK', 'TICKET', 'LEAD', 'DEAL', 'VULNERABILITY', 'INCIDENT', 'OPENING',
                                        'INTERVIEW', 'ESCALATION') THEN
        RETURN 'KIND';
    END IF;
    IF p_to IS NULL OR p_to = p_employee THEN
        RETURN 'SAME';
    END IF;
    IF NOT control_center.may_take_over(p_kind, p_to) THEN
        RETURN 'RECIPIENT';
    END IF;
    IF p_reason IS NULL OR length(btrim(p_reason)) NOT BETWEEN 1 AND 500 THEN
        RETURN 'REASON';
    END IF;
    SELECT array_agg(w.id) INTO items FROM control_center.employee_open_work(p_employee) w WHERE w.kind = p_kind;
    IF items IS NULL THEN
        RETURN 'NOTHING';
    END IF;
    handed := cardinality(items);

    IF p_kind = 'TASK' THEN
        FOREACH item IN ARRAY items LOOP
            DECLARE before jsonb := control_center.task_assignees(item);
            BEGIN
                UPDATE control_center.task_assignments SET ended_at = now(), ended_by = me
                WHERE task_id = item AND employee_id = p_employee AND ended_at IS NULL;
                IF NOT EXISTS (SELECT 1 FROM control_center.task_assignments
                               WHERE task_id = item AND employee_id = p_to AND ended_at IS NULL) THEN
                    INSERT INTO control_center.task_assignments (task_id, employee_id, assigned_by) VALUES (item, p_to, me);
                END IF;
                UPDATE control_center.tasks SET updated_at = now(), version = version + 1 WHERE id = item;
                PERFORM control_center.task_note(item, 'ASSIGNED', jsonb_build_object('assignees', before),
                                                 jsonb_build_object('assignees', control_center.task_assignees(item)));
            END;
        END LOOP;
    ELSIF p_kind = 'TICKET' THEN
        UPDATE control_center.ticket_assignments SET ended_at = now(), ended_by = me
        WHERE ticket_id = ANY (items) AND ended_at IS NULL;
        INSERT INTO control_center.ticket_assignments (ticket_id, employee_id, assigned_by)
        SELECT unnest(items), p_to, me;
        INSERT INTO control_center.ticket_activity (ticket_id, actor_id, kind, detail)
        SELECT unnest(items), me, 'ASSIGNED', jsonb_build_object('from', control_center.employee_name(p_employee),
                                                                  'to', control_center.employee_name(p_to));
        UPDATE support_tickets SET updated_at = now() WHERE id = ANY (items);
    ELSIF p_kind = 'LEAD' THEN
        UPDATE control_center.leads SET owner_id = p_to, updated_at = now(), version = version + 1 WHERE id = ANY (items);
        INSERT INTO control_center.sales_activities (lead_id, kind, body, author_id)
        SELECT unnest(items), 'OWNER', 'Handed over to ' || control_center.employee_name(p_to) || ': ' || btrim(p_reason), me;
    ELSIF p_kind = 'DEAL' THEN
        UPDATE control_center.opportunities SET owner_id = p_to, updated_at = now(), version = version + 1
        WHERE id = ANY (items);
        INSERT INTO control_center.sales_activities (opportunity_id, kind, body, author_id)
        SELECT unnest(items), 'OWNER', 'Handed over to ' || control_center.employee_name(p_to) || ': ' || btrim(p_reason), me;
    ELSIF p_kind = 'VULNERABILITY' THEN
        UPDATE control_center.vulnerabilities SET owner_id = p_to, updated_at = now(), version = version + 1
        WHERE id = ANY (items);
        INSERT INTO control_center.vulnerability_activity (vulnerability_id, body, actor_id)
        SELECT unnest(items), 'Handed over to ' || control_center.employee_name(p_to) || ': ' || btrim(p_reason), me;
    ELSIF p_kind = 'INCIDENT' THEN
        UPDATE control_center.incidents SET owner_id = p_to, updated_at = now(), version = version + 1
        WHERE id = ANY (items);
        INSERT INTO control_center.incident_activity (incident_id, kind, body, actor_id)
        SELECT unnest(items), 'OWNER', 'Handed over to ' || control_center.employee_name(p_to) || ': ' || btrim(p_reason), me;
    ELSIF p_kind = 'OPENING' THEN
        UPDATE control_center.openings SET hiring_manager_id = p_to, updated_at = now(), version = version + 1
        WHERE id = ANY (items);
    ELSIF p_kind = 'INTERVIEW' THEN
        -- They leave the panel; whoever takes over joins it, unless already on it.
        DELETE FROM control_center.interview_panel WHERE interview_id = ANY (items) AND employee_id = p_employee;
        INSERT INTO control_center.interview_panel (interview_id, employee_id)
        SELECT unnest(items), p_to ON CONFLICT DO NOTHING;
        UPDATE control_center.interviews SET version = version + 1 WHERE id = ANY (items);
    ELSIF p_kind = 'ESCALATION' THEN
        UPDATE control_center.escalations SET escalated_to = p_to WHERE id = ANY (items);
    END IF;

    kind_name := lower(replace(p_kind, '_', ' ')) || CASE WHEN handed = 1 THEN '' ELSE 's' END;
    PERFORM control_center.notify(ARRAY[p_to], me, 'WORK_HANDED_OVER',
        format('%s %s handed over to you', handed, kind_name),
        format('From %s: %s', control_center.employee_name(p_employee), btrim(p_reason)),
        '/platform/workspace');
    PERFORM control_center.record_event('WORK_HANDED_OVER', 'EMPLOYEE', p_employee::text, NULL,
        jsonb_build_object('kind', p_kind, 'count', handed, 'to', control_center.employee_name(p_to)),
        btrim(p_reason), p_ip, p_correlation);
    RETURN 'OK';
END;
$$;

-- An employee leaves only once nothing open is theirs.
CREATE OR REPLACE FUNCTION control_center.employee_change(p_id uuid, p_version bigint, p_name text, p_email text, p_designation text, p_department uuid, p_team uuid, p_manager uuid, p_status text, p_effective date, p_reason text, p_ip text, p_correlation text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    mine record;
    was control_center.employees%ROWTYPE;
    saved control_center.employees%ROWTYPE;
    problem text;
    moved boolean;
    new_team boolean;
BEGIN
    PERFORM control_center.reach(ARRAY['CC_EMPLOYEE_MANAGE']);
    PERFORM control_center.lock_access();
    mine := control_center.reach(ARRAY['CC_EMPLOYEE_MANAGE']);
    SELECT * INTO was FROM control_center.employees WHERE id = p_id FOR UPDATE;
    IF NOT FOUND OR NOT control_center.within(mine.everywhere, mine.department, mine.team, was.department_id, was.team_id) THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF p_id = control_center.my_employee() THEN
        RETURN 'OWN_RECORD';
    END IF;
    IF was.version IS DISTINCT FROM p_version THEN
        RETURN 'STALE';
    END IF;
    -- Neither out of their own part of the organisation, nor into another.
    IF NOT control_center.within(mine.everywhere, mine.department, mine.team, p_department, p_team) THEN
        RETURN 'BEYOND_YOURS';
    END IF;
    IF lower(p_email) <> was.work_email THEN
        IF was.user_id IS NOT NULL THEN
            RETURN 'LINKED';
        ELSIF EXISTS (SELECT 1 FROM control_center.employees WHERE work_email = lower(p_email)) THEN
            RETURN 'DUPLICATE';
        END IF;
    END IF;
    IF p_effective > control_center.today() OR p_effective < (SELECT max(effective_on) FROM control_center.employee_history
                                                              WHERE employee_id = p_id) THEN
        RETURN 'DATE';
    END IF;
    problem := control_center.position_problem(p_id, p_department, p_team, p_manager);
    IF problem IS NOT NULL THEN
        RETURN problem;
    END IF;
    moved := p_department IS DISTINCT FROM was.department_id;
    new_team := p_team IS DISTINCT FROM was.team_id;
    IF ((moved OR p_status = 'EXITED') AND EXISTS (SELECT 1 FROM control_center.departments WHERE head_id = p_id))
       OR ((new_team OR p_status = 'EXITED') AND EXISTS (SELECT 1 FROM control_center.teams WHERE lead_id = p_id)) THEN
        RETURN 'LEADS';
    END IF;
    IF p_status = 'EXITED' AND was.status <> 'EXITED' THEN
        -- Taking access away is for whoever gives it. This cannot become a way round that.
        IF EXISTS (SELECT 1 FROM platform_admins WHERE user_id = was.user_id AND deactivated_at IS NULL) THEN
            RETURN 'HAS_ACCESS';
        END IF;
        IF EXISTS (SELECT 1 FROM control_center.employees WHERE manager_id = p_id AND status <> 'EXITED') THEN
            RETURN 'HAS_REPORTS';
        END IF;
        -- Their open work goes to someone else first, so that none of it is left with a person who has gone.
        IF EXISTS (SELECT 1 FROM control_center.employee_open_work(p_id)) THEN
            RETURN 'HAS_OPEN_WORK';
        END IF;
    END IF;
    UPDATE control_center.employees
    SET full_name = p_name, work_email = lower(p_email), designation = p_designation, department_id = p_department,
        team_id = p_team, manager_id = p_manager, status = p_status,
        exited_on = CASE WHEN p_status <> 'EXITED' THEN NULL ELSE COALESCE(exited_on, p_effective) END,
        version = version + 1, updated_at = now()
    WHERE id = p_id RETURNING * INTO saved;
    IF moved OR new_team THEN
        -- A role over one's own department or team would otherwise become one over the new one.
        UPDATE control_center.employee_roles SET ended_at = now(), ended_by = current_app_user_id()
        WHERE employee_id = p_id AND ended_at IS NULL AND (scope = 'TEAM' OR (moved AND scope = 'DEPARTMENT'));
    END IF;
    UPDATE platform_invitations SET revoked_at = now()
    WHERE email = was.work_email AND accepted_at IS NULL AND revoked_at IS NULL
      AND (p_status = 'EXITED' OR saved.work_email <> was.work_email
           OR ((moved OR new_team) AND scope <> 'ORGANISATION'));
    PERFORM control_center.write_history(p_id, CASE
        WHEN p_status = 'EXITED' AND was.status <> 'EXITED' THEN 'EXITED'
        WHEN was.status = 'EXITED' AND p_status <> 'EXITED' THEN 'REJOINED'
        WHEN moved OR new_team THEN 'TRANSFERRED'
        WHEN p_manager IS DISTINCT FROM was.manager_id THEN 'MANAGER_CHANGED'
        WHEN p_status <> was.status THEN 'STATUS_CHANGED'
        WHEN p_designation IS DISTINCT FROM was.designation THEN 'DESIGNATION_CHANGED'
        ELSE 'DETAILS_CHANGED' END, p_effective, p_reason);
    PERFORM control_center.record_event('EMPLOYEE_CHANGED', 'Employee', p_id::text, to_jsonb(was), to_jsonb(saved),
                                        p_reason, p_ip, p_correlation);
    RETURN p_id::text;
END;
$$;

REVOKE ALL ON ALL FUNCTIONS IN SCHEMA control_center FROM PUBLIC;
GRANT EXECUTE ON FUNCTION control_center.employee_work_of(uuid) TO ${approle};
GRANT EXECUTE ON FUNCTION control_center.employee_hand_over(uuid, text, uuid, text, text, text) TO ${approle};
