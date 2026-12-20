package com.equio.backend.emailintake.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

public record ExpenseDraft(UUID id, BigDecimal amount, String currency, String description,
                           LocalDateTime occurredAt, Status status, Long movementId,
                           LocalDate operationDate, ReviewReason reviewReason, Long categoryId, long version,
                           BigDecimal originalAmount, String originalCurrency, BigDecimal exchangeRate,
                           String originalTimeOffset, EvidenceKind evidenceKind, BigDecimal dollarAmountHint) {
    public enum EvidenceKind { RECEIPT, BANK }
    public ExpenseDraft(UUID id, BigDecimal amount, String currency, String description,
                        LocalDateTime occurredAt, Status status, Long movementId) {
        this(id, amount, currency, description, occurredAt, status, movementId,
                occurredAt == null ? null : occurredAt.toLocalDate(), null, null, 0, null, null, null, null, null, null);
    }

    public BigDecimal comparisonAmount() {
        return amount != null ? amount : dollarAmountHint;
    }

    public enum Status { PENDING, APPROVED, DISCARDED }
    public enum ReviewReason { INCOMPLETE, AMBIGUOUS, PURPOSE_REQUIRED, REFUND, CARD_PAYMENT, UNVERIFIED_SOURCE }
}
