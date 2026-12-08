import { resolve } from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';
import { fileURLToPath } from 'node:url';
import { McpServer } from '@modelcontextprotocol/sdk/server/mcp.js';
import { StdioServerTransport } from '@modelcontextprotocol/sdk/server/stdio.js';
import { z } from 'zod';
import { callConnector, readEndpoint } from './phone-shell.mjs';

// Only these fixed commands cross the phone's existing per-request approval channel.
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

export function createPhoneDiagnosticsServer(endpoint = readEndpoint) {
  const server = new McpServer({ name: 'ai-anywhere-phone-diagnostics', version: '1.0.0' }, {
    instructions: 'Diagnose phones explicitly shared from AI Anywhere on this PC. List phones first. When the user is sending a request from the same phone, allow 30 seconds for them to switch to Phone Shell and enable sharing. For the requested problem, select a fixed read-only check and the matching device ID. Each check needs approval on the phone. Report missing data, rejections and truncated samples. Avoid retrying a diagnostic automatically.',
  });
  const annotations = { readOnlyHint: true, destructiveHint: false, openWorldHint: true };
  const text = (value, isError = false) => ({ content: [{ type: 'text', text: JSON.stringify(value) }], isError });
  server.registerTool('list_phones', {
    title: 'List shared Android phones', description: 'Phones currently accepting requests from the selected AI Anywhere computer. An empty list means the phone shell panel must be opened and sharing enabled.',
    inputSchema: z.object({ waitSeconds: z.number().int().min(0).max(30).default(0)
      .describe('Time to wait for a phone to open its sharing panel after sending a chat message.') }).strict(), annotations,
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
    }).strict(), annotations,
  }, async ({ deviceId, check }, { signal }) => {
    try {
      const { root, command } = profiles[check];
      const result = await callConnector(await endpoint(), '/run', { deviceId, command, root, timeoutMs: 10_000 }, 62_000, signal);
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
