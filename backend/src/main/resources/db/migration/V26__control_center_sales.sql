-- Sales: leads, opportunities, activities and proposals, with discounts approved by rule. See docs/CONTROL_CENTER_PLAN.md,
-- slice 3b.
--
-- Executives see and work their own leads and deals; whoever may see all of them sees all; only whoever may manage sales
-- gives a lead or deal to someone else. A proposal prices a plan with a discount. Up to a limit the discount needs nobody;
-- above each limit it needs that limit's approval rule, through the approvals of slice 2b, where nobody decides their own
-- request. The database will not let a proposal be approved, sent or accepted without every approval its discount needs,
-- whoever the caller.

INSERT INTO control_center.permissions (code, area, description, scopable) VALUES
    ('CC_SALES_WORK', 'Sales', 'Work on their own leads, deals and proposals', false),
    ('CC_SALES_VIEW_ALL', 'Sales', 'Read every lead, deal and proposal', false),
    ('CC_SALES_MANAGE', 'Sales', 'Work on anyone''s leads and deals, and give them to others', false),
    ('CC_DISCOUNT_APPROVE', 'Sales', 'Approve discounts above the sales limit', false);

INSERT INTO control_center.role_permissions (role_id, permission_code)
SELECT r.id, p FROM control_center.roles r,
     LATERAL unnest(CASE r.code
         WHEN 'SALES_EXECUTIVE' THEN ARRAY['CC_SALES_WORK']
         WHEN 'SENIOR_SALES_EXECUTIVE' THEN ARRAY['CC_SALES_WORK', 'CC_SALES_VIEW_ALL']
         WHEN 'SALES_MANAGER' THEN ARRAY['CC_SALES_WORK', 'CC_SALES_VIEW_ALL', 'CC_SALES_MANAGE', 'CC_DISCOUNT_APPROVE']
         WHEN 'READ_ONLY_AUDITOR' THEN ARRAY['CC_SALES_VIEW_ALL']
     END) p
WHERE r.code IN ('SALES_EXECUTIVE', 'SENIOR_SALES_EXECUTIVE', 'SALES_MANAGER', 'READ_ONLY_AUDITOR')
ON CONFLICT DO NOTHING;

-- Some rules are only ever asked for by the record they decide, never from the general "ask for approval".
ALTER TABLE control_center.approval_rules ADD COLUMN asked_directly boolean DEFAULT true NOT NULL;

INSERT INTO control_center.approval_rules (code, name, description, approver_permission, approvals_needed, self_approval,
                                           asked_directly) VALUES
    ('DISCOUNT_SALES', 'Discount: sales', 'A discount above the sales limit, approved by a Sales Manager.',
     'CC_DISCOUNT_APPROVE', 1, false, false),
    ('DISCOUNT_FINANCE', 'Discount: finance', 'A discount above the finance limit, approved by Finance as well.',
     'PLATFORM_BILLING_MANAGE', 1, false, false);

-- A discount above above_percent needs the rule's approval. Every rule it is above applies.
CREATE TABLE control_center.discount_limits (
    rule_id uuid PRIMARY KEY REFERENCES control_center.approval_rules (id),
    above_percent numeric(5,2) NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT ck_cc_discount_limits_percent CHECK (above_percent >= 0 AND above_percent < 100)
);
INSERT INTO control_center.discount_limits (rule_id, above_percent)
SELECT id, CASE code WHEN 'DISCOUNT_SALES' THEN 10 ELSE 25 END
FROM control_center.approval_rules WHERE code IN ('DISCOUNT_SALES', 'DISCOUNT_FINANCE');

CREATE SEQUENCE control_center.lead_numbers;
CREATE SEQUENCE control_center.opportunity_numbers;
CREATE SEQUENCE control_center.proposal_numbers;

CREATE TABLE control_center.leads (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    number text NOT NULL UNIQUE DEFAULT 'L-' || lpad(nextval('control_center.lead_numbers')::text, 6, '0'),
    company text NOT NULL,
    contact_name text,
    email text,
    phone text,
    source text NOT NULL DEFAULT 'OTHER',
    status text NOT NULL DEFAULT 'NEW',
    notes text,
    organisation_id uuid REFERENCES public.tenants (id),
    owner_id uuid NOT NULL REFERENCES control_center.employees (id),
    created_by uuid NOT NULL REFERENCES control_center.employees (id),
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_cc_leads_company CHECK (length(btrim(company)) BETWEEN 1 AND 200),
    CONSTRAINT ck_cc_leads_source CHECK (source IN ('WEBSITE', 'REFERRAL', 'EVENT', 'OUTBOUND', 'PARTNER', 'OTHER')),
    CONSTRAINT ck_cc_leads_status CHECK (status IN ('NEW', 'CONTACTED', 'QUALIFIED', 'DISQUALIFIED', 'CONVERTED'))
);
CREATE INDEX ix_cc_leads_owner ON control_center.leads (owner_id);
CREATE INDEX ix_cc_leads_created_by ON control_center.leads (created_by);
CREATE INDEX ix_cc_leads_organisation ON control_center.leads (organisation_id);

CREATE TABLE control_center.opportunities (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    number text NOT NULL UNIQUE DEFAULT 'O-' || lpad(nextval('control_center.opportunity_numbers')::text, 6, '0'),
    name text NOT NULL,
    company text NOT NULL,
    lead_id uuid UNIQUE REFERENCES control_center.leads (id),
    organisation_id uuid REFERENCES public.tenants (id),
    stage text NOT NULL DEFAULT 'PROSPECTING',
    value numeric(14,2) NOT NULL DEFAULT 0,
    expected_close_on date,
    lost_reason text,
    closed_at timestamp with time zone,
    owner_id uuid NOT NULL REFERENCES control_center.employees (id),
    created_by uuid NOT NULL REFERENCES control_center.employees (id),
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_cc_opportunities_name CHECK (length(btrim(name)) BETWEEN 1 AND 200),
    CONSTRAINT ck_cc_opportunities_stage CHECK (stage IN ('PROSPECTING', 'DEMO', 'PROPOSAL', 'NEGOTIATION', 'WON', 'LOST')),
    CONSTRAINT ck_cc_opportunities_value CHECK (value >= 0),
    CONSTRAINT ck_cc_opportunities_lost CHECK (stage <> 'LOST' OR lost_reason IS NOT NULL)
);
CREATE INDEX ix_cc_opportunities_owner ON control_center.opportunities (owner_id);
CREATE INDEX ix_cc_opportunities_created_by ON control_center.opportunities (created_by);
CREATE INDEX ix_cc_opportunities_organisation ON control_center.opportunities (organisation_id);
CREATE INDEX ix_cc_opportunities_stage ON control_center.opportunities (stage);

CREATE TABLE control_center.sales_activities (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    lead_id uuid REFERENCES control_center.leads (id),
    opportunity_id uuid REFERENCES control_center.opportunities (id),
    kind text NOT NULL,
    body text NOT NULL,
    occurred_at timestamp with time zone DEFAULT now() NOT NULL,
    author_id uuid NOT NULL REFERENCES control_center.employees (id),
    created_at timestamp with time zone DEFAULT clock_timestamp() NOT NULL,
    CONSTRAINT ck_cc_sales_activities_subject CHECK ((lead_id IS NULL) <> (opportunity_id IS NULL)),
    CONSTRAINT ck_cc_sales_activities_kind CHECK (kind IN ('CALL', 'EMAIL', 'MEETING', 'NOTE', 'STAGE', 'OWNER', 'PROPOSAL')),
    CONSTRAINT ck_cc_sales_activities_body CHECK (length(btrim(body)) BETWEEN 1 AND 4000)
);
CREATE INDEX ix_cc_sales_activities_lead ON control_center.sales_activities (lead_id, created_at);
CREATE INDEX ix_cc_sales_activities_opportunity ON control_center.sales_activities (opportunity_id, created_at);
CREATE INDEX ix_cc_sales_activities_author ON control_center.sales_activities (author_id);

