-- Slice 6b: a GST return for a month, and what it needs from invoices.
--
-- * An organisation without a GSTIN gives its state, which is the place of supply on its invoices.
-- * Invoices and credit notes are numbered in one series for the whole platform within each financial year, April to
--   March, as GST asks of one seller: BILL-2627-000001. Numbers issued before stay as they are; the return lists any
--   that repeat.
-- * The Control Center reads a month's invoices and credit notes of every organisation, with what the return needs.

ALTER TABLE tenants ADD COLUMN state_code text;
ALTER TABLE tenants ADD CONSTRAINT ck_tenants_state_code CHECK (state_code IS NULL OR state_code ~ '^[0-9]{2}$');

CREATE TABLE billing_number_series (
    series text PRIMARY KEY,
    last_value bigint NOT NULL,
    CONSTRAINT ck_billing_number_series_value CHECK (last_value > 0)
);
-- Only the function below reaches it, as its owner.
ALTER TABLE billing_number_series ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON billing_number_series FROM PUBLIC;
REVOKE ALL ON billing_number_series FROM ${approle};

-- The next number in the platform's series for the financial year of today in India: at most 16 characters, as GST
-- allows, and only letters, digits and hyphens.
CREATE FUNCTION billing_number(p_prefix text) RETURNS text
    LANGUAGE plpgsql SECURITY DEFINER
    SET search_path TO 'public'
    AS $$
DECLARE
    today date := (now() AT TIME ZONE 'Asia/Kolkata')::date;
    starts integer;
    series text;
    next bigint;
BEGIN
    IF p_prefix IS NULL OR p_prefix NOT IN ('BILL', 'CN') THEN
        RAISE EXCEPTION 'unknown billing series %', p_prefix USING ERRCODE = 'invalid_parameter_value';
    END IF;
    starts := CASE WHEN extract(month FROM today) >= 4 THEN extract(year FROM today)::integer
                   ELSE extract(year FROM today)::integer - 1 END;
    series := p_prefix || '-' || lpad((starts % 100)::text, 2, '0') || lpad(((starts + 1) % 100)::text, 2, '0');
    INSERT INTO billing_number_series AS s (series, last_value) VALUES (series, 1)
    ON CONFLICT ON CONSTRAINT billing_number_series_pkey DO UPDATE SET last_value = s.last_value + 1
    RETURNING s.last_value INTO next;
    RETURN series || '-' || lpad(next::text, 6, '0');
END;
$$;

-- The platform's functions read credit notes of every organisation, as they already read invoices.
CREATE POLICY credit_note_scan ON credit_notes FOR SELECT TO "${flyway:user}" USING (true);

-- Every invoice issued in a period, of every organisation, with what a GST return needs.
CREATE FUNCTION platform_gst_invoices(p_from date, p_to date)
    RETURNS TABLE(id uuid, invoice_number text, issued_on date, status text, organisation text, buyer_name text,
                  buyer_gstin text, place_of_supply text, tax_treatment text, tax_percent numeric, amount numeric,
                  cgst_amount numeric, sgst_amount numeric, igst_amount numeric, tax_amount numeric, total numeric,
                  sac_code text, repeated boolean)
    LANGUAGE plpgsql STABLE SECURITY DEFINER
    SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM require_platform_admin();
    RETURN QUERY
    SELECT i.id, i.invoice_number, i.issued_on, i.status, t.name, i.buyer_name, i.buyer_gstin, i.place_of_supply,
           i.tax_treatment, i.tax_percent, i.amount, i.cgst_amount, i.sgst_amount, i.igst_amount, i.tax_amount,
           i.total, i.sac_code,
           EXISTS (SELECT 1 FROM subscription_invoices o WHERE o.invoice_number = i.invoice_number AND o.id <> i.id)
    FROM subscription_invoices i
    JOIN tenants t ON t.id = i.tenant_id
    WHERE i.issued_on BETWEEN p_from AND p_to
    ORDER BY i.issued_on, i.invoice_number, i.id;
END;
$$;

-- Every credit note issued in a period, with the invoice it reduces.
CREATE FUNCTION platform_gst_credit_notes(p_from date, p_to date)
    RETURNS TABLE(id uuid, credit_note_number text, issued_on date, organisation text, invoice_number text,
                  invoice_issued_on date, buyer_name text, buyer_gstin text, place_of_supply text, tax_treatment text,
                  tax_percent numeric, invoice_total numeric, amount numeric, cgst_amount numeric, sgst_amount numeric,
                  igst_amount numeric, tax_amount numeric, total numeric, sac_code text, repeated boolean)
    LANGUAGE plpgsql STABLE SECURITY DEFINER
    SET search_path TO 'public'
    AS $$
#variable_conflict use_column
BEGIN
    PERFORM require_platform_admin();
    RETURN QUERY
    SELECT c.id, c.credit_note_number, c.issued_on, t.name, i.invoice_number, i.issued_on, i.buyer_name,
           i.buyer_gstin, i.place_of_supply, i.tax_treatment, i.tax_percent, i.total, c.amount, c.cgst_amount,
           c.sgst_amount, c.igst_amount, c.tax_amount, c.total, i.sac_code,
           EXISTS (SELECT 1 FROM credit_notes o WHERE o.credit_note_number = c.credit_note_number AND o.id <> c.id)
    FROM credit_notes c
    JOIN subscription_invoices i ON i.id = c.invoice_id
    JOIN tenants t ON t.id = c.tenant_id
    WHERE c.issued_on BETWEEN p_from AND p_to
    ORDER BY c.issued_on, c.credit_note_number, c.id;
END;
$$;

REVOKE ALL ON FUNCTION billing_number(text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION billing_number(text) TO ${approle};
REVOKE ALL ON FUNCTION platform_gst_invoices(date, date) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION platform_gst_invoices(date, date) TO ${approle};
REVOKE ALL ON FUNCTION platform_gst_credit_notes(date, date) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION platform_gst_credit_notes(date, date) TO ${approle};
