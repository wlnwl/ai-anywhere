import { createHash } from 'node:crypto';
import { connectedDeviceTest, managedTestReport } from '../shared/managed-checks.js';
import type { CollabAssignment, CollabTask } from '../shared/collaboration.js';
import type { RoomAttachment } from '../shared/room-attachments.js';

type Item = NonNullable<NonNullable<CollabTask['roomManaged']>['checklist']>[number];

const formats: Record<string, RoomAttachment['proofKind']> = {
  apk: 'apk', zip: 'archive', docx: 'archive', xlsx: 'archive', pptx: 'archive', pdf: 'pdf', exe: 'exe',
};
const deliver = /交付|上传|给我|发我|发给|提供|输出|导出|打包|编译|编出|生成|构建|可下载|附上|附带|补交|产出|成果|deliver|attach|produce|build|upload|downloadable/i;
const negative = /(?:不要|不用|不需(?:要)?|无需|不必|不要求|不得|不能|禁止|请勿|别(?=上传|分享|交付|发送)|暂不|免去|do not|don't|without|skip|no\s)[^，,。；;\n]{0,35}/gi;

export function allowsManagedFiles(instructions: string) {
  const request = instructions.split('\n\n管理员本次补充：\n').at(-1)!;
  return !/(?:仅限?|只在?)本地|(?:只|仅)(?:要|需|提供|告诉我|给我|发我).{0,16}路径|local only|path only/i.test(request) &&
    !request.match(negative)?.some(part => /(?:上传|共享|分享|发送|交付)(?!(?:原始)?(?:源?代码|源码|日志|补丁))|upload|deliver|share|attach/i.test(part));
}

// Building locally, mentioning a path, or naming a file in a teammate's
// handoff does not authorize automatic attachment to the entire project.
export function requestedArtifacts(instructions: string): CollabAssignment['requestedArtifacts'] {
  const request = instructions.split('\n\n管理员本次补充：\n').at(-1)!;
  if (!allowsManagedFiles(request)) return;
  const selected: NonNullable<CollabAssignment['requestedArtifacts']> = {};
  for (const clause of request.replace(negative, '').split(/[，,。；;\n]/)) {
    if (!/交付|上传|提供|给我|发我|发给|可下载|附上|附带|补交|deliver|attach|upload|downloadable/i.test(clause)) continue;
    if (/(?:\bdebug|调试版)[\s_-]*(?:版的?)?\s*(?:\.?apk|安卓安装包)(?![a-z0-9])/i.test(clause) &&
        !/路径|位置|path\b/i.test(clause)) selected.debugApk = true;
    if (/测试报告|test[ _-]?report/i.test(clause) &&
        !/\b(?:pdf|docx|csv|txt|xlsx|html|xml|json|zip)\b\s*(?:格式的?)?\s*(?:测试报告|test[ _-]?report)/i.test(clause) &&
        !/(?:测试报告|test[ _-]?report)[\s.(（:：-]*(?:pdf|docx|csv|txt|xlsx|html|xml|json|zip)\b/i.test(clause)) selected.testReport = true;
  }
  if (selected.debugApk || selected.testReport) return selected;
}

// Only the owner's current assignment can introduce a requirement. Never infer
// evidence from a worker's prose or a reviewer's claim that it exists.
export function ownerRequirements(instructions: string) {
  const clauses = instructions.replace(negative, '').split(/[，,。；;\n]/);
  const text = clauses.join(' ');
  const report = requestedArtifacts(instructions)?.testReport;
  const files = new Set<string>();
  for (const clause of clauses) {
    if (!deliver.test(clause)) continue;
    const products = report ? clause.replace(/(?:测试报告|test[ _-]?report)\.md/gi, '') : clause;
    for (const match of products.matchAll(/(?:^|[^a-z0-9])(?:\.?)(apk|zip|docx|xlsx|pptx|pdf|exe|csv|txt|md)(?![a-z0-9])/gi))
      files.add(match[1].toLowerCase());
    if (/安卓安装包|Android\s*安装包/i.test(clause)) files.add('apk');
  }
  const model = /(?<![a-z0-9])(?:小米|Xiaomi|Mi|Redmi|红米|Pixel)\s*\d{1,3}(?:[a-zA-Z]?(?:\s*(?:pro|ultra|\+))?)?(?![a-zA-Z0-9])/i.exec(text)?.[0];
  const device = (model || /真机|实体手机|physical (?:phone|device)/i.test(text)) &&
    /测试|测通|验证|实测|验收|安装|test|verify/i.test(text) ? model || 'Android 真机' : undefined;
  const screenshot = clauses.some(c => /截图|截屏|screenshot/i.test(c) &&
    /附|截图为证|留|提供|验收|上传|保存|提交|给我|交付|拍摄|发我|实测|attach|provide|include|save/i.test(c));
  const share = allowsManagedFiles(instructions);
  return { files: share ? [...files] : [], report, device, screenshot: share && screenshot, edit: /(?:【改动】|\[改动\])/.test(text) };
}

// The directory only admits receipts for this worker's authenticated claim.
// Never accept a log renamed to .apk, a screenshot name alone, or a stale file.
export function managedChecklist(instructions: string, requested: string[], worker?: CollabTask, evaluated = false) {
  const list: Item[] = [];
  const { files, report, device, screenshot, edit } = ownerRequirements(instructions);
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
    const match = artifacts.find(f => !(report && f.name === 'test-report.md') && f.name.toLowerCase().endsWith('.' + extension) &&
      (!formats[extension] || f.proofKind === formats[extension]));
    mark('file', '可下载的 ' + extension.toUpperCase(), proof(match));
  }
  if (report) {
    const digest = worker?.publicationTests?.length && createHash('sha256').update(managedTestReport(worker.publicationTests)).digest('hex');
    mark('file', '可下载的测试报告', proof(artifacts.find(f => f.name === 'test-report.md' && f.sha256 === digest)));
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
