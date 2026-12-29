package com.equio.backend.insights.services;

import com.equio.backend.insights.config.RadarProperties;
import com.equio.backend.insights.domain.RadarCadenceCalculator;
import com.equio.backend.insights.domain.RadarCandidateSelector;
import com.equio.backend.insights.domain.RadarTypes;
import com.equio.backend.insights.domain.SpendingPatternAnalyzer;
import com.equio.backend.insights.infrastructure.RadarMetrics;
import com.equio.backend.insights.repositories.SpendingRadarRepository;
import com.equio.backend.shared.security.FinancialConcurrencyGuard;
import com.equio.backend.shared.security.RlsContext;
import com.equio.backend.users.services.ProfilePreferencesService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Stage 7 coordinator implementing the 3-phase consistency protocol:
 * 1) Short read transaction: verify lease, read RLS-scoped snapshot + preferences + data fingerprint.
 * 2) Outside DB transaction: run Stages 2-6 (pure analysis + optional Jev calls without holding connections).
 * 3) Short write transaction: lock user via FinancialConcurrencyGuard, re-verify lease, enabled state,
 *    preferences version, data fingerprint, and logical period uniqueness; commit evaluation, optional
 *    notification, baseline update, and next schedule atomically.
 */
@Service
public class RadarEvaluationCoordinator {
    private static final Logger LOGGER = LoggerFactory.getLogger(RadarEvaluationCoordinator.class);

    private final SpendingRadarRepository repository;
    private final RadarEligibilityService eligibilityService;
    private final RadarSemanticOrchestrator semanticOrchestrator;
    private final ProfilePreferencesService profilePreferencesService;
    private final RlsContext rls;
    private final FinancialConcurrencyGuard concurrencyGuard;
    private final RadarProperties properties;
    private final RadarAccessPolicy accessPolicy;
    private final RadarMetrics metrics;
    private final Clock clock;
    private final TransactionTemplate readTx;
    private final TransactionTemplate writeTx;
    private final RadarCadenceCalculator cadenceCalculator = new RadarCadenceCalculator();
    private final SpendingPatternAnalyzer analyzer = new SpendingPatternAnalyzer();
    private final RadarCandidateSelector selector = new RadarCandidateSelector();

