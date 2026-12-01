-- Plans, work orders, shop floor, quality gates, rework, completion and downtime.
-- ${approle} is the unprivileged role the application connects as.

SET LOCAL check_function_bodies = off;

-- Every stop of production: from the shop floor (an operation paused or blocked), from a machine set to breakdown or
-- maintenance, or entered by hand, including maintenance planned ahead. Never deleted.
CREATE TABLE downtime_records (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    facility_id uuid NOT NULL,
    work_center_id uuid NOT NULL,
    machine_id uuid,
    work_order_id uuid,
    operation_id uuid,
    source text NOT NULL,
    category text NOT NULL,
    -- Planned maintenance: taken out of planned production time, not counted against availability.
    planned boolean NOT NULL,
    started_at timestamp with time zone NOT NULL,
    ended_at timestamp with time zone,
    ended_by uuid,
    reason text NOT NULL,
    responsible_department text,
    comments text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL,
    -- A stop's responsible department is now one of the facility's departments, chosen rather than typed. The name stays
    -- on the record as it was when chosen, so a renamed or archived department leaves history readable.
    responsible_department_id uuid,
    CONSTRAINT ck_downtime_records_category CHECK ((category = ANY (ARRAY['MACHINE_BREAKDOWN'::text, 'MATERIAL_SHORTAGE'::text, 'POWER_FAILURE'::text, 'QUALITY_ISSUE'::text, 'OPERATOR_UNAVAILABLE'::text, 'PLANNED_MAINTENANCE'::text, 'CHANGEOVER'::text, 'ORDER_ON_HOLD'::text, 'SHIFT_END'::text, 'OTHER'::text]))),
    CONSTRAINT ck_downtime_records_operation CHECK (((source = 'SHOP_FLOOR'::text) = (operation_id IS NOT NULL))),
    CONSTRAINT ck_downtime_records_period CHECK (((ended_at IS NULL) OR (ended_at >= started_at))),
    CONSTRAINT ck_downtime_records_reason CHECK ((length(btrim(reason)) > 0)),
    CONSTRAINT ck_downtime_records_source CHECK ((source = ANY (ARRAY['SHOP_FLOOR'::text, 'MACHINE'::text, 'MANUAL'::text])))
);

ALTER TABLE ONLY downtime_records FORCE ROW LEVEL SECURITY;

-- The finished goods a work order put into its batch: one receipt per order, never changed.
CREATE TABLE finished_goods_receipts (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    work_order_id uuid NOT NULL,
    production_batch_id uuid NOT NULL,
    -- In the work order's unit.
    quantity numeric(18,6) NOT NULL,
    -- What the order was for, what the operations turned out good, and what was rejected and scrapped on them.
    ordered_quantity numeric(18,6) NOT NULL,
    expected_quantity numeric(18,6),
    rejected_quantity numeric(18,6) NOT NULL,
    scrap_quantity numeric(18,6) NOT NULL,
    reworked_quantity numeric(18,6) NOT NULL,
    -- Why less was received than ordered, and why material use was off, when it was.
    short_reason text,
    variance_reason text,
    -- Each material line: what the received quantity needed, what was issued, and the difference.
    material_variances jsonb DEFAULT '[]'::jsonb NOT NULL,
    serial_count integer DEFAULT 0 NOT NULL,
    request_key text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_finished_goods_receipts_counts CHECK (((rejected_quantity >= (0)::numeric) AND (scrap_quantity >= (0)::numeric) AND (reworked_quantity >= (0)::numeric) AND (serial_count >= 0))),
    CONSTRAINT ck_finished_goods_receipts_quantity CHECK ((quantity > (0)::numeric))
);

ALTER TABLE ONLY finished_goods_receipts FORCE ROW LEVEL SECURITY;

-- Stock on one lot set aside for one material line of a work order, in the lot's unit.
CREATE TABLE material_reservations (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    work_order_id uuid NOT NULL,
    work_order_material_id uuid NOT NULL,
    lot_id uuid NOT NULL,
    quantity numeric(18,6) NOT NULL,
    -- What is still set aside: issuing or releasing it brings this down.
    open_quantity numeric(18,6) NOT NULL,
    uom_id uuid NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_material_reservations_quantity CHECK (((quantity > (0)::numeric) AND (open_quantity >= (0)::numeric) AND (open_quantity <= quantity)))
);

ALTER TABLE ONLY material_reservations FORCE ROW LEVEL SECURITY;

-- An operation's timeline: status changes, assignments and comments. Never changed or removed.
CREATE TABLE operation_events (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    work_order_id uuid NOT NULL,
    operation_id uuid NOT NULL,
    event_type text NOT NULL,
    from_status text,
    to_status text,
    -- For a pause or a block: why the operation stopped.
    loss_category text,
    operator_id uuid,
    machine_id uuid,
    comment text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_operation_events_loss CHECK (((loss_category IS NULL) OR (loss_category = ANY (ARRAY['MACHINE_BREAKDOWN'::text, 'MATERIAL_SHORTAGE'::text, 'POWER_FAILURE'::text, 'QUALITY_ISSUE'::text, 'OPERATOR_UNAVAILABLE'::text, 'PLANNED_MAINTENANCE'::text, 'CHANGEOVER'::text, 'ORDER_ON_HOLD'::text, 'SHIFT_END'::text, 'OTHER'::text])))),
    CONSTRAINT ck_operation_events_type CHECK ((event_type = ANY (ARRAY['READY'::text, 'STARTED'::text, 'PAUSED'::text, 'RESUMED'::text, 'COMPLETED'::text, 'BLOCKED'::text, 'UNBLOCKED'::text, 'CANCELLED'::text, 'ASSIGNED'::text, 'COMMENT'::text])))
);

ALTER TABLE ONLY operation_events FORCE ROW LEVEL SECURITY;

-- A measured value of a process parameter, with the limits it was held to. Never changed or removed.
CREATE TABLE operation_measurements (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    work_order_id uuid NOT NULL,
    operation_id uuid NOT NULL,
    parameter_code text NOT NULL,
    parameter_name text NOT NULL,
    unit text,
    target_value numeric(18,6),
    min_value numeric(18,6),
    max_value numeric(18,6),
    measured_value numeric(18,6) NOT NULL,
    within_limits boolean NOT NULL,
    comment text,
    request_key text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL,
    instrument_id uuid
);

ALTER TABLE ONLY operation_measurements FORCE ROW LEVEL SECURITY;

-- Each quantity report on an operation, and each reversal of one. Never changed or removed.
CREATE TABLE operation_reports (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    work_order_id uuid NOT NULL,
    operation_id uuid NOT NULL,
    -- Negative on a reversal, which points at the report it cancels.
    good_quantity numeric(18,6) NOT NULL,
    rejected_quantity numeric(18,6) NOT NULL,
    scrap_quantity numeric(18,6) NOT NULL,
    rework_quantity numeric(18,6) NOT NULL,
    reverses_report_id uuid,
    comment text,
    request_key text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL,
    defect_category_id uuid,
    CONSTRAINT ck_operation_reports_sign CHECK ((((reverses_report_id IS NULL) AND (good_quantity >= (0)::numeric) AND (rejected_quantity >= (0)::numeric) AND (scrap_quantity >= (0)::numeric) AND (rework_quantity >= (0)::numeric) AND (rework_quantity <= rejected_quantity) AND (((good_quantity + rejected_quantity) + scrap_quantity) > (0)::numeric)) OR ((reverses_report_id IS NOT NULL) AND (good_quantity <= (0)::numeric) AND (rejected_quantity <= (0)::numeric) AND (scrap_quantity <= (0)::numeric) AND (rework_quantity <= (0)::numeric))))
);

ALTER TABLE ONLY operation_reports FORCE ROW LEVEL SECURITY;

CREATE TABLE production_plan_lines (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    plan_id uuid NOT NULL,
    product_id uuid NOT NULL,
    quantity numeric(18,6) NOT NULL,
    due_date date NOT NULL,
    notes text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL,
    overdue_notified_at timestamp with time zone,
    CONSTRAINT ck_production_plan_lines_quantity CHECK ((quantity > (0)::numeric))
);

ALTER TABLE ONLY production_plan_lines FORCE ROW LEVEL SECURITY;