-- The price is the plan's at the time, or one entered for a plan with no list price. It never changes once submitted.
CREATE TABLE control_center.proposals (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    number text NOT NULL UNIQUE DEFAULT 'P-' || lpad(nextval('control_center.proposal_numbers')::text, 6, '0'),
    opportunity_id uuid NOT NULL REFERENCES control_center.opportunities (id),
    plan_code text NOT NULL,
    plan_name text NOT NULL,
    billing_period text NOT NULL,
    list_price numeric(12,2) NOT NULL,
    discount_percent numeric(5,2) NOT NULL DEFAULT 0,
    net_price numeric(12,2) GENERATED ALWAYS AS (round(list_price * (100 - discount_percent) / 100, 2)) STORED,
    valid_until date,
    notes text,
    status text NOT NULL DEFAULT 'DRAFT',
    submitted_at timestamp with time zone,
    created_by uuid NOT NULL REFERENCES control_center.employees (id),
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_cc_proposals_period CHECK (billing_period IN ('MONTHLY', 'ANNUAL')),
    CONSTRAINT ck_cc_proposals_price CHECK (list_price > 0),
    CONSTRAINT ck_cc_proposals_discount CHECK (discount_percent >= 0 AND discount_percent <= 100),
    CONSTRAINT ck_cc_proposals_status CHECK (status IN ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'REJECTED', 'SENT',
                                                        'ACCEPTED', 'DECLINED', 'WITHDRAWN'))
);
CREATE INDEX ix_cc_proposals_opportunity ON control_center.proposals (opportunity_id);
CREATE INDEX ix_cc_proposals_created_by ON control_center.proposals (created_by);

-- Each submission asks again: a proposal's current requests are those of its latest submission.
CREATE TABLE control_center.proposal_approvals (
    proposal_id uuid NOT NULL REFERENCES control_center.proposals (id),
    request_id uuid NOT NULL UNIQUE REFERENCES control_center.approval_requests (id),
    submission integer NOT NULL,
    PRIMARY KEY (proposal_id, request_id)
);

ALTER TABLE control_center.discount_limits ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.leads ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.opportunities ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.sales_activities ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.proposals ENABLE ROW LEVEL SECURITY;
ALTER TABLE control_center.proposal_approvals ENABLE ROW LEVEL SECURITY;

INSERT INTO control_center.notification_types (code, name, description, position) VALUES
    ('SALES_ASSIGNED', 'A lead or deal is given to me', 'Someone gives you a lead or a deal.', 11),
    ('PROPOSAL_DECIDED', 'My proposal''s discount is decided', 'Every approval a proposal''s discount needs is given, or one is refused.', 12);

-- Rules ---------------------------------------------------------------------------------------------------------------

-- The approval rules a discount needs.
CREATE FUNCTION control_center.discount_rules_for(p_percent numeric) RETURNS uuid[]
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT COALESCE(array_agg(l.rule_id ORDER BY l.above_percent), '{}')
    FROM control_center.discount_limits l JOIN control_center.approval_rules r ON r.id = l.rule_id AND r.active
    WHERE p_percent > l.above_percent;
$$;

-- Whether a proposal has every approval its discount needs, from its latest submission.
-- A proposal not yet stored has no approvals at all.
CREATE FUNCTION control_center.proposal_cleared(p_proposal uuid, p_discount numeric) RETURNS boolean
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT NOT EXISTS (
        SELECT 1 FROM unnest(control_center.discount_rules_for(p_discount)) needed(rule_id)
        WHERE NOT EXISTS (
            SELECT 1 FROM control_center.proposal_approvals pa
            JOIN control_center.approval_requests q ON q.id = pa.request_id
            WHERE pa.proposal_id = p_proposal AND q.rule_id = needed.rule_id AND q.status = 'APPROVED'
              AND pa.submission = (SELECT max(submission) FROM control_center.proposal_approvals
                                   WHERE proposal_id = p_proposal)));
$$;

-- The lock: what is priced cannot change once submitted, and nothing reaches the customer uncleared. For every caller.
CREATE FUNCTION control_center.proposal_guard() RETURNS trigger
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'a proposal is never removed: withdraw it' USING ERRCODE = 'check_violation';
    END IF;
    IF TG_OP = 'UPDATE' AND OLD.status NOT IN ('DRAFT', 'REJECTED')
       AND (NEW.plan_code, NEW.billing_period, NEW.list_price, NEW.discount_percent, NEW.valid_until)
           IS DISTINCT FROM (OLD.plan_code, OLD.billing_period, OLD.list_price, OLD.discount_percent, OLD.valid_until) THEN
        RAISE EXCEPTION 'proposal % is submitted: its price cannot change', OLD.number
            USING ERRCODE = 'check_violation', HINT = 'LOCKED';
    END IF;
    IF NEW.status IN ('APPROVED', 'SENT', 'ACCEPTED') AND NOT control_center.proposal_cleared(NEW.id, NEW.discount_percent) THEN
        RAISE EXCEPTION 'proposal % lacks an approval its discount needs', NEW.number
            USING ERRCODE = 'check_violation', HINT = 'UNAPPROVED';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER trg_proposals_guard BEFORE UPDATE OR DELETE ON control_center.proposals
    FOR EACH ROW EXECUTE FUNCTION control_center.proposal_guard();
CREATE TRIGGER trg_proposals_guard_new BEFORE INSERT ON control_center.proposals
    FOR EACH ROW WHEN (NEW.status <> 'DRAFT') EXECUTE FUNCTION control_center.proposal_guard();

-- Requests of a proposal still waiting, withdrawn in the requester's name as slice 2b records a withdrawal.
CREATE FUNCTION control_center.withdraw_discount_requests(p_proposal uuid, p_note text) RETURNS void
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    waiting record;
BEGIN
    FOR waiting IN
        SELECT q.id, q.requested_by FROM control_center.approval_requests q
        JOIN control_center.proposal_approvals pa ON pa.request_id = q.id
        WHERE pa.proposal_id = p_proposal AND q.status = 'PENDING'
        FOR UPDATE OF q
    LOOP
        INSERT INTO control_center.approval_actions (request_id, actor_id, action, note)
        VALUES (waiting.id, waiting.requested_by, 'WITHDRAWN', p_note);
        UPDATE control_center.approval_requests SET status = 'WITHDRAWN', decided_at = now() WHERE id = waiting.id;
    END LOOP;
END;
$$;

-- When a discount's requests are decided, so is the proposal: all approved clears it, one refused sends it back, and a
-- withdrawn request leaves it a draft again.
CREATE FUNCTION control_center.on_discount_decided() RETURNS trigger
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    proposal control_center.proposals%ROWTYPE;
    latest integer;
