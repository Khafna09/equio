package com.equio.backend.insights.repositories;

import com.equio.backend.insights.domain.RadarTypes;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Repository
public class SpendingRadarRepository {
    private final JdbcClient jdbc;

    public SpendingRadarRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // --- Scheduler Discovery Index (non-RLS pointer table: only user_id & schedule timing) ---

    public void upsertScheduleIndex(long userId, boolean active, Instant nextRunAt) {
        jdbc.sql("""
                INSERT INTO radar_schedule_index (user_id, active, next_run_at, lease_until, lease_token, attempts, updated_at)
                VALUES (?, ?, ?, NULL, NULL, 0, CURRENT_TIMESTAMP)
                ON CONFLICT (user_id) DO UPDATE SET
                    active = EXCLUDED.active,
                    next_run_at = EXCLUDED.next_run_at,
                    lease_until = NULL,
                    lease_token = NULL,
                    attempts = 0,
                    updated_at = CURRENT_TIMESTAMP
                """)
                .param(userId)
                .param(active)
                .param(toTimestamp(nextRunAt))
                .update();
    }

    public List<ScheduleClaim> claimDueUsers(Instant now, int batchSize, int leaseMinutes, List<Long> pilotUsers) {
        if (pilotUsers.isEmpty()) {
            return List.of();
        }
        UUID leaseToken = UUID.randomUUID();
        Timestamp nowTs = Timestamp.from(now);
        Timestamp leaseUntilTs = Timestamp.from(now.plusSeconds((long) leaseMinutes * 60L));
        return jdbc.sql("""
                WITH due AS (
                    SELECT user_id FROM radar_schedule_index
                    WHERE active = TRUE AND user_id IN (:pilotUsers)
                      AND next_run_at <= :now
                      AND (lease_until IS NULL OR lease_until <= :now)
                    ORDER BY next_run_at ASC, user_id ASC
                    LIMIT :batchSize
                    FOR UPDATE SKIP LOCKED
                )
                UPDATE radar_schedule_index AS idx
                SET lease_token = :token,
                    lease_until = :until,
                    attempts = LEAST(idx.attempts + 1, 10),
                    updated_at = :now
                FROM due
                WHERE idx.user_id = due.user_id
                RETURNING idx.user_id, idx.lease_token, idx.attempts
                """)
                .param("pilotUsers", pilotUsers)
                .param("now", nowTs)
                .param("batchSize", batchSize)
                .param("token", leaseToken)
                .param("until", leaseUntilTs)
                .query((rs, i) -> new ScheduleClaim(
                        rs.getLong(1),
                        rs.getObject(2, UUID.class),
                        rs.getInt(3)))
                .list();
    }

    public boolean holdsActiveLease(long userId, UUID leaseToken, Instant now) {
        Long count = jdbc.sql("""
                SELECT count(*) FROM radar_schedule_index
                WHERE user_id = ? AND active = TRUE AND lease_token = ? AND lease_until > ?
                """)
                .param(userId)
                .param(leaseToken)
                .param(Timestamp.from(now))
                .query(Long.class)
                .single();
        return count != null && count == 1L;
    }

    public void completeScheduleRun(long userId, UUID leaseToken, boolean stillActive, Instant nextRunAt, Instant now) {
        jdbc.sql("""
                UPDATE radar_schedule_index
                SET active = ?,
                    next_run_at = ?,
                    lease_token = NULL,
                    lease_until = NULL,
                    attempts = 0,
                    updated_at = ?
                WHERE user_id = ? AND lease_token = ?
                """)
                .param(stillActive)
                .param(toTimestamp(nextRunAt))
                .param(Timestamp.from(now))
                .param(userId)
                .param(leaseToken)
                .update();
    }

    public void rescheduleRetry(long userId, UUID leaseToken, Instant retryAt, Instant now) {
        jdbc.sql("""
                UPDATE radar_schedule_index
                SET next_run_at = ?,
                    lease_token = NULL,
                    lease_until = NULL,
                    updated_at = ?
                WHERE user_id = ? AND lease_token = ?
                """)
                .param(Timestamp.from(retryAt))
                .param(Timestamp.from(now))
                .param(userId)
                .param(leaseToken)
                .update();
    }

    // --- Preferences (FORCE RLS) ---

    public Optional<PreferencesRow> findPreferences(long userId) {
        return jdbc.sql("""
                SELECT user_id, frequency, timezone, anchor_date, max_amount, max_amount_currency,
                       jev_consent_enabled, jev_consent_updated_at, next_run_at, next_logical_date,
                       last_evaluated_at, version
                FROM radar_preferences
                WHERE user_id = ?
                """)
                .param(userId)
                .query(SpendingRadarRepository::mapPreferences)
                .optional();
    }

    public PreferencesRow insertPreferences(PreferencesRow row, Instant now) {
        jdbc.sql("""
                INSERT INTO radar_preferences (
                    user_id, frequency, timezone, anchor_date, max_amount, max_amount_currency,
                    jev_consent_enabled, jev_consent_updated_at, next_run_at, next_logical_date,
                    last_evaluated_at, version, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0, ?, ?)
                """)
                .param(row.userId())
                .param(row.frequency().name())
                .param(row.timezone())
                .param(row.anchorDate())
                .param(row.maxAmount())
                .param(row.maxAmountCurrency())
                .param(row.jevConsentEnabled())
                .param(toTimestamp(row.jevConsentUpdatedAt()))
                .param(toTimestamp(row.nextRunAt()))
                .param(row.nextLogicalDate())
                .param(toTimestamp(row.lastEvaluatedAt()))
                .param(Timestamp.from(now))
                .param(Timestamp.from(now))
                .update();
        return findPreferences(row.userId()).orElseThrow();
    }

