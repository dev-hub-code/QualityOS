-- What a closure request confirmed, so that approval accepts no more than that: goods still with customers, by unit,
-- and recalled stock cleared for sale, by batch. Null on a request that confirmed nothing, or that was sent back.
ALTER TABLE recalls
    ADD COLUMN closure_accepted_outstanding jsonb,
    ADD COLUMN closure_released_stock jsonb;