CREATE TABLE production_plans (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    plan_number text NOT NULL,
    name text NOT NULL,
    facility_id uuid NOT NULL,
    period_start date NOT NULL,
    period_end date NOT NULL,
    status text DEFAULT 'DRAFT'::text NOT NULL,
    notes text,
    approved_by uuid,
    approved_at timestamp with time zone,
    status_reason text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_production_plans_approved CHECK (((status = ANY (ARRAY['DRAFT'::text, 'CANCELLED'::text])) OR ((approved_by IS NOT NULL) AND (approved_at IS NOT NULL)))),
    CONSTRAINT ck_production_plans_period CHECK ((period_end >= period_start)),
    CONSTRAINT ck_production_plans_status CHECK ((status = ANY (ARRAY['DRAFT'::text, 'APPROVED'::text, 'CLOSED'::text, 'CANCELLED'::text])))
);

ALTER TABLE ONLY production_plans FORCE ROW LEVEL SECURITY;

-- Where an inspection is required in production. Configuration: changing one never touches released orders.
CREATE TABLE quality_checkpoints (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    name text NOT NULL,
    stage text NOT NULL,
    template_id uuid NOT NULL,
    -- Each narrows where it applies; left empty, it applies everywhere.
    product_id uuid,
    work_center_id uuid,
    operation_sequence integer,
    mandatory boolean DEFAULT true NOT NULL,
    archived_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_quality_checkpoints_final CHECK (((stage <> 'FINAL_RELEASE'::text) OR ((work_center_id IS NULL) AND (operation_sequence IS NULL)))),
    CONSTRAINT ck_quality_checkpoints_sequence CHECK (((operation_sequence IS NULL) OR (operation_sequence > 0))),
    CONSTRAINT ck_quality_checkpoints_stage CHECK ((stage = ANY (ARRAY['OPERATION_START'::text, 'IN_PROCESS'::text, 'OPERATION_COMPLETION'::text, 'FINAL_RELEASE'::text])))
);

ALTER TABLE ONLY quality_checkpoints FORCE ROW LEVEL SECURITY;

-- Every inspection started for a gate. The latest decides where the gate stands; earlier ones stay as evidence.
CREATE TABLE quality_gate_inspections (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    gate_id uuid NOT NULL,
    inspection_id uuid NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL
);

ALTER TABLE ONLY quality_gate_inspections FORCE ROW LEVEL SECURITY;

-- Every status a rework order took, with who and why. Never changed or removed.
CREATE TABLE rework_order_history (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    rework_order_id uuid NOT NULL,
    from_status text,
    to_status text NOT NULL,
    reason text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL
);

ALTER TABLE ONLY rework_order_history FORCE ROW LEVEL SECURITY;

-- What the rework involves, step by step.
CREATE TABLE rework_order_steps (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    rework_order_id uuid NOT NULL,
    sequence integer NOT NULL,
    description text NOT NULL,
    work_center_id uuid,
    completed_by uuid,
    completed_at timestamp with time zone,
    note text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_rework_order_steps_done CHECK (((completed_by IS NULL) = (completed_at IS NULL)))
);

ALTER TABLE ONLY rework_order_steps FORCE ROW LEVEL SECURITY;

-- Rework of rejected production, on the batch it came from, so its genealogy stays as it was.
CREATE TABLE rework_orders (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    rework_number text NOT NULL,
    work_order_id uuid NOT NULL,
    production_batch_id uuid NOT NULL,
    operation_id uuid,
    ncr_id uuid,
    source_inspection_id uuid,
    -- In the work order's unit.
    quantity numeric(18,6) NOT NULL,
    uom_id uuid NOT NULL,
    reason text NOT NULL,
    instructions text,
    status text DEFAULT 'OPEN'::text NOT NULL,
    status_reason text,
    approved_by uuid,
    approved_at timestamp with time zone,
    started_at timestamp with time zone,
    completed_at timestamp with time zone,
    reworked_quantity numeric(18,6),
    scrapped_quantity numeric(18,6),
    reinspection_id uuid,
    final_disposition text,
    closed_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_rework_orders_closed CHECK (((status = 'CLOSED'::text) = (final_disposition IS NOT NULL))),
    CONSTRAINT ck_rework_orders_disposition CHECK (((final_disposition IS NULL) OR (final_disposition = ANY (ARRAY['ACCEPT'::text, 'CONDITIONAL_ACCEPTANCE'::text, 'REJECT'::text, 'REWORK'::text])))),
    CONSTRAINT ck_rework_orders_outcome CHECK ((((reworked_quantity IS NULL) AND (scrapped_quantity IS NULL)) OR ((reworked_quantity >= (0)::numeric) AND (scrapped_quantity >= (0)::numeric) AND ((reworked_quantity + scrapped_quantity) = quantity)))),
    CONSTRAINT ck_rework_orders_quantity CHECK ((quantity > (0)::numeric)),
    CONSTRAINT ck_rework_orders_status CHECK ((status = ANY (ARRAY['OPEN'::text, 'APPROVED'::text, 'IN_PROGRESS'::text, 'AWAITING_INSPECTION'::text, 'CLOSED'::text, 'CANCELLED'::text])))
);

ALTER TABLE ONLY rework_orders FORCE ROW LEVEL SECURITY;

-- Every reservation, release of a reservation, issue and return made for a work order. Never changed or removed.
CREATE TABLE work_order_material_movements (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    work_order_id uuid NOT NULL,
    work_order_material_id uuid,
    movement_type text NOT NULL,
    lot_id uuid,
    source_batch_id uuid,
    -- In the source's unit.
    quantity numeric(18,6) NOT NULL,
    uom_id uuid NOT NULL,
    reservation_id uuid,
    -- The consumption entry an issue made, or a return closed.
    batch_relationship_id uuid,
    reason text,
    -- The client's Idempotency-Key: a request repeated with the same key is not applied twice.
    request_key text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_work_order_material_movements_quantity CHECK ((quantity > (0)::numeric)),
    CONSTRAINT ck_work_order_material_movements_source CHECK (((lot_id IS NULL) <> (source_batch_id IS NULL))),
    CONSTRAINT ck_work_order_material_movements_type CHECK ((movement_type = ANY (ARRAY['RESERVED'::text, 'UNRESERVED'::text, 'ISSUED'::text, 'RETURNED'::text])))
);

ALTER TABLE ONLY work_order_material_movements FORCE ROW LEVEL SECURITY;

-- What the order needs, worked out on release from its BOM or recipe, one level deep, in each component's own unit.
CREATE TABLE work_order_materials (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    work_order_id uuid NOT NULL,
    line_number integer NOT NULL,
    material_id uuid,
    component_product_id uuid,
    required_quantity numeric(18,6) NOT NULL,
    uom_id uuid NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL,
    alternate_material_ids jsonb DEFAULT '[]'::jsonb NOT NULL,
    -- A recipe line can be a fixed quantity whatever the batch size. A work order's line now keeps that, so what a receipt
    -- is compared with does not scale a fixed line with the quantity made.
    scales boolean DEFAULT true NOT NULL,
    CONSTRAINT ck_work_order_materials_component CHECK (((material_id IS NULL) <> (component_product_id IS NULL))),
    CONSTRAINT ck_work_order_materials_quantity CHECK ((required_quantity > (0)::numeric))
);

ALTER TABLE ONLY work_order_materials FORCE ROW LEVEL SECURITY;

