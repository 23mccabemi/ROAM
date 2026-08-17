import { create } from 'zustand';

export interface HopPath {
  hopsUsed:  number;
  updatedAt: number;
  // [lon, lat] pairs in MapLibre order — includes source and destination
  waypoints: Array<[number, number]>;
}

interface HopState {
  paths: Record<number, HopPath>; // keyed by remote nodeNum
  updateHopPath: (nodeNum: number, hopsUsed: number, waypoints: Array<[number, number]>) => void;
  clearHopPath:  (nodeNum: number) => void;
}

export const useHopStore = create<HopState>(set => ({
  paths: {},

  updateHopPath(nodeNum, hopsUsed, waypoints) {
    set(s => ({
      paths: { ...s.paths, [nodeNum]: { hopsUsed, updatedAt: Date.now(), waypoints } },
    }));
  },

  clearHopPath(nodeNum) {
    set(s => {
      const next = { ...s.paths };
      delete next[nodeNum];
      return { paths: next };
    });
  },
}));

/** Interpolate waypoints between source and dest for a given hop count. */
export function computeHopWaypoints(
  fromLon: number, fromLat: number,
  toLon:   number, toLat:   number,
  hopsUsed: number,
): Array<[number, number]> {
  const segments = Math.max(1, hopsUsed);
  const pts: Array<[number, number]> = [[fromLon, fromLat]];
  for (let i = 1; i < segments; i++) {
    const t = i / segments;
    pts.push([fromLon + (toLon - fromLon) * t, fromLat + (toLat - fromLat) * t]);
  }
  pts.push([toLon, toLat]);
  return pts;
}
