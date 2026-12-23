-- Canonical gateway/recommendation schema (idempotent, safe alongside infra migrations).

CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE IF NOT EXISTS incidents (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    incident_id VARCHAR(255),
    service_id VARCHAR(255) NOT NULL,
    severity VARCHAR(20) NOT NULL DEFAULT 'HIGH',
    root_cause TEXT,
    recommended_actions JSONB,
    status VARCHAR(50) NOT NULL DEFAULT 'OPEN',
    detected_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    resolved_at TIMESTAMP WITH TIME ZONE,
    embedding VECTOR(1536),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW()
);

ALTER TABLE incidents ADD COLUMN IF NOT EXISTS incident_id VARCHAR(255);
ALTER TABLE incidents ADD COLUMN IF NOT EXISTS recommended_actions JSONB;
ALTER TABLE incidents ADD COLUMN IF NOT EXISTS status VARCHAR(50) NOT NULL DEFAULT 'OPEN';
ALTER TABLE incidents ADD COLUMN IF NOT EXISTS resolved_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE incidents ADD COLUMN IF NOT EXISTS embedding VECTOR(1536);
ALTER TABLE incidents ADD COLUMN IF NOT EXISTS updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW();

CREATE INDEX IF NOT EXISTS idx_incidents_service_id ON incidents(service_id);
CREATE INDEX IF NOT EXISTS idx_incidents_status ON incidents(status);
CREATE INDEX IF NOT EXISTS idx_incidents_detected_at ON incidents(detected_at DESC);

CREATE TABLE IF NOT EXISTS pending_approvals (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    plan_id UUID NOT NULL UNIQUE,
    agent_id VARCHAR(255) NOT NULL,
    alert_id VARCHAR(255) NOT NULL,
    service_id VARCHAR(255) NOT NULL,
    actions_json TEXT,
    risk_level VARCHAR(50) NOT NULL,
    confidence_score DOUBLE PRECISION NOT NULL,
    tier VARCHAR(50) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    approved_at TIMESTAMP WITH TIME ZONE,
    rejected_at TIMESTAMP WITH TIME ZONE,
    approved_by VARCHAR(255),
    rejection_reason TEXT,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    notified BOOLEAN NOT NULL DEFAULT FALSE
);

CREATE INDEX IF NOT EXISTS idx_pending_approvals_plan_id ON pending_approvals(plan_id);
CREATE INDEX IF NOT EXISTS idx_pending_approvals_created_at ON pending_approvals(created_at DESC);

-- Canonical audit_log schema shared with auto-healing-service (M5-06).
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