    public boolean updatePreferencesOptimistic(PreferencesRow row, long expectedVersion, Instant now) {
        return jdbc.sql("""
                UPDATE radar_preferences
                SET frequency = ?,
                    timezone = ?,
                    anchor_date = ?,
                    max_amount = ?,
                    max_amount_currency = ?,
                    jev_consent_enabled = ?,
                    jev_consent_updated_at = ?,
                    next_run_at = ?,
                    next_logical_date = ?,
                    last_evaluated_at = ?,
                    version = version + 1,
                    updated_at = ?
                WHERE user_id = ? AND version = ?
                """)
                .param(row.frequency().name())
                .param(row.timezone())
                .param(row.anchorDate())
                .param(row.maxAmount())
                .param(row.maxAmountCurrency())
                .param(row.jevConsentEnabled())
                .param(toTimestamp(row.jevConsentUpdatedAt()))
                .param(toTimestamp(row.nextRunAt()))
                .param(row.nextLogicalDate())
                .param(toTimestamp(row.lastEvaluatedAt()))
                .param(Timestamp.from(now))
                .param(row.userId())
                .param(expectedVersion)
                .update() == 1;
    }

    public void advancePreferencesSchedule(long userId, LocalDate nextLogicalDate, Instant nextRunAt, Instant evaluatedAt) {
        jdbc.sql("""
                UPDATE radar_preferences
                SET next_logical_date = ?,
                    next_run_at = ?,
                    last_evaluated_at = ?,
                    updated_at = ?
                WHERE user_id = ?
                """)
                .param(nextLogicalDate)
                .param(toTimestamp(nextRunAt))
                .param(Timestamp.from(evaluatedAt))
                .param(Timestamp.from(evaluatedAt))
                .param(userId)
                .update();
    }

    // --- Pattern States (FORCE RLS) ---

    public List<PatternStateRow> findAllPatternStates(long userId) {
        return jdbc.sql("""
                SELECT user_id, pattern_id, evidence_type, category_id, display_label,
                       muted, muted_at, necessary, necessary_at,
                       last_notified_period, last_notified_subtotal, last_notified_currency,
                       last_notified_limit, last_notified_max_date, version, updated_at
                FROM radar_pattern_states
                WHERE user_id = ?
                ORDER BY updated_at DESC, pattern_id ASC
                """)
                .param(userId)
                .query(SpendingRadarRepository::mapPatternState)
                .list();
    }

    public Optional<PatternStateRow> findPatternState(long userId, String patternId) {
        return jdbc.sql("""
                SELECT user_id, pattern_id, evidence_type, category_id, display_label,
                       muted, muted_at, necessary, necessary_at,
                       last_notified_period, last_notified_subtotal, last_notified_currency,
                       last_notified_limit, last_notified_max_date, version, updated_at
                FROM radar_pattern_states
                WHERE user_id = ? AND pattern_id = ?
                """)
                .param(userId)
                .param(patternId)
                .query(SpendingRadarRepository::mapPatternState)
                .optional();
    }

    public void upsertPatternBaseline(
            long userId,
            String patternId,
            RadarTypes.EvidenceType evidenceType,
            Long categoryId,
            String displayLabel,
            LocalDate period,
            BigDecimal subtotal,
            String currency,
            BigDecimal limitAmount,
            LocalDate maxIncludedDate,
            Instant now
    ) {
        jdbc.sql("""
                INSERT INTO radar_pattern_states (
                    user_id, pattern_id, evidence_type, category_id, display_label,
                    last_notified_period, last_notified_subtotal, last_notified_currency,
                    last_notified_limit, last_notified_max_date, version, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0, ?)
                ON CONFLICT (user_id, pattern_id) DO UPDATE SET
                    evidence_type = EXCLUDED.evidence_type,
                    category_id = EXCLUDED.category_id,
                    display_label = EXCLUDED.display_label,
                    last_notified_period = EXCLUDED.last_notified_period,
                    last_notified_subtotal = EXCLUDED.last_notified_subtotal,
                    last_notified_currency = EXCLUDED.last_notified_currency,
                    last_notified_limit = EXCLUDED.last_notified_limit,
                    last_notified_max_date = EXCLUDED.last_notified_max_date,
                    version = radar_pattern_states.version + 1,
                    updated_at = EXCLUDED.updated_at
                """)
                .param(userId)
                .param(patternId)
                .param(evidenceType.name())
                .param(categoryId)
                .param(displayLabel)
                .param(period)
                .param(subtotal)
                .param(currency)
                .param(limitAmount)
                .param(maxIncludedDate)
                .param(Timestamp.from(now))
                .update();
    }

