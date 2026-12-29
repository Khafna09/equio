package com.equio.backend.insights.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.time.temporal.WeekFields;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * Pure Stage 5 reproducible statistical engine.
 * - No SQL, HTTP, Spring, global Clock, or default Locale.
 * - Uses BigDecimal for all accounting sums; rounds only on display.
 * - Enforces single-membership invariant across all groups and exact subtotal + excluded == total.
 * - Supports personal inclusive limits or safe frequent-group reference (never invents 50% rule
 *   or forces cuts on homogeneous amounts / MAD == 0).
 */
public final class SpendingPatternAnalyzer {
    private static final BigDecimal MAD_SCALE_CONSTANT = BigDecimal.ONE;
    private static final BigDecimal DAYS_PER_YEAR = BigDecimal.valueOf(365);
    private static final BigDecimal DAYS_PER_WINDOW = BigDecimal.valueOf(90);

    public static Optional<AnalysisResult> historyRestriction(List<RadarTypes.EligibleExpense> expenses) {
        if (expenses.size() > RadarTypes.MAX_ELIGIBLE_ROWS) {
            return Optional.of(new AnalysisResult(RadarTypes.EvaluationOutcome.HISTORY_LIMITED, List.of(), expenses.size(), "ROW_LIMIT_EXCEEDED"));
        }
        if (expenses.size() < RadarTypes.MIN_ELIGIBLE_ROWS) {
            return Optional.of(new AnalysisResult(RadarTypes.EvaluationOutcome.LEARNING, List.of(), expenses.size(), "INSUFFICIENT_EXPENSES"));
        }

        LocalDate minObserved = null;
        LocalDate maxObserved = null;
        for (RadarTypes.EligibleExpense expense : expenses) {
            LocalDate d = expense.localDate();
            if (minObserved == null || d.isBefore(minObserved)) {
                minObserved = d;
            }
            if (maxObserved == null || d.isAfter(maxObserved)) {
                maxObserved = d;
            }
        }
        if (minObserved == null || ChronoUnit.DAYS.between(minObserved, maxObserved) < RadarTypes.MIN_HISTORY_SPAN_DAYS) {
            return Optional.of(new AnalysisResult(RadarTypes.EvaluationOutcome.LEARNING, List.of(), expenses.size(), "INSUFFICIENT_SPAN"));
        }
        return Optional.empty();
    }

    public AnalysisResult analyze(AnalysisInput input) {
        Objects.requireNonNull(input, "input");
        RadarTypes.RadarWindow window = input.window();
        List<RadarTypes.EligibleExpense> expenses = input.expenses();

        var restriction = historyRestriction(expenses);
        if (restriction.isPresent()) {
            return restriction.get();
        }

        boolean limitCurrencyMismatch = input.personalLimit() != null
                && input.personalLimitCurrency() != null
                && !input.personalLimitCurrency().equals(input.profileCurrency());

        BigDecimal effectiveLimit = (!limitCurrencyMismatch && input.personalLimit() != null)
                ? input.personalLimit()
                : null;
        RadarTypes.LimitSource limitSource = effectiveLimit != null
                ? RadarTypes.LimitSource.PERSONAL
                : RadarTypes.LimitSource.NONE;

        Map<String, Set<String>> exclusionsByPattern = indexExclusionsByPattern(input.exclusions());

        // Enforce strict single-membership across all groups.
        Set<Long> globallyAssignedIds = new HashSet<>();
        List<RadarTypes.AnalyzedGroup> analyzedGroups = new ArrayList<>();

        List<GroupBucket> sortedBuckets = new ArrayList<>(input.groups());
        sortedBuckets.sort(Comparator.comparing(GroupBucket::patternId));

        for (GroupBucket bucket : sortedBuckets) {
            List<GroupedExpense> members = new ArrayList<>();
            for (GroupedExpense ge : bucket.members()) {
                if (globallyAssignedIds.add(ge.expense().id())) {
                    members.add(ge);
                }
            }
            if (members.isEmpty()) {
                continue;
            }

            Set<String> groupExclusions = exclusionsByPattern.getOrDefault(bucket.patternId(), Set.of());
            RadarTypes.AnalyzedGroup analyzed = analyzeGroup(
                    bucket,
                    members,
                    window,
                    input.profileCurrency(),
                    effectiveLimit,
                    limitSource,
                    limitCurrencyMismatch,
                    groupExclusions
            );
            analyzedGroups.add(analyzed);
        }

        return new AnalysisResult(RadarTypes.EvaluationOutcome.NO_FINDING, analyzedGroups, expenses.size(), null);
    }

