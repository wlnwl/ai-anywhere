export type ProjectFileContext = { projectId: string; workspaceId?: string; deviceId?: string };
export type ProjectFileEntry = { name: string; kind: 'directory' | 'file' };
export type ProjectFilePage = { entries: ProjectFileEntry[]; next?: string };
export type ProjectFileContent = { text: string; revision: string };
export const PROJECT_FILE_LIMIT = 256 * 1024;
