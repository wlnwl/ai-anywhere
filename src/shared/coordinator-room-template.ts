import coordinator from './templates/coordinator.json' with { type: 'json' };
import worker from './templates/coordinator-worker.json' with { type: 'json' };
import type { CollabProject } from './collaboration.js';
import { threeProvincesRoles } from './three-provinces.js';

export function effectiveCoordinatorRoom(project: Pick<CollabProject, 'coordinatorRoom' | 'coordinatorId' | 'roomResponderIds'>) {
  const template = project.coordinatorRoom;
  const responders = project.roomResponderIds;
  if (!template || responders?.length !== 1) return;
  const [leadId] = responders;
  if (leadId !== template.leadBotId && leadId !== project.coordinatorId) return;
  // Promoting a worker swaps its role with the template lead, even in a two-bot room.
  const workerBotIds = template.workerBotIds.map(id => id === leadId ? template.leadBotId : id);
  return { leadId, workerBotIds };
}

export function getCoordinatorRoomRoles(workerCount: number, template?: 'three-provinces') {
  if (template === 'three-provinces') {
    const [lead, ...workers] = threeProvincesRoles;
    return { lead, workers };
  }
  return {
    lead: { name: coordinator.name, instructions: coordinator.instructions },
    workers: Array.from({ length: workerCount }, (_, index) => ({
      name: workerCount === 1 ? worker.name : `${worker.name} ${index + 1}`,
      instructions: worker.instructions,
    })),
  };
}
