import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { execFile } from 'node:child_process';
import { mkdtemp, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join, resolve } from 'node:path';
import { test } from 'node:test';
import { promisify } from 'node:util';
import sharp from 'sharp';
import { createNativeTerminals } from '../src/connector/native-terminals.js';
import { sshHostAliases, sshTerminalCommand } from '../src/connector/terminal-hosts.js';
import { createAndroidDevices } from '../src/connector/android-devices.js';
import type { AndroidFrame } from '../src/shared/android-device.js';

const run = promisify(execFile);
const fingerprint = 'a'.repeat(64);
async function grant(feature: string, verb: string, state: string) {
  return run(process.execPath, ['scripts/operator-grants.mjs', feature, verb, fingerprint, '--state-dir', state]);
}

test('host grants can be managed locally and apply only to the selected feature and browser', async (t) => {
  const root = await mkdtemp(join(tmpdir(), 'aia-grants-'));
  const manager = createNativeTerminals({ stateDir: root });
  t.after(async () => {
    manager.shutdown();
    await rm(root, { recursive: true, force: true });
  });
  const scope = {
    root,
    projectId: 'one',
    worktreeId: 'main',
    clientDeviceId: fingerprint,
  };
  assert.equal(
    (
      (await manager.dispatch('workspace.terminal.access', {}, scope)) as {
        granted: boolean;
      }
    ).granted,
    false,
  );
  await assert.rejects(
    manager.dispatch('workspace.terminal.open', { id: randomUUID(), cols: 80, rows: 24 }, scope),
    /terminal_local_grant_required/,
  );
  await grant('terminal', 'grant', root);
  assert.deepEqual(await manager.dispatch('workspace.terminal.list', {}, scope), { terminals: [] });
  await assert.rejects(
    manager.dispatch(
      'workspace.terminal.list',
      { clientDeviceId: fingerprint },
      { ...scope, clientDeviceId: 'b'.repeat(64) },
    ),
    /terminal_local_grant_required/,
  );
  let calls = 0;
  const android = createAndroidDevices({
    stateDir: root,
    adb: async () => {
      calls++;
      return Buffer.from('');
    },
  });
  await assert.rejects(android.dispatch('workspace.android.list', {}, scope), /android_local_grant_required/);
  assert.equal(calls, 0);
  await grant('terminal', 'revoke', root);
  await assert.rejects(manager.dispatch('workspace.terminal.list', {}, scope), /terminal_local_grant_required/);
});

test('Android controls use only attached devices, bounded points on a current frame, and fixed ADB actions', async (t) => {
  const root = await mkdtemp(join(tmpdir(), 'aia-adb-'));
  t.after(() => rm(root, { recursive: true, force: true }));
  await grant('android', 'grant', root);
  const png = await sharp({
    create: { width: 120, height: 180, channels: 3, background: '#fff' },
  })
    .png()
    .toBuffer();
  const commands: string[][] = [];
  const android = createAndroidDevices({
    stateDir: root,
    adb: async (args) => {
      commands.push(args);
      if (args[0] === 'devices')
        return Buffer.from(
          'List of devices attached\nemulator-5554 device product:sdk model:Test_Device transport_id:1\noffline-device offline\n',
        );
      return args.includes('screencap') ? png : Buffer.alloc(0);
    },
  });
  const scope = {
    root,
    projectId: 'one',
    worktreeId: 'main',
    clientDeviceId: fingerprint,
  };
  const serial = 'emulator-5554';
  const frame = (await android.dispatch('workspace.android.screenshot', { serial }, scope)) as AndroidFrame;
  assert.equal(frame.width, 120);
  assert.equal(frame.height, 180);
  assert.equal((await sharp(Buffer.from(frame.jpeg, 'base64')).metadata()).format, 'jpeg');
  await assert.rejects(
    android.dispatch('workspace.android.tap', { serial, frameId: frame.frameId, x: 2, y: 0 }, scope),
    /android_invalid_point/,
  );
  await assert.rejects(
    android.dispatch(
      'workspace.android.tap',
      { serial, frameId: frame.frameId, x: 0, y: 0 },
      { ...scope, projectId: 'another' },
    ),
    /android_refresh_frame/,
  );
  await android.dispatch('workspace.android.tap', { serial, frameId: frame.frameId, x: 1, y: 0.5 }, scope);
  assert.deepEqual(commands.at(-1), ['-s', serial, 'shell', 'input', 'tap', '119', '90']);
  await assert.rejects(
    android.dispatch('workspace.android.back', { serial, frameId: frame.frameId }, scope),
    /android_refresh_frame/,
  );
  await assert.rejects(
    android.dispatch('workspace.android.screenshot', { serial: 'offline-device' }, scope),
    /android_device_unavailable/,
  );
  assert.equal(commands.filter((args) => args.includes('shell')).length, 1);
});

