-- Work centres, machines, BOMs, recipes, routings and process parameters.
-- ${approle} is the unprivileged role the application connects as.

SET LOCAL check_function_bodies = off;

CREATE TABLE bom_lines (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    bom_id uuid NOT NULL,
    line_number integer NOT NULL,
    material_id uuid,
    component_product_id uuid,
    quantity numeric(18,6) NOT NULL,
    uom_id uuid NOT NULL,
    scrap_percent numeric(5,2) DEFAULT 0 NOT NULL,
    -- False for a quantity that stays the same whatever the batch size, such as a catalyst charge.
    scales boolean DEFAULT true NOT NULL,
    notes text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL,
    -- A BOM or recipe line can name approved substitutes for its material. They are frozen into a work order on release,
    -- like the rest of the line, and taken against the line one for one in its unit.
    alternate_material_ids jsonb DEFAULT '[]'::jsonb NOT NULL,
    CONSTRAINT ck_bom_lines_component CHECK (((material_id IS NULL) <> (component_product_id IS NULL))),
    CONSTRAINT ck_bom_lines_quantity CHECK ((quantity > (0)::numeric)),
    CONSTRAINT ck_bom_lines_scrap CHECK (((scrap_percent >= (0)::numeric) AND (scrap_percent < (100)::numeric)))
);

ALTER TABLE ONLY bom_lines FORCE ROW LEVEL SECURITY;

-- BOMs (discrete) and recipes (process) share one structure. A recipe's base quantity is its batch size.
CREATE TABLE boms (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    kind text NOT NULL,
    product_id uuid NOT NULL,
    revision integer NOT NULL,
    status text DEFAULT 'DRAFT'::text NOT NULL,
    -- How much of the product, in its own unit, the lines make.
    base_quantity numeric(18,6) DEFAULT 1 NOT NULL,
    change_note text,
    review_note text,
    effective_from date,
    effective_to date,
    submitted_by uuid,
    submitted_at timestamp with time zone,
    approved_by uuid,
    approved_at timestamp with time zone,
    obsoleted_at timestamp with time zone,
    snapshot jsonb,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_boms_approved CHECK (((status <> ALL (ARRAY['APPROVED'::text, 'OBSOLETE'::text])) OR ((approved_by IS NOT NULL) AND (approved_at IS NOT NULL) AND (effective_from IS NOT NULL) AND (snapshot IS NOT NULL)))),
    CONSTRAINT ck_boms_base_quantity CHECK ((base_quantity > (0)::numeric)),
    CONSTRAINT ck_boms_effective CHECK (((effective_to IS NULL) OR (effective_to >= effective_from))),
    CONSTRAINT ck_boms_kind CHECK ((kind = ANY (ARRAY['BOM'::text, 'RECIPE'::text]))),
    CONSTRAINT ck_boms_revision CHECK ((revision > 0)),
    CONSTRAINT ck_boms_status CHECK ((status = ANY (ARRAY['DRAFT'::text, 'SUBMITTED'::text, 'APPROVED'::text, 'OBSOLETE'::text]))),
    CONSTRAINT ck_boms_submitted CHECK (((status = 'DRAFT'::text) OR ((submitted_by IS NOT NULL) AND (submitted_at IS NOT NULL))))
);

ALTER TABLE ONLY boms FORCE ROW LEVEL SECURITY;

-- The instruments kept at a machine, offered first when measuring on it.
CREATE TABLE machine_instruments (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    machine_id uuid NOT NULL,
    instrument_id uuid NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL
);

ALTER TABLE ONLY machine_instruments FORCE ROW LEVEL SECURITY;

-- Every status a machine has had, for downtime and OEE. Never changed or removed.
CREATE TABLE machine_status_events (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    machine_id uuid NOT NULL,
    from_status text,
    to_status text NOT NULL,
    reason text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL
);

ALTER TABLE ONLY machine_status_events FORCE ROW LEVEL SECURITY;

