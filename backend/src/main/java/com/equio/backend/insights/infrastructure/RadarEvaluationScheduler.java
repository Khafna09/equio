package com.equio.backend.insights.infrastructure;

import com.equio.backend.insights.services.RadarEvaluationCoordinator;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Scheduled batch worker for Spending Radar.
 * Disabled by default outside the pilot (app.insights.radar.generation-enabled=false).
 */
@Component
@ConditionalOnProperty(name = "app.insights.radar.generation-enabled", havingValue = "true")
public class RadarEvaluationScheduler {
    private final RadarEvaluationCoordinator coordinator;

    public RadarEvaluationScheduler(RadarEvaluationCoordinator coordinator) {
        this.coordinator = coordinator;
    }

    @Scheduled(fixedDelayString = "${app.insights.radar.poll-delay-ms:60000}")
    public void pollDueAccounts() {
        coordinator.processDueBatch();
    }
}
