export type DeveloperWorktree = {
  id: string;
  name: string;
  head: string;
  branch?: string;
  parentId?: string;
  base?: string;
  locked: boolean;
  removable: boolean;
};

export type DeveloperWorktreeList = { repository: boolean; worktrees: DeveloperWorktree[] };