    public boolean updateMuted(long userId, String patternId, boolean muted, Long expectedVersion, Instant now) {
        Timestamp ts = Timestamp.from(now);
        Timestamp mutedAt = muted ? ts : null;
        if (expectedVersion != null) {
            return jdbc.sql("""
                    UPDATE radar_pattern_states
                    SET muted = ?, muted_at = ?, version = version + 1, updated_at = ?
                    WHERE user_id = ? AND pattern_id = ? AND version = ?
                    """)
                    .param(muted).param(mutedAt).param(ts)
                    .param(userId).param(patternId).param(expectedVersion)
                    .update() == 1;
        }
        return jdbc.sql("""
                UPDATE radar_pattern_states
                SET muted = ?, muted_at = ?, version = version + 1, updated_at = ?
                WHERE user_id = ? AND pattern_id = ?
                """)
                .param(muted).param(mutedAt).param(ts)
                .param(userId).param(patternId)
                .update() == 1;
    }

    public boolean updateNecessary(long userId, String patternId, boolean necessary, Long expectedVersion, Instant now) {
        Timestamp ts = Timestamp.from(now);
        Timestamp necessaryAt = necessary ? ts : null;
        if (expectedVersion != null) {
            return jdbc.sql("""
                    UPDATE radar_pattern_states
                    SET necessary = ?, necessary_at = ?, version = version + 1, updated_at = ?
                    WHERE user_id = ? AND pattern_id = ? AND version = ?
                    """)
                    .param(necessary).param(necessaryAt).param(ts)
                    .param(userId).param(patternId).param(expectedVersion)
                    .update() == 1;
        }
        return jdbc.sql("""
                UPDATE radar_pattern_states
                SET necessary = ?, necessary_at = ?, version = version + 1, updated_at = ?
                WHERE user_id = ? AND pattern_id = ?
                """)
                .param(necessary).param(necessaryAt).param(ts)
                .param(userId).param(patternId)
                .update() == 1;
    }

    public void clearPatternDisplayLabel(long userId, String patternId, Instant now) {
        jdbc.sql("""
                UPDATE radar_pattern_states
                SET display_label = NULL, updated_at = ?
                WHERE user_id = ? AND pattern_id = ?
                """)
                .param(Timestamp.from(now))
                .param(userId)
                .param(patternId)
                .update();
    }

    // --- Exclusions (FORCE RLS, SELECT/INSERT/DELETE only) ---

    public List<ExclusionRow> findExclusions(long userId) {
        return jdbc.sql("""
                SELECT user_id, pattern_id, member_id, scope, movement_id, display_label, created_at
                FROM radar_pattern_exclusions
                WHERE user_id = ?
                ORDER BY created_at DESC, pattern_id ASC, member_id ASC
                """)
                .param(userId)
                .query((rs, i) -> new ExclusionRow(
                        rs.getLong("user_id"),
                        rs.getString("pattern_id"),
                        rs.getString("member_id"),
                        RadarTypes.ExclusionScope.valueOf(rs.getString("scope")),
                        rs.getObject("movement_id", Long.class),
                        rs.getString("display_label"),
                        rs.getTimestamp("created_at").toInstant()))
                .list();
    }

    public void insertExclusionIdempotent(
            long userId,
            String patternId,
            String memberId,
            RadarTypes.ExclusionScope scope,
            Long movementId,
            String displayLabel,
            Instant now
    ) {
        jdbc.sql("""
                INSERT INTO radar_pattern_exclusions (
                    user_id, pattern_id, member_id, scope, movement_id, display_label, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (user_id, pattern_id, member_id) DO NOTHING
                """)
                .param(userId)
                .param(patternId)
                .param(memberId)
                .param(scope.name())
                .param(movementId)
                .param(displayLabel)
                .param(Timestamp.from(now))
                .update();
    }

    public boolean deleteExclusion(long userId, String patternId, String memberId) {
        return jdbc.sql("""
                DELETE FROM radar_pattern_exclusions
                WHERE user_id = ? AND pattern_id = ? AND member_id = ?
                """)
                .param(userId)
                .param(patternId)
                .param(memberId)
                .update() > 0;
    }

    // --- Semantic Decision Cache (FORCE RLS) ---

    public Map<String, CachedSemanticDecision> findAllActiveSemanticDecisions(long userId, Instant now) {
        List<CachedSemanticDecision> rows = jdbc.sql("""
                SELECT decision_fingerprint, normalizer_version, model_name, prompt_version,
                       decision, accepted_for_merge, shadow_only, expires_at, chosen_probability, runner_up_probability, confidence
                FROM radar_semantic_decisions
                WHERE user_id = ? AND expires_at > ? AND confidence IS NOT NULL
                """)
                .param(userId)
                .param(Timestamp.from(now))
                .query((rs, i) -> new CachedSemanticDecision(
                        rs.getString("decision_fingerprint"),
                        rs.getString("normalizer_version"),
                        rs.getString("model_name"),
                        rs.getString("prompt_version"),
                        RadarTypes.SemanticLabel.valueOf(rs.getString("decision")),
                        rs.getDouble("chosen_probability"),
                        rs.getDouble("runner_up_probability"),
                        rs.getDouble("confidence"),
                        rs.getBoolean("accepted_for_merge"),
                        rs.getBoolean("shadow_only"),
                        rs.getTimestamp("expires_at").toInstant()))
                .list();
        Map<String, CachedSemanticDecision> map = new HashMap<>();
        for (CachedSemanticDecision d : rows) {
            map.put(d.fingerprint(), d);
        }
        return map;
    }

