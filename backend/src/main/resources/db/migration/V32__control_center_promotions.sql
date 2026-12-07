-- Promotion codes. See docs/CONTROL_CENTER_PLAN.md, slice 3b-2.
--
-- The Sales Manager writes a code: a percentage off (at most 50), the days it may be used, how many times in all, and
-- optionally which plans and billing periods it is for. Billing (PLATFORM_BILLING_MANAGE) makes it live, never one they
-- wrote. A live code can be paused, resumed or ended; it no longer changes. A customer enters it when choosing a plan:
-- it takes its percentage off that one invoice, before any credit for time already paid, and each organisation uses a
-- code once. An invoice that is replaced gives its use back, unless the replacement carries the code on.

INSERT INTO control_center.permissions (code, area, description, scopable) VALUES
    ('CC_PROMOTION_MANAGE', 'Sales', 'Write promotion codes, and pause or end them', false);

INSERT INTO control_center.role_permissions (role_id, permission_code)
SELECT r.id, 'CC_PROMOTION_MANAGE' FROM control_center.roles r WHERE r.code = 'SALES_MANAGER'
ON CONFLICT DO NOTHING;

INSERT INTO control_center.notification_types (code, name, description, position) VALUES
    ('PROMOTION_REVIEW_REQUESTED', 'A promotion code waits to go live', 'Someone asks for a promotion code to be made live.', 25),
    ('PROMOTION_DECIDED', 'My promotion code is live or returned', 'A promotion code you wrote is made live, or returned with a note.', 26);

CREATE SEQUENCE control_center.promotion_numbers;

CREATE TABLE control_center.promotions (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    number text NOT NULL UNIQUE DEFAULT 'PR-' || lpad(nextval('control_center.promotion_numbers')::text, 6, '0'),
    code text NOT NULL,
    description text NOT NULL,
    percent numeric(5,2) NOT NULL,
    starts_on date NOT NULL,
    ends_on date,
    max_uses integer,
    plan_ids uuid[],
    cycles text[],
    status text DEFAULT 'DRAFT' NOT NULL,
    created_by uuid NOT NULL REFERENCES control_center.employees (id),
    edited_by uuid NOT NULL REFERENCES control_center.employees (id),
    submitted_at timestamp with time zone,
    decided_by uuid REFERENCES control_center.employees (id),
    decided_at timestamp with time zone,
    decision_note text,
    live_at timestamp with time zone,
    ended_by uuid REFERENCES control_center.employees (id),
    ended_at timestamp with time zone,
    ended_note text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_cc_promotions_code CHECK (code ~ '^[A-Z0-9][A-Z0-9-]{3,29}$'),
    CONSTRAINT ck_cc_promotions_description CHECK (length(btrim(description)) BETWEEN 1 AND 300),
    CONSTRAINT ck_cc_promotions_percent CHECK (percent > 0 AND percent <= 50),
    CONSTRAINT ck_cc_promotions_dates CHECK (ends_on IS NULL OR ends_on >= starts_on),
    CONSTRAINT ck_cc_promotions_uses CHECK (max_uses IS NULL OR max_uses BETWEEN 1 AND 1000000),
    CONSTRAINT ck_cc_promotions_plans CHECK (plan_ids IS NULL OR cardinality(plan_ids) > 0),
    CONSTRAINT ck_cc_promotions_cycles CHECK (cycles IS NULL OR (cardinality(cycles) > 0
                                              AND cycles <@ ARRAY['MONTHLY', 'ANNUAL'])),
    CONSTRAINT ck_cc_promotions_status CHECK (status IN ('DRAFT', 'IN_REVIEW', 'LIVE', 'PAUSED', 'ENDED')),
    CONSTRAINT ck_cc_promotions_live CHECK (status NOT IN ('LIVE', 'PAUSED') OR live_at IS NOT NULL),
    -- Nobody makes live a code they wrote or changed, whoever writes to the database.
    CONSTRAINT ck_cc_promotions_not_own CHECK (live_at IS NULL
                                               OR (decided_by <> created_by AND decided_by <> edited_by)),
    CONSTRAINT ck_cc_promotions_ended CHECK (status <> 'ENDED' OR (ended_at IS NOT NULL AND ended_note IS NOT NULL))
);
CREATE UNIQUE INDEX uq_cc_promotions_code ON control_center.promotions (code);
CREATE INDEX ix_cc_promotions_created_by ON control_center.promotions (created_by);
CREATE INDEX ix_cc_promotions_edited_by ON control_center.promotions (edited_by);
CREATE INDEX ix_cc_promotions_decided_by ON control_center.promotions (decided_by);
CREATE INDEX ix_cc_promotions_ended_by ON control_center.promotions (ended_by);
ALTER TABLE control_center.promotions ENABLE ROW LEVEL SECURITY;

