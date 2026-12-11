import type { CollabTask } from './collaboration.js';

export function connectedDeviceTest(tests: CollabTask['publicationTests']) {
  return tests?.find(t => /^gradlew connected(?:[A-Z][A-Za-z0-9]*)?AndroidTest$/.test(t.command) && t.exitCode === 0);
}
