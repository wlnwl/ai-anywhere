export type PublicationLineAnchor = { path: string; side: 'before' | 'after'; line: number };

export type PublicationAnnotation = PublicationLineAnchor & {
  id: string;
  taskId: string;
  patchHash: string;
  round: number;
  authorName: string;
  message: string;
  createdAt: number;
};

type LineContent = { text: string; noNewline?: boolean };
export type PublicationPatchLine = LineContent & { before?: number; after?: number };
type Hunk = { heading: string; oldOffset: number; rows: PublicationPatchLine[] };
export type PublicationPatchFile = { path: string; hunks: Hunk[]; binary?: boolean; metadata: string[] };

function filePath(raw: string) {
  const name = raw.split('\t')[0];
  if (name === '/dev/null') return '';
  if (!name.startsWith('"')) return name.slice(2);
  const bytes: number[] = [];
  const escapes: Record<string, string> = { a: '\x07', b: '\b', t: '\t', n: '\n', v: '\v', f: '\f', r: '\r' };
  for (const part of name.slice(1, -1).matchAll(/\\([0-7]{3}|.)|([^\\]+)/g)) {
    if (part[1] && /^[0-7]{3}$/.test(part[1])) bytes.push(parseInt(part[1], 8));
    else bytes.push(...new TextEncoder().encode(part[2] ?? escapes[part[1]] ?? part[1]));
  }
  return new TextDecoder().decode(Uint8Array.from(bytes)).slice(2);
}

/** Decode text hunks from Git's unified diff. Unshown source lines never become annotatable. */
export function parsePublicationPatch(patch: string): PublicationPatchFile[] {
  const files: PublicationPatchFile[] = [];
  let file: PublicationPatchFile | undefined;
  let hunk: Hunk | undefined;
  let before = 0, after = 0, remainingBefore = 0, remainingAfter = 0;
  for (const line of patch.split('\n')) {
    if (line.startsWith('diff --git ')) {
      const header = /^diff --git ("(?:\\.|[^"\\])+"|a\/.+?) ("(?:\\.|[^"\\])+"|b\/.+)$/.exec(line);
      file = { path: header ? filePath(header[2]) : line.slice(11), hunks: [], metadata: [] };
      files.push(file);
      hunk = undefined;
      continue;
    }
    if (!file) continue;
    const range = /^@@ -(\d+)(?:,(\d+))? \+(\d+)(?:,(\d+))? @@/.exec(line);
    if (range) {
      before = Number(range[1]); after = Number(range[3]);
      remainingBefore = Number(range[2] ?? 1); remainingAfter = Number(range[4] ?? 1);
      hunk = { heading: line, oldOffset: remainingBefore ? before - 1 : before, rows: [] };
      file.hunks.push(hunk);
    } else if (hunk && line === '\\ No newline at end of file') {
      const last = hunk.rows.at(-1);
      if (last) last.noNewline = true;
    } else if (hunk && (remainingBefore || remainingAfter)) {
      if (line[0] === ' ' && remainingBefore && remainingAfter) {
        hunk.rows.push({ text: line.slice(1), before: before++, after: after++ });
        remainingBefore--; remainingAfter--;
      } else if (line[0] === '-' && remainingBefore) {
        hunk.rows.push({ text: line.slice(1), before: before++ });
        remainingBefore--;
      } else if (line[0] === '+' && remainingAfter) {
        hunk.rows.push({ text: line.slice(1), after: after++ });
        remainingAfter--;
      }
    } else if (line.startsWith('+++ ') || line.startsWith('--- ')) {
      const path = filePath(line.slice(4));
      if (path) file.path = path;
    } else if (line === 'GIT binary patch' || line.startsWith('Binary files ')) {
      file.binary = true;
    } else if (/^(?:old mode|new mode|new file mode|deleted file mode|rename from|rename to) /.test(line)) {
      file.metadata.push(line);
    }
  }
  return files;
}

type Edit = { start: number; removed: LineContent[]; added: LineContent[] };

function edits(file?: PublicationPatchFile): Edit[] {
  const result: Edit[] = [];
  for (const hunk of file?.hunks ?? []) {
    let offset = hunk.oldOffset;
    let pending: Edit | undefined;
    for (const row of hunk.rows) {
      if (row.before !== undefined && row.after !== undefined) {
        pending = undefined;
        offset++;
      } else {
        if (!pending) {
          pending = { start: offset, removed: [], added: [] };
          result.push(pending);
        }
        const data = { text: row.text, ...(row.noNewline && { noNewline: true }) };
        if (row.before !== undefined) { pending.removed.push(data); offset++; }
        else pending.added.push(data);
      }
    }
  }
  return result;
}

type ComparisonBlock = { leftStart: number; rightStart: number; left: LineContent[]; right: LineContent[] };

/** Rebuild each known changed span from its shared source lines and each candidate's edits. */
export function comparePublicationFile(leftFile?: PublicationPatchFile, rightFile?: PublicationPatchFile): ComparisonBlock[] {
  if (leftFile?.binary || rightFile?.binary) return [];
  const left = edits(leftFile), right = edits(rightFile);
  const groups: { start: number; end: number; left: Edit[]; right: Edit[] }[] = [];
  const sorted = [...left.map(edit => ({ edit, side: 'left' as const })), ...right.map(edit => ({ edit, side: 'right' as const }))]
    .sort((a, b) => a.edit.start - b.edit.start);
  for (const { edit, side } of sorted) {
    const end = edit.start + edit.removed.length;
    let group = groups.at(-1);
    if (!group || group.end < edit.start) {
      group = { start: edit.start, end, left: [], right: [] };
      groups.push(group);
    }
    group.end = Math.max(group.end, end);
    group[side].push(edit);
  }
  const blocks: ComparisonBlock[] = [];
  let leftDelta = 0, rightDelta = 0;
  for (const group of groups) {
    const source: LineContent[] = [];
    for (const edit of [...group.left, ...group.right]) {
      edit.removed.forEach((line, index) => { source[edit.start - group.start + index] = line; });
    }
    const apply = (changes: Edit[]) => {
      const output: LineContent[] = [];
      let from = 0;
      for (const change of changes) {
        const start = change.start - group.start;
        output.push(...source.slice(from, start), ...change.added);
        from = start + change.removed.length;
      }
      return output.concat(source.slice(from));
    };
    const leftLines = apply(group.left), rightLines = apply(group.right);
    if (JSON.stringify(leftLines) !== JSON.stringify(rightLines)) {
      blocks.push({ leftStart: group.start + leftDelta + 1, rightStart: group.start + rightDelta + 1, left: leftLines, right: rightLines });
    }
    leftDelta += leftLines.length - source.length;
    rightDelta += rightLines.length - source.length;
  }
  return blocks;
}