    public void upsertSemanticDecision(
            long userId,
            String fingerprint,
            String normalizerVersion,
            String modelName,
            String promptVersion,
            RadarTypes.SemanticLabel decision,
            double chosenProbability,
            double runnerUpProbability,
            double confidence,
            boolean acceptedForMerge,
            boolean shadowOnly,
            Instant expiresAt,
            Instant now
    ) {
        jdbc.sql("""
                INSERT INTO radar_semantic_decisions (
                    user_id, decision_fingerprint, normalizer_version, model_name, prompt_version,
                    decision, chosen_probability, runner_up_probability, confidence,
                    accepted_for_merge, shadow_only, expires_at, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (user_id, decision_fingerprint) DO UPDATE SET
                    normalizer_version = EXCLUDED.normalizer_version,
                    model_name = EXCLUDED.model_name,
                    prompt_version = EXCLUDED.prompt_version,
                    decision = EXCLUDED.decision,
                    chosen_probability = EXCLUDED.chosen_probability,
                    runner_up_probability = EXCLUDED.runner_up_probability,
                    confidence = EXCLUDED.confidence,
                    accepted_for_merge = EXCLUDED.accepted_for_merge,
                    shadow_only = EXCLUDED.shadow_only,
                    expires_at = EXCLUDED.expires_at,
                    created_at = EXCLUDED.created_at
                """)
                .param(userId)
                .param(fingerprint)
                .param(normalizerVersion)
                .param(modelName)
                .param(promptVersion)
                .param(decision.name())
                .param(chosenProbability)
                .param(runnerUpProbability)
                .param(confidence)
                .param(acceptedForMerge)
                .param(shadowOnly)
                .param(Timestamp.from(expiresAt))
                .param(Timestamp.from(now))
                .update();
    }

    public void clearUserSemanticDecisions(long userId) {
        jdbc.sql("DELETE FROM radar_semantic_decisions WHERE user_id = ?")
                .param(userId)
                .update();
    }

    // --- Evaluations & Notifications (FORCE RLS) ---

    public boolean insertEvaluationIfNew(
            UUID evaluationId,
            long userId,
            LocalDate logicalPeriodDate,
            LocalDate windowStart,
            LocalDate windowEnd,
            RadarTypes.EvaluationOutcome outcome,
            String discardReason,
            int rowsAnalyzed,
            int tokensEstimated,
            Integer tokensBilled,
            String dataFingerprint,
            Instant now
    ) {
        return jdbc.sql("""
                INSERT INTO radar_evaluations (
                    id, user_id, logical_period_date, window_start, window_end, outcome,
                    discard_reason, rows_analyzed, tokens_estimated, tokens_billed, data_fingerprint, evaluated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (user_id, logical_period_date) DO NOTHING
                """)
                .param(evaluationId)
                .param(userId)
                .param(logicalPeriodDate)
                .param(windowStart)
                .param(windowEnd)
                .param(outcome.name())
                .param(discardReason)
                .param(rowsAnalyzed)
                .param(tokensEstimated)
                .param(tokensBilled)
                .param(dataFingerprint)
                .param(Timestamp.from(now))
                .update() == 1;
    }

    public boolean insertNotificationIfNew(
            UUID notificationId,
            UUID evaluationId,
            long userId,
            LocalDate logicalPeriodDate,
            RadarTypes.AnalyzedGroup group,
            int rank,
            Instant now
    ) {
        int inserted = jdbc.sql("""
                INSERT INTO radar_notifications (
                    id, user_id, evaluation_id, logical_period_date, pattern_id, evidence_type, category_id,
                    window_start, window_end, currency, limit_amount, limit_source,
                    included_count, included_subtotal, total_count, total_amount, distinct_dates, span_days,
                    comparison_delta, comparison_previous_subtotal, comparison_period_start, comparison_period_end,
                    annual_scenario, analysis_version, alert_rank, status, version, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'ACTIVE', 0, ?, ?)
                ON CONFLICT (user_id, logical_period_date, pattern_id) DO NOTHING
                """)
                .param(notificationId)
                .param(userId)
                .param(evaluationId)
                .param(logicalPeriodDate)
                .param(group.patternId())
                .param(group.evidenceType().name())
                .param(group.categoryId())
                .param(group.window().block0Start())
                .param(group.window().windowEnd())
                .param(group.currency())
                .param(group.limitAmount())
                .param(group.limitSource().name())
                .param(group.includedCount())
                .param(group.includedSubtotal())
                .param(group.totalCount())
                .param(group.totalAmount())
                .param(group.distinctDates())
                .param(group.spanDays())
                .param(group.comparisonDelta())
                .param(group.comparisonPreviousSubtotal())
                .param(group.comparisonPreviousSubtotal() != null ? group.window().block1Start() : null)
                .param(group.comparisonPreviousSubtotal() != null ? group.window().block1End() : null)
                .param(group.annualScenario())
                .param(RadarTypes.ANALYSIS_VERSION)
                .param(rank)
                .param(Timestamp.from(now))
                .param(Timestamp.from(now))
                .update();
        if (inserted != 1) {
            return false;
        }
        for (RadarTypes.AnalyzedItem item : group.block0Items()) {
            jdbc.sql("""
                    INSERT INTO radar_notification_items (
                        notification_id, user_id, movement_id, member_id, included, reason, movement_date, movement_amount
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT (notification_id, movement_id) DO NOTHING
                    """)
                    .param(notificationId)
                    .param(userId)
                    .param(item.movementId())
                    .param(item.memberId())
                    .param(item.included())
                    .param(item.reason().name())
                    .param(Timestamp.valueOf(item.date()))
                    .param(item.amount())
                    .update();
        }
        return true;
    }

