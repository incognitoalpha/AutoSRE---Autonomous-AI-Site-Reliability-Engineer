-- Canonical audit_log schema shared across services (M5-06).
-- Idempotent so it is safe to run alongside infra/postgres migrations.
CREATE TABLE IF NOT EXISTS audit_log (
    id BIGSERIAL PRIMARY KEY,
    plan_id VARCHAR(255),
    action_type VARCHAR(100) NOT NULL,
    target VARCHAR(255),
    target_service VARCHAR(255),
    executor VARCHAR(255),
    agent_id VARCHAR(100),
    outcome VARCHAR(50) NOT NULL,
    duration_ms BIGINT NOT NULL DEFAULT 0,
    error_message TEXT,
    details TEXT,
    executed_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW()
);

ALTER TABLE audit_log ADD COLUMN IF NOT EXISTS plan_id VARCHAR(255);
ALTER TABLE audit_log ADD COLUMN IF NOT EXISTS target VARCHAR(255);
ALTER TABLE audit_log ADD COLUMN IF NOT EXISTS executor VARCHAR(255);
ALTER TABLE audit_log ADD COLUMN IF NOT EXISTS error_message TEXT;

CREATE INDEX IF NOT EXISTS idx_audit_log_plan_id ON audit_log(plan_id);
CREATE INDEX IF NOT EXISTS idx_audit_log_executed_at ON audit_log(executed_at DESC);