CREATE TABLE machines (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    work_center_id uuid NOT NULL,
    code text NOT NULL,
    name text NOT NULL,
    manufacturer text,
    model text,
    serial_number text,
    status text DEFAULT 'AVAILABLE'::text NOT NULL,
    status_reason text,
    status_changed_at timestamp with time zone DEFAULT now() NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_machines_reason CHECK (((status <> ALL (ARRAY['MAINTENANCE'::text, 'BREAKDOWN'::text, 'INACTIVE'::text])) OR (status_reason IS NOT NULL))),
    CONSTRAINT ck_machines_status CHECK ((status = ANY (ARRAY['AVAILABLE'::text, 'RUNNING'::text, 'IDLE'::text, 'MAINTENANCE'::text, 'BREAKDOWN'::text, 'INACTIVE'::text])))
);

ALTER TABLE ONLY machines FORCE ROW LEVEL SECURITY;

-- How the organisation manufactures. One row per organisation, written on its first save; until then the defaults hold.
CREATE TABLE manufacturing_settings (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    manufacturing_model text DEFAULT 'DISCRETE'::text NOT NULL,
    -- The person who submits a BOM, recipe or routing cannot approve it.
    separate_approver boolean DEFAULT true NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL,
    -- Whether releasing a work order needs an approved BOM or recipe, and an approved routing.
    work_order_requires_bom boolean DEFAULT true NOT NULL,
    work_order_requires_routing boolean DEFAULT false NOT NULL,
    reserve_on_release boolean DEFAULT false NOT NULL,
    start_requires_materials boolean DEFAULT false NOT NULL,
    allow_over_issue boolean DEFAULT false NOT NULL,
    -- An operation becomes ready only once the one before it is complete.
    operations_in_sequence boolean DEFAULT true NOT NULL,
    -- How far past the order quantity the first operation may report, in percent.
    over_report_percent numeric(5,2) DEFAULT 0 NOT NULL,
    -- Starting an operation at a work centre with machines needs one of them.
    operation_requires_machine boolean DEFAULT false NOT NULL,
    -- A receipt this far below the order quantity, in percent, still closes the order as completed.
    completion_tolerance_percent numeric(5,2) DEFAULT 0 NOT NULL,
    -- A material line whose issue differs from what the received quantity needed by more than this, in percent,
    -- needs a reason at receipt.
    material_variance_percent numeric(5,2) DEFAULT 5 NOT NULL,
    -- Closing waits until the batch's final inspection has decided: released or rejected.
    completion_requires_final_inspection boolean DEFAULT true CONSTRAINT manufacturing_settings_completion_requires_final_inspe_not_null NOT NULL,
    -- Discrete products are received with one serial number for each unit.
    serial_tracking boolean DEFAULT false NOT NULL,
    -- On by default: a reject is a nonconformance, and an organisation that tracks them elsewhere can turn it off.
    rejection_raises_ncr boolean DEFAULT true NOT NULL,
    CONSTRAINT ck_manufacturing_settings_completion_tolerance CHECK (((completion_tolerance_percent >= (0)::numeric) AND (completion_tolerance_percent <= (100)::numeric))),
    CONSTRAINT ck_manufacturing_settings_material_variance CHECK (((material_variance_percent >= (0)::numeric) AND (material_variance_percent <= (100)::numeric))),
    CONSTRAINT ck_manufacturing_settings_model CHECK ((manufacturing_model = ANY (ARRAY['DISCRETE'::text, 'PROCESS'::text, 'HYBRID'::text]))),
    CONSTRAINT ck_manufacturing_settings_over_report CHECK (((over_report_percent >= (0)::numeric) AND (over_report_percent <= (100)::numeric)))
);

ALTER TABLE ONLY manufacturing_settings FORCE ROW LEVEL SECURITY;

