import assert from 'node:assert/strict';
import { webcrypto } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import vm from 'node:vm';

const bundle = readFileSync(new URL('../mobile-android/assets/protocol.js', import.meta.url), 'utf8');

for (const legacy of [true, false]) {
  test(`packaged Android chat engine starts with ${legacy ? 'WebView 91' : 'native Object.hasOwn'}`, () => {
    let savedIdentity;
    const context = vm.createContext({
      crypto: webcrypto, TextEncoder, TextDecoder, URL,
      Native: { identity: () => '', saveIdentity: data => { savedIdentity = JSON.parse(data); } },
    });
    const nativeHasOwn = vm.runInContext('Object.hasOwn', context);
    if (legacy) vm.runInContext('delete Object.hasOwn', context);

    vm.runInContext(bundle, context);

    assert.match(savedIdentity.id, /^[a-f0-9]{64}$/);
    for (const entry of ['connect', 'setForeground', 'request', 'directRequest', 'researchRequest', 'researchRecipients']) {
      assert.equal(typeof context[entry], 'function', entry);
    }
    if (legacy) {
      assert.equal(vm.runInContext("Object.hasOwn({hasOwnProperty: null}, 'hasOwnProperty')", context), true);
      assert.equal(vm.runInContext("Object.hasOwn(Object.create({inherited: 1}), 'inherited')", context), false);
    } else {
      assert.equal(vm.runInContext('Object.hasOwn', context), nativeHasOwn);
    }
  });
}
