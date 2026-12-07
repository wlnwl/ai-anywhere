import assert from 'node:assert/strict';
import test from 'node:test';
import { workspacePreviewOrigins } from '../src/server/http.js';
import { findInChat } from '../web/src/session-text-search';
import type { BridgeRequest } from '../web/src/bridge-request-manager';

test('web previews allow only explicitly configured origins', () => {
  assert.deepEqual(
    workspacePreviewOrigins('https://preview.example/, https://preview.example, http://[::1]:8080'),
    ['https://preview.example', 'http://[::1]:8080'],
  );
  for (const invalid of [
    'https://*.example',
    'https://preview.example/app',
    'http://example.com',
    'https://user:pass@preview.example',
    'https://preview.example/?x=1',
  ]) {
    assert.throws(() => workspacePreviewOrigins(invalid), /invalid_workspace_preview_origin/);
  }
  assert.deepEqual(workspacePreviewOrigins(undefined), []);
});

test('conversation search reads older pages and excludes tool output and work in progress', async () => {
  const cursors: unknown[] = [];
  const request: BridgeRequest = async <T>(action: string, data: Record<string, unknown>) => {
    assert.equal(action, 'session.turns.list');
    assert.equal(data.threadId, 'chat-one');
    cursors.push(data.cursor);
    return (
      data.cursor === null
        ? {
            nextCursor: 'older',
            turns: [
              {
                id: 'new',
                items: [
                  { type: 'toolCall', text: 'needle from a tool' },
                  { type: 'agentMessage', phase: 'commentary', text: 'working on needle' },
                ],
              },
            ],
          }
        : {
            nextCursor: null,
            turns: [{ id: 'old', items: [{ type: 'userMessage', text: 'The NEEDLE is in an older message.' }] }],
          }
    ) as T;
  };
  assert.equal(
    await findInChat(request, 'chat-one', 'needle', new AbortController().signal),
    'The NEEDLE is in an older message.',
  );
  assert.deepEqual(cursors, [null, 'older']);
});

test('conversation search stops on cancellation or a repeated history cursor', async () => {
  let reads = 0;
  const stuck: BridgeRequest = async <T>() => {
    reads++;
    return { nextCursor: 'unchanged', turns: [] } as T;
  };
  await assert.rejects(
    findInChat(stuck, 'chat-one', 'hello', new AbortController().signal),
    /history_cursor_repeated/,
  );
  assert.equal(reads, 2);
  const cancellation = new AbortController();
  const cancel: BridgeRequest = async <T>() => {
    reads++;
    cancellation.abort();
    return { nextCursor: 'older', turns: [] } as T;
  };
  await assert.rejects(findInChat(cancel, 'chat-one', 'hello', cancellation.signal), { name: 'AbortError' });
  await assert.rejects(findInChat(cancel, 'chat-one', 'hello', cancellation.signal), { name: 'AbortError' });
  assert.equal(reads, 3);
});
