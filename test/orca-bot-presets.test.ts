import assert from 'node:assert/strict';
import test from 'node:test';
import { CollaborationBoard } from '../src/server/collaboration-board.js';
import { exportBotTemplate, readBotTemplate } from '../web/src/project-bot-template.js';

test('all 24 English Orca roles are grouped, portable and accepted by the Bot creation API', async t => {
  const previous = Object.getOwnPropertyDescriptor(globalThis, 'window');
  Object.defineProperty(globalThis, 'window', { value: { __CODEX_ANYWHERE_CONFIG__: { locale: 'en' } }, configurable: true });
  t.after(() => {
    if (previous) Object.defineProperty(globalThis, 'window', previous);
    else Reflect.deleteProperty(globalThis, 'window');
  });
  const { orcaBotPresets, orcaBotPresetGroups } = await import('../web/src/orca-bot-presets.js');
  const groups = new Set(orcaBotPresetGroups.map(group => group.id));
  assert.equal(orcaBotPresets.length, 24);
  assert.equal(new Set(orcaBotPresets.map(preset => preset.id)).size, 24);
  assert.equal(groups.size, 6);
  assert.deepEqual(new Set(orcaBotPresets.map(preset => preset.group)), groups);
  assert.equal(orcaBotPresets.find(preset => preset.id === 'bug-investigation')?.name, 'Bug investigation');

  const board = new CollaborationBoard(null, () => []);
  const runtime = { id: 'node', name: 'Test node', aliases: [] };
  const identify = (route: string) => route + '-approved';
  const projectId = board.edit('collab.createProject', { name: 'Orca roles' }, identify).project.id;
  board.edit('collab.configureMember', { projectId, deviceId: runtime.id, workspace: '/repo', enabled: true }, identify);
  for (const preset of orcaBotPresets) {
    const { name, instructions, description } = preset;
    assert.ok(description.trim() && instructions.trim(), preset.id);
    assert.doesNotMatch(name + description + instructions, /[\u3400-\u9fff]/u);
    const portable = readBotTemplate(exportBotTemplate({ name, instructions }));
    const { project } = board.edit('collab.saveBot', { projectId, routeId: runtime.id, ...portable }, identify, [runtime]);
    assert.equal(project.bots!.at(-1)!.instructions, instructions);
  }
  assert.equal(board.list().projects[0].bots?.length, 24);
});
