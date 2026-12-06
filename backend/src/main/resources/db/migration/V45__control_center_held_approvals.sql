-- Money and prices approved by a second person. A credit note or refund above a limit, and a change to a plan that
-- organisations are on, are held as an approval request; once another Billing Admin (or a Super Admin) approves, the
-- application carries it out as the approver, and says so. Smaller refunds, new plans and plans nobody is on go
-- through at once, as before.

CREATE TABLE control_center.money_approval_settings (
    id boolean PRIMARY KEY DEFAULT true CHECK (id),
    refund_limit numeric(12, 2) NOT NULL DEFAULT 25000 CHECK (refund_limit >= 0),
    updated_by uuid,
    updated_at timestamp with time zone NOT NULL DEFAULT now(),
    version bigint NOT NULL DEFAULT 0
);
INSERT INTO control_center.money_approval_settings DEFAULT VALUES;
ALTER TABLE control_center.money_approval_settings ENABLE ROW LEVEL SECURITY;

INSERT INTO control_center.approval_rules (code, name, description, approver_permission, approvals_needed, self_approval,
                                           asked_directly) VALUES
    ('REFUND_ABOVE_LIMIT', 'Refund above the limit',
     'A credit note or refund above the refund limit, approved by another Billing Admin.', 'PLATFORM_BILLING_MANAGE', 1,
     false, false),
    ('PLAN_CHANGE', 'Change to a plan in use',
     'A change to a plan that organisations are on, approved by another Billing Admin.', 'PLATFORM_BILLING_MANAGE', 1,
     false, false);

INSERT INTO control_center.notification_types (code, name, description, position)
SELECT 'HELD_ACTION_FAILED', 'An approved action could not be carried out',
       'Something you asked for was approved, but could no longer be done.',
       (SELECT max(position) FROM control_center.notification_types) + 1;

-- What waits for approval, with all it needs to be carried out.
CREATE TABLE control_center.held_actions (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    kind text NOT NULL,
    -- The organisation, for a refund or credit note.
    organisation_id uuid,
    subject_id uuid NOT NULL,
    amount numeric(12, 2),
    payload jsonb NOT NULL,
    summary text NOT NULL,
    requested_by uuid NOT NULL REFERENCES control_center.employees (id),
    request_id uuid NOT NULL REFERENCES control_center.approval_requests (id),
    status text NOT NULL DEFAULT 'WAITING',
    result text,
    created_at timestamp with time zone NOT NULL DEFAULT now(),
    resolved_at timestamp with time zone,
    CONSTRAINT ck_held_actions_kind CHECK (kind IN ('CREDIT_NOTE', 'REFUND_PAYMENT', 'PLAN_SAVE')),
    CONSTRAINT ck_held_actions_status CHECK (status IN ('WAITING', 'DONE', 'FAILED', 'REFUSED', 'WITHDRAWN'))
);
-- One at a time for the same invoice, order or plan.
CREATE UNIQUE INDEX uq_held_actions_waiting ON control_center.held_actions (subject_id) WHERE status = 'WAITING';
CREATE INDEX ix_held_actions_request ON control_center.held_actions (request_id);
CREATE INDEX ix_held_actions_requested_by ON control_center.held_actions (requested_by);
CREATE INDEX ix_held_actions_organisation ON control_center.held_actions (organisation_id, created_at DESC);
ALTER TABLE control_center.held_actions ENABLE ROW LEVEL SECURITY;

CREATE FUNCTION control_center.refund_limit() RETURNS numeric
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT refund_limit FROM control_center.money_approval_settings;
$$;