    public List<NotificationRow> findNotificationsPage(long userId, Instant beforeCreatedAt, UUID beforeId, int limit) {
        if (beforeCreatedAt == null || beforeId == null) {
            return jdbc.sql("""
                    SELECT id, user_id, logical_period_date, pattern_id, evidence_type, category_id,
                           window_start, window_end, currency, limit_amount, limit_source,
                           included_count, included_subtotal, total_count, total_amount, distinct_dates, span_days,
                           comparison_delta, comparison_previous_subtotal, comparison_period_start, comparison_period_end,
                           annual_scenario, status, read_at, version, created_at
                    FROM radar_notifications
                    WHERE user_id = ? AND status <> 'WITHDRAWN'
                    ORDER BY created_at DESC, alert_rank, id DESC
                    LIMIT ?
                    """)
                    .param(userId)
                    .param(limit)
                    .query(SpendingRadarRepository::mapNotification)
                    .list();
        }
        Timestamp cursorTs = Timestamp.from(beforeCreatedAt);
        return jdbc.sql("""
                SELECT id, user_id, logical_period_date, pattern_id, evidence_type, category_id,
                       window_start, window_end, currency, limit_amount, limit_source,
                       included_count, included_subtotal, total_count, total_amount, distinct_dates, span_days,
                       comparison_delta, comparison_previous_subtotal, comparison_period_start, comparison_period_end,
                       annual_scenario, status, read_at, version, created_at
                FROM radar_notifications
                WHERE user_id = ? AND status <> 'WITHDRAWN'
                  AND (created_at < ? OR (created_at = ? AND (-alert_rank, id) <
                      (COALESCE((SELECT -n.alert_rank FROM radar_notifications n WHERE n.id = ? AND n.user_id = ?), -1), ?)))
                ORDER BY created_at DESC, alert_rank, id DESC
                LIMIT ?
                """)
                .param(userId)
                .param(cursorTs)
                .param(cursorTs)
                .param(beforeId)
                .param(userId)
                .param(beforeId)
                .param(limit)
                .query(SpendingRadarRepository::mapNotification)
                .list();
    }

    public long countUnreadNotifications(long userId) {
        Long count = jdbc.sql("""
                SELECT count(*) FROM radar_notifications
                WHERE user_id = ? AND status <> 'WITHDRAWN' AND read_at IS NULL
                """)
                .param(userId)
                .query(Long.class)
                .single();
        return count != null ? count : 0L;
    }

    public Optional<NotificationRow> findNotificationById(long userId, UUID notificationId) {
        return jdbc.sql("""
                SELECT id, user_id, logical_period_date, pattern_id, evidence_type, category_id,
                       window_start, window_end, currency, limit_amount, limit_source,
                       included_count, included_subtotal, total_count, total_amount, distinct_dates, span_days,
                       comparison_delta, comparison_previous_subtotal, comparison_period_start, comparison_period_end,
                       annual_scenario, status, read_at, version, created_at
                FROM radar_notifications
                WHERE user_id = ? AND id = ?
                """)
                .param(userId)
                .param(notificationId)
                .query(SpendingRadarRepository::mapNotification)
                .optional();
    }

    public List<NotificationItemRow> findNotificationItemsPage(long userId, UUID notificationId, int offset, int limit) {
        return jdbc.sql("""
                SELECT notification_id, movement_id, member_id, included, reason, movement_date, movement_amount
                FROM radar_notification_items
                WHERE user_id = ? AND notification_id = ?
                ORDER BY movement_date DESC, movement_id DESC
                LIMIT ? OFFSET ?
                """)
                .param(userId)
                .param(notificationId)
                .param(limit)
                .param(offset)
                .query(SpendingRadarRepository::mapNotificationItem)
                .list();
    }

    public List<NotificationItemRow> findAllNotificationItems(long userId, UUID notificationId) {
        return jdbc.sql("""
                SELECT notification_id, movement_id, member_id, included, reason, movement_date, movement_amount
                FROM radar_notification_items
                WHERE user_id = ? AND notification_id = ?
                ORDER BY movement_date DESC, movement_id DESC
                """)
                .param(userId)
                .param(notificationId)
                .query(SpendingRadarRepository::mapNotificationItem)
                .list();
    }