    private RadarTypes.AnalyzedGroup analyzeGroup(
            GroupBucket bucket,
            List<GroupedExpense> members,
            RadarTypes.RadarWindow window,
            String currency,
            BigDecimal effectiveLimit,
            RadarTypes.LimitSource limitSource,
            boolean limitCurrencyMismatch,
            Set<String> groupExclusions
    ) {
        List<RadarTypes.AnalyzedItem> block0Items = new ArrayList<>();
        List<BigDecimal> allBlock0Amounts = new ArrayList<>();

        BigDecimal block0IncludedSubtotal = BigDecimal.ZERO;
        BigDecimal block0ExcludedSubtotal = BigDecimal.ZERO;
        int block0IncludedCount = 0;
        int block0TotalCount = 0;
        Set<LocalDate> block0IncludedDates = new HashSet<>();
        Set<String> block0IsoWeeks = new HashSet<>();
        LocalDate minIncludedDate = null;
        LocalDate maxIncludedDate = null;

        Set<LocalDate> block1IncludedDates = new HashSet<>();
        Set<LocalDate> block2IncludedDates = new HashSet<>();
        BigDecimal block1IncludedSubtotal = BigDecimal.ZERO;
        BigDecimal block2IncludedSubtotal = BigDecimal.ZERO;

        // Sort deterministically by date DESC, id DESC for presentation
        List<GroupedExpense> ordered = new ArrayList<>(members);
        ordered.sort(Comparator.comparing((GroupedExpense g) -> g.expense().date()).reversed()
                .thenComparing(Comparator.comparingLong((GroupedExpense g) -> g.expense().id()).reversed()));

        for (GroupedExpense ge : ordered) {
            RadarTypes.EligibleExpense expense = ge.expense();
            LocalDate localDate = expense.localDate();
            int block = window.blockIndex(localDate);
            if (block < 0) {
                continue;
            }

            String pointMemberId = "mov_" + expense.id();
            boolean userExcluded = groupExclusions.contains(pointMemberId)
                    || (ge.variantMemberId() != null && groupExclusions.contains(ge.variantMemberId()));

            boolean included;
            RadarTypes.ItemInclusionReason reason;
            if (userExcluded) {
                included = false;
                reason = RadarTypes.ItemInclusionReason.USER_EXCLUDED;
            } else if (effectiveLimit != null) {
                if (expense.amount().compareTo(effectiveLimit) <= 0) {
                    included = true;
                    reason = RadarTypes.ItemInclusionReason.WITHIN_PERSONAL_LIMIT;
                } else {
                    included = false;
                    reason = RadarTypes.ItemInclusionReason.ABOVE_PERSONAL_LIMIT;
                }
            } else {
                included = true;
                reason = RadarTypes.ItemInclusionReason.FREQUENT_GROUP_REFERENCE;
            }

            if (block == 0) {
                block0TotalCount++;
                allBlock0Amounts.add(expense.amount());
                String itemMemberId = ge.variantMemberId() != null ? ge.variantMemberId() : pointMemberId;
                block0Items.add(new RadarTypes.AnalyzedItem(
                        expense.id(),
                        itemMemberId,
                        expense.date(),
                        expense.amount(),
                        included,
                        reason
                ));
                if (included) {
                    block0IncludedCount++;
                    block0IncludedSubtotal = block0IncludedSubtotal.add(expense.amount());
                    block0IncludedDates.add(localDate);
                    block0IsoWeeks.add(localDate.get(WeekFields.ISO.weekBasedYear()) + "-W"
                            + localDate.get(WeekFields.ISO.weekOfWeekBasedYear()));
                    if (minIncludedDate == null || localDate.isBefore(minIncludedDate)) {
                        minIncludedDate = localDate;
                    }
                    if (maxIncludedDate == null || localDate.isAfter(maxIncludedDate)) {
                        maxIncludedDate = localDate;
                    }
                } else {
                    block0ExcludedSubtotal = block0ExcludedSubtotal.add(expense.amount());
                }
            } else if (block == 1 && included) {
                block1IncludedDates.add(localDate);
                block1IncludedSubtotal = block1IncludedSubtotal.add(expense.amount());
            } else if (block == 2 && included) {
                block2IncludedDates.add(localDate);
                block2IncludedSubtotal = block2IncludedSubtotal.add(expense.amount());
            }
        }

        BigDecimal block0TotalAmount = block0IncludedSubtotal.add(block0ExcludedSubtotal);
        int distinctDates = block0IncludedDates.size();
        int spanDays = (minIncludedDate != null && maxIncludedDate != null)
                ? (int) ChronoUnit.DAYS.between(minIncludedDate, maxIncludedDate)
                : 0;

        List<String> abstentionReasons = new ArrayList<>();
        if (limitCurrencyMismatch) {
            abstentionReasons.add("LIMIT_CURRENCY_MISMATCH");
        }
        if (block0IncludedCount < RadarTypes.MIN_HABIT_PURCHASES) {
            abstentionReasons.add("BELOW_MIN_PURCHASES");
        }
        if (distinctDates < RadarTypes.MIN_HABIT_DISTINCT_DATES) {
            abstentionReasons.add("BELOW_MIN_DISTINCT_DATES");
        }
        if (spanDays < RadarTypes.MIN_HABIT_SPAN_DAYS) {
            abstentionReasons.add("BELOW_MIN_SPAN_DAYS");
        }

        boolean meetsHabitRule = !limitCurrencyMismatch
                && block0IncludedCount >= RadarTypes.MIN_HABIT_PURCHASES
                && distinctDates >= RadarTypes.MIN_HABIT_DISTINCT_DATES
                && spanDays >= RadarTypes.MIN_HABIT_SPAN_DAYS;

        // Comparable trend (Block 0 vs Block 1) only when currency compatible and Block 1 has positive base.
        BigDecimal comparisonDelta = null;
        BigDecimal comparisonPrev = null;
        if (!limitCurrencyMismatch && block1IncludedSubtotal.signum() > 0 && meetsHabitRule) {
            comparisonPrev = block1IncludedSubtotal;
            comparisonDelta = block0IncludedSubtotal.subtract(block1IncludedSubtotal);
        }

        // Conditional annual scenario: habit in Block 0 AND >= 3 distinct eligible dates in BOTH prior blocks.
        BigDecimal annualScenario = null;
        if (meetsHabitRule
                && block1IncludedDates.size() >= RadarTypes.MIN_CONTINUITY_DISTINCT_DATES
                && block2IncludedDates.size() >= RadarTypes.MIN_CONTINUITY_DISTINCT_DATES) {
            BigDecimal sum90d = block0IncludedSubtotal.add(block1IncludedSubtotal).add(block2IncludedSubtotal);
            annualScenario = sum90d.multiply(DAYS_PER_YEAR)
                    .divide(DAYS_PER_WINDOW, 4, RoundingMode.HALF_UP);
        }

        RadarTypes.ShadowDistributionStats shadowStats = computeShadowStats(allBlock0Amounts);
        String displayLabel = chooseRepresentativeLabel(bucket, ordered);

        return new RadarTypes.AnalyzedGroup(
                bucket.patternId(),
                bucket.canonicalIdentity(),
                bucket.evidenceType(),
                bucket.categoryId(),
                displayLabel,
                window,
                currency,
                effectiveLimit,
                limitSource,
                limitCurrencyMismatch,
                block0IncludedCount,
                block0IncludedSubtotal,
                block0TotalCount,
                block0TotalAmount,
                distinctDates,
                spanDays,
                minIncludedDate,
                maxIncludedDate,
                block1IncludedDates.size(),
                block2IncludedDates.size(),
                block1IncludedSubtotal,
                block2IncludedSubtotal,
                comparisonDelta,
                comparisonPrev,
                annualScenario,
                block0IsoWeeks.size(),
                meetsHabitRule,
                bucket.identityConfident(),
                shadowStats,
                block0Items,
                abstentionReasons
        );
    }

