import { connectedDeviceTest } from '../shared/managed-checks.js';
import type { CollabTask } from '../shared/collaboration.js';
import type { RoomAttachment } from '../shared/room-attachments.js';

type Item = NonNullable<NonNullable<CollabTask['roomManaged']>['checklist']>[number];

const formats: Record<string, RoomAttachment['proofKind']> = {
  apk: 'apk', zip: 'archive', docx: 'archive', xlsx: 'archive', pptx: 'archive', pdf: 'pdf', exe: 'exe',
};
const deliver = /交付|上传|给我|发我|发给|提供|输出|导出|打包|编译|编出|生成|构建|可下载|附上|附带|补交|产出|成果|deliver|attach|produce|build|upload|downloadable/i;
const negative = /(?:不要|不用|不需(?:要)?|无需|不必|不要求|不用再|禁止|暂不|免去|do not|without|skip|no\s)[^，,。；;\n]{0,35}/gi;

// Only the owner's current assignment can introduce a requirement. Never infer
// evidence from a worker's prose or a reviewer's claim that it exists.
export function ownerRequirements(instructions: string) {
  const clauses = instructions.replace(negative, '').split(/[，,。；;\n]/);
  const text = clauses.join(' ');
  const files = new Set<string>();
  for (const clause of clauses) {
    if (!deliver.test(clause)) continue;
    for (const match of clause.matchAll(/(?:^|[^a-z0-9])(?:\.?)(apk|zip|docx|xlsx|pptx|pdf|exe|csv|txt|md)(?![a-z0-9])/gi))
      files.add(match[1].toLowerCase());
    if (/安卓安装包|Android\s*安装包/i.test(clause)) files.add('apk');
  }
  const model = /(?<![a-z0-9])(?:小米|Xiaomi|Mi|Redmi|红米|Pixel)\s*\d{1,3}(?:[a-zA-Z]?(?:\s*(?:pro|ultra|\+))?)?(?![a-zA-Z0-9])/i.exec(text)?.[0];
  const device = (model || /真机|实体手机|physical (?:phone|device)/i.test(text)) &&
    /测试|测通|验证|实测|验收|安装|test|verify/i.test(text) ? model || 'Android 真机' : undefined;
  const screenshot = clauses.some(c => /截图|截屏|screenshot/i.test(c) &&
    /附|截图为证|留|提供|验收|上传|保存|提交|给我|交付|拍摄|发我|实测|attach|provide|include|save/i.test(c));
  return { files: [...files], device, screenshot, edit: /(?:【改动】|\[改动\])/.test(text) };
}

// The directory only admits receipts for this worker's authenticated claim.
// Never accept a log renamed to .apk, a screenshot name alone, or a stale file.
export function managedChecklist(instructions: string, requested: string[], worker?: CollabTask, evaluated = false) {
  const list: Item[] = [];
  const { files, device, screenshot, edit } = ownerRequirements(instructions);
  const artifacts = worker?.publicationArtifacts?.filter(f => f.size > 0 && /^[a-f0-9]{64}$/i.test(f.sha256)) ?? [];
  const mark = (kind: Item['kind'], label: string, evidence?: string) => {
    list.push({ kind, label, status: evidence ? 'passed' : evaluated ? 'missing' : 'pending',
      ...(evidence && { evidence: evidence.slice(0, 140) }) });
  };
  if (worker?.workspaceEdits || edit) {
    mark('patch', 'Git 补丁', worker?.worktree && worker.worktreePatchHash?.slice(0, 12));
    const tests = worker?.publicationTests;
    mark('tests', '测试全部通过', tests?.length && tests.every(t => t.exitCode === 0) ? tests.length + ' 项通过' : undefined);
  }
  for (const command of requested) {
    mark('tests', command, worker?.publicationTests?.some(t => t.command === command && t.exitCode === 0) ? '退出码 0' : undefined);
  }
  const proof = (f?: RoomAttachment) => f && f.name.slice(0, 100) + ' · ' + f.sha256.slice(0, 12);
  for (const extension of files) {
    const match = artifacts.find(f => f.name.toLowerCase().endsWith('.' + extension) &&
      (!formats[extension] || f.proofKind === formats[extension]));
    mark('file', '可下载的 ' + extension.toUpperCase(), proof(match));
  }
  if (screenshot) mark('screenshot', '实测截图', proof(artifacts.find(f =>
    f.proofKind === 'image' && /\.(?:png|jpe?g|webp)$/i.test(f.name))));
  if (device) {
    const test = connectedDeviceTest(worker?.publicationTests);
    mark('device', device + ' · 真机测试', worker?.roomManaged?.deviceTestMatched && worker.roomManaged.deviceTarget === device
      ? test?.command : undefined);
  }
  mark('review', '门下省复核');
  return list;
}
