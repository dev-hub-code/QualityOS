-- Facilities and calendars, suppliers, products, materials, units, purchasing, stock transfers and attachments.
-- ${approle} is the unprivileged role the application connects as.

SET LOCAL check_function_bodies = off;

CREATE TABLE attachments (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    entity_type text NOT NULL,
    entity_id uuid NOT NULL,
    category text,
    file_name text NOT NULL,
    content_type text NOT NULL,
    size_bytes bigint NOT NULL,
    sha256 text NOT NULL,
    storage_key text NOT NULL,
    deleted_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL
);

ALTER TABLE ONLY attachments FORCE ROW LEVEL SECURITY;

CREATE TABLE departments (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    facility_id uuid NOT NULL,
    code text NOT NULL,
    name text NOT NULL,
    archived_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL
);

ALTER TABLE ONLY departments FORCE ROW LEVEL SECURITY;

-- Gapless per-tenant document numbers. Rows are locked by the increment until the transaction ends.
CREATE TABLE document_sequences (
    tenant_id uuid NOT NULL,
    sequence_key text NOT NULL,
    last_value bigint NOT NULL
);

ALTER TABLE ONLY document_sequences FORCE ROW LEVEL SECURITY;

CREATE TABLE facilities (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    code text NOT NULL,
    name text NOT NULL,
    address text,
    city text,
    state text,
    postal_code text,
    gstin text,
    archived_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL,
    -- The days of the week a facility never works, such as Sunday: Monday 1, Tuesday 2, Wednesday 4 ... Sunday 64.
    weekly_off_days integer DEFAULT 0 NOT NULL,
    -- A day of the week a facility does not work in some weeks of each month, such as the 2nd and 4th Saturday.
    -- alternate_off_day: Monday 1 ... Sunday 7. alternate_off_weeks: its 1st in the month 1, 2nd 2, 3rd 4, 4th 8, 5th 16.
    alternate_off_day smallint,
    alternate_off_weeks integer DEFAULT 0 NOT NULL,
    CONSTRAINT ck_facilities_alternate_off CHECK ((((alternate_off_day IS NULL) AND (alternate_off_weeks = 0)) OR (((alternate_off_day >= 1) AND (alternate_off_day <= 7)) AND ((alternate_off_weeks >= 1) AND (alternate_off_weeks <= 30))))),
    CONSTRAINT ck_facilities_gstin CHECK (((gstin IS NULL) OR (gstin ~ '^[0-9]{2}[A-Z0-9]{13}$'::text))),
    CONSTRAINT ck_facilities_weekly_off_days CHECK (((weekly_off_days >= 0) AND (weekly_off_days <= 127)))
);

ALTER TABLE ONLY facilities FORCE ROW LEVEL SECURITY;

-- A facility's holidays have no working time, and a work centre can work only some of its facility's shifts.
CREATE TABLE facility_holidays (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    facility_id uuid NOT NULL,
    holiday_on date NOT NULL,
    name text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    CONSTRAINT ck_facility_holidays_name CHECK (((length(btrim(name)) >= 1) AND (length(btrim(name)) <= 200)))
);

ALTER TABLE ONLY facility_holidays FORCE ROW LEVEL SECURITY;

-- A state holiday a facility works on all the same.
CREATE TABLE facility_working_holidays (
    tenant_id uuid NOT NULL,
    facility_id uuid NOT NULL,
    state_holiday_id uuid NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid
);

ALTER TABLE ONLY facility_working_holidays FORCE ROW LEVEL SECURITY;

-- How much of an item's own (stock) unit one of another unit holds, for that item alone: a drum of glycerin is
-- 200 KG, a litre of it 1.26 KG, a box of these vials 12 PCS. Shared units convert by kind (GM to KG) for every
-- item; these rules add what only holds for one material or product. A rule never changes, so quantities converted
-- with it keep meaning what they did.
CREATE TABLE item_unit_conversions (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    item_kind text NOT NULL,
    item_id uuid NOT NULL,
    uom_id uuid NOT NULL,
    -- One of uom_id holds this many of the item's stock unit.
    factor numeric(24,12) NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_item_unit_conversions_factor CHECK ((factor > (0)::numeric)),
    CONSTRAINT ck_item_unit_conversions_kind CHECK ((item_kind = ANY (ARRAY['MATERIAL'::text, 'PRODUCT'::text])))
);

ALTER TABLE ONLY item_unit_conversions FORCE ROW LEVEL SECURITY;

CREATE TABLE material_receipt_items (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    receipt_id uuid NOT NULL,
    purchase_order_item_id uuid NOT NULL,
    material_id uuid NOT NULL,
    uom_id uuid NOT NULL,
    supplier_batch text NOT NULL,
    internal_batch text NOT NULL,
    quantity numeric(18,6) NOT NULL,
    inspection_required boolean NOT NULL,
    inspection_status text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL,
    disposition text,
    consumed_quantity numeric(18,6) DEFAULT 0 NOT NULL,
    -- Stock set aside for work orders stays on the lot, beside what was used, so ordinary consumption cannot take it.
    reserved_quantity numeric(18,6) DEFAULT 0 NOT NULL,
    expiry_date date,
    -- Stock sent away, in transit or received elsewhere. A lot received from another plant is placed there, not at the
    -- plant of its goods receipt, and names the lot it came from.
    transferred_quantity numeric(18,6) DEFAULT 0 NOT NULL,
    facility_id uuid,
    transferred_from_id uuid,
    -- A receipt line typed in another unit, as typed; its quantity is in the material's unit.
    entered_quantity numeric(18,6),
    entered_uom_id uuid,
    CONSTRAINT ck_material_receipt_items_entered CHECK (((entered_quantity IS NULL) = (entered_uom_id IS NULL))),
    CONSTRAINT ck_material_receipt_items_transfer_place CHECK (((facility_id IS NULL) = (transferred_from_id IS NULL))),
    CONSTRAINT ck_material_receipt_items_transferred CHECK ((transferred_quantity >= (0)::numeric)),
    CONSTRAINT ck_receipt_items_consumed CHECK (((consumed_quantity >= (0)::numeric) AND (consumed_quantity <= quantity))),
    CONSTRAINT ck_receipt_items_disposition CHECK ((disposition = ANY (ARRAY['ACCEPT'::text, 'REJECT'::text, 'HOLD'::text, 'REWORK'::text, 'CONDITIONAL_ACCEPTANCE'::text]))),
    CONSTRAINT ck_receipt_items_inspection CHECK ((inspection_status = ANY (ARRAY['NOT_REQUIRED'::text, 'PENDING'::text, 'IN_PROGRESS'::text, 'COMPLETED'::text, 'CANCELLED'::text]))),
    CONSTRAINT ck_receipt_items_quantity CHECK ((quantity > (0)::numeric)),
    CONSTRAINT ck_receipt_items_reserved CHECK (((reserved_quantity >= (0)::numeric) AND ((consumed_quantity + reserved_quantity) <= quantity)))
);

