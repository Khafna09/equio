-- Spending Radar ("Resumen de gastos frecuentes") schema.
-- V18: budget closure reversal; V20-V21: email intake pilot; V19 intentionally skipped on integration/equio-next.

ALTER TABLE movements
    ADD CONSTRAINT uq_movements_id_user UNIQUE (id, user_id);

-- Minimal scheduler discovery index: stores only scheduling pointers (no financial data, notes or amounts).
CREATE TABLE radar_schedule_index (
    user_id BIGINT PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    active BOOLEAN NOT NULL DEFAULT FALSE,
    next_run_at TIMESTAMPTZ,
    lease_until TIMESTAMPTZ,
    lease_token UUID,
    attempts INTEGER NOT NULL DEFAULT 0 CHECK (attempts BETWEEN 0 AND 10),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_radar_schedule_due
    ON radar_schedule_index (next_run_at, user_id)
    WHERE active = TRUE;

-- Aggregate monthly token budget across the service (no user identifiers or financial data).
CREATE TABLE radar_global_quota (
    usage_month CHAR(7) PRIMARY KEY CHECK (usage_month ~ '^[0-9]{4}-(0[1-9]|1[0-2])$'),
    reserved_tokens BIGINT NOT NULL DEFAULT 0 CHECK (reserved_tokens >= 0),
    billed_tokens BIGINT CHECK (billed_tokens IS NULL OR billed_tokens >= 0),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- Per-account Radar preferences (private tenant table with FORCE RLS).
CREATE TABLE radar_preferences (
    user_id BIGINT PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    frequency VARCHAR(16) NOT NULL DEFAULT 'DISABLED'
        CHECK (frequency IN ('WEEKLY', 'BIWEEKLY', 'MONTHLY', 'DISABLED')),
    timezone VARCHAR(64) NOT NULL
        CHECK (btrim(timezone) <> '' AND timezone !~ '[[:cntrl:][:space:]]'),
    anchor_date DATE,
    max_amount NUMERIC(12, 2) CHECK (max_amount IS NULL OR max_amount > 0),
    max_amount_currency VARCHAR(3) CHECK (max_amount_currency IS NULL OR max_amount_currency ~ '^[A-Z]{3}$'),
    jev_consent_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    jev_consent_updated_at TIMESTAMPTZ,
    next_run_at TIMESTAMPTZ,
    next_logical_date DATE,
    last_evaluated_at TIMESTAMPTZ,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK ((max_amount IS NULL AND max_amount_currency IS NULL)
        OR (max_amount IS NOT NULL AND max_amount_currency IS NOT NULL))
);

-- Stable per-account pattern identity, user preferences (muted/necessary) and last notification baseline.
CREATE TABLE radar_pattern_states (
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    pattern_id VARCHAR(67) NOT NULL CHECK (pattern_id ~ '^v1_[0-9a-f]{64}$'),
    evidence_type VARCHAR(16) NOT NULL CHECK (evidence_type IN ('NOTE', 'CATEGORY')),
    category_id BIGINT,
    display_label VARCHAR(150) CHECK (display_label IS NULL OR display_label !~ '[[:cntrl:]]'),
    muted BOOLEAN NOT NULL DEFAULT FALSE,
    muted_at TIMESTAMPTZ,
    necessary BOOLEAN NOT NULL DEFAULT FALSE,
    necessary_at TIMESTAMPTZ,
    last_notified_period DATE,
    last_notified_subtotal NUMERIC(12, 2) CHECK (last_notified_subtotal IS NULL OR last_notified_subtotal >= 0),
    last_notified_currency VARCHAR(3) CHECK (last_notified_currency IS NULL OR last_notified_currency ~ '^[A-Z]{3}$'),
    last_notified_limit NUMERIC(12, 2) CHECK (last_notified_limit IS NULL OR last_notified_limit > 0),
    last_notified_max_date DATE,
    version BIGINT NOT NULL DEFAULT 0,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (user_id, pattern_id),
    CONSTRAINT fk_radar_pattern_states_category_owner
        FOREIGN KEY (category_id, user_id) REFERENCES categories(id, user_id) ON DELETE SET NULL (category_id)
);

-- User-confirmed separations ("Son gastos distintos") by variant or individual movement.
CREATE TABLE radar_pattern_exclusions (
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    pattern_id VARCHAR(67) NOT NULL CHECK (pattern_id ~ '^v1_[0-9a-f]{64}$'),
    member_id VARCHAR(67) NOT NULL CHECK (member_id ~ '^(v1_[0-9a-f]{64}|mov_[0-9]+)$'),
    scope VARCHAR(16) NOT NULL CHECK (scope IN ('VARIANT', 'MOVEMENT')),
    movement_id BIGINT,
    display_label VARCHAR(150) CHECK (display_label IS NULL OR display_label !~ '[[:cntrl:]]'),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (user_id, pattern_id, member_id),
    CHECK ((scope = 'MOVEMENT' AND movement_id IS NOT NULL)
        OR (scope = 'VARIANT' AND movement_id IS NULL)),
    CONSTRAINT fk_radar_exclusions_movement_owner
        FOREIGN KEY (movement_id, user_id) REFERENCES movements(id, user_id) ON DELETE CASCADE
);

-- Reusable per-account semantic decisions keyed by HMAC fingerprint (no raw notes stored).
CREATE TABLE radar_semantic_decisions (
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    decision_fingerprint VARCHAR(67) NOT NULL CHECK (decision_fingerprint ~ '^v1_[0-9a-f]{64}$'),
    normalizer_version VARCHAR(16) NOT NULL,
    model_name VARCHAR(64) NOT NULL,
    prompt_version VARCHAR(16) NOT NULL,
    decision VARCHAR(24) NOT NULL
        CHECK (decision IN ('SAME_HABIT', 'RELATED_BUT_DISTINCT', 'DIFFERENT', 'INSUFFICIENT_EVIDENCE', 'ABSTAINED')),
    accepted_for_merge BOOLEAN NOT NULL DEFAULT FALSE,
    shadow_only BOOLEAN NOT NULL DEFAULT TRUE,
    expires_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (user_id, decision_fingerprint)
);

CREATE INDEX idx_radar_semantic_decisions_expiry
    ON radar_semantic_decisions (user_id, expires_at);

-- Evaluation ledger (enforces at most one evaluation per logical period and records non-notified runs).
CREATE TABLE radar_evaluations (
    id UUID PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    logical_period_date DATE NOT NULL,
    window_start DATE NOT NULL,
    window_end DATE NOT NULL,
    outcome VARCHAR(24) NOT NULL
        CHECK (outcome IN ('NOTIFIED', 'NO_FINDING', 'LEARNING', 'HISTORY_LIMITED', 'INVALIDATED', 'FAILED_RETRYABLE', 'FAILED_TERMINAL')),
    discard_reason VARCHAR(64),
    rows_analyzed INTEGER NOT NULL DEFAULT 0 CHECK (rows_analyzed >= 0),
    tokens_estimated INTEGER NOT NULL DEFAULT 0 CHECK (tokens_estimated >= 0),
    tokens_billed INTEGER CHECK (tokens_billed IS NULL OR tokens_billed >= 0),
    data_fingerprint VARCHAR(64) CHECK (data_fingerprint IS NULL OR data_fingerprint ~ '^[0-9a-f]{64}$'),
    evaluated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (user_id, logical_period_date),
    CHECK (window_end >= window_start)
);

-- Persistent in-app notifications (no raw movement notes duplicated here).
CREATE TABLE radar_notifications (
    id UUID PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    evaluation_id UUID NOT NULL REFERENCES radar_evaluations(id) ON DELETE CASCADE,
    logical_period_date DATE NOT NULL,
    pattern_id VARCHAR(67) NOT NULL CHECK (pattern_id ~ '^v1_[0-9a-f]{64}$'),
    evidence_type VARCHAR(16) NOT NULL CHECK (evidence_type IN ('NOTE', 'CATEGORY')),
    category_id BIGINT,
    window_start DATE NOT NULL,
    window_end DATE NOT NULL,
    currency VARCHAR(3) NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    limit_amount NUMERIC(12, 2) CHECK (limit_amount IS NULL OR limit_amount > 0),
    limit_source VARCHAR(16) NOT NULL CHECK (limit_source IN ('PERSONAL', 'NONE')),
    included_count INTEGER NOT NULL CHECK (included_count >= 0),
    included_subtotal NUMERIC(12, 2) NOT NULL CHECK (included_subtotal >= 0),
    total_count INTEGER NOT NULL CHECK (total_count >= 0),
    total_amount NUMERIC(12, 2) NOT NULL CHECK (total_amount >= 0),
    distinct_dates INTEGER NOT NULL CHECK (distinct_dates >= 0),
    span_days INTEGER NOT NULL CHECK (span_days >= 0),
    comparison_delta NUMERIC(12, 2),
    comparison_previous_subtotal NUMERIC(12, 2) CHECK (comparison_previous_subtotal IS NULL OR comparison_previous_subtotal >= 0),
    comparison_period_start DATE,
    comparison_period_end DATE,
    annual_scenario NUMERIC(12, 2) CHECK (annual_scenario IS NULL OR annual_scenario >= 0),
    analysis_version VARCHAR(16) NOT NULL DEFAULT 'v1',
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'CORRECTED', 'WITHDRAWN')),
    read_at TIMESTAMPTZ,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (user_id, logical_period_date),
    CHECK (window_end >= window_start),
    CHECK (total_count >= included_count),
    CHECK (total_amount >= included_subtotal),
    CONSTRAINT fk_radar_notifications_category_owner
        FOREIGN KEY (category_id, user_id) REFERENCES categories(id, user_id) ON DELETE SET NULL (category_id)
);

