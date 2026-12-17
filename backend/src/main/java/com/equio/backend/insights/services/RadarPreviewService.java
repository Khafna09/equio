package com.equio.backend.insights.services;

import com.equio.backend.insights.domain.RadarCandidateSelector;
import com.equio.backend.insights.domain.RadarTypes;
import com.equio.backend.insights.domain.SpendingPatternAnalyzer;
import com.equio.backend.insights.repositories.SpendingRadarRepository;
import com.equio.backend.shared.exceptions.ForbiddenException;
import com.equio.backend.shared.exceptions.TooManyRequestsException;
import com.equio.backend.shared.security.RlsContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;

@Service
@Profile("dev & !prod")
@ConditionalOnProperty(name = "app.insights.radar.local-preview", havingValue = "true")
public class RadarPreviewService {
    public enum Source { ACCOUNT, COFFEE, BURST, MERCHANT, SAME_PRICE, BOUNDARY }
    public record Group(String label, List<String> variants, int purchases, BigDecimal subtotal,
                        BigDecimal total, int days, int span, boolean candidate, boolean selected, Integer rank,
                        boolean muted, boolean necessary) {}
    public record Result(LocalDate start, LocalDate end, String currency, int rows, String reason,
                         List<Group> groups, List<RadarSemanticOrchestrator.Comparison> comparisons,
                         int estimatedTokens, Integer billedInputTokens, Integer billedOutputTokens,
                         Integer reportedTotalTokens, int batches, RadarSemanticOrchestrator.PassUsage first,
                         RadarSemanticOrchestrator.PassUsage second) {}

    private final SpendingRadarService radar;
    private final RadarEvaluationCoordinator coordinator;
    private final RadarSemanticOrchestrator semantic;
    private final RadarEligibilityService eligibility;
    private final SpendingRadarRepository repository;
    private final RlsContext rls;
    private final TransactionTemplate read;
    private final Clock clock;
    private final Semaphore slot = new Semaphore(1);
    private final boolean local;

    public RadarPreviewService(SpendingRadarService radar, RadarEvaluationCoordinator coordinator,
            RadarSemanticOrchestrator semantic, RadarEligibilityService eligibility,
            SpendingRadarRepository repository, RlsContext rls, PlatformTransactionManager tx,
            Clock clock, @Value("${spring.datasource.url}") String url) {
        this.radar = radar;
        this.coordinator = coordinator;
        this.semantic = semantic;
        this.eligibility = eligibility;
        this.repository = repository;
        this.rls = rls;
        this.read = new TransactionTemplate(tx);
        this.read.setReadOnly(true);
        this.clock = clock;
        this.local = url.matches("jdbc:postgresql://(localhost|127[.]0[.]0[.]1)(:[0-9]+)?/.*");
    }

