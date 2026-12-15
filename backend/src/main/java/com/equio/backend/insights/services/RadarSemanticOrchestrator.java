package com.equio.backend.insights.services;

import com.equio.backend.insights.config.RadarProperties;
import com.equio.backend.insights.domain.CandidateRetriever;
import com.equio.backend.insights.domain.RadarEvidenceSanitizer;
import com.equio.backend.insights.domain.RadarTypes;
import com.equio.backend.insights.domain.SemanticHabitClient;
import com.equio.backend.insights.domain.SemanticMergePolicy;
import com.equio.backend.insights.domain.SpendingPatternAnalyzer;
import com.equio.backend.insights.domain.SpendingTextNormalizer;
import com.equio.backend.insights.infrastructure.RadarMetrics;
import com.equio.backend.insights.repositories.SpendingRadarRepository;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Stages 3 & 4 orchestrator (runs outside DB read/write transactions during external Jev calls).
 * - Builds deterministic Baseline A exact buckets first.
 * - When Jev is enabled by server flag AND explicitly consented by the user, retrieves bounded
 *   lexical + non-lexical candidates, enforces pre/post vetoes, reuses cached decisions, reserves
 *   token quotas atomically, and applies merges only when shadowOnly is false and non-transitive
 *   checks pass.
 */
@Service
public class RadarSemanticOrchestrator {
    private static final int MAX_QUESTIONS_PER_BATCH = 8;
    private static final long DECISION_CACHE_TTL_DAYS = 30L;

    private final SpendingTextNormalizer normalizer = new SpendingTextNormalizer();
    private final CandidateRetriever retriever = new CandidateRetriever();
    private final RadarEvidenceSanitizer sanitizer = new RadarEvidenceSanitizer();
    private final SemanticHabitClient semanticClient;
    private final RadarProperties properties;
    private final RadarIdentityService identityService;
    private final RadarMetrics metrics;

    public RadarSemanticOrchestrator(
            SemanticHabitClient semanticClient,
            RadarProperties properties,
            RadarIdentityService identityService,
            RadarMetrics metrics
    ) {
        this.semanticClient = semanticClient;
        this.properties = properties;
        this.identityService = identityService;
        this.metrics = metrics;
    }

