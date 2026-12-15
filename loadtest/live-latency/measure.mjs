#!/usr/bin/env node
import { mkdir, writeFile } from 'node:fs/promises';
import { join } from 'node:path';

const BASE_URL = process.env.DURABLEFLOW_URL || 'http://localhost:8080';
const USERNAME = process.env.DURABLEFLOW_ADMIN_USER || 'admin';
const PASSWORD = process.env.DURABLEFLOW_ADMIN_PASSWORD || 'admin-pass-123';
const COUNT = Number.parseInt(process.env.COUNT || '50', 10);
const DEFINITION = process.env.DEFINITION || 'order-fulfilment';

function percentile(sorted, p) {
  if (sorted.length === 0) return 0;
  const idx = Math.ceil(p * sorted.length) - 1;
  return sorted[Math.max(0, Math.min(idx, sorted.length - 1))];
}

async function login() {
  const res = await fetch(`${BASE_URL}/api/v1/auth/login`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ username: USERNAME, password: PASSWORD }),
  });
  if (!res.ok) {
    throw new Error(`Login failed: ${res.status} ${await res.text()}`);
  }
  const body = await res.json();
  return body.accessToken;
}

async function startExecution(token, idx) {
  const res = await fetch(`${BASE_URL}/api/v1/executions`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      Authorization: `Bearer ${token}`,
    },
    body: JSON.stringify({
      definition: DEFINITION,
      input: { orderId: `live-lat-${idx}`, sku: 'WIDGET-42', amountCents: 1999 },
    }),
  });
  if (!res.ok) {
    throw new Error(`Start execution failed: ${res.status} ${await res.text()}`);
  }
  const data = await res.json();
  return data.executionId;
}

async function measureStream(token, executionId) {
  const latencies = [];
  const res = await fetch(`${BASE_URL}/api/v1/executions/${executionId}/stream`, {
    headers: { Authorization: `Bearer ${token}` },
  });
  if (!res.ok || !res.body) {
    throw new Error(`Stream failed for ${executionId}: ${res.status}`);
  }

  const reader = res.body.getReader();
  const decoder = new TextDecoder();
  let buffer = '';

  while (true) {
    const { done, value } = await reader.read();
    if (done) break;
    buffer += decoder.decode(value, { stream: true });
    const frames = buffer.split('\n\n');
    buffer = frames.pop() ?? '';

    for (const frame of frames) {
      const dataLine = frame.split('\n').find((l) => l.startsWith('data:'));
      if (!dataLine) continue;
      const receivedAt = Date.now();
      const event = JSON.parse(dataLine.slice(5).trim());
      const committedAt = Date.parse(event.timestamp);
      if (!Number.isNaN(committedAt)) {
        latencies.push(Math.max(0, receivedAt - committedAt));
      }
      if (
        event.type === 'WorkflowCompleted' ||
        event.type === 'WorkflowFailed' ||
        event.type === 'WorkflowCancelled'
      ) {
        await reader.cancel();
        return latencies;
      }
    }
  }
  return latencies;
}

async function main() {
  const token = await login();
  const executionIds = [];
  for (let i = 0; i < COUNT; i++) {
    executionIds.push(await startExecution(token, i));
  }

  const allLatencies = (
    await Promise.all(executionIds.map((id) => measureStream(token, id)))
  ).flat();

  allLatencies.sort((a, b) => a - b);
  const report = {
    measuredAt: new Date().toISOString(),
    executions: COUNT,
    eventsMeasured: allLatencies.length,
    p50Ms: percentile(allLatencies, 0.5),
    p95Ms: percentile(allLatencies, 0.95),
    p99Ms: percentile(allLatencies, 0.99),
    maxMs: allLatencies.length ? allLatencies[allLatencies.length - 1] : 0,
  };

  console.log(JSON.stringify(report, null, 2));
  const outDir = join(process.cwd(), 'loadtest', 'results');
  await mkdir(outDir, { recursive: true });
  await writeFile(join(outDir, 'live-latency.json'), JSON.stringify(report, null, 2));
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