CREATE INDEX idx_radar_notifications_inbox
    ON radar_notifications (user_id, created_at DESC, id DESC);

-- Exact movement references backing each notification (live notes hydrated via transactions facade; cascades on delete).
CREATE TABLE radar_notification_items (
    notification_id UUID NOT NULL REFERENCES radar_notifications(id) ON DELETE CASCADE,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    movement_id BIGINT NOT NULL,
    member_id VARCHAR(67) NOT NULL CHECK (member_id ~ '^(v1_[0-9a-f]{64}|mov_[0-9]+)$'),
    included BOOLEAN NOT NULL,
    reason VARCHAR(32) NOT NULL
        CHECK (reason IN ('WITHIN_PERSONAL_LIMIT', 'FREQUENT_GROUP_REFERENCE', 'ABOVE_PERSONAL_LIMIT', 'USER_EXCLUDED')),
    movement_date TIMESTAMP(6) NOT NULL,
    movement_amount NUMERIC(12, 2) NOT NULL CHECK (movement_amount > 0),
    PRIMARY KEY (notification_id, movement_id),
    CONSTRAINT fk_radar_notification_items_movement_owner
        FOREIGN KEY (movement_id, user_id) REFERENCES movements(id, user_id) ON DELETE CASCADE
);

CREATE INDEX idx_radar_notification_items_movement
    ON radar_notification_items (user_id, movement_id);