ALTER TABLE ONLY material_receipt_items FORCE ROW LEVEL SECURITY;

CREATE TABLE material_receipts (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    grn_number text NOT NULL,
    purchase_order_id uuid NOT NULL,
    supplier_id uuid NOT NULL,
    facility_id uuid NOT NULL,
    received_on date NOT NULL,
    delivery_note text,
    notes text,
    status text DEFAULT 'RECEIVED'::text NOT NULL,
    void_reason text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_material_receipts_status CHECK ((status = ANY (ARRAY['RECEIVED'::text, 'VOIDED'::text])))
);

ALTER TABLE ONLY material_receipts FORCE ROW LEVEL SECURITY;

CREATE TABLE material_specifications (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    material_id uuid NOT NULL,
    name text NOT NULL,
    nominal_value numeric(18,6),
    min_value numeric(18,6),
    max_value numeric(18,6),
    text_value text,
    uom_id uuid,
    notes text,
    sort_order integer DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_material_spec_range CHECK (((min_value IS NULL) OR (max_value IS NULL) OR (min_value <= max_value)))
);

ALTER TABLE ONLY material_specifications FORCE ROW LEVEL SECURITY;

CREATE TABLE materials (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    code text NOT NULL,
    name text NOT NULL,
    description text,
    grade text,
    category_id uuid,
    uom_id uuid NOT NULL,
    inspection_required boolean DEFAULT true NOT NULL,
    properties jsonb DEFAULT '{}'::jsonb NOT NULL,
    archived_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL,
    -- Lots can expire. A material's shelf life gives each received lot its last day of use unless one is entered;
    -- expired lots are not reserved, issued or consumed, and the rest are taken first expiring first.
    shelf_life_days integer,
    CONSTRAINT ck_materials_shelf_life CHECK (((shelf_life_days IS NULL) OR ((shelf_life_days >= 1) AND (shelf_life_days <= 36500))))
);

ALTER TABLE ONLY materials FORCE ROW LEVEL SECURITY;

CREATE TABLE product_categories (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    name text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL
);

ALTER TABLE ONLY product_categories FORCE ROW LEVEL SECURITY;

CREATE TABLE product_materials (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    product_id uuid NOT NULL,
    material_id uuid NOT NULL,
    quantity_per_unit numeric(18,6) NOT NULL,
    uom_id uuid NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_product_materials_quantity CHECK ((quantity_per_unit > (0)::numeric))
);

ALTER TABLE ONLY product_materials FORCE ROW LEVEL SECURITY;

CREATE TABLE product_revisions (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    product_id uuid NOT NULL,
    revision text NOT NULL,
    change_note text,
    effective_from date NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL
);

ALTER TABLE ONLY product_revisions FORCE ROW LEVEL SECURITY;

CREATE TABLE product_specifications (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    product_id uuid NOT NULL,
    name text NOT NULL,
    nominal_value numeric(18,6),
    min_value numeric(18,6),
    max_value numeric(18,6),
    text_value text,
    uom_id uuid,
    notes text,
    sort_order integer DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_product_spec_range CHECK (((min_value IS NULL) OR (max_value IS NULL) OR (min_value <= max_value)))
);

ALTER TABLE ONLY product_specifications FORCE ROW LEVEL SECURITY;

CREATE TABLE production_lines (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    facility_id uuid NOT NULL,
    code text NOT NULL,
    name text NOT NULL,
    archived_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL
);

ALTER TABLE ONLY production_lines FORCE ROW LEVEL SECURITY;

CREATE TABLE products (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    code text NOT NULL,
    name text NOT NULL,
    description text,
    product_type text NOT NULL,
    category_id uuid,
    uom_id uuid NOT NULL,
    current_revision text DEFAULT 'A'::text NOT NULL,
    archived_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL,
    -- Finished batches can expire. A product's shelf life counts from the day a batch is completed. A repacked product
    -- expires no later than what it was made from. The date is the batch's last day of use; null does not expire.
    shelf_life_days integer,
    expires_with_contents boolean DEFAULT false NOT NULL,
    -- A product decides for itself whether its units carry serial numbers, or follows the organisation's setting.
    -- Its yield is what a batch made against what was planned, in percent; outside the range someone says why.
    serial_tracking character varying(20) DEFAULT 'ORGANISATION'::character varying NOT NULL,
    yield_min_percent numeric(7,3),
    yield_max_percent numeric(7,3),
    CONSTRAINT ck_products_serial_tracking CHECK (((serial_tracking)::text = ANY ((ARRAY['ORGANISATION'::character varying, 'ALWAYS'::character varying, 'NEVER'::character varying])::text[]))),
    CONSTRAINT ck_products_shelf_life CHECK (((shelf_life_days IS NULL) OR ((shelf_life_days >= 1) AND (shelf_life_days <= 36500)))),
    CONSTRAINT ck_products_type CHECK ((product_type = ANY (ARRAY['FINISHED'::text, 'SEMI_FINISHED'::text]))),
    CONSTRAINT ck_products_yield CHECK (((yield_min_percent > (0)::numeric) AND (yield_max_percent > (0)::numeric) AND (yield_min_percent <= yield_max_percent)))
);

ALTER TABLE ONLY products FORCE ROW LEVEL SECURITY;

CREATE TABLE purchase_order_items (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    purchase_order_id uuid NOT NULL,
    line_number integer NOT NULL,
    material_id uuid NOT NULL,
    uom_id uuid NOT NULL,
    ordered_quantity numeric(18,6) NOT NULL,
    received_quantity numeric(18,6) DEFAULT 0 NOT NULL,
    unit_price numeric(18,4),
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL,
    -- A purchase order line ordered in another unit than the material is kept in, such as 4 DRUM of a material kept in
    -- KG: what was ordered, as typed. ordered_quantity stays in the material's unit (800 KG), and its unit price is per
    -- ordered unit.
    entered_quantity numeric(18,6),
    entered_uom_id uuid,
    CONSTRAINT ck_po_items_ordered CHECK ((ordered_quantity > (0)::numeric)),
    CONSTRAINT ck_po_items_received CHECK (((received_quantity >= (0)::numeric) AND (received_quantity <= ordered_quantity))),
    CONSTRAINT ck_purchase_order_items_entered CHECK (((entered_quantity IS NULL) = (entered_uom_id IS NULL)))
);

ALTER TABLE ONLY purchase_order_items FORCE ROW LEVEL SECURITY;

CREATE TABLE purchase_orders (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    po_number text NOT NULL,
    supplier_id uuid NOT NULL,
    facility_id uuid NOT NULL,
    status text DEFAULT 'DRAFT'::text NOT NULL,
    order_date date NOT NULL,
    expected_date date,
    notes text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_purchase_orders_status CHECK ((status = ANY (ARRAY['DRAFT'::text, 'ISSUED'::text, 'PARTIALLY_RECEIVED'::text, 'RECEIVED'::text, 'CLOSED'::text, 'CANCELLED'::text])))
);

