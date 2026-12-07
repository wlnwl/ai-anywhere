import { execFile } from 'node:child_process';
import { cpus, freemem, hostname, platform, totalmem, uptime } from 'node:os';
import { promisify } from 'node:util';
const run = promisify(execFile);

export async function readWorkspaceHostStatus() {
  let distributions: string[] = [];
  if (platform() === 'win32') {
    try {
      const { stdout } = await run('wsl.exe', ['--list', '--quiet'], {
        encoding: 'buffer', timeout: 4000, windowsHide: true, maxBuffer: 16384,
      });
      const output = stdout.toString(stdout.includes(0) ? 'utf16le' : 'utf8');
      distributions = output.replace(/^\uFEFF/, '').split(/\r?\n/).map(line => line.trim()).filter(Boolean).slice(0, 64);
    } catch { /* WSL may be absent or still installing. */ }
  }
  return { name: hostname(), platform: platform(), cpus: cpus().length, freeMemory: freemem(),
    totalMemory: totalmem(), uptimeSeconds: Math.floor(uptime()), distributions };
}
