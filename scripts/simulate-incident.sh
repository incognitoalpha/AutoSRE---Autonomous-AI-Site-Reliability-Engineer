#!/usr/bin/env bash
# simulate-incident.sh - AutoSRE end-to-end incident simulation (M7-06 / M7-VG-04).
#
# Publishes a normal latency baseline followed by synthetic high-latency metric
# events for payment-service and verifies the complete incident lifecycle:
#   1. anomaly detected on autosre.alerts.anomalies
#   2. RCA persisted to Postgres incidents (root_cause + embedding)
#   3. remediation plan published on autosre.remediation.plans
#   4. plan approved and action published on autosre.actions.remediation
#   5. healing executed (audit_log row + Kubernetes replicas when available)
#   6. feedback loop metric published on autosre.telemetry.metrics
#
# Requirements:
#   - Docker (Kafka and Postgres containers) or host Kafka CLI + psql
#   - python3 or python
#   - curl/gateway optional (audit API cross-check)
#   - kubectl optional (Kubernetes replica verification)
#
# Tunables (environment variables):
#   KAFKA_CONTAINER=autosre-kafka      POSTGRES_CONTAINER=autosre-postgres
#   KAFKA_INTERNAL_BOOTSTRAP=localhost:9092
#   KAFKA_BOOTSTRAP=localhost:29092    (host Kafka CLI mode only)
#   POSTGRES_DB=autosre POSTGRES_USER=autosre POSTGRES_PASSWORD=autosre123
#   GATEWAY_URL=http://localhost:8080
#   SERVICE_ID=payment-service         METRIC_NAME=http_request_latency_ms
#   BASELINE_SAMPLES=30                SPIKE_EVENTS=200
#   E2E_TIMEOUT_SECONDS=600            ALERT_TIMEOUT_SECONDS=90
#   RCA_TIMEOUT_SECONDS=120            PLAN_TIMEOUT_SECONDS=120
#   HEAL_TIMEOUT_SECONDS=120           FEEDBACK_TIMEOUT_SECONDS=60
#   RESET_K8S_REPLICAS=true            K8S_NAMESPACE=default

set -euo pipefail

# Keep POSIX container paths intact when invoked from MSYS/Git Bash on Windows.
export MSYS_NO_PATHCONV=1

KAFKA_CONTAINER="${KAFKA_CONTAINER:-autosre-kafka}"
KAFKA_INTERNAL_BOOTSTRAP="${KAFKA_INTERNAL_BOOTSTRAP:-localhost:9092}"
KAFKA_BOOTSTRAP="${KAFKA_BOOTSTRAP:-localhost:29092}"
KAFKA_CLI_DIR="${KAFKA_CLI_DIR:-/usr/bin}"

POSTGRES_CONTAINER="${POSTGRES_CONTAINER:-autosre-postgres}"
POSTGRES_DB="${POSTGRES_DB:-autosre}"
POSTGRES_USER="${POSTGRES_USER:-autosre}"
POSTGRES_PASSWORD="${POSTGRES_PASSWORD:-autosre123}"
POSTGRES_HOST="${POSTGRES_HOST:-localhost}"
POSTGRES_PORT="${POSTGRES_PORT:-5433}"

GATEWAY_URL="${GATEWAY_URL:-http://localhost:8080}"

SERVICE_ID="${SERVICE_ID:-payment-service}"
METRIC_NAME="${METRIC_NAME:-http_request_latency_ms}"
BASELINE_SAMPLES="${BASELINE_SAMPLES:-30}"
SPIKE_EVENTS="${SPIKE_EVENTS:-200}"
E2E_TIMEOUT_SECONDS="${E2E_TIMEOUT_SECONDS:-600}"
ALERT_TIMEOUT_SECONDS="${ALERT_TIMEOUT_SECONDS:-90}"
RCA_TIMEOUT_SECONDS="${RCA_TIMEOUT_SECONDS:-120}"
PLAN_TIMEOUT_SECONDS="${PLAN_TIMEOUT_SECONDS:-120}"
HEAL_TIMEOUT_SECONDS="${HEAL_TIMEOUT_SECONDS:-120}"
FEEDBACK_TIMEOUT_SECONDS="${FEEDBACK_TIMEOUT_SECONDS:-60}"

RESET_K8S_REPLICAS="${RESET_K8S_REPLICAS:-true}"
K8S_NAMESPACE="${K8S_NAMESPACE:-default}"

TOPIC_METRICS="autosre.telemetry.metrics"
TOPIC_ALERTS="autosre.alerts.anomalies"
TOPIC_PLANS="autosre.remediation.plans"
TOPIC_ACTIONS="autosre.actions.remediation"

die() {
  echo "ERROR: $*" >&2
  exit 1
}

