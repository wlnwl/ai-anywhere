import { readFile } from 'node:fs/promises';
import { homedir } from 'node:os';
import { join } from 'node:path';

const aliasPattern = /^[a-zA-Z0-9][a-zA-Z0-9._-]{0,127}$/;
export function sshHostAliases(config: string) {
  const aliases = new Map<string, string>();
  for (const line of config.split(/\r?\n/)) {
    const host = /^\s*host(?:\s*=\s*|\s+)([^#]*)/i.exec(line);
    if (!host) continue;
    for (const word of host[1].trim().split(/\s+/)) {
      const alias = word.replace(/^"([^"]+)"$/, '$1');
      if (aliasPattern.test(alias)) aliases.set(alias.toLowerCase(), alias);
    }
  }
  return [...aliases.values()].sort((a, b) => a.localeCompare(b));
}

export async function configuredSshHosts() {
  try {
    return sshHostAliases(await readFile(join(homedir(), '.ssh', 'config'), 'utf8'));
  } catch (error) {
    if ((error as NodeJS.ErrnoException).code === 'ENOENT') return [];
    throw new Error('terminal_ssh_config_unreadable');
  }
}

export function sshTerminalCommand(alias: unknown, known: string[]) {
  if (typeof alias !== 'string' || !aliasPattern.test(alias) || !known.includes(alias))
    throw new Error('terminal_ssh_unknown_host');
  const file =
    process.platform === 'win32'
      ? join(process.env.SystemRoot || 'C:\\Windows', 'System32', 'OpenSSH', 'ssh.exe')
      : '/usr/bin/ssh';
  return {
    file,
    args: [
      '-t',
      '-o',
      'StrictHostKeyChecking=yes',
      '-o',
      'ForwardAgent=no',
      '-o',
      'ClearAllForwardings=yes',
      '-o',
      'PermitLocalCommand=no',
      '-o',
      'ControlPath=none',
      '--',
      alias,
    ],
    label: 'SSH · ' + alias,
  };
}
