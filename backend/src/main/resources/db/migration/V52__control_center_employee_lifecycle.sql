-- From joining to leaving, an employee's HR record, access, roles and outstanding work agree (audit of 7 December
-- 2026, step 3). ControlCenterEmployeeLifecycleIT walks one person through it.
--
-- 1. Leave waits on whoever manages the person now. A request names its approver when it is asked; when the manager
--    changes, pending requests move to the new one (or to HR, when the new one cannot decide). A request whose approver
--    has since lost access or left goes to HR too, so none is stuck with someone who cannot act on it.
-- 2. Leaving cancels the leaver's own pending leave, and approved leave that would start after their last day, and ends
--    the roles they held. Access was already refused (it must be deactivated first), but the roles stayed open, so the
--    record said they still held them.
-- 3. Open work also lists, and hands over, the knowledge-base articles they look after and the customers they follow up.
--    Both were added after the hand-over (V42) and were left with a person who had gone.

-- 1 ---------------------------------------------------------------------------------------------------------------------

-- Whoever can decide a request for this person now: their manager, while that manager has access. NULL means HR.
CREATE FUNCTION control_center.leave_approver_for(p_employee uuid) RETURNS uuid
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT m.id FROM control_center.employees e
    JOIN control_center.employees m ON m.id = e.manager_id AND m.status <> 'EXITED'
    JOIN platform_admins a ON a.user_id = m.user_id AND a.deactivated_at IS NULL
    WHERE e.id = p_employee;
$$;

-- Its approver, or HR when nobody is named or the one named can no longer decide. Never the person asking.
CREATE OR REPLACE FUNCTION control_center.leave_decides(p_request uuid) RETURNS boolean
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT EXISTS (SELECT 1 FROM control_center.leave_requests r
                   WHERE r.id = p_request AND r.employee_id <> control_center.my_employee()
                     AND (r.approver_id = control_center.my_employee()
                          OR (control_center.allowed('CC_LEAVE_MANAGE')
                              AND (r.approver_id IS NULL OR NOT EXISTS (
                                  SELECT 1 FROM control_center.employees m
                                  JOIN platform_admins a ON a.user_id = m.user_id AND a.deactivated_at IS NULL
                                  WHERE m.id = r.approver_id AND m.status <> 'EXITED')))));
$$;

-- 1 and 2: when an employee's manager changes, or they leave.
CREATE FUNCTION control_center.employee_leave_follows() RETURNS trigger
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    approver uuid;
    moved integer;
BEGIN
    IF NEW.status = 'EXITED' AND OLD.status <> 'EXITED' THEN
        UPDATE control_center.leave_requests
        SET status = 'CANCELLED', decided_by = control_center.my_employee(), decided_at = now(),
            decision_note = 'Left on ' || to_char(NEW.exited_on, 'DD Mon YYYY'), updated_at = now(), version = version + 1
        WHERE employee_id = NEW.id
          AND (status = 'PENDING' OR (status = 'APPROVED' AND starts_on > NEW.exited_on));
        UPDATE control_center.employee_roles SET ended_at = now(), ended_by = current_app_user_id()
        WHERE employee_id = NEW.id AND ended_at IS NULL;
        RETURN NEW;
    END IF;
    IF NEW.manager_id IS DISTINCT FROM OLD.manager_id THEN
        approver := control_center.leave_approver_for(NEW.id);
        UPDATE control_center.leave_requests SET approver_id = approver, updated_at = now(), version = version + 1
        WHERE employee_id = NEW.id AND status = 'PENDING' AND approver_id IS DISTINCT FROM approver;
        GET DIAGNOSTICS moved = ROW_COUNT;
        IF moved > 0 THEN
            PERFORM control_center.notify(
                CASE WHEN approver IS NOT NULL THEN ARRAY[approver]
                     ELSE ARRAY(SELECT h FROM unnest(control_center.holders_of('CC_LEAVE_MANAGE')) h WHERE h <> NEW.id) END,
                control_center.my_employee(), 'LEAVE_REQUESTED',
                NEW.full_name || ': ' || moved || ' leave request' || CASE WHEN moved = 1 THEN '' ELSE 's' END
                    || ' now for you to decide',
                'Asked before their manager changed.', '/platform/leave');
        END IF;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_cc_employee_leave_follows AFTER UPDATE OF manager_id, status ON control_center.employees
    FOR EACH ROW WHEN (OLD.manager_id IS DISTINCT FROM NEW.manager_id OR OLD.status IS DISTINCT FROM NEW.status)
    EXECUTE FUNCTION control_center.employee_leave_follows();

-- 3 ---------------------------------------------------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION control_center.employee_open_work(p_employee uuid)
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
    UNION ALL
    SELECT 'ARTICLE', a.id, a.number,
           (SELECT v.title FROM control_center.kb_versions v WHERE v.article_id = a.id ORDER BY v.revision DESC LIMIT 1),
           '/platform/knowledge-base/' || a.id, a.created_at
    FROM control_center.kb_articles a
    WHERE a.owner_id = p_employee AND a.retired_at IS NULL
    UNION ALL
    SELECT 'CUSTOMER_FOLLOW_UP', h.organisation_id, NULL, t.name, '/platform/organisations/' || h.organisation_id,
           h.follow_up_at
    FROM control_center.customer_health h
    JOIN tenants t ON t.id = h.organisation_id
    WHERE h.follow_up_by = p_employee AND h.level <> 'HEALTHY'
    ORDER BY 1, 6 DESC;
$$;

CREATE OR REPLACE FUNCTION control_center.may_take_over(p_kind text, p_employee uuid) RETURNS boolean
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
               WHEN 'ARTICLE' THEN 'PLATFORM_SUPPORT_WORK' IN (SELECT control_center.user_permissions(
                   (SELECT user_id FROM control_center.employees WHERE id = p_employee)))
               WHEN 'CUSTOMER_FOLLOW_UP' THEN 'PLATFORM_CUSTOMER_VIEW' IN (SELECT control_center.user_permissions(
                   (SELECT user_id FROM control_center.employees WHERE id = p_employee)))
               ELSE true
           END;
$$;

CREATE OR REPLACE FUNCTION control_center.employee_hand_over(p_employee uuid, p_kind text, p_to uuid, p_reason text, p_ip text,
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
                                        'INTERVIEW', 'ESCALATION', 'ARTICLE', 'CUSTOMER_FOLLOW_UP') THEN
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
    ELSIF p_kind = 'ARTICLE' THEN
        UPDATE control_center.kb_articles SET owner_id = p_to, review_noticed_at = NULL, updated_at = now(),
            version = version + 1
        WHERE id = ANY (items);
    ELSIF p_kind = 'CUSTOMER_FOLLOW_UP' THEN
        UPDATE control_center.customer_health SET follow_up_by = p_to, follow_up_at = now(), version = version + 1
        WHERE organisation_id = ANY (items);
    END IF;

    kind_name := CASE p_kind WHEN 'CUSTOMER_FOLLOW_UP' THEN 'customer follow-up'
                             ELSE lower(replace(p_kind, '_', ' ')) END || CASE WHEN handed = 1 THEN '' ELSE 's' END;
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


-- Those who left before this: their roles end as of the day they left.
UPDATE control_center.employee_roles r SET ended_at = GREATEST(r.granted_at, e.exited_on::timestamp AT TIME ZONE 'Asia/Kolkata')
FROM control_center.employees e
WHERE e.id = r.employee_id AND e.status = 'EXITED' AND r.ended_at IS NULL;

REVOKE ALL ON ALL FUNCTIONS IN SCHEMA control_center FROM PUBLIC;