validate_positive_int() {
  local name="$1" value="$2"
  case "$value" in
    ""|*[!0-9]*) die "$name must be a positive integer (got '$value')" ;;
  esac
  if [ "$value" -le 0 ]; then
    die "$name must be greater than zero (got '$value')"
  fi
}

validate_positive_int "BASELINE_SAMPLES" "$BASELINE_SAMPLES"
validate_positive_int "SPIKE_EVENTS" "$SPIKE_EVENTS"
validate_positive_int "E2E_TIMEOUT_SECONDS" "$E2E_TIMEOUT_SECONDS"

# ---------------------------------------------------------------------------
# Preflight checks
# ---------------------------------------------------------------------------

PYTHON_BIN=""
for candidate in python3 python; do
  if command -v "$candidate" >/dev/null 2>&1 && "$candidate" -c 'import sys' >/dev/null 2>&1; then
    PYTHON_BIN="$candidate"
    break
  fi
done
if [ -z "$PYTHON_BIN" ]; then
  die "python3 or python is required to generate events and parse JSON"
fi

KAFKA_MODE=""
KAFKA_CLI_SUFFIX=""
if command -v docker >/dev/null 2>&1 && docker inspect "$KAFKA_CONTAINER" >/dev/null 2>&1; then
  KAFKA_MODE="docker"
  KAFKA_BOOTSTRAP="$KAFKA_INTERNAL_BOOTSTRAP"
elif command -v kafka-console-producer.sh >/dev/null 2>&1 && command -v kafka-topics.sh >/dev/null 2>&1; then
  KAFKA_MODE="host"
  KAFKA_CLI_SUFFIX=".sh"
elif command -v kafka-console-producer >/dev/null 2>&1 && command -v kafka-topics >/dev/null 2>&1; then
  KAFKA_MODE="host"
else
  die "Kafka CLI not found: expected running container '$KAFKA_CONTAINER' or host kafka-topics/kafka-console-producer"
fi

POSTGRES_MODE=""
if command -v docker >/dev/null 2>&1 && docker inspect "$POSTGRES_CONTAINER" >/dev/null 2>&1; then
  POSTGRES_MODE="docker"
elif command -v psql >/dev/null 2>&1; then
  POSTGRES_MODE="host"
else
  die "Postgres client not found: expected running container '$POSTGRES_CONTAINER' or host psql"
fi

kafka_topics_list() {
  if [ "$KAFKA_MODE" = "docker" ]; then
    docker exec "$KAFKA_CONTAINER" "$KAFKA_CLI_DIR/kafka-topics" \
      --bootstrap-server "$KAFKA_BOOTSTRAP" --list
  else
    "kafka-topics$KAFKA_CLI_SUFFIX" --bootstrap-server "$KAFKA_BOOTSTRAP" --list
  fi
}

kafka_consume() {
  local topic="$1"
  local timeout_ms="${2:-2000}"
  if [ "$KAFKA_MODE" = "docker" ]; then
    docker exec "$KAFKA_CONTAINER" "$KAFKA_CLI_DIR/kafka-console-consumer" \
      --bootstrap-server "$KAFKA_BOOTSTRAP" --topic "$topic" \
      --from-beginning --timeout-ms "$timeout_ms" 2>/dev/null || true
  else
    "kafka-console-consumer$KAFKA_CLI_SUFFIX" \
      --bootstrap-server "$KAFKA_BOOTSTRAP" --topic "$topic" \
      --from-beginning --timeout-ms "$timeout_ms" 2>/dev/null || true
  fi
}

kafka_produce_keyed() {
  local topic="$1"
  if [ "$KAFKA_MODE" = "docker" ]; then
    docker exec -i "$KAFKA_CONTAINER" "$KAFKA_CLI_DIR/kafka-console-producer" \
      --bootstrap-server "$KAFKA_BOOTSTRAP" --topic "$topic" \
      --property parse.key=true --property "key.separator=|" >/dev/null
  else
    "kafka-console-producer$KAFKA_CLI_SUFFIX" \
      --bootstrap-server "$KAFKA_BOOTSTRAP" --topic "$topic" \
      --property parse.key=true --property "key.separator=|" >/dev/null
  fi
}

psql_query() {
  local sql="$1"
  if [ "$POSTGRES_MODE" = "docker" ]; then
    docker exec -e "PGPASSWORD=$POSTGRES_PASSWORD" "$POSTGRES_CONTAINER" \
      psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" \
      -t -A -F '|' -v ON_ERROR_STOP=1 -c "$sql"
  else
    PGPASSWORD="$POSTGRES_PASSWORD" psql \
      -h "$POSTGRES_HOST" -p "$POSTGRES_PORT" \
      -U "$POSTGRES_USER" -d "$POSTGRES_DB" \
      -t -A -F '|' -v ON_ERROR_STOP=1 -c "$sql"
  fi
}