    public ResolutionOutcome resolveGroups(
            long userId,
            List<RadarTypes.EligibleExpense> expenses,
            List<RadarTypes.UserExclusion> exclusions,
            boolean userJevConsent,
            Map<String, SpendingRadarRepository.CachedSemanticDecision> cachedDecisions,
            QuotaReserver quotaReserver,
            Instant now
    ) {
        List<SpendingPatternAnalyzer.GroupBucket> baselineBuckets = SpendingPatternAnalyzer.buildBaselineBuckets(
                expenses,
                normalizer,
                canonical -> identityService.patternId(userId, canonical)
        );

        boolean runSemantic = properties.isJevConfigured() && userJevConsent;
        if (!runSemantic) {
            return new ResolutionOutcome(baselineBuckets, List.of(), 0, null);
        }

        SemanticMergePolicy policy = new SemanticMergePolicy(
                properties.getJevMinProbability(),
                properties.getJevMinConfidence(),
                properties.getJevMinMargin()
        );
        Map<String, Set<String>> exclusionsByPattern = SemanticMergePolicy.indexExclusionsByPattern(exclusions);

        // Separate NOTE buckets (semantic eligible) from CATEGORY buckets (never semantically merged).
        List<SpendingPatternAnalyzer.GroupBucket> noteBuckets = new ArrayList<>();
        List<SpendingPatternAnalyzer.GroupBucket> categoryBuckets = new ArrayList<>();
        for (SpendingPatternAnalyzer.GroupBucket b : baselineBuckets) {
            if (b.evidenceType() == RadarTypes.EvidenceType.NOTE) {
                noteBuckets.add(b);
            } else {
                categoryBuckets.add(b);
            }
        }

        if (noteBuckets.size() < 2) {
            return new ResolutionOutcome(baselineBuckets, List.of(), 0, null);
        }

        // Order by size descending then stable patternId: larger habits act as anchor groups first.
        noteBuckets.sort(Comparator.comparingInt((SpendingPatternAnalyzer.GroupBucket b) -> b.members().size()).reversed()
                .thenComparing(SpendingPatternAnalyzer.GroupBucket::patternId));

        List<MutableGroup> anchorGroups = new ArrayList<>();
        List<PendingDecisionRecord> newDecisions = new ArrayList<>();
        int totalEstimatedTokens = 0;
        Integer totalBilledTokens = null;
        int rotationOffset = 0;
        String usageMonth = YearMonth.from(now.atZone(ZoneOffset.UTC)).toString();

        for (SpendingPatternAnalyzer.GroupBucket bucket : noteBuckets) {
            CandidateRetriever.VariantProfile variant = toVariantProfile(bucket);
            if (anchorGroups.isEmpty() || !variant.normalized().usefulNote() || variant.normalized().genericMerchant()) {
                anchorGroups.add(MutableGroup.from(bucket, variant));
                continue;
            }

            List<CandidateRetriever.GroupRepresentative> reps = anchorGroups.stream()
                    .map(MutableGroup::toRepresentative)
                    .toList();

            CandidateRetriever.RetrievalResult retrieval = retriever.retrieve(
                    variant,
                    reps,
                    properties.getJevMaxLexicalCandidates(),
                    properties.getJevMaxSemanticCandidates(),
                    rotationOffset++
            );
            metrics.recordSkippedCandidates(retrieval.skippedPairs());

            List<SemanticMergePolicy.CandidateEvaluation> evaluations = new ArrayList<>();
            List<PendingPair> uncachedPairs = new ArrayList<>();

            for (CandidateRetriever.ScoredCandidate sc : retrieval.candidates()) {
                CandidateRetriever.GroupRepresentative rep = sc.representative();
                Set<String> groupExclusions = exclusionsByPattern.getOrDefault(rep.groupId(), Set.of());
                if (!policy.preCheck(variant, rep, groupExclusions).allowed()) {
                    continue;
                }
                Optional<String> cleanCand = sanitizer.sanitizeVariant(variant.normalized().displaySample());
                Optional<String> cleanRep = sanitizer.sanitizeVariant(rep.normalized().displaySample());
                if (cleanCand.isEmpty() || cleanRep.isEmpty()) {
                    metrics.recordSemanticDecision("SKIPPED_SENSITIVE", properties.isJevShadowOnly());
                    continue;
                }
                List<String> examples = rep.representativeExamples().stream()
                        .map(sanitizer::sanitizeVariant)
                        .flatMap(Optional::stream)
                        .filter(example -> !example.equals(cleanRep.get()))
                        .distinct().limit(3).toList();
                String candidateCategory = sanitizer.sanitizeCategory(variant.categoryName()).orElse(null);
                String groupCategory = sanitizer.sanitizeCategory(rep.categoryName()).orElse(null);
                String catCtx = String.join("\u001f", cleanCand.get(), cleanRep.get(),
                        candidateCategory == null ? "" : candidateCategory,
                        groupCategory == null ? "" : groupCategory, String.join("\u001f", examples));
                String fp = identityService.semanticDecisionFingerprint(
                        userId,
                        SpendingTextNormalizer.NORMALIZER_VERSION,
                        properties.getJevModel(),
                        SemanticHabitClient.PROMPT_VERSION,
                        properties.isJevShadowOnly(),
                        variant.canonicalKey(),
                        rep.canonicalKey(),
                        catCtx
                );
                SpendingRadarRepository.CachedSemanticDecision cached = cachedDecisions != null
                        ? cachedDecisions.get(fp)
                        : null;
                if (cached != null && cached.shadowOnly() == properties.isJevShadowOnly()
                        && cached.expiresAt().isAfter(now)) {
                    evaluations.add(new SemanticMergePolicy.CandidateEvaluation(
                            rep,
                            new SemanticHabitClient.PairVerdict(
                                    fp,
                                    cached.decision(),
                                    cached.chosenProbability(),
                                    cached.runnerUpProbability(),
                                    cached.confidence(),
                                    true
                            )
                    ));
                    continue;
                }

                uncachedPairs.add(new PendingPair(fp, rep, cleanCand.get(), candidateCategory,
                        cleanRep.get(), groupCategory, examples));
            }

            if (!uncachedPairs.isEmpty()) {
                List<PendingPair> batch = uncachedPairs.size() > MAX_QUESTIONS_PER_BATCH
                        ? uncachedPairs.subList(0, MAX_QUESTIONS_PER_BATCH)
                        : uncachedPairs;
                int totalChars = batch.stream()
                        .mapToInt(PendingPair::textLength)
                        .sum();
                int estTokens = sanitizer.estimateTokens(batch.size(), totalChars);

                if (totalEstimatedTokens + estTokens <= properties.getJevMaxTokensPerRun()
                        && quotaReserver.tryReserve(usageMonth, estTokens)) {
                    totalEstimatedTokens += estTokens;
                    List<SemanticHabitClient.PairQuestion> questions = new ArrayList<>();
                    int idx = 0;
                    for (PendingPair pair : batch) {
                        idx++;
                        questions.add(new SemanticHabitClient.PairQuestion(
                                "q" + idx,
                                "cand_" + idx,
                                pair.candidateText(),
                                pair.candidateCategory(),
                                "grp_" + idx,
                                pair.repText(),
                                pair.examples(),
                                pair.repCategory()
                        ));
                    }

                    Instant started = Instant.now();
                    SemanticHabitClient.SemanticBatchResponse response = semanticClient.evaluate(
                            new SemanticHabitClient.SemanticBatchRequest(
                                    properties.getJevModel(),
                                    SemanticHabitClient.PROMPT_VERSION,
                                    questions
                            )
                    );
                    Duration elapsed = Duration.between(started, Instant.now());
                    metrics.recordSemanticCall(elapsed, estTokens, response.billedInputTokens());
                    if (response.billedInputTokens() != null) {
                        totalBilledTokens = (totalBilledTokens == null ? 0 : totalBilledTokens) + response.billedInputTokens();
                        quotaReserver.recordBilled(usageMonth, response.billedInputTokens());
                    }

                    if (response.available()) {
                        Instant expiresAt = now.plusSeconds(DECISION_CACHE_TTL_DAYS * 86_400L);
                        for (int i = 0; i < batch.size(); i++) {
                            PendingPair pair = batch.get(i);
                            String qId = "q" + (i + 1);
                            SemanticHabitClient.PairVerdict verdict = response.verdicts()
                                    .getOrDefault(qId, SemanticHabitClient.PairVerdict.invalid(qId));
                            boolean accepted = policy.passesThresholds(verdict);
                            metrics.recordSemanticDecision(verdict.label().name(), properties.isJevShadowOnly());
                            if (verdict.valid()) {
                                newDecisions.add(new PendingDecisionRecord(
                                        pair.fingerprint(),
                                        SpendingTextNormalizer.NORMALIZER_VERSION,
                                        properties.getJevModel(),
                                        SemanticHabitClient.PROMPT_VERSION,
                                        verdict.label(),
                                        verdict.chosenProbability(),
                                        verdict.runnerUpProbability(),
                                        verdict.confidence(),
                                        accepted,
                                        properties.isJevShadowOnly(),
                                        expiresAt
                                ));
                                evaluations.add(new SemanticMergePolicy.CandidateEvaluation(pair.rep(), verdict));
                            }
                        }
                    } else {
                        metrics.recordSemanticDecision("UNAVAILABLE", properties.isJevShadowOnly());
                    }
                } else {
                    metrics.recordSemanticDecision("QUOTA_EXHAUSTED", properties.isJevShadowOnly());
                }
            }

            SemanticMergePolicy.MergeDecision mergeDecision = policy.decide(
                    variant, evaluations, exclusionsByPattern, properties.isJevShadowOnly());
            boolean merged = false;
            if (mergeDecision.applyMerge() && mergeDecision.targetGroupId() != null) {
                for (MutableGroup target : anchorGroups) {
                    if (target.patternId.equals(mergeDecision.targetGroupId())) {
                        Set<String> targetExclusions = exclusionsByPattern.getOrDefault(target.patternId, Set.of());
                        if (policy.canJoinWithoutTransitiveConflict(variant, target.variants, targetExclusions)) {
                            target.mergeIn(bucket, variant);
                            merged = true;
                        }
                        break;
                    }
                }
            }
            if (!merged) {
                anchorGroups.add(MutableGroup.from(bucket, variant));
            }
        }

        List<SpendingPatternAnalyzer.GroupBucket> resolved = new ArrayList<>();
        for (MutableGroup g : anchorGroups) {
            resolved.add(g.toGroupBucket());
        }
        resolved.addAll(categoryBuckets);
        return new ResolutionOutcome(resolved, newDecisions, totalEstimatedTokens, totalBilledTokens);
    }