ALTER TABLE ONLY purchase_orders FORCE ROW LEVEL SECURITY;

CREATE TABLE shifts (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    facility_id uuid NOT NULL,
    name text NOT NULL,
    starts_at time without time zone NOT NULL,
    ends_at time without time zone NOT NULL,
    archived_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL,
    -- A facility's shifts (from V3) gain the days they run and a break, so capacity can be worked out from them.
    -- Existing shifts are taken to run every day, as they had no days before.
    break_minutes integer DEFAULT 0 NOT NULL,
    -- Monday 1, Tuesday 2, Wednesday 4 ... Sunday 64.
    days_of_week integer DEFAULT 127 NOT NULL,
    CONSTRAINT ck_shifts_break CHECK (((break_minutes >= 0) AND (break_minutes < 1440))),
    CONSTRAINT ck_shifts_days CHECK (((days_of_week >= 1) AND (days_of_week <= 127)))
);

ALTER TABLE ONLY shifts FORCE ROW LEVEL SECURITY;

-- Holidays an organisation keeps for a whole state, or for all of India, which every facility there takes.
-- region: a state's two-digit GST code, such as 27 for Maharashtra, or ALL for every state.
CREATE TABLE state_holidays (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    region text NOT NULL,
    holiday_on date NOT NULL,
    name text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    CONSTRAINT ck_state_holidays_name CHECK (((length(btrim(name)) >= 1) AND (length(btrim(name)) <= 200))),
    CONSTRAINT ck_state_holidays_region CHECK (((region = 'ALL'::text) OR (region ~ '^[0-9]{2}$'::text)))
);

ALTER TABLE ONLY state_holidays FORCE ROW LEVEL SECURITY;

CREATE TABLE stock_transfer_items (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    transfer_id uuid NOT NULL,
    source_lot_id uuid,
    source_batch_id uuid,
    quantity numeric(18,6) NOT NULL,
    received_lot_id uuid,
    received_batch_id uuid,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL,
    entered_quantity numeric(18,6),
    entered_uom_id uuid,
    CONSTRAINT ck_stock_transfer_items_entered CHECK (((entered_quantity IS NULL) = (entered_uom_id IS NULL))),
    CONSTRAINT ck_stock_transfer_items_quantity CHECK ((quantity > (0)::numeric)),
    CONSTRAINT ck_stock_transfer_items_received CHECK (((received_lot_id IS NULL) OR (source_lot_id IS NOT NULL))),
    CONSTRAINT ck_stock_transfer_items_received_batch CHECK (((received_batch_id IS NULL) OR (source_batch_id IS NOT NULL))),
    CONSTRAINT ck_stock_transfer_items_source CHECK ((num_nonnulls(source_lot_id, source_batch_id) = 1))
);

ALTER TABLE ONLY stock_transfer_items FORCE ROW LEVEL SECURITY;

-- Moving stock between plants. What is sent leaves its lot or batch at once, and is in transit until the other plant
-- receives it. On receipt it becomes a lot or batch of its own there, which names where it came from, so traces,
-- recalls and holds follow it.
CREATE TABLE stock_transfers (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    transfer_number text NOT NULL,
    from_facility_id uuid NOT NULL,
    to_facility_id uuid NOT NULL,
    status text DEFAULT 'IN_TRANSIT'::text NOT NULL,
    sent_on date NOT NULL,
    received_on date,
    received_by uuid,
    note text,
    cancel_reason text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_stock_transfers_cancelled CHECK (((status = 'CANCELLED'::text) = (cancel_reason IS NOT NULL))),
    CONSTRAINT ck_stock_transfers_note CHECK (((note IS NULL) OR (length(note) <= 1000))),
    CONSTRAINT ck_stock_transfers_places CHECK ((from_facility_id <> to_facility_id)),
    CONSTRAINT ck_stock_transfers_reason CHECK (((cancel_reason IS NULL) OR ((length(btrim(cancel_reason)) >= 1) AND (length(btrim(cancel_reason)) <= 1000)))),
    CONSTRAINT ck_stock_transfers_received CHECK (((status = 'RECEIVED'::text) = (received_on IS NOT NULL))),
    CONSTRAINT ck_stock_transfers_status CHECK ((status = ANY (ARRAY['IN_TRANSIT'::text, 'RECEIVED'::text, 'CANCELLED'::text])))
);

ALTER TABLE ONLY stock_transfers FORCE ROW LEVEL SECURITY;

CREATE TABLE supplier_categories (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    name text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL
);

ALTER TABLE ONLY supplier_categories FORCE ROW LEVEL SECURITY;

CREATE TABLE supplier_contacts (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    supplier_id uuid NOT NULL,
    name text NOT NULL,
    designation text,
    email text,
    phone text,
    is_primary boolean DEFAULT false NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL
);

ALTER TABLE ONLY supplier_contacts FORCE ROW LEVEL SECURITY;

CREATE TABLE suppliers (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    code text NOT NULL,
    name text NOT NULL,
    legal_name text,
    gstin text,
    category_id uuid,
    email text,
    phone text,
    address text,
    city text,
    state text,
    postal_code text,
    country_code text DEFAULT 'IN'::text NOT NULL,
    status text DEFAULT 'DRAFT'::text NOT NULL,
    status_note text,
    approved_by uuid,
    approved_at timestamp with time zone,
    archived_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL,
    -- Who sent a supplier for approval, so the approval can be made by someone else. Suppliers already waiting have no
    -- recorded submitter and can be approved by anyone who may approve.
    submitted_by uuid,
    submitted_at timestamp with time zone,
    CONSTRAINT ck_suppliers_gstin CHECK (((gstin IS NULL) OR (gstin ~ '^[0-9]{2}[A-Z0-9]{13}$'::text))),
    CONSTRAINT ck_suppliers_status CHECK ((status = ANY (ARRAY['DRAFT'::text, 'PENDING_APPROVAL'::text, 'APPROVED'::text, 'REJECTED'::text, 'BLOCKED'::text])))
);

ALTER TABLE ONLY suppliers FORCE ROW LEVEL SECURITY;

-- tenant_id is NULL for the shared defaults, which tenants can use but not change.
CREATE TABLE units_of_measure (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    tenant_id uuid,
    code text NOT NULL,
    name text NOT NULL,
    dimension text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL,
    -- How many of its dimension's base unit this holds. A unit without a factor converts only to itself.
    to_base numeric(24,12),
    CONSTRAINT ck_units_to_base CHECK (((to_base IS NULL) OR (to_base > (0)::numeric)))
);

ALTER TABLE ONLY units_of_measure FORCE ROW LEVEL SECURITY;

-- Row-level security and the updated_at trigger for a table with a tenant_id. Use for every new tenant table.
CREATE FUNCTION apply_tenant_standards(target regclass) RETURNS void
    LANGUAGE plpgsql
    AS $$
