#!/usr/bin/env bash
set -euo pipefail

# DurableFlow one-command local demo launcher.
# Starts PostgreSQL, DurableFlow server, worker, and React dashboard,
# then seeds a sample workflow definition and triggers sample executions.

export DURABLEFLOW_JWT_SECRET="${DURABLEFLOW_JWT_SECRET:-durableflow-local-demo-jwt-secret-key-32bytes}"
export DURABLEFLOW_ADMIN_USER="${DURABLEFLOW_ADMIN_USER:-admin}"
export DURABLEFLOW_ADMIN_PASSWORD="${DURABLEFLOW_ADMIN_PASSWORD:-admin-pass-123}"
export DURABLEFLOW_CORS_ORIGIN="${DURABLEFLOW_CORS_ORIGIN:-http://localhost:3000}"

if [[ -z "${DURABLEFLOW_AI_API_KEY:-}" ]]; then
  export DURABLEFLOW_AI_PROVIDER="${DURABLEFLOW_AI_PROVIDER:-fake}"
else
  export DURABLEFLOW_AI_PROVIDER="${DURABLEFLOW_AI_PROVIDER:-anthropic}"
fi

echo "==> Starting DurableFlow stack (AI provider: ${DURABLEFLOW_AI_PROVIDER})..."
docker compose --profile chaos --profile ui up -d --build postgres effect-postgres durableflow-server dashboard

echo "==> Waiting for DurableFlow server health check on http://localhost:8081/actuator/health..."
for i in $(seq 1 45); do
  if curl -fsS "http://localhost:8081/actuator/health" >/dev/null 2>&1; then
    echo "    Server is healthy."
    break
  fi
  if [[ "$i" -eq 45 ]]; then
    echo "ERROR: DurableFlow server did not become healthy in time." >&2
    exit 1
  fi
  sleep 2
done

echo "==> Authenticating as ${DURABLEFLOW_ADMIN_USER}..."
TOKEN=$(curl -fsS -X POST "http://localhost:8080/api/v1/auth/login" \
  -H "Content-Type: application/json" \
  -d "{\"username\":\"${DURABLEFLOW_ADMIN_USER}\",\"password\":\"${DURABLEFLOW_ADMIN_PASSWORD}\"}" \
  | sed -n 's/.*"accessToken":"\([^"]*\)".*/\1/p')

if [[ -z "${TOKEN}" ]]; then
  echo "ERROR: Failed to obtain JWT access token." >&2
  exit 1
fi

echo "==> Provisioning worker API key and starting worker..."
API_KEY_JSON=$(curl -fsS -X POST "http://localhost:8080/api/v1/admin/api-keys" \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "Content-Type: application/json" \
  -d '{"name":"demo-worker-key","namespace":"default"}')
export DURABLEFLOW_API_KEY
DURABLEFLOW_API_KEY=$(echo "${API_KEY_JSON}" | sed -n 's/.*"apiKey":"\([^"]*\)".*/\1/p')

docker compose --profile chaos up -d --no-deps chaos-worker

echo "==> Registering sample 'demo-order-fulfilment' workflow definition..."
curl -fsS -X POST "http://localhost:8080/api/v1/definitions" \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "Content-Type: application/json" \
  -d '{
    "name": "demo-order-fulfilment",
    "version": 1,
    "activities": [
      {"id": "reserve", "type": "chaos-step", "dependsOn": []},
      {"id": "charge", "type": "chaos-step", "dependsOn": ["reserve"]},
      {"id": "ship", "type": "chaos-step", "dependsOn": ["charge"]}
    ]
  }' >/dev/null

echo "==> Triggering 2 sample executions..."
EXEC_1=$(curl -fsS -X POST "http://localhost:8080/api/v1/executions" \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "Content-Type: application/json" \
  -d '{"definitionName":"demo-order-fulfilment","input":{"orderId":"ORD-1001","amount":149.50}}' \
  | sed -n 's/.*"id":"\([^"]*\)".*/\1/p')

EXEC_2=$(curl -fsS -X POST "http://localhost:8080/api/v1/executions" \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "Content-Type: application/json" \
  -d '{"definitionName":"demo-order-fulfilment","input":{"orderId":"ORD-1002","amount":89.00}}' \
  | sed -n 's/.*"id":"\([^"]*\)".*/\1/p')

cat <<EOF

====================================================================
 DurableFlow Demo Stack is Ready!
====================================================================
 Dashboard UI : http://localhost:3000
 REST API     : http://localhost:8080
 Metrics/Prom : http://localhost:8081/actuator/prometheus
 gRPC Worker  : localhost:9090
 Admin Login  : ${DURABLEFLOW_ADMIN_USER} / ${DURABLEFLOW_ADMIN_PASSWORD}
 AI Mode      : ${DURABLEFLOW_AI_PROVIDER}
 Sample Runs  : ${EXEC_1}, ${EXEC_2}

 Stop stack   : docker compose --profile chaos --profile ui down -v
====================================================================
EOF