    /**
     * Shadow-only descriptive statistics (median, nearest-rank percentiles, MAD, and log-gap cut stability).
     * Never divides by zero and never alters user-facing accounting sums.
     */
    public static RadarTypes.ShadowDistributionStats computeShadowStats(List<BigDecimal> rawAmounts) {
        if (rawAmounts == null || rawAmounts.isEmpty()) {
            return new RadarTypes.ShadowDistributionStats(
                    BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                    BigDecimal.ZERO, true, null, false);
        }
        List<BigDecimal> sorted = new ArrayList<>(rawAmounts);
        sorted.sort(Comparator.naturalOrder());

        BigDecimal median = exactMedian(sorted);
        BigDecimal p25 = nearestRankPercentile(sorted, 0.25);
        BigDecimal p75 = nearestRankPercentile(sorted, 0.75);
        BigDecimal p90 = nearestRankPercentile(sorted, 0.90);

        List<BigDecimal> absDeviations = sorted.stream()
                .map(v -> v.subtract(median).abs())
                .sorted()
                .toList();
        BigDecimal mad = exactMedian(absDeviations).multiply(MAD_SCALE_CONSTANT);
        boolean zeroMad = mad.signum() == 0;

        BigDecimal shadowLogCut = null;
        boolean stable = false;
        if (!zeroMad && sorted.size() >= 6) {
            BigDecimal candidate = findLogGapCut(sorted);
            if (candidate != null) {
                shadowLogCut = candidate;
                stable = isLeaveOneOutStable(sorted, candidate);
            }
        }

        return new RadarTypes.ShadowDistributionStats(median, p25, p75, p90, mad, zeroMad, shadowLogCut, stable);
    }