KAFKA_TOPICS="$(kafka_topics_list 2>/dev/null || true)"
if [ -z "$KAFKA_TOPICS" ]; then
  die "Cannot connect to Kafka at $KAFKA_BOOTSTRAP (mode=$KAFKA_MODE). Ensure Kafka is running."
fi
for topic in "$TOPIC_METRICS" "$TOPIC_ALERTS" "$TOPIC_PLANS" "$TOPIC_ACTIONS"; do
  if ! printf '%s\n' "$KAFKA_TOPICS" | grep -Fxq "$topic"; then
    die "Required Kafka topic '$topic' does not exist. Start the AutoSRE services before running this scenario."
  fi
done

if [ "$(psql_query 'SELECT 1;' 2>/dev/null || true)" != "1" ]; then
  die "Cannot query Postgres database '$POSTGRES_DB' as '$POSTGRES_USER' (mode=$POSTGRES_MODE)."
fi

# Resolve k3d kubeconfig on Windows/MSYS when KUBECONFIG is not already set.
K8S_ENABLED="false"
if command -v kubectl >/dev/null 2>&1; then
  if [ -z "${KUBECONFIG:-}" ] && [ -f "$HOME/.config/k3d/kubeconfig-autosre-test.yaml" ]; then
    if command -v cygpath >/dev/null 2>&1; then
      KUBECONFIG="$(cygpath -w "$HOME/.config/k3d/kubeconfig-autosre-test.yaml" 2>/dev/null \
        || echo "$HOME/.config/k3d/kubeconfig-autosre-test.yaml")"
    else
      KUBECONFIG="$HOME/.config/k3d/kubeconfig-autosre-test.yaml"
    fi
    export KUBECONFIG
  fi
  if kubectl -n "$K8S_NAMESPACE" get deployment "$SERVICE_ID" >/dev/null 2>&1; then
    K8S_ENABLED="true"
  fi
fi

echo "=== AutoSRE End-to-End Incident Simulation (M7-06 / M7-VG-04) ==="
echo "Kafka:    mode=$KAFKA_MODE bootstrap=$KAFKA_BOOTSTRAP"
echo "Postgres: mode=$POSTGRES_MODE database=$POSTGRES_DB"
echo "Target:   service=$SERVICE_ID metric=$METRIC_NAME"
echo "Events:   baseline=$BASELINE_SAMPLES highLatencySpikes=$SPIKE_EVENTS"
echo "Timeout:  ${E2E_TIMEOUT_SECONDS}s from spike publication"
echo ""

# Put the target deployment into a known pre-healing state so the scale action
# produces an observable replica change (1 -> 2).
K8S_PRE_REPLICAS=""
if [ "$K8S_ENABLED" = "true" ] && [ "$RESET_K8S_REPLICAS" = "true" ]; then
  echo "[setup] Scaling Kubernetes deployment $K8S_NAMESPACE/$SERVICE_ID to 1 replica before simulation..."
  if ! kubectl -n "$K8S_NAMESPACE" scale deployment "$SERVICE_ID" --replicas=1 >/dev/null 2>&1; then
    die "Failed to reset $K8S_NAMESPACE/$SERVICE_ID to 1 replica (set RESET_K8S_REPLICAS=false to skip)"
  fi
  kubectl -n "$K8S_NAMESPACE" rollout status deployment "$SERVICE_ID" --timeout=120s >/dev/null 2>&1 || true
  sleep 1
fi
if [ "$K8S_ENABLED" = "true" ]; then
  K8S_PRE_REPLICAS="$(kubectl -n "$K8S_NAMESPACE" get deployment "$SERVICE_ID" \
    -o jsonpath='{.spec.replicas}' 2>/dev/null || true)"
  echo "[setup] Kubernetes deployment $K8S_NAMESPACE/$SERVICE_ID currently has replicas=${K8S_PRE_REPLICAS:-unknown}"
else
  echo "[setup] Kubernetes deployment check disabled (kubectl or $SERVICE_ID deployment unavailable)"
fi

