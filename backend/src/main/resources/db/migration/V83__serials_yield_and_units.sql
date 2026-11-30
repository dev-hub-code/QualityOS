-- A product decides for itself whether its units carry serial numbers, or follows the organisation's setting.
-- Its yield is what a batch made against what was planned, in percent; outside the range someone says why.
ALTER TABLE products
    ADD COLUMN serial_tracking varchar(20) DEFAULT 'ORGANISATION' NOT NULL,
    ADD COLUMN yield_min_percent numeric(7,3),
    ADD COLUMN yield_max_percent numeric(7,3),
    ADD CONSTRAINT ck_products_serial_tracking CHECK (serial_tracking IN ('ORGANISATION', 'ALWAYS', 'NEVER')),
    ADD CONSTRAINT ck_products_yield CHECK (yield_min_percent > 0 AND yield_max_percent > 0
        AND yield_min_percent <= yield_max_percent);

ALTER TABLE production_batches ADD COLUMN yield_reason varchar(1000);

-- A serialised unit on its way to another plant. It is at neither until the transfer is received.
ALTER TABLE finished_products ADD COLUMN transfer_item_id uuid;
ALTER TABLE stock_transfer_items ADD CONSTRAINT uq_stock_transfer_items_tenant_id UNIQUE (tenant_id, id);
ALTER TABLE finished_products ADD CONSTRAINT fk_finished_transfer_item
    FOREIGN KEY (tenant_id, transfer_item_id) REFERENCES stock_transfer_items (tenant_id, id);
CREATE INDEX ix_finished_products_transfer ON finished_products (tenant_id, transfer_item_id)
    WHERE transfer_item_id IS NOT NULL;

-- Quantities typed in another unit than the item is kept in, as typed. The quantity itself is in the item's own unit.
ALTER TABLE work_orders ADD COLUMN entered_quantity numeric(18,6), ADD COLUMN entered_uom_id uuid REFERENCES units_of_measure (id),
    ADD CONSTRAINT ck_work_orders_entered CHECK ((entered_quantity IS NULL) = (entered_uom_id IS NULL));
ALTER TABLE dispatch_items ADD COLUMN entered_quantity numeric(18,6), ADD COLUMN entered_uom_id uuid REFERENCES units_of_measure (id),
    ADD CONSTRAINT ck_dispatch_items_entered CHECK ((entered_quantity IS NULL) = (entered_uom_id IS NULL));
ALTER TABLE stock_transfer_items ADD COLUMN entered_quantity numeric(18,6), ADD COLUMN entered_uom_id uuid REFERENCES units_of_measure (id),
    ADD CONSTRAINT ck_stock_transfer_items_entered CHECK ((entered_quantity IS NULL) = (entered_uom_id IS NULL));
ALTER TABLE dispatch_reversal_items ADD COLUMN entered_quantity numeric(18,6), ADD COLUMN entered_uom_id uuid REFERENCES units_of_measure (id),
    ADD CONSTRAINT ck_dispatch_reversal_items_entered CHECK ((entered_quantity IS NULL) = (entered_uom_id IS NULL));
