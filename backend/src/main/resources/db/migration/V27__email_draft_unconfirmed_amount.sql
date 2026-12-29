ALTER TABLE email_expense_drafts ADD COLUMN dollar_amount_hint NUMERIC(12,2)
    CHECK (dollar_amount_hint IS NULL OR
           (dollar_amount_hint > 0 AND amount IS NULL AND currency IS NULL
            AND evidence_kind IS NOT DISTINCT FROM 'BANK'));

CREATE INDEX email_pending_comparison_amount_idx ON email_expense_drafts
    (user_id, operation_date, (COALESCE(amount, dollar_amount_hint)), evidence_kind)
    WHERE status = 'PENDING' AND evidence_kind IS NOT NULL;
