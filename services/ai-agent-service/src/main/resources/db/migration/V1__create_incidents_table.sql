-- Canonical incidents schema for ai-agent RAG storage.
-- Idempotent and non-destructive so it is safe to run alongside other services' migrations.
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

CREATE UNIQUE INDEX IF NOT EXISTS idx_incidents_incident_id ON incidents(incident_id);
CREATE INDEX IF NOT EXISTS idx_incidents_service_id ON incidents(service_id);
CREATE INDEX IF NOT EXISTS idx_incidents_detected_at ON incidents(detected_at DESC);
CREATE INDEX IF NOT EXISTS idx_incidents_embedding
    ON incidents USING ivfflat (embedding vector_cosine_ops) WITH (lists = 100);

-- Runbook chunks table used by RunbookRetrievalServiceImpl.
CREATE TABLE IF NOT EXISTS runbook_chunks (
    id BIGSERIAL PRIMARY KEY,
    runbook_name VARCHAR(255) NOT NULL,
    chunk_index INT NOT NULL,
    section VARCHAR(255),
    content TEXT NOT NULL,
    embedding VECTOR(1536),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    UNIQUE (runbook_name, chunk_index)
);

CREATE INDEX IF NOT EXISTS idx_runbook_chunks_embedding
    ON runbook_chunks USING ivfflat (embedding vector_cosine_ops) WITH (lists = 100);
