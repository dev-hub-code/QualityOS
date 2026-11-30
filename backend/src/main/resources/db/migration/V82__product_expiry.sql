-- Finished batches can expire. A product's shelf life counts from the day a batch is completed. A repacked product
-- expires no later than what it was made from. The date is the batch's last day of use; null does not expire.
ALTER TABLE products
    ADD COLUMN shelf_life_days integer,
    ADD COLUMN expires_with_contents boolean DEFAULT false NOT NULL,
    ADD CONSTRAINT ck_products_shelf_life CHECK (shelf_life_days IS NULL OR shelf_life_days BETWEEN 1 AND 36500);

ALTER TABLE production_batches ADD COLUMN expiry_date date;
