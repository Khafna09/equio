-- Existing periods contain at most one notification. Keep their original IDs and actions.
ALTER TABLE radar_notifications
    DROP CONSTRAINT radar_notifications_user_id_logical_period_date_key,
    ADD COLUMN alert_rank SMALLINT NOT NULL DEFAULT 1 CHECK (alert_rank BETWEEN 1 AND 3),
    ADD UNIQUE (user_id, logical_period_date, alert_rank),
    ADD UNIQUE (user_id, logical_period_date, pattern_id);