test('the real host PTY accepts input, resizes, reattaches and isolates another project', async (t) => {
  const root = await mkdtemp(join(tmpdir(), 'aia-pty-'));
  t.after(() => rm(root, { recursive: true, force: true }));
  const manager = createNativeTerminals({ stateDir: root });
  const scope = {
    root,
    projectId: 'one',
    worktreeId: 'main',
    clientDeviceId: fingerprint,
  };
  const available = (await manager.dispatch('workspace.terminal.access', {}, scope)) as { supported: boolean };
  manager.shutdown();
  if (!available.supported) {
    t.skip('optional node-pty is unavailable on this host');
    return;
  }
  await grant('terminal', 'grant', root);
  // ConPTY uses a native event loop. Give the temporary host the same process boundary as a real connector.
  const code = `
    import assert from 'node:assert/strict';
    import {randomUUID} from 'node:crypto';
    import {setTimeout as delay} from 'node:timers/promises';
    import {createNativeTerminals} from ${JSON.stringify(new URL('../src/connector/native-terminals.ts', import.meta.url).href)};
    const manager=createNativeTerminals({stateDir:process.env.PTY_TEST_ROOT});
    const scope={root:process.env.PTY_TEST_ROOT,projectId:'one',worktreeId:'main',clientDeviceId:'a'.repeat(64)};
    const id=randomUUID(), call=(action,payload={})=>manager.dispatch('workspace.terminal.'+action,{id,...payload},scope);
    try {
      await call('open',{cols:80,rows:24});
      assert.equal(manager.hasWorkingDirectory(scope.root),true);
      assert.equal((await call('list')).terminals[0].id,id);
      await assert.rejects(manager.dispatch('workspace.terminal.read',{id,cursor:0},{...scope,projectId:'two'}),/terminal_not_found/);
      await call('resize',{cols:90,rows:30});
      let prompt = ''; let promptCursor = 0;
      while (process.platform === 'win32' ? !/PS [^>]*>/.test(prompt) : !prompt.trim()) { const page = await call('read',{cursor:promptCursor}); prompt += page.text; promptCursor = page.next; }
      await call('write',{text:process.platform==='win32'?"Write-Output ('TERM' + '-READY:' + $PID)\\r":"printf 'TERM%s:%s\\\\n' '-READY' $$\\r",inputId:randomUUID()});
      let cursor=0, output='';
      while(!/TERM-READY:\\d+/.test(output)) { const page=await call('read',{cursor});output+=page.text;cursor=page.next; }
      assert.ok((await call('read',{cursor:0})).text.includes('TERM-READY'));
      const shellPid=Number(output.match(/TERM-READY:([0-9]+)/)[1]);
      await call('close');
      let gone=false;
      for(let i=0;i<80&&!gone;i++){
        try{process.kill(shellPid,0);}catch(error){if(error.code!=='ESRCH')throw error;gone=true;}
        if(!gone)await delay(100);
      }
      assert.ok(gone,'closing the PTY must release its shell process');
      assert.equal(manager.hasWorkingDirectory(scope.root),false);
      await call('open',{cols:80,rows:24});
      prompt='';cursor=0;
      while(process.platform==='win32' ? !/PS [^>]*>/.test(prompt) : !prompt.trim()){
        const page=await call('read',{cursor});prompt+=page.text;cursor=page.next;
      }
      await call('write',{inputId:randomUUID(),text:'exit 7\\r'});
      let exitCode=null;
      while(exitCode===null){const page=await call('read',{cursor});cursor=page.next;exitCode=page.exitCode;}
      assert.equal(exitCode,7);
      await call('close');
      console.log('pty-integration-ok');manager.shutdown();
    }catch(error){manager.shutdown();throw error;}
  `;
  const script = join(root, 'exercise.mjs');
  await writeFile(script, code);
  const result = await run(process.execPath, ['--import', 'tsx', script], {
    cwd: resolve('.'),
    timeout: 45000,
    windowsHide: true,
    env: { ...process.env, PTY_TEST_ROOT: root },
  });
  assert.match(result.stdout, /pty-integration-ok/);
});

test('SSH uses only explicit configured aliases and always verifies the host key', () => {
  const hosts = sshHostAliases(
    'Host Tokyo dev-box\n HostName internal.example\n User secret-user\n IdentityFile /private/secret\nHost * !prod ?dev -F\nHost=Tokyo # duplicate',
  );
  assert.deepEqual(hosts, ['dev-box', 'Tokyo']);
  assert.throws(() => sshTerminalCommand('-F', hosts), /unknown_host/);
  assert.throws(() => sshTerminalCommand('another', hosts), /unknown_host/);
  const { file, args } = sshTerminalCommand('Tokyo', hosts);
  assert.match(file, /ssh(\.exe)?$/);
  assert.ok(args.includes('StrictHostKeyChecking=yes'));
  assert.ok(args.includes('ForwardAgent=no'));
  assert.deepEqual(args.slice(-2), ['--', 'Tokyo']);
});
