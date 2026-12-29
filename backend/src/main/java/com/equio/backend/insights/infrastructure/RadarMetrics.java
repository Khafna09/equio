package com.equio.backend.insights.infrastructure;

import com.equio.backend.insights.domain.RadarTypes;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Aggregate observability metrics for Spending Radar.
 * Strictly prohibits user IDs, notes, amounts, pattern IDs, or payloads as metric tags.
 */
@Component
public class RadarMetrics {
    private final MeterRegistry registry;
    private final Timer evaluationTimer;
    private final DistributionSummary rowsAnalyzedSummary;

    @Autowired
    public RadarMetrics(ObjectProvider<MeterRegistry> registryProvider) {
        this(registryProvider.getIfAvailable(SimpleMeterRegistry::new));
    }

    public RadarMetrics(MeterRegistry registry) {
        this.registry = registry;
        this.evaluationTimer = Timer.builder("equio.insights.radar.evaluation.duration").register(registry);
        this.rowsAnalyzedSummary = DistributionSummary.builder("equio.insights.radar.evaluation.rows").register(registry);
    }

    public void recordEvaluation(Duration duration, int rowsAnalyzed, RadarTypes.EvaluationOutcome outcome, String discardReason) {
        evaluationTimer.record(duration);
        rowsAnalyzedSummary.record(rowsAnalyzed);
        registry.counter("equio.insights.radar.evaluation.outcomes",
                "outcome", outcome.name(),
                "reason", discardReason != null ? discardReason : "NONE")
                .increment();
    }

    public void recordUserAction(String action) {
        registry.counter("equio.insights.radar.user.actions", "action", action).increment();
    }
}