    public RadarEvaluationCoordinator(
            SpendingRadarRepository repository,
            RadarEligibilityService eligibilityService,
            RadarSemanticOrchestrator semanticOrchestrator,
            ProfilePreferencesService profilePreferencesService,
            RlsContext rls,
            FinancialConcurrencyGuard concurrencyGuard,
            RadarProperties properties,
            RadarAccessPolicy accessPolicy,
            RadarMetrics metrics,
            Clock clock,
            PlatformTransactionManager transactionManager
    ) {
        this.repository = repository;
        this.eligibilityService = eligibilityService;
        this.semanticOrchestrator = semanticOrchestrator;
        this.profilePreferencesService = profilePreferencesService;
        this.rls = rls;
        this.concurrencyGuard = concurrencyGuard;
        this.properties = properties;
        this.accessPolicy = accessPolicy;
        this.metrics = metrics;
        this.clock = clock;

        this.readTx = new TransactionTemplate(transactionManager);
        this.readTx.setReadOnly(true);
        this.readTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        this.writeTx = new TransactionTemplate(transactionManager);
        this.writeTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public int processDueBatch() {
        List<Long> pilotUsers = accessPolicy.pilotUsers();
        if (!properties.isGenerationEnabled() || pilotUsers.isEmpty()) {
            return 0;
        }
        Instant now = clock.instant();
        List<SpendingRadarRepository.ScheduleClaim> claims = writeTx.execute(status ->
                repository.claimDueUsers(now, Math.max(1, properties.getBatchSize()), Math.max(1, properties.getLeaseMinutes()), pilotUsers));
        if (claims == null || claims.isEmpty()) {
            return 0;
        }
        int processed = 0;
        for (SpendingRadarRepository.ScheduleClaim claim : claims) {
            try {
                processClaimedUser(claim.userId(), claim.leaseToken());
                processed++;
            } catch (RuntimeException ex) {
                LOGGER.warn("radar_evaluation_failed type={}", ex.getClass().getSimpleName());
                rescheduleAfterTransientFailure(claim.userId(), claim.leaseToken(), claim.attempt());
            }
        }
        return processed;
    }

    /**
     * Evaluates a single claimed user (also directly callable from PostgreSQL integration tests
     * to verify lease expiration, concurrent edits during inference, and per-period uniqueness).
     */
    public EvaluationRunOutcome processClaimedUser(long userId, UUID leaseToken) {
        return processClaimedUser(userId, leaseToken, null);
    }

    public EvaluationRunOutcome processClaimedUser(long userId, UUID leaseToken, Runnable beforeCommitHook) {
        if (!accessPolicy.isAllowedForUser(userId)) {
            return EvaluationRunOutcome.DISCARDED_DISABLED;
        }
        Instant started = clock.instant();

        // Phase 1: Short read-only transaction under RLS.
        ReadPhaseSnapshot snapshot = readTx.execute(status -> loadReadSnapshot(userId, leaseToken, started));
        if (snapshot == null) {
            return EvaluationRunOutcome.SKIPPED_NO_LEASE;
        }

        // Phase 2: Pure compute + optional external Jev call (ZERO DB connections held).
        var quotaReserver = quotaFor(userId, snapshot.preferences().version(),
                () -> repository.holdsActiveLease(userId, leaseToken, clock.instant()));

        RadarSemanticOrchestrator.ResolutionOutcome semanticOutcome;
        SpendingPatternAnalyzer.AnalysisResult analysis;
        if (snapshot.restriction().isPresent()) {
            semanticOutcome = new RadarSemanticOrchestrator.ResolutionOutcome(List.of(), List.of(), 0, null);
            analysis = snapshot.restriction().get();
        } else {
            semanticOutcome = semanticOrchestrator.resolveGroups(
                    userId, snapshot.eligible().expenses(), snapshot.exclusions(),
                    snapshot.preferences().jevConsentEnabled(), snapshot.cachedSemanticDecisions(),
                    quotaReserver, clock.instant(), new RadarSemanticOrchestrator.AlertContext(
                            snapshot.window(), snapshot.profileCurrency(), snapshot.preferences().maxAmount(),
                            snapshot.preferences().maxAmountCurrency(), snapshot.patternPreferences()));
            analysis = analyzer.analyze(new SpendingPatternAnalyzer.AnalysisInput(
                    snapshot.window(), snapshot.profileCurrency(), snapshot.preferences().maxAmount(),
                    snapshot.preferences().maxAmountCurrency(), snapshot.eligible().expenses(),
                    semanticOutcome.groups(), snapshot.exclusions()));
        }

        RadarTypes.EvaluationOutcome finalOutcome;
        String discardReason;
        List<RadarTypes.AnalyzedGroup> winners = List.of();

        if (analysis.initialOutcome() == RadarTypes.EvaluationOutcome.HISTORY_LIMITED
                || analysis.initialOutcome() == RadarTypes.EvaluationOutcome.LEARNING) {
            finalOutcome = analysis.initialOutcome();
            discardReason = analysis.reason();
        } else {
            RadarCandidateSelector.SelectionResult selection = selector.select(
                    analysis.groups(),
                    snapshot.patternPreferences()
            );
            winners = selection.winners();
            if (!winners.isEmpty()) {
                finalOutcome = RadarTypes.EvaluationOutcome.NOTIFIED;
                discardReason = null;
            } else {
                finalOutcome = RadarTypes.EvaluationOutcome.NO_FINDING;
                discardReason = selection.discardReason();
            }
        }

        if (beforeCommitHook != null) {
            beforeCommitHook.run();
        }

        // Phase 3: Short write transaction with full revalidation of lease, consent, revision, and period.
        final RadarTypes.EvaluationOutcome outcomeToPersist = finalOutcome;
        final String reasonToPersist = discardReason;
        final List<RadarTypes.AnalyzedGroup> winnersToPersist = winners;

        EvaluationRunOutcome result = writeTx.execute(status -> commitEvaluation(
                userId,
                leaseToken,
                snapshot,
                semanticOutcome,
                analysis.rowsAnalyzed(),
                outcomeToPersist,
                reasonToPersist,
                winnersToPersist
        ));

        metrics.recordEvaluation(
                Duration.between(started, clock.instant()),
                analysis.rowsAnalyzed(),
                outcomeToPersist,
                reasonToPersist
        );
        return result != null ? result : EvaluationRunOutcome.SKIPPED_NO_LEASE;
    }

    RadarSemanticOrchestrator.QuotaReserver quotaFor(long userId, long version,
                                                     java.util.function.BooleanSupplier stillActive) {
        return new RadarSemanticOrchestrator.QuotaReserver() {
            @Override
            public boolean tryReserve(String usageMonth, int estimatedTokens) {
                Boolean ok = writeTx.execute(txStatus -> {
                    rls.setUserId(userId);
                    if (!accessPolicy.isAllowedForUser(userId) || !properties.isJevConfigured()
                            || !stillActive.getAsBoolean()
                            || repository.findPreferences(userId).filter(p -> p.jevConsentEnabled()
                                    && p.frequency() != RadarTypes.RadarFrequency.DISABLED
                                    && p.version() == version).isEmpty()) {
                        return false;
                    }
                    return repository.tryReserveTokens(
                            userId,
                            usageMonth,
                            estimatedTokens,
                            properties.getJevMonthlyTokenBudgetPerUser(),
                            properties.getJevMonthlyTokenBudgetGlobal(),
                            clock.instant()
                    );
                });
                return Boolean.TRUE.equals(ok);
            }

            @Override
            public void recordBilled(String usageMonth, int billedTokens, int reserved) {
                writeTx.executeWithoutResult(txStatus -> {
                    rls.setUserId(userId);
                    repository.recordBilledTokens(userId, usageMonth, billedTokens, reserved, clock.instant());
                });
            }
        };
    }

    private ReadPhaseSnapshot loadReadSnapshot(long userId, UUID leaseToken, Instant now) {
        if (!repository.holdsActiveLease(userId, leaseToken, now)) {
            return null;
        }
        rls.setUserId(userId);
        Optional<SpendingRadarRepository.PreferencesRow> maybePref = repository.findPreferences(userId);
        if (maybePref.isEmpty()) {
            return null;
        }
        SpendingRadarRepository.PreferencesRow pref = maybePref.get();
        if (pref.frequency() == RadarTypes.RadarFrequency.DISABLED) {
            return null;
        }
        ZoneId zone = cadenceCalculator.requireValidIanaZone(pref.timezone());
        LocalDate lastCompletedLocalDay = ZonedDateTime.ofInstant(now, zone).toLocalDate().minusDays(1);
        LocalDate logicalPeriodDate = pref.nextLogicalDate() != null && !pref.nextLogicalDate().isAfter(lastCompletedLocalDay)
                ? pref.nextLogicalDate()
                : lastCompletedLocalDay;
        RadarTypes.RadarWindow window = RadarTypes.RadarWindow.closingOn(logicalPeriodDate);

        String profileCurrency = profilePreferencesService.findPreferences(userId).currency();
        List<RadarTypes.UserExclusion> exclusions = repository.findExclusions(userId).stream()
                .map(SpendingRadarRepository.ExclusionRow::toDomain)
                .toList();
        Map<String, RadarTypes.PatternPreferenceSnapshot> patternPrefs = new HashMap<>();
        for (SpendingRadarRepository.PatternStateRow row : repository.findAllPatternStates(userId)) {
            patternPrefs.put(row.patternId(), row.toDomainSnapshot());
        }

        RadarEligibilityService.EligibleSnapshot eligible = eligibilityService.loadEligibleExpenses(
                userId, window, pref.version(), exclusions);
        var restriction = SpendingPatternAnalyzer.historyRestriction(eligible.expenses());
        Map<String, SpendingRadarRepository.CachedSemanticDecision> cachedDecisions =
                properties.isJevConfigured() && pref.jevConsentEnabled()
                        && restriction.isEmpty()
                        ? repository.findAllActiveSemanticDecisions(userId, now) : Map.of();

        return new ReadPhaseSnapshot(pref, zone, logicalPeriodDate, window, profileCurrency,
                exclusions, patternPrefs, cachedDecisions, eligible, restriction);
    }

    private EvaluationRunOutcome commitEvaluation(
            long userId,
            UUID leaseToken,
            ReadPhaseSnapshot snapshot,
            RadarSemanticOrchestrator.ResolutionOutcome semanticOutcome,
            int rowsAnalyzed,
            RadarTypes.EvaluationOutcome outcome,
            String discardReason,
            List<RadarTypes.AnalyzedGroup> winners
    ) {
        if (!accessPolicy.isAllowedForUser(userId)) {
            return EvaluationRunOutcome.DISCARDED_DISABLED;
        }
        concurrencyGuard.lock(userId);
        Instant commitNow = clock.instant();
        rls.setUserId(userId);

        // 1. Re-verify active lease (a slow worker after lease expiry cannot publish).
        if (!repository.holdsActiveLease(userId, leaseToken, commitNow)) {
            return EvaluationRunOutcome.DISCARDED_LEASE_LOST;
        }

        // 2. Re-verify preferences still enabled and version unchanged.
        Optional<SpendingRadarRepository.PreferencesRow> currentPrefOpt = repository.findPreferences(userId);
        if (currentPrefOpt.isEmpty() || currentPrefOpt.get().frequency() == RadarTypes.RadarFrequency.DISABLED) {
            repository.completeScheduleRun(userId, leaseToken, false, null, commitNow);
            return EvaluationRunOutcome.DISCARDED_DISABLED;
        }
        SpendingRadarRepository.PreferencesRow currentPref = currentPrefOpt.get();
        if (currentPref.version() != snapshot.preferences().version()) {
            // Preferences changed concurrently (e.g., frequency/limit/consent changed): reschedule safely.
            repository.rescheduleRetry(userId, leaseToken, commitNow.plusSeconds(60), commitNow);
            return EvaluationRunOutcome.DISCARDED_STALE_REVISION;
        }

        // 3. Re-verify data fingerprint (detects movement add/edit/delete or exclusion change during inference).
        List<RadarTypes.UserExclusion> currentExclusions = repository.findExclusions(userId).stream()
                .map(SpendingRadarRepository.ExclusionRow::toDomain)
                .toList();
        RadarEligibilityService.EligibleSnapshot currentSnapshot = eligibilityService.loadEligibleExpenses(
                userId, snapshot.window(), currentPref.version(), currentExclusions);
        var currentStates = new HashMap<String, RadarTypes.PatternPreferenceSnapshot>();
        repository.findAllPatternStates(userId).forEach(row -> currentStates.put(row.patternId(), row.toDomainSnapshot()));
        if (!currentSnapshot.dataFingerprint().equals(snapshot.eligible().dataFingerprint())
                || !currentStates.equals(snapshot.patternPreferences())) {
            repository.rescheduleRetry(userId, leaseToken, commitNow.plusSeconds(60), commitNow);
            return EvaluationRunOutcome.DISCARDED_STALE_REVISION;
        }

        // 4. Persist cached semantic decisions (even if no finding emitted).
        for (RadarSemanticOrchestrator.PendingDecisionRecord decision : semanticOutcome.newDecisions()) {
            repository.upsertSemanticDecision(
                    userId,
                    decision.fingerprint(),
                    decision.normalizerVersion(),
                    decision.modelName(),
                    decision.promptVersion(),
                    decision.decision(),
                    decision.chosenProbability(),
                    decision.runnerUpProbability(),
                    decision.confidence(),
                    decision.acceptedForMerge(),
                    decision.shadowOnly(),
                    decision.expiresAt(),
                    commitNow
            );
        }

        // 5. Persist evaluation & optional notification atomically (deduplicated by (user_id, logical_period_date)).
        UUID evaluationId = UUID.randomUUID();
        boolean evaluationInserted = repository.insertEvaluationIfNew(
                evaluationId,
                userId,
                snapshot.logicalPeriodDate(),
                snapshot.window().windowStart(),
                snapshot.window().windowEnd(),
                outcome,
                discardReason,
                rowsAnalyzed,
                semanticOutcome.tokensEstimated(),
                semanticOutcome.tokensBilled(),
                snapshot.eligible().dataFingerprint(),
                commitNow
        );

        boolean notificationCreated = false;
        if (evaluationInserted && outcome == RadarTypes.EvaluationOutcome.NOTIFIED) {
            int rank = 0;
            for (var group : winners) {
                // Inbox cursors encode milliseconds; all three positions must survive pagination.
                if (!repository.insertNotificationIfNew(UUID.randomUUID(), evaluationId, userId,
                        snapshot.logicalPeriodDate(), group, ++rank, Instant.ofEpochMilli(commitNow.toEpochMilli()))) {
                    throw new IllegalStateException("Duplicate Radar pattern for a new evaluation");
                }
                notificationCreated = true;
                repository.upsertPatternBaseline(
                        userId,
                        group.patternId(),
                        group.evidenceType(),
                        group.categoryId(),
                        group.displayLabel(),
                        snapshot.logicalPeriodDate(),
                        group.includedSubtotal(),
                        group.currency(),
                        group.limitAmount(),
                        group.maxIncludedDate(),
                        commitNow
                );
            }
        }

        // 6. Advance schedule atomically to single next logical closing date (never replays backlogs).
        RadarCadenceCalculator.ScheduleSlot nextSlot = cadenceCalculator.advanceAfterEvaluation(
                currentPref.frequency(),
                snapshot.zone(),
                currentPref.anchorDate(),
                snapshot.logicalPeriodDate(),
                commitNow
        );
        repository.advancePreferencesSchedule(userId, nextSlot.nextLogicalDate(), nextSlot.nextRunAt(), commitNow);
        repository.completeScheduleRun(userId, leaseToken, true, nextSlot.nextRunAt(), commitNow);

        return notificationCreated ? EvaluationRunOutcome.NOTIFIED : EvaluationRunOutcome.COMPLETED_NO_NOTIFICATION;
    }

    private void rescheduleAfterTransientFailure(long userId, UUID leaseToken, int attempt) {
        try {
            writeTx.executeWithoutResult(status -> {
                Instant now = clock.instant();
                if (attempt >= 5) {
                    rls.setUserId(userId);
                    var prefOpt = repository.findPreferences(userId);
                    if (prefOpt.isPresent() && prefOpt.get().frequency() != RadarTypes.RadarFrequency.DISABLED) {
                        var pref = prefOpt.get();
                        ZoneId zone = cadenceCalculator.requireValidIanaZone(pref.timezone());
                        LocalDate failedLogical = pref.nextLogicalDate() != null
                                ? pref.nextLogicalDate()
                                : ZonedDateTime.ofInstant(now, zone).toLocalDate().minusDays(1);
                        var window = RadarTypes.RadarWindow.closingOn(failedLogical);
                        repository.insertEvaluationIfNew(
                                UUID.randomUUID(), userId, failedLogical,
                                window.windowStart(), window.windowEnd(),
                                RadarTypes.EvaluationOutcome.FAILED_TERMINAL, "MAX_RETRIES_EXCEEDED",
                                0, 0, null, null, now);
                        var nextSlot = cadenceCalculator.advanceAfterEvaluation(
                                pref.frequency(), zone, pref.anchorDate(), failedLogical, now);
                        repository.advancePreferencesSchedule(userId, nextSlot.nextLogicalDate(), nextSlot.nextRunAt(), now);
                        repository.completeScheduleRun(userId, leaseToken, true, nextSlot.nextRunAt(), now);
                        metrics.recordEvaluation(Duration.ZERO, 0, RadarTypes.EvaluationOutcome.FAILED_TERMINAL, "MAX_RETRIES_EXCEEDED");
                        return;
                    }
                }
                long delaySeconds = Math.min(3600L, 60L * Math.max(1, attempt) * Math.max(1, attempt));
                repository.rescheduleRetry(userId, leaseToken, now.plusSeconds(delaySeconds), now);
                metrics.recordEvaluation(Duration.ZERO, 0, RadarTypes.EvaluationOutcome.FAILED_RETRYABLE, "TRANSIENT_EXCEPTION");
            });
        } catch (RuntimeException ignored) {
            // Lease expires automatically if reschedule fails.
        }
    }

    public enum EvaluationRunOutcome {
        NOTIFIED,
        COMPLETED_NO_NOTIFICATION,
        SKIPPED_NO_LEASE,
        DISCARDED_LEASE_LOST,
        DISCARDED_DISABLED,
        DISCARDED_STALE_REVISION
    }

    private record ReadPhaseSnapshot(
            SpendingRadarRepository.PreferencesRow preferences,
            ZoneId zone,
            LocalDate logicalPeriodDate,
            RadarTypes.RadarWindow window,
            String profileCurrency,
            List<RadarTypes.UserExclusion> exclusions,
            Map<String, RadarTypes.PatternPreferenceSnapshot> patternPreferences,
            Map<String, SpendingRadarRepository.CachedSemanticDecision> cachedSemanticDecisions,
            RadarEligibilityService.EligibleSnapshot eligible,
            Optional<SpendingPatternAnalyzer.AnalysisResult> restriction
    ) {
    }
}
