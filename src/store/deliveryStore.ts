import { create } from 'zustand';

/**
 * Per-node outgoing-delivery status, driven by MapScreen's packet handlers:
 *   'sending' — packet in flight to this node (pin ring pulses)
 *   'ok'      — node confirmed receipt (green flash, auto-clears)
 *   'fail'    — no confirmation before timeout (red flash, auto-clears)
 *
 * Kept in a store (not component state) so both individual pins and cluster
 * slices can subscribe without re-rendering their memoized MarkerViews —
 * a MarkerView re-render briefly resets MapLibre's native anchor.
 */
export type DeliveryStatus = 'sending' | 'ok' | 'fail';

interface DeliveryState {
  states: Record<number, DeliveryStatus>;
  /** Nodes whose last send attempt failed and that haven't been heard from
   *  since — the persistent "connection down" state (red pin, semi-
   *  transparent) as opposed to the transient fail flash. */
  down: Set<number>;
  setStatus:   (nodeNum: number, status: DeliveryStatus) => void;
  /** Clears the node's status; pass `ifStatus` to only clear that state. */
  clearStatus: (nodeNum: number, ifStatus?: DeliveryStatus) => void;
  markDown:    (nodeNum: number) => void;
  markUp:      (nodeNum: number) => void;
}

export const useDeliveryStore = create<DeliveryState>((set, get) => ({
  states: {},
  down:   new Set<number>(),

  setStatus(nodeNum, status) {
    set({ states: { ...get().states, [nodeNum]: status } });
  },

  clearStatus(nodeNum, ifStatus) {
    const cur = get().states[nodeNum];
    if (cur === undefined) return;
    if (ifStatus !== undefined && cur !== ifStatus) return;
    const next = { ...get().states };
    delete next[nodeNum];
    set({ states: next });
  },

  markDown(nodeNum) {
    if (get().down.has(nodeNum)) return;
    const next = new Set(get().down);
    next.add(nodeNum);
    set({ down: next });
  },

  markUp(nodeNum) {
    if (!get().down.has(nodeNum)) return;
    const next = new Set(get().down);
    next.delete(nodeNum);
    set({ down: next });
  },
}));