BEGIN
    EXECUTE format('ALTER TABLE %s ENABLE ROW LEVEL SECURITY', target);
    EXECUTE format('ALTER TABLE %s FORCE ROW LEVEL SECURITY', target);
    EXECUTE format('CREATE POLICY tenant_isolation ON %s USING (tenant_id = current_tenant_id()) '
                       || 'WITH CHECK (tenant_id = current_tenant_id())', target);
    EXECUTE format('CREATE TRIGGER trg_updated_at BEFORE UPDATE ON %s '
                       || 'FOR EACH ROW EXECUTE FUNCTION set_updated_at()', target);
END;
$$;

-- A quantity in another unit of the same kind, for reports. Null when the two cannot be converted. Runs as the
-- caller, so it sees only the units the caller can.
CREATE FUNCTION convert_quantity(p_quantity numeric, p_from uuid, p_to uuid) RETURNS numeric
    LANGUAGE sql STABLE
    SET search_path TO 'public'
    AS $$
    SELECT CASE WHEN p_from = p_to THEN p_quantity
                ELSE (SELECT p_quantity * f.to_base / t.to_base
                      FROM units_of_measure f, units_of_measure t
                      WHERE f.id = p_from AND t.id = p_to AND lower(f.dimension) = lower(t.dimension)) END;
$$;

-- Starting rows, loaded before row-level security is switched on.

INSERT INTO units_of_measure (id, tenant_id, code, name, dimension, created_at, updated_at, created_by, updated_by, version, to_base) VALUES ('bd19c855-d433-43fd-beff-15091af21dd2', NULL, 'HB', 'Brinell', 'Hardness', '2026-10-31 22:37:39.635073+00', '2026-10-31 22:37:39.635073+00', NULL, NULL, 0, NULL);
INSERT INTO units_of_measure (id, tenant_id, code, name, dimension, created_at, updated_at, created_by, updated_by, version, to_base) VALUES ('cd8fb72e-b452-48cb-8377-15d61ecca136', NULL, 'HRC', 'Rockwell C', 'Hardness', '2026-10-31 22:37:39.635073+00', '2026-10-31 22:37:39.635073+00', NULL, NULL, 0, NULL);
INSERT INTO units_of_measure (id, tenant_id, code, name, dimension, created_at, updated_at, created_by, updated_by, version, to_base) VALUES ('bbef4150-8b35-425c-b3af-e848d0f85523', NULL, '°C', 'Celsius', 'Temperature', '2026-10-31 22:37:39.635073+00', '2026-10-31 22:37:39.635073+00', NULL, NULL, 0, NULL);
INSERT INTO units_of_measure (id, tenant_id, code, name, dimension, created_at, updated_at, created_by, updated_by, version, to_base) VALUES ('71d2c9c7-034b-45e8-9613-206e7ce3e11e', NULL, 'MM', 'Millimetre', 'Length', '2026-10-31 22:37:39.635073+00', '2026-12-01 07:27:33.025074+00', NULL, NULL, 0, 0.001000000000);
INSERT INTO units_of_measure (id, tenant_id, code, name, dimension, created_at, updated_at, created_by, updated_by, version, to_base) VALUES ('f16aeb87-19d4-4def-a3d2-8efb0b9dc211', NULL, 'CM', 'Centimetre', 'Length', '2026-10-31 22:37:39.635073+00', '2026-12-01 07:27:33.025074+00', NULL, NULL, 0, 0.010000000000);
INSERT INTO units_of_measure (id, tenant_id, code, name, dimension, created_at, updated_at, created_by, updated_by, version, to_base) VALUES ('f79188cc-bc51-4686-86d1-606392e12f4e', NULL, 'M', 'Metre', 'Length', '2026-10-31 22:37:39.635073+00', '2026-12-01 07:27:33.025074+00', NULL, NULL, 0, 1.000000000000);
INSERT INTO units_of_measure (id, tenant_id, code, name, dimension, created_at, updated_at, created_by, updated_by, version, to_base) VALUES ('176ab7a8-4ebf-4d05-ba87-6984750c4eb4', NULL, 'GM', 'Gram', 'Mass', '2026-10-31 22:37:39.635073+00', '2026-12-01 07:27:33.025074+00', NULL, NULL, 0, 0.001000000000);
INSERT INTO units_of_measure (id, tenant_id, code, name, dimension, created_at, updated_at, created_by, updated_by, version, to_base) VALUES ('aa91e891-f069-4a34-9a71-cc6f13cf7e66', NULL, 'KG', 'Kilogram', 'Mass', '2026-10-31 22:37:39.635073+00', '2026-12-01 07:27:33.025074+00', NULL, NULL, 0, 1.000000000000);
INSERT INTO units_of_measure (id, tenant_id, code, name, dimension, created_at, updated_at, created_by, updated_by, version, to_base) VALUES ('9cfe612a-8d19-4fef-a259-354fcee95bbe', NULL, 'ML', 'Millilitre', 'Volume', '2026-10-31 22:37:39.635073+00', '2026-12-01 07:27:33.025074+00', NULL, NULL, 0, 0.001000000000);
INSERT INTO units_of_measure (id, tenant_id, code, name, dimension, created_at, updated_at, created_by, updated_by, version, to_base) VALUES ('13d567dd-d81a-4bdc-8c33-c8c249ef53c6', NULL, 'LTR', 'Litre', 'Volume', '2026-10-31 22:37:39.635073+00', '2026-12-01 07:27:33.025074+00', NULL, NULL, 0, 1.000000000000);
INSERT INTO units_of_measure (id, tenant_id, code, name, dimension, created_at, updated_at, created_by, updated_by, version, to_base) VALUES ('535d4233-b895-492f-969e-1d489ddc74e1', NULL, 'PCS', 'Pieces', 'Count', '2026-10-31 22:37:39.635073+00', '2026-12-01 07:27:33.025074+00', NULL, NULL, 0, 1.000000000000);
INSERT INTO units_of_measure (id, tenant_id, code, name, dimension, created_at, updated_at, created_by, updated_by, version, to_base) VALUES ('0d3f6a52-6c1e-4b8e-9a51-2f7d9c41a0e3', NULL, '%', 'Percent', 'Ratio', '2026-12-01 07:27:36.754323+00', '2026-12-01 07:27:36.754323+00', NULL, NULL, 0, NULL);

ALTER TABLE ONLY attachments
    ADD CONSTRAINT attachments_pkey PRIMARY KEY (id);

ALTER TABLE ONLY departments
    ADD CONSTRAINT departments_pkey PRIMARY KEY (id);

ALTER TABLE ONLY document_sequences
    ADD CONSTRAINT document_sequences_pkey PRIMARY KEY (tenant_id, sequence_key);

ALTER TABLE ONLY facilities
    ADD CONSTRAINT facilities_pkey PRIMARY KEY (id);

ALTER TABLE ONLY facility_holidays
    ADD CONSTRAINT facility_holidays_pkey PRIMARY KEY (id);

ALTER TABLE ONLY facility_working_holidays
    ADD CONSTRAINT facility_working_holidays_pkey PRIMARY KEY (facility_id, state_holiday_id);

