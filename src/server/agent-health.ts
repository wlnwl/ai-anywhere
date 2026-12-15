import { failureCondition, type AgentHealth } from '../shared/agent-health.js';

const minute = 60_000;
const expiryWarning = 24 * 60 * minute;
const transportThreshold = 3;

// State belongs to a channel revision, never to a user, transcript or model prompt.
export class ChannelHealth {
  private entries = new Map<string, AgentHealth>();
  private nextProbes = new Map<string, number>();
  constructor(private now: () => number = Date.now) {}

  forget(id: string) { this.entries.delete(id); this.nextProbes.delete(id); }
  nextProbeAt(id: string) { return this.nextProbes.get(id) ?? 0; }
  postponeProbe(id: string, delayMs: number) { this.nextProbes.set(id, Math.max(this.nextProbeAt(id), this.now() + delayMs)); }

  read(id: string): AgentHealth {
    const row = this.entries.get(id);
    if (!row) return { id, state: 'unknown', failures: 0 };
    const result = { ...row };
    const now = this.now();
    if (result.blockedUntil && result.blockedUntil <= now) delete result.blockedUntil;
    if (row.state === 'healthy' || row.state === 'expiring') {
      if (row.expiresAt && row.expiresAt <= now) result.state = 'login';
      else if (row.expiresAt && row.expiresAt <= now + expiryWarning) result.state = 'expiring';
      else if (now - row.checkedAt! > 60 * minute) result.state = 'unknown';
    }
    return result;
  }

  checkDispatch(id: string) {
    const row = this.read(id);
    if (row.blockedUntil) throw new Error(row.state === 'login' ? 'agent_login_required' :
      row.state === 'limited' ? 'agent_api_http_429' : row.state === 'quota' ? 'agent_api_quota' : 'agent_cooling_down');
  }

  // Keep unsent work in the queue only during the first minute of cooldown.
  queuedUntil(id: string) {
    const row = this.read(id);
    if ((row.state === 'limited' && row.failures === 1) ||
        ((row.state === 'unavailable' || row.state === 'uncertain') && row.failures === transportThreshold)) return row.blockedUntil;
  }

  success(id: string, start: number, probe = false, expiresAt?: number) {
    const now = this.now();
    const last = this.entries.get(id);
    // Replies must not keep pushing an upcoming credential check into the future.
    if (probe) {
      const expires = expiresAt ?? Infinity;
      this.nextProbes.set(id, Math.min(expires, now + (expires <= now + expiryWarning ? 2 : 15) * minute));
    }
    this.entries.set(id, { id, state: 'healthy', checkedAt: now, failures: 0, latencyMs: Math.max(0, now - start),
      lastSuccess: probe ? last?.lastSuccess : now, expiresAt: probe ? expiresAt : last?.expiresAt && last.expiresAt > now ? last.expiresAt : undefined });
  }

  failure(id: string, cause: unknown) {
    const state = failureCondition(cause instanceof Error ? cause.message : String(cause));
    if (!state || state === 'busy') return;
    const prior = this.read(id);
    const failures = prior.failures + 1;
    const checkedAt = this.now();
    const pause = state === 'login' || state === 'binding' || state === 'quota' ? 5 * minute :
      state === 'limited' ? minute : failures >= transportThreshold ? Math.min(10, 2 ** (failures - transportThreshold)) * minute : 0;
    const wait = state === 'unavailable' || state === 'uncertain' ? 45_000 : 5 * minute;
    this.nextProbes.set(id, checkedAt + Math.max(pause, wait));
    this.entries.set(id, { id, state, failures, checkedAt, lastSuccess: prior.lastSuccess,
      expiresAt: prior.expiresAt, ...(pause && { blockedUntil: checkedAt + pause }) });
  }

  async observe<T>(id: string, run: () => Promise<T>, manual = false): Promise<T> {
    if (!manual) this.checkDispatch(id);
    const start = this.now();
    try {
      const result = await run();
      this.success(id, start);
      return result;
    } catch (error) {
      this.failure(id, error);
      throw error;
    }
  }
}
