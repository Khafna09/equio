package com.equio.backend.insights.services;

import com.equio.backend.insights.config.RadarProperties;
import com.equio.backend.insights.domain.CandidateRetriever;
import com.equio.backend.insights.domain.RadarCandidateSelector;
import com.equio.backend.insights.domain.RadarEvidenceSanitizer;
import com.equio.backend.insights.domain.RadarTypes;
import com.equio.backend.insights.domain.RadarWordingResolver;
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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
        return resolveGroups(userId, expenses, exclusions, userJevConsent, cachedDecisions, quotaReserver, now, null);
    }

    ResolutionOutcome resolveGroups(long userId, List<RadarTypes.EligibleExpense> expenses,
            List<RadarTypes.UserExclusion> exclusions, boolean userJevConsent,
            Map<String, SpendingRadarRepository.CachedSemanticDecision> cachedDecisions,
            QuotaReserver quotaReserver, Instant now, AlertContext context) {
        return resolve(userId, expenses, exclusions, userJevConsent, cachedDecisions, quotaReserver,
                now, properties.isJevShadowOnly(), null, context);
    }

    // An isolated simulation may show the proposed groups even during a shadow pilot.
    // It never publishes a notification or saves preview decisions in the production cache.
    ResolutionOutcome simulate(long userId, List<RadarTypes.EligibleExpense> expenses,
            List<RadarTypes.UserExclusion> exclusions, boolean useJev, QuotaReserver quotaReserver,
            Instant now, List<Comparison> comparisons) {
        return simulate(userId, expenses, exclusions, useJev, quotaReserver, now, comparisons, null);
    }

    ResolutionOutcome simulate(long userId, List<RadarTypes.EligibleExpense> expenses,
            List<RadarTypes.UserExclusion> exclusions, boolean useJev, QuotaReserver quotaReserver,
            Instant now, List<Comparison> comparisons, AlertContext context) {
        return resolve(userId, expenses, exclusions, useJev, Map.of(), quotaReserver, now, false, comparisons, context);
    }

    record Comparison(String candidate, String reference, String verdict, double probability,
                      double confidence, double margin, boolean passed, boolean grouped, Review review) {}

    record Review(String verdict, double probability, double confidence, double margin,
                  boolean impact, boolean rival, String evidence) {}
    private enum ReviewReason { IMPACT, RIVAL, BORDERLINE }
    private record ReviewedPair(PendingPair pair, SemanticHabitClient.PairVerdict verdict, boolean passed,
                                Review review) {}

    private ResolutionOutcome resolve(long userId, List<RadarTypes.EligibleExpense> expenses,
            List<RadarTypes.UserExclusion> exclusions, boolean userJevConsent,
            Map<String, SpendingRadarRepository.CachedSemanticDecision> cachedDecisions,
            QuotaReserver quotaReserver, Instant now, boolean shadowOnly, List<Comparison> comparisons, AlertContext context) {
        var exact = SpendingPatternAnalyzer.buildBaselineBuckets(
                expenses,
                normalizer,
                canonical -> identityService.patternId(userId, canonical)
        );

        var exclusionsByPattern = SemanticMergePolicy.indexExclusionsByPattern(exclusions);
        var wording = RadarWordingResolver.resolve(exact, exclusionsByPattern, context == null ? Map.of() : context.states());
        var baselineBuckets = wording.groups();
        boolean runSemantic = properties.isJevConfigured() && userJevConsent;
        if (!runSemantic) {
            return new ResolutionOutcome(baselineBuckets, List.of(), 0, null);
        }

        SemanticMergePolicy policy = new SemanticMergePolicy(
                properties.getJevMinProbability(),
                properties.getJevMinConfidence(),
                properties.getJevMinMargin()
        );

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

        // Score all bounded comparisons before spending any quota. Representatives stay
        // fixed for the entire run, including when another variant later joins their group.
        var anchors = new ArrayList<CandidateRetriever.GroupRepresentative>();
        var signals = new HashMap<String, LocalSignals>();
        var variants = new HashMap<String, CandidateRetriever.VariantProfile>();
        var evaluations = new HashMap<String, List<SemanticMergePolicy.CandidateEvaluation>>();
        var pending = new ArrayList<PendingPair>();
        var lexicalCoverage = new java.util.HashSet<String>();
        var direct = new LinkedHashMap<PendingPair, SemanticHabitClient.PairVerdict>();
        var retriever = new CandidateRetriever(noteBuckets.stream()
                .map(b -> b.members().getFirst().normalizedNote().asciiFolded()).toList());
        int rotation = 0;
        for (var bucket : noteBuckets) {
            var variant = toVariantProfile(bucket);
            variants.put(bucket.patternId(), variant);
            if (variant.normalized().genericMerchant()) continue;
            var local = LocalSignals.from(bucket, context,
                    exclusionsByPattern.getOrDefault(bucket.patternId(), Set.of()));
            signals.put(bucket.patternId(), local);
            // A resolved wording pair stays anchored. Do not move its members through a third note.
            var state = context == null ? null : context.states().get(bucket.patternId());
            if (wording.joinedRoots().contains(bucket.patternId()) || exclusionsByPattern.containsKey(bucket.patternId())
                    || (state != null && (state.muted() || state.necessary()))) {
                anchors.add(MutableGroup.from(bucket, variant).toRepresentative());
                continue;
            }
            var reps = anchors.stream().filter(rep -> policy.preCheck(variant, rep,
                    exclusionsByPattern.getOrDefault(rep.groupId(), Set.of())).allowed()).toList();
            var retrieval = retriever.retrieve(variant, reps, properties.getJevMaxLexicalCandidates(),
                    properties.getJevMaxSemanticCandidates(), rotation++,
                    rep -> -local.explorationPriority(signals.get(rep.groupId())), wording.joinedRoots());
            metrics.recordSkippedCandidates(retrieval.skippedPairs());
            anchors.add(MutableGroup.from(bucket, variant).toRepresentative());
            var choices = new ArrayList<PendingPair>();
            var exploration = new ArrayList<PendingPair>();
            for (var sc : retrieval.candidates()) {
                var rep = sc.representative();
                var anchor = signals.get(rep.groupId());
                // Give alternatives without lexical overlap their own chance against
                // spelling variants, but only with independent contextual support.
                boolean lexical = sc.source() == CandidateRetriever.CandidateSource.LEXICAL;
                double priority = lexical ? local.lexicalPriority(anchor, sc.lexicalScore())
                        : local.explorationPriority(anchor);
                var pair = preparePair(userId, bucket.patternId(), variant, rep, priority, lexical,
                        !lexical && local.supportsReview(anchor) && local.canFormHabit(anchor),
                        lexical || local.supportsReview(anchor));
                if (pair == null) continue;
                var cached = cachedDecisions == null ? null : cachedDecisions.get(pair.fingerprint());
                if (cached != null && cached.shadowOnly() == properties.isJevShadowOnly()
                        && cached.expiresAt().isAfter(now)) {
                    var prior = new SemanticHabitClient.PairVerdict(pair.fingerprint(),
                            cached.decision(), cached.chosenProbability(), cached.runnerUpProbability(),
                            cached.confidence(), true);
                    boolean isReview = SemanticHabitClient.REVIEW_VERSION.equals(cached.promptVersion());
                    boolean reviewRejected = isReview && !cached.acceptedForMerge();
                    // Never replay a failed confirmation (e.g. 0.91 SAME_HABIT < 0.92) as a direct merge at 0.90.
                    if (!reviewRejected || cached.decision() != RadarTypes.SemanticLabel.SAME_HABIT) {
                        pair.record(evaluations, prior);
                    }
                    if (!isReview && policy.passesThresholds(prior)) {
                        direct.put(pair, prior);
                    }
                } else {
                    if (lexical && sc.lexicalScore() >= 0.50 && local.canFormHabit(anchor)) {
                        lexicalCoverage.add(bucket.patternId());
                        lexicalCoverage.add(rep.groupId());
                    }
                    (lexical ? choices : exploration).add(pair);
                }
            }
            // The strongest contextual match does not lose its slot to a spelling correction.
            for (var lane : List.of(choices, exploration)) {
                lane.sort(Comparator.comparingDouble(PendingPair::priority).reversed());
                for (int i = 0; i < lane.size(); i++) {
                    var pair = lane.get(i).penalized(i);
                    pending.add(pair);
                }
            }
        }
        // Spend exploration slots on notes that would otherwise lack a plausible text match.
        // Covered pairs can still compete in the ordinary queue.
        pending.replaceAll(pair -> pair.contextual() && lexicalCoverage.contains(pair.patternId())
                && lexicalCoverage.contains(pair.rep().groupId()) ? pair.withoutExplorationSlot() : pair);
        diversifyExplorationByAnchor(pending);
        pending.sort(Comparator.comparingDouble(PendingPair::priority).reversed());
        var reviewed = new ArrayList<ReviewedPair>();
        var plan = new GroupPlan(noteBuckets, categoryBuckets, variants, policy, exclusionsByPattern);
        var impact = new ImpactCheck(context, plan, expenses, exclusions, direct);
        var usage = evaluateBatches(pending, evaluations, quotaReserver, policy, now, comparisons, reviewed,
                noteBuckets.size() > MAX_QUESTIONS_PER_BATCH, impact);

        var finalGroups = plan.build(evaluations, shadowOnly);
        var membership = finalGroups.membership();
        if (comparisons != null) {
            for (var review : reviewed) {
                var pair = review.pair();
                var verdict = review.verdict();
                boolean grouped = membership.get(pair.patternId()).equals(membership.get(pair.rep().groupId()));
                comparisons.add(new Comparison(pair.candidateText(), pair.repText(),
                        verdict.valid() ? verdict.label().name() : "INVALID", verdict.chosenProbability(),
                        verdict.confidence(), verdict.margin(), review.passed(), grouped, review.review()));
            }
        }
        return new ResolutionOutcome(finalGroups.groups(), usage.newDecisions(), usage.tokensEstimated(), usage.tokensBilled(),
                usage.input(), usage.output(), usage.batches(), usage.first(), usage.second());
    }

    record AlertContext(RadarTypes.RadarWindow window, String currency, java.math.BigDecimal limit,
                        String unit, Map<String, RadarTypes.PatternPreferenceSnapshot> states) {
        List<String> top(List<SpendingPatternAnalyzer.GroupBucket> groups,
                         List<RadarTypes.EligibleExpense> expenses, List<RadarTypes.UserExclusion> exclusions) {
            var result = new SpendingPatternAnalyzer().analyze(new SpendingPatternAnalyzer.AnalysisInput(
                    window, currency, limit, unit, expenses, groups, exclusions));
            return new RadarCandidateSelector().select(result.groups(), states).winners().stream()
                    .map(RadarTypes.AnalyzedGroup::patternId).toList();
        }
    }

    private record Grouping(List<SpendingPatternAnalyzer.GroupBucket> groups, Map<String, String> membership,
                            Set<String> rivalSources) {}

    private record GroupPlan(List<SpendingPatternAnalyzer.GroupBucket> noteBuckets,
                             List<SpendingPatternAnalyzer.GroupBucket> categoryBuckets,
                             Map<String, CandidateRetriever.VariantProfile> variants, SemanticMergePolicy policy,
                             Map<String, Set<String>> exclusionsByPattern) {
        Grouping build(Map<String, List<SemanticMergePolicy.CandidateEvaluation>> evaluations, boolean shadowOnly) {
            var roots = new LinkedHashMap<String, MutableGroup>();
            var membership = new HashMap<String, String>();
            var rivalSources = new HashSet<String>();
            for (var bucket : noteBuckets) {
                var variant = variants.get(bucket.patternId());
                // Never redirect a verdict through an already merged member (A~B~C).
                var direct = evaluations.getOrDefault(bucket.patternId(), List.of()).stream()
                        .filter(e -> roots.containsKey(e.group().groupId())).toList();
                var decision = policy.decide(variant, direct, exclusionsByPattern, shadowOnly);
                if (decision.hasRivalConflict()) rivalSources.add(bucket.patternId());
                var target = roots.get(decision.targetGroupId());
                if (decision.applyMerge() && target != null
                        && policy.canJoinWithoutTransitiveConflict(variant, target.variants,
                                exclusionsByPattern.getOrDefault(target.patternId, Set.of()))
                        && !hasFailedDirectSiblingEvaluation(bucket.patternId(), target.patternId,
                                target.memberPatternIds, evaluations, policy)) {
                    target.mergeIn(bucket, variant);
                    membership.put(bucket.patternId(), target.patternId);
                } else {
                    roots.put(bucket.patternId(), MutableGroup.from(bucket, variant));
                    membership.put(bucket.patternId(), bucket.patternId());
                }
            }
            var resolved = new ArrayList<SpendingPatternAnalyzer.GroupBucket>();
            roots.values().forEach(g -> resolved.add(g.toGroupBucket()));
            resolved.addAll(categoryBuckets);
            return new Grouping(resolved, membership, rivalSources);
        }

        // Prevent star-merges (B~A and C~A pulling B and C together) when a direct evaluation
        // between the joining candidate and an already-merged member failed thresholds.
        private static boolean hasFailedDirectSiblingEvaluation(
                String candidateId,
                String rootId,
                Set<String> memberPatternIds,
                Map<String, List<SemanticMergePolicy.CandidateEvaluation>> evaluations,
                SemanticMergePolicy policy
        ) {
            if (memberPatternIds.size() <= 1) {
                return false;
            }
            for (String memberId : memberPatternIds) {
                if (memberId.equals(rootId) || memberId.equals(candidateId)) {
                    continue;
                }
                if (hasFailedDirectPair(candidateId, memberId, evaluations, policy)
                        || hasFailedDirectPair(memberId, candidateId, evaluations, policy)) {
                    return true;
                }
            }
            return false;
        }

        private static boolean hasFailedDirectPair(
                String sourceId,
                String targetId,
                Map<String, List<SemanticMergePolicy.CandidateEvaluation>> evaluations,
                SemanticMergePolicy policy
        ) {
            for (var eval : evaluations.getOrDefault(sourceId, List.of())) {
                if (eval.group().groupId().equals(targetId)
                        && eval.verdict() != null
                        && eval.verdict().valid()
                        && !policy.passesThresholds(eval.verdict())) {
                    return true;
                }
            }
            return false;
        }
    }

    private PendingPair preparePair(long userId, String patternId, CandidateRetriever.VariantProfile variant,
                                    CandidateRetriever.GroupRepresentative rep, double priority, boolean lexical,
                                    boolean contextual, boolean reviewSupported) {
        var candidate = sanitizer.sanitizeVariant(variant.normalized().displaySample());
        var reference = sanitizer.sanitizeVariant(rep.normalized().displaySample());
        if (candidate.isEmpty() || reference.isEmpty()) {
            metrics.recordSemanticDecision("SKIPPED_SENSITIVE", properties.isJevShadowOnly());
            return null;
        }
        String category = sanitizer.sanitizeCategory(variant.categoryName()).orElse(null);
        String referenceCategory = sanitizer.sanitizeCategory(rep.categoryName()).orElse(null);
        String context = String.join("\u001f", candidate.get(), reference.get(),
                category == null ? "" : category, referenceCategory == null ? "" : referenceCategory,
                properties.isJevSecondPass() + ":" + reviewSupported + ":" + properties.getJevMinProbability()
                        + ":" + properties.getJevMinConfidence() + ":" + properties.getJevMinMargin());
        String fingerprint = identityService.semanticDecisionFingerprint(userId, SpendingTextNormalizer.NORMALIZER_VERSION,
                properties.getJevModel(), SemanticHabitClient.PROMPT_VERSION, properties.isJevShadowOnly(),
                variant.canonicalKey(), rep.canonicalKey(), context);
        return new PendingPair(patternId, priority, lexical, contextual, fingerprint, rep, candidate.get(), category,
                reference.get(), referenceCategory, reviewSupported);
    }

    // Prevent a single frequent anchor from monopolizing non-lexical exploration pairs.
    private static final int MAX_EXPLORATION_PER_ANCHOR = 3;

    private static void diversifyExplorationByAnchor(List<PendingPair> pending) {
        var byAnchor = new HashMap<String, List<Integer>>();
        for (int i = 0; i < pending.size(); i++) {
            var pair = pending.get(i);
            if (!pair.lexical()) {
                byAnchor.computeIfAbsent(pair.rep().groupId(), ignored -> new ArrayList<>()).add(i);
            }
        }
        for (var indices : byAnchor.values()) {
            indices.sort(Comparator.comparingDouble((Integer i) -> pending.get(i).priority()).reversed()
                    .thenComparing(i -> pending.get(i).patternId()));
            for (int rank = 0; rank < indices.size(); rank++) {
                int idx = indices.get(rank);
                var pair = pending.get(idx);
                if (rank >= MAX_EXPLORATION_PER_ANCHOR) {
                    pending.set(idx, pair.withoutExplorationSlot().withPriority(pair.priority() - 1.0 - 0.15 * rank));
                } else if (rank > 0) {
                    pending.set(idx, pair.withPriority(pair.priority() - 0.25 * rank));
                }
            }
        }
    }

    // A~B and B~C justify asking about A/C, never accepting that merge automatically.
    // Only promote pairs that already passed retrieval, privacy and exclusion checks.
    private static void prioritizeBatch(List<PendingPair> remaining,
            Map<String, List<SemanticMergePolicy.CandidateEvaluation>> evaluations, SemanticMergePolicy policy,
            double floor) {
        var matches = new HashMap<String, Set<String>>();
        evaluations.forEach((id, results) -> {
            for (var result : results) {
                if (policy.passesThresholds(result.verdict())) {
                    matches.computeIfAbsent(id, ignored -> new java.util.HashSet<>()).add(result.group().groupId());
                }
            }
        });
        var direct = new ArrayList<PendingPair>();
        PendingPair contextual = null;
        for (var pair : remaining) {
            var intermediate = matches.getOrDefault(pair.patternId(), Set.of());
            if (intermediate.stream().anyMatch(id -> matches.getOrDefault(id, Set.of()).contains(pair.rep().groupId()))) {
                direct.add(pair);
                if (direct.size() == MAX_QUESTIONS_PER_BATCH) break;
            } else if (contextual == null && pair.contextual() && pair.priority() >= Math.max(floor, 0.40)) {
                contextual = pair;
            }
        }
        if (!direct.isEmpty()) {
            remaining.removeAll(direct);
            for (int i = 0; i < direct.size(); i++) {
                var pair = direct.get(i);
                remaining.add(i, pair.withPriority(Math.max(floor, pair.priority())));
            }
        }
        // Explore one differently named routine at the end of a full batch. A
        // partial batch must not lose its strongest pair to a context-only guess.
        if (contextual != null && direct.size() < MAX_QUESTIONS_PER_BATCH
                && remaining.indexOf(contextual) >= MAX_QUESTIONS_PER_BATCH) {
            remaining.remove(contextual);
            remaining.add(MAX_QUESTIONS_PER_BATCH - 1, contextual);
        }
    }

    private record ReviewTargets(List<PendingPair> pairs, Set<String> rivalSources) {}

    private record ImpactCheck(AlertContext context, GroupPlan plan,
                               List<RadarTypes.EligibleExpense> expenses, List<RadarTypes.UserExclusion> exclusions,
                               Map<PendingPair, SemanticHabitClient.PairVerdict> direct) {
        // Compare provisional groups with the same evaluation using confirmed links only.
        ReviewTargets affected(Map<String, List<SemanticMergePolicy.CandidateEvaluation>> evaluations) {
            if (direct.isEmpty()) return new ReviewTargets(List.of(), Set.of());
            var provisional = plan.build(evaluations, false);
            if (context == null) {
                var rivals = provisional.rivalSources();
                return new ReviewTargets(direct.keySet().stream()
                        .filter(pair -> rivals.contains(pair.patternId())).toList(), rivals);
            }
            var confirmed = new HashMap<>(evaluations);
            for (var pair : direct.keySet()) {
                confirmed.computeIfPresent(pair.patternId(), (key, values) -> values.stream()
                        .filter(e -> !e.group().groupId().equals(pair.rep().groupId())).toList());
            }
            var after = context.top(provisional.groups(), expenses, exclusions);
            var baseline = plan.build(confirmed, false);
            var before = context.top(baseline.groups(), expenses, exclusions);
            var pairs = direct.keySet().stream().filter(pair -> {
                String root = pair.rep().groupId();
                String source = pair.patternId();
                // A tie can prevent a valid group from forming before it ever reaches the top three.
                if (provisional.rivalSources().contains(source)) return true;
                String priorRoot = baseline.membership().get(source);
                // An alternative link can also displace a confirmed member through a rival tie.
                boolean displaced = !priorRoot.equals(provisional.membership().get(source))
                        && (before.contains(priorRoot) || after.contains(priorRoot));
                return displaced || (root.equals(provisional.membership().get(source))
                        && (after.contains(root) || before.contains(root)));
            }).sorted(Comparator.comparing((PendingPair p) -> provisional.rivalSources().contains(p.patternId()))
                    .thenComparing(Comparator.comparingDouble(PendingPair::priority).reversed())).toList();
            return new ReviewTargets(pairs, provisional.rivalSources());
        }

        // Remove affected edges before the network call: failure or exhausted quota cannot publish them.
        List<PendingPair> extract(Map<String, List<SemanticMergePolicy.CandidateEvaluation>> evaluations,
                                  Map<PendingPair, SemanticHabitClient.PairVerdict> initial,
                                  Map<PendingPair, ReviewReason> reasons,
                                  List<PendingDecisionRecord> decisions, List<ReviewedPair> reviewed) {
            var affected = affected(evaluations);
            for (var pair : affected.pairs()) {
                reasons.put(pair, affected.rivalSources().contains(pair.patternId()) ? ReviewReason.RIVAL : ReviewReason.IMPACT);
                initial.put(pair, direct.remove(pair));
                evaluations.get(pair.patternId()).removeIf(e -> e.group().groupId().equals(pair.rep().groupId()));
                decisions.removeIf(d -> d.fingerprint().equals(pair.fingerprint()));
                reviewed.removeIf(r -> r.pair().equals(pair));
            }
            return affected.pairs();
        }
    }

    private BatchUsage evaluateBatches(List<PendingPair> pending,
            Map<String, List<SemanticMergePolicy.CandidateEvaluation>> evaluations, QuotaReserver quotaReserver,
            SemanticMergePolicy policy, Instant now, List<Comparison> comparisons,
            List<ReviewedPair> reviewed, boolean filterPriority, ImpactCheck impact) {
        String month = YearMonth.from(now.atZone(ZoneOffset.UTC)).toString();
        var decisions = new ArrayList<PendingDecisionRecord>();
        PassUsage first = PassUsage.EMPTY, second = PassUsage.EMPTY;
        var confirmations = new ArrayList<PendingPair>();
        var initial = new HashMap<PendingPair, SemanticHabitClient.PairVerdict>();
        var reasons = new HashMap<PendingPair, ReviewReason>();
        var resolvedRivals = new HashSet<PendingPair>();
        int reviewCursor = 0;
        int limit = properties.getJevMaxTokensPerRun();
        double floor = filterPriority ? 0.40 : Double.NEGATIVE_INFINITY;
        long spent = 0;
        int cursor = 0;
        String stopReason = "RUN_LIMIT";
        while (true) {
            if (cursor < pending.size()) {
                prioritizeBatch(pending.subList(cursor, pending.size()), evaluations, policy, floor);
            }
            // Even a single long review batch can exceed a fifth of the run budget.
            int primaryBudget = limit;
            if (properties.isJevSecondPass()) {
                var outstanding = confirmations.subList(reviewCursor, confirmations.size());
                int minimum = limit / 5;
                var anticipated = new ArrayList<>(impact.direct().keySet());
                anticipated.addAll(outstanding);
                // Only rebuild the provisional top three if the minimum might fall short.
                if (!impact.direct().isEmpty() && reviewEstimate(anticipated) > minimum) {
                    anticipated.clear();
                    anticipated.addAll(impact.affected(evaluations).pairs());
                    anticipated.addAll(outstanding);
                }
                primaryBudget -= Math.max(minimum, reviewEstimate(anticipated));
            }
            boolean primaryFits = cursor < pending.size() && pending.get(cursor).priority() >= floor
                    && spent + sanitizer.estimateTokens(1, pending.get(cursor).textLength()) <= primaryBudget;
            if (!primaryFits && properties.isJevSecondPass()) {
                var affected = impact.extract(evaluations, initial, reasons, decisions, reviewed);
                confirmations.addAll(reviewCursor, affected);
            }
            if (cursor == pending.size() && reviewCursor == confirmations.size()) break;
            boolean review = !primaryFits && reviewCursor < confirmations.size();
            var queue = review ? confirmations : pending;
            int start = review ? reviewCursor : cursor;
            int ceiling = primaryFits ? primaryBudget : limit;
            int chars = 0;
            int count = 0;
            int estimate = 0;
            while (start + count < queue.size() && count < MAX_QUESTIONS_PER_BATCH) {
                if (!review && queue.get(start + count).priority() < floor) break;
                chars += queue.get(start + count).textLength();
                int next = sanitizer.estimateTokens(count + 1, chars);
                if (spent + next > ceiling) break;
                estimate = next;
                count++;
            }
            if (count == 0) break;
            if (!quotaReserver.tryReserve(month, estimate)) {
                stopReason = "RESERVATION_DENIED";
                break;
            }
            var batch = queue.subList(start, start + count);
            if (review) reviewCursor += count;
            else cursor += count;
            spent += estimate;
            var questions = new ArrayList<SemanticHabitClient.PairQuestion>();
            for (var pair : batch) {
                int i = questions.size() + 1;
                questions.add(new SemanticHabitClient.PairQuestion("q" + i, "cand_" + i,
                        pair.candidateText(), pair.candidateCategory(), "grp_" + i,
                        pair.repText(), List.of(), pair.repCategory()));
            }
            Instant started = Instant.now();
            var response = semanticClient.evaluate(new SemanticHabitClient.SemanticBatchRequest(
                    properties.getJevModel(), review ? SemanticHabitClient.REVIEW_VERSION
                            : SemanticHabitClient.PROMPT_VERSION, questions));
            if (review) second = second.add(estimate, count, response);
            else first = first.add(estimate, count, response);
            // Jev bills input tokens only (output tokens are free); charge billable input to quota & run cap.
            Integer billedInput = response.billedInputTokens();
            metrics.recordSemanticCall(Duration.between(started, Instant.now()), estimate, billedInput);
            if (billedInput != null) {
                spent += Math.max(0, billedInput - estimate);
                quotaReserver.recordBilled(month, billedInput, estimate);
            }
            if (!response.available()) {
                for (var pair : batch) {
                    if (review) reviewed.add(unconfirmed(pair, initial.get(pair), "UNAVAILABLE", reasons.get(pair)));
                    else pair.skip(comparisons, "UNAVAILABLE");
                }
                metrics.recordSemanticDecision("UNAVAILABLE", properties.isJevShadowOnly());
                stopReason = "PROVIDER_STOP";
                break;
            }
            for (int i = 0; i < count; i++) {
                var pair = batch.get(i);
                String id = questions.get(i).questionId();
                var verdict = response.verdicts().getOrDefault(id, SemanticHabitClient.PairVerdict.invalid(id));
                metrics.recordSemanticDecision(verdict.label().name(), properties.isJevShadowOnly());
                boolean borderline = !review && properties.isJevSecondPass() && verdict.valid()
                        && verdict.label() == RadarTypes.SemanticLabel.SAME_HABIT
                        && verdict.chosenProbability() >= 0.80
                        && !policy.passesThresholds(verdict);
                if (borderline && pair.reviewSupported()) {
                    initial.put(pair, verdict);
                    reasons.put(pair, ReviewReason.BORDERLINE);
                    confirmations.add(pair);
                    continue;
                }
                boolean accepted = policy.passesThresholds(verdict)
                        && (!review || verdict.chosenProbability() >= 0.92);
                if (accepted && !review) impact.direct().put(pair, verdict);
                var reason = reasons.get(pair);
                if (review && reason == ReviewReason.RIVAL && (accepted || policy.rulesOutRival(verdict))) {
                    resolvedRivals.add(pair);
                }
                if (comparisons != null) {
                    if (review) {
                        reviewed.add(new ReviewedPair(pair, initial.get(pair), accepted,
                                new Review(verdict.valid() ? verdict.label().name() : "INVALID",
                                        verdict.chosenProbability(), verdict.confidence(), verdict.margin(),
                                        reason == ReviewReason.IMPACT, reason == ReviewReason.RIVAL, verdict.evidence())));
                    } else if (borderline) {
                        reviewed.add(unconfirmed(pair, verdict, "LOCAL_VETO", ReviewReason.BORDERLINE));
                    } else {
                        reviewed.add(new ReviewedPair(pair, verdict, accepted, null));
                    }
                }
                // Persist valid review outcomes (including rejections with acceptedForMerge=false) so
                // rejected pairs are not paid for every cycle; never feed a rejected SAME_HABIT into evaluations.
                if (verdict.valid()) {
                    decisions.removeIf(d -> d.fingerprint().equals(pair.fingerprint()));
                    decisions.add(new PendingDecisionRecord(pair.fingerprint(), SpendingTextNormalizer.NORMALIZER_VERSION,
                            properties.getJevModel(), review ? SemanticHabitClient.REVIEW_VERSION
                                    : SemanticHabitClient.PROMPT_VERSION, verdict.label(),
                            verdict.chosenProbability(), verdict.runnerUpProbability(), verdict.confidence(), accepted,
                            properties.isJevShadowOnly(), now.plusSeconds(DECISION_CACHE_TTL_DAYS * 86_400L)));
                    if (!review || accepted || verdict.label() != RadarTypes.SemanticLabel.SAME_HABIT) {
                        pair.record(evaluations, verdict);
                    }
                }
            }
        }
        if (cursor < pending.size()) {
            if (pending.get(cursor).priority() >= floor) metrics.recordSemanticDecision(stopReason, properties.isJevShadowOnly());
            for (; cursor < pending.size(); cursor++) {
                var pair = pending.get(cursor);
                pair.skip(comparisons, pair.priority() < floor ? "LOW_PRIORITY" : stopReason);
            }
        }
        // A missing or inconclusive rival answer cannot turn the other option into a winner.
        // Rebuild after blocking: a rejection can reveal another provisional alert.
        while (properties.isJevSecondPass()) {
            var blocked = new HashSet<String>();
            reasons.forEach((pair, reason) -> {
                if (reason == ReviewReason.RIVAL && !resolvedRivals.contains(pair)) blocked.add(pair.patternId());
            });
            if (!blocked.isEmpty()) {
                blocked.forEach(evaluations::remove);
                var fingerprints = new HashSet<String>();
                for (var pair : pending) {
                    if (blocked.contains(pair.patternId())) fingerprints.add(pair.fingerprint());
                }
                impact.direct().keySet().removeIf(p -> blocked.contains(p.patternId()));
                decisions.removeIf(d -> fingerprints.contains(d.fingerprint()));
            }
            var affected = impact.extract(evaluations, initial, reasons, decisions, reviewed);
            if (affected.isEmpty()) break;
            confirmations.addAll(affected);
        }
        for (; reviewCursor < confirmations.size(); reviewCursor++) {
            var pair = confirmations.get(reviewCursor);
            reviewed.add(unconfirmed(pair, initial.get(pair), stopReason, reasons.get(pair)));
        }
        int batches = first.batches() + second.batches();
        Integer input = batches == 0 ? null : sumKnown(first.input(), second.input());
        Integer output = batches == 0 ? null : sumKnown(first.output(), second.output());
        return new BatchUsage(decisions, first.estimated() + second.estimated(), input,
                input, output, batches, first, second);
    }

    private int reviewEstimate(List<PendingPair> pairs) {
        int total = 0;
        for (int start = 0; start < pairs.size(); start += MAX_QUESTIONS_PER_BATCH) {
            var batch = pairs.subList(start, Math.min(pairs.size(), start + MAX_QUESTIONS_PER_BATCH));
            total += sanitizer.estimateTokens(batch.size(), batch.stream().mapToInt(PendingPair::textLength).sum());
        }
        return total;
    }

    private static ReviewedPair unconfirmed(PendingPair pair, SemanticHabitClient.PairVerdict initial, String reason,
                                             ReviewReason trigger) {
        return new ReviewedPair(pair, initial, false, new Review(reason, 0, 0, 0,
                trigger == ReviewReason.IMPACT, trigger == ReviewReason.RIVAL, null));
    }

    public record PassUsage(int batches, int pairs, int estimated, Integer input, Integer output) {
        static final PassUsage EMPTY = new PassUsage(0, 0, 0, 0, 0);

        PassUsage add(int estimate, int count, SemanticHabitClient.SemanticBatchResponse response) {
            return new PassUsage(batches + 1, pairs + count, estimated + estimate,
                    sumKnown(input, response.billedInputTokens()), sumKnown(output, response.billedOutputTokens()));
        }
    }

    private static Integer sumKnown(Integer a, Integer b) {
        return a == null || b == null ? null : Math.addExact(a, b);
    }

    private record BatchUsage(List<PendingDecisionRecord> newDecisions, int tokensEstimated, Integer tokensBilled,
                              Integer input, Integer output, int batches, PassUsage first, PassUsage second) {}

    // Local ranking only. No prices, dates or transaction counts go to the provider.
    private record LocalSignals(double price, double hourX, double hourY, int count, Long category,
                                int currentCount, int days) {
        static LocalSignals from(SpendingPatternAnalyzer.GroupBucket bucket, AlertContext context,
                                 Set<String> exclusions) {
            var rows = bucket.members();
            double median = SpendingPatternAnalyzer.exactMedian(rows.stream()
                    .map(m -> m.expense().amount()).sorted().toList()).doubleValue();
            double x = 0, y = 0;
            int current = 0, days = 0;
            for (var row : rows) {
                double angle = row.expense().date().getHour() * Math.PI / 12;
                x += Math.cos(angle);
                y += Math.sin(angle);
                var expense = row.expense();
                if (context != null && context.window().blockIndex(expense.localDate()) == 0
                        && (context.limit() == null || expense.amount().compareTo(context.limit()) <= 0)
                        && !exclusions.contains(row.variantMemberId()) && !exclusions.contains("mov_" + expense.id())) {
                    current++;
                    // One bit per day in the current 30-day window; repeated payments count once for span.
                    days |= 1 << (int) (expense.localDate().toEpochDay() - context.window().block0Start().toEpochDay());
                }
            }
            return new LocalSignals(median, x / rows.size(), y / rows.size(), rows.size(), categoryOf(bucket),
                    context == null ? -1 : current, days);
        }

        boolean canFormHabit(LocalSignals anchor) {
            if (currentCount < 0) return count >= 2 && anchor.count >= 3;
            int union = days | anchor.days;
            return currentCount > 0 && anchor.currentCount > 0
                    && currentCount + anchor.currentCount >= RadarTypes.MIN_HABIT_PURCHASES
                    && Integer.bitCount(union) >= RadarTypes.MIN_HABIT_DISTINCT_DATES
                    && 31 - Integer.numberOfLeadingZeros(union) - Integer.numberOfTrailingZeros(union)
                    >= RadarTypes.MIN_HABIT_SPAN_DAYS;
        }

        double relevance(LocalSignals anchor) {
            if (currentCount < 0) return 0;
            if (currentCount == 0 && anchor.currentCount == 0) return -0.65;
            if (currentCount == 0 || anchor.currentCount == 0) return -0.15;
            // Different explicit categories should not earn a frequency bonus
            // just because two unrelated purchases share a word. Missing is neutral.
            if (category != null && anchor.category != null && !category.equals(anchor.category)) return 0;
            // Two variants may still need a third to qualify: don't veto smaller pairs.
            if (!canFormHabit(anchor)) return 0.10;
            // As in the alert selector, count distinct days, not repeated payments.
            int extraDays = Integer.bitCount(days | anchor.days) - RadarTypes.MIN_HABIT_DISTINCT_DATES;
            return 0.30 + 0.05 * Math.min(4, extraDays);
        }

        double lexicalPriority(LocalSignals anchor, double lexical) {
            return lexical + 0.35 * affinity(anchor) + relevance(anchor);
        }

        double explorationPriority(LocalSignals anchor) {
            return 0.55 * affinity(anchor) + Math.min(0.30, relevance(anchor)) + (supportsReview(anchor) ? 0 : -0.25);
        }

        // Without lexical overlap, price alone cannot justify a second opinion.
        boolean supportsReview(LocalSignals anchor) {
            double ratio = Math.min(price, anchor.price) / Math.max(price, anchor.price);
            boolean sameCategory = category != null && category.equals(anchor.category);
            boolean similarHours = hourX * anchor.hourX + hourY * anchor.hourY >= 0.5;
            return (sameCategory && similarHours) || (ratio >= 0.65 && (sameCategory || similarHours));
        }

        double affinity(LocalSignals anchor) {
            double ratio = Math.min(price, anchor.price) / Math.max(price, anchor.price);
            double time = Math.max(0, hourX * anchor.hourX + hourY * anchor.hourY);
            double categorySignal = category == null || anchor.category == null ? 0
                    : category.equals(anchor.category) ? 0.14 : -0.18;
            return 0.36 * ratio + 0.26 * time + categorySignal
                    + 0.15 * Math.min(1, anchor.count / 15.0) + 0.06 * Math.min(1, count / 3.0);
        }

    }

    private static Long categoryOf(SpendingPatternAnalyzer.GroupBucket bucket) {
        var categories = bucket.members().stream().map(m -> m.expense().categoryId())
                .filter(java.util.Objects::nonNull).distinct().limit(2).toList();
        return categories.size() == 1 ? categories.getFirst() : null;
    }

    private CandidateRetriever.VariantProfile toVariantProfile(SpendingPatternAnalyzer.GroupBucket bucket) {
        SpendingPatternAnalyzer.GroupedExpense first = bucket.members().getFirst();
        Long category = categoryOf(bucket);
        String name = category == null ? null : bucket.members().stream().map(m -> m.expense())
                .filter(e -> category.equals(e.categoryId())).map(RadarTypes.EligibleExpense::categoryName)
                .filter(java.util.Objects::nonNull).findFirst().orElse(null);
        return new CandidateRetriever.VariantProfile(
                bucket.canonicalIdentity(),
                first.variantMemberId(),
                first.normalizedNote(),
                category, name
        );
    }

    public interface QuotaReserver {
        boolean tryReserve(String usageMonth, int estimatedTokens);

        void recordBilled(String usageMonth, int billedTokens, int reserved);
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
            Integer tokensBilled, Integer input, Integer output, int batches, PassUsage first, PassUsage second
    ) {
        public ResolutionOutcome(List<SpendingPatternAnalyzer.GroupBucket> groups,
                List<PendingDecisionRecord> decisions, int estimated, Integer billed) {
            this(groups, decisions, estimated, billed, null, null, 0, PassUsage.EMPTY, PassUsage.EMPTY);
        }
    }

    private record PendingPair(
            String patternId, double priority, boolean lexical, boolean contextual,
            String fingerprint,
            CandidateRetriever.GroupRepresentative rep,
            String candidateText,
            String candidateCategory,
            String repText,
            String repCategory, boolean reviewSupported
    ) {
        PendingPair penalized(int rank) {
            return withPriority(priority - 0.12 * rank);
        }

        PendingPair withoutExplorationSlot() {
            return new PendingPair(patternId, priority, lexical, false, fingerprint, rep, candidateText,
                    candidateCategory, repText, repCategory, reviewSupported);
        }

        PendingPair withPriority(double value) {
            return new PendingPair(patternId, value, lexical, contextual, fingerprint, rep, candidateText,
                    candidateCategory, repText, repCategory, reviewSupported);
        }

        void record(Map<String, List<SemanticMergePolicy.CandidateEvaluation>> evaluations,
                    SemanticHabitClient.PairVerdict verdict) {
            evaluations.computeIfAbsent(patternId, ignored -> new ArrayList<>())
                    .add(new SemanticMergePolicy.CandidateEvaluation(rep, verdict));
        }

        void skip(List<Comparison> comparisons, String reason) {
            if (comparisons != null) comparisons.add(new Comparison(candidateText, repText, reason, 0, 0, 0, false, false, null));
        }

        int textLength() {
            return candidateText.length() + repText.length()
                    + (candidateCategory == null ? 0 : candidateCategory.length())
                    + (repCategory == null ? 0 : repCategory.length());
        }
    }

    private static final class MutableGroup {
        final String patternId;
        final String canonicalIdentity;
        final String fallbackLabel;
        final List<SpendingPatternAnalyzer.GroupedExpense> members;
        final List<CandidateRetriever.VariantProfile> variants;
        final Set<String> memberPatternIds;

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
            this.memberPatternIds = new HashSet<>(Set.of(patternId));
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
            this.memberPatternIds.add(other.patternId());
        }

        CandidateRetriever.GroupRepresentative toRepresentative() {
            CandidateRetriever.VariantProfile lead = variants.getFirst();
            return new CandidateRetriever.GroupRepresentative(
                    patternId,
                    canonicalIdentity,
                    lead.normalized(),
                    lead.categoryId(),
                    lead.categoryName(),
                    List.of()
            );
        }

        SpendingPatternAnalyzer.GroupBucket toGroupBucket() {
            return new SpendingPatternAnalyzer.GroupBucket(
                    patternId,
                    canonicalIdentity,
                    RadarTypes.EvidenceType.NOTE,
                    null,
                    fallbackLabel,
                    !variants.getFirst().normalized().genericMerchant(),
                    members
            );
        }
    }
}
