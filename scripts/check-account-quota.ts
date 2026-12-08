import { AccountService } from '../src/connector/account-service.js';
import { CodexAppServer } from '../src/connector/codex-app-server.js';
import { readAntigravityQuota } from '../src/connector/antigravity-quota.js';

// Read-only live protocol check. Print only allowlisted quota data, never native account objects.
const args = new Map(process.argv.slice(2).map(arg => {
  const split = arg.indexOf('=');
  return [split < 0 ? arg : arg.slice(0, split), split < 0 ? '' : arg.slice(split + 1)];
}));
const agent = args.get('--agent') || 'both';
if (!['codex', 'antigravity', 'both'].includes(agent)) throw new Error('Use --agent=codex|antigravity|both');
const result: Record<string, unknown> = {};
if (agent !== 'antigravity') {
  const runtime = new CodexAppServer({ bin: args.get('--codex-bin'), runtimeCwd: process.cwd() });
  const accounts = new AccountService({
    async request(method, params) { await runtime.ensureStarted(); return runtime.rpcRaw(method, params, 20_000); },
    onNotification(listener) { runtime.on('account-notification', listener); return () => { runtime.off('account-notification', listener); }; },
  });
  try { result.codex = await accounts.dispatch('account.rateLimits.read', {}, 'local-quota-check'); }
  catch (error) { result.codex = { unavailableReason: error instanceof Error && /^account_[a-z_]+$/.test(error.message) ? error.message : 'read_failed' }; }
  finally { accounts.close(); await runtime.close(); }
}
if (agent !== 'codex') result.antigravity = await readAntigravityQuota({ bin: args.get('--agy-bin'), appDataDir: args.get('--agy-data-dir') });
console.log(JSON.stringify(result, null, 2));