generate_events() {
  local phase="$1" count="$2"
  "$PYTHON_BIN" - "$phase" "$count" "$SERVICE_ID" "$METRIC_NAME" <<'PY'
import datetime
import json
import random
import sys
import uuid

phase, count, service, metric = sys.argv[1], int(sys.argv[2]), sys.argv[3], sys.argv[4]
seed = 20261224 if phase == "baseline" else 20261225
rng = random.Random(seed)
now = datetime.datetime.now(datetime.timezone.utc)
for index in range(count):
    if phase == "baseline":
        value = round(100.0 + rng.uniform(-8.0, 8.0), 2)
        label = "baseline"
    else:
        value = round(rng.uniform(1200.0, 1500.0), 2)
        label = "high-latency-spike"
    captured = now + datetime.timedelta(milliseconds=index * 10)
    event = {
        "eventId": str(uuid.uuid4()),
        "serviceId": service,
        "metricName": metric,
        "value": value,
        "timestamp": captured.isoformat(timespec="milliseconds").replace("+00:00", "Z"),
        "labels": {"env": "simulation", "region": "local", "phase": label},
        "traceId": "sim-%s-%04d" % (label, index),
        "spanId": "span-%04d" % index,
    }
    print("%s|%s" % (service, json.dumps(event, separators=(",", ":"))))
PY
}

# Use a single Kafka key so all events land on one partition and are consumed in
# publication order. This guarantees the 30-sample baseline is complete before
# the first high-latency spike is evaluated.
echo ""
echo "[setup] Publishing $BASELINE_SAMPLES baseline normal latency samples..."
generate_events baseline "$BASELINE_SAMPLES" | kafka_produce_keyed "$TOPIC_METRICS"
sleep 3

SPIKE_START_MS="$("$PYTHON_BIN" -c 'import time; print(int(time.time() * 1000))')"
SPIKE_START_EPOCH="$((SPIKE_START_MS / 1000))"
SIM_DEADLINE="$((SPIKE_START_EPOCH + E2E_TIMEOUT_SECONDS))"

stage_deadline() {
  local seconds="$1" now candidate
  now="$(date +%s)"
  candidate="$((now + seconds))"
  if [ "$candidate" -lt "$SIM_DEADLINE" ]; then
    echo "$candidate"
  else
    echo "$SIM_DEADLINE"
  fi
}

echo "[setup] Publishing $SPIKE_EVENTS synthetic high-latency metric events..."
generate_events spike "$SPIKE_EVENTS" | kafka_produce_keyed "$TOPIC_METRICS"
echo "[setup] All events published at $(date -u +%Y-%m-%dT%H:%M:%SZ). Waiting for pipeline..."
echo ""

# ---------------------------------------------------------------------------
# Stage 1: anomaly detected
# ---------------------------------------------------------------------------
echo "[1/6] Waiting for anomaly alert on $TOPIC_ALERTS..."
ALERT_FOUND=""
ALERT_DEADLINE="$(stage_deadline "$ALERT_TIMEOUT_SECONDS")"
while [ "$(date +%s)" -lt "$ALERT_DEADLINE" ]; do
  ALERT_FOUND="$(kafka_consume "$TOPIC_ALERTS" 2000 | "$PYTHON_BIN" -c '
import datetime
import json
import sys

def to_ms(value):
    if isinstance(value, (int, float)):
        numeric = float(value)
        return numeric * 1000.0 if abs(numeric) < 100000000000.0 else numeric
    if isinstance(value, str) and value.strip():
        try:
            return datetime.datetime.fromisoformat(value.strip().replace("Z", "+00:00")).timestamp() * 1000.0
        except ValueError:
            return 0.0
    return 0.0

start_ms = float(sys.argv[1])
service = sys.argv[2]
metric = sys.argv[3]
matches = []
for line in sys.stdin:
    line = line.strip()
    if not line.startswith("{"):
        continue
    try:
        obj = json.loads(line)
    except Exception:
        continue
    if obj.get("serviceId") != service or obj.get("metricName") != metric:
        continue
    detected_ms = to_ms(obj.get("detectedAt"))
    if detected_ms < start_ms - 500.0:
        continue
    matches.append((detected_ms, obj))
if matches:
    matches.sort(key=lambda item: item[0])
    _, obj = matches[0]
    baseline = obj.get("baselineStats") or {}
    print("\t".join([
        str(obj.get("alertId", "")),
        str(obj.get("detectedAt", "")),
        str(obj.get("severity", "")),
        str(obj.get("detectorType", "")),
        str(obj.get("confidenceScore", "")),
        str(obj.get("metricValue", "")),
        str(baseline.get("median", "")),
    ]))
' "$SPIKE_START_MS" "$SERVICE_ID" "$METRIC_NAME" || true)"
  if [ -n "$ALERT_FOUND" ]; then
    break
  fi
  sleep 2
done

if [ -z "$ALERT_FOUND" ]; then
  die "No new anomaly alert found on $TOPIC_ALERTS within ${ALERT_TIMEOUT_SECONDS}s. Check anomaly-detection-service logs; if its in-memory baseline already contains old samples, restart it before rerunning."
fi

IFS=$'\t' read -r ALERT_ID ALERT_DETECTED_AT ALERT_SEVERITY ALERT_DETECTOR ALERT_CONFIDENCE ALERT_VALUE ALERT_MEDIAN <<< "$ALERT_FOUND" || true
if ! [[ "${ALERT_ID:-}" =~ ^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$ ]]; then
  die "Unexpected alertId received from Kafka: '$ALERT_ID'"
