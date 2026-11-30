-- What is left of a paid invoice counts once: towards the plan it was changed for, or not at all once access ended.
ALTER TABLE subscription_invoices
    ADD COLUMN quoted_at timestamptz,
    ADD COLUMN credited_at timestamptz,
    ADD COLUMN credited_amount numeric(12,2) NOT NULL DEFAULT 0,
    ADD COLUMN proration_lapsed numeric(12,2) NOT NULL DEFAULT 0,
    ADD CONSTRAINT ck_subscription_invoices_credited CHECK (credited_amount >= 0 AND proration_lapsed >= 0);
-- The payment an order's money came in with, so that a second payment on it is told apart.
ALTER TABLE gateway_orders ADD COLUMN payment_id text;

ALTER TABLE subscription_invoices NO FORCE ROW LEVEL SECURITY;
ALTER TABLE payment_transactions NO FORCE ROW LEVEL SECURITY;
ALTER TABLE gateway_orders NO FORCE ROW LEVEL SECURITY;
ALTER TABLE credit_notes NO FORCE ROW LEVEL SECURITY;

UPDATE subscription_invoices SET quoted_at = created_at;

-- Plans already changed: what was left then went to the next plan, so it cannot be credited or refunded again.
UPDATE subscription_invoices p
SET credited_at = n.paid_at,
    credited_amount = CASE WHEN n.proration_credit IS NULL THEN 0 ELSE least(p.amount, round(
        (p.amount + coalesce(p.proration_credit, 0))
        * extract(epoch FROM p.period_ends_at - greatest(n.paid_at, p.period_starts_at))
        / nullif(extract(epoch FROM p.period_ends_at - p.period_starts_at), 0), 2)) END
FROM subscription_invoices n
WHERE p.status = 'PAID' AND n.tenant_id = p.tenant_id AND p.period_starts_at < p.period_ends_at
  AND p.period_ends_at > n.paid_at
  AND n.id = (SELECT x.id FROM subscription_invoices x
              WHERE x.tenant_id = p.tenant_id AND x.status = 'PAID' AND x.plan_id <> p.plan_id AND x.paid_at > p.paid_at
              ORDER BY x.paid_at LIMIT 1);
UPDATE subscription_invoices p SET credited_at = c.created_at
FROM credit_notes c
WHERE c.tenant_id = p.tenant_id AND c.ends_access AND p.status = 'PAID' AND p.credited_at IS NULL
  AND p.paid_at <= c.created_at AND p.period_ends_at > c.created_at;

UPDATE gateway_orders o SET payment_id = t.provider_reference
FROM payment_transactions t
WHERE o.status = 'PAID' AND t.tenant_id = o.tenant_id AND t.invoice_id = o.invoice_id AND t.provider = o.provider
  AND t.status = 'SUCCEEDED';
-- Orders marked paid whose money was never applied are looked at again.
UPDATE gateway_orders o SET status = CASE i.status WHEN 'ISSUED' THEN 'ACTIVE' ELSE 'NEEDS_REVIEW' END
FROM subscription_invoices i
WHERE o.status = 'PAID' AND o.payment_id IS NULL AND i.tenant_id = o.tenant_id AND i.id = o.invoice_id;

ALTER TABLE subscription_invoices FORCE ROW LEVEL SECURITY;
ALTER TABLE payment_transactions FORCE ROW LEVEL SECURITY;
ALTER TABLE gateway_orders FORCE ROW LEVEL SECURITY;
ALTER TABLE credit_notes FORCE ROW LEVEL SECURITY;

-- Organisations with an order whose payment Razorpay may have taken without our hearing of it.
CREATE FUNCTION tenants_with_unconfirmed_payments() RETURNS SETOF uuid
    LANGUAGE sql SECURITY DEFINER
    SET search_path TO 'public'
    AS $$
    SELECT DISTINCT tenant_id FROM gateway_orders
    WHERE provider = 'RAZORPAY' AND created_at < now() - INTERVAL '2 minutes'
      AND ((status IN ('CREATING', 'ACTIVE', 'ABANDONED') AND created_at > now() - INTERVAL '5 days')
           OR (status = 'PAID' AND created_at > now() - INTERVAL '1 day'));
$$;
REVOKE ALL ON FUNCTION tenants_with_unconfirmed_payments() FROM PUBLIC;
GRANT ALL ON FUNCTION tenants_with_unconfirmed_payments() TO ${approle};