ALTER TABLE ONLY item_unit_conversions
    ADD CONSTRAINT item_unit_conversions_pkey PRIMARY KEY (id);

ALTER TABLE ONLY material_receipt_items
    ADD CONSTRAINT material_receipt_items_pkey PRIMARY KEY (id);

ALTER TABLE ONLY material_receipts
    ADD CONSTRAINT material_receipts_pkey PRIMARY KEY (id);

ALTER TABLE ONLY material_specifications
    ADD CONSTRAINT material_specifications_pkey PRIMARY KEY (id);

ALTER TABLE ONLY materials
    ADD CONSTRAINT materials_pkey PRIMARY KEY (id);

ALTER TABLE ONLY product_categories
    ADD CONSTRAINT product_categories_pkey PRIMARY KEY (id);

ALTER TABLE ONLY product_materials
    ADD CONSTRAINT product_materials_pkey PRIMARY KEY (id);

ALTER TABLE ONLY product_revisions
    ADD CONSTRAINT product_revisions_pkey PRIMARY KEY (id);

ALTER TABLE ONLY product_specifications
    ADD CONSTRAINT product_specifications_pkey PRIMARY KEY (id);

ALTER TABLE ONLY production_lines
    ADD CONSTRAINT production_lines_pkey PRIMARY KEY (id);

ALTER TABLE ONLY products
    ADD CONSTRAINT products_pkey PRIMARY KEY (id);

ALTER TABLE ONLY purchase_order_items
    ADD CONSTRAINT purchase_order_items_pkey PRIMARY KEY (id);

ALTER TABLE ONLY purchase_orders
    ADD CONSTRAINT purchase_orders_pkey PRIMARY KEY (id);

ALTER TABLE ONLY shifts
    ADD CONSTRAINT shifts_pkey PRIMARY KEY (id);

ALTER TABLE ONLY state_holidays
    ADD CONSTRAINT state_holidays_pkey PRIMARY KEY (id);

ALTER TABLE ONLY stock_transfer_items
    ADD CONSTRAINT stock_transfer_items_pkey PRIMARY KEY (id);

ALTER TABLE ONLY stock_transfers
    ADD CONSTRAINT stock_transfers_pkey PRIMARY KEY (id);

ALTER TABLE ONLY supplier_categories
    ADD CONSTRAINT supplier_categories_pkey PRIMARY KEY (id);

ALTER TABLE ONLY supplier_contacts
    ADD CONSTRAINT supplier_contacts_pkey PRIMARY KEY (id);

ALTER TABLE ONLY suppliers
    ADD CONSTRAINT suppliers_pkey PRIMARY KEY (id);

ALTER TABLE ONLY units_of_measure
    ADD CONSTRAINT units_of_measure_pkey PRIMARY KEY (id);

ALTER TABLE ONLY attachments
    ADD CONSTRAINT uq_attachments_tenant_id UNIQUE (tenant_id, id);

ALTER TABLE ONLY departments
    ADD CONSTRAINT uq_departments_code UNIQUE (tenant_id, facility_id, code);

ALTER TABLE ONLY departments
    ADD CONSTRAINT uq_departments_tenant_id UNIQUE (tenant_id, id);

ALTER TABLE ONLY facilities
    ADD CONSTRAINT uq_facilities_code UNIQUE (tenant_id, code);

ALTER TABLE ONLY facilities
    ADD CONSTRAINT uq_facilities_tenant_id UNIQUE (tenant_id, id);

ALTER TABLE ONLY item_unit_conversions
    ADD CONSTRAINT uq_item_unit_conversions UNIQUE (tenant_id, item_id, uom_id);

ALTER TABLE ONLY material_receipt_items
    ADD CONSTRAINT uq_material_receipt_items_batch UNIQUE (tenant_id, internal_batch);

ALTER TABLE ONLY material_receipt_items
    ADD CONSTRAINT uq_material_receipt_items_tenant_id UNIQUE (tenant_id, id);

ALTER TABLE ONLY material_receipts
    ADD CONSTRAINT uq_material_receipts_number UNIQUE (tenant_id, grn_number);

ALTER TABLE ONLY material_receipts
    ADD CONSTRAINT uq_material_receipts_tenant_id UNIQUE (tenant_id, id);

ALTER TABLE ONLY material_specifications
    ADD CONSTRAINT uq_material_specifications_tenant_id UNIQUE (tenant_id, id);

ALTER TABLE ONLY materials
    ADD CONSTRAINT uq_materials_code UNIQUE (tenant_id, code);

ALTER TABLE ONLY materials
    ADD CONSTRAINT uq_materials_tenant_id UNIQUE (tenant_id, id);

ALTER TABLE ONLY product_categories
    ADD CONSTRAINT uq_product_categories_name UNIQUE (tenant_id, name);

ALTER TABLE ONLY product_categories
    ADD CONSTRAINT uq_product_categories_tenant_id UNIQUE (tenant_id, id);

ALTER TABLE ONLY product_materials
    ADD CONSTRAINT uq_product_materials UNIQUE (tenant_id, product_id, material_id);

ALTER TABLE ONLY product_materials
    ADD CONSTRAINT uq_product_materials_tenant_id UNIQUE (tenant_id, id);

ALTER TABLE ONLY product_revisions
    ADD CONSTRAINT uq_product_revisions UNIQUE (tenant_id, product_id, revision);

ALTER TABLE ONLY product_revisions
    ADD CONSTRAINT uq_product_revisions_tenant_id UNIQUE (tenant_id, id);

ALTER TABLE ONLY product_specifications
    ADD CONSTRAINT uq_product_specifications_tenant_id UNIQUE (tenant_id, id);

ALTER TABLE ONLY production_lines
    ADD CONSTRAINT uq_production_lines_code UNIQUE (tenant_id, facility_id, code);

ALTER TABLE ONLY production_lines
    ADD CONSTRAINT uq_production_lines_tenant_id UNIQUE (tenant_id, id);

ALTER TABLE ONLY products
    ADD CONSTRAINT uq_products_code UNIQUE (tenant_id, code);

ALTER TABLE ONLY products
    ADD CONSTRAINT uq_products_tenant_id UNIQUE (tenant_id, id);

ALTER TABLE ONLY purchase_order_items
    ADD CONSTRAINT uq_purchase_order_items_line UNIQUE (tenant_id, purchase_order_id, line_number);

ALTER TABLE ONLY purchase_order_items
    ADD CONSTRAINT uq_purchase_order_items_tenant_id UNIQUE (tenant_id, id);

ALTER TABLE ONLY purchase_orders
    ADD CONSTRAINT uq_purchase_orders_number UNIQUE (tenant_id, po_number);

ALTER TABLE ONLY purchase_orders
    ADD CONSTRAINT uq_purchase_orders_tenant_id UNIQUE (tenant_id, id);

ALTER TABLE ONLY shifts
    ADD CONSTRAINT uq_shifts_name UNIQUE (tenant_id, facility_id, name);

