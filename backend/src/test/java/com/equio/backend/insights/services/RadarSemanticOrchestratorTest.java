package com.equio.backend.insights.services;

import com.equio.backend.insights.config.RadarProperties;
import com.equio.backend.insights.domain.RadarEvidenceSanitizer;
import com.equio.backend.insights.domain.RadarTypes;
import com.equio.backend.insights.domain.SemanticHabitClient;
import com.equio.backend.insights.domain.SpendingPatternAnalyzer;
import com.equio.backend.insights.infrastructure.JevHabitClient;
import com.equio.backend.insights.domain.SpendingTextNormalizer;
import com.equio.backend.insights.infrastructure.RadarMetrics;
import com.equio.backend.insights.repositories.SpendingRadarRepository;
import com.equio.backend.shared.security.SensitiveDataHasher;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class RadarSemanticOrchestratorTest {
    private static final Instant NOW = Instant.parse("2026-12-14T12:00:00Z");

    private SemanticHabitClient client;
    private RadarProperties properties;
    private RadarIdentityService identityService;
    private RadarMetrics metrics;
    private RadarSemanticOrchestrator orchestrator;

    @BeforeEach
    void setUp() {
        client = mock(SemanticHabitClient.class);
        properties = new RadarProperties();
        properties.setJevEnabled(true);
        properties.setJevApiKey("test-key");
        properties.setJevModel("jev-latest");
        properties.setJevShadowOnly(false);

        String keyB64 = Base64.getEncoder().encodeToString("0123456789abcdef0123456789abcdef".getBytes());
        identityService = new RadarIdentityService(new SensitiveDataHasher(keyB64));
        metrics = new RadarMetrics(new SimpleMeterRegistry());
        orchestrator = new RadarSemanticOrchestrator(client, properties, identityService, metrics);
    }

    @Test
    void skipsExternalClientWithoutUserConsentOrWhenQuotaExhausted() {
        var expenses = sampleCafeAndLatte();
        var noConsent = orchestrator.resolveGroups(1L, expenses, List.of(), false, Map.of(), alwaysAllowQuota(), NOW);
        assertEquals(2, noConsent.groups().size());
        verifyNoInteractions(client);

        var exhaustedQuota = new RadarSemanticOrchestrator.QuotaReserver() {
            @Override
            public boolean tryReserve(String usageMonth, int estimatedTokens) {
                return false;
            }

            @Override
            public void recordBilled(String usageMonth, int billedTokens, int reserved) {
            }
        };
        var noQuota = orchestrator.resolveGroups(1L, expenses, List.of(), true, Map.of(), exhaustedQuota, NOW);
        assertEquals(2, noQuota.groups().size());
        verifyNoInteractions(client);
    }

    @Test
    void filtersGroupExamplesAsWellAsPrimaryText() {
        var expenses = sampleCafeAndLatte().stream().map(e -> new RadarTypes.EligibleExpense(
                e.id(), 0L, e.localDate().atTime(9, 0), e.amount(),
                e.id() <= 3 ? "Cafe private@example.org" : "Latte", 1L, "Alimentación")).toList();
        when(client.evaluate(any())).thenAnswer(invocation -> {
            SemanticHabitClient.SemanticBatchRequest request = invocation.getArgument(0);
            assertFalse(request.questions().toString().contains("private@example.org"));
            return SemanticHabitClient.SemanticBatchResponse.unavailable("offline");
        });
        orchestrator.resolveGroups(1L, expenses, List.of(), true, Map.of(), alwaysAllowQuota(), NOW);
        verify(client).evaluate(any());
    }

    @Test
    void shadowModeRecordsDecisionWithoutMergingUserVisibleGroups() {
        properties.setJevShadowOnly(true);
        when(client.evaluate(any())).thenReturn(new SemanticHabitClient.SemanticBatchResponse(
                true,
                Map.of("q1", new SemanticHabitClient.PairVerdict("q1", RadarTypes.SemanticLabel.SAME_HABIT, 0.96, 0.02, 0.92, true)),
                280, 35,
                null
        ));

        var quota = mock(RadarSemanticOrchestrator.QuotaReserver.class);
        when(quota.tryReserve(anyString(), anyInt())).thenReturn(true);
        var outcome = orchestrator.resolveGroups(1L, sampleCafeAndLatte(), List.of(), true, Map.of(), quota, NOW);
        assertEquals(2, outcome.groups().size());
        assertEquals(1, outcome.newDecisions().size());
        assertTrue(outcome.newDecisions().getFirst().shadowOnly());
        // Only billable input tokens count toward tokensBilled and quota reservation; output is tracked separately.
        assertEquals(280, outcome.tokensBilled());
        assertEquals(280, outcome.input());
        assertEquals(35, outcome.output());
        verify(quota).recordBilled(eq("2026-12"), eq(280), anyInt());
        assertEquals(1, outcome.batches());

        var p = outcome.newDecisions().getFirst();
        var cached = Map.of(p.fingerprint(), new SpendingRadarRepository.CachedSemanticDecision(
                p.fingerprint(), p.normalizerVersion(), p.modelName(), p.promptVersion(), p.decision(),
                p.chosenProbability(), p.runnerUpProbability(), p.confidence(), p.acceptedForMerge(), true, p.expiresAt()));
        properties.setJevShadowOnly(false);
        when(client.evaluate(any())).thenReturn(SemanticHabitClient.SemanticBatchResponse.unavailable("offline"));
        var live = orchestrator.resolveGroups(1L, sampleCafeAndLatte(), List.of(), true, cached, alwaysAllowQuota(), NOW);
        assertEquals(2, live.groups().size());
        verify(client, times(2)).evaluate(any());
    }

    @Test
    void mergesWhenLiveAndReusesCachedDecisionWhileRespectingUserExclusions() {
        when(client.evaluate(any())).thenReturn(new SemanticHabitClient.SemanticBatchResponse(
                true,
                Map.of("q1", new SemanticHabitClient.PairVerdict("q1", RadarTypes.SemanticLabel.SAME_HABIT, 0.96, 0.02, 0.92, true)),
                250,
                null
        ));

        var expenses = sampleCafeAndLatte();
        var merged = orchestrator.resolveGroups(1L, expenses, List.of(), true, Map.of(), alwaysAllowQuota(), NOW);
        assertEquals(1, merged.groups().size());
        assertEquals(5, merged.groups().getFirst().members().size());
        verify(client, times(1)).evaluate(any());

        // Cached decision avoids calling external provider again
        var pending = merged.newDecisions().getFirst();
        var cached = Map.of(pending.fingerprint(), new SpendingRadarRepository.CachedSemanticDecision(
                pending.fingerprint(), pending.normalizerVersion(), pending.modelName(), pending.promptVersion(),
                pending.decision(), pending.chosenProbability(), pending.runnerUpProbability(), pending.confidence(),
                pending.acceptedForMerge(), false, NOW.plusSeconds(3600)));
        var fromCache = orchestrator.resolveGroups(1L, expenses, List.of(), true, cached, alwaysAllowQuota(), NOW);
        assertEquals(1, fromCache.groups().size());
        verify(client, times(1)).evaluate(any());

        // A changed threshold invalidates the fingerprint. A failed recheck must not revive the cached link.
        properties.setJevMinProbability(0.98);
        when(client.evaluate(any())).thenReturn(SemanticHabitClient.SemanticBatchResponse.unavailable("offline"));
        assertEquals(2, orchestrator.resolveGroups(1L, expenses, List.of(), true, cached, alwaysAllowQuota(), NOW)
                .groups().size());
        verify(client, times(2)).evaluate(any());
        properties.setJevMinProbability(0.92);

        // User exclusion vetoes merge even with cached SAME_HABIT
        String cafePatternId = identityService.patternId(1L, "note:cafe");
        String latteMemberId = identityService.patternId(1L, "variant:latte");
        var exclusion = List.of(new RadarTypes.UserExclusion(
                cafePatternId, latteMemberId, RadarTypes.ExclusionScope.VARIANT, null));
        var vetoed = orchestrator.resolveGroups(1L, expenses, exclusion, true, cached, alwaysAllowQuota(), NOW);
        assertEquals(2, vetoed.groups().size());
    }

    @Test
    void shortNotesSeparatePackagedCoffeeAndPreserveShadowBaseline() {
        when(client.evaluate(any())).thenAnswer(call -> {
            SemanticHabitClient.SemanticBatchRequest request = call.getArgument(0);
            var answers = new java.util.HashMap<String, SemanticHabitClient.PairVerdict>();
            for (var q : request.questions()) {
                assertFalse(q.toString().contains("molido"));
                answers.put(q.questionId(), new SemanticHabitClient.PairVerdict(q.questionId(),
                        RadarTypes.SemanticLabel.SAME_HABIT, 0.97, 0.02, 0.95, true));
            }
            return new SemanticHabitClient.SemanticBatchResponse(true, answers, 100, null);
        });
        properties.setJevShadowOnly(true);
        verifyCoffeeCase(orchestrator, 6, 60);
        var comparisons = new java.util.ArrayList<RadarSemanticOrchestrator.Comparison>();
        var simulated = orchestrator.simulate(1L,
                RadarPreviewService.samples(RadarPreviewService.Source.COFFEE, LocalDate.of(2026, 12, 14)),
                List.of(), true, alwaysAllowQuota(), NOW, comparisons);
        assertEquals(3, comparisons.size()); // direct pairs are planned before any merges
        assertTrue(comparisons.stream().allMatch(RadarSemanticOrchestrator.Comparison::passed));
        assertEquals(2, simulated.groups().size());
        assertTrue(properties.isJevShadowOnly());
        properties.setJevShadowOnly(false);
        verifyCoffeeCase(orchestrator, 10, 106);
    }

    @Test
    void distinguishesRunCapReservationDenialAndProviderFailure() {
        var expenses = RadarPreviewService.samples(RadarPreviewService.Source.COFFEE, LocalDate.of(2026, 12, 14));
        var log = new java.util.ArrayList<RadarSemanticOrchestrator.Comparison>();
        properties.setJevMaxTokensPerRun(850);
        when(client.evaluate(any())).thenReturn(new SemanticHabitClient.SemanticBatchResponse(
                true, Map.of(), 530, 190, null));
        var result = orchestrator.simulate(1, expenses, List.of(), true, alwaysAllowQuota(), NOW, log);
        assertTrue(result.tokensEstimated() <= 850);
        assertEquals(530, result.tokensBilled());
        assertEquals(190, result.output());
        assertEquals(2, log.stream().filter(c -> c.verdict().equals("RUN_LIMIT")).count());
        assertEquals(1, log.stream().filter(c -> c.verdict().equals("INVALID")).count());
        assertTrue(log.stream().allMatch(c -> c.candidate() != null && c.reference() != null));
        log.clear();
        var denied = mock(RadarSemanticOrchestrator.QuotaReserver.class);
        orchestrator.simulate(1, expenses, List.of(), true, denied, NOW, log);
        assertEquals(3, log.stream().filter(c -> c.verdict().equals("RESERVATION_DENIED")).count());
        verify(client).evaluate(any());
        log.clear();
        when(client.evaluate(any())).thenReturn(SemanticHabitClient.SemanticBatchResponse.unavailable("offline"));
        orchestrator.simulate(1, expenses, List.of(), true, alwaysAllowQuota(), NOW, log);
        assertEquals(1, log.stream().filter(c -> c.verdict().equals("UNAVAILABLE")).count());
        assertEquals(2, log.stream().filter(c -> c.verdict().equals("PROVIDER_STOP")).count());
    }

    @Test
    void promotesDirectVerificationButNeverInfersThroughAnIntermediateVariant() {
        var rows = new java.util.ArrayList<RadarTypes.EligibleExpense>();
        var notes = List.of("Café", "Café", "Café", "Cafecito", "Cafecito", "Cafesito",
                "arroz 250 g", "trigo 250 g", "avena 250 g", "azucar 250 g", "quinua 250 g", "sal 250 g");
        for (String note : notes) {
            rows.add(new RadarTypes.EligibleExpense(rows.size() + 1L, 0L,
                    LocalDate.of(2026, 12, 14).minusDays(rows.size()).atTime(note.equals("Cafesito") ? 21 : 9, 0),
                    // Keep the second lexical candidate below 0.40 until the two links are known.
                    BigDecimal.valueOf(note.equals("Cafesito") ? 1 : 10), note, null, null));
        }
        for (boolean agree : List.of(false, true)) {
            var directBatch = new java.util.concurrent.atomic.AtomicInteger();
            var batches = new java.util.concurrent.atomic.AtomicInteger();
            doAnswer(call -> {
                SemanticHabitClient.SemanticBatchRequest request = call.getArgument(0);
                var answers = new java.util.HashMap<String, SemanticHabitClient.PairVerdict>();
                int batch = batches.incrementAndGet();
                for (var q : request.questions()) {
                    boolean direct = q.candidateText().equalsIgnoreCase("cafesito")
                            && q.groupRepresentativeText().equalsIgnoreCase("café");
                    if (direct) directBatch.set(batch);
                    var label = q.candidateText().startsWith("Caf") && (!direct || agree)
                            ? RadarTypes.SemanticLabel.SAME_HABIT : RadarTypes.SemanticLabel.DIFFERENT;
                    answers.put(q.questionId(), new SemanticHabitClient.PairVerdict(q.questionId(),
                            label, 0.99, 0.01, 0.99, true));
                }
                return new SemanticHabitClient.SemanticBatchResponse(true, answers, 500, null);
            }).when(client).evaluate(any());
            var result = orchestrator.simulate(1, rows, List.of(), true, alwaysAllowQuota(), NOW, new java.util.ArrayList<>());
            assertTrue(directBatch.get() > 1);
            assertEquals(agree ? 6 : 5, result.groups().getFirst().members().size());
            assertEquals(500 * batches.get(), result.tokensBilled());
            assertEquals(500 * batches.get(), result.input());
            assertNull(result.output());
        }
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "RADAR_LIVE_FIXTURE", matches = "true")
    void liveCoffeeFixtureWithSyntheticNotesOnly() {
        String key = System.getenv("EQUIO_RADAR_JEV_API_KEY");
        assertTrue(key != null && !key.isBlank(), "Missing fixture key");
        properties.setJevApiKey(key);
        var live = new RadarSemanticOrchestrator(new JevHabitClient(properties), properties, identityService, metrics);
        verifyCoffeeCase(live, 10, 106);
    }

    private void verifyCoffeeCase(RadarSemanticOrchestrator engine, int count, int subtotal) {
        LocalDate end = LocalDate.of(2026, 12, 14);
        var expenses = new java.util.ArrayList<RadarTypes.EligibleExpense>();
        String[] notes = {"Café", "Latte", "Capuchino", "Café molido 250 g"};
        int[][] ages = {{0, 3, 6, 9, 12, 14}, {1, 8}, {4, 10}, {2, 11}};
        int[] prices = {10, 11, 12, 14};
        for (int i = 0; i < notes.length; i++) {
            for (int age : ages[i]) {
                expenses.add(new RadarTypes.EligibleExpense(expenses.size() + 1L, 0L,
                        end.minusDays(age).atTime(9, 0), BigDecimal.valueOf(prices[i]), notes[i], null, null));
            }
        }
        var result = engine.resolveGroups(1L, expenses, List.of(), true, Map.of(), alwaysAllowQuota(), NOW);
        var analysis = new SpendingPatternAnalyzer().analyze(new SpendingPatternAnalyzer.AnalysisInput(
                RadarTypes.RadarWindow.closingOn(end), "PEN", BigDecimal.valueOf(15), "PEN",
                expenses, result.groups(), List.of()));
        var coffee = analysis.groups().stream().filter(g -> g.includedCount() >= 4).findFirst().orElseThrow();
        assertEquals(count, coffee.includedCount(), () -> result.newDecisions().toString());
        assertEquals(0, coffee.includedSubtotal().compareTo(BigDecimal.valueOf(subtotal)));
        assertTrue(analysis.groups().stream().anyMatch(g -> g.totalCount() == 2
                && g.totalAmount().compareTo(BigDecimal.valueOf(28)) == 0));
    }

    @Test
    void requiresEvidenceForHighConfidenceAlertAndDropsItWhenBudgetRunsOut() {
        var end = LocalDate.of(2026, 12, 14);
        var rows = RadarPreviewService.samples(RadarPreviewService.Source.COFFEE, end);
        var context = new RadarSemanticOrchestrator.AlertContext(RadarTypes.RadarWindow.closingOn(end),
                "PEN", BigDecimal.valueOf(15), "PEN", Map.of());
        when(client.evaluate(any())).thenAnswer(call -> {
            SemanticHabitClient.SemanticBatchRequest request = call.getArgument(0);
            var answers = new java.util.HashMap<String, SemanticHabitClient.PairVerdict>();
            boolean review = SemanticHabitClient.REVIEW_VERSION.equals(request.promptVersion());
            for (var question : request.questions()) {
                // All three coffee pairs agree in pass 1 (no sibling contradiction); pass 2 confirms only Latte.
                boolean match = !review || (question.groupRepresentativeText().equalsIgnoreCase("café")
                        && question.candidateText().equalsIgnoreCase("latte"));
                answers.put(question.questionId(), new SemanticHabitClient.PairVerdict(question.questionId(),
                        match ? RadarTypes.SemanticLabel.SAME_HABIT : RadarTypes.SemanticLabel.DIFFERENT,
                        0.99, 0.01, 0.99, true, match ? "same_habit" : "conflict"));
            }
            return new SemanticHabitClient.SemanticBatchResponse(true, answers, 500, 80, null);
        });
        var log = new java.util.ArrayList<RadarSemanticOrchestrator.Comparison>();
        var outcome = orchestrator.simulate(1, rows, List.of(), true, alwaysAllowQuota(), NOW, log, context);
        assertEquals(2, outcome.second().pairs());
        assertEquals(2, log.stream().filter(c -> c.review() != null && c.review().impact()).count());
        assertEquals(8, outcome.groups().getFirst().members().size());
        assertEquals(1, outcome.newDecisions().stream().filter(d -> d.acceptedForMerge()
                && SemanticHabitClient.REVIEW_VERSION.equals(d.promptVersion())).count());
        properties.setJevMaxTokensPerRun(1500);
        log.clear();
        var limited = orchestrator.simulate(1, rows, List.of(), true, alwaysAllowQuota(), NOW, log, context);
        assertEquals(0, limited.second().pairs());
        assertEquals(6, limited.groups().getFirst().members().size());
        assertTrue(log.stream().anyMatch(c -> c.review() != null && c.review().verdict().equals("RUN_LIMIT")));
    }

    @Test
    void prioritizesRecurringVariantsBeforeConflictingSharedWordsWithoutCallingJev() {
        var rows = new ArrayList<RadarTypes.EligibleExpense>();
        var end = LocalDate.of(2026, 12, 15);
        // Subset of D002: the same fare and time, but different numbers of recent travel days.
        addPurchases(rows, end, "combi a la chamba", "Transporte", 7, "2.50", 2, 8, 13, 19, 25);
        addPurchases(rows, end, "pasje combi al trabajo", "Transporte", 7, "2.50", 4, 23);
        addPurchases(rows, end, "pasje corredor", "Transporte", 7, "2.50", 9, 21, 34, 46, 59, 71, 84);
        addPurchases(rows, end, "pasaje corredor", "Transporte", 7, "2.50", 4, 16, 28, 41, 54, 66, 79);
        addPurchases(rows, end, "cancha serrana", "Comida", 17, "15", 4, 11, 18, 25);
        addPurchases(rows, end, "pichanga cancha", "Ocio", 20, "10", 2, 30, 58, 86);
        var context = new RadarSemanticOrchestrator.AlertContext(RadarTypes.RadarWindow.closingOn(end),
                "PEN", BigDecimal.valueOf(15), "PEN", Map.of());
        var log = new ArrayList<RadarSemanticOrchestrator.Comparison>();
        var denied = mock(RadarSemanticOrchestrator.QuotaReserver.class);
        var outcome = orchestrator.simulate(4L, rows, List.of(), true, denied,
                Instant.parse("2026-12-16T12:00:00Z"), log, context);
        verifyNoInteractions(client);
        assertEquals(0, outcome.batches());
        var pairs = log.stream().map(c -> Set.of(c.candidate(), c.reference())).toList();
        int combi = pairs.indexOf(Set.of("pasje combi al trabajo", "combi a la chamba"));
        assertTrue(combi >= 0, pairs::toString);
        assertTrue(combi < pairs.indexOf(Set.of("pasje combi al trabajo", "pasje corredor")), pairs::toString);
        assertTrue(combi < pairs.indexOf(Set.of("pichanga cancha", "cancha serrana")), pairs::toString);
    }

    private static void addPurchases(List<RadarTypes.EligibleExpense> rows, LocalDate end, String note,
                                     String category, int hour, String price, int... daysAgo) {
        for (int age : daysAgo) {
            rows.add(new RadarTypes.EligibleExpense(rows.size() + 1, 0L, end.minusDays(age - 1L).atTime(hour, 0),
                    new BigDecimal(price), note, (long) category.hashCode(), category));
        }
    }

    @Test
    void unresolvedRivalsDoNotWinWithoutConfirmation() {
        var end = LocalDate.of(2026, 12, 15);
        var rows = new ArrayList<RadarTypes.EligibleExpense>();
        addPurchases(rows, end, "cafe", "Comida", 8, "6", 2, 6, 11, 16, 23, 28);
        addPurchases(rows, end, "jugo naranja", "Comida", 11, "7", 4, 11, 17, 23);
        addPurchases(rows, end, "jugo de naranja", "Comida", 11, "7.50", 7, 15, 26);
        // Independent histories prevent local consolidation, exposing the D003 conflict to the policy.
        var states = new java.util.HashMap<String, RadarTypes.PatternPreferenceSnapshot>();
        for (String note : List.of("jugo naranja", "jugo de naranja")) {
            var id = identityService.patternId(4L, "note:" + note);
            states.put(id, new RadarTypes.PatternPreferenceSnapshot(id, RadarTypes.EvidenceType.NOTE,
                    null, note, false, false, end.minusDays(7), BigDecimal.TEN, "PEN", null, null));
        }
        var context = new RadarSemanticOrchestrator.AlertContext(RadarTypes.RadarWindow.closingOn(end),
                "PEN", BigDecimal.valueOf(15), "PEN", states);
        record Score(String candidate, String reference, double probability, double runner, double confidence) {}
        var cache = new java.util.HashMap<String, SpendingRadarRepository.CachedSemanticDecision>();
        for (var score : List.of(new Score("jugo de naranja", "jugo naranja", 1, 0, 1),
                new Score("jugo de naranja", "cafe", 0.94, 0.02, 0.92),
                new Score("jugo naranja", "cafe", 0.38, 0.34, 0.17))) {
            var evidence = String.join("\u001f", score.candidate(), score.reference(),
                    "Comida", "Comida", "true:true:0.9:0.85:0.15");
            var fingerprint = identityService.semanticDecisionFingerprint(4L, SpendingTextNormalizer.NORMALIZER_VERSION,
                    properties.getJevModel(), SemanticHabitClient.PROMPT_VERSION, false,
                    "note:" + score.candidate(), "note:" + score.reference(), evidence);
            cache.put(fingerprint, new SpendingRadarRepository.CachedSemanticDecision(fingerprint,
                    SpendingTextNormalizer.NORMALIZER_VERSION, properties.getJevModel(), SemanticHabitClient.PROMPT_VERSION,
                    RadarTypes.SemanticLabel.SAME_HABIT, score.probability(), score.runner(), score.confidence(),
                    score.probability() >= 0.90, false, NOW.plusSeconds(3600)));
        }
        var denied = mock(RadarSemanticOrchestrator.QuotaReserver.class);
        var outcome = orchestrator.resolveGroups(4L, rows, List.of(), true, cache, denied, NOW, context);
        int chars = 2 * "jugo de naranja".length() + "jugo naranja".length() + "cafe".length() + 4 * "Comida".length();
        verify(denied).tryReserve("2026-12", new RadarEvidenceSanitizer().estimateTokens(2, chars));
        verifyNoInteractions(client);
        assertEquals(3, outcome.groups().size());
        assertTrue(outcome.newDecisions().isEmpty());
    }

    @Test
    void cachesReviewRejectionsWithoutReplayingThemAsDirectMerges() {
        var end = LocalDate.of(2026, 12, 14);
        var rows = new ArrayList<RadarTypes.EligibleExpense>();
        addPurchases(rows, end, "Café", "Comida", 9, "10.00", 1, 3, 6, 9, 12, 15);
        addPurchases(rows, end, "Té chai", "Comida", 9, "10.00", 2, 7, 11);
        var context = new RadarSemanticOrchestrator.AlertContext(RadarTypes.RadarWindow.closingOn(end),
                "PEN", BigDecimal.valueOf(15), "PEN", Map.of());

        when(client.evaluate(any())).thenAnswer(call -> {
            SemanticHabitClient.SemanticBatchRequest request = call.getArgument(0);
            boolean review = SemanticHabitClient.REVIEW_VERSION.equals(request.promptVersion());
            // Pass 1 is borderline (0.85); Pass 2 returns SAME_HABIT 0.91 (above 0.90 direct, below 0.92 review).
            double prob = review ? 0.91 : 0.85;
            return new SemanticHabitClient.SemanticBatchResponse(true,
                    Map.of("q1", new SemanticHabitClient.PairVerdict("q1",
                            RadarTypes.SemanticLabel.SAME_HABIT, prob, 0.05, 0.90, true, "same_habit")),
                    400, 40, null);
        });

        var first = orchestrator.resolveGroups(1L, rows, List.of(), true, Map.of(), alwaysAllowQuota(), NOW, context);
        assertEquals(2, first.groups().size());
        assertEquals(1, first.newDecisions().size());
        var rejected = first.newDecisions().getFirst();
        assertEquals(SemanticHabitClient.REVIEW_VERSION, rejected.promptVersion());
        assertFalse(rejected.acceptedForMerge());
        verify(client, times(2)).evaluate(any());

        // Second run with cached rejection must NOT call Jev again and must NOT merge at the lower 0.90 threshold.
        var cache = Map.of(rejected.fingerprint(), new SpendingRadarRepository.CachedSemanticDecision(
                rejected.fingerprint(), rejected.normalizerVersion(), rejected.modelName(), rejected.promptVersion(),
                rejected.decision(), rejected.chosenProbability(), rejected.runnerUpProbability(), rejected.confidence(),
                false, false, NOW.plusSeconds(3600)));
        var second = orchestrator.resolveGroups(1L, rows, List.of(), true, cache, alwaysAllowQuota(), NOW, context);
        assertEquals(2, second.groups().size());
        assertEquals(0, second.batches());
        verify(client, times(2)).evaluate(any());
    }

    @Test
    void capsNonLexicalExplorationPerAnchorToPreventMonopoly() {
        var end = LocalDate.of(2026, 12, 14);
        var rows = new ArrayList<RadarTypes.EligibleExpense>();
        // One huge anchor ("cafe") and 9 unrelated low-lexical notes in the same category/price/hour.
        addPurchases(rows, end, "cafe", "Comida", 9, "6.00", 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12);
        var others = List.of("mazamorra", "tequeño", "humita", "yuquita", "alfajor", "turrón", "quinua", "kiwicha", "maca");
        for (int i = 0; i < others.size(); i++) {
            addPurchases(rows, end, others.get(i), "Comida", 9, "6.00", 1 + i, 5 + i, 10 + i, 15 + i);
        }
        var context = new RadarSemanticOrchestrator.AlertContext(RadarTypes.RadarWindow.closingOn(end),
                "PEN", BigDecimal.valueOf(15), "PEN", Map.of());
        when(client.evaluate(any())).thenAnswer(call -> {
            SemanticHabitClient.SemanticBatchRequest request = call.getArgument(0);
            var answers = new java.util.HashMap<String, SemanticHabitClient.PairVerdict>();
            for (var q : request.questions()) {
                answers.put(q.questionId(), new SemanticHabitClient.PairVerdict(q.questionId(),
                        RadarTypes.SemanticLabel.DIFFERENT, 0.96, 0.02, 0.95, true));
            }
            return new SemanticHabitClient.SemanticBatchResponse(true, answers, 500, 40, null);
        });
        var log = new ArrayList<RadarSemanticOrchestrator.Comparison>();
        orchestrator.simulate(1L, rows, List.of(), true, alwaysAllowQuota(), NOW, log, context);
        long evaluatedAgainstCafe = log.stream()
                .filter(c -> "cafe".equalsIgnoreCase(c.reference())
                        && !"LOW_PRIORITY".equals(c.verdict()) && !"RUN_LIMIT".equals(c.verdict()))
                .count();
        assertTrue(evaluatedAgainstCafe <= 3, "Expected <= 3 exploration pairs against cafe, got " + evaluatedAgainstCafe);
    }

    @Test
    void blocksStarMergeWhenDirectSiblingEvaluationDidNotPass() {
        var end = LocalDate.of(2026, 12, 16);
        var rows = new ArrayList<RadarTypes.EligibleExpense>();
        // Descending counts ensure "pan queso" is root, "pan de queso" merges first, then "pan con queso" is checked.
        addPurchases(rows, end, "pan queso", "Comida", 8, "6.00", 1, 5, 10, 18);
        addPurchases(rows, end, "pan de queso", "Comida", 8, "6.00", 2, 12, 22);
        addPurchases(rows, end, "pan con queso", "Comida", 8, "6.00", 3, 15);
        properties.setJevSecondPass(false);

        when(client.evaluate(any())).thenAnswer(call -> {
            SemanticHabitClient.SemanticBatchRequest request = call.getArgument(0);
            var answers = new java.util.HashMap<String, SemanticHabitClient.PairVerdict>();
            for (var q : request.questions()) {
                var pair = Set.of(q.candidateText().toLowerCase(), q.groupRepresentativeText().toLowerCase());
                boolean siblingPair = pair.equals(Set.of("pan de queso", "pan con queso"));
                if (siblingPair) {
                    answers.put(q.questionId(), new SemanticHabitClient.PairVerdict(
                            q.questionId(), RadarTypes.SemanticLabel.SAME_HABIT, 0.58, 0.28, 0.44, true));
                } else {
                    answers.put(q.questionId(), new SemanticHabitClient.PairVerdict(
                            q.questionId(), RadarTypes.SemanticLabel.SAME_HABIT, 0.99, 0.01, 0.99, true));
                }
            }
            return new SemanticHabitClient.SemanticBatchResponse(true, answers, 400, 40, null);
        });

        var log = new ArrayList<RadarSemanticOrchestrator.Comparison>();
        var result = orchestrator.simulate(1L, rows, List.of(), true, alwaysAllowQuota(), NOW, log);
        assertTrue(log.stream().anyMatch(c ->
                Set.of(c.candidate().toLowerCase(), c.reference().toLowerCase())
                        .equals(Set.of("pan de queso", "pan con queso")) && !c.passed()),
                () -> "Expected failed direct sibling evaluation in log: " + log);
        var sizes = result.groups().stream().map(g -> g.members().size()).sorted().toList();
        assertEquals(List.of(2, 7), sizes, "pan con queso must stay separate from pan queso + pan de queso");
    }

    private List<RadarTypes.EligibleExpense> sampleCafeAndLatte() {
        LocalDate d = LocalDate.of(2026, 11, 20);
        return List.of(
                new RadarTypes.EligibleExpense(1L, 0L, d.atTime(9, 0), new BigDecimal("10.00"), "Café", 1L, "Alimentación"),
                new RadarTypes.EligibleExpense(2L, 0L, d.minusDays(2).atTime(9, 0), new BigDecimal("10.00"), "Café", 1L, "Alimentación"),
                new RadarTypes.EligibleExpense(3L, 0L, d.minusDays(5).atTime(9, 0), new BigDecimal("10.00"), "Café", 1L, "Alimentación"),
                new RadarTypes.EligibleExpense(4L, 0L, d.minusDays(8).atTime(9, 0), new BigDecimal("11.00"), "Latte", 1L, "Alimentación"),
                new RadarTypes.EligibleExpense(5L, 0L, d.minusDays(10).atTime(9, 0), new BigDecimal("11.00"), "Latte", 1L, "Alimentación")
        );
    }

    private RadarSemanticOrchestrator.QuotaReserver alwaysAllowQuota() {
        return new RadarSemanticOrchestrator.QuotaReserver() {
            @Override
            public boolean tryReserve(String usageMonth, int estimatedTokens) {
                return true;
            }

            @Override
            public void recordBilled(String usageMonth, int billedTokens, int reserved) {
            }
        };
    }
}