-- The routing's operations as released. Shop-floor execution (phase 4) moves them through their statuses.
CREATE TABLE work_order_operations (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    work_order_id uuid NOT NULL,
    sequence integer NOT NULL,
    name text NOT NULL,
    work_center_id uuid NOT NULL,
    planned_setup_minutes numeric(10,2) NOT NULL,
    planned_run_minutes numeric(14,4) NOT NULL,
    instructions text,
    status text DEFAULT 'PENDING'::text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL,
    -- What happens on the floor. Quantities are in the work order's unit and only ever change through reports.
    operator_id uuid,
    machine_id uuid,
    status_reason text,
    -- Where a blocked operation goes back to.
    blocked_from text,
    started_at timestamp with time zone,
    completed_at timestamp with time zone,
    -- When it last began running; null while not running. Running time is added up when it stops.
    running_since timestamp with time zone,
    running_seconds bigint DEFAULT 0 NOT NULL,
    actual_setup_minutes numeric(10,2),
    good_quantity numeric(18,6) DEFAULT 0 NOT NULL,
    rejected_quantity numeric(18,6) DEFAULT 0 NOT NULL,
    scrap_quantity numeric(18,6) DEFAULT 0 NOT NULL,
    rework_quantity numeric(18,6) DEFAULT 0 NOT NULL,
    -- The routing operation's parameters as released, with the recipe's, for measurements.
    parameters jsonb DEFAULT '[]'::jsonb NOT NULL,
    CONSTRAINT ck_work_order_operations_blocked CHECK (((status = 'BLOCKED'::text) = (blocked_from IS NOT NULL))),
    CONSTRAINT ck_work_order_operations_quantities CHECK (((good_quantity >= (0)::numeric) AND (rejected_quantity >= (0)::numeric) AND (scrap_quantity >= (0)::numeric) AND (rework_quantity >= (0)::numeric) AND (rework_quantity <= rejected_quantity))),
    CONSTRAINT ck_work_order_operations_running CHECK (((status = 'IN_PROGRESS'::text) = (running_since IS NOT NULL))),
    CONSTRAINT ck_work_order_operations_setup CHECK (((actual_setup_minutes IS NULL) OR (actual_setup_minutes >= (0)::numeric))),
    CONSTRAINT ck_work_order_operations_status CHECK ((status = ANY (ARRAY['PENDING'::text, 'READY'::text, 'IN_PROGRESS'::text, 'PAUSED'::text, 'COMPLETED'::text, 'BLOCKED'::text, 'CANCELLED'::text]))),
    CONSTRAINT ck_work_order_operations_times CHECK (((planned_setup_minutes >= (0)::numeric) AND (planned_run_minutes >= (0)::numeric)))
);

ALTER TABLE ONLY work_order_operations FORCE ROW LEVEL SECURITY;

-- The checkpoints a work order took on release, frozen with it. Never changed or removed.
CREATE TABLE work_order_quality_gates (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    work_order_id uuid NOT NULL,
    -- Null for the final release of the order's batch.
    operation_id uuid,
    checkpoint_id uuid NOT NULL,
    name text NOT NULL,
    stage text NOT NULL,
    template_id uuid NOT NULL,
    mandatory boolean NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_work_order_quality_gates_stage CHECK (((stage = 'FINAL_RELEASE'::text) = (operation_id IS NULL)))
);

ALTER TABLE ONLY work_order_quality_gates FORCE ROW LEVEL SECURITY;

-- Every status a work order took, with who and why. Never changed or removed.
CREATE TABLE work_order_status_history (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    work_order_id uuid NOT NULL,
    from_status text,
    to_status text NOT NULL,
    reason text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL
);

ALTER TABLE ONLY work_order_status_history FORCE ROW LEVEL SECURITY;

CREATE TABLE work_orders (
    id uuid NOT NULL,
    tenant_id uuid NOT NULL,
    work_order_number text NOT NULL,
    product_id uuid NOT NULL,
    facility_id uuid NOT NULL,
    production_line_id uuid,
    -- In the product's own unit.
    quantity numeric(18,6) NOT NULL,
    uom_id uuid NOT NULL,
    planned_start date NOT NULL,
    planned_end date NOT NULL,
    priority text DEFAULT 'NORMAL'::text NOT NULL,
    plan_line_id uuid,
    bom_id uuid,
    routing_id uuid,
    status text DEFAULT 'DRAFT'::text NOT NULL,
    -- The status an order on hold returns to.
    held_from text,
    status_reason text,
    notes text,
    submitted_by uuid,
    submitted_at timestamp with time zone,
    approved_by uuid,
    approved_at timestamp with time zone,
    released_by uuid,
    released_at timestamp with time zone,
    started_at timestamp with time zone,
    production_batch_id uuid,
    -- What the BOM or recipe and the routing said when the order was released.
    definition_snapshot jsonb,
    routing_snapshot jsonb,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by uuid,
    updated_by uuid,
    version bigint DEFAULT 0 NOT NULL,
    completed_by uuid,
    completed_at timestamp with time zone,
    -- Late production is chased once a week until it is done: a work order past its planned end, and a plan line past its
    -- due date with less made than planned.
    overdue_notified_at timestamp with time zone,
    -- Quantities typed in another unit than the item is kept in, as typed. The quantity itself is in the item's own unit.
    entered_quantity numeric(18,6),
    entered_uom_id uuid,
    -- Why an order takes its plan line above what was planned, and what was planned and ordered when that was approved.
    over_plan_reason character varying(1000),
    over_plan_planned numeric(18,6),
    over_plan_ordered numeric(18,6),
    CONSTRAINT ck_work_orders_completed CHECK (((status = ANY (ARRAY['COMPLETED'::text, 'PARTIALLY_COMPLETED'::text])) = (completed_at IS NOT NULL))),
    CONSTRAINT ck_work_orders_dates CHECK ((planned_end >= planned_start)),
    CONSTRAINT ck_work_orders_entered CHECK (((entered_quantity IS NULL) = (entered_uom_id IS NULL))),
    CONSTRAINT ck_work_orders_held CHECK (((status = 'ON_HOLD'::text) = (held_from IS NOT NULL))),
    CONSTRAINT ck_work_orders_over_plan CHECK (((over_plan_planned IS NULL) = (over_plan_ordered IS NULL))),
    CONSTRAINT ck_work_orders_priority CHECK ((priority = ANY (ARRAY['LOW'::text, 'NORMAL'::text, 'HIGH'::text, 'URGENT'::text]))),
    CONSTRAINT ck_work_orders_quantity CHECK ((quantity > (0)::numeric)),
    CONSTRAINT ck_work_orders_released CHECK (((released_at IS NULL) OR (status <> ALL (ARRAY['DRAFT'::text, 'SUBMITTED'::text, 'APPROVED'::text])))),
    CONSTRAINT ck_work_orders_started CHECK (((started_at IS NULL) = (production_batch_id IS NULL))),
    CONSTRAINT ck_work_orders_status CHECK ((status = ANY (ARRAY['DRAFT'::text, 'SUBMITTED'::text, 'APPROVED'::text, 'RELEASED'::text, 'IN_PROGRESS'::text, 'ON_HOLD'::text, 'PARTIALLY_COMPLETED'::text, 'COMPLETED'::text, 'CANCELLED'::text])))
);

ALTER TABLE ONLY work_orders FORCE ROW LEVEL SECURITY;

-- Stops are history: never deleted, and a stop from the floor or a machine keeps its times once ended.
CREATE FUNCTION protect_downtime_record() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'downtime record % is production history and cannot be deleted', OLD.id
            USING ERRCODE = 'restrict_violation';
    END IF;
    IF NEW.source IS DISTINCT FROM OLD.source OR NEW.facility_id IS DISTINCT FROM OLD.facility_id
        OR NEW.operation_id IS DISTINCT FROM OLD.operation_id OR NEW.work_order_id IS DISTINCT FROM OLD.work_order_id
        OR NEW.machine_id IS DISTINCT FROM OLD.machine_id OR NEW.work_center_id IS DISTINCT FROM OLD.work_center_id THEN
        RAISE EXCEPTION 'what downtime record % stopped cannot change', OLD.id USING ERRCODE = 'restrict_violation';
    END IF;
    IF OLD.source <> 'MANUAL' AND OLD.ended_at IS NOT NULL AND (NEW.started_at IS DISTINCT FROM OLD.started_at
        OR NEW.ended_at IS DISTINCT FROM OLD.ended_at OR NEW.category IS DISTINCT FROM OLD.category) THEN
        RAISE EXCEPTION 'downtime record % was recorded as it happened and cannot be retimed', OLD.id
            USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END;
$$;