-- Per-user monthly Jev token quota accounting (private tenant table with FORCE RLS).
CREATE TABLE radar_user_quota (
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    usage_month CHAR(7) NOT NULL CHECK (usage_month ~ '^[0-9]{4}-(0[1-9]|1[0-2])$'),
    reserved_tokens BIGINT NOT NULL DEFAULT 0 CHECK (reserved_tokens >= 0),
    billed_tokens BIGINT CHECK (billed_tokens IS NULL OR billed_tokens >= 0),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (user_id, usage_month)
);

-- Enable and FORCE RLS on all private tenant tables.
ALTER TABLE radar_preferences ENABLE ROW LEVEL SECURITY;
ALTER TABLE radar_preferences FORCE ROW LEVEL SECURITY;
CREATE POLICY radar_preferences_tenant_isolation ON radar_preferences
    USING (user_id = NULLIF(current_setting('app.current_user_id', true), '')::BIGINT)
    WITH CHECK (user_id = NULLIF(current_setting('app.current_user_id', true), '')::BIGINT);

ALTER TABLE radar_pattern_states ENABLE ROW LEVEL SECURITY;
ALTER TABLE radar_pattern_states FORCE ROW LEVEL SECURITY;
CREATE POLICY radar_pattern_states_tenant_isolation ON radar_pattern_states
    USING (user_id = NULLIF(current_setting('app.current_user_id', true), '')::BIGINT)
    WITH CHECK (user_id = NULLIF(current_setting('app.current_user_id', true), '')::BIGINT);

