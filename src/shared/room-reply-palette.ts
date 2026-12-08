import type { CollabTask } from './collaboration.js';

// The Android room uses these same day and night pairs.
export const roomReplySurfacePairs = [
  ['#D8E9FF', '#253C5D'],
  ['#FFE8B8', '#543D1F'],
  ['#E8DDFF', '#422F5D'],
  ['#D4F1DB', '#234938'],
  ['#FADAE8', '#572D46'],
  ['#C8EEEA', '#1D4948'],
  ['#FFDDD2', '#613931'],
  ['#DCE1FA', '#343861'],
  ['#E7EDC1', '#454B26'],
  ['#F2D9F6', '#503457'],
  ['#F2E0CA', '#473927'],
  ['#D4EDF7', '#21495B'],
] as const;

export function roomReplyAuthorId(reply: Pick<CollabTask, 'roomBotId' | 'targetDeviceId' | 'deviceId' | 'id'>) {
  return reply.roomBotId || reply.targetDeviceId || reply.deviceId || reply.id;
}

export function roomReplySlots(memberIds: Iterable<string>, replyIds: Iterable<string>) {
  const ids = new Set([...Array.from(memberIds).sort(), ...replyIds]);
  const slots = new Map<string, number>();
  const taken = new Set<number>();
  const count = roomReplySurfacePairs.length;
  // Reserve slots for the project roster before assigning historical, reply-only IDs.
  for (const id of ids) {
    if (slots.size >= count) {
      slots.set(id, slots.size);
      continue;
    }
    // FNV-1a over UTF-16 code units, identical on both clients.
    let hash = 0x811c9dc5;
    for (let i = 0; i < id.length; i += 1) hash = Math.imul(hash ^ id.charCodeAt(i), 0x01000193);
    let slot = (hash >>> 0) % count;
    while (taken.has(slot)) slot = (slot + 1) % count;
    taken.add(slot);
    slots.set(id, slot);
  }
  return slots;
}