-- What a recipe or a routing operation must hold, such as a temperature. Belongs to exactly one of them.
CREATE TABLE process_parameters (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    bom_id uuid,
    operation_id uuid,
    code text NOT NULL,
    name text NOT NULL,
    unit text,
    target_value numeric(18,6),
    min_value numeric(18,6),
    max_value numeric(18,6),
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_process_parameters_limits CHECK ((((min_value IS NULL) OR (max_value IS NULL) OR (min_value <= max_value)) AND ((target_value IS NULL) OR (min_value IS NULL) OR (target_value >= min_value)) AND ((target_value IS NULL) OR (max_value IS NULL) OR (target_value <= max_value)))),
    CONSTRAINT ck_process_parameters_owner CHECK (((bom_id IS NULL) <> (operation_id IS NULL))),
    CONSTRAINT ck_process_parameters_value CHECK (((target_value IS NOT NULL) OR (min_value IS NOT NULL) OR (max_value IS NOT NULL)))
);

ALTER TABLE ONLY process_parameters FORCE ROW LEVEL SECURITY;

-- How one product is made. Without a row, the organisation's model decides; a hybrid organisation must choose.
CREATE TABLE product_manufacturing_settings (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    product_id uuid NOT NULL,
    manufacturing_model text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_product_manufacturing_model CHECK ((manufacturing_model = ANY (ARRAY['DISCRETE'::text, 'PROCESS'::text])))
);

ALTER TABLE ONLY product_manufacturing_settings FORCE ROW LEVEL SECURITY;

CREATE TABLE routing_operations (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    routing_id uuid NOT NULL,
    sequence integer NOT NULL,
    name text NOT NULL,
    work_center_id uuid NOT NULL,
    setup_minutes numeric(10,2) DEFAULT 0 NOT NULL,
    -- Per unit of the product, in its own unit.
    run_minutes numeric(12,4) DEFAULT 0 NOT NULL,
    instructions text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_routing_operations_sequence CHECK ((sequence > 0)),
    CONSTRAINT ck_routing_operations_times CHECK (((setup_minutes >= (0)::numeric) AND (run_minutes >= (0)::numeric)))
);

ALTER TABLE ONLY routing_operations FORCE ROW LEVEL SECURITY;

CREATE TABLE routings (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    product_id uuid NOT NULL,
    revision integer NOT NULL,
    status text DEFAULT 'DRAFT'::text NOT NULL,
    change_note text,
    review_note text,
    effective_from date,
    effective_to date,
    submitted_by uuid,
    submitted_at timestamp with time zone,
    approved_by uuid,
    approved_at timestamp with time zone,
    obsoleted_at timestamp with time zone,
    snapshot jsonb,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_routings_approved CHECK (((status <> ALL (ARRAY['APPROVED'::text, 'OBSOLETE'::text])) OR ((approved_by IS NOT NULL) AND (approved_at IS NOT NULL) AND (effective_from IS NOT NULL) AND (snapshot IS NOT NULL)))),
    CONSTRAINT ck_routings_effective CHECK (((effective_to IS NULL) OR (effective_to >= effective_from))),
    CONSTRAINT ck_routings_revision CHECK ((revision > 0)),
    CONSTRAINT ck_routings_status CHECK ((status = ANY (ARRAY['DRAFT'::text, 'SUBMITTED'::text, 'APPROVED'::text, 'OBSOLETE'::text]))),
    CONSTRAINT ck_routings_submitted CHECK (((status = 'DRAFT'::text) OR ((submitted_by IS NOT NULL) AND (submitted_at IS NOT NULL))))
);

ALTER TABLE ONLY routings FORCE ROW LEVEL SECURITY;

CREATE TABLE work_centers (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    facility_id uuid NOT NULL,
    production_line_id uuid,
    code text NOT NULL,
    name text NOT NULL,
    description text,
    archived_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL,
    -- How many operations the centre runs side by side when it has no machines; with machines, each active one counts.
    capacity_units integer DEFAULT 1 NOT NULL,
    -- Per hour of running time, in the organisation's currency. Blank means not costed.
    labour_rate numeric(18,4),
    machine_rate numeric(18,4),
    overhead_rate numeric(18,4),
    -- Empty: the centre works every shift of its facility.
    shift_ids jsonb DEFAULT '[]'::jsonb NOT NULL,
    CONSTRAINT ck_work_centers_capacity CHECK (((capacity_units >= 1) AND (capacity_units <= 1000))),
    CONSTRAINT ck_work_centers_rates CHECK (((COALESCE(labour_rate, (0)::numeric) >= (0)::numeric) AND (COALESCE(machine_rate, (0)::numeric) >= (0)::numeric) AND (COALESCE(overhead_rate, (0)::numeric) >= (0)::numeric)))
);

