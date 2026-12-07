export interface NativeTerminalInfo {
  id: string;
  label: string;
  cols: number;
  rows: number;
  exitCode: number | null;
}
export interface TerminalPage {
  text: string;
  next: number;
  truncated: boolean;
  exitCode: number | null;
}
export interface HostToolProps {
  request: <T>(action: string, payload: Record<string, unknown>) => Promise<T>;
  context: { projectId: string; workspaceId?: string; deviceId?: string };
  worktreeId: string;
  hostId: string;
  tabKey?: string;
}