    public Result run(long userId, Source source, boolean jev) {
        if (!local) throw new ForbiddenException("LOCAL_ONLY", "Local database required.");
        var pref = radar.getPreferences(userId);
        if (pref.frequency() == RadarTypes.RadarFrequency.DISABLED
                || (jev && (!pref.jevAvailable() || !pref.jevConsentEnabled()))) {
            throw new ForbiddenException("RADAR_PREVIEW_DISABLED", "Check Radar preferences.");
        }
        if (!slot.tryAcquire()) throw new TooManyRequestsException(5);
        try {
            var end = LocalDate.now(clock.withZone(ZoneId.of(pref.timezone()))).minusDays(1);
            var window = RadarTypes.RadarWindow.closingOn(end);
            var input = source == Source.ACCOUNT ? read.execute(status -> {
                rls.setUserId(userId);
                var exclusions = repository.findExclusions(userId).stream()
                        .map(SpendingRadarRepository.ExclusionRow::toDomain).toList();
                var states = new HashMap<String, RadarTypes.PatternPreferenceSnapshot>();
                repository.findAllPatternStates(userId).forEach(row -> states.put(row.patternId(), row.toDomainSnapshot()));
                var rows = eligibility.loadEligibleExpenses(userId, window, pref.version(), exclusions).expenses();
                return new Input(rows, exclusions, states, pref.profileCurrency(), pref.maxAmount(), pref.maxAmountCurrency());
            }) : new Input(samples(source, end), List.of(), Map.of(), "PEN", BigDecimal.valueOf(15), "PEN");

            // Only the shared external-call quota may be written. Never claim or advance a schedule.
            var restriction = SpendingPatternAnalyzer.historyRestriction(input.rows());
            if (restriction.isPresent()) {
                return new Result(window.block0Start(), end, input.currency(), input.rows().size(),
                        restriction.get().reason(), List.of(), List.of(), 0, null, null, null, 0,
                        RadarSemanticOrchestrator.PassUsage.EMPTY, RadarSemanticOrchestrator.PassUsage.EMPTY);
            }
            var comparisons = new ArrayList<RadarSemanticOrchestrator.Comparison>();
            var resolution = semantic.simulate(userId, input.rows(), input.exclusions(), jev,
                    coordinator.quotaFor(userId, pref.version(), () -> true), clock.instant(), comparisons,
                    new RadarSemanticOrchestrator.AlertContext(window, input.currency(), input.limit(), input.unit(), input.states()));
            var analysis = new SpendingPatternAnalyzer().analyze(new SpendingPatternAnalyzer.AnalysisInput(
                    window, input.currency(), input.limit(), input.unit(), input.rows(), resolution.groups(), input.exclusions()));
            var selection = new RadarCandidateSelector().select(analysis.groups(), input.states());
            var ranks = new HashMap<String, Integer>();
            for (var winner : selection.winners()) ranks.put(winner.patternId(), ranks.size() + 1);
            var labels = new HashMap<Long, String>();
            for (var row : input.rows()) labels.put(row.id(), row.description());
            var groups = analysis.groups().stream().filter(g -> g.totalCount() > 0)
                    .sorted(Comparator.comparingInt((RadarTypes.AnalyzedGroup g) -> ranks.getOrDefault(g.patternId(), Integer.MAX_VALUE))
                            .thenComparing(Comparator.comparingInt(RadarTypes.AnalyzedGroup::includedCount).reversed()))
                    .map(g -> {
                        var state = input.states().get(g.patternId());
                        return new Group(g.displayLabel(), g.block0Items().stream().map(i -> labels.get(i.movementId()))
                            .filter(s -> s != null && !s.isBlank()).distinct().toList(),
                            g.includedCount(), g.includedSubtotal(), g.totalAmount(), g.distinctDates(), g.spanDays(),
                            g.meetsHabitRule() && g.identityConfident(), ranks.containsKey(g.patternId()), ranks.get(g.patternId()),
                            state != null && state.muted(), state != null && state.necessary());
                    }).toList();
            Integer reportedTotal = resolution.input() != null && resolution.output() != null
                    ? Math.addExact(resolution.input(), resolution.output())
                    : null;
            return new Result(window.block0Start(), end, input.currency(), input.rows().size(),
                    selection.discardReason(), groups, comparisons, resolution.tokensEstimated(), resolution.input(),
                    resolution.output(), reportedTotal, resolution.batches(), resolution.first(), resolution.second());
        } finally {
            slot.release();
        }
    }

    private record Input(List<RadarTypes.EligibleExpense> rows, List<RadarTypes.UserExclusion> exclusions,
                         Map<String, RadarTypes.PatternPreferenceSnapshot> states, String currency,
                         BigDecimal limit, String unit) {}

    static List<RadarTypes.EligibleExpense> samples(Source source, LocalDate end) {
        var rows = new ArrayList<RadarTypes.EligibleExpense>();
        switch (source) {
            case COFFEE -> {
                add(rows, end, "Café", 1000, 0, 3, 6, 9, 12, 14);
                add(rows, end, "Latte", 1100, 1, 8);
                add(rows, end, "Capuchino", 1200, 4, 10);
                add(rows, end, "Café molido 250 g", 1400, 2, 11);
            }
            case BURST -> add(rows, end, "Helado", 700, 0, 0, 0, 0, 1, 1);
            case MERCHANT -> add(rows, end, "Tambo", 800, 0, 2, 5, 8, 10, 14);
            case SAME_PRICE -> {
                add(rows, end, "Pasaje de bus", 500, 0, 3, 6, 9, 12);
                add(rows, end, "Pan integral", 500, 1, 4, 7, 10, 14);
            }
            case BOUNDARY -> {
                add(rows, end, "Jugo", 1500, 0, 0, 3, 7);
                add(rows, end, "Jugo", 1501, 10);
            }
            default -> throw new IllegalArgumentException("Expected a sample");
        }
        // Payment-only descriptions add history without inventing another group.
        while (rows.size() < 10) add(rows, end, "Yape", 3000, 15 + rows.size());
        return rows;
    }

    private static void add(List<RadarTypes.EligibleExpense> rows, LocalDate end, String label, int cents, int... ages) {
        for (int age : ages) {
            rows.add(new RadarTypes.EligibleExpense(rows.size() + 1L, 0L, end.minusDays(age).atTime(9, 0),
                    BigDecimal.valueOf(cents, 2), label, null, null));
        }
    }
}
