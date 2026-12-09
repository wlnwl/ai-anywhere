import coordinator from './templates/coordinator.json' with { type: 'json' };
import worker from './templates/coordinator-worker.json' with { type: 'json' };

export function getCoordinatorRoomRoles(workerCount: number) {
  return {
    lead: { name: coordinator.name, instructions: coordinator.instructions },
    workers: Array.from({ length: workerCount }, (_, index) => ({
      name: workerCount === 1 ? worker.name : `${worker.name} ${index + 1}`,
      instructions: worker.instructions,
    })),
  };
}