-- What a code took off an invoice. The invoice's status is kept here, so the uses of a code can be counted across
-- organisations without reading their invoices.
CREATE TABLE control_center.promotion_redemptions (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    promotion_id uuid NOT NULL REFERENCES control_center.promotions (id),
    organisation_id uuid NOT NULL,
    organisation text NOT NULL,
    invoice_id uuid NOT NULL,
    invoice_number text NOT NULL,
    plan_name text NOT NULL,
    list_price numeric(12,2) NOT NULL,
    discount numeric(12,2) NOT NULL,
    invoice_status text DEFAULT 'ISSUED' NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT fk_cc_promotion_redemptions_invoice FOREIGN KEY (organisation_id, invoice_id)
        REFERENCES public.subscription_invoices (tenant_id, id),
    CONSTRAINT ck_cc_promotion_redemptions_discount CHECK (discount > 0 AND discount <= list_price),
    CONSTRAINT ck_cc_promotion_redemptions_status CHECK (invoice_status IN ('ISSUED', 'PAID', 'VOID'))
);
CREATE UNIQUE INDEX uq_cc_promotion_redemptions_invoice ON control_center.promotion_redemptions (invoice_id, organisation_id);
CREATE INDEX ix_cc_promotion_redemptions_promotion ON control_center.promotion_redemptions (promotion_id, organisation_id)
    WHERE invoice_status <> 'VOID';
CREATE INDEX ix_cc_promotion_redemptions_promotion_all ON control_center.promotion_redemptions (promotion_id);
ALTER TABLE control_center.promotion_redemptions ENABLE ROW LEVEL SECURITY;

-- The invoice remembers the code it was raised with, so it reads the same whatever happens to the code later.
ALTER TABLE public.subscription_invoices
    ADD COLUMN promotion_code text,
    ADD COLUMN promotion_percent numeric(5,2),
    ADD COLUMN promotion_discount numeric(12,2);
ALTER TABLE public.subscription_invoices DROP CONSTRAINT ck_subscription_invoices_credit;
ALTER TABLE public.subscription_invoices
    ADD CONSTRAINT ck_subscription_invoices_credit CHECK (proration_credit IS NULL
        OR (proration_credit > 0 AND list_price IS NOT NULL
            AND amount = GREATEST(list_price - COALESCE(promotion_discount, 0) - proration_credit, 0)
            AND char_length(proration_note) BETWEEN 1 AND 500)),
    ADD CONSTRAINT ck_subscription_invoices_promotion CHECK (
        (promotion_code IS NULL AND promotion_percent IS NULL AND promotion_discount IS NULL)
        OR (promotion_code IS NOT NULL AND promotion_percent > 0 AND promotion_percent <= 50 AND list_price IS NOT NULL
            AND promotion_discount = round(list_price * promotion_percent / 100, 2)
            AND amount = GREATEST(list_price - promotion_discount - COALESCE(proration_credit, 0), 0)));

CREATE FUNCTION control_center.on_invoice_status() RETURNS trigger
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
BEGIN
    UPDATE control_center.promotion_redemptions SET invoice_status = NEW.status, updated_at = now()
    WHERE organisation_id = NEW.tenant_id AND invoice_id = NEW.id;
    RETURN NULL;
END;
$$;
CREATE TRIGGER promotion_invoice_status AFTER UPDATE OF status ON public.subscription_invoices
    FOR EACH ROW WHEN (OLD.status IS DISTINCT FROM NEW.status) EXECUTE FUNCTION control_center.on_invoice_status();

-- Who reads codes: whoever writes them, billing, and whoever reads all of sales.
CREATE FUNCTION control_center.promotion_reads() RETURNS boolean
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT control_center.allowed('CC_PROMOTION_MANAGE') OR control_center.allowed('PLATFORM_BILLING_VIEW')
        OR control_center.allowed('PLATFORM_BILLING_MANAGE') OR control_center.allowed('CC_SALES_VIEW_ALL');
