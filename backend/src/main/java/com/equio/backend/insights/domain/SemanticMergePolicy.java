package com.equio.backend.insights.domain;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pure Stage 4 veto, validation and non-transitive merge policy.
 * Enforces:
 * - User exclusions always veto merges (survive recalculation & model changes).
 * - Incompatible explicit categories or packaged-vs-single-serving or merchant/service contradictions veto merges.
 * - Strict probability, confidence, and margin calibration (and margin over rival groups).
 * - No transitive chaining (A≈B and B≈C never infers A≈C without direct validation and conflict check).
 * - Shadow mode support (evaluates & records decisions without mutating user-visible groups until calibrated).
 */
public final class SemanticMergePolicy {
    private static final Set<Set<String>> INCOMPATIBLE_CATEGORY_PAIRS = Set.of(
            Set.of("salud", "transporte"),
            Set.of("comida", "transporte"),
            Set.of("alimentacion", "transporte"),
            Set.of("food", "transport"),
            Set.of("salud", "entretenimiento"),
            Set.of("health", "transport"),
            Set.of("health", "entertainment"),
            Set.of("vivienda", "alimentacion"),
            Set.of("housing", "food"),
            Set.of("educacion", "entretenimiento"),
            Set.of("education", "entertainment")
    );

    private final double minProbability;
    private final double minConfidence;
    private final double minMargin;
    private final double minRivalGroupMargin;

    public SemanticMergePolicy(double minProbability, double minConfidence, double minMargin) {
        this(minProbability, minConfidence, minMargin, 0.08);
    }

    public SemanticMergePolicy(double minProbability, double minConfidence, double minMargin, double minRivalGroupMargin) {
        this.minProbability = minProbability;
        this.minConfidence = minConfidence;
        this.minMargin = minMargin;
        this.minRivalGroupMargin = minRivalGroupMargin;
    }

    public VetoResult preCheck(
            CandidateRetriever.VariantProfile candidate,
            CandidateRetriever.GroupRepresentative group,
            Set<String> excludedMemberIdsForGroup
    ) {
        if (candidate == null || group == null) {
            return VetoResult.vetoed("INVALID_INPUT");
        }
        if (excludedMemberIdsForGroup != null && excludedMemberIdsForGroup.contains(candidate.variantMemberId())) {
            return VetoResult.vetoed("USER_EXCLUSION");
        }
        var cNote = candidate.normalized();
        var gNote = group.normalized();
        if (!cNote.usefulNote() || !gNote.usefulNote()) {
            return VetoResult.vetoed("NOT_USEFUL_NOTE");
        }
        // Multi-product merchants or distinct sub-services (e.g. Uber vs Uber Eats) are never merged.
        if (cNote.genericMerchant() || gNote.genericMerchant()) {
            return VetoResult.vetoed("GENERIC_MERCHANT");
        }
        if (cNote.deliveryService() != gNote.deliveryService()) {
            return VetoResult.vetoed("SERVICE_KIND_MISMATCH");
        }
        // Negative control: packaged/bulk product ("café molido 250 g") vs single-serving ("cafecito para llevar").
        if (cNote.packagedGoods() != gNote.packagedGoods()) {
            return VetoResult.vetoed("PACKAGED_VS_SINGLE_SERVING");
        }
        if (areCategoriesClearlyIncompatible(candidate.categoryName(), group.categoryName())) {
            return VetoResult.vetoed("INCOMPATIBLE_CATEGORY");
        }
        return VetoResult.allow();
    }