BEGIN
    SELECT p.* INTO proposal FROM control_center.proposals p
    JOIN control_center.proposal_approvals pa ON pa.proposal_id = p.id
    WHERE pa.request_id = NEW.id FOR UPDATE OF p;
    IF NOT FOUND OR proposal.status <> 'PENDING_APPROVAL' THEN
        RETURN NULL;
    END IF;
    SELECT max(submission) INTO latest FROM control_center.proposal_approvals WHERE proposal_id = proposal.id;
    IF NOT EXISTS (SELECT 1 FROM control_center.proposal_approvals WHERE request_id = NEW.id AND submission = latest) THEN
        RETURN NULL;
    END IF;
    IF NEW.status = 'REJECTED' THEN
        UPDATE control_center.proposals SET status = 'REJECTED', version = version + 1, updated_at = now() WHERE id = proposal.id;
    ELSIF NEW.status = 'WITHDRAWN' THEN
        UPDATE control_center.proposals SET status = 'DRAFT', version = version + 1, updated_at = now() WHERE id = proposal.id;
    ELSIF control_center.proposal_cleared(proposal.id, proposal.discount_percent) THEN
        UPDATE control_center.proposals SET status = 'APPROVED', version = version + 1, updated_at = now() WHERE id = proposal.id;
    ELSE
        RETURN NULL;
    END IF;
    -- Any other request of the same submission still waiting is no longer needed.
    IF NEW.status IN ('REJECTED', 'WITHDRAWN') THEN
        PERFORM control_center.withdraw_discount_requests(proposal.id, 'Another approval of this discount was not given.');
    END IF;
    PERFORM control_center.notify(ARRAY[proposal.created_by], NULL, 'PROPOSAL_DECIDED',
        proposal.number || CASE NEW.status WHEN 'REJECTED' THEN ': the discount was refused'
                                           WHEN 'WITHDRAWN' THEN ': back to a draft'
                                           ELSE ': the discount is approved' END,
        proposal.plan_name || ', ' || proposal.discount_percent || '% off', '/platform/sales/proposals/' || proposal.id);
    INSERT INTO control_center.sales_activities (opportunity_id, kind, body, author_id)
    VALUES (proposal.opportunity_id, 'PROPOSAL', proposal.number || CASE NEW.status WHEN 'REJECTED' THEN ': discount refused'
            WHEN 'WITHDRAWN' THEN ': back to a draft' ELSE ': discount approved' END, proposal.created_by);
    RETURN NULL;
END;
$$;
CREATE TRIGGER trg_approval_requests_discount AFTER UPDATE OF status ON control_center.approval_requests
    FOR EACH ROW WHEN (OLD.status = 'PENDING' AND NEW.status <> 'PENDING')
    EXECUTE FUNCTION control_center.on_discount_decided();

CREATE FUNCTION control_center.on_sales_owner() RETURNS trigger
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    actor uuid := control_center.my_employee();
    kind text := CASE TG_TABLE_NAME WHEN 'leads' THEN 'lead' ELSE 'deal' END;
BEGIN
    PERFORM control_center.notify(ARRAY[NEW.owner_id], actor, 'SALES_ASSIGNED',
        'A ' || kind || ' was given to you: ' || NEW.number,
        COALESCE(to_jsonb(NEW) ->> 'name', NEW.company),
        '/platform/sales/' || CASE TG_TABLE_NAME WHEN 'leads' THEN 'leads/' ELSE 'opportunities/' END || NEW.id);
    RETURN NULL;
END;
$$;
CREATE TRIGGER trg_leads_owner_new AFTER INSERT ON control_center.leads
    FOR EACH ROW EXECUTE FUNCTION control_center.on_sales_owner();
CREATE TRIGGER trg_leads_owner AFTER UPDATE OF owner_id ON control_center.leads
    FOR EACH ROW WHEN (OLD.owner_id IS DISTINCT FROM NEW.owner_id) EXECUTE FUNCTION control_center.on_sales_owner();
CREATE TRIGGER trg_opportunities_owner_new AFTER INSERT ON control_center.opportunities
    FOR EACH ROW EXECUTE FUNCTION control_center.on_sales_owner();
CREATE TRIGGER trg_opportunities_owner AFTER UPDATE OF owner_id ON control_center.opportunities
    FOR EACH ROW WHEN (OLD.owner_id IS DISTINCT FROM NEW.owner_id) EXECUTE FUNCTION control_center.on_sales_owner();

-- General approval requests may not name a rule that only a record asks for.
CREATE OR REPLACE FUNCTION control_center.approval_create(p_rule uuid, p_title text, p_details text, p_department uuid, p_team uuid) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    rule control_center.approval_rules%ROWTYPE;
    problem text;
    request uuid;
BEGIN
    PERFORM require_platform_admin();
    PERFORM control_center.require('CC_APPROVAL_REQUEST');
    IF control_center.my_employee() IS NULL THEN
        RAISE EXCEPTION 'platform permission required' USING ERRCODE = 'insufficient_privilege';
    END IF;
    problem := control_center.task_place_problem(p_department, p_team);
    IF problem IS NOT NULL THEN
        RETURN problem;
    END IF;
    SELECT * INTO rule FROM control_center.approval_rules WHERE id = p_rule AND active AND asked_directly;
    IF NOT FOUND OR (rule.department_id IS NOT NULL AND rule.department_id IS DISTINCT FROM p_department) THEN
        RETURN 'UNKNOWN_RULE';
    END IF;
    INSERT INTO control_center.approval_requests (rule_id, approver_permission, approvals_needed, self_approval, title,
                                                  details, department_id, team_id, requested_by)
    VALUES (rule.id, rule.approver_permission, rule.approvals_needed, rule.self_approval, btrim(p_title),
            NULLIF(btrim(p_details), ''), p_department, p_team, control_center.my_employee())
    RETURNING id INTO request;
    RETURN request::text;
END;
$$;

DROP FUNCTION control_center.approval_rule_list();
CREATE FUNCTION control_center.approval_rule_list() RETURNS TABLE(id uuid, code text, name text, description text, department_id uuid, department_name text, approver_permission text, approvals_needed integer, self_approval boolean, active boolean, version bigint, requests bigint, asked_directly boolean)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM require_platform_admin();
    RETURN QUERY
    SELECT r.id, r.code, r.name, r.description, r.department_id, d.name, r.approver_permission, r.approvals_needed,
           r.self_approval, r.active, r.version,
           (SELECT count(*) FROM control_center.approval_requests q WHERE q.rule_id = r.id), r.asked_directly
    FROM control_center.approval_rules r LEFT JOIN control_center.departments d ON d.id = r.department_id
    ORDER BY r.active DESC, r.name;
END;
$$;

-- Access ----------------------------------------------------------------------------------------------------------------

CREATE FUNCTION control_center.sales_sees(p_owner uuid) RETURNS boolean
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT (control_center.allowed('CC_SALES_WORK') AND p_owner = control_center.my_employee())
        OR control_center.allowed('CC_SALES_VIEW_ALL') OR control_center.allowed('CC_SALES_MANAGE');
$$;

CREATE FUNCTION control_center.sales_works(p_owner uuid) RETURNS boolean
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT (control_center.allowed('CC_SALES_WORK') AND p_owner = control_center.my_employee())
        OR control_center.allowed('CC_SALES_MANAGE');
$$;

-- Who works on sales, and so may own a lead or deal.
CREATE FUNCTION control_center.sales_person(p_employee uuid) RETURNS boolean
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT EXISTS (SELECT 1 FROM control_center.employees e
                   JOIN platform_admins a ON a.user_id = e.user_id AND a.deactivated_at IS NULL
                   WHERE e.id = p_employee AND e.status <> 'EXITED'
                     AND 'CC_SALES_WORK' IN (SELECT control_center.user_permissions(e.user_id)));
$$;