ALTER TABLE ONLY work_centers FORCE ROW LEVEL SECURITY;

-- A revision is only edited, or deleted, while it is a draft. Once approved, only its end date and its retirement may
-- change. An obsolete revision never changes.
CREATE FUNCTION protect_revision() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        IF OLD.status <> 'DRAFT' THEN
            RAISE EXCEPTION '% % is not a draft and cannot be deleted', TG_TABLE_NAME, OLD.id
                USING ERRCODE = 'restrict_violation';
        END IF;
        RETURN OLD;
    END IF;
    IF OLD.status = 'OBSOLETE'
        OR (OLD.status = 'APPROVED' AND (
            NEW.status NOT IN ('APPROVED', 'OBSOLETE')
            OR NEW.snapshot IS DISTINCT FROM OLD.snapshot
            OR NEW.effective_from IS DISTINCT FROM OLD.effective_from
            OR NEW.approved_by IS DISTINCT FROM OLD.approved_by
            OR NEW.product_id IS DISTINCT FROM OLD.product_id
            OR NEW.revision IS DISTINCT FROM OLD.revision)) THEN
        RAISE EXCEPTION '% % is % and cannot be changed', TG_TABLE_NAME, OLD.id, OLD.status
            USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END;
$$;

-- Lines, operations and parameters change only while what they belong to is a draft.
CREATE FUNCTION protect_revision_content() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE
    row_data record := COALESCE(NEW, OLD);
    owner_status text;
BEGIN
    IF TG_TABLE_NAME = 'bom_lines' THEN
        SELECT status INTO owner_status FROM boms WHERE id = row_data.bom_id;
    ELSIF TG_TABLE_NAME = 'routing_operations' THEN
        SELECT status INTO owner_status FROM routings WHERE id = row_data.routing_id;
    ELSIF row_data.bom_id IS NOT NULL THEN
        SELECT status INTO owner_status FROM boms WHERE id = row_data.bom_id;
    ELSE
        SELECT r.status INTO owner_status
        FROM routing_operations o JOIN routings r ON r.id = o.routing_id
        WHERE o.id = row_data.operation_id;
    END IF;
    IF owner_status IS DISTINCT FROM 'DRAFT' THEN
        RAISE EXCEPTION '% belongs to a revision that is not a draft', TG_TABLE_NAME
            USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN row_data;
END;
$$;

-- History stays as it was written.
CREATE FUNCTION refuse_history_change() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    RAISE EXCEPTION '% % is history and cannot be changed', TG_TABLE_NAME, OLD.id USING ERRCODE = 'restrict_violation';
END;
$$;

ALTER TABLE ONLY bom_lines
    ADD CONSTRAINT bom_lines_pkey PRIMARY KEY (id);

ALTER TABLE ONLY boms
    ADD CONSTRAINT boms_pkey PRIMARY KEY (id);

ALTER TABLE ONLY machine_instruments
    ADD CONSTRAINT machine_instruments_pkey PRIMARY KEY (id);

ALTER TABLE ONLY machine_status_events
    ADD CONSTRAINT machine_status_events_pkey PRIMARY KEY (id);

ALTER TABLE ONLY machines
    ADD CONSTRAINT machines_pkey PRIMARY KEY (id);

ALTER TABLE ONLY manufacturing_settings
    ADD CONSTRAINT manufacturing_settings_pkey PRIMARY KEY (id);

ALTER TABLE ONLY process_parameters
    ADD CONSTRAINT process_parameters_pkey PRIMARY KEY (id);

