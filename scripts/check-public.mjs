import { execFileSync, spawnSync } from 'node:child_process';

// Inspect the complete index, including files added with git add -f. Never print matching lines.
const files = execFileSync('git', ['ls-files', '--cached', '-z'], {encoding: 'utf8'}).split('\0').filter(Boolean);
const privatePaths = [
  /(^|\/)(?:\.aianywhere(?:-evidence)?|\.codex-anywhere)\//i,
  /(^|\/)(?:\.env(?:\..*)?|connector\.json|devices\.json|local\.properties|phone-shell\.json|browser-(?:pc|ecs|endpoint)\.json)$/i,
  /(^|\/)(?:connector-managed-sessions-.+|connector-.+-model-settings|antigravity-state-.+)\.json$/i,
  /(^|\/)id_(?:ed25519|ecdsa|rsa)$/,
  /\.(?:env|dpapi|jks|keystore|pem|key|p8|p12|pfx|ppk|kdbx|mobileprovision|apk|idsig|aab|har|(?:sqlite3?|db)(?:-wal|-shm|-journal)?)$/i,
];
const issues = files.filter(file => file !== '.env.example' && privatePaths.some(pattern => pattern.test(file)));
const rules = [
  '-----BEGIN ([A-Z0-9-]+ )?PRIVATE KEY-----',
  '(^|[^[:alnum:]_])(sk-|ak_|gh[porsu]_|github_pat_|glpat-|xox[baprs]-|AIza|AKIA)[[:alnum:]_-]{16,}',
  '(^|[^[:alnum:]])eyJ[[:alnum:]_-]{10,}[.][[:alnum:]_-]{10,}[.][[:alnum:]_-]{12,}',
  '^[[:space:]]*(BRIDGE_CONNECTOR_TOKEN|DOTS_BRIDGE_API_KEY|[[:alnum:]_]+_API_KEY)=[[:space:]]*[^[:space:]#<]',
  '(^|[^[:alnum:]_])[[:alnum:]._+%-]+@(gmail|outlook|hotmail|qq|163|icloud)[.]com([^[:alnum:].-]|$)',
  '(^|[^[:alnum:]])(pc-|ag-)[a-f0-9]{32}([^a-f0-9]|$)',
  '01[a-f0-9]{6}-[a-f0-9]{4}-7[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}',
  'adb-[[:alnum:]]+-[[:alnum:]_-]+[.]_adb-tls-connect[.]_tcp',
  '(DESKTOP|LAPTOP)-[[:alnum:]]{7}([^[:alnum:]_-]|$)',
];
const scan = spawnSync('git', ['grep', '--cached', '--no-textconv', '-IlzE',
  ...rules.flatMap(rule => ['-e', rule]), '--'], {encoding: 'utf8'});
if (scan.error) throw scan.error;
if (scan.status !== 0 && scan.status !== 1) throw new Error('Could not scan the Git index.');
issues.push(...scan.stdout.split('\0').filter(Boolean));
if (issues.length) {
  console.error('Check local files or sensitive values before publishing:');
  for (const file of new Set(issues)) console.error(JSON.stringify(file));
  process.exitCode = 1;
} else {
  console.log('Checked ' + files.length + ' staged snapshot paths and their text content.');
}
