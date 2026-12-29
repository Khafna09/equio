package com.equio.backend.emailintake.repositories;

import com.equio.backend.emailintake.domain.ExpenseDraft;
import com.equio.backend.emailintake.domain.ExpenseDraft.Status;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.time.LocalDate;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Repository
public class ExpenseDraftRepository {
    private static final String COLUMNS = "id, amount, currency, description, occurred_at, status, movement_id, "
            + "COALESCE(operation_date, CAST(occurred_at AS date)) AS operation_date, "
            + "review_reason, category_id, version, original_amount, original_currency, exchange_rate, original_time_offset, "
            + "evidence_kind, dollar_amount_hint";
    public static final int COMPARISON_LIMIT = 50;
    private final JdbcClient jdbc;

    public ExpenseDraftRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public boolean insertIfNew(long userId, String fingerprint, ExpenseDraft draft) {
        return jdbc.sql("""
                INSERT INTO email_expense_drafts (id, user_id, delivery_fingerprint, amount, currency, description,
                    occurred_at, operation_date, review_reason, original_amount, original_currency, exchange_rate,
                    original_time_offset, evidence_kind, dollar_amount_hint)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT DO NOTHING
                """)
                .param(draft.id()).param(userId).param(fingerprint).param(draft.amount()).param(draft.currency())
                .param(draft.description()).param(draft.occurredAt()).param(draft.operationDate())
                .param(draft.reviewReason() == null ? null : draft.reviewReason().name())
                .param(draft.originalAmount()).param(draft.originalCurrency()).param(draft.exchangeRate())
                .param(draft.originalTimeOffset()).param(draft.evidenceKind() == null ? null : draft.evidenceKind().name())
                .param(draft.dollarAmountHint()).update() == 1;
    }

    // Reprocessing the same delivery may complete missing evidence, never user edits or decisions.
    public void completeUntouchedBankDraft(long userId, String fingerprint, ExpenseDraft draft) {
        jdbc.sql("""
                UPDATE email_expense_drafts SET amount = ?, currency = ?, occurred_at = ?,
                    original_time_offset = ?, evidence_kind = 'BANK', review_reason = ?, version = version + 1
                WHERE user_id = ? AND delivery_fingerprint = ? AND status = 'PENDING' AND version = 0
                  AND movement_id IS NULL AND category_id IS NULL AND review_reason = 'INCOMPLETE'
                  AND amount IS NULL AND currency IS NULL AND dollar_amount_hint IS NULL
                  AND original_amount IS NULL AND original_currency IS NULL AND exchange_rate IS NULL
                  AND description = ? AND operation_date = ?
                  AND (original_time_offset IS NULL OR original_time_offset = ?)
                  AND (occurred_at IS NULL OR occurred_at IN (?, ?, ?))
                """).param(draft.amount()).param(draft.currency()).param(draft.occurredAt())
                .param(draft.originalTimeOffset()).param(draft.reviewReason().name()).param(userId).param(fingerprint)
                .param(draft.description()).param(draft.operationDate()).param(draft.originalTimeOffset())
                .param(draft.occurredAt()).param(draft.occurredAt().minusHours(12)).param(draft.occurredAt().plusHours(12))
                .update();
    }

    public void storeReplayedHint(long userId, String fingerprint, ExpenseDraft draft) {
        jdbc.sql("""
                UPDATE email_expense_drafts SET dollar_amount_hint = ?, version = version + 1
                WHERE user_id = ? AND delivery_fingerprint = ? AND status = 'PENDING' AND evidence_kind = ?
                  AND review_reason = 'INCOMPLETE' AND amount IS NULL AND currency IS NULL AND dollar_amount_hint IS NULL
                  AND description = ? AND operation_date = ? AND occurred_at IS NOT DISTINCT FROM ?
                  AND original_time_offset IS NOT DISTINCT FROM ?
                """).param(draft.dollarAmountHint()).param(userId).param(fingerprint)
                .param(draft.evidenceKind().name())
                .param(draft.description()).param(draft.operationDate()).param(draft.occurredAt())
                .param(draft.originalTimeOffset()).update();
    }

    public List<ExpenseDraft> counterparts(long userId, ExpenseDraft draft) {
        return jdbc.sql("SELECT " + COLUMNS + """
                 FROM email_expense_drafts
                 WHERE user_id = ? AND status = 'PENDING' AND evidence_kind IS NOT NULL AND evidence_kind <> ?
                   AND operation_date = ? AND COALESCE(amount, dollar_amount_hint) = ? AND id <> ?
                 ORDER BY created_at DESC, id LIMIT ?
                """).param(userId).param(draft.evidenceKind().name()).param(draft.operationDate())
                .param(draft.comparisonAmount()).param(draft.id()).param(COMPARISON_LIMIT + 1)
                .query(ExpenseDraftRepository::map).list();
    }

    public Optional<ExpenseDraft> find(long userId, UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM email_expense_drafts WHERE user_id = ? AND id = ?")
                .param(userId).param(id).query(ExpenseDraftRepository::map).optional();
    }

