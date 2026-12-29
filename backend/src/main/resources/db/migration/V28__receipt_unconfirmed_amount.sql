-- V27 used an unnamed multi-column CHECK. Resolve it by column, not the generated suffix.
DO $$
DECLARE
    hint_check name;
BEGIN
    SELECT c.conname INTO STRICT hint_check
    FROM pg_constraint c
    JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = ANY(c.conkey)
    WHERE c.conrelid = 'public.email_expense_drafts'::regclass
      AND c.contype = 'c' AND a.attname = 'dollar_amount_hint';
    EXECUTE format('ALTER TABLE public.email_expense_drafts DROP CONSTRAINT %I', hint_check);
END $$;

ALTER TABLE public.email_expense_drafts ADD CONSTRAINT email_draft_dollar_hint_check
    CHECK (dollar_amount_hint IS NULL OR
           (dollar_amount_hint > 0 AND amount IS NULL AND currency IS NULL
            AND evidence_kind IS NOT NULL AND evidence_kind IN ('BANK', 'RECEIPT')));
