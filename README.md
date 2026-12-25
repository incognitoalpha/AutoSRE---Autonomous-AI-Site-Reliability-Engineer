# AutoSRE - Autonomous AI Site Reliability Engineer

[![Java CI with Gradle](https://github.com/incognitoalpha/AutoSRE---Autonomous-AI-Site-Reliability-Engineer/actions/workflows/ci.yml/badge.svg)](https://github.com/incognitoalpha/AutoSRE---Autonomous-AI-Site-Reliability-Engineer/actions/workflows/ci.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](https://opensource.org/licenses/MIT)
[![Java Version](https://img.shields.io/badge/Java-21+-blue.svg)](https://www.oracle.com/java/technologies/javase/jdk21-archive-downloads.html)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.3.x-brightgreen.svg)](https://spring.io/projects/spring-boot)

**Status: M7 Complete - Production Ready**

AutoSRE is an autonomous, multi-agent AI platform that monitors distributed systems, detects anomalies in real time, performs AI-driven root cause analysis, and executes auto-healing remediation actions against Kubernetes.

## Architecture

```mermaid
flowchart TD
    subgraph External["External Environment"]
        DS[Distributed Services]
        K8S[Kubernetes Cluster]
    end

    subgraph Ingestion["Telemetry Ingestion"]
        OTel[OTel Collector]
        Kafka[(Kafka Cluster)]
    end

    subgraph Core["AutoSRE Intelligence Loop"]
        AD[Anomaly Detection]
        AA[AI Agent Service]
        RS[Recommendation Service]
        AH[Auto-Healing Service]
    end

    subgraph Storage["Persistence & Knowledge"]
        DB[(PostgreSQL + pgvector)]
        RD[(Redis Cache)]
    end

    %% Data Flow
    DS -- OTLP --> OTel
    OTel -- Publish --> Kafka
    
    Kafka -- "Metrics/Logs" --> AD
    AD -- "AnomalyAlert" --> Kafka
    Kafka -- "AnomalyAlert" --> AA
    AA -- "RemediationPlan" --> RS
    RS -- "Recommendation" --> Kafka
    Kafka -- "RemediationAction" --> AH

    %% Action & Feedback
    AH -- "Execute" --> K8S
    K8S -- "Status/Events" --> AH
    AH -- "Outcome" --> Kafka
    Kafka -- "Feedback" --> AD

    %% RAG & Context
    AA <--> DB
    RS <--> RD

    subgraph Gateway["Interfaces"]
        API[API Gateway]
        UI[Grafana Dashboard]
    end

    API <--> AA
    API <--> AD
    UI --- Prom[(Prometheus)]
    Prom -- Scrape --> AD
    Prom -- Scrape --> AA
    Prom -- Scrape --> RS
    Prom -- Scrape --> AH
```

### Services Overview

| Service | Port | Responsibility |
| :--- | :--- | :--- |
| **anomaly-detection** | 8081 | Statistical + ML anomaly detection |
| **ai-agent** | 8082 | LLM-powered RCA + multi-agent orchestration |
| **recommendation** | 8083 | Confidence scoring + approval gate routing |
| **auto-healing** | 8084 | Kubernetes action execution + audit logging |
| **api-gateway** | 8080 | REST API + WebSocket + Swagger UI |

## Quick Start

### Prerequisites
- Java 22
- Docker & Docker Compose
- Gradle 8.7+

### 1. Start Infrastructure
```bash
docker compose up -d
```

Verify all containers are healthy:
```bash
docker compose ps
```

### 2. Build All Services
```bash
./gradlew build
```

### 3. Run Tests
```bash
./gradlew test
```

### 4. Run Incident Simulation
```bash
chmod +x scripts/simulate-incident.sh
./scripts/simulate-incident.sh
```

### 5. Access Services

| Service | URL | Description |
|---------|-----|-------------|
| API Gateway | http://localhost:8080 | REST API + Swagger UI |
| Prometheus | http://localhost:9090 | Metrics scrape endpoint |
| Grafana | http://localhost:3000 | Dashboard (admin/admin) |

## Environment Variables

| Variable | Default | Description |
|----------|---------|-------------|
| `AUTOSRE_KAFKA_BOOTSTRAP_SERVERS` | `localhost:9092` | Kafka bootstrap servers |
| `AUTOSRE_DB_HOST` | `localhost` | PostgreSQL host |
| `AUTOSRE_DB_PORT` | `5432` | PostgreSQL port |
| `AUTOSRE_DB_NAME` | `autosre` | PostgreSQL database |
| `AUTOSRE_DB_USER` | `postgres` | PostgreSQL user |
| `AUTOSRE_DB_PASSWORD` | `postgres` | PostgreSQL password |
| `LLM_PROVIDER` | `auto` | Chat provider: `auto`, `anthropic`, `openai`, or `groq` |
| `ANTHROPIC_API_KEY` | (empty) | Anthropic Claude API key |
| `ANTHROPIC_MODEL` | `claude-sonnet-4-20250514` | Anthropic model name |
| `ANTHROPIC_BASE_URL` | (empty) | Optional Anthropic-compatible base URL override |
| `OPENAI_API_KEY` | (empty) | OpenAI API key (used for chat and embeddings) |
| `OPENAI_MODEL` | `gpt-4o-mini` | OpenAI chat model name |
| `OPENAI_BASE_URL` | (empty) | Optional OpenAI-compatible base URL override |
| `GROQ_API_KEY` | (empty) | Groq API key |
| `GROQ_MODEL` | `openai/gpt-oss-120b` | Groq chat model name |
| `GROQ_BASE_URL` | `https://api.groq.com/openai/v1` | Groq OpenAI-compatible base URL |
| `EMBEDDING_PROVIDER` | `auto` | Embedding provider: `auto`, `openai`, or `local` |
| `EMBEDDING_API_KEY` | (empty) | Optional dedicated OpenAI-compatible embeddings key |
| `EMBEDDING_MODEL` | `text-embedding-3-small` | OpenAI-compatible embedding model |
| `EMBEDDING_BASE_URL` | (empty) | Optional OpenAI-compatible embeddings base URL |
| `EMBEDDING_DIMENSIONS` | `1536` | Dimensions for local fallback embeddings |
| `AUTOSRE_K8S_IN_CLUSTER` | `true` | Use in-cluster k8s config |

## LLM Providers

The AI agent works with **any one** of the supported provider keys. Set one of
`ANTHROPIC_API_KEY`, `OPENAI_API_KEY`, or `GROQ_API_KEY` and start the service.
In `auto` mode (`LLM_PROVIDER=auto`) the first configured key wins in the order
Anthropic → OpenAI → Groq. Set `LLM_PROVIDER` explicitly to override that when
multiple keys are present.

| Provider | Key | Chat model default | Embeddings behavior |
|----------|-----|--------------------|---------------------|
| Anthropic | `ANTHROPIC_API_KEY` | `claude-sonnet-4-20250514` | Local deterministic 1536-d fallback unless `OPENAI_API_KEY`/`EMBEDDING_API_KEY` is also set |
| OpenAI | `OPENAI_API_KEY` | `gpt-4o-mini` | Uses the same key with `text-embedding-3-small` |
| Groq | `GROQ_API_KEY` | `openai/gpt-oss-120b` | Local deterministic 1536-d fallback unless `OPENAI_API_KEY`/`EMBEDDING_API_KEY` is also set |

Groq is accessed through its OpenAI-compatible API. Model names and base URLs
for all providers are configurable with the environment variables above. For
offline or mock-provider runs, set `ANTHROPIC_BASE_URL`, `OPENAI_BASE_URL`,
`GROQ_BASE_URL`, or `EMBEDDING_BASE_URL` as needed; when only an Anthropic or
Groq key is set, embeddings automatically use the built-in local hashing model
so no second key is required.

### Run the AI Agent with a provider key

Start the built service with **any one** of the keys and restart it after
changing environment variables:

```bash
# Groq (live-tested with openai/gpt-oss-120b; uses local 1536-d embeddings)
LLM_PROVIDER=groq \
GROQ_API_KEY=gsk_... \
POSTGRES_PASSWORD=autosre123 \
java -jar services/ai-agent-service/build/libs/ai-agent-service.jar

# OpenAI (chat + OpenAI embeddings)
LLM_PROVIDER=openai \
OPENAI_API_KEY=sk-... \
POSTGRES_PASSWORD=autosre123 \
java -jar services/ai-agent-service/build/libs/ai-agent-service.jar

# Anthropic (Claude chat; uses local 1536-d embeddings unless an embedding key is set)
LLM_PROVIDER=anthropic \
ANTHROPIC_API_KEY=sk-ant-... \
POSTGRES_PASSWORD=autosre123 \
java -jar services/ai-agent-service/build/libs/ai-agent-service.jar
```

On Windows PowerShell set the variables with `$env:NAME='value'` before running
`java -jar`. The Groq default model (`openai/gpt-oss-120b`) has been verified
against the live Groq API; if your Groq account exposes a different model, set
`GROQ_MODEL` accordingly (for example `qwen/qwen3.8-27b` or
`openai/gpt-oss-20b`).

## API Endpoints

### Incidents
- `GET /api/v1/incidents` - List incidents (paginated)
- `GET /api/v1/incidents/{id}` - Get incident by ID

### Recommendations
- `GET /api/v1/recommendations` - List recommendations
- `GET /api/v1/recommendations/{planId}` - Get recommendation by plan ID

### Approvals
- `POST /api/v1/approvals/{planId}/approve` - Approve a plan
- `POST /api/v1/approvals/{planId}/reject` - Reject a plan

### Audit
- `GET /api/v1/audit` - Query audit log (paginated)

### WebSocket
- `ws://localhost:8080/ws/alerts` - Real-time anomaly stream

## Approval Tiers

| Tier | Condition | Behavior |
|------|-----------|----------|
| AUTO | LOW risk + confidence ≥ 0.90 | Execute immediately |
| ASYNC | MEDIUM risk + confidence ≥ 0.75 | Notify on-call, auto-execute after 5 min |
| SYNC | HIGH risk or confidence < 0.75 | Block until explicit approval |

## Kubernetes Deployment

### Helm Chart
```bash
# Install with Helm
helm install autosre ./helm/autosre \
  --set services.anomaly_detection.enabled=true \
  --set services.ai_agent.enabled=true \
  --set services.recommendation.enabled=true \
  --set services.auto_healing.enabled=true \
  --set services.api_gateway.enabled=true

# Verify deployment
kubectl get pods -l app=autosre

# Check logs
kubectl logs -l app=autosre -f
```

### RBAC
The auto-healing service requires:
- `deployments` get, patch, scale, rollback
- `pods` get, delete, list, watch

ServiceAccount and Role/RoleBinding are created via Helm.

## Development

### Build Specific Service
```bash
./gradlew :services:anomaly-detection-service:build
```

### Run with Custom Config
```bash
AUTOSRE_KAFKA_BOOTSTRAP=my-kafka:9092 ./gradlew bootRun
```

### Add New Agent
1. Create agent class extending `BaseAgent`
2. Add to `AgentOrchestrator`
3. Configure in `AgentContext`
4. Write tests

## Monitoring

### Prometheus Metrics
All services expose metrics at `/actuator/prometheus`:
- `autosre_anomaly_detected_total` - Anomaly detection counter
- `autosre_rca_duration_seconds` - RCA latency histogram
- `autosre_healing_action_total` - Healing action counter
- `autosre_confidence_score` - Recommendation confidence gauge

### Grafana Dashboard
Import `helm/autosre/grafana-dashboard.json` for:
- Kafka consumer lag
- Anomaly detection rate
- RCA latency
- Healing success rate
- Agent confidence scores

## Testing

### Run All Tests
```bash
./gradlew test
```

### Run Service Tests
```bash
./gradlew :services:anomaly-detection-service:test
```

### Integration Tests
Use Testcontainers for integration testing:
```bash
./gradlew :services:ai-agent-service:test --info
```

## Project Structure

```
autosre/
├── PRD.md                    # Project specification
├── README.md                 # This file
├── build.gradle              # Root Gradle build
├── settings.gradle           # Multi-project config
├── docker-compose.yml        # Infrastructure
├── docker-compose.monitoring.yml  # Monitoring stack
│
├── services/
│   ├── anomaly-detection-service/  # M1
│   ├── ai-agent-service/           # M2-M3
│   ├── recommendation-service/      # M4
│   ├── auto-healing-service/       # M5
│   └── api-gateway-service/        # M6
│
├── shared/
│   └── autosre-common/            # Shared models/exceptions
│
├── helm/
│   └── autosre/                   # Helm chart
│
├── scripts/
│   ├── seed-runbooks.py           # RAG embedding script
│   └── simulate-incident.sh       # E2E test script
│
└── infra/
    ├── kafka/                     # Topic configuration
    ├── postgres/                  # Flyway migrations
    └── otel/                      # OpenTelemetry config
```

## License

MIT