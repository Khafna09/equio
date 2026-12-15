package com.equio.backend.insights.domain;

import java.util.List;
import java.util.Map;

/**
 * Swappable semantic habit evaluation port (Jev or future local E5/cross-encoder).
 * Domain code depends only on this interface, never on HTTP or provider SDKs.
 */
public interface SemanticHabitClient {
    String PROMPT_VERSION = "v1";

    SemanticBatchResponse evaluate(SemanticBatchRequest request);

    record PairQuestion(
            String questionId,
            String candidateAlias,
            String candidateText,
            String candidateCategory,
            String groupAlias,
            String groupRepresentativeText,
            List<String> groupExamples,
            String groupCategory
    ) {
    }

    record SemanticBatchRequest(
            String model,
            String promptVersion,
            List<PairQuestion> questions
    ) {
    }

    record PairVerdict(
            String questionId,
            RadarTypes.SemanticLabel label,
            double chosenProbability,
            double runnerUpProbability,
            double confidence,
            boolean valid
    ) {
        public static PairVerdict invalid(String questionId) {
            return new PairVerdict(questionId, RadarTypes.SemanticLabel.ABSTAINED, 0.0, 0.0, 0.0, false);
        }

        public double margin() {
            return chosenProbability - runnerUpProbability;
        }
    }

    record SemanticBatchResponse(
            boolean available,
            Map<String, PairVerdict> verdicts,
            Integer billedInputTokens,
            String failureReason
    ) {
        public static SemanticBatchResponse unavailable(String reason) {
            return new SemanticBatchResponse(false, Map.of(), null, reason);
        }
    }
}