ALTER TABLE ONLY shifts
    ADD CONSTRAINT uq_shifts_tenant_id UNIQUE (tenant_id, id);

ALTER TABLE ONLY state_holidays
    ADD CONSTRAINT uq_state_holidays_tenant_id UNIQUE (tenant_id, id);

ALTER TABLE ONLY stock_transfer_items
    ADD CONSTRAINT uq_stock_transfer_items_tenant_id UNIQUE (tenant_id, id);

ALTER TABLE ONLY stock_transfers
    ADD CONSTRAINT uq_stock_transfers_tenant_id UNIQUE (tenant_id, id);

ALTER TABLE ONLY supplier_categories
    ADD CONSTRAINT uq_supplier_categories_name UNIQUE (tenant_id, name);

ALTER TABLE ONLY supplier_categories
    ADD CONSTRAINT uq_supplier_categories_tenant_id UNIQUE (tenant_id, id);

ALTER TABLE ONLY supplier_contacts
    ADD CONSTRAINT uq_supplier_contacts_tenant_id UNIQUE (tenant_id, id);

ALTER TABLE ONLY suppliers
    ADD CONSTRAINT uq_suppliers_code UNIQUE (tenant_id, code);

ALTER TABLE ONLY suppliers
    ADD CONSTRAINT uq_suppliers_tenant_id UNIQUE (tenant_id, id);

CREATE INDEX ix_attachments_parent ON attachments USING btree (tenant_id, entity_type, entity_id);

CREATE INDEX ix_facility_working_holidays_holiday ON facility_working_holidays USING btree (state_holiday_id);

CREATE INDEX ix_material_receipt_items_facility ON material_receipt_items USING btree (tenant_id, facility_id) WHERE (facility_id IS NOT NULL);

CREATE INDEX ix_material_receipt_items_material_id ON material_receipt_items USING btree (tenant_id, material_id);

CREATE INDEX ix_material_receipt_items_transferred_from ON material_receipt_items USING btree (tenant_id, transferred_from_id) WHERE (transferred_from_id IS NOT NULL);

CREATE INDEX ix_material_receipts_facility_id ON material_receipts USING btree (tenant_id, facility_id);

CREATE INDEX ix_material_receipts_po ON material_receipts USING btree (tenant_id, purchase_order_id);

CREATE INDEX ix_material_receipts_supplier_id ON material_receipts USING btree (tenant_id, supplier_id);

CREATE INDEX ix_material_specifications_material ON material_specifications USING btree (tenant_id, material_id);

CREATE INDEX ix_materials_name_trgm ON materials USING gin (name gin_trgm_ops);

CREATE INDEX ix_product_materials_material_id ON product_materials USING btree (tenant_id, material_id);

CREATE INDEX ix_product_specifications_product ON product_specifications USING btree (tenant_id, product_id);

CREATE INDEX ix_products_name_trgm ON products USING gin (name gin_trgm_ops);

CREATE INDEX ix_purchase_order_items_material ON purchase_order_items USING btree (tenant_id, material_id);

CREATE INDEX ix_purchase_orders_facility_id ON purchase_orders USING btree (tenant_id, facility_id);

CREATE INDEX ix_purchase_orders_status ON purchase_orders USING btree (tenant_id, status);

CREATE INDEX ix_purchase_orders_supplier ON purchase_orders USING btree (tenant_id, supplier_id);

CREATE INDEX ix_receipt_items_inspection ON material_receipt_items USING btree (tenant_id, inspection_status);

CREATE INDEX ix_receipt_items_receipt ON material_receipt_items USING btree (tenant_id, receipt_id);

CREATE INDEX ix_receipt_items_supplier_batch ON material_receipt_items USING btree (tenant_id, supplier_batch);

CREATE INDEX ix_stock_transfer_items_received_batch ON stock_transfer_items USING btree (tenant_id, received_batch_id);

CREATE INDEX ix_stock_transfer_items_received_lot ON stock_transfer_items USING btree (tenant_id, received_lot_id);

CREATE INDEX ix_stock_transfer_items_source_batch ON stock_transfer_items USING btree (tenant_id, source_batch_id);

CREATE INDEX ix_stock_transfer_items_source_lot ON stock_transfer_items USING btree (tenant_id, source_lot_id);

CREATE INDEX ix_stock_transfer_items_transfer ON stock_transfer_items USING btree (tenant_id, transfer_id);

CREATE INDEX ix_stock_transfers_from ON stock_transfers USING btree (tenant_id, from_facility_id);

CREATE INDEX ix_stock_transfers_to ON stock_transfers USING btree (tenant_id, to_facility_id);

CREATE INDEX ix_supplier_contacts_supplier ON supplier_contacts USING btree (tenant_id, supplier_id);

CREATE INDEX ix_suppliers_name_trgm ON suppliers USING gin (name gin_trgm_ops);

CREATE INDEX ix_suppliers_tenant_status ON suppliers USING btree (tenant_id, status);

CREATE UNIQUE INDEX uq_facility_holidays_day ON facility_holidays USING btree (tenant_id, facility_id, holiday_on);

CREATE UNIQUE INDEX uq_state_holidays_day ON state_holidays USING btree (tenant_id, region, holiday_on);

CREATE UNIQUE INDEX uq_stock_transfers_number ON stock_transfers USING btree (tenant_id, transfer_number);

CREATE UNIQUE INDEX uq_units_system_code ON units_of_measure USING btree (code) WHERE (tenant_id IS NULL);

CREATE UNIQUE INDEX uq_units_tenant_code ON units_of_measure USING btree (tenant_id, code) WHERE (tenant_id IS NOT NULL);

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON attachments FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON departments FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON facilities FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON material_receipt_items FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON material_receipts FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON material_specifications FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON materials FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON product_categories FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON product_materials FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON product_revisions FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON product_specifications FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON production_lines FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON products FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON purchase_order_items FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON purchase_orders FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON shifts FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON stock_transfer_items FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON stock_transfers FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON supplier_categories FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON supplier_contacts FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON suppliers FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON units_of_measure FOR EACH ROW EXECUTE FUNCTION set_updated_at();

ALTER TABLE ONLY attachments
    ADD CONSTRAINT attachments_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY departments
    ADD CONSTRAINT departments_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY document_sequences
    ADD CONSTRAINT document_sequences_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY facilities
    ADD CONSTRAINT facilities_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY departments
    ADD CONSTRAINT fk_departments_facility_id FOREIGN KEY (tenant_id, facility_id) REFERENCES facilities(tenant_id, id);

ALTER TABLE ONLY facility_holidays
    ADD CONSTRAINT fk_facility_holidays_facility FOREIGN KEY (tenant_id, facility_id) REFERENCES facilities(tenant_id, id);

ALTER TABLE ONLY facility_holidays
    ADD CONSTRAINT fk_facility_holidays_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY facility_working_holidays
    ADD CONSTRAINT fk_facility_working_holidays_facility FOREIGN KEY (tenant_id, facility_id) REFERENCES facilities(tenant_id, id);