-- What a released operation is and where it stands may change only through execution; a closed one not at all.
CREATE FUNCTION protect_released_requirement() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION '% % cannot be deleted', TG_TABLE_NAME, OLD.id USING ERRCODE = 'restrict_violation';
    END IF;
    IF NEW.work_order_id IS DISTINCT FROM OLD.work_order_id THEN
        RAISE EXCEPTION '% % was released and cannot be rewritten', TG_TABLE_NAME, OLD.id
            USING ERRCODE = 'restrict_violation';
    END IF;
    -- Each table's columns are only read inside its own branch: a record has no fields of another table.
    IF TG_TABLE_NAME = 'work_order_materials' THEN
        IF NEW.required_quantity IS DISTINCT FROM OLD.required_quantity
            OR NEW.material_id IS DISTINCT FROM OLD.material_id
            OR NEW.component_product_id IS DISTINCT FROM OLD.component_product_id
            OR NEW.uom_id IS DISTINCT FROM OLD.uom_id THEN
            RAISE EXCEPTION '% % was released and cannot be rewritten', TG_TABLE_NAME, OLD.id
                USING ERRCODE = 'restrict_violation';
        END IF;
    ELSIF TG_TABLE_NAME = 'work_order_operations' THEN
        IF NEW.sequence IS DISTINCT FROM OLD.sequence
            OR NEW.work_center_id IS DISTINCT FROM OLD.work_center_id
            OR NEW.planned_setup_minutes IS DISTINCT FROM OLD.planned_setup_minutes
            OR NEW.planned_run_minutes IS DISTINCT FROM OLD.planned_run_minutes
            OR NEW.parameters IS DISTINCT FROM OLD.parameters THEN
            RAISE EXCEPTION '% % was released and cannot be rewritten', TG_TABLE_NAME, OLD.id
                USING ERRCODE = 'restrict_violation';
        END IF;
        IF OLD.status IN ('COMPLETED', 'CANCELLED') THEN
            RAISE EXCEPTION 'operation % is % and cannot be changed', OLD.id, lower(OLD.status)
                USING ERRCODE = 'restrict_violation';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;

-- A reservation is closed, not deleted, and only its open quantity moves, downwards.
CREATE FUNCTION protect_reservation() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'reservation % is stock history and cannot be deleted', OLD.id
            USING ERRCODE = 'restrict_violation';
    END IF;
    IF NEW.work_order_id IS DISTINCT FROM OLD.work_order_id
        OR NEW.work_order_material_id IS DISTINCT FROM OLD.work_order_material_id
        OR NEW.lot_id IS DISTINCT FROM OLD.lot_id
        OR NEW.quantity IS DISTINCT FROM OLD.quantity
        OR NEW.uom_id IS DISTINCT FROM OLD.uom_id
        OR NEW.open_quantity > OLD.open_quantity THEN
        RAISE EXCEPTION 'reservation % can only be used or released', OLD.id USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END;
$$;

-- A rework order is production history: never deleted, and fixed once closed or cancelled. A step, once done, stays done.
CREATE FUNCTION protect_rework() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION '% % is production history and cannot be deleted', TG_TABLE_NAME, OLD.id
            USING ERRCODE = 'restrict_violation';
    END IF;
    IF TG_TABLE_NAME = 'rework_orders' THEN
        IF OLD.status IN ('CLOSED', 'CANCELLED')
            OR NEW.work_order_id IS DISTINCT FROM OLD.work_order_id
            OR NEW.production_batch_id IS DISTINCT FROM OLD.production_batch_id
            OR NEW.quantity IS DISTINCT FROM OLD.quantity THEN
            RAISE EXCEPTION 'rework order % cannot be changed this way', OLD.rework_number
                USING ERRCODE = 'restrict_violation';
        END IF;
    ELSIF OLD.completed_at IS NOT NULL OR NEW.rework_order_id IS DISTINCT FROM OLD.rework_order_id THEN
        RAISE EXCEPTION 'rework step % is done and cannot be changed', OLD.id USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END;
$$;

-- A closed order, completed in full or short, never changes again.
CREATE FUNCTION protect_work_order() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION '% % is production history and cannot be deleted', TG_TABLE_NAME, OLD.id
            USING ERRCODE = 'restrict_violation';
    END IF;
    IF OLD.status IN ('COMPLETED', 'PARTIALLY_COMPLETED', 'CANCELLED') THEN
        RAISE EXCEPTION 'work order % is % and cannot be changed', OLD.work_order_number, OLD.status
            USING ERRCODE = 'restrict_violation';
    END IF;
    IF OLD.released_at IS NOT NULL AND (
        NEW.product_id IS DISTINCT FROM OLD.product_id
        OR NEW.quantity IS DISTINCT FROM OLD.quantity
        OR NEW.bom_id IS DISTINCT FROM OLD.bom_id
        OR NEW.routing_id IS DISTINCT FROM OLD.routing_id
        OR NEW.definition_snapshot IS DISTINCT FROM OLD.definition_snapshot
        OR NEW.routing_snapshot IS DISTINCT FROM OLD.routing_snapshot
        OR NEW.production_batch_id IS DISTINCT FROM COALESCE(OLD.production_batch_id, NEW.production_batch_id)) THEN
        RAISE EXCEPTION 'work order % was released, so what it makes and from what cannot change', OLD.work_order_number
            USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END;
$$;

-- Organisations with production that may be late, for the reminder job to visit. A day of slack covers time zones.
CREATE FUNCTION tenants_with_production_due() RETURNS SETOF uuid
    LANGUAGE sql STABLE SECURITY DEFINER
    SET search_path TO 'public'
    AS $$
    SELECT tenant_id FROM work_orders
    WHERE status IN ('APPROVED', 'RELEASED', 'IN_PROGRESS', 'ON_HOLD') AND planned_end < now()::date + 1
    UNION
    SELECT l.tenant_id FROM production_plan_lines l
    JOIN production_plans p ON p.tenant_id = l.tenant_id AND p.id = l.plan_id
    WHERE p.status = 'APPROVED' AND l.due_date < now()::date + 1;
$$;

ALTER TABLE ONLY downtime_records
    ADD CONSTRAINT downtime_records_pkey PRIMARY KEY (id);

ALTER TABLE ONLY finished_goods_receipts
    ADD CONSTRAINT finished_goods_receipts_pkey PRIMARY KEY (id);

ALTER TABLE ONLY material_reservations
    ADD CONSTRAINT material_reservations_pkey PRIMARY KEY (id);

ALTER TABLE ONLY operation_events
    ADD CONSTRAINT operation_events_pkey PRIMARY KEY (id);

ALTER TABLE ONLY operation_measurements
    ADD CONSTRAINT operation_measurements_pkey PRIMARY KEY (id);

ALTER TABLE ONLY operation_reports
    ADD CONSTRAINT operation_reports_pkey PRIMARY KEY (id);

ALTER TABLE ONLY production_plan_lines
    ADD CONSTRAINT production_plan_lines_pkey PRIMARY KEY (id);

ALTER TABLE ONLY production_plans
    ADD CONSTRAINT production_plans_pkey PRIMARY KEY (id);

ALTER TABLE ONLY quality_checkpoints
    ADD CONSTRAINT quality_checkpoints_pkey PRIMARY KEY (id);

ALTER TABLE ONLY quality_gate_inspections
    ADD CONSTRAINT quality_gate_inspections_pkey PRIMARY KEY (id);

ALTER TABLE ONLY rework_order_history
    ADD CONSTRAINT rework_order_history_pkey PRIMARY KEY (id);

ALTER TABLE ONLY rework_order_steps
    ADD CONSTRAINT rework_order_steps_pkey PRIMARY KEY (id);

ALTER TABLE ONLY rework_orders
    ADD CONSTRAINT rework_orders_pkey PRIMARY KEY (id);

ALTER TABLE ONLY downtime_records
    ADD CONSTRAINT uq_downtime_records_tenant_id UNIQUE (tenant_id, id);

ALTER TABLE ONLY finished_goods_receipts
    ADD CONSTRAINT uq_finished_goods_receipts_batch UNIQUE (tenant_id, production_batch_id);

ALTER TABLE ONLY finished_goods_receipts
    ADD CONSTRAINT uq_finished_goods_receipts_order UNIQUE (tenant_id, work_order_id);

ALTER TABLE ONLY finished_goods_receipts
    ADD CONSTRAINT uq_finished_goods_receipts_tenant_id UNIQUE (tenant_id, id);

ALTER TABLE ONLY material_reservations
    ADD CONSTRAINT uq_material_reservations_tenant_id UNIQUE (tenant_id, id);

ALTER TABLE ONLY operation_measurements
    ADD CONSTRAINT uq_operation_measurements_key UNIQUE (tenant_id, operation_id, request_key);

ALTER TABLE ONLY operation_reports
    ADD CONSTRAINT uq_operation_reports_key UNIQUE (tenant_id, operation_id, request_key);