    /**
     * Exact median: middle element for odd n; exact arithmetic mean of the two middle elements for even n.
     */
    public static BigDecimal exactMedian(List<BigDecimal> sortedAscending) {
        int n = sortedAscending.size();
        if (n == 0) {
            return BigDecimal.ZERO;
        }
        int mid = n / 2;
        if ((n & 1) == 1) {
            return sortedAscending.get(mid);
        }
        return sortedAscending.get(mid - 1).add(sortedAscending.get(mid))
                .divide(BigDecimal.valueOf(2), 4, RoundingMode.HALF_UP);
    }

    /**
     * Nearest-rank percentile: index = ceil(p * n) - 1 (1-based rank ceil(p * n)).
     */
    public static BigDecimal nearestRankPercentile(List<BigDecimal> sortedAscending, double p) {
        if (sortedAscending.isEmpty()) {
            return BigDecimal.ZERO;
        }
        int rank = (int) Math.ceil(p * sortedAscending.size());
        int idx = Math.max(0, Math.min(sortedAscending.size() - 1, rank - 1));
        return sortedAscending.get(idx);
    }

    /**
     * Shadow log-gap detector: never splits ties, requires support >= 2 on both sides and a clear log ratio gap.
     */
    private static BigDecimal findLogGapCut(List<BigDecimal> sorted) {
        double bestGap = 0.0;
        BigDecimal bestCut = null;
        int n = sorted.size();
        for (int i = 1; i < n - 2; i++) {
            BigDecimal left = sorted.get(i);
            BigDecimal right = sorted.get(i + 1);
            // Never split equal values
            if (left.compareTo(right) == 0) {
                continue;
            }
            int leftCount = i + 1;
            int rightCount = n - leftCount;
            if (leftCount < 2 || rightCount < 2) {
                continue;
            }
            double gap = Math.log(right.doubleValue()) - Math.log(left.doubleValue());
            // Require at least ~1.8x jump (ln(1.8) ~= 0.588) in shadow evaluation
            if (gap >= 0.588 && gap > bestGap) {
                bestGap = gap;
                bestCut = left;
            }
        }
        return bestCut;
    }

    private static boolean isLeaveOneOutStable(List<BigDecimal> sorted, BigDecimal baselineCut) {
        if (sorted.size() < 7) {
            return false;
        }
        for (int remove = 0; remove < sorted.size(); remove++) {
            List<BigDecimal> reduced = new ArrayList<>(sorted.size() - 1);
            for (int i = 0; i < sorted.size(); i++) {
                if (i != remove) {
                    reduced.add(sorted.get(i));
                }
            }
            BigDecimal altCut = findLogGapCut(reduced);
            if (altCut == null || altCut.compareTo(baselineCut) != 0) {
                // Allow moving by one adjacent value if the removed element was the boundary itself
                if (remove > 0 && sorted.get(remove).compareTo(baselineCut) == 0 && altCut != null) {
                    continue;
                }
                return false;
            }
        }
        return true;
    }

    private static String chooseRepresentativeLabel(GroupBucket bucket, List<GroupedExpense> orderedNewestFirst) {
        if (bucket.evidenceType() == RadarTypes.EvidenceType.CATEGORY) {
            for (GroupedExpense ge : orderedNewestFirst) {
                if (ge.expense().categoryName() != null && !ge.expense().categoryName().isBlank()) {
                    return ge.expense().categoryName().trim();
                }
            }
            return bucket.fallbackLabel();
        }
        // Most frequent non-blank description in the group; tie-breaker: most recent.
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (GroupedExpense ge : orderedNewestFirst) {
            String desc = ge.expense().description();
            if (desc != null && !desc.isBlank()) {
                String trimmed = desc.trim();
                counts.merge(trimmed, 1, Integer::sum);
            }
        }
        return counts.entrySet().stream()
                .max(Map.Entry.<String, Integer>comparingByValue())
                .map(Map.Entry::getKey)
                .orElse(bucket.fallbackLabel());
    }