CREATE FUNCTION control_center.sales_people() RETURNS TABLE(id uuid, full_name text, me boolean)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    IF NOT (control_center.allowed('CC_SALES_WORK') OR control_center.allowed('CC_SALES_VIEW_ALL')) THEN
        PERFORM control_center.require('CC_SALES_WORK');
    END IF;
    RETURN QUERY
    SELECT e.id, e.full_name, e.id = control_center.my_employee()
    FROM control_center.employees e
    WHERE control_center.sales_person(e.id)
    ORDER BY e.full_name, e.id;
END;
$$;

-- Leads -----------------------------------------------------------------------------------------------------------------

CREATE FUNCTION control_center.lead_rows() RETURNS TABLE(id uuid, number text, company text, contact_name text, email text,
        phone text, source text, status text, notes text, tenant_id uuid, organisation text, owner_id uuid,
        owner_name text, opportunity_id uuid, created_at timestamp with time zone, updated_at timestamp with time zone,
        version bigint)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT l.id, l.number, l.company, l.contact_name, l.email, l.phone, l.source, l.status, l.notes, l.organisation_id, t.name,
           l.owner_id, control_center.employee_name(l.owner_id), o.id, l.created_at, l.updated_at, l.version
    FROM control_center.leads l
    LEFT JOIN tenants t ON t.id = l.organisation_id
    LEFT JOIN control_center.opportunities o ON o.lead_id = l.id;
$$;