ALTER TABLE ONLY operation_reports
    ADD CONSTRAINT uq_operation_reports_reversal UNIQUE (tenant_id, reverses_report_id);

ALTER TABLE ONLY operation_reports
    ADD CONSTRAINT uq_operation_reports_tenant_id UNIQUE (tenant_id, id);

ALTER TABLE ONLY production_plan_lines
    ADD CONSTRAINT uq_production_plan_lines_tenant_id UNIQUE (tenant_id, id);

ALTER TABLE ONLY production_plans
    ADD CONSTRAINT uq_production_plans_number UNIQUE (tenant_id, plan_number);

ALTER TABLE ONLY production_plans
    ADD CONSTRAINT uq_production_plans_tenant_id UNIQUE (tenant_id, id);

ALTER TABLE ONLY quality_checkpoints
    ADD CONSTRAINT uq_quality_checkpoints_tenant_id UNIQUE (tenant_id, id);

ALTER TABLE ONLY quality_gate_inspections
    ADD CONSTRAINT uq_quality_gate_inspections_inspection UNIQUE (tenant_id, inspection_id);

ALTER TABLE ONLY rework_order_steps
    ADD CONSTRAINT uq_rework_order_steps_sequence UNIQUE (tenant_id, rework_order_id, sequence);

ALTER TABLE ONLY rework_orders
    ADD CONSTRAINT uq_rework_orders_number UNIQUE (tenant_id, rework_number);

ALTER TABLE ONLY rework_orders
    ADD CONSTRAINT uq_rework_orders_tenant_id UNIQUE (tenant_id, id);

ALTER TABLE ONLY work_order_material_movements
    ADD CONSTRAINT uq_work_order_material_movements_key UNIQUE (tenant_id, work_order_id, request_key);

ALTER TABLE ONLY work_order_materials
    ADD CONSTRAINT uq_work_order_materials_line UNIQUE (tenant_id, work_order_id, line_number);

ALTER TABLE ONLY work_order_materials
    ADD CONSTRAINT uq_work_order_materials_tenant_id UNIQUE (tenant_id, id);

ALTER TABLE ONLY work_order_operations
    ADD CONSTRAINT uq_work_order_operations_sequence UNIQUE (tenant_id, work_order_id, sequence);

ALTER TABLE ONLY work_order_operations
    ADD CONSTRAINT uq_work_order_operations_tenant_id UNIQUE (tenant_id, id);

ALTER TABLE ONLY work_order_quality_gates
    ADD CONSTRAINT uq_work_order_quality_gates_checkpoint UNIQUE NULLS NOT DISTINCT (tenant_id, work_order_id, checkpoint_id, operation_id);

ALTER TABLE ONLY work_order_quality_gates
    ADD CONSTRAINT uq_work_order_quality_gates_tenant_id UNIQUE (tenant_id, id);

ALTER TABLE ONLY work_orders
    ADD CONSTRAINT uq_work_orders_batch UNIQUE (tenant_id, production_batch_id);

ALTER TABLE ONLY work_orders
    ADD CONSTRAINT uq_work_orders_number UNIQUE (tenant_id, work_order_number);

ALTER TABLE ONLY work_orders
    ADD CONSTRAINT uq_work_orders_tenant_id UNIQUE (tenant_id, id);

ALTER TABLE ONLY work_order_material_movements
    ADD CONSTRAINT work_order_material_movements_pkey PRIMARY KEY (id);

ALTER TABLE ONLY work_order_materials
    ADD CONSTRAINT work_order_materials_pkey PRIMARY KEY (id);

ALTER TABLE ONLY work_order_operations
    ADD CONSTRAINT work_order_operations_pkey PRIMARY KEY (id);

ALTER TABLE ONLY work_order_quality_gates
    ADD CONSTRAINT work_order_quality_gates_pkey PRIMARY KEY (id);

ALTER TABLE ONLY work_order_status_history
    ADD CONSTRAINT work_order_status_history_pkey PRIMARY KEY (id);

ALTER TABLE ONLY work_orders
    ADD CONSTRAINT work_orders_pkey PRIMARY KEY (id);

CREATE INDEX ix_downtime_records_department ON downtime_records USING btree (tenant_id, responsible_department_id) WHERE (responsible_department_id IS NOT NULL);

CREATE INDEX ix_downtime_records_period ON downtime_records USING btree (tenant_id, facility_id, started_at);

CREATE INDEX ix_downtime_records_work_center_id ON downtime_records USING btree (tenant_id, work_center_id);

CREATE INDEX ix_downtime_records_work_order_id ON downtime_records USING btree (tenant_id, work_order_id);

CREATE INDEX ix_material_reservations_open_lot ON material_reservations USING btree (tenant_id, lot_id) WHERE (open_quantity > (0)::numeric);

CREATE INDEX ix_material_reservations_order ON material_reservations USING btree (tenant_id, work_order_id);

CREATE INDEX ix_operation_events_machine_id ON operation_events USING btree (tenant_id, machine_id);

CREATE INDEX ix_operation_events_operation ON operation_events USING btree (tenant_id, operation_id, created_at);

CREATE INDEX ix_operation_events_work_order_id ON operation_events USING btree (tenant_id, work_order_id);

-- A failed calibration looks up what the instrument measured since its last good calibration.
CREATE INDEX ix_operation_measurements_instrument ON operation_measurements USING btree (tenant_id, instrument_id, created_at) WHERE (instrument_id IS NOT NULL);

CREATE INDEX ix_operation_measurements_operation ON operation_measurements USING btree (tenant_id, operation_id, created_at);

CREATE INDEX ix_operation_measurements_work_order_id ON operation_measurements USING btree (tenant_id, work_order_id);

CREATE INDEX ix_operation_reports_defect_category ON operation_reports USING btree (tenant_id, defect_category_id) WHERE (defect_category_id IS NOT NULL);

CREATE INDEX ix_operation_reports_operation ON operation_reports USING btree (tenant_id, operation_id, created_at);

CREATE INDEX ix_operation_reports_work_order_id ON operation_reports USING btree (tenant_id, work_order_id);

CREATE INDEX ix_production_plan_lines_plan ON production_plan_lines USING btree (tenant_id, plan_id);

CREATE INDEX ix_production_plan_lines_product_id ON production_plan_lines USING btree (tenant_id, product_id);

CREATE INDEX ix_production_plans_facility ON production_plans USING btree (tenant_id, facility_id, period_start);

CREATE INDEX ix_quality_checkpoints_product_id ON quality_checkpoints USING btree (tenant_id, product_id);

CREATE INDEX ix_quality_checkpoints_template_id ON quality_checkpoints USING btree (tenant_id, template_id);

CREATE INDEX ix_quality_checkpoints_work_center_id ON quality_checkpoints USING btree (tenant_id, work_center_id);

CREATE INDEX ix_quality_gate_inspections_gate ON quality_gate_inspections USING btree (tenant_id, gate_id, created_at);

CREATE INDEX ix_rework_order_history_order ON rework_order_history USING btree (tenant_id, rework_order_id, created_at);

CREATE INDEX ix_rework_order_steps_work_center_id ON rework_order_steps USING btree (tenant_id, work_center_id);

CREATE INDEX ix_rework_orders_ncr_id ON rework_orders USING btree (tenant_id, ncr_id);

CREATE INDEX ix_rework_orders_operation_id ON rework_orders USING btree (tenant_id, operation_id);

CREATE INDEX ix_rework_orders_order ON rework_orders USING btree (tenant_id, work_order_id);

CREATE INDEX ix_rework_orders_production_batch_id ON rework_orders USING btree (tenant_id, production_batch_id);

CREATE INDEX ix_rework_orders_status ON rework_orders USING btree (tenant_id, status);

CREATE INDEX ix_work_order_material_movements_batch_relationship_id ON work_order_material_movements USING btree (tenant_id, batch_relationship_id);

CREATE INDEX ix_work_order_material_movements_order ON work_order_material_movements USING btree (tenant_id, work_order_id, created_at);

CREATE INDEX ix_work_order_materials_component_product_id ON work_order_materials USING btree (tenant_id, component_product_id);

CREATE INDEX ix_work_order_materials_material_id ON work_order_materials USING btree (tenant_id, material_id);

CREATE INDEX ix_work_order_operations_operator ON work_order_operations USING btree (tenant_id, operator_id) WHERE (operator_id IS NOT NULL);

