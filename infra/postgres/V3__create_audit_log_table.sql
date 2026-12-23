-- Canonical audit_log schema shared with auto-healing and api-gateway services.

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

CREATE INDEX IF NOT EXISTS idx_audit_log_plan_id ON audit_log(plan_id);
CREATE INDEX IF NOT EXISTS idx_audit_log_action_type ON audit_log(action_type);
CREATE INDEX IF NOT EXISTS idx_audit_log_executed_at ON audit_log(executed_at DESC);

COMMENT ON TABLE audit_log IS 'Immutable audit trail of all AutoSRE actions';
COMMENT ON COLUMN audit_log.outcome IS 'SUCCESS, FAILURE, or ERROR';
