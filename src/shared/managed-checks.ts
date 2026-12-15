import type { CollabTask } from './collaboration.js';

export function connectedDeviceTest(tests: CollabTask['publicationTests']) {
  return tests?.find(t => /^gradlew connected(?:[A-Z][A-Za-z0-9]*)?AndroidTest$/.test(t.command) && t.exitCode === 0);
}

// Stable bytes let the relay verify the downloaded report against this claim.
export function managedTestReport(tests: NonNullable<CollabTask['publicationTests']>) {
  return ['# 测试执行记录', '', '以下为本轮连接器记录的测试命令。退出码 0 表示该命令成功。', '',
    '| 命令 | 退出码 |', '| --- | ---: |', ...tests.map(t => '| ' + t.command + ' | ' + t.exitCode + ' |'), ''].join('\n');
}
