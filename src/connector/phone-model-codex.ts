import { setTimeout as sleep } from 'node:timers/promises';
import { CodexAppServer } from './codex-app-server.js';

// Start only the fixed seed as a turn. Injected images and phone instructions are model input
// for thread/sample, which returns text without executing desktop tools.
export async function sampleCodex(bin: string, model: string, prompt: string, cwd: string,
  _appDataDir?: string, images: readonly string[] = []) {
  const server = new CodexAppServer({ bin, runtimeCwd: cwd, allowedRoots: [cwd], publication: true });
  let threadId: string | undefined;
  const deadline = Date.now() + 90_000;
  const remaining = (max: number) => {
    const ms = Math.min(max, deadline - Date.now());
    if (ms <= 0) throw new Error('phone_model_timeout');
    return ms;
  };
  try {
    await server.ensureStarted();
    const { config } = await server.rpcRaw('config/read', { cwd }, remaining(10_000));
    const disabledMcp = Object.fromEntries(Object.keys(config.mcp_servers ?? {}).map(id => [id, { enabled: false }]));
    const started = await server.rpcRaw('thread/start', { model, cwd, sandbox: 'read-only', approvalPolicy: 'never',
      allowProviderModelFallback: false, environments: [], selectedCapabilityRoots: [], runtimeWorkspaceRoots: [],
      baseInstructions: 'Reply with the requested text only. Never use a tool.', config: { mcp_servers: disabledMcp, web_search: 'disabled', project_doc_max_bytes: 0 } }, remaining(15_000));
    threadId = started.thread.id;
    const { turn } = await server.rpcRaw('turn/start', { threadId, environments: [], input: [{ type: 'text', text: 'Reply with READY.' }] }, remaining(15_000));
    const end = Date.now() + 40_000;
    for (;;) {
      const { thread } = await server.rpcRaw('thread/read', { threadId, includeTurns: true }, remaining(6_000));
      const seed = thread.turns?.find((item: { id: string }) => item.id === turn.id);
      if (seed?.status === 'completed') break;
      if (seed?.status === 'failed' || seed?.status === 'interrupted') throw new Error('phone_model_seed_failed');
      if (Date.now() >= end) throw new Error('phone_model_timeout');
      await sleep(350);
    }
    if (images.length) {
      await server.rpcRaw('thread/inject_items', { threadId, items: [{
        type: 'message', role: 'user', content: images.map(image_url => ({ type: 'input_image', image_url })),
      }] }, remaining(10_000));
    }
    const answer = await server.rpcRaw('thread/sample', { threadId, expectedTurnId: turn.id, model, prompt, disableMcp: true, interruptOnCancel: true }, remaining(65_000));
    if (typeof answer.text !== 'string') throw new Error('phone_model_no_final_text');
    return answer.text;
  } finally {
    if (threadId) {
      // Sampling requires a persistent root. Remove the root created by this invocation
      // after a visual request so the injected attachment does not remain in archived chats.
      if (images.length) await server.rpcRaw('thread/delete', { threadId }, 3_000)
        .catch(() => server.rpcRaw('thread/archive', { threadId }, 3_000).catch(() => {}));
      else await server.rpcRaw('thread/archive', { threadId }, 3_000).catch(() => {});
    }
    await server.close();
  }
}