ALTER TABLE ONLY product_manufacturing_settings
    ADD CONSTRAINT product_manufacturing_settings_pkey PRIMARY KEY (id);

ALTER TABLE ONLY routing_operations
    ADD CONSTRAINT routing_operations_pkey PRIMARY KEY (id);

ALTER TABLE ONLY routings
    ADD CONSTRAINT routings_pkey PRIMARY KEY (id);

ALTER TABLE ONLY bom_lines
    ADD CONSTRAINT uq_bom_lines_number UNIQUE (tenant_id, bom_id, line_number);

ALTER TABLE ONLY boms
    ADD CONSTRAINT uq_boms_revision UNIQUE (tenant_id, product_id, kind, revision);

ALTER TABLE ONLY boms
    ADD CONSTRAINT uq_boms_tenant_id UNIQUE (tenant_id, id);

ALTER TABLE ONLY machine_instruments
    ADD CONSTRAINT uq_machine_instruments UNIQUE (tenant_id, machine_id, instrument_id);

ALTER TABLE ONLY machine_instruments
    ADD CONSTRAINT uq_machine_instruments_tenant_id UNIQUE (tenant_id, id);

ALTER TABLE ONLY machines
    ADD CONSTRAINT uq_machines_code UNIQUE (tenant_id, code);

ALTER TABLE ONLY machines
    ADD CONSTRAINT uq_machines_tenant_id UNIQUE (tenant_id, id);

ALTER TABLE ONLY manufacturing_settings
    ADD CONSTRAINT uq_manufacturing_settings_tenant UNIQUE (tenant_id);

ALTER TABLE ONLY product_manufacturing_settings
    ADD CONSTRAINT uq_product_manufacturing_settings UNIQUE (tenant_id, product_id);

ALTER TABLE ONLY routing_operations
    ADD CONSTRAINT uq_routing_operations_sequence UNIQUE (tenant_id, routing_id, sequence);

ALTER TABLE ONLY routing_operations
    ADD CONSTRAINT uq_routing_operations_tenant_id UNIQUE (tenant_id, id);

ALTER TABLE ONLY routings
    ADD CONSTRAINT uq_routings_revision UNIQUE (tenant_id, product_id, revision);

ALTER TABLE ONLY routings
    ADD CONSTRAINT uq_routings_tenant_id UNIQUE (tenant_id, id);

ALTER TABLE ONLY work_centers
    ADD CONSTRAINT uq_work_centers_code UNIQUE (tenant_id, code);

ALTER TABLE ONLY work_centers
    ADD CONSTRAINT uq_work_centers_tenant_id UNIQUE (tenant_id, id);

ALTER TABLE ONLY work_centers
    ADD CONSTRAINT work_centers_pkey PRIMARY KEY (id);

CREATE INDEX ix_bom_lines_component ON bom_lines USING btree (tenant_id, component_product_id) WHERE (component_product_id IS NOT NULL);

CREATE INDEX ix_bom_lines_material_id ON bom_lines USING btree (tenant_id, material_id);

CREATE INDEX ix_boms_product ON boms USING btree (tenant_id, product_id, kind, status);

CREATE INDEX ix_machine_instruments_instrument ON machine_instruments USING btree (tenant_id, instrument_id);

CREATE INDEX ix_machine_status_events_machine ON machine_status_events USING btree (tenant_id, machine_id, created_at);

CREATE INDEX ix_machines_work_center ON machines USING btree (tenant_id, work_center_id);

CREATE INDEX ix_routing_operations_work_center ON routing_operations USING btree (tenant_id, work_center_id);

CREATE INDEX ix_routings_product ON routings USING btree (tenant_id, product_id, status);

CREATE INDEX ix_work_centers_facility ON work_centers USING btree (tenant_id, facility_id);

-- One revision in progress per product and kind.
CREATE UNIQUE INDEX uq_boms_open ON boms USING btree (tenant_id, product_id, kind) WHERE (status = ANY (ARRAY['DRAFT'::text, 'SUBMITTED'::text]));

