export type Role = 'VIEWER' | 'OPERATOR' | 'ADMIN';

export type ExecutionStatus = 'RUNNING' | 'COMPLETED' | 'FAILED' | 'CANCELLED';

export type ActivityStatus =
  | 'NOT_SCHEDULED'
  | 'SCHEDULED'
  | 'RUNNING'
  | 'WAITING_TIMER'
  | 'WAITING_SIGNAL'
  | 'WAITING_CHILD'
  | 'COMPLETED'
  | 'FAILED'
  | 'SKIPPED';

export interface LoginRequest {
  username: string;
  password: string;
}

export interface LoginResponse {
  accessToken: string;
  tokenType: string;
  expiresIn: number;
  username: string;
  role: Role;
  namespace: string;
}

export interface WorkflowExecution {
  id: string;
  namespace: string;
  definitionName: string;
  definitionVersion: number;
  status: ExecutionStatus;
  input: unknown;
  result: unknown;
  createdAt: string;
  updatedAt: string;
  parentExecutionId?: string | null;
  parentActivityId?: string | null;
}

export interface StoredEvent {
  executionId: string;
  sequenceNumber: number;
  timestamp: string;
  type: string;
  payload: Record<string, unknown>;
}

export interface GraphNodeDto {
  id: string;
  type: string;
  kind: string;
  status: ActivityStatus;
  attempts: number;
  startedAt: string | null;
  completedAt: string | null;
  durationMs: number | null;
  lastError: string | null;
}

export interface GraphEdgeDto {
  from: string;
  to: string;
}

export interface ExecutionGraph {
  definitionName: string;
  definitionVersion: number;
  executionStatus: ExecutionStatus;
  nodes: GraphNodeDto[];
  edges: GraphEdgeDto[];
}

export interface ActivityDefinition {
  id: string;
  type: string;
  dependsOn: string[];
  delaySeconds?: number | null;
  waitForSignal?: string | null;
  childWorkflow?: { name: string; version?: number | null } | null;
}

export interface WorkflowDefinition {
  name: string;
  version: number;
  activities: ActivityDefinition[];
}

export interface ShardInfo {
  shard: number;
  ownerNode: string;
  leaseExpiresAt: string;
}

export interface NodeInfo {
  nodeId: string;
  shardsOwned: number;
  lastHeartbeat: string;
  status: string;
}

export interface ClusterStats {
  throughputActivitiesPerSec: number;
  throughputWorkflowsPerSec: number;
  p99ScheduleToDispatchMs: number;
  queueDepthByType: Record<string, number>;
  shardsPerNode: Record<string, number>;
  nodes: NodeInfo[];
  source: 'prometheus' | 'local';
  cachedAt: string;
}

export interface DeadLetterTask {
  dlqId: string;
  namespace: string;
  taskId: string;
  executionId: string;
  activityId: string;
  activityType: string;
  attempt: number;
  lastError: string | null;
  payload: unknown;
  failedAt: string;
  replayedAt: string | null;
}

export type GenerationStatus = 'VALID' | 'REPAIRED' | 'INVALID' | 'NEEDS_CLARIFICATION';

export interface AiUsage {
  inputTokens: number;
  outputTokens: number;
  latencyMs: number;
}

export interface GenerateWorkflowResponse {
  proposal: WorkflowDefinition | null;
  status: GenerationStatus;
  validation: {
    schemaErrors: string[];
    semanticErrors: string[];
  };
  explanation: string;
  repairAttempted: boolean;
  promptVersion: string;
  usage: AiUsage;
}

export type FailureCategory =
  | 'BAD_INPUT'
  | 'DOWNSTREAM_TIMEOUT'
  | 'ACTIVITY_BUG'
  | 'DEPENDENCY_DOWN'
  | 'UNKNOWN';

export type ConfidenceLevel = 'LOW' | 'MEDIUM' | 'HIGH';

export interface EvidenceItem {
  eventSequence: number;
  quote: string;
}

export interface FailureAnalysisResponse {
  rootCause: string;
  category: FailureCategory;
  evidence: EvidenceItem[];
  droppedInvalidEvidenceCount: number;
  suggestedFix: string;
  confidence: ConfidenceLevel;
  usage: AiUsage;
  redactionApplied: boolean;
  cached: boolean;
  promptVersion: string;
}