$$;

CREATE FUNCTION control_center.promotion_uses(p_promotion uuid) RETURNS integer
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT count(*)::integer FROM control_center.promotion_redemptions
    WHERE promotion_id = p_promotion AND invoice_status <> 'VOID';
$$;

CREATE FUNCTION control_center.promotion_rows()
    RETURNS TABLE(id uuid, number text, code text, description text, percent numeric, starts_on date, ends_on date,
        max_uses integer, uses integer, paid_uses integer, discount_given numeric, plan_ids uuid[], plan_names text[],
        cycles text[], status text, created_by text, edited_by text, submitted_at timestamp with time zone,
        decided_by text, decided_at timestamp with time zone, decision_note text, live_at timestamp with time zone,
        ended_by text, ended_at timestamp with time zone, ended_note text, mine boolean,
        created_at timestamp with time zone, updated_at timestamp with time zone, version bigint)
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT p.id, p.number, p.code, p.description, p.percent, p.starts_on, p.ends_on, p.max_uses,
           control_center.promotion_uses(p.id),
           (SELECT count(*)::integer FROM control_center.promotion_redemptions r
            WHERE r.promotion_id = p.id AND r.invoice_status = 'PAID'),
           (SELECT COALESCE(sum(r.discount), 0) FROM control_center.promotion_redemptions r
            WHERE r.promotion_id = p.id AND r.invoice_status = 'PAID'),
           p.plan_ids,
           CASE WHEN p.plan_ids IS NULL THEN NULL ELSE
               ARRAY(SELECT s.name FROM public.subscription_plans s WHERE s.id = ANY (p.plan_ids) ORDER BY s.display_order, s.name)
           END,
           p.cycles, p.status, control_center.employee_name(p.created_by), control_center.employee_name(p.edited_by),
           p.submitted_at, control_center.employee_name(p.decided_by), p.decided_at, p.decision_note, p.live_at,
           control_center.employee_name(p.ended_by), p.ended_at, p.ended_note,
           control_center.my_employee() IN (p.created_by, p.edited_by), p.created_at, p.updated_at, p.version
    FROM control_center.promotions p;
$$;