CREATE FUNCTION control_center.lead_page(p_view text, p_status text, p_search text, p_limit integer, p_offset integer)
    RETURNS TABLE(id uuid, number text, company text, contact_name text, email text, phone text, source text, status text,
        notes text, tenant_id uuid, organisation text, owner_id uuid, owner_name text, opportunity_id uuid,
        created_at timestamp with time zone, updated_at timestamp with time zone, version bigint, total bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
DECLARE
    needle text := NULLIF(lower(btrim(p_search)), '');
BEGIN
    IF NOT (control_center.allowed('CC_SALES_WORK') OR control_center.allowed('CC_SALES_VIEW_ALL')) THEN
        PERFORM control_center.require('CC_SALES_WORK');
    END IF;
    RETURN QUERY
    SELECT r.*, count(*) OVER () FROM control_center.lead_rows() r
    WHERE control_center.sales_sees(r.owner_id)
      AND (COALESCE(p_view, 'MINE') <> 'MINE' OR r.owner_id = control_center.my_employee())
      AND (p_status IS NULL OR r.status = p_status)
      AND (needle IS NULL OR lower(r.number) = needle OR position(needle IN lower(r.company)) > 0
           OR position(needle IN lower(COALESCE(r.contact_name, ''))) > 0 OR lower(COALESCE(r.email, '')) = needle)
    ORDER BY r.updated_at DESC, r.id
    LIMIT p_limit OFFSET p_offset;
END;
$$;

CREATE FUNCTION control_center.lead_get(p_id uuid) RETURNS TABLE(id uuid, number text, company text, contact_name text,
        email text, phone text, source text, status text, notes text, tenant_id uuid, organisation text, owner_id uuid,
        owner_name text, opportunity_id uuid, created_at timestamp with time zone, updated_at timestamp with time zone,
        version bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    RETURN QUERY SELECT r.* FROM control_center.lead_rows() r WHERE r.id = p_id AND control_center.sales_sees(r.owner_id);
END;
$$;

CREATE FUNCTION control_center.lead_problem(p_company text, p_source text, p_status text, p_tenant uuid) RETURNS text
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT CASE
        WHEN p_company IS NULL OR length(btrim(p_company)) NOT BETWEEN 1 AND 200 THEN 'COMPANY'
        WHEN p_source NOT IN ('WEBSITE', 'REFERRAL', 'EVENT', 'OUTBOUND', 'PARTNER', 'OTHER') THEN 'SOURCE'
        WHEN p_status NOT IN ('NEW', 'CONTACTED', 'QUALIFIED', 'DISQUALIFIED') THEN 'LEAD_STATUS'
        WHEN p_tenant IS NOT NULL AND NOT EXISTS (SELECT 1 FROM tenants WHERE id = p_tenant) THEN 'UNKNOWN_ORGANISATION'
    END;
$$;

-- p_owner null: the caller. Giving it to someone else needs CC_SALES_MANAGE.
CREATE FUNCTION control_center.lead_create(p_company text, p_contact text, p_email text, p_phone text, p_source text,
        p_notes text, p_tenant uuid, p_owner uuid) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.my_employee();
    owner uuid := COALESCE(p_owner, control_center.my_employee());
    problem text := control_center.lead_problem(p_company, p_source, 'NEW', p_tenant);
    lead uuid;
BEGIN
    PERFORM control_center.require('CC_SALES_WORK');
    IF problem IS NOT NULL THEN
        RETURN problem;
    END IF;
    IF owner <> me AND NOT control_center.allowed('CC_SALES_MANAGE') THEN
        RETURN 'NOT_YOURS';
    END IF;
    IF NOT control_center.sales_person(owner) THEN
        RETURN 'NOT_SALES';
    END IF;
    INSERT INTO control_center.leads (company, contact_name, email, phone, source, notes, organisation_id, owner_id, created_by)
    VALUES (btrim(p_company), NULLIF(btrim(p_contact), ''), NULLIF(lower(btrim(p_email)), ''), NULLIF(btrim(p_phone), ''),
            p_source, NULLIF(btrim(p_notes), ''), p_tenant, owner, me)
    RETURNING id INTO lead;
    RETURN lead::text;
END;
$$;

CREATE FUNCTION control_center.lead_change(p_id uuid, p_version bigint, p_company text, p_contact text, p_email text,
        p_phone text, p_source text, p_status text, p_notes text, p_tenant uuid) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    lead control_center.leads%ROWTYPE;
    problem text := control_center.lead_problem(p_company, p_source, p_status, p_tenant);
BEGIN
    PERFORM control_center.require('CC_SALES_WORK');
    SELECT * INTO lead FROM control_center.leads WHERE id = p_id FOR UPDATE;
    IF NOT FOUND OR NOT control_center.sales_sees(lead.owner_id) THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF NOT control_center.sales_works(lead.owner_id) THEN
        RETURN 'READ_ONLY';
    END IF;
    IF lead.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    IF lead.status = 'CONVERTED' THEN
        RETURN 'CONVERTED';
    END IF;
    IF problem IS NOT NULL THEN
        RETURN problem;
    END IF;
    UPDATE control_center.leads SET company = btrim(p_company), contact_name = NULLIF(btrim(p_contact), ''),
        email = NULLIF(lower(btrim(p_email)), ''), phone = NULLIF(btrim(p_phone), ''), source = p_source,
        status = p_status, notes = NULLIF(btrim(p_notes), ''), organisation_id = p_tenant, version = version + 1, updated_at = now()
    WHERE id = p_id;
    IF lead.status <> p_status THEN
        INSERT INTO control_center.sales_activities (lead_id, kind, body, author_id)
        VALUES (p_id, 'STAGE', 'Status: ' || initcap(replace(lead.status, '_', ' ')) || ' to '
                || initcap(replace(p_status, '_', ' ')), control_center.my_employee());
    END IF;
    RETURN 'OK';
END;
$$;

-- A qualified lead becomes a deal, owned by whoever owns the lead.
CREATE FUNCTION control_center.lead_convert(p_id uuid, p_version bigint, p_name text, p_value numeric, p_close date) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    lead control_center.leads%ROWTYPE;
    deal uuid;
BEGIN
    PERFORM control_center.require('CC_SALES_WORK');
    SELECT * INTO lead FROM control_center.leads WHERE id = p_id FOR UPDATE;
    IF NOT FOUND OR NOT control_center.sales_sees(lead.owner_id) THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF NOT control_center.sales_works(lead.owner_id) THEN
        RETURN 'READ_ONLY';
    END IF;
    IF lead.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    IF lead.status IN ('CONVERTED', 'DISQUALIFIED') THEN
        RETURN 'CONVERTED';
    END IF;
    IF p_name IS NULL OR length(btrim(p_name)) NOT BETWEEN 1 AND 200 THEN
        RETURN 'NAME';
    END IF;
    IF p_value IS NULL OR p_value < 0 THEN
        RETURN 'VALUE';
    END IF;
    UPDATE control_center.leads SET status = 'CONVERTED', version = version + 1, updated_at = now() WHERE id = p_id;
    INSERT INTO control_center.opportunities (name, company, lead_id, organisation_id, value, expected_close_on, owner_id, created_by)
    VALUES (btrim(p_name), lead.company, lead.id, lead.organisation_id, p_value, p_close, lead.owner_id, control_center.my_employee())
    RETURNING id INTO deal;
    INSERT INTO control_center.sales_activities (lead_id, kind, body, author_id)
    VALUES (p_id, 'STAGE', 'Converted to a deal', control_center.my_employee());
    -- The deal's history starts with the lead's.
    INSERT INTO control_center.sales_activities (opportunity_id, kind, body, occurred_at, author_id, created_at)
    SELECT deal, kind, body, occurred_at, author_id, created_at FROM control_center.sales_activities WHERE lead_id = p_id;
    RETURN deal::text;
END;
$$;

-- Deals -----------------------------------------------------------------------------------------------------------------

CREATE FUNCTION control_center.opportunity_rows() RETURNS TABLE(id uuid, number text, name text, company text, lead_id uuid,
        lead_number text, tenant_id uuid, organisation text, stage text, value numeric, expected_close_on date,
        lost_reason text, closed_at timestamp with time zone, owner_id uuid, owner_name text, proposals bigint,
        created_at timestamp with time zone, updated_at timestamp with time zone, version bigint)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT o.id, o.number, o.name, o.company, o.lead_id, l.number, o.organisation_id, t.name, o.stage, o.value,
           o.expected_close_on, o.lost_reason, o.closed_at, o.owner_id, control_center.employee_name(o.owner_id),
           (SELECT count(*) FROM control_center.proposals p WHERE p.opportunity_id = o.id), o.created_at, o.updated_at,
           o.version
    FROM control_center.opportunities o
    LEFT JOIN control_center.leads l ON l.id = o.lead_id
    LEFT JOIN tenants t ON t.id = o.organisation_id;
$$;

CREATE FUNCTION control_center.opportunity_page(p_view text, p_stage text, p_search text, p_limit integer, p_offset integer)
    RETURNS TABLE(id uuid, number text, name text, company text, lead_id uuid, lead_number text, tenant_id uuid,
        organisation text, stage text, value numeric, expected_close_on date, lost_reason text,
        closed_at timestamp with time zone, owner_id uuid, owner_name text, proposals bigint,
        created_at timestamp with time zone, updated_at timestamp with time zone, version bigint, total bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
DECLARE
    needle text := NULLIF(lower(btrim(p_search)), '');
BEGIN
    IF NOT (control_center.allowed('CC_SALES_WORK') OR control_center.allowed('CC_SALES_VIEW_ALL')) THEN
        PERFORM control_center.require('CC_SALES_WORK');
    END IF;
    RETURN QUERY
    SELECT r.*, count(*) OVER () FROM control_center.opportunity_rows() r
    WHERE control_center.sales_sees(r.owner_id)
      AND (COALESCE(p_view, 'MINE') <> 'MINE' OR r.owner_id = control_center.my_employee())
      AND (p_stage IS NULL OR r.stage = p_stage OR (p_stage = 'OPEN' AND r.stage NOT IN ('WON', 'LOST')))
      AND (needle IS NULL OR lower(r.number) = needle OR position(needle IN lower(r.name)) > 0
           OR position(needle IN lower(r.company)) > 0)
    ORDER BY r.stage IN ('WON', 'LOST'), r.expected_close_on NULLS LAST, r.updated_at DESC, r.id
    LIMIT p_limit OFFSET p_offset;
END;
$$;

CREATE FUNCTION control_center.opportunity_get(p_id uuid) RETURNS TABLE(id uuid, number text, name text, company text,
        lead_id uuid, lead_number text, tenant_id uuid, organisation text, stage text, value numeric,
        expected_close_on date, lost_reason text, closed_at timestamp with time zone, owner_id uuid, owner_name text,
        proposals bigint, created_at timestamp with time zone, updated_at timestamp with time zone, version bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    RETURN QUERY SELECT r.* FROM control_center.opportunity_rows() r WHERE r.id = p_id AND control_center.sales_sees(r.owner_id);
END;
$$;

-- What is open in each stage, and its value, of what the caller may see.
CREATE FUNCTION control_center.sales_pipeline(p_view text) RETURNS TABLE(stage text, deals bigint, value numeric)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    IF NOT (control_center.allowed('CC_SALES_WORK') OR control_center.allowed('CC_SALES_VIEW_ALL')) THEN
        PERFORM control_center.require('CC_SALES_WORK');
    END IF;
    RETURN QUERY
    SELECT s.stage, count(o.id), COALESCE(sum(o.value), 0)
    FROM unnest(ARRAY['PROSPECTING', 'DEMO', 'PROPOSAL', 'NEGOTIATION', 'WON', 'LOST']) WITH ORDINALITY s(stage, position)
    LEFT JOIN control_center.opportunities o ON o.stage = s.stage AND control_center.sales_sees(o.owner_id)
        AND (COALESCE(p_view, 'MINE') <> 'MINE' OR o.owner_id = control_center.my_employee())
    GROUP BY s.stage, s.position
    ORDER BY s.position;
END;
$$;

CREATE FUNCTION control_center.opportunity_create(p_name text, p_company text, p_tenant uuid, p_value numeric, p_close date,
        p_owner uuid) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.my_employee();
    owner uuid := COALESCE(p_owner, control_center.my_employee());
    deal uuid;
BEGIN
    PERFORM control_center.require('CC_SALES_WORK');
    IF p_name IS NULL OR length(btrim(p_name)) NOT BETWEEN 1 AND 200 THEN
        RETURN 'NAME';
    END IF;
    IF p_company IS NULL OR length(btrim(p_company)) NOT BETWEEN 1 AND 200 THEN
        RETURN 'COMPANY';
    END IF;
    IF p_value IS NULL OR p_value < 0 THEN
        RETURN 'VALUE';
    END IF;
    IF p_tenant IS NOT NULL AND NOT EXISTS (SELECT 1 FROM tenants WHERE id = p_tenant) THEN
        RETURN 'UNKNOWN_ORGANISATION';
    END IF;
    IF owner <> me AND NOT control_center.allowed('CC_SALES_MANAGE') THEN
        RETURN 'NOT_YOURS';
    END IF;
    IF NOT control_center.sales_person(owner) THEN
        RETURN 'NOT_SALES';
    END IF;
    INSERT INTO control_center.opportunities (name, company, organisation_id, value, expected_close_on, owner_id, created_by)
    VALUES (btrim(p_name), btrim(p_company), p_tenant, p_value, p_close, owner, me)
    RETURNING id INTO deal;
    RETURN deal::text;
END;
$$;

-- A deal is won only by a proposal the customer accepted; it is lost with a reason. Neither comes back.
CREATE FUNCTION control_center.opportunity_change(p_id uuid, p_version bigint, p_name text, p_value numeric, p_close date,
        p_tenant uuid, p_stage text, p_lost_reason text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    deal control_center.opportunities%ROWTYPE;
BEGIN
    PERFORM control_center.require('CC_SALES_WORK');
    SELECT * INTO deal FROM control_center.opportunities WHERE id = p_id FOR UPDATE;
    IF NOT FOUND OR NOT control_center.sales_sees(deal.owner_id) THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF NOT control_center.sales_works(deal.owner_id) THEN
        RETURN 'READ_ONLY';
    END IF;
    IF deal.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    IF deal.stage IN ('WON', 'LOST') THEN
        RETURN 'CLOSED_DEAL';
    END IF;
    IF p_name IS NULL OR length(btrim(p_name)) NOT BETWEEN 1 AND 200 THEN
        RETURN 'NAME';
    END IF;
    IF p_value IS NULL OR p_value < 0 THEN
        RETURN 'VALUE';
    END IF;
    IF p_tenant IS NOT NULL AND NOT EXISTS (SELECT 1 FROM tenants WHERE id = p_tenant) THEN
        RETURN 'UNKNOWN_ORGANISATION';
    END IF;
    IF p_stage NOT IN ('PROSPECTING', 'DEMO', 'PROPOSAL', 'NEGOTIATION', 'LOST') THEN
        RETURN 'STAGE';
    END IF;
    IF p_stage = 'LOST' AND (p_lost_reason IS NULL OR length(btrim(p_lost_reason)) = 0) THEN
        RETURN 'LOST_REASON';
    END IF;
    UPDATE control_center.opportunities SET name = btrim(p_name), value = p_value, expected_close_on = p_close,
        organisation_id = p_tenant, stage = p_stage,
        lost_reason = CASE WHEN p_stage = 'LOST' THEN btrim(p_lost_reason) END,
        closed_at = CASE WHEN p_stage = 'LOST' THEN now() END, version = version + 1, updated_at = now()
    WHERE id = p_id;
    IF deal.stage <> p_stage THEN
        INSERT INTO control_center.sales_activities (opportunity_id, kind, body, author_id)
        VALUES (p_id, 'STAGE', 'Stage: ' || initcap(deal.stage) || ' to ' || initcap(p_stage)
                || CASE WHEN p_stage = 'LOST' THEN ', because ' || btrim(p_lost_reason) ELSE '' END,
                control_center.my_employee());
    END IF;
    RETURN 'OK';
END;
$$;

-- p_kind LEAD or DEAL.
CREATE FUNCTION control_center.sales_reassign(p_kind text, p_id uuid, p_owner uuid) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    current_owner uuid;
BEGIN
    PERFORM control_center.require('CC_SALES_MANAGE');
    IF p_kind = 'LEAD' THEN
        SELECT owner_id INTO current_owner FROM control_center.leads WHERE id = p_id FOR UPDATE;
    ELSE
        SELECT owner_id INTO current_owner FROM control_center.opportunities WHERE id = p_id FOR UPDATE;
    END IF;
    IF current_owner IS NULL THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF NOT control_center.sales_person(p_owner) THEN
        RETURN 'NOT_SALES';
    END IF;
    IF current_owner = p_owner THEN
        RETURN 'OK';
    END IF;
    IF p_kind = 'LEAD' THEN
        UPDATE control_center.leads SET owner_id = p_owner, version = version + 1, updated_at = now() WHERE id = p_id;
        INSERT INTO control_center.sales_activities (lead_id, kind, body, author_id)
        VALUES (p_id, 'OWNER', 'Given to ' || control_center.employee_name(p_owner) || ', from '
                || control_center.employee_name(current_owner), control_center.my_employee());
    ELSE
        UPDATE control_center.opportunities SET owner_id = p_owner, version = version + 1, updated_at = now() WHERE id = p_id;
        INSERT INTO control_center.sales_activities (opportunity_id, kind, body, author_id)
        VALUES (p_id, 'OWNER', 'Given to ' || control_center.employee_name(p_owner) || ', from '
                || control_center.employee_name(current_owner), control_center.my_employee());
    END IF;
    RETURN 'OK';
END;
$$;

-- Activities ------------------------------------------------------------------------------------------------------------

CREATE FUNCTION control_center.sales_activities_of(p_kind text, p_id uuid) RETURNS TABLE(id uuid, kind text, body text,
        occurred_at timestamp with time zone, author text)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
DECLARE
    owner uuid;
BEGIN
    owner := CASE p_kind WHEN 'LEAD' THEN (SELECT owner_id FROM control_center.leads WHERE id = p_id)
                         ELSE (SELECT owner_id FROM control_center.opportunities WHERE id = p_id) END;
    IF owner IS NULL OR NOT control_center.sales_sees(owner) THEN
        RETURN;
    END IF;
    RETURN QUERY
    SELECT a.id, a.kind, a.body, a.occurred_at, control_center.employee_name(a.author_id)
    FROM control_center.sales_activities a
    WHERE (p_kind = 'LEAD' AND a.lead_id = p_id) OR (p_kind <> 'LEAD' AND a.opportunity_id = p_id)
    ORDER BY a.occurred_at DESC, a.created_at DESC;
END;
$$;

CREATE FUNCTION control_center.sales_activity_add(p_kind text, p_id uuid, p_type text, p_body text, p_at timestamp with time zone) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    owner uuid;
BEGIN
    PERFORM control_center.require('CC_SALES_WORK');
    owner := CASE p_kind WHEN 'LEAD' THEN (SELECT owner_id FROM control_center.leads WHERE id = p_id)
                         ELSE (SELECT owner_id FROM control_center.opportunities WHERE id = p_id) END;
    IF owner IS NULL OR NOT control_center.sales_sees(owner) THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF NOT control_center.sales_works(owner) THEN
        RETURN 'READ_ONLY';
    END IF;
    IF p_type NOT IN ('CALL', 'EMAIL', 'MEETING', 'NOTE') THEN
        RETURN 'ACTIVITY';
    END IF;
    IF p_body IS NULL OR length(btrim(p_body)) NOT BETWEEN 1 AND 4000 THEN
        RETURN 'BODY';
    END IF;
    IF p_at IS NOT NULL AND p_at > now() + INTERVAL '5 minutes' THEN
        RETURN 'FUTURE';
    END IF;
    INSERT INTO control_center.sales_activities (lead_id, opportunity_id, kind, body, occurred_at, author_id)
    VALUES (CASE WHEN p_kind = 'LEAD' THEN p_id END, CASE WHEN p_kind <> 'LEAD' THEN p_id END, p_type, btrim(p_body),
            COALESCE(p_at, now()), control_center.my_employee());
    RETURN 'OK';
END;
$$;

-- Proposals -------------------------------------------------------------------------------------------------------------

CREATE FUNCTION control_center.proposal_rows() RETURNS TABLE(id uuid, number text, opportunity_id uuid,
        opportunity_number text, opportunity_name text, company text, owner_id uuid, plan_code text, plan_name text,
        billing_period text, list_price numeric, discount_percent numeric, net_price numeric, valid_until date,
        notes text, status text, submitted_at timestamp with time zone, created_by_name text,
        created_at timestamp with time zone, updated_at timestamp with time zone, version bigint)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT p.id, p.number, o.id, o.number, o.name, o.company, o.owner_id, p.plan_code, p.plan_name, p.billing_period,
           p.list_price, p.discount_percent, p.net_price, p.valid_until, p.notes, p.status, p.submitted_at,
           control_center.employee_name(p.created_by), p.created_at, p.updated_at, p.version
    FROM control_center.proposals p JOIN control_center.opportunities o ON o.id = p.opportunity_id;
$$;

CREATE FUNCTION control_center.proposals_of(p_opportunity uuid) RETURNS TABLE(id uuid, number text, opportunity_id uuid,
        opportunity_number text, opportunity_name text, company text, owner_id uuid, plan_code text, plan_name text,
        billing_period text, list_price numeric, discount_percent numeric, net_price numeric, valid_until date,
        notes text, status text, submitted_at timestamp with time zone, created_by_name text,
        created_at timestamp with time zone, updated_at timestamp with time zone, version bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    RETURN QUERY SELECT r.* FROM control_center.proposal_rows() r
    WHERE (p_opportunity IS NULL OR r.opportunity_id = p_opportunity) AND control_center.sales_sees(r.owner_id)
    ORDER BY r.created_at DESC, r.id;
END;
$$;

-- What each approval of a proposal's latest submission says.
CREATE FUNCTION control_center.proposal_approvals_of(p_id uuid) RETURNS TABLE(request_id uuid, number text, rule_name text,
        status text, decided_at timestamp with time zone)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    IF NOT EXISTS (SELECT 1 FROM control_center.proposal_rows() r WHERE r.id = p_id AND control_center.sales_sees(r.owner_id)) THEN
        RETURN;
    END IF;
    RETURN QUERY
    SELECT q.id, q.number, ru.name, q.status, q.decided_at
    FROM control_center.proposal_approvals pa
    JOIN control_center.approval_requests q ON q.id = pa.request_id
    JOIN control_center.approval_rules ru ON ru.id = q.rule_id
    WHERE pa.proposal_id = p_id
      AND pa.submission = (SELECT max(submission) FROM control_center.proposal_approvals WHERE proposal_id = p_id)
    ORDER BY ru.name;
END;
$$;

-- The plans a proposal can offer, with their list prices.
CREATE FUNCTION control_center.sales_plans() RETURNS TABLE(code text, name text, monthly_price numeric, annual_price numeric)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM control_center.require('CC_SALES_WORK');
    RETURN QUERY
    SELECT p.code, p.name, p.monthly_price, p.annual_price FROM subscription_plans p
    WHERE p.active AND p.archived_at IS NULL
    ORDER BY p.display_order, p.name;
END;
$$;

-- A plan with a list price takes it; one without, such as Enterprise, needs a price entered.
CREATE FUNCTION control_center.proposal_price(p_plan text, p_period text, p_price numeric) RETURNS numeric
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT COALESCE(CASE p_period WHEN 'MONTHLY' THEN monthly_price ELSE annual_price END, p_price)
    FROM subscription_plans WHERE code = p_plan AND active AND archived_at IS NULL;
$$;

CREATE FUNCTION control_center.proposal_save(p_id uuid, p_version bigint, p_opportunity uuid, p_plan text, p_period text,
        p_price numeric, p_discount numeric, p_valid date, p_notes text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    deal control_center.opportunities%ROWTYPE;
    proposal control_center.proposals%ROWTYPE;
    price numeric;
BEGIN
    PERFORM control_center.require('CC_SALES_WORK');
    IF p_id IS NOT NULL THEN
        SELECT * INTO proposal FROM control_center.proposals WHERE id = p_id FOR UPDATE;
        IF NOT FOUND THEN
            RETURN 'NOT_FOUND';
        END IF;
    END IF;
    SELECT * INTO deal FROM control_center.opportunities WHERE id = COALESCE(proposal.opportunity_id, p_opportunity) FOR UPDATE;
    IF NOT FOUND OR NOT control_center.sales_sees(deal.owner_id) THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF NOT control_center.sales_works(deal.owner_id) THEN
        RETURN 'READ_ONLY';
    END IF;
    IF deal.stage IN ('WON', 'LOST') THEN
        RETURN 'CLOSED_DEAL';
    END IF;
    IF p_id IS NOT NULL THEN
        IF proposal.version <> p_version THEN
            RETURN 'STALE';
        END IF;
        IF proposal.status NOT IN ('DRAFT', 'REJECTED') THEN
            RETURN 'LOCKED';
        END IF;
    END IF;
    IF p_period NOT IN ('MONTHLY', 'ANNUAL') THEN
        RETURN 'PERIOD';
    END IF;
    price := control_center.proposal_price(p_plan, p_period, p_price);
    IF price IS NULL OR price <= 0 THEN
        RETURN 'PRICE';
    END IF;
    IF p_discount IS NULL OR p_discount < 0 OR p_discount > 100 THEN
        RETURN 'DISCOUNT';
    END IF;
    IF p_valid IS NOT NULL AND p_valid < (now() AT TIME ZONE 'Asia/Kolkata')::date THEN
        RETURN 'VALID_UNTIL';
    END IF;
    IF p_id IS NULL THEN
        INSERT INTO control_center.proposals (opportunity_id, plan_code, plan_name, billing_period, list_price,
                                              discount_percent, valid_until, notes, created_by)
        VALUES (deal.id, p_plan, (SELECT name FROM subscription_plans WHERE code = p_plan), p_period, price, p_discount,
                p_valid, NULLIF(btrim(p_notes), ''), control_center.my_employee())
        RETURNING * INTO proposal;
        INSERT INTO control_center.sales_activities (opportunity_id, kind, body, author_id)
        VALUES (deal.id, 'PROPOSAL', proposal.number || ' drafted: ' || proposal.plan_name || ', '
                || p_discount || '% off', control_center.my_employee());
    ELSE
        UPDATE control_center.proposals SET plan_code = p_plan, plan_name = (SELECT name FROM subscription_plans WHERE code = p_plan),
            billing_period = p_period, list_price = price, discount_percent = p_discount, valid_until = p_valid,
            notes = NULLIF(btrim(p_notes), ''), status = 'DRAFT', version = version + 1, updated_at = now()
        WHERE id = p_id;
    END IF;
    RETURN proposal.id::text;
END;
$$;

-- Asks for every approval the discount needs; with none needed it is approved at once.
CREATE FUNCTION control_center.proposal_submit(p_id uuid, p_version bigint) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    proposal control_center.proposals%ROWTYPE;
    deal control_center.opportunities%ROWTYPE;
    rules uuid[];
    rule control_center.approval_rules%ROWTYPE;
    request uuid;
    submission integer;
    me uuid := control_center.my_employee();
BEGIN
    PERFORM control_center.require('CC_SALES_WORK');
    SELECT * INTO proposal FROM control_center.proposals WHERE id = p_id FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    SELECT * INTO deal FROM control_center.opportunities WHERE id = proposal.opportunity_id;
    IF NOT control_center.sales_sees(deal.owner_id) THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF NOT control_center.sales_works(deal.owner_id) THEN
        RETURN 'READ_ONLY';
    END IF;
    IF proposal.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    IF proposal.status NOT IN ('DRAFT', 'REJECTED') THEN
        RETURN 'LOCKED';
    END IF;
    IF deal.stage IN ('WON', 'LOST') THEN
        RETURN 'CLOSED_DEAL';
    END IF;
    rules := control_center.discount_rules_for(proposal.discount_percent);
    submission := COALESCE((SELECT max(pa.submission) FROM control_center.proposal_approvals pa WHERE pa.proposal_id = p_id), 0) + 1;
    FOREACH request IN ARRAY rules LOOP
        SELECT * INTO rule FROM control_center.approval_rules WHERE id = request;
        INSERT INTO control_center.approval_requests (rule_id, approver_permission, approvals_needed, self_approval, title,
                                                      details, department_id, requested_by)
        VALUES (rule.id, rule.approver_permission, rule.approvals_needed, rule.self_approval,
                left(proposal.discount_percent || '% off ' || proposal.plan_name || ' for ' || deal.company || ' ('
                     || proposal.number || ')', 200),
                'List price ' || proposal.list_price || ' a ' || CASE proposal.billing_period WHEN 'MONTHLY' THEN 'month' ELSE 'year' END
                || ', offered at ' || proposal.net_price || '. Deal ' || deal.number || ': ' || deal.name || '.',
                (SELECT department_id FROM control_center.employees WHERE id = me), me)
        RETURNING id INTO request;
        INSERT INTO control_center.proposal_approvals (proposal_id, request_id, submission) VALUES (p_id, request, submission);
    END LOOP;
    UPDATE control_center.proposals SET status = CASE WHEN cardinality(rules) = 0 THEN 'APPROVED' ELSE 'PENDING_APPROVAL' END,
        submitted_at = now(), version = version + 1, updated_at = now()
    WHERE id = p_id;
    INSERT INTO control_center.sales_activities (opportunity_id, kind, body, author_id)
    VALUES (deal.id, 'PROPOSAL', proposal.number || CASE WHEN cardinality(rules) = 0 THEN ' approved: no approval needed'
            ELSE ' sent for ' || cardinality(rules) || ' approval' || CASE WHEN cardinality(rules) > 1 THEN 's' ELSE '' END END, me);
    RETURN 'OK';
END;
$$;

-- SENT once approved; ACCEPTED or DECLINED once sent; WITHDRAWN while not decided by the customer. Accepting wins the deal.
CREATE FUNCTION control_center.proposal_status(p_id uuid, p_version bigint, p_status text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    proposal control_center.proposals%ROWTYPE;
    deal control_center.opportunities%ROWTYPE;
BEGIN
    PERFORM control_center.require('CC_SALES_WORK');
    SELECT * INTO proposal FROM control_center.proposals WHERE id = p_id FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    SELECT * INTO deal FROM control_center.opportunities WHERE id = proposal.opportunity_id FOR UPDATE;
    IF NOT control_center.sales_sees(deal.owner_id) THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF NOT control_center.sales_works(deal.owner_id) THEN
        RETURN 'READ_ONLY';
    END IF;
    IF proposal.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    IF NOT ((p_status = 'SENT' AND proposal.status = 'APPROVED')
         OR (p_status IN ('ACCEPTED', 'DECLINED') AND proposal.status = 'SENT')
         OR (p_status = 'WITHDRAWN' AND proposal.status IN ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'REJECTED', 'SENT'))) THEN
        RETURN 'PROPOSAL_STEP';
    END IF;
    IF p_status = 'ACCEPTED' AND deal.stage IN ('WON', 'LOST') THEN
        RETURN 'CLOSED_DEAL';
    END IF;
    UPDATE control_center.proposals SET status = p_status, version = version + 1, updated_at = now() WHERE id = p_id;
    -- Requests still waiting for a withdrawn proposal are no longer needed.
    IF p_status = 'WITHDRAWN' THEN
        PERFORM control_center.withdraw_discount_requests(p_id, 'The proposal was withdrawn.');
    END IF;
    IF p_status = 'ACCEPTED' THEN
        UPDATE control_center.opportunities SET stage = 'WON', closed_at = now(),
            value = CASE proposal.billing_period WHEN 'MONTHLY' THEN proposal.net_price * 12 ELSE proposal.net_price END,
            version = version + 1, updated_at = now()
        WHERE id = deal.id;
    END IF;
    INSERT INTO control_center.sales_activities (opportunity_id, kind, body, author_id)
    VALUES (deal.id, 'PROPOSAL', proposal.number || ' ' || lower(p_status)
            || CASE WHEN p_status = 'ACCEPTED' THEN ': the deal is won' ELSE '' END, control_center.my_employee());
    RETURN 'OK';
END;
$$;

-- Limits -----------------------------------------------------------------------------------------------------------------

CREATE FUNCTION control_center.discount_limit_list() RETURNS TABLE(rule_id uuid, rule_code text, rule_name text,
        approver_permission text, above_percent numeric, version bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    IF NOT (control_center.allowed('CC_SALES_WORK') OR control_center.allowed('CC_SALES_VIEW_ALL')
            OR control_center.allowed('CC_DECISION_RULE_MANAGE')) THEN
        PERFORM control_center.require('CC_SALES_WORK');
    END IF;
    RETURN QUERY
    SELECT l.rule_id, r.code, r.name, r.approver_permission, l.above_percent, l.version
    FROM control_center.discount_limits l JOIN control_center.approval_rules r ON r.id = l.rule_id
    ORDER BY l.above_percent;
END;
$$;

CREATE FUNCTION control_center.discount_limit_save(p_rule uuid, p_version bigint, p_above numeric, p_reason text, p_ip text,
        p_correlation text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    limit_row control_center.discount_limits%ROWTYPE;
BEGIN
    PERFORM control_center.require('CC_DECISION_RULE_MANAGE');
    SELECT * INTO limit_row FROM control_center.discount_limits WHERE rule_id = p_rule FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF limit_row.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    IF p_above IS NULL OR p_above < 0 OR p_above >= 100 THEN
        RETURN 'LIMIT';
    END IF;
    UPDATE control_center.discount_limits SET above_percent = p_above, version = version + 1, updated_at = now()
    WHERE rule_id = p_rule;
    PERFORM control_center.record_event('DISCOUNT_LIMIT_CHANGED', 'DiscountLimit', p_rule::text,
        jsonb_build_object('abovePercent', limit_row.above_percent), jsonb_build_object('abovePercent', p_above),
        p_reason, p_ip, p_correlation);
    RETURN 'OK';
END;
$$;

REVOKE ALL ON ALL FUNCTIONS IN SCHEMA control_center FROM PUBLIC;
GRANT EXECUTE ON FUNCTION
    control_center.approval_create(uuid, text, text, uuid, uuid), control_center.approval_rule_list(),
    control_center.sales_people(), control_center.lead_page(text, text, text, integer, integer),
    control_center.lead_get(uuid), control_center.lead_create(text, text, text, text, text, text, uuid, uuid),
    control_center.lead_change(uuid, bigint, text, text, text, text, text, text, text, uuid),
    control_center.lead_convert(uuid, bigint, text, numeric, date),
    control_center.opportunity_page(text, text, text, integer, integer), control_center.opportunity_get(uuid),
    control_center.sales_pipeline(text), control_center.opportunity_create(text, text, uuid, numeric, date, uuid),
    control_center.opportunity_change(uuid, bigint, text, numeric, date, uuid, text, text),
    control_center.sales_reassign(text, uuid, uuid), control_center.sales_activities_of(text, uuid),
    control_center.sales_activity_add(text, uuid, text, text, timestamp with time zone),
    control_center.proposals_of(uuid), control_center.proposal_approvals_of(uuid), control_center.sales_plans(),
    control_center.proposal_save(uuid, bigint, uuid, text, text, numeric, numeric, date, text),
    control_center.proposal_submit(uuid, bigint), control_center.proposal_status(uuid, bigint, text),
    control_center.discount_limit_list(), control_center.discount_limit_save(uuid, bigint, numeric, text, text, text)
TO ${approle};
