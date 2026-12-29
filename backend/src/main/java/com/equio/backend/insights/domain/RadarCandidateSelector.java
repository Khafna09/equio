package com.equio.backend.insights.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Pure Stage 6 selector separating identity/data confidence from economic relevance.
 * - Filters out muted patterns, incomplete/unstable groups, currency mismatches, and non-novel repeats.
 * - Novelty rule: >= 2 new purchase dates strictly after previous max notified date AND
 *   >= 25.00% absolute relative change in comparable subtotal (no division by zero).
 * - Explainable deterministic order: non-necessary first, prior continuity blocks, distinct dates,
 *   subtotal, positive comparable growth, stable patternId tie-breaker.
 */
public final class RadarCandidateSelector {
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal TWENTY_FIVE = BigDecimal.valueOf(25);

    public SelectionResult select(
            List<RadarTypes.AnalyzedGroup> groups,
            Map<String, RadarTypes.PatternPreferenceSnapshot> preferencesByPatternId
    ) {
        if (groups == null || groups.isEmpty()) {
            return new SelectionResult(List.of(), "NO_HABIT");
        }

        List<RankedCandidate> eligible = new ArrayList<>();
        int habitCount = 0;
        int mutedCount = 0;
        int noveltyRejectedCount = 0;
        int currencyMismatchCount = 0;
        int lowConfidenceCount = 0;

        for (RadarTypes.AnalyzedGroup group : groups) {
            if (group.limitCurrencyMismatch()) {
                currencyMismatchCount++;
                continue;
            }
            if (!group.meetsHabitRule()) {
                continue;
            }
            habitCount++;
            if (!group.identityConfident()) {
                lowConfidenceCount++;
                continue;
            }
            RadarTypes.PatternPreferenceSnapshot pref = preferencesByPatternId == null
                    ? null
                    : preferencesByPatternId.get(group.patternId());
            if (pref != null && pref.muted()) {
                mutedCount++;
                continue;
            }
            if (!passesNovelty(group, pref)) {
                noveltyRejectedCount++;
                continue;
            }
            boolean necessary = pref != null && pref.necessary();
            eligible.add(new RankedCandidate(group, necessary));
        }

        if (eligible.isEmpty()) {
            if (currencyMismatchCount > 0 && habitCount == 0) {
                return new SelectionResult(List.of(), "LIMIT_CURRENCY_MISMATCH");
            }
            if (habitCount == 0) {
                return new SelectionResult(List.of(), "NO_HABIT");
            }
            if (mutedCount == habitCount) {
                return new SelectionResult(List.of(), "ALL_MUTED");
            }
            if (noveltyRejectedCount > 0) {
                return new SelectionResult(List.of(), "BELOW_NOVELTY_THRESHOLD");
            }
            if (lowConfidenceCount > 0) {
                return new SelectionResult(List.of(), "LOW_IDENTITY_CONFIDENCE");
            }
            return new SelectionResult(List.of(), "NO_ELIGIBLE_CANDIDATE");
        }

        eligible.sort(Comparator
                .comparing(RankedCandidate::necessary) // false (non-necessary) first
                .thenComparing(Comparator.comparingInt((RankedCandidate c) -> c.group().priorContinuityBlocks()).reversed())
                .thenComparing(Comparator.comparingInt((RankedCandidate c) -> c.group().distinctDates()).reversed())
                .thenComparing(Comparator.comparing((RankedCandidate c) -> c.group().includedSubtotal()).reversed())
                .thenComparing(Comparator.comparing((RankedCandidate c) -> positiveGrowth(c.group())).reversed())
                .thenComparing(c -> c.group().patternId()));

        return new SelectionResult(eligible.stream().limit(3).map(RankedCandidate::group).toList(), null);
    }

    public boolean passesNovelty(RadarTypes.AnalyzedGroup group, RadarTypes.PatternPreferenceSnapshot pref) {
        if (pref == null || pref.lastNotifiedPeriod() == null) {
            return true;
        }
        // Require at least 2 new eligible purchase dates strictly after the last notified max date.
        LocalDate lastMax = pref.lastNotifiedMaxDate();
        if (lastMax != null) {
            Set<LocalDate> newDates = new HashSet<>();
            for (RadarTypes.AnalyzedItem item : group.block0Items()) {
                if (item.included() && item.date().toLocalDate().isAfter(lastMax)) {
                    newDates.add(item.date().toLocalDate());
                }
            }
            if (newDates.size() < RadarTypes.MIN_NOVELTY_NEW_DATES) {
                return false;
            }
        }

        // If limit or currency changed, baselines are not directly comparable: require full habit + new dates.
        boolean sameCurrency = Objects.equals(pref.lastNotifiedCurrency(), group.currency());
        boolean sameLimit = compareBigDecimalsEqual(pref.lastNotifiedLimit(), group.limitAmount());
        if (!sameCurrency || !sameLimit) {
            return lastMax != null;
        }

        BigDecimal previousSubtotal = pref.lastNotifiedSubtotal();
        // Zero prior subtotal: never divide by zero; treat as reappearance since full habit + new dates passed.
        if (previousSubtotal == null || previousSubtotal.signum() == 0) {
            return true;
        }

        BigDecimal absDiff = group.includedSubtotal().subtract(previousSubtotal).abs();
        // Exact >= 25.00% check without floating-point rounding drift: absDiff * 100 >= previousSubtotal * 25
        return absDiff.multiply(HUNDRED).compareTo(previousSubtotal.multiply(TWENTY_FIVE)) >= 0;
    }

    private static BigDecimal positiveGrowth(RadarTypes.AnalyzedGroup group) {
        BigDecimal delta = group.comparisonDelta();
        return (delta != null && delta.signum() > 0) ? delta : BigDecimal.ZERO;
    }

    private static boolean compareBigDecimalsEqual(BigDecimal a, BigDecimal b) {
        if (a == null && b == null) {
            return true;
        }
        if (a == null || b == null) {
            return false;
        }
        return a.compareTo(b) == 0;
    }

    private record RankedCandidate(RadarTypes.AnalyzedGroup group, boolean necessary) {
    }

    public record SelectionResult(List<RadarTypes.AnalyzedGroup> winners, String discardReason) {
        public Optional<RadarTypes.AnalyzedGroup> winner() { return winners.stream().findFirst(); }
    }
}
