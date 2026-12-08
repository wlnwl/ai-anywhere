import { resolve } from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';
import { fileURLToPath } from 'node:url';
import { McpServer } from '@modelcontextprotocol/sdk/server/mcp.js';
import { StdioServerTransport } from '@modelcontextprotocol/sdk/server/stdio.js';
import { z } from 'zod';
import { callConnector, readEndpoint } from './phone-shell.mjs';

// Legacy calls keep per-request approval. A chat nonce selects Android's independently validated DSL.
// Exit 1 for a missing sample so an empty reading cannot be interpreted as healthy.
const profiles = {
  memory: {
    root: false, command: "/system/bin/grep -E '^(MemTotal|MemAvailable|SwapTotal|SwapFree):' /proc/meminfo",
  },
  storage: { root: false, command: '/system/bin/df -k /data' },
  battery: {
    root: true,
    command: "/system/bin/dumpsys battery | /system/bin/grep -E '^[[:space:]]*(AC powered|USB powered|Wireless powered|status|health|level|scale|voltage|temperature):'",
  },
  thermal: {
    root: true,
    command: "/system/bin/dumpsys thermalservice | /system/bin/grep -E '^[[:space:]]*(Thermal Status:|Temperature\\{)'",
  },
  mika: {
    root: true,
    command: [
      'found=0; failed=0',
      'for pkg in com.wangzan101.mika.dev com.wangzan101.mika; do',
      '  if /system/bin/pidof "$pkg" >/dev/null; then',
      '    found=1; echo "$pkg"',
      '    report=$(/system/bin/content call --uri "content://$pkg.helper" --method phone_status) || failed=1',
      '    case "$report" in *attached=*mode=*|*mode=*attached=*) echo "$report";; *) echo "Mika status unavailable. Install a build with phone_status."; failed=1;; esac',
      '  fi',
      'done',
      'if [ "$found" = 0 ]; then echo "Mika is not running. Open Mika to check its helper."; exit 1; fi',
      'exit "$failed"',
    ].join('\n'),
  },
};

const boundQueries = {
  memory: 'cat /proc/meminfo', storage: 'df -k /data',
  battery: 'dumpsys battery', thermal: 'dumpsys thermalservice',
};

export function createPhoneDiagnosticsServer(endpoint = readEndpoint) {
  const server = new McpServer({ name: 'ai-anywhere-phone-diagnostics', version: '1.0.0' }, {
    instructions: 'Diagnose phones explicitly shared from AI Anywhere on this PC. List phones first. The phone may remember sharing for the authenticated computer/account but only accepts requests in the foreground. For an active phone-initiated diagnostic chat, copy diagnosticNonce only from that chat protocol and pass it to diagnose_phone for memory/storage/battery/thermal. Android verifies the active chat, authenticated connection, a 5-minute expiry, its shared 8-request budget and read-only syntax; Root still follows the phone diagnostic consent setting. Never guess a nonce or retry after rejection. Without a nonce every check retains per-command phone approval. Mika remains per-command approval and does not accept diagnosticNonce. Report missing data and truncation.',
  });
  const annotations = { readOnlyHint: true, destructiveHint: false, openWorldHint: true };
  const text = (value, isError = false) => ({ content: [{ type: 'text', text: JSON.stringify(value) }], isError });
  server.registerTool('list_phones', {
    title: 'List shared Android phones', description: 'Phones currently accepting requests from the authenticated AI Anywhere computer. The app must be in the foreground with sharing enabled; remembered sharing can restore without opening its shell panel. Does not reveal diagnostic nonces.',
    inputSchema: z.object({ waitSeconds: z.number().int().min(0).max(30).default(0)
      .describe('Time to wait for a phone to return to the foreground and enable or restore sharing.') }).strict(), annotations,
  }, async ({ waitSeconds }, { signal }) => {
    try {
      const address = await endpoint();
      const until = Date.now() + waitSeconds * 1000;
      for (;;) {
        const { devices } = await callConnector(address, '/devices', undefined, 5_000, signal);
        if (!Array.isArray(devices) || devices.some(d => !d || typeof d.deviceId !== 'string' || typeof d.label !== 'string')) {
          throw new Error('Invalid phone list.');
        }
        if (devices.length || Date.now() >= until) {
          return text({ devices: devices.map(({ deviceId, label }) => ({ deviceId, label })) });
        }
        await sleep(Math.min(1000, until - Date.now()), undefined, { signal });
      }
    } catch (error) { return text({ error: error.message }, true); }
  });
  server.registerTool('diagnose_phone', {
    title: 'Run an Android diagnostic',
    description: 'Read memory (kB), /data storage (KiB), battery (temperature in tenths of °C), Android thermal status and sensor readings, or Mika connection mode and helper state. Battery, thermal and Mika run through the phone’s locally authorized Root manager. A Mika query checks already running release and dev apps.',
    inputSchema: z.object({
      deviceId: z.string().regex(/^[A-Za-z0-9._-]{1,128}$/).describe('Device ID returned by list_phones.'),
      check: z.enum(Object.keys(profiles)),
      diagnosticNonce: z.string().regex(/^[a-f0-9]{32}$/).optional()
        .describe('Optional nonce from the current phone-initiated chat protocol. Valid only for memory/storage/battery/thermal; Android verifies the binding and may reject without execution. Omit for normal per-command approval.'),
    }).strict(), annotations,
  }, async ({ deviceId, check, diagnosticNonce }, { signal }) => {
    try {
      const { root } = profiles[check];
      if (diagnosticNonce && !boundQueries[check]) throw new Error('This check does not support chat-bound diagnostics; omit diagnosticNonce and confirm it on the phone.');
      const command = diagnosticNonce ? boundQueries[check] : profiles[check].command;
      const result = await callConnector(await endpoint(), '/run', { deviceId, command, root, timeoutMs: 10_000,
        ...(diagnosticNonce ? { diagnosticNonce } : {}) }, 62_000, signal);
      return text({ check, deviceId, requestedPrivilege: root ? 'root' : 'app', status: result.status,
        exitCode: result.exitCode, output: result.output, truncated: result.truncated === true },
      result.status !== 'completed' || result.exitCode !== 0);
    } catch (error) { return text({ error: error.message }, true); }
  });
  return server;
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  await createPhoneDiagnosticsServer().connect(new StdioServerTransport());
}
