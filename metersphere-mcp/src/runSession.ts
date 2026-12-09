import { randomUUID } from 'node:crypto';
import { setTimeout as delay } from 'node:timers/promises';

type Client = { callNativeTool(name: string, args: Record<string, unknown>): Promise<unknown> };
type Identity = { projectId: string; sessionId: string };

/** Opt-in host helper. Operations must honor abort. Never replays business actions. */
export async function withRunHeartbeat<T>(client: Client, identity: Identity,
  operation: (signal: AbortSignal) => Promise<T>,
  options: { intervalMs?: number; signal?: AbortSignal; leaseId?: string } = {}): Promise<T> {
  const interval = options.intervalMs ?? 30_000;
  if (!Number.isFinite(interval) || interval <= 0 || interval > 30_000) throw new Error('Invalid heartbeat interval');
  const lifecycle = new AbortController();
  const stopped = new AbortController();
  const abort = () => lifecycle.abort(options.signal?.reason);
  options.signal?.addEventListener('abort', abort, { once: true });
  if (options.signal?.aborted) abort();
  let heartbeatFailure: unknown;
  const beat = async () => {
    const response = await client.callNativeTool('metersphere.executor.run', {
    ...identity, action: options.leaseId ? 'KNOWLEDGE_HEARTBEAT' : 'HEARTBEAT',
    requestId: `heartbeat:${randomUUID()}`, data: options.leaseId ? { leaseId: options.leaseId } : {},
    });
    if (response && typeof response === 'object' && 'isError' in response && response.isError) {
      throw new Error('HEARTBEAT_FAILED: 心跳未确认，请保存检查点并核对运行状态');
    }
  };
  try {
    lifecycle.signal.throwIfAborted();
    await beat();
    const loop = (async () => {
      try {
        while (!stopped.signal.aborted && !lifecycle.signal.aborted) {
          await delay(interval, undefined, { signal: stopped.signal });
          if (!lifecycle.signal.aborted) await beat();
        }
      } catch (failure) {
        if (!stopped.signal.aborted) { heartbeatFailure = failure; lifecycle.abort(failure); }
      }
    })();
    try {
      const result = await operation(lifecycle.signal);
      if (heartbeatFailure) throw heartbeatFailure;
      lifecycle.signal.throwIfAborted();
      return result;
    } finally { stopped.abort(); await loop; }
  } finally { stopped.abort(); options.signal?.removeEventListener('abort', abort); }
}
