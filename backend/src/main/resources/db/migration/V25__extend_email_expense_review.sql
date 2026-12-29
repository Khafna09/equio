ALTER TABLE email_expense_drafts
    ALTER COLUMN amount DROP NOT NULL,
    ALTER COLUMN currency DROP NOT NULL,
    ALTER COLUMN occurred_at DROP NOT NULL,
    ADD COLUMN operation_date DATE,
    ADD COLUMN review_reason VARCHAR(32),
    ADD COLUMN category_id BIGINT REFERENCES categories(id) ON DELETE SET NULL,
    ADD COLUMN version BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN matched_movement_id BIGINT REFERENCES movements(id) ON DELETE SET NULL,
    ADD COLUMN original_amount NUMERIC(12,2),
    ADD COLUMN original_currency VARCHAR(3),
    ADD COLUMN exchange_rate NUMERIC(18,8),
    ADD COLUMN original_time_offset VARCHAR(6);