CREATE UNIQUE INDEX uq_process_parameters_bom ON process_parameters USING btree (tenant_id, bom_id, code) WHERE (bom_id IS NOT NULL);

CREATE UNIQUE INDEX uq_process_parameters_operation ON process_parameters USING btree (tenant_id, operation_id, code) WHERE (operation_id IS NOT NULL);

CREATE UNIQUE INDEX uq_routings_open ON routings USING btree (tenant_id, product_id) WHERE (status = ANY (ARRAY['DRAFT'::text, 'SUBMITTED'::text]));

CREATE TRIGGER trg_append_only BEFORE DELETE OR UPDATE ON machine_status_events FOR EACH ROW EXECUTE FUNCTION refuse_history_change();

CREATE TRIGGER trg_protect_content BEFORE INSERT OR DELETE OR UPDATE ON bom_lines FOR EACH ROW EXECUTE FUNCTION protect_revision_content();

CREATE TRIGGER trg_protect_content BEFORE INSERT OR DELETE OR UPDATE ON process_parameters FOR EACH ROW EXECUTE FUNCTION protect_revision_content();

CREATE TRIGGER trg_protect_content BEFORE INSERT OR DELETE OR UPDATE ON routing_operations FOR EACH ROW EXECUTE FUNCTION protect_revision_content();

CREATE TRIGGER trg_protect_revision BEFORE DELETE OR UPDATE ON boms FOR EACH ROW EXECUTE FUNCTION protect_revision();

CREATE TRIGGER trg_protect_revision BEFORE DELETE OR UPDATE ON routings FOR EACH ROW EXECUTE FUNCTION protect_revision();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON bom_lines FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON boms FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON machine_instruments FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON machine_status_events FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON machines FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON manufacturing_settings FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON process_parameters FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON product_manufacturing_settings FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON routing_operations FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON routings FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON work_centers FOR EACH ROW EXECUTE FUNCTION set_updated_at();

ALTER TABLE ONLY bom_lines
    ADD CONSTRAINT bom_lines_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY boms
    ADD CONSTRAINT boms_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY bom_lines
    ADD CONSTRAINT fk_bom_lines_bom FOREIGN KEY (tenant_id, bom_id) REFERENCES boms(tenant_id, id);

ALTER TABLE ONLY bom_lines
    ADD CONSTRAINT fk_bom_lines_material FOREIGN KEY (tenant_id, material_id) REFERENCES materials(tenant_id, id);

ALTER TABLE ONLY bom_lines
    ADD CONSTRAINT fk_bom_lines_product FOREIGN KEY (tenant_id, component_product_id) REFERENCES products(tenant_id, id);

ALTER TABLE ONLY bom_lines
    ADD CONSTRAINT fk_bom_lines_uom FOREIGN KEY (uom_id) REFERENCES units_of_measure(id);

ALTER TABLE ONLY boms
    ADD CONSTRAINT fk_boms_product FOREIGN KEY (tenant_id, product_id) REFERENCES products(tenant_id, id);

ALTER TABLE ONLY machine_instruments
    ADD CONSTRAINT fk_machine_instruments_instrument FOREIGN KEY (tenant_id, instrument_id) REFERENCES instruments(tenant_id, id);

ALTER TABLE ONLY machine_instruments
    ADD CONSTRAINT fk_machine_instruments_machine FOREIGN KEY (tenant_id, machine_id) REFERENCES machines(tenant_id, id);

ALTER TABLE ONLY machine_instruments
    ADD CONSTRAINT fk_machine_instruments_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY machine_status_events
    ADD CONSTRAINT fk_machine_status_events_machine FOREIGN KEY (tenant_id, machine_id) REFERENCES machines(tenant_id, id);

ALTER TABLE ONLY machines
    ADD CONSTRAINT fk_machines_work_center FOREIGN KEY (tenant_id, work_center_id) REFERENCES work_centers(tenant_id, id);

