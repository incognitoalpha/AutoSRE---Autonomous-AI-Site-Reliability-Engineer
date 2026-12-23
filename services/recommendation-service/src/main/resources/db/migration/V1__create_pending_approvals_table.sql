-- Pending approvals table for sync approval gate (M4-06).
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
