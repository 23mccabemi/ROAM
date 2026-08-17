import type { CrewMember } from '../store/crewStore';

/**
 * Mesh link freshness — how recently the node heard ANYTHING from this member
 * (not just positions). Drives the connection dot on map pins.
 *
 *   live  — packet received within the last 5 minutes (green)
 *   aging — quiet for longer than that (yellow)
 *   down  — a send attempt to them FAILED and nothing has been heard since;
 *           applied by the caller from deliveryStore, overrides the others
 *           (red + semi-transparent pin) until they're heard from again.
 */
export type LinkState = 'live' | 'aging' | 'down';

export function linkStateOf(member: CrewMember): Exclude<LinkState, 'down'> {
  if (member.lastSeen == null) return 'aging';
  const ageSecs = Math.floor(Date.now() / 1000) - member.lastSeen;
  return ageSecs < 5 * 60 ? 'live' : 'aging';
}
