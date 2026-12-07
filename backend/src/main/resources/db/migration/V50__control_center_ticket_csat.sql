-- Slice 6e: customers rate a resolved support request, 1 to 5 with a comment (owner's decisions of 7 December 2026).
--
-- * Whoever may follow the request rates it once it is resolved, and may change the rating for 14 days after it was
--   resolved. A rating of 1 or 2 tells whoever had the ticket and everyone who gives tickets out, once.
-- * The Control Center shows the rating on the ticket; the Support dataset gains rating and comment; Support's
--   performance gains Satisfied customers, the share of the month's ratings that are 4 or 5.

CREATE TABLE control_center.ticket_ratings (
    ticket_id uuid PRIMARY KEY REFERENCES support_tickets (id) ON DELETE CASCADE,
    score smallint NOT NULL,
    comment text,
    rated_by uuid NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    rated_at timestamp with time zone NOT NULL DEFAULT now(),
    changed_at timestamp with time zone NOT NULL DEFAULT now(),
    CONSTRAINT ck_cc_ticket_rating_score CHECK (score BETWEEN 1 AND 5),
    CONSTRAINT ck_cc_ticket_rating_comment CHECK (comment IS NULL OR length(comment) BETWEEN 1 AND 2000)
);
CREATE INDEX ix_cc_ticket_ratings_rated ON control_center.ticket_ratings (rated_at);
CREATE INDEX ix_cc_ticket_ratings_by ON control_center.ticket_ratings (rated_by);
ALTER TABLE control_center.ticket_ratings ENABLE ROW LEVEL SECURITY;

INSERT INTO control_center.notification_types (code, name, description, position) VALUES
    ('TICKET_POOR_RATING', 'A poor rating', 'A customer rated a resolved ticket 1 or 2 of 5', 42);

INSERT INTO control_center.performance_measures (code, department_code, name, description, unit, better, position)
VALUES ('SATISFIED', 'SUPPORT', 'Satisfied customers',
        'Of the ratings customers gave in the month, the share of 4 or 5 out of 5.', 'PERCENT', 'HIGHER', 13);

INSERT INTO control_center.dataset_columns (dataset_code, name, label, type, description, position) VALUES
    ('SUPPORT', 'rating', 'Rating', 'NUMBER', 'The customer''s rating once it was resolved, 1 to 5; empty if none.', 15),
    ('SUPPORT', 'ratingComment', 'Rating comment', 'TEXT', 'What the customer wrote with the rating.', 16);

-- The rating of a request its caller may follow, and when it was resolved.
CREATE FUNCTION customer_support_rating(p_id uuid, p_all boolean)
    RETURNS TABLE(status text, resolved_at timestamp with time zone, score smallint, comment text,
                  rated_at timestamp with time zone)
    LANGUAGE sql STABLE SECURITY DEFINER
    SET search_path TO 'public'
    AS $$
    SELECT t.status, s.resolved_at, r.score, r.comment, r.rated_at
    FROM support_tickets t
    LEFT JOIN control_center.ticket_sla s ON s.ticket_id = t.id
    LEFT JOIN control_center.ticket_ratings r ON r.ticket_id = t.id
    WHERE t.id = p_id AND t.tenant_id = current_tenant_id() AND t.raised_by_customer
      AND (p_all OR t.opened_by = current_app_user_id());
$$;

CREATE FUNCTION customer_support_rate(p_id uuid, p_score integer, p_comment text, p_all boolean) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER
    SET search_path TO 'public'
    AS $$
#variable_conflict use_column
DECLARE
    ticket support_tickets%ROWTYPE;
    resolved timestamp with time zone;
    before smallint;
    holder uuid;
    ticket_number text;
BEGIN
    SELECT * INTO ticket FROM support_tickets
    WHERE id = p_id AND tenant_id = current_tenant_id() AND raised_by_customer
      AND (p_all OR opened_by = current_app_user_id())
    FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    SELECT s.resolved_at INTO resolved FROM control_center.ticket_sla s WHERE s.ticket_id = p_id;
    IF ticket.status NOT IN ('RESOLVED', 'CLOSED') OR resolved IS NULL THEN
        RETURN 'NOT_RESOLVED';
    END IF;
    IF now() > resolved + interval '14 days' THEN
        RETURN 'TOO_LATE';
    END IF;
    SELECT r.score INTO before FROM control_center.ticket_ratings r WHERE r.ticket_id = p_id;
    INSERT INTO control_center.ticket_ratings AS r (ticket_id, score, comment, rated_by)
    VALUES (p_id, p_score, NULLIF(btrim(p_comment), ''), current_app_user_id())
    ON CONFLICT (ticket_id) DO UPDATE
        SET score = EXCLUDED.score, comment = EXCLUDED.comment, rated_by = EXCLUDED.rated_by, changed_at = now();
    IF p_score <= 2 AND (before IS NULL OR before > 2) THEN
        SELECT a.employee_id INTO holder FROM control_center.ticket_assignments a
        WHERE a.ticket_id = p_id ORDER BY a.ended_at IS NULL DESC, a.started_at DESC LIMIT 1;
        SELECT d.number INTO ticket_number FROM control_center.ticket_details d WHERE d.ticket_id = p_id;
        PERFORM control_center.notify(
            array_append(COALESCE(control_center.holders_of('CC_TICKET_ASSIGN'), '{}'), holder), NULL,
            'TICKET_POOR_RATING', COALESCE(ticket_number, 'A ticket') || ' was rated ' || p_score || ' of 5',
            left(COALESCE(NULLIF(btrim(p_comment), ''), ticket.subject), 500), '/platform/support/tickets/' || p_id);
    END IF;
    RETURN 'OK';
END;
$$;

-- The customer's rating of a ticket, for Support.
CREATE FUNCTION control_center.support_ticket_rating(p_id uuid)
    RETURNS TABLE(score smallint, comment text, rated_by text, rated_at timestamp with time zone,
                  changed_at timestamp with time zone)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM control_center.require('PLATFORM_SUPPORT_VIEW');
    RETURN QUERY
    SELECT r.score, r.comment, u.email, r.rated_at, r.changed_at
    FROM control_center.ticket_ratings r JOIN users u ON u.id = r.rated_by
    WHERE r.ticket_id = p_id;
END;
$$;

CREATE OR REPLACE FUNCTION control_center.ds_support(p_from date, p_to date) RETURNS SETOF jsonb
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT jsonb_build_object(
        'ticket', d.number, 'month', to_char(k.created_at AT TIME ZONE 'Asia/Kolkata', 'YYYY-MM'),
        'openedOn', to_char(k.created_at AT TIME ZONE 'Asia/Kolkata', 'YYYY-MM-DD'),
        'organisation', t.name, 'category', COALESCE(c.name, d.category), 'priority', d.priority,
        'severity', d.severity, 'status', k.status, 'raisedByCustomer', k.raised_by_customer,
        'firstResponseMinutes', CASE WHEN s.first_responded_at IS NOT NULL
            THEN round(extract(epoch FROM s.first_responded_at - s.started_at) / 60) END,
        'resolutionMinutes', CASE WHEN s.resolved_at IS NOT NULL
            THEN round(extract(epoch FROM s.resolved_at - s.started_at) / 60) END,
        'firstResponseMissed', s.first_response_breached_at IS NOT NULL,
        'resolutionMissed', s.resolution_breached_at IS NOT NULL,
        'articlesLinked', (SELECT count(*) FROM control_center.kb_ticket_links l WHERE l.ticket_id = k.id),
        'rating', r.score, 'ratingComment', r.comment,
        '_org', t.id)
    FROM support_tickets k
    JOIN tenants t ON t.id = k.tenant_id
    LEFT JOIN control_center.ticket_details d ON d.ticket_id = k.id
    LEFT JOIN control_center.ticket_categories c ON c.code = d.category
    LEFT JOIN control_center.ticket_sla s ON s.ticket_id = k.id
    LEFT JOIN control_center.ticket_ratings r ON r.ticket_id = k.id
    WHERE (k.created_at AT TIME ZONE 'Asia/Kolkata')::date BETWEEN date_trunc('month', p_from)::date
          AND (date_trunc('month', p_to) + interval '1 month - 1 day')::date
    ORDER BY k.created_at;
$$;

CREATE OR REPLACE FUNCTION control_center.performance_compute(p_month date)
    RETURNS TABLE(department_id uuid, team_id uuid, measure_code text, value numeric, basis bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public' SET jit TO off
    AS $$
#variable_conflict use_column
DECLARE
    month_start date := date_trunc('month', p_month)::date;
    next_month date := (date_trunc('month', p_month) + interval '1 month')::date;
    from_at timestamp with time zone := month_start::timestamp AT TIME ZONE 'Asia/Kolkata';
    to_at timestamp with time zone := next_month::timestamp AT TIME ZONE 'Asia/Kolkata';
BEGIN
    -- For everyone: tasks, approvals and escalations, which carry their department and team.
    RETURN QUERY
    WITH units AS (
        SELECT d.id AS dep, NULL::uuid AS team FROM control_center.departments d WHERE d.active
        UNION ALL
        SELECT t.department_id, t.id FROM control_center.teams t
        JOIN control_center.departments d ON d.id = t.department_id AND d.active WHERE t.active
    ),
    finished AS (
        SELECT u.dep, u.team, count(*) AS n,
               count(*) FILTER (WHERE k.due_on IS NOT NULL) AS dated,
               count(*) FILTER (WHERE (k.closed_at AT TIME ZONE 'Asia/Kolkata')::date <= k.due_on) AS on_time
        FROM units u
        JOIN control_center.tasks k ON k.department_id = u.dep AND (u.team IS NULL OR k.team_id = u.team)
        JOIN control_center.workflow_states s ON s.id = k.state_id AND s.category = 'DONE'
        WHERE k.closed_at >= from_at AND k.closed_at < to_at
        GROUP BY u.dep, u.team
    ),
    overdue AS (
        SELECT u.dep, u.team, count(*) AS n
        FROM units u
        JOIN control_center.tasks k ON k.department_id = u.dep AND (u.team IS NULL OR k.team_id = u.team)
        WHERE k.created_at < to_at AND k.due_on < next_month AND (k.closed_at IS NULL OR k.closed_at >= to_at)
        GROUP BY u.dep, u.team
    ),
    decided AS (
        SELECT u.dep, u.team, count(*) AS n,
               percentile_cont(0.5) WITHIN GROUP (ORDER BY extract(epoch FROM q.decided_at - q.created_at) / 3600) AS hours
        FROM units u
        JOIN control_center.approval_requests q ON q.department_id = u.dep AND (u.team IS NULL OR q.team_id = u.team)
        WHERE q.status IN ('APPROVED', 'REJECTED') AND q.decided_at >= from_at AND q.decided_at < to_at
        GROUP BY u.dep, u.team
    ),
    escalated AS (
        SELECT u.dep, u.team, count(*) AS n
        FROM units u
        JOIN (SELECT COALESCE(q.department_id, k.department_id) AS dep, COALESCE(q.team_id, k.team_id) AS team
              FROM control_center.escalations e
              LEFT JOIN control_center.approval_requests q ON q.id = e.request_id
              LEFT JOIN control_center.tasks k ON k.id = e.task_id
              WHERE e.escalated_at >= from_at AND e.escalated_at < to_at) x
          ON x.dep = u.dep AND (u.team IS NULL OR x.team = u.team)
        GROUP BY u.dep, u.team
    )
    SELECT u.dep, u.team, m.code,
           CASE m.code
               WHEN 'TASKS_FINISHED' THEN COALESCE(f.n, 0)
               WHEN 'TASKS_ON_TIME' THEN CASE WHEN f.dated > 0 THEN round(100.0 * f.on_time / f.dated, 1) END
               WHEN 'TASKS_OVERDUE' THEN COALESCE(o.n, 0)
               WHEN 'APPROVALS_DECIDED' THEN COALESCE(a.n, 0)
               WHEN 'APPROVAL_HOURS' THEN round(a.hours::numeric, 1)
               WHEN 'ESCALATIONS' THEN COALESCE(e.n, 0)
           END,
           CASE m.code
               WHEN 'TASKS_ON_TIME' THEN COALESCE(f.dated, 0)
               WHEN 'APPROVAL_HOURS' THEN COALESCE(a.n, 0)
           END
    FROM units u
    CROSS JOIN control_center.performance_measures m
    LEFT JOIN finished f ON f.dep = u.dep AND f.team IS NOT DISTINCT FROM u.team
    LEFT JOIN overdue o ON o.dep = u.dep AND o.team IS NOT DISTINCT FROM u.team
    LEFT JOIN decided a ON a.dep = u.dep AND a.team IS NOT DISTINCT FROM u.team
    LEFT JOIN escalated e ON e.dep = u.dep AND e.team IS NOT DISTINCT FROM u.team
    WHERE m.department_code IS NULL;

    -- Each department's own measures, for the department as a whole.
    RETURN QUERY
    WITH support AS (
        SELECT count(*) FILTER (WHERE s.resolved_at >= from_at AND s.resolved_at < to_at) AS resolved,
               count(*) FILTER (WHERE s.resolved_at >= from_at AND s.resolved_at < to_at
                   AND s.resolution_breached_at IS NULL) AS resolved_on_time,
               count(*) FILTER (WHERE s.first_responded_at >= from_at AND s.first_responded_at < to_at) AS answered,
               count(*) FILTER (WHERE s.first_responded_at >= from_at AND s.first_responded_at < to_at
                   AND s.first_response_breached_at IS NULL) AS answered_on_time
        FROM control_center.ticket_sla s
    ),
    ratings AS (
        SELECT count(*) AS n, count(*) FILTER (WHERE r.score >= 4) AS satisfied
        FROM control_center.ticket_ratings r
        WHERE r.rated_at >= from_at AND r.rated_at < to_at
    ),
    sales AS (
        SELECT count(*) FILTER (WHERE o.stage = 'WON' AND o.closed_at >= from_at AND o.closed_at < to_at) AS won,
               count(*) FILTER (WHERE o.stage = 'LOST' AND o.closed_at >= from_at AND o.closed_at < to_at) AS lost,
               COALESCE(sum(o.value) FILTER (WHERE o.stage = 'WON' AND o.closed_at >= from_at AND o.closed_at < to_at), 0)
                   AS won_value,
               percentile_cont(0.5) WITHIN GROUP (ORDER BY extract(epoch FROM o.closed_at - o.created_at) / 86400)
                   FILTER (WHERE o.stage = 'WON' AND o.closed_at >= from_at AND o.closed_at < to_at) AS days,
               COALESCE(sum(o.value) FILTER (WHERE o.created_at < to_at AND (o.closed_at IS NULL OR o.closed_at >= to_at)), 0)
                   AS open_value
        FROM control_center.opportunities o
    ),
    hires AS (
        SELECT count(*) AS n,
               percentile_cont(0.5) WITHIN GROUP (ORDER BY extract(epoch FROM c.stage_changed_at - c.created_at) / 86400)
                   AS days
        FROM control_center.candidates c
        WHERE c.stage = 'HIRED' AND c.stage_changed_at >= from_at AND c.stage_changed_at < to_at
    ),
    leave AS (
        SELECT count(*) AS n,
               count(*) FILTER (WHERE (l.decided_at AT TIME ZONE 'Asia/Kolkata')::date
                   <= control_center.working_day_after((l.created_at AT TIME ZONE 'Asia/Kolkata')::date, 2)) AS on_time
        FROM control_center.leave_requests l
        WHERE l.status IN ('APPROVED', 'REJECTED') AND l.decided_at >= from_at AND l.decided_at < to_at
    ),
    vulnerabilities AS (
        SELECT count(*) FILTER (WHERE v.fixed_at >= from_at AND v.fixed_at < to_at) AS fixed,
               count(*) FILTER (WHERE v.fixed_at >= from_at AND v.fixed_at < to_at
                   AND (v.fixed_at AT TIME ZONE 'Asia/Kolkata')::date <= v.due_on) AS fixed_on_time,
               count(*) FILTER (WHERE v.created_at < to_at AND v.due_on < next_month
                   AND (v.fixed_at IS NULL OR v.fixed_at >= to_at) AND v.status NOT IN ('ACCEPTED', 'FALSE_POSITIVE'))
                   AS overdue
        FROM control_center.vulnerabilities v
    ),
    reviews AS (
        SELECT count(*) AS n, count(*) FILTER (WHERE (r.closed_at AT TIME ZONE 'Asia/Kolkata')::date <= r.due_on) AS on_time
        FROM control_center.access_reviews r
        WHERE r.closed_at >= from_at AND r.closed_at < to_at
    ),
    requests AS (
        SELECT count(*) AS n,
               percentile_cont(0.5) WITHIN GROUP (ORDER BY extract(epoch FROM a.decided_at - a.requested_at) / 86400) AS days
        FROM control_center.dataset_access a
        WHERE a.decided_at >= from_at AND a.decided_at < to_at
    )
    SELECT d.id, NULL::uuid, m.code,
           CASE m.code
               WHEN 'TICKETS_RESOLVED' THEN su.resolved
               WHEN 'FIRST_RESPONSE_MET' THEN CASE WHEN su.answered > 0
                   THEN round(100.0 * su.answered_on_time / su.answered, 1) END
               WHEN 'RESOLUTION_MET' THEN CASE WHEN su.resolved > 0
                   THEN round(100.0 * su.resolved_on_time / su.resolved, 1) END
               WHEN 'SATISFIED' THEN CASE WHEN ra.n > 0 THEN round(100.0 * ra.satisfied / ra.n, 1) END
               WHEN 'DEALS_WON' THEN sa.won
               WHEN 'WON_VALUE' THEN sa.won_value
               WHEN 'WIN_RATE' THEN CASE WHEN sa.won + sa.lost > 0 THEN round(100.0 * sa.won / (sa.won + sa.lost), 1) END
               WHEN 'DAYS_TO_CLOSE' THEN round(sa.days::numeric, 1)
               WHEN 'PIPELINE_VALUE' THEN sa.open_value
               WHEN 'HIRES' THEN h.n
               WHEN 'DAYS_TO_HIRE' THEN round(h.days::numeric, 1)
               WHEN 'OPENINGS_FILLED' THEN (SELECT count(*) FROM control_center.openings p
                   WHERE p.status = 'FILLED' AND p.closed_at >= from_at AND p.closed_at < to_at)
               WHEN 'LEAVE_ON_TIME' THEN CASE WHEN lv.n > 0 THEN round(100.0 * lv.on_time / lv.n, 1) END
               WHEN 'VULNERABILITIES_ON_TIME' THEN CASE WHEN vu.fixed > 0
                   THEN round(100.0 * vu.fixed_on_time / vu.fixed, 1) END
               WHEN 'VULNERABILITIES_OVERDUE' THEN vu.overdue
               WHEN 'INCIDENTS_CLOSED' THEN (SELECT count(*) FROM control_center.incidents i
                   WHERE i.closed_at >= from_at AND i.closed_at < to_at)
               WHEN 'REVIEWS_ON_TIME' THEN CASE WHEN rv.n > 0 THEN round(100.0 * rv.on_time / rv.n, 1) END
               WHEN 'DATASET_REQUESTS_DECIDED' THEN rq.n
               WHEN 'DATASET_REQUEST_DAYS' THEN round(rq.days::numeric, 1)
           END,
           CASE m.code
               WHEN 'FIRST_RESPONSE_MET' THEN su.answered
               WHEN 'RESOLUTION_MET' THEN su.resolved
               WHEN 'SATISFIED' THEN ra.n
               WHEN 'WIN_RATE' THEN sa.won + sa.lost
               WHEN 'DAYS_TO_CLOSE' THEN sa.won
               WHEN 'DAYS_TO_HIRE' THEN h.n
               WHEN 'LEAVE_ON_TIME' THEN lv.n
               WHEN 'VULNERABILITIES_ON_TIME' THEN vu.fixed
               WHEN 'REVIEWS_ON_TIME' THEN rv.n
               WHEN 'DATASET_REQUEST_DAYS' THEN rq.n
           END
    FROM control_center.departments d
    JOIN control_center.performance_measures m ON m.department_code = d.code
    CROSS JOIN support su CROSS JOIN sales sa CROSS JOIN hires h CROSS JOIN leave lv CROSS JOIN vulnerabilities vu
    CROSS JOIN reviews rv CROSS JOIN requests rq CROSS JOIN ratings ra
    WHERE d.active;
END;
$$;

REVOKE ALL ON FUNCTION customer_support_rating(uuid, boolean) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION customer_support_rating(uuid, boolean) TO ${approle};
REVOKE ALL ON FUNCTION customer_support_rate(uuid, integer, text, boolean) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION customer_support_rate(uuid, integer, text, boolean) TO ${approle};
REVOKE ALL ON FUNCTION control_center.support_ticket_rating(uuid) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION control_center.support_ticket_rating(uuid) TO ${approle};