ALTER TABLE ONLY facility_working_holidays
    ADD CONSTRAINT fk_facility_working_holidays_holiday FOREIGN KEY (tenant_id, state_holiday_id) REFERENCES state_holidays(tenant_id, id) ON DELETE CASCADE;

ALTER TABLE ONLY facility_working_holidays
    ADD CONSTRAINT fk_facility_working_holidays_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY item_unit_conversions
    ADD CONSTRAINT fk_item_unit_conversions_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY item_unit_conversions
    ADD CONSTRAINT fk_item_unit_conversions_uom FOREIGN KEY (uom_id) REFERENCES units_of_measure(id);

ALTER TABLE ONLY material_receipt_items
    ADD CONSTRAINT fk_material_receipt_items_facility FOREIGN KEY (tenant_id, facility_id) REFERENCES facilities(tenant_id, id);

ALTER TABLE ONLY material_receipt_items
    ADD CONSTRAINT fk_material_receipt_items_material_id FOREIGN KEY (tenant_id, material_id) REFERENCES materials(tenant_id, id);

ALTER TABLE ONLY material_receipt_items
    ADD CONSTRAINT fk_material_receipt_items_purchase_order_item_id FOREIGN KEY (tenant_id, purchase_order_item_id) REFERENCES purchase_order_items(tenant_id, id);

ALTER TABLE ONLY material_receipt_items
    ADD CONSTRAINT fk_material_receipt_items_receipt_id FOREIGN KEY (tenant_id, receipt_id) REFERENCES material_receipts(tenant_id, id);

ALTER TABLE ONLY material_receipt_items
    ADD CONSTRAINT fk_material_receipt_items_transferred_from FOREIGN KEY (tenant_id, transferred_from_id) REFERENCES material_receipt_items(tenant_id, id);

ALTER TABLE ONLY material_receipts
    ADD CONSTRAINT fk_material_receipts_facility_id FOREIGN KEY (tenant_id, facility_id) REFERENCES facilities(tenant_id, id);

ALTER TABLE ONLY material_receipts
    ADD CONSTRAINT fk_material_receipts_purchase_order_id FOREIGN KEY (tenant_id, purchase_order_id) REFERENCES purchase_orders(tenant_id, id);

ALTER TABLE ONLY material_receipts
    ADD CONSTRAINT fk_material_receipts_supplier_id FOREIGN KEY (tenant_id, supplier_id) REFERENCES suppliers(tenant_id, id);

ALTER TABLE ONLY material_specifications
    ADD CONSTRAINT fk_material_specifications_material_id FOREIGN KEY (tenant_id, material_id) REFERENCES materials(tenant_id, id);

ALTER TABLE ONLY materials
    ADD CONSTRAINT fk_materials_category_id FOREIGN KEY (tenant_id, category_id) REFERENCES product_categories(tenant_id, id);

ALTER TABLE ONLY product_materials
    ADD CONSTRAINT fk_product_materials_material_id FOREIGN KEY (tenant_id, material_id) REFERENCES materials(tenant_id, id);

ALTER TABLE ONLY product_materials
    ADD CONSTRAINT fk_product_materials_product_id FOREIGN KEY (tenant_id, product_id) REFERENCES products(tenant_id, id);

ALTER TABLE ONLY product_revisions
    ADD CONSTRAINT fk_product_revisions_product_id FOREIGN KEY (tenant_id, product_id) REFERENCES products(tenant_id, id);

ALTER TABLE ONLY product_specifications
    ADD CONSTRAINT fk_product_specifications_product_id FOREIGN KEY (tenant_id, product_id) REFERENCES products(tenant_id, id);

ALTER TABLE ONLY production_lines
    ADD CONSTRAINT fk_production_lines_facility_id FOREIGN KEY (tenant_id, facility_id) REFERENCES facilities(tenant_id, id);

ALTER TABLE ONLY products
    ADD CONSTRAINT fk_products_category_id FOREIGN KEY (tenant_id, category_id) REFERENCES product_categories(tenant_id, id);

ALTER TABLE ONLY purchase_order_items
    ADD CONSTRAINT fk_purchase_order_items_material_id FOREIGN KEY (tenant_id, material_id) REFERENCES materials(tenant_id, id);

ALTER TABLE ONLY purchase_order_items
    ADD CONSTRAINT fk_purchase_order_items_purchase_order_id FOREIGN KEY (tenant_id, purchase_order_id) REFERENCES purchase_orders(tenant_id, id);

ALTER TABLE ONLY purchase_orders
    ADD CONSTRAINT fk_purchase_orders_facility_id FOREIGN KEY (tenant_id, facility_id) REFERENCES facilities(tenant_id, id);

ALTER TABLE ONLY purchase_orders
    ADD CONSTRAINT fk_purchase_orders_supplier_id FOREIGN KEY (tenant_id, supplier_id) REFERENCES suppliers(tenant_id, id);

ALTER TABLE ONLY shifts
    ADD CONSTRAINT fk_shifts_facility_id FOREIGN KEY (tenant_id, facility_id) REFERENCES facilities(tenant_id, id);

ALTER TABLE ONLY state_holidays
    ADD CONSTRAINT fk_state_holidays_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY stock_transfer_items
    ADD CONSTRAINT fk_stock_transfer_items_received_lot FOREIGN KEY (tenant_id, received_lot_id) REFERENCES material_receipt_items(tenant_id, id);

ALTER TABLE ONLY stock_transfer_items
    ADD CONSTRAINT fk_stock_transfer_items_source_lot FOREIGN KEY (tenant_id, source_lot_id) REFERENCES material_receipt_items(tenant_id, id);

ALTER TABLE ONLY stock_transfer_items
    ADD CONSTRAINT fk_stock_transfer_items_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY stock_transfer_items
    ADD CONSTRAINT fk_stock_transfer_items_transfer FOREIGN KEY (tenant_id, transfer_id) REFERENCES stock_transfers(tenant_id, id);

ALTER TABLE ONLY stock_transfers
    ADD CONSTRAINT fk_stock_transfers_from FOREIGN KEY (tenant_id, from_facility_id) REFERENCES facilities(tenant_id, id);

ALTER TABLE ONLY stock_transfers
    ADD CONSTRAINT fk_stock_transfers_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY stock_transfers
    ADD CONSTRAINT fk_stock_transfers_to FOREIGN KEY (tenant_id, to_facility_id) REFERENCES facilities(tenant_id, id);

ALTER TABLE ONLY supplier_contacts
    ADD CONSTRAINT fk_supplier_contacts_supplier_id FOREIGN KEY (tenant_id, supplier_id) REFERENCES suppliers(tenant_id, id);

ALTER TABLE ONLY suppliers
    ADD CONSTRAINT fk_suppliers_category_id FOREIGN KEY (tenant_id, category_id) REFERENCES supplier_categories(tenant_id, id);