    public List<NotificationItemRow> findNotificationItemsByNotifications(long userId, Collection<UUID> notificationIds) {
        if (notificationIds == null || notificationIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                SELECT notification_id, movement_id, member_id, included, reason, movement_date, movement_amount
                FROM radar_notification_items
                WHERE user_id = :userId AND notification_id IN (:ids)
                ORDER BY movement_date DESC, movement_id DESC
                """)
                .param("userId", userId)
                .param("ids", notificationIds.stream().distinct().toList())
                .query(SpendingRadarRepository::mapNotificationItem)
                .list();
    }

    public Optional<Instant> markNotificationReadIdempotent(long userId, UUID notificationId, Instant now) {
        jdbc.sql("""
                UPDATE radar_notifications
                SET read_at = ?, updated_at = ?
                WHERE user_id = ? AND id = ? AND read_at IS NULL
                """)
                .param(Timestamp.from(now))
                .param(Timestamp.from(now))
                .param(userId)
                .param(notificationId)
                .update();
        return jdbc.sql("SELECT read_at FROM radar_notifications WHERE user_id = ? AND id = ?")
                .param(userId)
                .param(notificationId)
                .query((rs, i) -> rs.getTimestamp(1).toInstant())
                .optional();
    }

    public void withdrawNotificationsByPattern(long userId, String patternId, Instant now) {
        jdbc.sql("""
                UPDATE radar_notifications
                SET status = 'WITHDRAWN', version = version + 1, updated_at = ?
                WHERE user_id = ? AND pattern_id = ? AND status <> 'WITHDRAWN'
                """)
                .param(Timestamp.from(now))
                .param(userId)
                .param(patternId)
                .update();
    }

    public List<UUID> findNotificationsReferencingMovement(long userId, long movementId) {
        return jdbc.sql("""
                SELECT DISTINCT n.id
                FROM radar_notifications n
                JOIN radar_notification_items i ON i.notification_id = n.id AND i.user_id = n.user_id
                WHERE n.user_id = ? AND i.movement_id = ? AND n.status <> 'WITHDRAWN'
                """)
                .param(userId)
                .param(movementId)
                .query(UUID.class)
                .list();
    }

    public List<UUID> findActiveNotificationsByPattern(long userId, String patternId) {
        return jdbc.sql("""
                SELECT id FROM radar_notifications
                WHERE user_id = ? AND pattern_id = ? AND status <> 'WITHDRAWN'
                """)
                .param(userId)
                .param(patternId)
                .query(UUID.class)
                .list();
    }

    public boolean patternHasActiveMember(long userId, String patternId, String memberId, Long movementId) {
        Long count;
        if (movementId != null) {
            count = jdbc.sql("""
                    SELECT count(*) FROM radar_notifications n
                    JOIN radar_notification_items i ON i.notification_id = n.id AND i.user_id = n.user_id
                    WHERE n.user_id = ? AND n.pattern_id = ? AND i.movement_id = ?
                    """)
                    .param(userId).param(patternId).param(movementId)
                    .query(Long.class).single();
        } else {
            count = jdbc.sql("""
                    SELECT count(*) FROM radar_notifications n
                    JOIN radar_notification_items i ON i.notification_id = n.id AND i.user_id = n.user_id
                    WHERE n.user_id = ? AND n.pattern_id = ? AND i.member_id = ?
                    """)
                    .param(userId).param(patternId).param(memberId)
                    .query(Long.class).single();
        }
        return count != null && count > 0L;
    }

    public void updateNotificationItemInclusion(
            long userId,
            UUID notificationId,
            long movementId,
            boolean included,
            RadarTypes.ItemInclusionReason reason,
            LocalDateTime date,
            BigDecimal amount
    ) {
        jdbc.sql("""
                UPDATE radar_notification_items
                SET included = ?, reason = ?, movement_date = ?, movement_amount = ?
                WHERE user_id = ? AND notification_id = ? AND movement_id = ?
                """)
                .param(included)
                .param(reason.name())
                .param(Timestamp.valueOf(date))
                .param(amount)
                .param(userId)
                .param(notificationId)
                .param(movementId)
                .update();
    }

    public void deleteNotificationItem(long userId, UUID notificationId, long movementId) {
        jdbc.sql("""
                DELETE FROM radar_notification_items
                WHERE user_id = ? AND notification_id = ? AND movement_id = ?
                """)
                .param(userId)
                .param(notificationId)
                .param(movementId)
                .update();
    }

    public void updateNotificationAccounting(
            long userId,
            UUID notificationId,
            int includedCount,
            BigDecimal includedSubtotal,
            int totalCount,
            BigDecimal totalAmount,
            int distinctDates,
            int spanDays,
            RadarTypes.NotificationStatus status,
            Instant now
    ) {
        jdbc.sql("""
                UPDATE radar_notifications
                SET included_count = ?,
                    included_subtotal = ?,
                    total_count = ?,
                    total_amount = ?,
                    distinct_dates = ?,
                    span_days = ?,
                    comparison_delta = NULL,
                    comparison_previous_subtotal = NULL,
                    annual_scenario = NULL,
                    status = ?,
                    version = version + 1,
                    updated_at = ?
                WHERE user_id = ? AND id = ?
                """)
                .param(includedCount)
                .param(includedSubtotal)
                .param(totalCount)
                .param(totalAmount)
                .param(distinctDates)
                .param(spanDays)
                .param(status.name())
                .param(Timestamp.from(now))
                .param(userId)
                .param(notificationId)
                .update();
    }

    // --- Concurrent-safe Token Quota Reservation ---

    public boolean tryReserveTokens(
            long userId,
            String usageMonth,
            int estimatedTokens,
            long userMonthlyBudget,
            long globalMonthlyBudget,
            Instant now
    ) {
        if (estimatedTokens <= 0) {
            return true;
        }
        Timestamp ts = Timestamp.from(now);
        jdbc.sql("""
                INSERT INTO radar_user_quota (user_id, usage_month, reserved_tokens, billed_tokens, updated_at)
                VALUES (?, ?, 0, NULL, ?)
                ON CONFLICT (user_id, usage_month) DO NOTHING
                """).param(userId).param(usageMonth).param(ts).update();
        jdbc.sql("""
                INSERT INTO radar_global_quota (usage_month, reserved_tokens, billed_tokens, updated_at)
                VALUES (?, 0, NULL, ?)
                ON CONFLICT (usage_month) DO NOTHING
                """).param(usageMonth).param(ts).update();

        int userUpdated = jdbc.sql("""
                UPDATE radar_user_quota
                SET reserved_tokens = GREATEST(reserved_tokens, COALESCE(billed_tokens, 0)) + ?, updated_at = ?
                WHERE user_id = ? AND usage_month = ? AND (GREATEST(reserved_tokens, COALESCE(billed_tokens, 0)) + ?) <= ?
                """)
                .param(estimatedTokens).param(ts)
                .param(userId).param(usageMonth)
                .param(estimatedTokens).param(userMonthlyBudget)
                .update();
        if (userUpdated != 1) {
            return false;
        }

        int globalUpdated = jdbc.sql("""
                UPDATE radar_global_quota
                SET reserved_tokens = GREATEST(reserved_tokens, COALESCE(billed_tokens, 0)) + ?, updated_at = ?
                WHERE usage_month = ? AND (GREATEST(reserved_tokens, COALESCE(billed_tokens, 0)) + ?) <= ?
                """)
                .param(estimatedTokens).param(ts)
                .param(usageMonth)
                .param(estimatedTokens).param(globalMonthlyBudget)
                .update();
        if (globalUpdated != 1) {
            // Roll back user reservation within current TX
            jdbc.sql("""
                    UPDATE radar_user_quota
                    SET reserved_tokens = GREATEST(reserved_tokens - ?, 0), updated_at = ?
                    WHERE user_id = ? AND usage_month = ?
                    """)
                    .param(estimatedTokens).param(ts).param(userId).param(usageMonth).update();
            return false;
        }
        return true;
    }

    public void recordBilledTokens(long userId, String usageMonth, int billedTokens, int reserved, Instant now) {
        if (billedTokens <= 0) {
            return;
        }
        // Account for this batch only: other reservations may still be in flight.
        int overage = Math.max(0, billedTokens - reserved);
        Timestamp ts = Timestamp.from(now);
        jdbc.sql("""
                UPDATE radar_user_quota
                SET billed_tokens = COALESCE(billed_tokens, 0) + ?, reserved_tokens = reserved_tokens + ?, updated_at = ?
                WHERE user_id = ? AND usage_month = ?
                """).param(billedTokens).param(overage).param(ts).param(userId).param(usageMonth).update();
        jdbc.sql("""
                UPDATE radar_global_quota
                SET billed_tokens = COALESCE(billed_tokens, 0) + ?, reserved_tokens = reserved_tokens + ?, updated_at = ?
                WHERE usage_month = ?
                """).param(billedTokens).param(overage).param(ts).param(usageMonth).update();
    }

    // --- Row mappers ---

    private static PreferencesRow mapPreferences(ResultSet rs, int index) throws SQLException {
        return new PreferencesRow(
                rs.getLong("user_id"),
                RadarTypes.RadarFrequency.valueOf(rs.getString("frequency")),
                rs.getString("timezone"),
                rs.getObject("anchor_date", LocalDate.class),
                rs.getBigDecimal("max_amount"),
                rs.getString("max_amount_currency"),
                rs.getBoolean("jev_consent_enabled"),
                toInstant(rs.getTimestamp("jev_consent_updated_at")),
                toInstant(rs.getTimestamp("next_run_at")),
                rs.getObject("next_logical_date", LocalDate.class),
                toInstant(rs.getTimestamp("last_evaluated_at")),
                rs.getLong("version")
        );
    }

    private static PatternStateRow mapPatternState(ResultSet rs, int index) throws SQLException {
        return new PatternStateRow(
                rs.getLong("user_id"),
                rs.getString("pattern_id"),
                RadarTypes.EvidenceType.valueOf(rs.getString("evidence_type")),
                rs.getObject("category_id", Long.class),
                rs.getString("display_label"),
                rs.getBoolean("muted"),
                toInstant(rs.getTimestamp("muted_at")),
                rs.getBoolean("necessary"),
                toInstant(rs.getTimestamp("necessary_at")),
                rs.getObject("last_notified_period", LocalDate.class),
                rs.getBigDecimal("last_notified_subtotal"),
                rs.getString("last_notified_currency"),
                rs.getBigDecimal("last_notified_limit"),
                rs.getObject("last_notified_max_date", LocalDate.class),
                rs.getLong("version"),
                toInstant(rs.getTimestamp("updated_at"))
        );
    }

    private static NotificationRow mapNotification(ResultSet rs, int index) throws SQLException {
        return new NotificationRow(
                rs.getObject("id", UUID.class),
                rs.getLong("user_id"),
                rs.getObject("logical_period_date", LocalDate.class),
                rs.getString("pattern_id"),
                RadarTypes.EvidenceType.valueOf(rs.getString("evidence_type")),
                rs.getObject("category_id", Long.class),
                rs.getObject("window_start", LocalDate.class),
                rs.getObject("window_end", LocalDate.class),
                rs.getString("currency"),
                rs.getBigDecimal("limit_amount"),
                RadarTypes.LimitSource.valueOf(rs.getString("limit_source")),
                rs.getInt("included_count"),
                rs.getBigDecimal("included_subtotal"),
                rs.getInt("total_count"),
                rs.getBigDecimal("total_amount"),
                rs.getInt("distinct_dates"),
                rs.getInt("span_days"),
                rs.getBigDecimal("comparison_delta"),
                rs.getBigDecimal("comparison_previous_subtotal"),
                rs.getObject("comparison_period_start", LocalDate.class),
                rs.getObject("comparison_period_end", LocalDate.class),
                rs.getBigDecimal("annual_scenario"),
                RadarTypes.NotificationStatus.valueOf(rs.getString("status")),
                toInstant(rs.getTimestamp("read_at")),
                rs.getLong("version"),
                toInstant(rs.getTimestamp("created_at"))
        );
    }

    private static NotificationItemRow mapNotificationItem(ResultSet rs, int index) throws SQLException {
        return new NotificationItemRow(
                rs.getObject("notification_id", UUID.class),
                rs.getLong("movement_id"),
                rs.getString("member_id"),
                rs.getBoolean("included"),
                RadarTypes.ItemInclusionReason.valueOf(rs.getString("reason")),
                rs.getTimestamp("movement_date").toLocalDateTime(),
                rs.getBigDecimal("movement_amount")
        );
    }

    private static Timestamp toTimestamp(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private static Instant toInstant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }

    public record ScheduleClaim(long userId, UUID leaseToken, int attempt) {
    }

    public record PreferencesRow(
            long userId,
            RadarTypes.RadarFrequency frequency,
            String timezone,
            LocalDate anchorDate,
            BigDecimal maxAmount,
            String maxAmountCurrency,
            boolean jevConsentEnabled,
            Instant jevConsentUpdatedAt,
            Instant nextRunAt,
            LocalDate nextLogicalDate,
            Instant lastEvaluatedAt,
            long version
    ) {
    }

    public record PatternStateRow(
            long userId,
            String patternId,
            RadarTypes.EvidenceType evidenceType,
            Long categoryId,
            String displayLabel,
            boolean muted,
            Instant mutedAt,
            boolean necessary,
            Instant necessaryAt,
            LocalDate lastNotifiedPeriod,
            BigDecimal lastNotifiedSubtotal,
            String lastNotifiedCurrency,
            BigDecimal lastNotifiedLimit,
            LocalDate lastNotifiedMaxDate,
            long version,
            Instant updatedAt
    ) {
        public RadarTypes.PatternPreferenceSnapshot toDomainSnapshot() {
            return new RadarTypes.PatternPreferenceSnapshot(
                    patternId, evidenceType, categoryId, displayLabel, muted, necessary,
                    lastNotifiedPeriod, lastNotifiedSubtotal, lastNotifiedCurrency,
                    lastNotifiedLimit, lastNotifiedMaxDate);
        }
    }

    public record ExclusionRow(
            long userId,
            String patternId,
            String memberId,
            RadarTypes.ExclusionScope scope,
            Long movementId,
            String displayLabel,
            Instant createdAt
    ) {
        public RadarTypes.UserExclusion toDomain() {
            return new RadarTypes.UserExclusion(patternId, memberId, scope, movementId);
        }
    }

    public record CachedSemanticDecision(
            String fingerprint,
            String normalizerVersion,
            String modelName,
            String promptVersion,
            RadarTypes.SemanticLabel decision,
            double chosenProbability,
            double runnerUpProbability,
            double confidence,
            boolean acceptedForMerge,
            boolean shadowOnly,
            Instant expiresAt
    ) {
    }

    public record NotificationRow(
            UUID id,
            long userId,
            LocalDate logicalPeriodDate,
            String patternId,
            RadarTypes.EvidenceType evidenceType,
            Long categoryId,
            LocalDate windowStart,
            LocalDate windowEnd,
            String currency,
            BigDecimal limitAmount,
            RadarTypes.LimitSource limitSource,
            int includedCount,
            BigDecimal includedSubtotal,
            int totalCount,
            BigDecimal totalAmount,
            int distinctDates,
            int spanDays,
            BigDecimal comparisonDelta,
            BigDecimal comparisonPreviousSubtotal,
            LocalDate comparisonPeriodStart,
            LocalDate comparisonPeriodEnd,
            BigDecimal annualScenario,
            RadarTypes.NotificationStatus status,
            Instant readAt,
            long version,
            Instant createdAt
    ) {
    }

    public record NotificationItemRow(
            UUID notificationId,
            long movementId,
            String memberId,
            boolean included,
            RadarTypes.ItemInclusionReason reason,
            LocalDateTime movementDate,
            BigDecimal movementAmount
    ) {
    }
}