fi
echo "      Detected: alertId=$ALERT_ID severity=$ALERT_SEVERITY detector=$ALERT_DETECTOR value=$ALERT_VALUE confidence=$ALERT_CONFIDENCE"
echo "      detectedAt=$ALERT_DETECTED_AT baselineMedian=$ALERT_MEDIAN"

# ---------------------------------------------------------------------------
# Stage 2: RCA completed and incident persisted
# ---------------------------------------------------------------------------
echo ""
echo "[2/6] Waiting for RCA and incident row (root_cause + embedding) in Postgres..."
INCIDENT_OK="false"
INCIDENT_ROW=""
INCIDENT_DEADLINE="$(stage_deadline "$RCA_TIMEOUT_SECONDS")"
while [ "$(date +%s)" -lt "$INCIDENT_DEADLINE" ]; do
  INCIDENT_ROW="$(psql_query "SELECT CASE WHEN root_cause IS NOT NULL AND btrim(root_cause) <> '' THEN 'yes' ELSE 'no' END, CASE WHEN embedding IS NOT NULL THEN 'yes' ELSE 'no' END, COALESCE(vector_dims(embedding), 0) FROM incidents WHERE incident_id = '$ALERT_ID' LIMIT 1;" 2>/dev/null || true)"
  if [ -n "$INCIDENT_ROW" ]; then
    IFS='|' read -r INCIDENT_HAS_ROOT INCIDENT_HAS_EMB INCIDENT_DIMS <<< "$INCIDENT_ROW" || true
    if [ "${INCIDENT_HAS_ROOT:-no}" = "yes" ] && [ "${INCIDENT_HAS_EMB:-no}" = "yes" ] && [ "${INCIDENT_DIMS:-0}" = "1536" ]; then
      INCIDENT_OK="true"
      break
    fi
  fi
  sleep 2
done
if [ "$INCIDENT_OK" != "true" ]; then
  die "Incident $ALERT_ID was not persisted with root_cause and a 1536-dim embedding (last row: ${INCIDENT_ROW:-<none>})"
fi
ROOT_CAUSE="$(psql_query "SELECT btrim(root_cause) FROM incidents WHERE incident_id = '$ALERT_ID' LIMIT 1;" 2>/dev/null || true)"
INCIDENT_STATUS="$(psql_query "SELECT status FROM incidents WHERE incident_id = '$ALERT_ID' LIMIT 1;" 2>/dev/null || true)"
echo "      Incident persisted: incidentId=$ALERT_ID status=${INCIDENT_STATUS:-unknown}"
echo "      rootCause=$ROOT_CAUSE"
echo "      embeddingDimensions=$INCIDENT_DIMS"

# ---------------------------------------------------------------------------
# Stage 3: remediation plan published
# ---------------------------------------------------------------------------
echo ""
echo "[3/6] Waiting for remediation plan on $TOPIC_PLANS..."
PLAN_FOUND=""
PLAN_DEADLINE="$(stage_deadline "$PLAN_TIMEOUT_SECONDS")"
while [ "$(date +%s)" -lt "$PLAN_DEADLINE" ]; do
  PLAN_FOUND="$(kafka_consume "$TOPIC_PLANS" 2000 | "$PYTHON_BIN" -c '
import json
import sys

alert_id = sys.argv[1]
for line in sys.stdin:
    line = line.strip()
    if not line.startswith("{"):
        continue
    try:
        obj = json.loads(line)
    except Exception:
        continue
    if str(obj.get("alertId", "")) != alert_id:
        continue
    try:
        actions = json.loads(obj.get("actionsJson") or "[]")
    except Exception:
        continue
    if not isinstance(actions, list):
        continue
    for action in actions:
        if not isinstance(action, dict):
            continue
        action_type = action.get("actionType") or action.get("type") or ""
        if action_type != "SCALE_DEPLOYMENT":
            continue
        target = str(action.get("target") or "")
        params = action.get("parameters")
        pdict = {}
        if isinstance(params, list):
            for item in params:
                if isinstance(item, dict) and item.get("name") is not None:
                    pdict[str(item.get("name"))] = str(item.get("value"))
        elif isinstance(params, dict):
            for key, value in params.items():
                pdict[str(key)] = str(value)
        replicas = pdict.get("replicas", "2")
        print("\t".join([
            str(obj.get("planId", "")),
            str(obj.get("agentId", "")),
            str(obj.get("confidenceScore", "")),
            action_type,
            target,
            str(replicas),
        ]))
        sys.exit(0)
