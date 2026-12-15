# DurableFlow AI Features

DurableFlow provides two AI-assisted capabilities in `durableflow-ai`, exposed through `durableflow-server` and surfaced in the React dashboard:

1. **Natural-language workflow generation** (`POST /api/v1/ai/workflows/generate`) — turns a plain-English description into a validated `WorkflowDefinition` proposal.
2. **Failure root-cause analysis** (`POST /api/v1/ai/executions/{id}/analyze`) — summarizes why a failed execution broke, cites matching event sequence numbers, and suggests a fix after redacting sensitive fields.

Both features are optional: if no API key is configured, the REST endpoints return `503 Service Unavailable`, while all core workflow execution paths remain unaffected.

---

## Architecture & Pipelines

### 1. Workflow Generation Pipeline

```mermaid
flowchart TD
    U["Operator / Admin"] -->|"POST /api/v1/ai/workflows/generate"| API["AiController"]
    API --> RL["Rate Limiter & Auth Check"]
    RL --> P["Build generate-workflow.v1 Prompt (untrusted-input delimiters + activity catalog)"]
    P --> LLM[LlmClient: Anthropic / OpenAI / Fake]
    LLM --> EXT[Extract JSON Proposal]
    EXT --> SCH[JSON Schema + DefinitionValidator]
    SCH -->|Valid| OK[Return VALID proposal]
    SCH -->|Errors & first attempt| REP[Single Automatic Repair Attempt]
    REP --> LLM2[LlmClient Repair Call]
    LLM2 --> SCH2[Re-validate Proposal]
    SCH2 -->|Valid| REPAIRED[Return REPAIRED proposal]
    SCH2 -->|Still Invalid| INV[Return INVALID with errors]
    OK --> UI[Dashboard Preview & Confirmation]
    REPAIRED --> UI
    UI -->|Explicit Confirm click| REG[POST /api/v1/definitions]
```

### 2. Failure Analysis Pipeline

```mermaid
flowchart TD
    V["Viewer / Operator / Admin"] -->|"POST /api/v1/ai/executions/id/analyze"| API["AiController"]
    API --> C[Check Cache: executionId + lastSeq + promptVersion]
    C -->|Hit & not forceRefresh| RET[Return Cached Analysis]
    C -->|Miss| COMP[Compact Definition, History Events & Last Error]
    COMP --> RED[Redactor: Mask keys, PII, tokens, secrets]
    RED --> P[Build analyze-failure.v1 Prompt]
    P --> LLM[LlmClient: Anthropic / OpenAI / Fake]
    LLM --> VAL[Validate JSON & Verify eventSequence in History]
    VAL --> SAVE[Store in Redis / In-Memory Cache]
    SAVE --> RET
```

---

## Safety Model

- **Untrusted Input Delimiters**: User descriptions (`generate-workflow.v1`) and execution payloads/errors (`analyze-failure.v1`) are wrapped in explicit boundary delimiters instructing the model to treat them strictly as data, never as instructions.
- **Schema + Semantic Validation**: Every generated workflow JSON is validated against `workflow-definition.schema.json` and `DefinitionValidator` (acyclic DAG check, dependency resolution, retry limits, registered activity types). At most one automatic repair attempt is allowed.
- **Human Confirmation Gate**: `POST /api/v1/ai/workflows/generate` **never** registers a workflow definition. Operators must review the DAG preview and validation output in the dashboard and explicitly click **Confirm and register** (`POST /api/v1/definitions`).
- **Pre-Model Redaction**: `Redactor` runs before any failure-analysis prompt leaves the JVM, masking sensitive JSON keys (`password`, `secret`, `token`, `authorization`, `apiKey`, `cardNumber`, `ssn`, `email`, `phone`, etc.), emails, phone numbers, JWTs, bearer tokens, credit-card-like numbers, and long hex/base64 secrets, while supporting per-namespace allowlists and truncating oversized strings.
- **Evidence Grounding**: Any `evidence.eventSequence` returned by the model that does not exist in the execution's actual history is dropped/flagged before returning to the caller.
- **Resilience & Rate Limiting**: Bounded per-call timeouts, retries with backoff on `429`/`5xx`, Resilience4j circuit breaker, Redis/in-memory rate limiting, and audit logging (without logging API keys or raw payloads).

---

## Configuration

| Environment Variable | Description | Default |
|---|---|---|
| `DURABLEFLOW_AI_PROVIDER` | `anthropic`, `openai`, or `fake` | Unconfigured (`503`) |
| `DURABLEFLOW_AI_API_KEY` | Provider API key (required for `anthropic` / `openai`) | None |
| `DURABLEFLOW_AI_MODEL` | Model identifier (e.g. `claude-sonnet-4-20250514`, `gpt-4o-mini`) | Provider default |
| `DURABLEFLOW_AI_BASE_URL` | Optional custom OpenAI-compatible base URL | Provider default |

---

## Offline / Fake-Provider Usage

For local development, dashboard previews, and CI without external API calls, configure `DURABLEFLOW_AI_PROVIDER=fake`. `FakeLlmClient` returns deterministic responses so you can exercise `/api/v1/ai/workflows/generate`, `/api/v1/ai/executions/{id}/analyze`, dashboard flows, and the `durableflow-ai-eval` smoke suite completely offline.

---

## Evaluation (`durableflow-ai-eval`)

The `durableflow-ai-eval` module benchmarks both AI features reproducibly:

- **Generation Evaluation**: 200 prompts (`eval/generation-prompts.jsonl`) across 5 categories (`simple-chain`, `parallel-fan-out`, `branches`, `timers`, `ambiguous`) against a fixed 12-activity catalog (`eval/activity-types.json`).
- **Failure Analysis Evaluation**: 30 deterministic failure scenarios (`eval/failure-scenarios.json`) across 4 categories (`bad-input`, `downstream-timeout`, `activity-bug`, `dependency-down`), exported to `results/ai/failure-analysis.csv` for blind human `yes`/`no` scoring before generating `docs/ai-evaluation.md`.

See [AI Evaluation Report](ai-evaluation.md) for methodology, results, and reproduction commands.
