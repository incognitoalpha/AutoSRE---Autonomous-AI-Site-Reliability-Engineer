-- Drop existing incidents table if it exists
DROP TABLE IF EXISTS incidents CASCADE;

-- Create incidents table for storing root cause analysis with embeddings
CREATE TABLE incidents (
    incident_id VARCHAR(255) PRIMARY KEY,
    service_id VARCHAR(255) NOT NULL,
    root_cause TEXT NOT NULL,
    recommended_actions JSONB,
    embedding VECTOR(1536),
    detected_at TIMESTAMP NOT NULL DEFAULT NOW(),
    created_at TIMESTAMP NOT NULL DEFAULT NOW()
);

-- Create index on service_id for faster lookups
CREATE INDEX idx_incidents_service_id ON incidents(service_id);

-- Create index on detected_at for time-based queries
CREATE INDEX idx_incidents_detected_at ON incidents(detected_at DESC);

-- Create index for vector similarity search using pgvector
CREATE INDEX idx_incidents_embedding ON incidents USING ivfflat (embedding vector_cosine_ops)
    WITH (lists = 100);
