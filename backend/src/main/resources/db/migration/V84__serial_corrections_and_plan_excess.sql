-- A serial number typed by mistake is replaced or removed by an approved correction, which keeps what it was.
ALTER TABLE material_corrections DROP CONSTRAINT ck_material_corrections_target;
ALTER TABLE material_corrections DROP CONSTRAINT ck_material_corrections_type;
ALTER TABLE material_corrections
    ADD CONSTRAINT ck_material_corrections_type CHECK (target_type IN ('LOT', 'CONSUMPTION', 'SERIALS')),
    ADD CONSTRAINT ck_material_corrections_target CHECK (
        (target_type = 'LOT' AND receipt_item_id IS NOT NULL AND batch_relationship_id IS NULL)
        OR (target_type = 'CONSUMPTION' AND batch_relationship_id IS NOT NULL AND production_batch_id IS NOT NULL)
        OR (target_type = 'SERIALS' AND production_batch_id IS NOT NULL AND receipt_item_id IS NULL
            AND batch_relationship_id IS NULL));
ALTER TABLE material_correction_items DROP CONSTRAINT ck_material_correction_items_field;
ALTER TABLE material_correction_items ADD CONSTRAINT ck_material_correction_items_field CHECK (
    field_name IN ('MATERIAL', 'SUPPLIER', 'SUPPLIER_BATCH', 'QUANTITY', 'SOURCE_LOT', 'SERIAL_NUMBERS'));

-- Why an order takes its plan line above what was planned, and what was planned and ordered when that was approved.
ALTER TABLE work_orders
    ADD COLUMN over_plan_reason varchar(1000),
    ADD COLUMN over_plan_planned numeric(18,6),
    ADD COLUMN over_plan_ordered numeric(18,6),
    ADD CONSTRAINT ck_work_orders_over_plan CHECK ((over_plan_planned IS NULL) = (over_plan_ordered IS NULL));