    /**
     * Builds deterministic Baseline A (exact normalized grouping) buckets from eligible expenses.
     */
    public static List<GroupBucket> buildBaselineBuckets(
            List<RadarTypes.EligibleExpense> expenses,
            SpendingTextNormalizer normalizer,
            Function<String, String> patternIdHasher
    ) {
        Map<String, List<GroupedExpense>> byCanonical = new LinkedHashMap<>();
        Map<String, RadarTypes.EvidenceType> typeByCanonical = new HashMap<>();
        Map<String, Long> categoryByCanonical = new HashMap<>();
        Map<String, String> fallbackLabelByCanonical = new HashMap<>();

        for (RadarTypes.EligibleExpense expense : expenses) {
            SpendingTextNormalizer.NormalizedNote norm = normalizer.normalize(expense.description());
            if (norm.usefulNote()) {
                String canonical = "note:" + norm.baselineKey();
                String variantMemberId = patternIdHasher.apply("variant:" + norm.baselineKey());
                byCanonical.computeIfAbsent(canonical, ignored -> new ArrayList<>())
                        .add(new GroupedExpense(expense, variantMemberId, norm));
                typeByCanonical.putIfAbsent(canonical, RadarTypes.EvidenceType.NOTE);
                fallbackLabelByCanonical.putIfAbsent(canonical, norm.displaySample());
            } else if (expense.categoryId() != null) {
                String canonical = "cat:" + expense.categoryId();
                byCanonical.computeIfAbsent(canonical, ignored -> new ArrayList<>())
                        .add(new GroupedExpense(expense, null, norm));
                typeByCanonical.putIfAbsent(canonical, RadarTypes.EvidenceType.CATEGORY);
                categoryByCanonical.putIfAbsent(canonical, expense.categoryId());
                fallbackLabelByCanonical.putIfAbsent(canonical,
                        expense.categoryName() != null ? expense.categoryName() : "");
            }
            // Expenses without useful note and without category stay in overall distribution, no group identity.
        }

        List<GroupBucket> buckets = new ArrayList<>();
        for (Map.Entry<String, List<GroupedExpense>> entry : byCanonical.entrySet()) {
            String canonical = entry.getKey();
            String patternId = patternIdHasher.apply(canonical);
            buckets.add(new GroupBucket(
                    patternId,
                    canonical,
                    typeByCanonical.get(canonical),
                    categoryByCanonical.get(canonical),
                    fallbackLabelByCanonical.getOrDefault(canonical, ""),
                    !entry.getValue().getFirst().normalizedNote().genericMerchant(),
                    entry.getValue()
            ));
        }
        return buckets;
    }

    public record GroupedExpense(
            RadarTypes.EligibleExpense expense,
            String variantMemberId,
            SpendingTextNormalizer.NormalizedNote normalizedNote
    ) {
    }

    public record GroupBucket(
            String patternId,
            String canonicalIdentity,
            RadarTypes.EvidenceType evidenceType,
            Long categoryId,
            String fallbackLabel,
            boolean identityConfident,
            List<GroupedExpense> members
    ) {
    }

    public record AnalysisInput(
            RadarTypes.RadarWindow window,
            String profileCurrency,
            BigDecimal personalLimit,
            String personalLimitCurrency,
            List<RadarTypes.EligibleExpense> expenses,
            List<GroupBucket> groups,
            List<RadarTypes.UserExclusion> exclusions
    ) {
    }

    public record AnalysisResult(
            RadarTypes.EvaluationOutcome initialOutcome,
            List<RadarTypes.AnalyzedGroup> groups,
            int rowsAnalyzed,
            String reason
    ) {
    }

    public static Map<String, Set<String>> indexExclusionsByPattern(List<RadarTypes.UserExclusion> exclusions) {
        Map<String, Set<String>> map = new HashMap<>();
        if (exclusions == null) {
            return map;
        }
        for (RadarTypes.UserExclusion ex : exclusions) {
            map.computeIfAbsent(ex.patternId(), ignored -> new HashSet<>()).add(ex.memberId());
        }
        return map;
    }
}
