package com.equio.backend.insights.services;

import com.equio.backend.insights.config.RadarProperties;
import com.equio.backend.insights.domain.RadarTypes;
import com.equio.backend.insights.domain.SpendingPatternAnalyzer;
import com.equio.backend.insights.domain.SpendingTextNormalizer;
import com.equio.backend.insights.infrastructure.RadarMetrics;
import com.equio.backend.insights.repositories.SpendingRadarRepository;
import com.equio.backend.shared.security.FinancialConcurrencyGuard;
import com.equio.backend.shared.security.RlsContext;
import com.equio.backend.users.services.ProfilePreferencesService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class RadarEvaluationCoordinatorTest {
    private static final Instant NOW = Instant.parse("2026-12-01T05:10:00Z");
    private static final LocalDate CLOSING_DAY = LocalDate.of(2026, 11, 30);

    private SpendingRadarRepository repository;
    private RadarEligibilityService eligibilityService;
    private RadarSemanticOrchestrator semanticOrchestrator;
    private ProfilePreferencesService profilePreferencesService;
    private RlsContext rls;
    private FinancialConcurrencyGuard concurrencyGuard;
    private RadarEvaluationCoordinator coordinator;
    private final RadarProperties properties = new RadarProperties();

    @BeforeEach
    void setUp() {
        repository = mock(SpendingRadarRepository.class);
        eligibilityService = mock(RadarEligibilityService.class);
        semanticOrchestrator = mock(RadarSemanticOrchestrator.class);
        profilePreferencesService = mock(ProfilePreferencesService.class);
        rls = mock(RlsContext.class);
        concurrencyGuard = mock(FinancialConcurrencyGuard.class);

        PlatformTransactionManager txManager = new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                return new SimpleTransactionStatus();
            }

            @Override
            public void commit(TransactionStatus status) {
            }

            @Override
            public void rollback(TransactionStatus status) {
            }
        };

        properties.setApiEnabled(true);
        properties.setGenerationEnabled(true);
        properties.setAllowedUserIds(List.of(1L));
        coordinator = new RadarEvaluationCoordinator(
                repository,
                eligibilityService,
                semanticOrchestrator,
                profilePreferencesService,
                rls,
                concurrencyGuard,
                properties,
                new RadarAccessPolicy(properties),
                new RadarMetrics(new SimpleMeterRegistry()),
                Clock.fixed(NOW, ZoneOffset.UTC),
                txManager
        );
    }

    @Test
    void refusesRemovedUsersAndStopsPollingWhenPilotIsClosed() {
        properties.setAllowedUserIds(List.of(2L));
        assertEquals(RadarEvaluationCoordinator.EvaluationRunOutcome.DISCARDED_DISABLED,
                coordinator.processClaimedUser(1L, UUID.randomUUID()));
        properties.setAllowedUserIds(List.of());
        assertEquals(0, coordinator.processDueBatch());
        properties.setAllowedUserIds(List.of(1L));
        properties.setApiEnabled(false);
        assertEquals(0, coordinator.processDueBatch());
        verifyNoInteractions(repository, eligibilityService, semanticOrchestrator);
    }

    @Test
    void skipsSemanticProcessingForShortHistory() {
        UUID lease = UUID.randomUUID();
        when(repository.holdsActiveLease(eq(1L), eq(lease), any())).thenReturn(true, false);
        when(repository.findPreferences(1L)).thenReturn(Optional.of(activePreferences(1L, 0L)));
        when(profilePreferencesService.findPreferences(1L))
                .thenReturn(new ProfilePreferencesService.Preferences("es", "PEN"));
        when(eligibilityService.loadEligibleExpenses(eq(1L), any(), eq(0L), any()))
                .thenReturn(new RadarEligibilityService.EligibleSnapshot(List.of(), "d".repeat(64)));
        coordinator.processClaimedUser(1L, lease);
        verifyNoInteractions(semanticOrchestrator);
        verify(repository, never()).findAllActiveSemanticDecisions(anyLong(), any());
    }

    @Test
    void discardsEvaluationWhenLeaseIsLostBeforePhase3Commit() {
        UUID lease = UUID.randomUUID();
        var pref = activePreferences(1L, 0L);
        var expenses = sampleHabitExpenses();
        var snapshot = new RadarEligibilityService.EligibleSnapshot(expenses, "a".repeat(64));

        when(repository.holdsActiveLease(eq(1L), eq(lease), any())).thenReturn(true, false);
        when(repository.findPreferences(1L)).thenReturn(Optional.of(pref));
        when(profilePreferencesService.findPreferences(1L)).thenReturn(new ProfilePreferencesService.Preferences("es", "PEN"));
        when(repository.findExclusions(1L)).thenReturn(List.of());
        when(repository.findAllPatternStates(1L)).thenReturn(List.of());
        when(repository.findAllActiveSemanticDecisions(eq(1L), any())).thenReturn(Map.of());
        when(eligibilityService.loadEligibleExpenses(eq(1L), any(), eq(0L), any())).thenReturn(snapshot);
        when(semanticOrchestrator.resolveGroups(eq(1L), any(), any(), anyBoolean(), any(), any(), any(), any()))
                .thenReturn(new RadarSemanticOrchestrator.ResolutionOutcome(
                        SpendingPatternAnalyzer.buildBaselineBuckets(expenses, new SpendingTextNormalizer(), c -> "v1_" + "a".repeat(64)),
                        List.of(), 0, null));

        var outcome = coordinator.processClaimedUser(1L, lease);
        assertEquals(RadarEvaluationCoordinator.EvaluationRunOutcome.DISCARDED_LEASE_LOST, outcome);
        verify(repository, never()).insertNotificationIfNew(any(), any(), anyLong(), any(), any(), anyInt(), any());
    }

    @Test
    void discardsAndCancelsScheduleWhenUserDisablesRadarDuringInference() {
        UUID lease = UUID.randomUUID();
        var activePref = activePreferences(1L, 0L);
        var disabledPref = new SpendingRadarRepository.PreferencesRow(
                1L, RadarTypes.RadarFrequency.DISABLED, "America/Lima", null, null, null,
                false, null, null, null, null, 1L);
        var expenses = sampleHabitExpenses();
        var snapshot = new RadarEligibilityService.EligibleSnapshot(expenses, "b".repeat(64));

        when(repository.holdsActiveLease(eq(1L), eq(lease), any())).thenReturn(true, true);
        when(repository.findPreferences(1L)).thenReturn(Optional.of(activePref), Optional.of(disabledPref));
        when(profilePreferencesService.findPreferences(1L)).thenReturn(new ProfilePreferencesService.Preferences("es", "PEN"));
        when(repository.findExclusions(1L)).thenReturn(List.of());
        when(repository.findAllPatternStates(1L)).thenReturn(List.of());
        when(repository.findAllActiveSemanticDecisions(eq(1L), any())).thenReturn(Map.of());
        when(eligibilityService.loadEligibleExpenses(eq(1L), any(), eq(0L), any())).thenReturn(snapshot);
        when(semanticOrchestrator.resolveGroups(eq(1L), any(), any(), anyBoolean(), any(), any(), any(), any()))
                .thenReturn(new RadarSemanticOrchestrator.ResolutionOutcome(
                        SpendingPatternAnalyzer.buildBaselineBuckets(expenses, new SpendingTextNormalizer(), c -> "v1_" + "a".repeat(64)),
                        List.of(), 0, null));

        var outcome = coordinator.processClaimedUser(1L, lease);
        assertEquals(RadarEvaluationCoordinator.EvaluationRunOutcome.DISCARDED_DISABLED, outcome);
        verify(repository).completeScheduleRun(eq(1L), eq(lease), eq(false), isNull(), any());
        verify(repository, never()).insertNotificationIfNew(any(), any(), anyLong(), any(), any(), anyInt(), any());
    }

    @Test
    void recordsTerminalFailureAndAdvancesScheduleAfterMaxRetries() {
        UUID lease = UUID.randomUUID();
        var activePref = activePreferences(1L, 0L);
        when(repository.claimDueUsers(any(), anyInt(), anyInt(), eq(List.of(1L))))
                .thenReturn(List.of(new SpendingRadarRepository.ScheduleClaim(1L, lease, 5)));
        when(repository.holdsActiveLease(eq(1L), eq(lease), any())).thenThrow(new RuntimeException("transient boom"));
        when(repository.findPreferences(1L)).thenReturn(Optional.of(activePref));

        int processed = coordinator.processDueBatch();
        assertEquals(0, processed);
        verify(repository).insertEvaluationIfNew(
                any(), eq(1L), eq(CLOSING_DAY), any(), any(),
                eq(RadarTypes.EvaluationOutcome.FAILED_TERMINAL), eq("MAX_RETRIES_EXCEEDED"),
                eq(0), eq(0), isNull(), isNull(), any());
        verify(repository).completeScheduleRun(eq(1L), eq(lease), eq(true), any(), any());
    }

    private SpendingRadarRepository.PreferencesRow activePreferences(long userId, long version) {
        return new SpendingRadarRepository.PreferencesRow(
                userId, RadarTypes.RadarFrequency.BIWEEKLY, "America/Lima", CLOSING_DAY,
                new BigDecimal("10.00"), "PEN", false, null, NOW.minusSeconds(60), CLOSING_DAY, null, version);
    }

    private List<RadarTypes.EligibleExpense> sampleHabitExpenses() {
        List<RadarTypes.EligibleExpense> list = new ArrayList<>();
        long id = 1;
        for (int i = 0; i < 12; i++) {
            list.add(new RadarTypes.EligibleExpense(id++, 0L, CLOSING_DAY.minusDays(i * 2L + 1).atTime(12, 0),
                    new BigDecimal("40.00"), "Varios " + i, null, null));
        }
        for (int i = 0; i < 6; i++) {
            list.add(new RadarTypes.EligibleExpense(id++, 0L, CLOSING_DAY.minusDays(i * 3L).atTime(9, 0),
                    new BigDecimal("10.00"), "Café", 1L, "Alimentación"));
        }
        return list;
    }
}
