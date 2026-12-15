import {
  AlertCircle,
  Ban,
  CheckCircle2,
  Clock,
  FastForward,
  Loader2,
  PauseCircle,
  PlayCircle,
  Timer,
} from 'lucide-react';
import type { ActivityStatus, ExecutionStatus } from '../api/types';

type AnyStatus = ExecutionStatus | ActivityStatus;

const STATUS_STYLES: Record<
  AnyStatus,
  { bg: string; text: string; border: string; label: string }
> = {
  NOT_SCHEDULED: {
    bg: 'bg-slate-100 dark:bg-slate-800',
    text: 'text-slate-700 dark:text-slate-300',
    border: 'border-slate-300 dark:border-slate-700',
    label: 'Not Started',
  },
  SCHEDULED: {
    bg: 'bg-blue-50 dark:bg-blue-950/60',
    text: 'text-blue-700 dark:text-blue-300',
    border: 'border-blue-300 dark:border-blue-700',
    label: 'Scheduled',
  },
  RUNNING: {
    bg: 'bg-amber-50 dark:bg-amber-950/60',
    text: 'text-amber-800 dark:text-amber-300',
    border: 'border-amber-400 dark:border-amber-600',
    label: 'Running',
  },
  COMPLETED: {
    bg: 'bg-emerald-50 dark:bg-emerald-950/60',
    text: 'text-emerald-800 dark:text-emerald-300',
    border: 'border-emerald-400 dark:border-emerald-600',
    label: 'Completed',
  },
  FAILED: {
    bg: 'bg-red-50 dark:bg-red-950/60',
    text: 'text-red-800 dark:text-red-300',
    border: 'border-red-400 dark:border-red-600',
    label: 'Failed',
  },
  CANCELLED: {
    bg: 'bg-rose-50 dark:bg-rose-950/60',
    text: 'text-rose-800 dark:text-rose-300',
    border: 'border-rose-400 dark:border-rose-600',
    label: 'Cancelled',
  },
  SKIPPED: {
    bg: 'bg-slate-50 dark:bg-slate-900',
    text: 'text-slate-500 dark:text-slate-400',
    border: 'border-dashed border-slate-300 dark:border-slate-700',
    label: 'Skipped',
  },
  WAITING_SIGNAL: {
    bg: 'bg-purple-50 dark:bg-purple-950/60',
    text: 'text-purple-800 dark:text-purple-300',
    border: 'border-purple-400 dark:border-purple-600',
    label: 'Waiting Signal',
  },
  WAITING_TIMER: {
    bg: 'bg-teal-50 dark:bg-teal-950/60',
    text: 'text-teal-800 dark:text-teal-300',
    border: 'border-teal-400 dark:border-teal-600',
    label: 'Timer',
  },
  WAITING_CHILD: {
    bg: 'bg-indigo-50 dark:bg-indigo-950/60',
    text: 'text-indigo-800 dark:text-indigo-300',
    border: 'border-indigo-400 dark:border-indigo-600',
    label: 'Child Workflow',
  },
};

function StatusIcon({ status }: { status: AnyStatus }) {
  switch (status) {
    case 'COMPLETED':
      return <CheckCircle2 className="h-3.5 w-3.5" aria-hidden="true" />;
    case 'FAILED':
      return <AlertCircle className="h-3.5 w-3.5" aria-hidden="true" />;
    case 'CANCELLED':
      return <Ban className="h-3.5 w-3.5" aria-hidden="true" />;
    case 'RUNNING':
      return <Loader2 className="h-3.5 w-3.5 animate-spin" aria-hidden="true" />;
    case 'SCHEDULED':
      return <PlayCircle className="h-3.5 w-3.5" aria-hidden="true" />;
    case 'SKIPPED':
      return <FastForward className="h-3.5 w-3.5" aria-hidden="true" />;
    case 'WAITING_SIGNAL':
      return <PauseCircle className="h-3.5 w-3.5" aria-hidden="true" />;
    case 'WAITING_TIMER':
      return <Timer className="h-3.5 w-3.5" aria-hidden="true" />;
    default:
      return <Clock className="h-3.5 w-3.5" aria-hidden="true" />;
  }
}

export function StatusBadge({ status }: { status: AnyStatus }) {
  const style = STATUS_STYLES[status] ?? STATUS_STYLES.NOT_SCHEDULED;
  return (
    <span
      data-status={status}
      className={`inline-flex items-center gap-1 rounded-full border px-2.5 py-0.5 text-xs font-semibold ${style.bg} ${style.text} ${style.border}`}
    >
      <StatusIcon status={status} />
      <span>{style.label}</span>
    </span>
  );
}
