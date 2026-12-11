export function initialWorkspaceSelection(search: string, embedded: boolean) {
  const params = new URLSearchParams(search);
  const research = !embedded && params.get('research') === '1';
  return { research, projectId: research ? '' : params.get('project') || '', workspaceId: research ? '' : params.get('workspace') || '' };
}

type Request = <T>(action: string, payload: Record<string, unknown>) => Promise<T>;

export function startWorkspaceList(request: Request, search: string, embedded: boolean) {
  const { projectId, workspaceId } = initialWorkspaceSelection(search, embedded);
  const includeDirectDevices = !embedded && new URLSearchParams(search).get('center') === 'tasks';
  const result = request('collab.list', { projectId, ...(workspaceId && { workspaceId }), ...(includeDirectDevices && { includeDirectDevices }) });
  // The request can settle before the workbench JS has finished loading. Its
  // normal error UI handles the original promise when the component mounts.
  void result.catch(() => {});
  return { projectId, workspaceId, includeDirectDevices, result };
}