CREATE FUNCTION control_center.promotion_page(p_status text, p_search text, p_limit integer, p_offset integer)
    RETURNS TABLE(id uuid, number text, code text, description text, percent numeric, starts_on date, ends_on date,
        max_uses integer, uses integer, paid_uses integer, discount_given numeric, plan_ids uuid[], plan_names text[],
        cycles text[], status text, created_by text, edited_by text, submitted_at timestamp with time zone,
        decided_by text, decided_at timestamp with time zone, decision_note text, live_at timestamp with time zone,
        ended_by text, ended_at timestamp with time zone, ended_note text, mine boolean,
        created_at timestamp with time zone, updated_at timestamp with time zone, version bigint, total bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    IF NOT control_center.promotion_reads() THEN
        RETURN;
    END IF;
    RETURN QUERY
    SELECT r.*, count(*) OVER ()
    FROM control_center.promotion_rows() r
    WHERE (p_status IS NULL OR r.status = p_status)
      AND (p_search IS NULL OR r.code ILIKE '%' || p_search || '%' OR r.description ILIKE '%' || p_search || '%')
    ORDER BY CASE r.status WHEN 'IN_REVIEW' THEN 0 WHEN 'LIVE' THEN 1 WHEN 'PAUSED' THEN 2 WHEN 'DRAFT' THEN 3 ELSE 4 END,
             r.updated_at DESC
    LIMIT p_limit OFFSET p_offset;
END;
$$;

CREATE FUNCTION control_center.promotion_get(p_id uuid)
    RETURNS TABLE(id uuid, number text, code text, description text, percent numeric, starts_on date, ends_on date,
        max_uses integer, uses integer, paid_uses integer, discount_given numeric, plan_ids uuid[], plan_names text[],
        cycles text[], status text, created_by text, edited_by text, submitted_at timestamp with time zone,
        decided_by text, decided_at timestamp with time zone, decision_note text, live_at timestamp with time zone,
        ended_by text, ended_at timestamp with time zone, ended_note text, mine boolean,
        created_at timestamp with time zone, updated_at timestamp with time zone, version bigint)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    IF NOT control_center.promotion_reads() THEN
        RETURN;
    END IF;
    RETURN QUERY SELECT r.* FROM control_center.promotion_rows() r WHERE r.id = p_id;
END;
$$;

CREATE FUNCTION control_center.promotion_redemptions_of(p_id uuid)
    RETURNS TABLE(id uuid, organisation text, invoice_number text, plan_name text, list_price numeric, discount numeric,
        invoice_status text, created_at timestamp with time zone)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    IF NOT control_center.promotion_reads() THEN
        RETURN;
    END IF;
    RETURN QUERY
    SELECT r.id, r.organisation, r.invoice_number, r.plan_name, r.list_price, r.discount, r.invoice_status, r.created_at
    FROM control_center.promotion_redemptions r WHERE r.promotion_id = p_id ORDER BY r.created_at DESC LIMIT 500;
END;
$$;

-- What is wrong with the terms of a code being written, or NULL.
CREATE FUNCTION control_center.promotion_terms_fault(p_code text, p_percent numeric, p_starts date, p_ends date,
        p_uses integer, p_plans uuid[], p_cycles text[], p_except uuid) RETURNS text
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT CASE
        WHEN p_code IS NULL OR p_code !~ '^[A-Z0-9][A-Z0-9-]{3,29}$' THEN 'CODE'
        WHEN EXISTS (SELECT 1 FROM control_center.promotions WHERE code = p_code AND id IS DISTINCT FROM p_except)
            THEN 'CODE_TAKEN'
        WHEN p_percent IS NULL OR p_percent <= 0 OR p_percent > 50 OR p_percent <> round(p_percent, 2) THEN 'PERCENT'
        WHEN p_starts IS NULL OR (p_ends IS NOT NULL AND p_ends < p_starts) THEN 'DATES'
        WHEN p_uses IS NOT NULL AND (p_uses < 1 OR p_uses > 1000000) THEN 'USES'
        WHEN p_plans IS NOT NULL AND (cardinality(p_plans) = 0 OR EXISTS (
            SELECT 1 FROM unnest(p_plans) x WHERE x NOT IN (SELECT s.id FROM public.subscription_plans s))) THEN 'PLANS'
        WHEN p_cycles IS NOT NULL AND (cardinality(p_cycles) = 0 OR NOT p_cycles <@ ARRAY['MONTHLY', 'ANNUAL']) THEN 'CYCLES'
    END;
$$;

CREATE FUNCTION control_center.promotion_create(p_code text, p_description text, p_percent numeric, p_starts date,
        p_ends date, p_uses integer, p_plans uuid[], p_cycles text[]) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    v_code text := upper(btrim(p_code));
    fault text;
    made uuid;
BEGIN
    PERFORM control_center.require('CC_PROMOTION_MANAGE');
    fault := control_center.promotion_terms_fault(v_code, p_percent, p_starts, p_ends, p_uses, p_plans, p_cycles, NULL);
    IF fault IS NOT NULL THEN
        RETURN fault;
    END IF;
    IF length(btrim(COALESCE(p_description, ''))) NOT BETWEEN 1 AND 300 THEN
        RETURN 'DESCRIPTION';
    END IF;
    INSERT INTO control_center.promotions (code, description, percent, starts_on, ends_on, max_uses, plan_ids, cycles,
                                           created_by, edited_by)
    VALUES (v_code, btrim(p_description), p_percent, p_starts, p_ends, p_uses, p_plans, p_cycles, me, me)
    RETURNING id INTO made;
    RETURN made::text;
END;
$$;

CREATE FUNCTION control_center.promotion_save(p_id uuid, p_version bigint, p_code text, p_description text,
        p_percent numeric, p_starts date, p_ends date, p_uses integer, p_plans uuid[], p_cycles text[]) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    v_code text := upper(btrim(p_code));
    promo control_center.promotions%ROWTYPE;
    fault text;
BEGIN
    PERFORM control_center.require('CC_PROMOTION_MANAGE');
    SELECT * INTO promo FROM control_center.promotions WHERE id = p_id FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF promo.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    IF promo.status <> 'DRAFT' THEN
        RETURN 'NOT_DRAFT';
    END IF;
    fault := control_center.promotion_terms_fault(v_code, p_percent, p_starts, p_ends, p_uses, p_plans, p_cycles, p_id);
    IF fault IS NOT NULL THEN
        RETURN fault;
    END IF;
    IF length(btrim(COALESCE(p_description, ''))) NOT BETWEEN 1 AND 300 THEN
        RETURN 'DESCRIPTION';
    END IF;
    UPDATE control_center.promotions SET code = v_code, description = btrim(p_description), percent = p_percent,
        starts_on = p_starts, ends_on = p_ends, max_uses = p_uses, plan_ids = p_plans, cycles = p_cycles, edited_by = me,
        updated_at = now(), version = version + 1
    WHERE id = p_id;
    RETURN 'OK';
END;
$$;

CREATE FUNCTION control_center.promotion_submit(p_id uuid, p_version bigint) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    promo control_center.promotions%ROWTYPE;
BEGIN
    PERFORM control_center.require('CC_PROMOTION_MANAGE');
    SELECT * INTO promo FROM control_center.promotions WHERE id = p_id FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF promo.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    IF promo.status <> 'DRAFT' THEN
        RETURN 'NOT_DRAFT';
    END IF;
    UPDATE control_center.promotions SET status = 'IN_REVIEW', submitted_at = now(), decision_note = NULL,
        updated_at = now(), version = version + 1
    WHERE id = p_id;
    PERFORM control_center.notify(
        ARRAY(SELECT h FROM unnest(COALESCE(control_center.holders_of('PLATFORM_BILLING_MANAGE'), '{}')) h
              WHERE h NOT IN (promo.created_by, promo.edited_by)), me, 'PROMOTION_REVIEW_REQUESTED',
        promo.number || ' ' || promo.code || ' waits to go live: ' || trim(to_char(promo.percent, 'FM990.99')) || '% off',
        promo.description, '/platform/promotions/' || p_id);
    RETURN 'OK';
END;
$$;

CREATE FUNCTION control_center.promotion_decide(p_id uuid, p_version bigint, p_decision text, p_note text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    promo control_center.promotions%ROWTYPE;
BEGIN
    PERFORM control_center.require('PLATFORM_BILLING_MANAGE');
    SELECT * INTO promo FROM control_center.promotions WHERE id = p_id FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF promo.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    IF promo.status <> 'IN_REVIEW' THEN
        RETURN 'NOT_SUBMITTED';
    END IF;
    IF me IN (promo.created_by, promo.edited_by) THEN
        RETURN 'OWN_WORK';
    END IF;
    IF p_decision = 'APPROVE' THEN
        UPDATE control_center.promotions SET status = 'LIVE', decided_by = me, decided_at = now(),
            decision_note = NULLIF(btrim(p_note), ''), live_at = now(), updated_at = now(), version = version + 1
        WHERE id = p_id;
    ELSIF p_decision = 'RETURN' THEN
        IF NULLIF(btrim(p_note), '') IS NULL THEN
            RETURN 'NOTE';
        END IF;
        UPDATE control_center.promotions SET status = 'DRAFT', decided_by = me, decided_at = now(),
            decision_note = btrim(p_note), updated_at = now(), version = version + 1
        WHERE id = p_id;
    ELSE
        RETURN 'DECISION';
    END IF;
    PERFORM control_center.record_event(CASE WHEN p_decision = 'APPROVE' THEN 'PROMOTION_LIVE' ELSE 'PROMOTION_RETURNED' END,
        'Promotion', p_id::text, NULL, jsonb_build_object('code', promo.code, 'percent', promo.percent),
        COALESCE(NULLIF(btrim(p_note), ''), CASE WHEN p_decision = 'APPROVE' THEN 'Made live' ELSE 'Returned' END), NULL, NULL);
    PERFORM control_center.notify(ARRAY[promo.created_by, promo.edited_by], me, 'PROMOTION_DECIDED',
        promo.code || CASE WHEN p_decision = 'APPROVE' THEN ' is live' ELSE ' is returned' END,
        COALESCE(NULLIF(btrim(p_note), ''), 'Customers can use it from ' || to_char(promo.starts_on, 'FMDD Mon YYYY') || '.'),
        '/platform/promotions/' || p_id);
    RETURN 'OK';
END;
$$;

-- PAUSE, RESUME or END. Ending needs a note and is for good; a code never made live is ended to withdraw it.
CREATE FUNCTION control_center.promotion_state(p_id uuid, p_version bigint, p_action text, p_note text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    me uuid := control_center.require_employee();
    promo control_center.promotions%ROWTYPE;
BEGIN
    IF NOT (control_center.allowed('CC_PROMOTION_MANAGE') OR control_center.allowed('PLATFORM_BILLING_MANAGE')) THEN
        RETURN 'FORBIDDEN';
    END IF;
    SELECT * INTO promo FROM control_center.promotions WHERE id = p_id FOR UPDATE;
    IF NOT FOUND THEN
        RETURN 'NOT_FOUND';
    END IF;
    IF promo.version <> p_version THEN
        RETURN 'STALE';
    END IF;
    IF p_action = 'PAUSE' AND promo.status = 'LIVE' THEN
        UPDATE control_center.promotions SET status = 'PAUSED', updated_at = now(), version = version + 1 WHERE id = p_id;
    ELSIF p_action = 'RESUME' AND promo.status = 'PAUSED' THEN
        UPDATE control_center.promotions SET status = 'LIVE', updated_at = now(), version = version + 1 WHERE id = p_id;
    ELSIF p_action = 'END' AND promo.status <> 'ENDED' THEN
        IF NULLIF(btrim(p_note), '') IS NULL THEN
            RETURN 'NOTE';
        END IF;
        UPDATE control_center.promotions SET status = 'ENDED', ended_by = me, ended_at = now(), ended_note = btrim(p_note),
            updated_at = now(), version = version + 1
        WHERE id = p_id;
    ELSIF p_action IN ('PAUSE', 'RESUME', 'END') THEN
        RETURN 'STATE';
    ELSE
        RETURN 'ACTION';
    END IF;
    PERFORM control_center.record_event('PROMOTION_' || p_action, 'Promotion', p_id::text,
        jsonb_build_object('status', promo.status), jsonb_build_object('code', promo.code),
        COALESCE(NULLIF(btrim(p_note), ''), initcap(p_action) || 'd'), NULL, NULL);
    RETURN 'OK';
END;
$$;

-- Why the current organisation cannot use a code now, or NULL. The plan and period are checked when given. An
-- organisation has used a code once an invoice raised with it is paid; until then, choosing a plan again replaces it.
CREATE FUNCTION control_center.promotion_fault(p_promo control_center.promotions, p_tenant uuid, p_plan uuid,
        p_cycle text) RETURNS text
    LANGUAGE sql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
    SELECT CASE
        WHEN p_promo.id IS NULL OR p_promo.status NOT IN ('LIVE', 'PAUSED') THEN 'UNKNOWN'
        WHEN p_promo.status = 'PAUSED' THEN 'PAUSED'
        WHEN p_promo.starts_on > control_center.hr_today() THEN 'NOT_STARTED'
        WHEN p_promo.ends_on < control_center.hr_today() THEN 'EXPIRED'
        WHEN EXISTS (SELECT 1 FROM control_center.promotion_redemptions r WHERE r.promotion_id = p_promo.id
                     AND r.organisation_id = p_tenant AND r.invoice_status = 'PAID') THEN 'ALREADY_USED'
        -- The organisation's own open invoice is replaced by any new one, so its use does not count against it.
        WHEN p_promo.max_uses IS NOT NULL AND (SELECT count(*) FROM control_center.promotion_redemptions r
                     WHERE r.promotion_id = p_promo.id AND r.invoice_status <> 'VOID'
                       AND NOT (r.organisation_id = p_tenant AND r.invoice_status = 'ISSUED')) >= p_promo.max_uses
            THEN 'USED_UP'
        WHEN p_plan IS NOT NULL AND p_promo.plan_ids IS NOT NULL AND NOT p_plan = ANY (p_promo.plan_ids) THEN 'PLAN'
        WHEN p_cycle IS NOT NULL AND p_promo.cycles IS NOT NULL AND NOT p_cycle = ANY (p_promo.cycles) THEN 'CYCLE'
    END;
$$;

-- For a member of an organisation: whether a code can be used, and on what.
CREATE FUNCTION control_center.promotion_check(p_code text, p_plan uuid, p_cycle text)
    RETURNS TABLE(outcome text, code text, percent numeric, plan_ids uuid[], cycles text[], ends_on date)
    LANGUAGE plpgsql STABLE SECURITY DEFINER SET search_path TO 'public'
    AS $$
#variable_conflict use_column
DECLARE
    tenant uuid := current_tenant_id();
    promo control_center.promotions%ROWTYPE;
BEGIN
    IF tenant IS NULL OR current_app_user_id() IS NULL THEN
        RETURN;
    END IF;
    SELECT * INTO promo FROM control_center.promotions p WHERE p.code = upper(btrim(p_code));
    RETURN QUERY SELECT COALESCE(control_center.promotion_fault(promo, tenant, p_plan, p_cycle), 'OK'),
        promo.code, promo.percent, promo.plan_ids, promo.cycles, promo.ends_on
    WHERE promo.id IS NOT NULL AND promo.status IN ('LIVE', 'PAUSED')
    UNION ALL SELECT 'UNKNOWN', NULL, NULL, NULL, NULL, NULL
    WHERE promo.id IS NULL OR promo.status NOT IN ('LIVE', 'PAUSED');
END;
$$;

-- Records that an organisation's open invoice was raised with a code, checking again under a lock that it may be and
-- that the invoice took off exactly what the code gives. With p_carry_from, moves the use from the invoice it replaced.
CREATE FUNCTION control_center.promotion_redeem(p_code text, p_invoice uuid, p_carry_from uuid) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER SET search_path TO 'public'
    AS $$
DECLARE
    tenant uuid := current_tenant_id();
    promo control_center.promotions%ROWTYPE;
    invoice public.subscription_invoices%ROWTYPE;
    fault text;
BEGIN
    IF tenant IS NULL THEN
        RETURN 'FORBIDDEN';
    END IF;
    SELECT * INTO invoice FROM public.subscription_invoices i WHERE i.id = p_invoice AND i.tenant_id = tenant;
    IF NOT FOUND OR invoice.status <> 'ISSUED' OR invoice.promotion_code IS DISTINCT FROM upper(btrim(p_code)) THEN
        RETURN 'INVOICE';
    END IF;
    SELECT * INTO promo FROM control_center.promotions p WHERE p.code = invoice.promotion_code FOR UPDATE;
    IF p_carry_from IS NOT NULL THEN
        UPDATE control_center.promotion_redemptions r SET invoice_id = p_invoice, invoice_number = invoice.invoice_number,
            invoice_status = 'ISSUED', list_price = invoice.list_price, discount = invoice.promotion_discount,
            updated_at = now()
        WHERE r.organisation_id = tenant AND r.invoice_id = p_carry_from AND r.promotion_id = promo.id;
        RETURN CASE WHEN FOUND THEN 'OK' ELSE 'INVOICE' END;
    END IF;
    fault := control_center.promotion_fault(promo, tenant, invoice.plan_id, invoice.billing_cycle);
    IF fault IS NOT NULL THEN
        RETURN fault;
    END IF;
    IF invoice.promotion_percent <> promo.percent THEN
        RETURN 'INVOICE';
    END IF;
    INSERT INTO control_center.promotion_redemptions (promotion_id, organisation_id, organisation, invoice_id, invoice_number,
                                                      plan_name, list_price, discount)
    SELECT promo.id, tenant, COALESCE(NULLIF(btrim(t.name), ''), 'Organisation'), invoice.id, invoice.invoice_number,
           invoice.plan_name, invoice.list_price, invoice.promotion_discount
    FROM (SELECT (SELECT name FROM public.tenants WHERE id = tenant) AS name) t;
    RETURN 'OK';
END;
$$;

REVOKE ALL ON ALL FUNCTIONS IN SCHEMA control_center FROM PUBLIC;
GRANT EXECUTE ON FUNCTION
    control_center.promotion_page(text, text, integer, integer), control_center.promotion_get(uuid),
    control_center.promotion_redemptions_of(uuid),
    control_center.promotion_create(text, text, numeric, date, date, integer, uuid[], text[]),
    control_center.promotion_save(uuid, bigint, text, text, numeric, date, date, integer, uuid[], text[]),
    control_center.promotion_submit(uuid, bigint), control_center.promotion_decide(uuid, bigint, text, text),
    control_center.promotion_state(uuid, bigint, text, text), control_center.promotion_check(text, uuid, text),
    control_center.promotion_redeem(text, uuid, uuid)
TO ${approle};