ALTER TABLE radar_pattern_exclusions ENABLE ROW LEVEL SECURITY;
ALTER TABLE radar_pattern_exclusions FORCE ROW LEVEL SECURITY;
CREATE POLICY radar_pattern_exclusions_tenant_isolation ON radar_pattern_exclusions
    USING (user_id = NULLIF(current_setting('app.current_user_id', true), '')::BIGINT)
    WITH CHECK (user_id = NULLIF(current_setting('app.current_user_id', true), '')::BIGINT);

ALTER TABLE radar_semantic_decisions ENABLE ROW LEVEL SECURITY;
ALTER TABLE radar_semantic_decisions FORCE ROW LEVEL SECURITY;
CREATE POLICY radar_semantic_decisions_tenant_isolation ON radar_semantic_decisions
    USING (user_id = NULLIF(current_setting('app.current_user_id', true), '')::BIGINT)
    WITH CHECK (user_id = NULLIF(current_setting('app.current_user_id', true), '')::BIGINT);

ALTER TABLE radar_evaluations ENABLE ROW LEVEL SECURITY;
ALTER TABLE radar_evaluations FORCE ROW LEVEL SECURITY;
CREATE POLICY radar_evaluations_tenant_isolation ON radar_evaluations
    USING (user_id = NULLIF(current_setting('app.current_user_id', true), '')::BIGINT)
    WITH CHECK (user_id = NULLIF(current_setting('app.current_user_id', true), '')::BIGINT);

ALTER TABLE radar_notifications ENABLE ROW LEVEL SECURITY;
ALTER TABLE radar_notifications FORCE ROW LEVEL SECURITY;
CREATE POLICY radar_notifications_tenant_isolation ON radar_notifications
    USING (user_id = NULLIF(current_setting('app.current_user_id', true), '')::BIGINT)
    WITH CHECK (user_id = NULLIF(current_setting('app.current_user_id', true), '')::BIGINT);

ALTER TABLE radar_notification_items ENABLE ROW LEVEL SECURITY;
ALTER TABLE radar_notification_items FORCE ROW LEVEL SECURITY;
CREATE POLICY radar_notification_items_tenant_isolation ON radar_notification_items
    USING (user_id = NULLIF(current_setting('app.current_user_id', true), '')::BIGINT)
    WITH CHECK (user_id = NULLIF(current_setting('app.current_user_id', true), '')::BIGINT);

ALTER TABLE radar_user_quota ENABLE ROW LEVEL SECURITY;
ALTER TABLE radar_user_quota FORCE ROW LEVEL SECURITY;
CREATE POLICY radar_user_quota_tenant_isolation ON radar_user_quota
    USING (user_id = NULLIF(current_setting('app.current_user_id', true), '')::BIGINT)
    WITH CHECK (user_id = NULLIF(current_setting('app.current_user_id', true), '')::BIGINT);

-- Least-privilege runtime grants to the application role.
DO $$
DECLARE
    app_role_name TEXT := '${app-role}';
BEGIN
    IF app_role_name !~ '^[A-Za-z_][A-Za-z0-9_]*$' THEN
        RAISE EXCEPTION 'Unsafe DB_APP_USERNAME value for grants';
    END IF;
    EXECUTE format('GRANT SELECT, INSERT, UPDATE, DELETE ON public.radar_schedule_index TO %I', app_role_name);
    EXECUTE format('GRANT SELECT, INSERT, UPDATE ON public.radar_global_quota TO %I', app_role_name);
    EXECUTE format('GRANT SELECT, INSERT, UPDATE, DELETE ON public.radar_preferences TO %I', app_role_name);
    EXECUTE format('GRANT SELECT, INSERT, UPDATE, DELETE ON public.radar_pattern_states TO %I', app_role_name);
    EXECUTE format('GRANT SELECT, INSERT, DELETE ON public.radar_pattern_exclusions TO %I', app_role_name);
    EXECUTE format('GRANT SELECT, INSERT, UPDATE, DELETE ON public.radar_semantic_decisions TO %I', app_role_name);
    EXECUTE format('GRANT SELECT, INSERT, UPDATE ON public.radar_evaluations TO %I', app_role_name);
    EXECUTE format('GRANT SELECT, INSERT, UPDATE, DELETE ON public.radar_notifications TO %I', app_role_name);
    EXECUTE format('GRANT SELECT, INSERT, UPDATE, DELETE ON public.radar_notification_items TO %I', app_role_name);
    EXECUTE format('GRANT SELECT, INSERT, UPDATE ON public.radar_user_quota TO %I', app_role_name);
END $$;