' "$ALERT_ID" || true)"
  if [ -n "$PLAN_FOUND" ]; then
    break
  fi
  sleep 2
done
if [ -z "$PLAN_FOUND" ]; then
  die "No SCALE_DEPLOYMENT remediation plan for alertId=$ALERT_ID appeared on $TOPIC_PLANS within timeout"
fi

IFS=$'\t' read -r PLAN_ID PLAN_AGENT PLAN_CONFIDENCE PLAN_ACTION PLAN_TARGET PLAN_REPLICAS <<< "$PLAN_FOUND" || true
if ! [[ "${PLAN_ID:-}" =~ ^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$ ]]; then
  die "Unexpected planId received from Kafka: '$PLAN_ID'"
fi
if ! [[ "${PLAN_REPLICAS:-}" =~ ^[0-9]+$ ]]; then
  PLAN_REPLICAS="2"
fi
if [ -z "${PLAN_TARGET:-}" ]; then
  PLAN_TARGET="$SERVICE_ID"
fi
echo "      Plan published: planId=$PLAN_ID agent=$PLAN_AGENT action=$PLAN_ACTION target=$PLAN_TARGET replicas=$PLAN_REPLICAS confidence=$PLAN_CONFIDENCE"

# ---------------------------------------------------------------------------
# Stage 4: recommendation approved and action published (async gate)
# ---------------------------------------------------------------------------
echo ""
echo "[4/6] Waiting for recommendation approval and action publication on $TOPIC_ACTIONS..."
echo "      SCALE_DEPLOYMENT is MEDIUM risk: AsyncApprovalGate auto-approves after 5 minutes + poller interval (up to 30s)."
ACTION_FOUND=""
ACTION_DEADLINE="$SIM_DEADLINE"
ACTION_ATTEMPTS=0
while [ "$(date +%s)" -lt "$ACTION_DEADLINE" ]; do
  ACTION_ATTEMPTS=$((ACTION_ATTEMPTS + 1))
  ACTION_FOUND="$(kafka_consume "$TOPIC_ACTIONS" 1500 | "$PYTHON_BIN" -c '
import json
import sys

plan_id = sys.argv[1]
for line in sys.stdin:
    line = line.strip()
    if not line.startswith("{"):
        continue
    try:
        obj = json.loads(line)
    except Exception:
        continue
    if str(obj.get("planId", "")) != plan_id:
        continue
    actions = obj.get("actions") or []
    parts = []
    if isinstance(actions, list):
        for action in actions:
            if not isinstance(action, dict):
                continue
            pdict = {}
            params = action.get("parameters")
            if isinstance(params, list):
                for item in params:
                    if isinstance(item, dict) and item.get("name") is not None:
                        pdict[str(item.get("name"))] = str(item.get("value"))
            elif isinstance(params, dict):
                for key, value in params.items():
                    pdict[str(key)] = str(value)
            param_text = ",".join("%s=%s" % (key, pdict[key]) for key in sorted(pdict))
            parts.append("%s->%s[%s]" % (action.get("actionType", ""), action.get("target", ""), param_text))
    print("\t".join([
        str(obj.get("approvalTier", "")),
        str(obj.get("riskLevel", "")),
        str(obj.get("approvedBy", "")),
        str(obj.get("approvedAt", "")),
        str(obj.get("serviceId", "")),
        str(obj.get("confidenceScore", "")),
        "; ".join(parts),
    ]))
    sys.exit(0)
' "$PLAN_ID" || true)"
  if [ -n "$ACTION_FOUND" ]; then
    break
  fi
  if [ $((ACTION_ATTEMPTS % 8)) -eq 0 ]; then
    echo "      still waiting for async approval window... elapsed=$(( $(date +%s) - SPIKE_START_EPOCH ))s"
  fi
  sleep 6
done
if [ -z "$ACTION_FOUND" ]; then
  die "Approved action for planId=$PLAN_ID was not published to $TOPIC_ACTIONS within timeout. Check recommendation-service logs and Redis pending keys."
fi

IFS=$'\t' read -r ACTION_TIER ACTION_RISK ACTION_APPROVED_BY ACTION_APPROVED_AT ACTION_SERVICE ACTION_SCORE ACTION_SUMMARY <<< "$ACTION_FOUND" || true
if [ -z "${ACTION_TIER:-}" ] || [ -z "${ACTION_APPROVED_BY:-}" ]; then
  die "Approved action message for planId=$PLAN_ID is missing approval metadata"
fi
echo "      Recommendation approved: planId=$PLAN_ID tier=$ACTION_TIER risk=$ACTION_RISK approvedBy=$ACTION_APPROVED_BY approvedAt=$ACTION_APPROVED_AT"
echo "      Action published: $ACTION_SUMMARY"

