# Synthetic Email Intake Corpus

These fixtures are offline evaluation inputs, not evidence of provider delivery. The separate local Wrangler demonstration, if retained, only tests its synthetic alias; it does not exercise Postal, classification or draft creation.

[backend/src/test/resources/email-intake](../backend/src/test/resources/email-intake/) contains a handcrafted, fully synthetic Spanish and bilingual (Spanish/English) UTF-8 JSON corpus for evaluating Equio email intake without real user data, real senders, real financial identifiers, links, or copied provider templates.

## Files

- `corpus.json`: Primary evaluation corpus (29 items) covering purchases, paid receipts, rejected purchases, preauthorizations, due notices, OTP/promotions, credit-card payments, completed and merely approved pending refunds, ambiguous wallet transfers, conflicting amounts/currencies, attachment-only messages, a matched bank/receipt pair, and an unrelated same-day same-amount purchase.
- `holdout.json`: Holdout evaluation subset (4 items) from a reserved emitter and format family.

## Schema

Each item is a JSON object with the following fields:

- `id` (`string`): Unique synthetic item identifier.
- `subject` (`string`): Synthetic email subject line.
- `body` (`string`): Synthetic plain-text email body.
- `expectedOutcome` (`string`): One of:
  - `EXPENSE_DRAFT`: Confirmed purchase or paid receipt ready to draft an expense.
  - `IGNORE`: Non-actionable or unsettled message that must not create a draft or review item (rejected purchase, preauthorization hold, unpaid due notice, merely approved pending refund without settlement, OTP, or promotion).
  - `NEEDS_REVIEW`: Ambiguous transaction requiring manual user resolution (e.g., wallet transfer with unclear direction, conflicting amounts, or conflicting currencies).
  - `CARD_PAYMENT_REVIEW`: Payment or transfer applied toward a credit card balance.
  - `REFUND_REVIEW`: Completed/credited refund requiring review.
  - `UNSUPPORTED`: Message whose transactional evidence is unavailable in email text (e.g., attachment-only evidence).
- `amount` (`string | null`): Decimal string (e.g., `"42.75"`) when a single unambiguous amount is known, or `null` when unknown or conflicting.
- `currency` (`string | null`): Currency code (e.g., `"USD"`, `"MXN"`, `"COP"`, `"EUR"`) when unambiguous, or `null` when unknown or conflicting.
- `matchGroup` (`string | null`): `null` for standalone items; when set, shares the same group key across two items describing a single underlying operation (for example, a bank alert and the corresponding merchant receipt).

## Reserved Holdout Emitter and Format Family

- **Reserved family**: **`Cooperativa Altiplano`** (`[ALTIPLANO-COOP]` compact bilingual pipe-delimited `KEY=VALUE` format), stored exclusively in `holdout.json`.
- **Usage rule**: Keep `Cooperativa Altiplano` / `[ALTIPLANO-COOP]` reserved for holdout evaluation so rules, prompts, or examples are not tuned against its phrasing or layout.