ALTER TABLE ONLY material_receipt_items
    ADD CONSTRAINT material_receipt_items_entered_uom_id_fkey FOREIGN KEY (entered_uom_id) REFERENCES units_of_measure(id);

ALTER TABLE ONLY material_receipt_items
    ADD CONSTRAINT material_receipt_items_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY material_receipt_items
    ADD CONSTRAINT material_receipt_items_uom_id_fkey FOREIGN KEY (uom_id) REFERENCES units_of_measure(id);

ALTER TABLE ONLY material_receipts
    ADD CONSTRAINT material_receipts_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY material_specifications
    ADD CONSTRAINT material_specifications_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY material_specifications
    ADD CONSTRAINT material_specifications_uom_id_fkey FOREIGN KEY (uom_id) REFERENCES units_of_measure(id);

ALTER TABLE ONLY materials
    ADD CONSTRAINT materials_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY materials
    ADD CONSTRAINT materials_uom_id_fkey FOREIGN KEY (uom_id) REFERENCES units_of_measure(id);

ALTER TABLE ONLY product_categories
    ADD CONSTRAINT product_categories_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY product_materials
    ADD CONSTRAINT product_materials_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY product_materials
    ADD CONSTRAINT product_materials_uom_id_fkey FOREIGN KEY (uom_id) REFERENCES units_of_measure(id);

ALTER TABLE ONLY product_revisions
    ADD CONSTRAINT product_revisions_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY product_specifications
    ADD CONSTRAINT product_specifications_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY product_specifications
    ADD CONSTRAINT product_specifications_uom_id_fkey FOREIGN KEY (uom_id) REFERENCES units_of_measure(id);

ALTER TABLE ONLY production_lines
    ADD CONSTRAINT production_lines_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY products
    ADD CONSTRAINT products_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY products
    ADD CONSTRAINT products_uom_id_fkey FOREIGN KEY (uom_id) REFERENCES units_of_measure(id);

ALTER TABLE ONLY purchase_order_items
    ADD CONSTRAINT purchase_order_items_entered_uom_id_fkey FOREIGN KEY (entered_uom_id) REFERENCES units_of_measure(id);

ALTER TABLE ONLY purchase_order_items
    ADD CONSTRAINT purchase_order_items_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY purchase_order_items
    ADD CONSTRAINT purchase_order_items_uom_id_fkey FOREIGN KEY (uom_id) REFERENCES units_of_measure(id);

ALTER TABLE ONLY purchase_orders
    ADD CONSTRAINT purchase_orders_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY shifts
    ADD CONSTRAINT shifts_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY stock_transfer_items
    ADD CONSTRAINT stock_transfer_items_entered_uom_id_fkey FOREIGN KEY (entered_uom_id) REFERENCES units_of_measure(id);

ALTER TABLE ONLY supplier_categories
    ADD CONSTRAINT supplier_categories_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY supplier_contacts
    ADD CONSTRAINT supplier_contacts_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY suppliers
    ADD CONSTRAINT suppliers_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY units_of_measure
    ADD CONSTRAINT units_of_measure_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

CREATE POLICY platform_scan ON attachments FOR SELECT TO "${flyway:user}" USING (true);

CREATE POLICY platform_scan ON facilities FOR SELECT TO "${flyway:user}" USING (true);

CREATE POLICY tenant_isolation ON attachments USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON departments USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON document_sequences USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON facilities USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON facility_holidays USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON facility_working_holidays USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON item_unit_conversions USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON material_receipt_items USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON material_receipts USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON material_specifications USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON materials USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON product_categories USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON product_materials USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON product_revisions USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON product_specifications USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON production_lines USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON products USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON purchase_order_items USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON purchase_orders USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON shifts USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON state_holidays USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON stock_transfer_items USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON stock_transfers USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON supplier_categories USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON supplier_contacts USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON suppliers USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON units_of_measure USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY units_system_read ON units_of_measure FOR SELECT USING ((tenant_id IS NULL));

ALTER TABLE attachments ENABLE ROW LEVEL SECURITY;

ALTER TABLE departments ENABLE ROW LEVEL SECURITY;

ALTER TABLE document_sequences ENABLE ROW LEVEL SECURITY;

ALTER TABLE facilities ENABLE ROW LEVEL SECURITY;

ALTER TABLE facility_holidays ENABLE ROW LEVEL SECURITY;

ALTER TABLE facility_working_holidays ENABLE ROW LEVEL SECURITY;

ALTER TABLE item_unit_conversions ENABLE ROW LEVEL SECURITY;

ALTER TABLE material_receipt_items ENABLE ROW LEVEL SECURITY;

ALTER TABLE material_receipts ENABLE ROW LEVEL SECURITY;

ALTER TABLE material_specifications ENABLE ROW LEVEL SECURITY;

ALTER TABLE materials ENABLE ROW LEVEL SECURITY;

ALTER TABLE product_categories ENABLE ROW LEVEL SECURITY;

ALTER TABLE product_materials ENABLE ROW LEVEL SECURITY;

ALTER TABLE product_revisions ENABLE ROW LEVEL SECURITY;

ALTER TABLE product_specifications ENABLE ROW LEVEL SECURITY;

ALTER TABLE production_lines ENABLE ROW LEVEL SECURITY;

ALTER TABLE products ENABLE ROW LEVEL SECURITY;

ALTER TABLE purchase_order_items ENABLE ROW LEVEL SECURITY;

ALTER TABLE purchase_orders ENABLE ROW LEVEL SECURITY;

ALTER TABLE shifts ENABLE ROW LEVEL SECURITY;

ALTER TABLE state_holidays ENABLE ROW LEVEL SECURITY;

ALTER TABLE stock_transfer_items ENABLE ROW LEVEL SECURITY;

ALTER TABLE stock_transfers ENABLE ROW LEVEL SECURITY;

ALTER TABLE supplier_categories ENABLE ROW LEVEL SECURITY;

ALTER TABLE supplier_contacts ENABLE ROW LEVEL SECURITY;

ALTER TABLE suppliers ENABLE ROW LEVEL SECURITY;

ALTER TABLE units_of_measure ENABLE ROW LEVEL SECURITY;

REVOKE ALL ON FUNCTION convert_quantity(p_quantity numeric, p_from uuid, p_to uuid) FROM PUBLIC;
GRANT ALL ON FUNCTION convert_quantity(p_quantity numeric, p_from uuid, p_to uuid) TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE attachments TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE departments TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE document_sequences TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE facilities TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE facility_holidays TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE facility_working_holidays TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE item_unit_conversions TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE material_receipt_items TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE material_receipts TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE material_specifications TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE materials TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE product_categories TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE product_materials TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE product_revisions TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE product_specifications TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE production_lines TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE products TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE purchase_order_items TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE purchase_orders TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE shifts TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE state_holidays TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE stock_transfer_items TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE stock_transfers TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE supplier_categories TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE supplier_contacts TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE suppliers TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE units_of_measure TO ${approle};