# ---------------------------------------------------------------------------
# Stage 5: healing executed (audit log + Kubernetes)
# ---------------------------------------------------------------------------
echo ""
echo "[5/6] Waiting for healing execution audit entry..."
AUDIT_FOUND=""
AUDIT_DEADLINE="$(stage_deadline "$HEAL_TIMEOUT_SECONDS")"
while [ "$(date +%s)" -lt "$AUDIT_DEADLINE" ]; do
  AUDIT_FOUND="$(psql_query "SELECT outcome, action_type, target, duration_ms, COALESCE(error_message, '') FROM audit_log WHERE plan_id = '$PLAN_ID' ORDER BY id DESC LIMIT 1;" 2>/dev/null || true)"
  if [ -n "$AUDIT_FOUND" ]; then
    break
  fi
  sleep 2
done
if [ -z "$AUDIT_FOUND" ]; then
  die "No audit_log entry for planId=$PLAN_ID appeared within timeout"
fi

IFS='|' read -r AUDIT_OUTCOME AUDIT_ACTION AUDIT_TARGET AUDIT_DURATION AUDIT_ERROR <<< "$AUDIT_FOUND" || true
if [ "${AUDIT_OUTCOME:-}" != "SUCCESS" ]; then
  die "Healing execution failed for planId=$PLAN_ID: outcome=${AUDIT_OUTCOME:-unknown} error=${AUDIT_ERROR:-unknown}"
fi
echo "      Audit log persisted: planId=$PLAN_ID action=$AUDIT_ACTION target=$AUDIT_TARGET outcome=$AUDIT_OUTCOME durationMs=$AUDIT_DURATION"

K8S_REPLICAS=""
K8S_READY=""
if [ "$K8S_ENABLED" = "true" ]; then
  K8S_OK="false"
  K8S_STATE=""
  K8S_CHECK_DEADLINE=$(( $(date +%s) + 30 ))
  if [ "$K8S_CHECK_DEADLINE" -gt "$SIM_DEADLINE" ]; then
    K8S_CHECK_DEADLINE="$SIM_DEADLINE"
  fi
  while [ "$(date +%s)" -le "$K8S_CHECK_DEADLINE" ]; do
    K8S_STATE="$(kubectl -n "$K8S_NAMESPACE" get deployment "$SERVICE_ID" \
      -o jsonpath='{.spec.replicas} {.status.readyReplicas}' 2>/dev/null || true)"
    IFS=' ' read -r K8S_REPLICAS K8S_READY <<< "$K8S_STATE" || true
    K8S_REPLICAS="${K8S_REPLICAS:-0}"
    K8S_READY="${K8S_READY:-0}"
    if [ "$K8S_REPLICAS" = "$PLAN_REPLICAS" ] && [ "$K8S_READY" = "$PLAN_REPLICAS" ]; then
      K8S_OK="true"
      break
    fi
    sleep 2
  done
  if [ "$K8S_OK" != "true" ]; then
    die "Kubernetes deployment $K8S_NAMESPACE/$SERVICE_ID did not reach replicas=$PLAN_REPLICAS (spec=${K8S_REPLICAS:-?}, ready=${K8S_READY:-?})"
  fi
  echo "      Kubernetes verified: deployment $K8S_NAMESPACE/$SERVICE_ID replicas ${K8S_PRE_REPLICAS:-?} -> $K8S_REPLICAS (ready=$K8S_READY)"
else
  echo "      Kubernetes replica check skipped (kubectl or deployment unavailable)"
fi

# ---------------------------------------------------------------------------
# Stage 6: feedback loop metric published
# ---------------------------------------------------------------------------
echo ""
echo "[6/6] Waiting for feedback loop metric with planId=$PLAN_ID on $TOPIC_METRICS..."
FEEDBACK_FOUND=""
FEEDBACK_DEADLINE="$(stage_deadline "$FEEDBACK_TIMEOUT_SECONDS")"
while [ "$(date +%s)" -lt "$FEEDBACK_DEADLINE" ]; do
  FEEDBACK_FOUND="$(kafka_consume "$TOPIC_METRICS" 2000 | "$PYTHON_BIN" -c '
import json
import sys

plan_id = sys.argv[1]
for line in sys.stdin:
    line = line.strip()
    if not line.startswith("{"):
        continue
    try:
        obj = json.loads(line)
    except Exception:
        continue
    if str(obj.get("planId", "")) != plan_id:
        continue
    print("\t".join([
        str(obj.get("planId", "")),
        str(obj.get("actionType", "")),
        str(obj.get("target", "")),
        "true" if obj.get("success") is True else "false",
        str(obj.get("preMetricValue", "")),
        str(obj.get("postMetricValue", "")),
        str(obj.get("durationMs", "")),
        str(obj.get("errorMessage") or ""),
    ]))
    sys.exit(0)