CREATE INDEX ix_work_order_operations_status ON work_order_operations USING btree (tenant_id, status);

CREATE INDEX ix_work_order_operations_work_center_id ON work_order_operations USING btree (tenant_id, work_center_id);

CREATE INDEX ix_work_order_quality_gates_operation_id ON work_order_quality_gates USING btree (tenant_id, operation_id);

CREATE INDEX ix_work_order_quality_gates_order ON work_order_quality_gates USING btree (tenant_id, work_order_id);

CREATE INDEX ix_work_order_quality_gates_template_id ON work_order_quality_gates USING btree (tenant_id, template_id);

CREATE INDEX ix_work_order_status_history_order ON work_order_status_history USING btree (tenant_id, work_order_id, created_at);

CREATE INDEX ix_work_orders_bom_id ON work_orders USING btree (tenant_id, bom_id);

CREATE INDEX ix_work_orders_facility ON work_orders USING btree (tenant_id, facility_id);

CREATE INDEX ix_work_orders_plan_line ON work_orders USING btree (tenant_id, plan_line_id) WHERE (plan_line_id IS NOT NULL);

CREATE INDEX ix_work_orders_product ON work_orders USING btree (tenant_id, product_id);

CREATE INDEX ix_work_orders_routing_id ON work_orders USING btree (tenant_id, routing_id);

CREATE INDEX ix_work_orders_status ON work_orders USING btree (tenant_id, status, planned_start);

CREATE UNIQUE INDEX uq_downtime_records_open_machine ON downtime_records USING btree (tenant_id, machine_id) WHERE ((ended_at IS NULL) AND (source = 'MACHINE'::text));

-- An operation, or a machine set down by hand, has at most one stop open at a time.
CREATE UNIQUE INDEX uq_downtime_records_open_operation ON downtime_records USING btree (tenant_id, operation_id) WHERE ((ended_at IS NULL) AND (operation_id IS NOT NULL));

-- A machine runs one operation at a time.
CREATE UNIQUE INDEX uq_work_order_operations_running_machine ON work_order_operations USING btree (tenant_id, machine_id) WHERE ((status = 'IN_PROGRESS'::text) AND (machine_id IS NOT NULL));

CREATE TRIGGER trg_append_only BEFORE DELETE OR UPDATE ON finished_goods_receipts FOR EACH ROW EXECUTE FUNCTION refuse_history_change();

CREATE TRIGGER trg_append_only BEFORE DELETE OR UPDATE ON operation_events FOR EACH ROW EXECUTE FUNCTION refuse_history_change();

CREATE TRIGGER trg_append_only BEFORE DELETE OR UPDATE ON operation_measurements FOR EACH ROW EXECUTE FUNCTION refuse_history_change();

CREATE TRIGGER trg_append_only BEFORE DELETE OR UPDATE ON operation_reports FOR EACH ROW EXECUTE FUNCTION refuse_history_change();

CREATE TRIGGER trg_append_only BEFORE DELETE OR UPDATE ON quality_gate_inspections FOR EACH ROW EXECUTE FUNCTION refuse_history_change();

CREATE TRIGGER trg_append_only BEFORE DELETE OR UPDATE ON rework_order_history FOR EACH ROW EXECUTE FUNCTION refuse_history_change();

CREATE TRIGGER trg_append_only BEFORE DELETE OR UPDATE ON work_order_material_movements FOR EACH ROW EXECUTE FUNCTION refuse_history_change();

CREATE TRIGGER trg_append_only BEFORE DELETE OR UPDATE ON work_order_quality_gates FOR EACH ROW EXECUTE FUNCTION refuse_history_change();

CREATE TRIGGER trg_append_only BEFORE DELETE OR UPDATE ON work_order_status_history FOR EACH ROW EXECUTE FUNCTION refuse_history_change();

CREATE TRIGGER trg_protect_downtime_record BEFORE DELETE OR UPDATE ON downtime_records FOR EACH ROW EXECUTE FUNCTION protect_downtime_record();

CREATE TRIGGER trg_protect_requirement BEFORE DELETE OR UPDATE ON work_order_materials FOR EACH ROW EXECUTE FUNCTION protect_released_requirement();

CREATE TRIGGER trg_protect_requirement BEFORE DELETE OR UPDATE ON work_order_operations FOR EACH ROW EXECUTE FUNCTION protect_released_requirement();

CREATE TRIGGER trg_protect_reservation BEFORE DELETE OR UPDATE ON material_reservations FOR EACH ROW EXECUTE FUNCTION protect_reservation();

CREATE TRIGGER trg_protect_rework BEFORE DELETE OR UPDATE ON rework_order_steps FOR EACH ROW EXECUTE FUNCTION protect_rework();

CREATE TRIGGER trg_protect_rework BEFORE DELETE OR UPDATE ON rework_orders FOR EACH ROW EXECUTE FUNCTION protect_rework();

CREATE TRIGGER trg_protect_work_order BEFORE DELETE OR UPDATE ON work_orders FOR EACH ROW EXECUTE FUNCTION protect_work_order();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON downtime_records FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON finished_goods_receipts FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON material_reservations FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON operation_events FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON operation_measurements FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON operation_reports FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON production_plan_lines FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON production_plans FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON quality_checkpoints FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON quality_gate_inspections FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON rework_order_history FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON rework_order_steps FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON rework_orders FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON work_order_material_movements FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON work_order_materials FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON work_order_operations FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON work_order_quality_gates FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON work_order_status_history FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON work_orders FOR EACH ROW EXECUTE FUNCTION set_updated_at();

ALTER TABLE ONLY downtime_records
    ADD CONSTRAINT downtime_records_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY finished_goods_receipts
    ADD CONSTRAINT finished_goods_receipts_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY downtime_records
    ADD CONSTRAINT fk_downtime_records_centre FOREIGN KEY (tenant_id, work_center_id) REFERENCES work_centers(tenant_id, id);

ALTER TABLE ONLY downtime_records
    ADD CONSTRAINT fk_downtime_records_department FOREIGN KEY (tenant_id, responsible_department_id) REFERENCES departments(tenant_id, id);

ALTER TABLE ONLY downtime_records
    ADD CONSTRAINT fk_downtime_records_facility FOREIGN KEY (tenant_id, facility_id) REFERENCES facilities(tenant_id, id);

ALTER TABLE ONLY downtime_records
    ADD CONSTRAINT fk_downtime_records_machine FOREIGN KEY (tenant_id, machine_id) REFERENCES machines(tenant_id, id);

ALTER TABLE ONLY downtime_records
    ADD CONSTRAINT fk_downtime_records_operation FOREIGN KEY (tenant_id, operation_id) REFERENCES work_order_operations(tenant_id, id);

ALTER TABLE ONLY downtime_records
    ADD CONSTRAINT fk_downtime_records_order FOREIGN KEY (tenant_id, work_order_id) REFERENCES work_orders(tenant_id, id);

ALTER TABLE ONLY finished_goods_receipts
    ADD CONSTRAINT fk_finished_goods_receipts_batch FOREIGN KEY (tenant_id, production_batch_id) REFERENCES production_batches(tenant_id, id);

ALTER TABLE ONLY finished_goods_receipts
    ADD CONSTRAINT fk_finished_goods_receipts_order FOREIGN KEY (tenant_id, work_order_id) REFERENCES work_orders(tenant_id, id);

ALTER TABLE ONLY material_reservations
    ADD CONSTRAINT fk_material_reservations_lot FOREIGN KEY (tenant_id, lot_id) REFERENCES material_receipt_items(tenant_id, id);

ALTER TABLE ONLY material_reservations
    ADD CONSTRAINT fk_material_reservations_order FOREIGN KEY (tenant_id, work_order_id) REFERENCES work_orders(tenant_id, id);

ALTER TABLE ONLY material_reservations
    ADD CONSTRAINT fk_material_reservations_requirement FOREIGN KEY (tenant_id, work_order_material_id) REFERENCES work_order_materials(tenant_id, id);

ALTER TABLE ONLY material_reservations
    ADD CONSTRAINT fk_material_reservations_uom FOREIGN KEY (uom_id) REFERENCES units_of_measure(id);