    public List<ExpenseDraft> findPending(long userId, int limit) {
        return findPending(userId, limit, 0);
    }

    public List<ExpenseDraft> findPending(long userId, int limit, long offset) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM email_expense_drafts WHERE user_id = ? AND status = 'PENDING'"
                        + " ORDER BY created_at DESC, id LIMIT ? OFFSET ?")
                .param(userId).param(limit).param(offset).query(ExpenseDraftRepository::map).list();
    }

    public boolean savePending(long userId, UUID id, long version, BigDecimal amount, String currency,
                               String description, LocalDateTime time, LocalDate day, Long categoryId) {
        return jdbc.sql("""
                UPDATE email_expense_drafts
                SET amount = ?, currency = ?, description = ?, occurred_at = ?, operation_date = ?,
                    category_id = ?, version = version + 1,
                    dollar_amount_hint = CASE WHEN CAST(? AS numeric) IS NULL AND CAST(? AS varchar) IS NULL
                        THEN dollar_amount_hint ELSE NULL END
                WHERE user_id = ? AND id = ? AND status = 'PENDING' AND version = ?
                """).param(amount).param(currency).param(description).param(time).param(day).param(categoryId)
                .param(amount).param(currency)
                .param(userId).param(id).param(version).update() == 1;
    }

    public record PossibleMatch(long id, BigDecimal amount, String description, LocalDateTime date) {}

    public boolean linkPending(long userId, UUID id, long version, long movementId) {
        return jdbc.sql("""
                UPDATE email_expense_drafts SET status = 'DISCARDED', matched_movement_id = ?, version = version + 1
                WHERE user_id = ? AND id = ? AND status = 'PENDING' AND version = ?
                """).param(movementId).param(userId).param(id).param(version).update() == 1;
    }

    public boolean ownsCategory(long userId, long categoryId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM categories WHERE user_id = ? AND id = ?)")
                .param(userId).param(categoryId).query(Boolean.class).single();
    }

    public List<PossibleMatch> findPossibleMatches(long userId, BigDecimal amount, LocalDate day) {
        return jdbc.sql("""
                SELECT id, amount, description, date FROM movements
                WHERE user_id = ? AND type = 'EXPENSE' AND amount = ? AND date >= ? AND date < ?
                ORDER BY date DESC, id DESC LIMIT 10
                """).param(userId).param(amount).param(day.atStartOfDay()).param(day.plusDays(1).atStartOfDay())
                .query((row, i) -> new PossibleMatch(row.getLong("id"), row.getBigDecimal("amount"),
                        row.getString("description"), row.getObject("date", LocalDateTime.class))).list();
    }

    public boolean finishPending(long userId, UUID id, Status status, Long movementId) {
        return jdbc.sql("""
                UPDATE email_expense_drafts SET status = ?, movement_id = ?
                WHERE user_id = ? AND id = ? AND status = 'PENDING'
                """).param(status.name()).param(movementId).param(userId).param(id).update() == 1;
    }

    public Set<Long> findApprovedMovementIds(long userId, Collection<Long> movementIds) {
        if (movementIds == null || movementIds.isEmpty()) {
            return Set.of();
        }
        List<Long> uniqueIds = movementIds.stream().filter(id -> id != null && id > 0).distinct().toList();
        if (uniqueIds.isEmpty()) {
            return Set.of();
        }
        Set<Long> matched = new HashSet<>();
        int chunkSize = 500;
        for (int start = 0; start < uniqueIds.size(); start += chunkSize) {
            List<Long> chunk = new ArrayList<>(uniqueIds.subList(start, Math.min(start + chunkSize, uniqueIds.size())));
            List<Long> rows = jdbc.sql("""
                    SELECT movement_id FROM email_expense_drafts
                    WHERE user_id = :userId AND status = 'APPROVED' AND movement_id IN (:movementIds)
                    """)
                    .param("userId", userId)
                    .param("movementIds", chunk)
                    .query(Long.class)
                    .list();
            matched.addAll(rows);
        }
        return matched;
    }

    private static ExpenseDraft map(java.sql.ResultSet row, int index) throws java.sql.SQLException {
        String reason = row.getString("review_reason");
        String kind = row.getString("evidence_kind");
        return new ExpenseDraft(row.getObject("id", UUID.class), row.getBigDecimal("amount"), row.getString("currency"),
                row.getString("description"), row.getObject("occurred_at", LocalDateTime.class),
                Status.valueOf(row.getString("status")), row.getObject("movement_id", Long.class),
                row.getObject("operation_date", LocalDate.class), reason == null ? null : ExpenseDraft.ReviewReason.valueOf(reason),
                row.getObject("category_id", Long.class), row.getLong("version"), row.getBigDecimal("original_amount"),
                row.getString("original_currency"), row.getBigDecimal("exchange_rate"), row.getString("original_time_offset"),
                kind == null ? null : ExpenseDraft.EvidenceKind.valueOf(kind), row.getBigDecimal("dollar_amount_hint"));
    }
}