ALTER TABLE ONLY non_conformances
    ADD CONSTRAINT fk_ncr_machine FOREIGN KEY (tenant_id, machine_id) REFERENCES machines(tenant_id, id);

ALTER TABLE ONLY non_conformances
    ADD CONSTRAINT fk_ncr_work_center FOREIGN KEY (tenant_id, work_center_id) REFERENCES work_centers(tenant_id, id);

ALTER TABLE ONLY process_parameters
    ADD CONSTRAINT fk_process_parameters_bom FOREIGN KEY (tenant_id, bom_id) REFERENCES boms(tenant_id, id);

ALTER TABLE ONLY process_parameters
    ADD CONSTRAINT fk_process_parameters_operation FOREIGN KEY (tenant_id, operation_id) REFERENCES routing_operations(tenant_id, id);

ALTER TABLE ONLY product_manufacturing_settings
    ADD CONSTRAINT fk_product_manufacturing_product FOREIGN KEY (tenant_id, product_id) REFERENCES products(tenant_id, id);

ALTER TABLE ONLY routing_operations
    ADD CONSTRAINT fk_routing_operations_routing FOREIGN KEY (tenant_id, routing_id) REFERENCES routings(tenant_id, id);

ALTER TABLE ONLY routing_operations
    ADD CONSTRAINT fk_routing_operations_work_center FOREIGN KEY (tenant_id, work_center_id) REFERENCES work_centers(tenant_id, id);

ALTER TABLE ONLY routings
    ADD CONSTRAINT fk_routings_product FOREIGN KEY (tenant_id, product_id) REFERENCES products(tenant_id, id);

ALTER TABLE ONLY work_centers
    ADD CONSTRAINT fk_work_centers_facility FOREIGN KEY (tenant_id, facility_id) REFERENCES facilities(tenant_id, id);

ALTER TABLE ONLY work_centers
    ADD CONSTRAINT fk_work_centers_line FOREIGN KEY (tenant_id, production_line_id) REFERENCES production_lines(tenant_id, id);

ALTER TABLE ONLY machine_status_events
    ADD CONSTRAINT machine_status_events_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY machines
    ADD CONSTRAINT machines_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY manufacturing_settings
    ADD CONSTRAINT manufacturing_settings_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY process_parameters
    ADD CONSTRAINT process_parameters_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY product_manufacturing_settings
    ADD CONSTRAINT product_manufacturing_settings_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY routing_operations
    ADD CONSTRAINT routing_operations_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY routings
    ADD CONSTRAINT routings_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY work_centers
    ADD CONSTRAINT work_centers_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

CREATE POLICY tenant_isolation ON bom_lines USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON boms USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON machine_instruments USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON machine_status_events USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON machines USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON manufacturing_settings USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON process_parameters USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON product_manufacturing_settings USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON routing_operations USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON routings USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON work_centers USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

ALTER TABLE bom_lines ENABLE ROW LEVEL SECURITY;

ALTER TABLE boms ENABLE ROW LEVEL SECURITY;

ALTER TABLE machine_instruments ENABLE ROW LEVEL SECURITY;

ALTER TABLE machine_status_events ENABLE ROW LEVEL SECURITY;

ALTER TABLE machines ENABLE ROW LEVEL SECURITY;

ALTER TABLE manufacturing_settings ENABLE ROW LEVEL SECURITY;

ALTER TABLE process_parameters ENABLE ROW LEVEL SECURITY;

ALTER TABLE product_manufacturing_settings ENABLE ROW LEVEL SECURITY;

ALTER TABLE routing_operations ENABLE ROW LEVEL SECURITY;

ALTER TABLE routings ENABLE ROW LEVEL SECURITY;

ALTER TABLE work_centers ENABLE ROW LEVEL SECURITY;

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE bom_lines TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE boms TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE machine_instruments TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE machine_status_events TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE machines TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE manufacturing_settings TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE process_parameters TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE product_manufacturing_settings TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE routing_operations TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE routings TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE work_centers TO ${approle};
