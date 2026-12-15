package com.equio.backend.insights.services;

import com.equio.backend.insights.config.RadarProperties;
import com.equio.backend.insights.domain.RadarTypes;
import com.equio.backend.insights.domain.SemanticHabitClient;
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
import java.util.Base64;
import java.util.List;
import java.util.Map;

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
            public void recordBilled(String usageMonth, int billedTokens) {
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
                280,
                null
        ));

        var outcome = orchestrator.resolveGroups(1L, sampleCafeAndLatte(), List.of(), true, Map.of(), alwaysAllowQuota(), NOW);
        assertEquals(2, outcome.groups().size());
        assertEquals(1, outcome.newDecisions().size());
        assertTrue(outcome.newDecisions().getFirst().shadowOnly());
        assertEquals(280, outcome.tokensBilled());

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

        // Tighter thresholds must apply to the original scores, not an invented perfect verdict.
        properties.setJevMinProbability(0.98);
        assertEquals(2, orchestrator.resolveGroups(1L, expenses, List.of(), true, cached, alwaysAllowQuota(), NOW)
                .groups().size());
        verify(client, times(1)).evaluate(any());
        properties.setJevMinProbability(0.92);

        // User exclusion vetoes merge even with cached SAME_HABIT
        String cafePatternId = identityService.patternId(1L, "note:cafe");
        String latteMemberId = identityService.patternId(1L, "variant:latte");
        var exclusion = List.of(new RadarTypes.UserExclusion(
                cafePatternId, latteMemberId, RadarTypes.ExclusionScope.VARIANT, null));
        var vetoed = orchestrator.resolveGroups(1L, expenses, exclusion, true, cached, alwaysAllowQuota(), NOW);
        assertEquals(2, vetoed.groups().size());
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
            public void recordBilled(String usageMonth, int billedTokens) {
            }
        };
    }
}
