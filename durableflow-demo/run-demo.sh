#!/usr/bin/env bash
set -euo pipefail

BASE_URL="${DURABLEFLOW_URL:-http://localhost:8080}"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

echo "1. Registering order-fulfilment workflow definition..."
curl -sS -X POST "${BASE_URL}/api/v1/definitions" \
  -H "Content-Type: application/json" \
  -d @"${SCRIPT_DIR}/src/main/resources/order-fulfilment.json" | jq .

echo ""
echo "2. Starting order-fulfilment execution..."
EXEC_JSON=$(curl -sS -X POST "${BASE_URL}/api/v1/executions" \
  -H "Content-Type: application/json" \
  -d '{"definition":"order-fulfilment","input":{"orderId":"ord-1001","sku":"WIDGET-42","amountCents":4999}}')
echo "${EXEC_JSON}" | jq .

EXEC_ID=$(echo "${EXEC_JSON}" | jq -r '.executionId')

echo ""
echo "3. Polling execution ${EXEC_ID}..."
for _ in $(seq 1 30); do
  STATUS_JSON=$(curl -sS "${BASE_URL}/api/v1/executions/${EXEC_ID}")
  STATUS=$(echo "${STATUS_JSON}" | jq -r '.status')
  if [[ "${STATUS}" == "COMPLETED" || "${STATUS}" == "FAILED" ]]; then
    echo "${STATUS_JSON}" | jq .
    break
  fi
  sleep 0.5
done

echo ""
echo "4. Fetching event history for ${EXEC_ID}..."
curl -sS "${BASE_URL}/api/v1/executions/${EXEC_ID}/history" | jq .
