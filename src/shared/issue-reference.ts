export type IssueReference = { provider: 'GitHub' | 'GitLab' | 'Jira' | 'Linear'; label: string; url: string };

// Links are opened by the viewer. The relay never fetches a URL or receives tracker credentials.
export function issueReference(raw: unknown): IssueReference {
  if (typeof raw !== 'string' || raw.length > 2048) throw new Error('collab_invalid_issue_url');
  let target: URL;
  try { target = new URL(raw); } catch { throw new Error('collab_invalid_issue_url'); }
  if (target.protocol !== 'https:' || target.username || target.password) throw new Error('collab_invalid_issue_url');
  target.search = ''; target.hash = ''; target.pathname = target.pathname.replace(/\/$/, '');
  const { hostname, pathname, href: url } = target;
  const github = /^\/([\w.-]+\/[\w.-]+)\/(?:issues|pull)\/(\d+)$/.exec(pathname);
  if (hostname === 'github.com' && github) return { provider: 'GitHub', label: github[1] + '#' + github[2], url };
  const gitlab = /^\/([\w./-]+)\/\-\/(issues|merge_requests)\/(\d+)$/.exec(pathname);
  if (gitlab) return { provider: 'GitLab', label: gitlab[1] + (gitlab[2] === 'issues' ? '#' : '!') + gitlab[3], url };
  const jira = /\/browse\/([A-Z][A-Z0-9_]*-\d+)$/i.exec(pathname);
  if (jira) return { provider: 'Jira', label: jira[1].toUpperCase(), url };
  const linear = /^\/[\w-]+\/issue\/([A-Z][A-Z0-9]*-\d+)(?:\/[^/]+)?$/i.exec(pathname);
  if (hostname === 'linear.app' && linear) return { provider: 'Linear', label: linear[1].toUpperCase(), url };
  throw new Error('collab_invalid_issue_url');
}