-- Only a Super Admin changes the limit.
CREATE FUNCTION control_center.refund_limit_set(p_version bigint, p_amount numeric, p_reason text, p_ip text,
        p_correlation text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    was control_center.money_approval_settings%ROWTYPE;
BEGIN
    IF NOT control_center.is_super(current_app_user_id()) THEN
        RETURN 'NOT_SUPER';
    END IF;
    SELECT * INTO was FROM control_center.money_approval_settings FOR UPDATE;
    IF was.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    IF p_amount IS NULL OR p_amount < 0 OR p_amount > 9999999999 THEN
        RETURN 'AMOUNT';
    END IF;
    IF p_reason IS NULL OR length(btrim(p_reason)) NOT BETWEEN 1 AND 500 THEN
        RETURN 'REASON';
    END IF;
    UPDATE control_center.money_approval_settings
    SET refund_limit = p_amount, updated_by = current_app_user_id(), updated_at = now(), version = version + 1;
    PERFORM control_center.record_event('REFUND_LIMIT_SET', 'Settings', 'refund_limit',
        jsonb_build_object('limit', was.refund_limit), jsonb_build_object('limit', p_amount), btrim(p_reason), p_ip,
        p_correlation);
    RETURN 'OK';
END;
$$;

CREATE FUNCTION control_center.refund_limit_get() RETURNS TABLE(refund_limit numeric, version bigint)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT refund_limit, version FROM control_center.money_approval_settings;
$$;

-- Holds an action for approval. Answers OK:<id>:<approval id>:<approval number>, or WAITING when something already waits for the same subject.
CREATE FUNCTION control_center.held_action_ask(p_kind text, p_tenant uuid, p_subject uuid, p_amount numeric,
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
    IF EXISTS (SELECT 1 FROM control_center.held_actions WHERE subject_id = p_subject AND status = 'WAITING') THEN
        RETURN 'WAITING';
    END IF;
    SELECT * INTO STRICT rule FROM control_center.approval_rules
    WHERE code = CASE p_kind WHEN 'PLAN_SAVE' THEN 'PLAN_CHANGE' ELSE 'REFUND_ABOVE_LIMIT' END;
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

-- Whether an approval request holds an action, which its approver carries out.
CREATE FUNCTION control_center.held_action_waiting(p_request uuid) RETURNS boolean
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT EXISTS (SELECT 1 FROM control_center.held_actions WHERE request_id = p_request AND status = 'WAITING');
$$;

-- An approved action, still to be carried out, for whoever approved it.
CREATE FUNCTION control_center.held_action_approved(p_request uuid)
    RETURNS TABLE(id uuid, kind text, tenant_id uuid, subject_id uuid, payload text)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    -- Asked after every decision: nothing for anyone who could not have approved one.
    IF NOT control_center.allowed('PLATFORM_BILLING_MANAGE') THEN
        RETURN;
    END IF;
    RETURN QUERY
    SELECT h.id, h.kind, h.organisation_id, h.subject_id, h.payload::text
    FROM control_center.held_actions h
    JOIN control_center.approval_requests q ON q.id = h.request_id AND q.status = 'APPROVED'
    WHERE h.request_id = p_request AND h.status = 'WAITING';
END;
$$;

-- Done, or not: whoever asked is told when it could not be done.
CREATE FUNCTION control_center.held_action_finish(p_id uuid, p_done boolean, p_result text) RETURNS void
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    held control_center.held_actions%ROWTYPE;
BEGIN
    PERFORM control_center.require('PLATFORM_BILLING_MANAGE');
    UPDATE control_center.held_actions SET status = CASE WHEN p_done THEN 'DONE' ELSE 'FAILED' END,
           result = left(p_result, 1000), resolved_at = now()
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

-- Refused or withdrawn: nothing is done.
CREATE FUNCTION control_center.on_held_action_decided() RETURNS trigger
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    IF NEW.status IN ('REJECTED', 'WITHDRAWN') THEN
        UPDATE control_center.held_actions
        SET status = CASE NEW.status WHEN 'REJECTED' THEN 'REFUSED' ELSE 'WITHDRAWN' END, resolved_at = now()
        WHERE request_id = NEW.id AND status = 'WAITING';
    END IF;
    RETURN NULL;
END;
$$;
CREATE TRIGGER trg_approval_requests_held_action AFTER UPDATE OF status ON control_center.approval_requests
    FOR EACH ROW WHEN (OLD.status = 'PENDING' AND NEW.status <> 'PENDING')
    EXECUTE FUNCTION control_center.on_held_action_decided();

-- Held actions for an organisation, or for plans when no organisation is given, newest first.
CREATE FUNCTION control_center.held_action_list(p_tenant uuid)
    RETURNS TABLE(id uuid, kind text, subject_id uuid, amount numeric, summary text, requested_by text, status text,
        result text, approval_id uuid, approval text, created_at timestamp with time zone,
        resolved_at timestamp with time zone)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM control_center.require('PLATFORM_BILLING_VIEW');
    RETURN QUERY
    SELECT h.id, h.kind, h.subject_id, h.amount, h.summary, control_center.employee_name(h.requested_by), h.status,
           h.result, q.id, q.number, h.created_at, h.resolved_at
    FROM control_center.held_actions h
    JOIN control_center.approval_requests q ON q.id = h.request_id
    WHERE (p_tenant IS NOT NULL AND h.organisation_id = p_tenant) OR (p_tenant IS NULL AND h.kind = 'PLAN_SAVE')
    ORDER BY h.created_at DESC
    LIMIT 50;
END;
$$;

REVOKE ALL ON ALL FUNCTIONS IN SCHEMA control_center FROM PUBLIC;
GRANT EXECUTE ON FUNCTION
    control_center.refund_limit(), control_center.refund_limit_get(),
    control_center.refund_limit_set(bigint, numeric, text, text, text),
    control_center.held_action_ask(text, uuid, uuid, numeric, jsonb, text, text, text, text),
    control_center.held_action_waiting(uuid), control_center.held_action_approved(uuid),
    control_center.held_action_finish(uuid, boolean, text), control_center.held_action_list(uuid)
    TO ${approle};