    /**
     * Evaluates verdicts for one candidate variant against all its candidate groups and selects
     * at most one winning group (abstaining on ties/rival ambiguity or shadow mode).
     */
    public MergeDecision decide(
            CandidateRetriever.VariantProfile candidate,
            List<CandidateEvaluation> evaluations,
            Map<String, Set<String>> groupExcludedMembers,
            boolean shadowOnly
    ) {
        if (evaluations == null || evaluations.isEmpty()) {
            return MergeDecision.abstain("NO_EVALUATIONS");
        }

        CandidateEvaluation best = null;
        double secondBestSameHabitProb = 0.0;

        for (CandidateEvaluation eval : evaluations) {
            Set<String> exclusions = groupExcludedMembers.getOrDefault(eval.group().groupId(), Set.of());
            if (!preCheck(candidate, eval.group(), exclusions).allowed()) {
                continue;
            }
            var verdict = eval.verdict();
            if (verdict == null || !verdict.valid()) {
                continue;
            }
            if (verdict.label() != RadarTypes.SemanticLabel.SAME_HABIT) {
                continue;
            }
            if (!passesThresholds(verdict)) {
                continue;
            }
            if (best == null || verdict.chosenProbability() > best.verdict().chosenProbability()) {
                if (best != null) {
                    secondBestSameHabitProb = Math.max(secondBestSameHabitProb, best.verdict().chosenProbability());
                }
                best = eval;
            } else {
                secondBestSameHabitProb = Math.max(secondBestSameHabitProb, verdict.chosenProbability());
            }
        }

        if (best == null) {
            return MergeDecision.abstain("NO_QUALIFYING_SAME_HABIT");
        }
        if (secondBestSameHabitProb > 0.0
                && (best.verdict().chosenProbability() - secondBestSameHabitProb) < minRivalGroupMargin) {
            return MergeDecision.abstain("RIVAL_GROUP_AMBIGUITY");
        }
        return new MergeDecision(
                !shadowOnly,
                true,
                shadowOnly,
                best.group().groupId(),
                shadowOnly ? "SHADOW_ONLY_ACCEPTED" : "ACCEPTED"
        );
    }

    /**
     * Prevents transitive chaining: ensures that adding candidate to targetGroup does not
     * create a conflict with any already-assigned member variant in targetGroup.
     */
    public boolean canJoinWithoutTransitiveConflict(
            CandidateRetriever.VariantProfile candidate,
            List<CandidateRetriever.VariantProfile> existingGroupMembers,
            Set<String> groupExclusions
    ) {
        if (groupExclusions != null && groupExclusions.contains(candidate.variantMemberId())) {
            return false;
        }
        for (CandidateRetriever.VariantProfile member : existingGroupMembers) {
            if (member.normalized().packagedGoods() != candidate.normalized().packagedGoods()) {
                return false;
            }
            if (member.normalized().deliveryService() != candidate.normalized().deliveryService()) {
                return false;
            }
            if (areCategoriesClearlyIncompatible(member.categoryName(), candidate.categoryName())) {
                return false;
            }
        }
        return true;
    }

    public boolean passesThresholds(SemanticHabitClient.PairVerdict verdict) {
        return verdict.label() == RadarTypes.SemanticLabel.SAME_HABIT && hasEvidence(verdict);
    }

    public boolean rulesOutRival(SemanticHabitClient.PairVerdict verdict) {
        return (verdict.label() == RadarTypes.SemanticLabel.RELATED_BUT_DISTINCT
                || verdict.label() == RadarTypes.SemanticLabel.DIFFERENT) && hasEvidence(verdict);
    }

    private boolean hasEvidence(SemanticHabitClient.PairVerdict verdict) {
        return verdict.valid()
                && verdict.chosenProbability() >= minProbability
                && verdict.confidence() >= minConfidence
                && verdict.margin() >= minMargin;
    }

    private static boolean areCategoriesClearlyIncompatible(String catA, String catB) {
        if (catA == null || catA.isBlank() || catB == null || catB.isBlank()) {
            return false;
        }
        String a = SpendingTextNormalizer.foldDiacritics(catA.trim().toLowerCase(java.util.Locale.ROOT));
        String b = SpendingTextNormalizer.foldDiacritics(catB.trim().toLowerCase(java.util.Locale.ROOT));
        if (a.equals(b)) {
            return false;
        }
        return INCOMPATIBLE_CATEGORY_PAIRS.contains(Set.of(a, b));
    }

    public record VetoResult(boolean allowed, String reason) {
        public static VetoResult allow() {
            return new VetoResult(true, null);
        }

        public static VetoResult vetoed(String reason) {
            return new VetoResult(false, reason);
        }
    }

    public record CandidateEvaluation(
            CandidateRetriever.GroupRepresentative group,
            SemanticHabitClient.PairVerdict verdict
    ) {
    }

    public record MergeDecision(
            boolean applyMerge,
            boolean qualified,
            boolean shadowOnly,
            String targetGroupId,
            String reason
    ) {
        public boolean hasRivalConflict() {
            return "RIVAL_GROUP_AMBIGUITY".equals(reason);
        }

        public static MergeDecision abstain(String reason) {
            return new MergeDecision(false, false, false, null, reason);
        }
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
