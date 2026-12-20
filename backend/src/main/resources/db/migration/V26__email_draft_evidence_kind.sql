ALTER TABLE email_expense_drafts ADD COLUMN evidence_kind varchar(12)
    CHECK (evidence_kind IN ('RECEIPT', 'BANK'));

CREATE INDEX email_pending_evidence_idx ON email_expense_drafts
    (user_id, operation_date, currency, amount, evidence_kind)
    WHERE status = 'PENDING' AND evidence_kind IS NOT NULL;
