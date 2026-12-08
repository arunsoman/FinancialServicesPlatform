ALTER TABLE idempotency_records
    ADD COLUMN version BIGINT NOT NULL DEFAULT 0;