' "$PLAN_ID" || true)"
  if [ -n "$FEEDBACK_FOUND" ]; then
    break
  fi
  sleep 2
done
if [ -z "$FEEDBACK_FOUND" ]; then
  die "No feedback loop event with planId=$PLAN_ID appeared on $TOPIC_METRICS within timeout"
fi

IFS=$'\t' read -r FB_PLAN_ID FB_ACTION FB_TARGET FB_SUCCESS FB_PRE FB_POST FB_DURATION FB_ERROR <<< "$FEEDBACK_FOUND" || true
if [ "${FB_SUCCESS:-false}" != "true" ]; then
  die "Feedback event reports healing failure for planId=$PLAN_ID: error=${FB_ERROR:-unknown}"
fi
echo "      Feedback published: planId=$FB_PLAN_ID action=$FB_ACTION target=$FB_TARGET success=$FB_SUCCESS preMetric=$FB_PRE postMetric=$FB_POST durationMs=$FB_DURATION"

# ---------------------------------------------------------------------------
# Audit log API cross-check (gateway) and final summary
# ---------------------------------------------------------------------------
AUDIT_API_VERIFIED="false"
if command -v curl >/dev/null 2>&1; then
  AUDIT_API_JSON="$(curl -fsS --max-time 10 "$GATEWAY_URL/api/v1/audit?planId=$PLAN_ID" 2>/dev/null || true)"
  if [ -n "$AUDIT_API_JSON" ]; then
    AUDIT_API_SUMMARY="$(printf '%s' "$AUDIT_API_JSON" | "$PYTHON_BIN" -c '
import json
import sys

plan_id = sys.argv[1]
try:
    data = json.loads(sys.stdin.read())
except Exception:
    sys.exit(0)
entries = data if isinstance(data, list) else [data]
for entry in entries:
    if isinstance(entry, dict) and str(entry.get("planId", "")) == plan_id:
        print("\t".join([
            str(entry.get("planId", "")),
            str(entry.get("actionType", "")),
            str(entry.get("target", "")),
            str(entry.get("outcome", "")),
            str(entry.get("durationMs", "")),
            str(entry.get("executor", "")),
        ]))
        sys.exit(0)
' "$PLAN_ID" || true)"
    if [ -n "$AUDIT_API_SUMMARY" ]; then
      IFS=$'\t' read -r API_PLAN_ID API_ACTION API_TARGET API_OUTCOME API_DURATION API_EXECUTOR <<< "$AUDIT_API_SUMMARY" || true
      echo ""
      echo "[audit] API entry: planId=$API_PLAN_ID action=$API_ACTION target=$API_TARGET outcome=$API_OUTCOME durationMs=$API_DURATION executor=$API_EXECUTOR"
      if [ "${API_OUTCOME:-}" = "SUCCESS" ]; then
        AUDIT_API_VERIFIED="true"
      fi
    fi
  fi
fi
if [ "$AUDIT_API_VERIFIED" != "true" ]; then
  echo ""
  echo "[audit] WARN: unable to verify $GATEWAY_URL/api/v1/audit?planId=$PLAN_ID (gateway unreachable or entry missing); database audit_log row was already verified."
fi

echo ""
echo "=== Simulation Complete - Full Incident Lifecycle Verified ==="
echo "  1. Anomaly detected:     alertId=$ALERT_ID detector=$ALERT_DETECTOR severity=$ALERT_SEVERITY"
echo "  2. RCA persisted:        incidentId=$ALERT_ID rootCause=\"$ROOT_CAUSE\" embeddingDimensions=$INCIDENT_DIMS"
echo "  3. Remediation plan:     planId=$PLAN_ID agent=$PLAN_AGENT action=$PLAN_ACTION target=$PLAN_TARGET replicas=$PLAN_REPLICAS"
echo "  4. Approved action:      planId=$PLAN_ID tier=$ACTION_TIER risk=$ACTION_RISK approvedBy=$ACTION_APPROVED_BY"
echo "  5. Healing executed:     outcome=$AUDIT_OUTCOME target=$AUDIT_TARGET durationMs=$AUDIT_DURATION k8sReplicas=${K8S_REPLICAS:-n/a}"
echo "  6. Feedback loop metric: planId=$FB_PLAN_ID success=$FB_SUCCESS metric=$FB_PRE->$FB_POST durationMs=$FB_DURATION"
if [ "$AUDIT_API_VERIFIED" = "true" ]; then
  echo "  Audit log API verified:  $GATEWAY_URL/api/v1/audit?planId=$PLAN_ID"
else
  echo "  Audit log persisted:     planId=$PLAN_ID outcome=$AUDIT_OUTCOME (API cross-check unavailable)"
fi
echo "=== PASS ==="