ALTER TABLE ONLY non_conformances
    ADD CONSTRAINT fk_ncr_operation_report FOREIGN KEY (tenant_id, operation_report_id) REFERENCES operation_reports(tenant_id, id);

ALTER TABLE ONLY non_conformances
    ADD CONSTRAINT fk_ncr_work_order FOREIGN KEY (tenant_id, work_order_id) REFERENCES work_orders(tenant_id, id);

ALTER TABLE ONLY operation_events
    ADD CONSTRAINT fk_operation_events_machine FOREIGN KEY (tenant_id, machine_id) REFERENCES machines(tenant_id, id);

ALTER TABLE ONLY operation_events
    ADD CONSTRAINT fk_operation_events_operation FOREIGN KEY (tenant_id, operation_id) REFERENCES work_order_operations(tenant_id, id);

ALTER TABLE ONLY operation_events
    ADD CONSTRAINT fk_operation_events_order FOREIGN KEY (tenant_id, work_order_id) REFERENCES work_orders(tenant_id, id);

ALTER TABLE ONLY operation_measurements
    ADD CONSTRAINT fk_operation_measurements_instrument FOREIGN KEY (tenant_id, instrument_id) REFERENCES instruments(tenant_id, id);

ALTER TABLE ONLY operation_measurements
    ADD CONSTRAINT fk_operation_measurements_operation FOREIGN KEY (tenant_id, operation_id) REFERENCES work_order_operations(tenant_id, id);

ALTER TABLE ONLY operation_measurements
    ADD CONSTRAINT fk_operation_measurements_order FOREIGN KEY (tenant_id, work_order_id) REFERENCES work_orders(tenant_id, id);

ALTER TABLE ONLY operation_reports
    ADD CONSTRAINT fk_operation_reports_defect_category FOREIGN KEY (tenant_id, defect_category_id) REFERENCES defect_categories(tenant_id, id);

ALTER TABLE ONLY operation_reports
    ADD CONSTRAINT fk_operation_reports_operation FOREIGN KEY (tenant_id, operation_id) REFERENCES work_order_operations(tenant_id, id);

ALTER TABLE ONLY operation_reports
    ADD CONSTRAINT fk_operation_reports_order FOREIGN KEY (tenant_id, work_order_id) REFERENCES work_orders(tenant_id, id);

ALTER TABLE ONLY operation_reports
    ADD CONSTRAINT fk_operation_reports_reverses FOREIGN KEY (tenant_id, reverses_report_id) REFERENCES operation_reports(tenant_id, id);

ALTER TABLE ONLY production_plan_lines
    ADD CONSTRAINT fk_production_plan_lines_plan FOREIGN KEY (tenant_id, plan_id) REFERENCES production_plans(tenant_id, id);

ALTER TABLE ONLY production_plan_lines
    ADD CONSTRAINT fk_production_plan_lines_product FOREIGN KEY (tenant_id, product_id) REFERENCES products(tenant_id, id);

ALTER TABLE ONLY production_plans
    ADD CONSTRAINT fk_production_plans_facility FOREIGN KEY (tenant_id, facility_id) REFERENCES facilities(tenant_id, id);

ALTER TABLE ONLY quality_checkpoints
    ADD CONSTRAINT fk_quality_checkpoints_product FOREIGN KEY (tenant_id, product_id) REFERENCES products(tenant_id, id);

ALTER TABLE ONLY quality_checkpoints
    ADD CONSTRAINT fk_quality_checkpoints_template FOREIGN KEY (tenant_id, template_id) REFERENCES inspection_templates(tenant_id, id);

ALTER TABLE ONLY quality_checkpoints
    ADD CONSTRAINT fk_quality_checkpoints_work_center FOREIGN KEY (tenant_id, work_center_id) REFERENCES work_centers(tenant_id, id);

ALTER TABLE ONLY quality_gate_inspections
    ADD CONSTRAINT fk_quality_gate_inspections_gate FOREIGN KEY (tenant_id, gate_id) REFERENCES work_order_quality_gates(tenant_id, id);

ALTER TABLE ONLY quality_gate_inspections
    ADD CONSTRAINT fk_quality_gate_inspections_inspection FOREIGN KEY (tenant_id, inspection_id) REFERENCES inspections(tenant_id, id);

ALTER TABLE ONLY rework_order_history
    ADD CONSTRAINT fk_rework_order_history_order FOREIGN KEY (tenant_id, rework_order_id) REFERENCES rework_orders(tenant_id, id);

ALTER TABLE ONLY rework_order_steps
    ADD CONSTRAINT fk_rework_order_steps_order FOREIGN KEY (tenant_id, rework_order_id) REFERENCES rework_orders(tenant_id, id);

ALTER TABLE ONLY rework_order_steps
    ADD CONSTRAINT fk_rework_order_steps_work_center FOREIGN KEY (tenant_id, work_center_id) REFERENCES work_centers(tenant_id, id);

ALTER TABLE ONLY rework_orders
    ADD CONSTRAINT fk_rework_orders_batch FOREIGN KEY (tenant_id, production_batch_id) REFERENCES production_batches(tenant_id, id);

ALTER TABLE ONLY rework_orders
    ADD CONSTRAINT fk_rework_orders_ncr FOREIGN KEY (tenant_id, ncr_id) REFERENCES non_conformances(tenant_id, id);

ALTER TABLE ONLY rework_orders
    ADD CONSTRAINT fk_rework_orders_operation FOREIGN KEY (tenant_id, operation_id) REFERENCES work_order_operations(tenant_id, id);

ALTER TABLE ONLY rework_orders
    ADD CONSTRAINT fk_rework_orders_order FOREIGN KEY (tenant_id, work_order_id) REFERENCES work_orders(tenant_id, id);

ALTER TABLE ONLY rework_orders
    ADD CONSTRAINT fk_rework_orders_reinspection FOREIGN KEY (tenant_id, reinspection_id) REFERENCES inspections(tenant_id, id);

ALTER TABLE ONLY rework_orders
    ADD CONSTRAINT fk_rework_orders_source_inspection FOREIGN KEY (tenant_id, source_inspection_id) REFERENCES inspections(tenant_id, id);

ALTER TABLE ONLY rework_orders
    ADD CONSTRAINT fk_rework_orders_uom FOREIGN KEY (uom_id) REFERENCES units_of_measure(id);

ALTER TABLE ONLY work_order_material_movements
    ADD CONSTRAINT fk_work_order_material_movements_batch FOREIGN KEY (tenant_id, source_batch_id) REFERENCES production_batches(tenant_id, id);

ALTER TABLE ONLY work_order_material_movements
    ADD CONSTRAINT fk_work_order_material_movements_lot FOREIGN KEY (tenant_id, lot_id) REFERENCES material_receipt_items(tenant_id, id);

ALTER TABLE ONLY work_order_material_movements
    ADD CONSTRAINT fk_work_order_material_movements_order FOREIGN KEY (tenant_id, work_order_id) REFERENCES work_orders(tenant_id, id);

ALTER TABLE ONLY work_order_material_movements
    ADD CONSTRAINT fk_work_order_material_movements_relationship FOREIGN KEY (tenant_id, batch_relationship_id) REFERENCES batch_relationships(tenant_id, id);

ALTER TABLE ONLY work_order_material_movements
    ADD CONSTRAINT fk_work_order_material_movements_requirement FOREIGN KEY (tenant_id, work_order_material_id) REFERENCES work_order_materials(tenant_id, id);

ALTER TABLE ONLY work_order_material_movements
    ADD CONSTRAINT fk_work_order_material_movements_reservation FOREIGN KEY (tenant_id, reservation_id) REFERENCES material_reservations(tenant_id, id);

ALTER TABLE ONLY work_order_material_movements
    ADD CONSTRAINT fk_work_order_material_movements_uom FOREIGN KEY (uom_id) REFERENCES units_of_measure(id);

ALTER TABLE ONLY work_order_materials
    ADD CONSTRAINT fk_work_order_materials_material FOREIGN KEY (tenant_id, material_id) REFERENCES materials(tenant_id, id);

ALTER TABLE ONLY work_order_materials
    ADD CONSTRAINT fk_work_order_materials_order FOREIGN KEY (tenant_id, work_order_id) REFERENCES work_orders(tenant_id, id);

ALTER TABLE ONLY work_order_materials
    ADD CONSTRAINT fk_work_order_materials_product FOREIGN KEY (tenant_id, component_product_id) REFERENCES products(tenant_id, id);