    private CandidateRetriever.VariantProfile toVariantProfile(SpendingPatternAnalyzer.GroupBucket bucket) {
        SpendingPatternAnalyzer.GroupedExpense first = bucket.members().getFirst();
        return new CandidateRetriever.VariantProfile(
                bucket.canonicalIdentity(),
                first.variantMemberId(),
                first.normalizedNote(),
                first.expense().categoryId(),
                first.expense().categoryName()
        );
    }

    public interface QuotaReserver {
        boolean tryReserve(String usageMonth, int estimatedTokens);

        void recordBilled(String usageMonth, int billedTokens);
    }

    public record PendingDecisionRecord(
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

    public record ResolutionOutcome(
            List<SpendingPatternAnalyzer.GroupBucket> groups,
            List<PendingDecisionRecord> newDecisions,
            int tokensEstimated,
            Integer tokensBilled
    ) {
    }

    private record PendingPair(
            String fingerprint,
            CandidateRetriever.GroupRepresentative rep,
            String candidateText,
            String candidateCategory,
            String repText,
            String repCategory,
            List<String> examples
    ) {
        int textLength() {
            return candidateText.length() + repText.length()
                    + (candidateCategory == null ? 0 : candidateCategory.length())
                    + (repCategory == null ? 0 : repCategory.length())
                    + examples.stream().mapToInt(String::length).sum();
        }
    }

    private static final class MutableGroup {
        final String patternId;
        final String canonicalIdentity;
        final String fallbackLabel;
        final List<SpendingPatternAnalyzer.GroupedExpense> members;
        final List<CandidateRetriever.VariantProfile> variants;
        final Map<String, String> examples;

        private MutableGroup(
                String patternId,
                String canonicalIdentity,
                String fallbackLabel,
                List<SpendingPatternAnalyzer.GroupedExpense> members,
                List<CandidateRetriever.VariantProfile> variants
        ) {
            this.patternId = patternId;
            this.canonicalIdentity = canonicalIdentity;
            this.fallbackLabel = fallbackLabel;
            this.members = new ArrayList<>(members);
            this.variants = new ArrayList<>(variants);
            this.examples = new LinkedHashMap<>();
            for (CandidateRetriever.VariantProfile v : variants) {
                if (!v.normalized().displaySample().isBlank() && this.examples.size() < 3) {
                    this.examples.put(v.canonicalKey(), v.normalized().displaySample());
                }
            }
        }

        static MutableGroup from(SpendingPatternAnalyzer.GroupBucket bucket, CandidateRetriever.VariantProfile variant) {
            return new MutableGroup(
                    bucket.patternId(),
                    bucket.canonicalIdentity(),
                    bucket.fallbackLabel(),
                    bucket.members(),
                    List.of(variant)
            );
        }

        void mergeIn(SpendingPatternAnalyzer.GroupBucket other, CandidateRetriever.VariantProfile variant) {
            this.members.addAll(other.members());
            this.variants.add(variant);
            if (!variant.normalized().displaySample().isBlank() && this.examples.size() < 3) {
                this.examples.putIfAbsent(variant.canonicalKey(), variant.normalized().displaySample());
            }
        }

        CandidateRetriever.GroupRepresentative toRepresentative() {
            CandidateRetriever.VariantProfile lead = variants.getFirst();
            return new CandidateRetriever.GroupRepresentative(
                    patternId,
                    canonicalIdentity,
                    lead.normalized(),
                    lead.categoryId(),
                    lead.categoryName(),
                    List.copyOf(examples.values())
            );
        }

        SpendingPatternAnalyzer.GroupBucket toGroupBucket() {
            return new SpendingPatternAnalyzer.GroupBucket(
                    patternId,
                    canonicalIdentity,
                    RadarTypes.EvidenceType.NOTE,
                    null,
                    fallbackLabel,
                    true,
                    members
            );
        }
    }
}
