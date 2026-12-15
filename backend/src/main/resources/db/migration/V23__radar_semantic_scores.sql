-- V22 decisions have no recoverable scores. Ignore them until expiry.
ALTER TABLE radar_semantic_decisions
    ADD COLUMN chosen_probability DOUBLE PRECISION CHECK (chosen_probability BETWEEN 0 AND 1),
    ADD COLUMN runner_up_probability DOUBLE PRECISION CHECK (runner_up_probability BETWEEN 0 AND 1),
    ADD COLUMN confidence DOUBLE PRECISION CHECK (confidence BETWEEN 0 AND 1),
    ADD CONSTRAINT radar_scores_complete CHECK (
        num_nonnulls(chosen_probability, runner_up_probability, confidence) IN (0, 3)
    );