ALTER TABLE ONLY work_order_materials
    ADD CONSTRAINT fk_work_order_materials_uom FOREIGN KEY (uom_id) REFERENCES units_of_measure(id);

ALTER TABLE ONLY work_order_operations
    ADD CONSTRAINT fk_work_order_operations_machine FOREIGN KEY (tenant_id, machine_id) REFERENCES machines(tenant_id, id);

ALTER TABLE ONLY work_order_operations
    ADD CONSTRAINT fk_work_order_operations_operator FOREIGN KEY (operator_id) REFERENCES users(id);

ALTER TABLE ONLY work_order_operations
    ADD CONSTRAINT fk_work_order_operations_order FOREIGN KEY (tenant_id, work_order_id) REFERENCES work_orders(tenant_id, id);

ALTER TABLE ONLY work_order_operations
    ADD CONSTRAINT fk_work_order_operations_work_center FOREIGN KEY (tenant_id, work_center_id) REFERENCES work_centers(tenant_id, id);

ALTER TABLE ONLY work_order_quality_gates
    ADD CONSTRAINT fk_work_order_quality_gates_checkpoint FOREIGN KEY (tenant_id, checkpoint_id) REFERENCES quality_checkpoints(tenant_id, id);

ALTER TABLE ONLY work_order_quality_gates
    ADD CONSTRAINT fk_work_order_quality_gates_operation FOREIGN KEY (tenant_id, operation_id) REFERENCES work_order_operations(tenant_id, id);

ALTER TABLE ONLY work_order_quality_gates
    ADD CONSTRAINT fk_work_order_quality_gates_order FOREIGN KEY (tenant_id, work_order_id) REFERENCES work_orders(tenant_id, id);

ALTER TABLE ONLY work_order_quality_gates
    ADD CONSTRAINT fk_work_order_quality_gates_template FOREIGN KEY (tenant_id, template_id) REFERENCES inspection_templates(tenant_id, id);

ALTER TABLE ONLY work_order_status_history
    ADD CONSTRAINT fk_work_order_status_history_order FOREIGN KEY (tenant_id, work_order_id) REFERENCES work_orders(tenant_id, id);

ALTER TABLE ONLY work_orders
    ADD CONSTRAINT fk_work_orders_batch FOREIGN KEY (tenant_id, production_batch_id) REFERENCES production_batches(tenant_id, id);

ALTER TABLE ONLY work_orders
    ADD CONSTRAINT fk_work_orders_bom FOREIGN KEY (tenant_id, bom_id) REFERENCES boms(tenant_id, id);

ALTER TABLE ONLY work_orders
    ADD CONSTRAINT fk_work_orders_facility FOREIGN KEY (tenant_id, facility_id) REFERENCES facilities(tenant_id, id);

ALTER TABLE ONLY work_orders
    ADD CONSTRAINT fk_work_orders_line FOREIGN KEY (tenant_id, production_line_id) REFERENCES production_lines(tenant_id, id);

ALTER TABLE ONLY work_orders
    ADD CONSTRAINT fk_work_orders_plan_line FOREIGN KEY (tenant_id, plan_line_id) REFERENCES production_plan_lines(tenant_id, id);

ALTER TABLE ONLY work_orders
    ADD CONSTRAINT fk_work_orders_product FOREIGN KEY (tenant_id, product_id) REFERENCES products(tenant_id, id);

ALTER TABLE ONLY work_orders
    ADD CONSTRAINT fk_work_orders_routing FOREIGN KEY (tenant_id, routing_id) REFERENCES routings(tenant_id, id);

ALTER TABLE ONLY work_orders
    ADD CONSTRAINT fk_work_orders_uom FOREIGN KEY (uom_id) REFERENCES units_of_measure(id);

ALTER TABLE ONLY material_reservations
    ADD CONSTRAINT material_reservations_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY operation_events
    ADD CONSTRAINT operation_events_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY operation_measurements
    ADD CONSTRAINT operation_measurements_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY operation_reports
    ADD CONSTRAINT operation_reports_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY production_plan_lines
    ADD CONSTRAINT production_plan_lines_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY production_plans
    ADD CONSTRAINT production_plans_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY quality_checkpoints
    ADD CONSTRAINT quality_checkpoints_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY quality_gate_inspections
    ADD CONSTRAINT quality_gate_inspections_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY rework_order_history
    ADD CONSTRAINT rework_order_history_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY rework_order_steps
    ADD CONSTRAINT rework_order_steps_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY rework_orders
    ADD CONSTRAINT rework_orders_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY work_order_material_movements
    ADD CONSTRAINT work_order_material_movements_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY work_order_materials
    ADD CONSTRAINT work_order_materials_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY work_order_operations
    ADD CONSTRAINT work_order_operations_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY work_order_quality_gates
    ADD CONSTRAINT work_order_quality_gates_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY work_order_status_history
    ADD CONSTRAINT work_order_status_history_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

ALTER TABLE ONLY work_orders
    ADD CONSTRAINT work_orders_entered_uom_id_fkey FOREIGN KEY (entered_uom_id) REFERENCES units_of_measure(id);

ALTER TABLE ONLY work_orders
    ADD CONSTRAINT work_orders_tenant_id_fkey FOREIGN KEY (tenant_id) REFERENCES tenants(id);

CREATE POLICY tenant_isolation ON downtime_records USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON finished_goods_receipts USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON material_reservations USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON operation_events USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON operation_measurements USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON operation_reports USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON production_plan_lines USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON production_plans USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON quality_checkpoints USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON quality_gate_inspections USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON rework_order_history USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON rework_order_steps USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON rework_orders USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON work_order_material_movements USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON work_order_materials USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON work_order_operations USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON work_order_quality_gates USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON work_order_status_history USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

CREATE POLICY tenant_isolation ON work_orders USING ((tenant_id = current_tenant_id())) WITH CHECK ((tenant_id = current_tenant_id()));

ALTER TABLE downtime_records ENABLE ROW LEVEL SECURITY;

ALTER TABLE finished_goods_receipts ENABLE ROW LEVEL SECURITY;

ALTER TABLE material_reservations ENABLE ROW LEVEL SECURITY;

ALTER TABLE operation_events ENABLE ROW LEVEL SECURITY;

ALTER TABLE operation_measurements ENABLE ROW LEVEL SECURITY;

ALTER TABLE operation_reports ENABLE ROW LEVEL SECURITY;

ALTER TABLE production_plan_lines ENABLE ROW LEVEL SECURITY;

ALTER TABLE production_plans ENABLE ROW LEVEL SECURITY;

ALTER TABLE quality_checkpoints ENABLE ROW LEVEL SECURITY;

ALTER TABLE quality_gate_inspections ENABLE ROW LEVEL SECURITY;

ALTER TABLE rework_order_history ENABLE ROW LEVEL SECURITY;

ALTER TABLE rework_order_steps ENABLE ROW LEVEL SECURITY;

ALTER TABLE rework_orders ENABLE ROW LEVEL SECURITY;

ALTER TABLE work_order_material_movements ENABLE ROW LEVEL SECURITY;

ALTER TABLE work_order_materials ENABLE ROW LEVEL SECURITY;

ALTER TABLE work_order_operations ENABLE ROW LEVEL SECURITY;

ALTER TABLE work_order_quality_gates ENABLE ROW LEVEL SECURITY;

ALTER TABLE work_order_status_history ENABLE ROW LEVEL SECURITY;

ALTER TABLE work_orders ENABLE ROW LEVEL SECURITY;

REVOKE ALL ON FUNCTION tenants_with_production_due() FROM PUBLIC;
GRANT ALL ON FUNCTION tenants_with_production_due() TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE downtime_records TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE finished_goods_receipts TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE material_reservations TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE operation_events TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE operation_measurements TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE operation_reports TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE production_plan_lines TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE production_plans TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE quality_checkpoints TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE quality_gate_inspections TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE rework_order_history TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE rework_order_steps TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE rework_orders TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE work_order_material_movements TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE work_order_materials TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE work_order_operations TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE work_order_quality_gates TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE work_order_status_history TO ${approle};

GRANT SELECT,INSERT,DELETE,UPDATE ON TABLE work_orders TO ${approle};
