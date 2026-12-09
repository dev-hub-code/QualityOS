-- An approved refund, credit note, plan change or closing is carried out even if the application stops part-way
-- (independent audit, QOS-001 and QOS-012), and never twice.
--
-- It used to run only from the approval, in memory, after the approval was saved: had the application stopped in
-- between, it stayed approved and undone, and nothing tried it again.
--
-- 1. Whoever runs it first claims it for ten minutes, so that only one runner has it at a time.
-- 2. The step that changes the records (the credit note, the refund, the plan, the closing) writes, in its own
--    transaction, what it made. Run again, it finds that and carries on from there instead of doing it again: a refund
--    already made is followed up with Razorpay under its own reference.
-- 3. The job held-actions (every five minutes) takes up any approved action nobody has, or whose claim ran out, as
--    whoever approved it. One that stopped part-way three times is marked failed, and whoever asked is told.

ALTER TABLE control_center.held_actions
    ADD COLUMN attempts integer NOT NULL DEFAULT 0,
    ADD COLUMN claimed_until timestamp with time zone,
    ADD COLUMN done_ref text,
    ADD CONSTRAINT ck_held_actions_attempts CHECK (attempts >= 0);
CREATE INDEX ix_held_actions_waiting ON control_center.held_actions (claimed_until) WHERE status = 'WAITING';

-- 1: An approved action of this request that nobody has, for whoever approved it. Replaces held_action_approved.
CREATE FUNCTION control_center.held_action_claim(p_request uuid)
    RETURNS TABLE(id uuid, kind text, tenant_id uuid, subject_id uuid, payload text, done_ref text)
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    IF NOT control_center.allowed('PLATFORM_BILLING_MANAGE') THEN
        RETURN;
    END IF;
    RETURN QUERY
    UPDATE control_center.held_actions h
    SET claimed_until = now() + interval '10 minutes', attempts = h.attempts + 1
    FROM control_center.approval_requests q
    WHERE q.id = h.request_id AND q.status = 'APPROVED' AND h.request_id = p_request AND h.status = 'WAITING'
      AND (h.claimed_until IS NULL OR h.claimed_until < now())
    RETURNING h.id, h.kind, h.organisation_id, h.subject_id, h.payload::text, h.done_ref;
END;
$$;

-- 2: In the transaction that changes the records: locks the action and says what it already made, if anything.
CREATE FUNCTION control_center.held_action_begin(p_id uuid) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    made text;
BEGIN
    PERFORM control_center.require('PLATFORM_BILLING_MANAGE');
    SELECT h.done_ref INTO made FROM control_center.held_actions h
    WHERE h.id = p_id AND h.status = 'WAITING' FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'Held action % is not waiting', p_id USING ERRCODE = 'P0002';
    END IF;
    RETURN made;
END;
$$;

-- 2: In the same transaction, after the change: what it made, so that it is never made twice.
CREATE FUNCTION control_center.held_action_made(p_id uuid, p_ref text) RETURNS void
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    PERFORM control_center.require('PLATFORM_BILLING_MANAGE');
    UPDATE control_center.held_actions SET done_ref = p_ref WHERE id = p_id AND status = 'WAITING' AND done_ref IS NULL;
END;
$$;

-- 3: For the job: approved actions nobody has, each with whom to run it as. Those stopped part-way three times are
-- marked failed first, by the system, and whoever asked is told.
CREATE FUNCTION control_center.held_actions_due(p_limit integer) RETURNS TABLE(request_id uuid, user_id uuid)
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
DECLARE
    gone control_center.held_actions%ROWTYPE;
    said text;
BEGIN
    FOR gone IN
        UPDATE control_center.held_actions h
        SET status = 'FAILED', resolved_at = now(), claimed_until = NULL,
            result = 'Stopped part-way ' || h.attempts || ' times. '
                || CASE WHEN h.done_ref IS NULL THEN 'Nothing was changed.'
                        ELSE 'It was begun: check it before asking again.' END
        WHERE h.status = 'WAITING' AND h.attempts >= 3 AND h.claimed_until < now()
        RETURNING h.*
    LOOP
        said := gone.result;
        INSERT INTO control_center.audit_events (actor_id, action, entity_type, entity_id, new_state, reason)
        VALUES ('00000000-0000-0000-0000-000000000000', 'HELD_ACTION_FAILED', 'HeldAction', gone.id::text,
                jsonb_build_object('kind', gone.kind, 'result', said), gone.summary);
        PERFORM control_center.notify(ARRAY[gone.requested_by], NULL, 'HELD_ACTION_FAILED',
            'Approved, but not done: ' || gone.summary, said, '/platform/approvals/' || gone.request_id);
    END LOOP;
    RETURN QUERY
    SELECT h.request_id, e.user_id
    FROM control_center.held_actions h
    JOIN control_center.approval_requests q ON q.id = h.request_id AND q.status = 'APPROVED'
    CROSS JOIN LATERAL (SELECT a.actor_id FROM control_center.approval_actions a
                        WHERE a.request_id = h.request_id AND a.action = 'APPROVED'
                        ORDER BY a.acted_at DESC LIMIT 1) approver
    JOIN control_center.employees e ON e.id = approver.actor_id
    WHERE h.status = 'WAITING' AND (h.claimed_until IS NULL OR h.claimed_until < now())
    ORDER BY h.created_at
    LIMIT p_limit;
END;
$$;

-- Finished: the claim ends with it.
CREATE OR REPLACE FUNCTION control_center.held_action_finish(p_id uuid, p_done boolean, p_result text) RETURNS void
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    held control_center.held_actions%ROWTYPE;
BEGIN
    PERFORM control_center.require('PLATFORM_BILLING_MANAGE');
    UPDATE control_center.held_actions SET status = CASE WHEN p_done THEN 'DONE' ELSE 'FAILED' END,
           result = left(p_result, 1000), resolved_at = now(), claimed_until = NULL
    WHERE id = p_id AND status = 'WAITING'
    RETURNING * INTO held;
    IF NOT FOUND THEN
        RETURN;
    END IF;
    PERFORM control_center.record_event(CASE WHEN p_done THEN 'HELD_ACTION_DONE' ELSE 'HELD_ACTION_FAILED' END,
        'HeldAction', held.id::text, NULL, jsonb_build_object('kind', held.kind, 'result', left(p_result, 1000)),
        held.summary, NULL, NULL);
    IF NOT p_done THEN
        PERFORM control_center.notify(ARRAY[held.requested_by], control_center.my_employee(), 'HELD_ACTION_FAILED',
            'Approved, but not done: ' || held.summary, left(p_result, 1000),
            '/platform/approvals/' || held.request_id);
    END IF;
END;
$$;

DROP FUNCTION control_center.held_action_approved(uuid);

REVOKE ALL ON ALL FUNCTIONS IN SCHEMA control_center FROM PUBLIC;
GRANT EXECUTE ON FUNCTION
    control_center.held_action_claim(uuid), control_center.held_action_begin(uuid),
    control_center.held_action_made(uuid, text), control_center.held_actions_due(integer)
    TO ${approle};
