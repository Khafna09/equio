package com.equio.backend.insights.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

public final class RadarTypes {
    public static final int MAX_ELIGIBLE_ROWS = 2_000;
    public static final int FETCH_LIMIT_WITH_OVERFLOW_SENTINEL = MAX_ELIGIBLE_ROWS + 1;
    public static final int MIN_ELIGIBLE_ROWS = 10;
    public static final int MIN_HISTORY_SPAN_DAYS = 14;
    public static final int MIN_HABIT_PURCHASES = 4;
    public static final int MIN_HABIT_DISTINCT_DATES = 3;
    public static final int MIN_HABIT_SPAN_DAYS = 7;
    public static final int MIN_CONTINUITY_DISTINCT_DATES = 3;
    public static final int MIN_NOVELTY_NEW_DATES = 2;
    public static final BigDecimal MIN_NOVELTY_RELATIVE_DELTA = new BigDecimal("0.25");
    public static final String ANALYSIS_VERSION = "v1";

    private RadarTypes() {
    }

    public enum RadarFrequency {
        WEEKLY, BIWEEKLY, MONTHLY, DISABLED
    }

    public enum EvidenceType {
        NOTE, CATEGORY
    }

    public enum LimitSource {
        PERSONAL, NONE
    }

    public enum ItemInclusionReason {
        WITHIN_PERSONAL_LIMIT,
        FREQUENT_GROUP_REFERENCE,
        ABOVE_PERSONAL_LIMIT,
        USER_EXCLUDED
    }

    public enum EvaluationOutcome {
        NOTIFIED,
        NO_FINDING,
        LEARNING,
        HISTORY_LIMITED,
        INVALIDATED,
        FAILED_RETRYABLE,
        FAILED_TERMINAL
    }

    public enum NotificationStatus {
        ACTIVE, CORRECTED, WITHDRAWN
    }

    public enum ExclusionScope {
        VARIANT, MOVEMENT
    }

    public enum SemanticLabel {
        SAME_HABIT, RELATED_BUT_DISTINCT, DIFFERENT, INSUFFICIENT_EVIDENCE, ABSTAINED
    }

    public record EligibleExpense(
            long id,
            long version,
            LocalDateTime date,
            BigDecimal amount,
            String description,
            Long categoryId,
            String categoryName
    ) {
        public EligibleExpense {
            Objects.requireNonNull(date, "date");
            Objects.requireNonNull(amount, "amount");
            if (amount.signum() <= 0) {
                throw new IllegalArgumentException("Eligible expense amount must be positive");
            }
        }

        public LocalDate localDate() {
            return date.toLocalDate();
        }
    }

    public record RadarWindow(
            LocalDate lastCompletedDay,
            LocalDate windowStart,
            LocalDate windowEnd,
            LocalDate block0Start,
            LocalDate block1Start,
            LocalDate block1End,
            LocalDate block2Start,
            LocalDate block2End
    ) {
        public static RadarWindow closingOn(LocalDate lastCompletedDay) {
            Objects.requireNonNull(lastCompletedDay, "lastCompletedDay");
            LocalDate block0Start = lastCompletedDay.minusDays(29);
            LocalDate block1End = lastCompletedDay.minusDays(30);
            LocalDate block1Start = lastCompletedDay.minusDays(59);
            LocalDate block2End = lastCompletedDay.minusDays(60);
            LocalDate block2Start = lastCompletedDay.minusDays(89);
            return new RadarWindow(
                    lastCompletedDay,
                    block2Start,
                    lastCompletedDay,
                    block0Start,
                    block1Start,
                    block1End,
                    block2Start,
                    block2End
            );
        }

        public LocalDateTime queryStartInclusive() {
            return windowStart.atStartOfDay();
        }

        public LocalDateTime queryEndExclusive() {
            return windowEnd.plusDays(1).atStartOfDay();
        }

        public int blockIndex(LocalDate date) {
            if (date.isBefore(windowStart) || date.isAfter(windowEnd)) {
                return -1;
            }
            if (!date.isBefore(block0Start)) {
                return 0;
            }
            if (!date.isBefore(block1Start)) {
                return 1;
            }
            return 2;
        }
    }

    public record PatternPreferenceSnapshot(
            String patternId,
            EvidenceType evidenceType,
            Long categoryId,
            String displayLabel,
            boolean muted,
            boolean necessary,
            LocalDate lastNotifiedPeriod,
            BigDecimal lastNotifiedSubtotal,
            String lastNotifiedCurrency,
            BigDecimal lastNotifiedLimit,
            LocalDate lastNotifiedMaxDate
    ) {
    }

    public record UserExclusion(
            String patternId,
            String memberId,
            ExclusionScope scope,
            Long movementId
    ) {
    }

    public record AnalyzedItem(
            long movementId,
            String memberId,
            LocalDateTime date,
            BigDecimal amount,
            boolean included,
            ItemInclusionReason reason
    ) {
    }

    public record ShadowDistributionStats(
            BigDecimal median,
            BigDecimal p25,
            BigDecimal p75,
            BigDecimal p90,
            BigDecimal mad,
            boolean zeroMad,
            BigDecimal shadowLogGapCut,
            boolean shadowCutStable
    ) {
    }

    public record AnalyzedGroup(
            String patternId,
            String canonicalIdentity,
            EvidenceType evidenceType,
            Long categoryId,
            String displayLabel,
            RadarWindow window,
            String currency,
            BigDecimal limitAmount,
            LimitSource limitSource,
            boolean limitCurrencyMismatch,
            int includedCount,
            BigDecimal includedSubtotal,
            int totalCount,
            BigDecimal totalAmount,
            int distinctDates,
            int spanDays,
            LocalDate minIncludedDate,
            LocalDate maxIncludedDate,
            int block1DistinctDates,
            int block2DistinctDates,
            BigDecimal block1Subtotal,
            BigDecimal block2Subtotal,
            BigDecimal comparisonDelta,
            BigDecimal comparisonPreviousSubtotal,
            BigDecimal annualScenario,
            int distinctIsoWeeks,
            boolean meetsHabitRule,
            boolean identityConfident,
            ShadowDistributionStats shadowStats,
            List<AnalyzedItem> block0Items,
            List<String> abstentionReasons
    ) {
        public int priorContinuityBlocks() {
            int blocks = 0;
            if (block1DistinctDates >= MIN_CONTINUITY_DISTINCT_DATES) {
                blocks++;
            }
            if (block2DistinctDates >= MIN_CONTINUITY_DISTINCT_DATES) {
                blocks++;
            }
            return blocks;
        }
    }
}
