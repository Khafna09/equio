ALTER TABLE savings_pool_transactions
    ADD COLUMN reversed_at TIMESTAMP;

ALTER TABLE savings_pool_transactions
    DROP CONSTRAINT IF EXISTS chk_savings_pool_transaction_type;

ALTER TABLE savings_pool_transactions
    ADD CONSTRAINT chk_savings_pool_transaction_type CHECK (
        type IN (
            'BUDGET_CLOSURE_DEPOSIT',
            'BUDGET_CLOSURE_REVERSAL',
            'TRANSFER_TO_GOAL',
            'TRANSFER_TO_BUDGET'
        )
    );

DROP INDEX IF EXISTS uq_savings_pool_budget_closure;

CREATE UNIQUE INDEX uq_savings_pool_budget_closure
    ON savings_pool_transactions(user_id, budget_id)
    WHERE type = 'BUDGET_CLOSURE_DEPOSIT' AND reversed_at IS NULL;
