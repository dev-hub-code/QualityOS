-- What a payment in review really was, which need not be its order's amount, and why it is there.
ALTER TABLE gateway_orders
    ADD COLUMN received_amount numeric(12,2),
    ADD COLUMN received_currency text,
    ADD COLUMN review_reason text,
    ADD CONSTRAINT ck_gateway_orders_received CHECK (received_amount > 0);

-- A second payment on an order has always been kept with its own amount.
ALTER TABLE gateway_orders NO FORCE ROW LEVEL SECURITY;
UPDATE gateway_orders SET received_amount = amount, review_reason = 'A second payment on the same order'
WHERE position('#' IN gateway_order_id) > 0 AND amount > 0;
ALTER TABLE gateway_orders FORCE ROW LEVEL SECURITY;

-- A legal name left blank is none, so that invoices fall back on the organisation's name.
ALTER TABLE tenants NO FORCE ROW LEVEL SECURITY;
UPDATE tenants SET legal_name = NULL WHERE btrim(legal_name) = '';
ALTER TABLE tenants FORCE ROW LEVEL SECURITY;

DROP FUNCTION platform_unapplied_payments();
CREATE FUNCTION platform_unapplied_payments() RETURNS TABLE(tenant_id uuid, organisation text, order_id uuid,
        gateway_order_id text, invoice_number text, amount numeric, currency text, since timestamp with time zone,
        status text, reason text, paid_by_hand text, refund_status text, refund_failure text)
    LANGUAGE plpgsql STABLE SECURITY DEFINER
    SET search_path TO 'public'
    AS $$
BEGIN
    PERFORM require_platform_admin();
    RETURN QUERY
    SELECT o.tenant_id, t.name, o.id, o.gateway_order_id, i.invoice_number, o.received_amount, o.received_currency,
           o.updated_at, o.status, o.review_reason,
           (SELECT string_agg(p.provider_reference, ', ') FROM payment_transactions p
            WHERE p.tenant_id = o.tenant_id AND p.invoice_id = o.invoice_id AND p.provider = 'MANUAL'
              AND p.status = 'SUCCEEDED'),
           r.status, r.failure_reason
    FROM gateway_orders o
    JOIN tenants t ON t.id = o.tenant_id
    JOIN subscription_invoices i ON i.id = o.invoice_id
    LEFT JOIN LATERAL (SELECT f.status, f.failure_reason FROM refunds f
                       WHERE f.tenant_id = o.tenant_id AND f.gateway_order_id = o.id
                       ORDER BY f.created_at DESC, f.id DESC LIMIT 1) r ON true
    WHERE o.status IN ('NEEDS_REVIEW', 'REFUND_PENDING')
    ORDER BY o.updated_at;
END;
$$;
REVOKE ALL ON FUNCTION platform_unapplied_payments() FROM PUBLIC;
GRANT ALL ON FUNCTION platform_unapplied_payments() TO ${approle};

-- What recurs is the price agreed. Credit for unused time lowers one invoice, not the contract.
CREATE OR REPLACE FUNCTION platform_contracts_at(p_at timestamp with time zone) RETURNS TABLE(tenant_id uuid, plan_name text, monthly numeric)
    LANGUAGE sql STABLE SECURITY DEFINER
    SET search_path TO 'public'
    AS $$
    SELECT DISTINCT ON (i.tenant_id) i.tenant_id, i.plan_name,
           CASE i.billing_cycle WHEN 'ANNUAL' THEN COALESCE(i.list_price, i.amount) / 12
                ELSE COALESCE(i.list_price, i.amount) END
    FROM subscription_invoices i
    JOIN subscriptions s ON s.tenant_id = i.tenant_id
    WHERE i.status = 'PAID' AND i.period_starts_at <= p_at AND i.period_ends_at > p_at
      AND (s.cancelled_at IS NULL OR s.cancelled_at > p_at)
    ORDER BY i.tenant_id, i.paid_at DESC;
$$;
