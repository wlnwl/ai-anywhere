import { lstatSync } from 'node:fs';
import { join } from 'node:path';
import type { CollabTask } from '../shared/collaboration.js';
import { managedTestReport } from '../shared/managed-checks.js';
import { ROOM_ATTACHMENT_MAX_WORKER_FILES, WORKER_EVIDENCE_DIR } from '../shared/room-attachments.js';
import { fileSnapshot, sameFileSnapshot, type FileSnapshot } from './bounded-file.js';

const debugApk = 'app/build/outputs/apk/debug/app-debug.apk';
export type ArtifactSource = string | { path: typeof debugApk; expected: FileSnapshot } | { path: 'test-report.md'; report: string };

// Only observe the standard app output, immediately at the two runtime events.
// No recursive search, paths supplied by a model, or prior builds.
export class ManagedDebugApk {
  private readonly path: string;
  private build?: string;
  snapshot?: FileSnapshot;

  constructor(worktree: string) { this.path = join(worktree, debugApk); }

  observe(id: string, completed?: boolean) {
    const previous = this.snapshot;
    this.snapshot = undefined;
    const started = this.build;
    this.build = undefined;
    if (completed === false) return;
    try {
      const file = lstatSync(this.path, { throwIfNoEntry: false });
      if (completed === undefined && (!file || (previous && sameFileSnapshot(previous, fileSnapshot(file))))) this.build = id;
      if (completed && started === id && file?.isFile() && file.nlink === 1) this.snapshot = fileSnapshot(file);
    } catch {
      // No proof for an inaccessible file. Leave the owner's checklist incomplete.
    }
  }
}

export function managedArtifacts(names: string[], apk?: FileSnapshot, tests?: CollabTask['publicationTests']) {
  if (names.length > ROOM_ATTACHMENT_MAX_WORKER_FILES || names.some(name => name.startsWith('.') ||
      /\.(?:pem|key|p12|pfx|jks|keystore|env|kdbx|ovpn)$/i.test(name) ||
      /^(?:id_rsa|id_ed25519|credentials|secrets?|local\.properties|google-services\.json)(?:\.|$)/i.test(name))) {
    throw new Error('collab_publication_artifact_selection_invalid');
  }
  const manual = names.filter(name => (!tests || name.toLowerCase() !== 'test-report.md') &&
    (!apk || name.toLowerCase() !== 'app-debug.apk'));
  const sources: ArtifactSource[] = manual.map(name => WORKER_EVIDENCE_DIR + '/' + name);
  if (apk && sources.length < ROOM_ATTACHMENT_MAX_WORKER_FILES && !manual.some(name => /\.apk$/i.test(name))) {
    sources.push({ path: debugApk, expected: apk });
  }
  // Use the same already-redacted receipts sent to the reviewer. No command
  // output, user prompts, machine names or model-generated text enter this file.
  if (tests?.length && sources.length < ROOM_ATTACHMENT_MAX_WORKER_FILES) {
    sources.push({ path: 'test-report.md', report: managedTestReport(tests) });
  }
  return sources;
}
