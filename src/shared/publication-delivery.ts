export type PublicationGitHubTarget = { repo: string; base: string };

export type PublicationPrStatus = {
  state: 'draft' | 'open' | 'closed' | 'merged';
  checks: 'pending' | 'passed' | 'failed' | 'none';
  checkedAt: number;
};

export type PublicationDeliveryReceipt = {
  commit: string;
  branch: string;
  pr?: string;
  prStatus?: PublicationPrStatus;
};

export function publicationGitHubTarget(value: unknown): PublicationGitHubTarget {
  if (!value || typeof value !== 'object' || !('repo' in value) || !('base' in value) ||
      typeof value.repo !== 'string' || typeof value.base !== 'string' ||
      !/^[a-z0-9_-]{1,39}\/[a-z0-9_.-]{1,100}$/i.test(value.repo) ||
      !/^[a-z0-9_][a-z0-9_./-]{0,127}$/i.test(value.base) ||
      value.base.includes('..') || value.base.split('/').some(part => !part || part.startsWith('.') || part.endsWith('.lock') || part.endsWith('.'))) {
    throw new Error('collab_delivery_invalid_target');
  }
  return { repo: value.repo.toLowerCase(), base: value.base };
}
