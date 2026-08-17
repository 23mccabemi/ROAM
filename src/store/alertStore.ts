import { create } from 'zustand';
import { MMKV } from 'react-native-mmkv';

const _storage = new MMKV({ id: 'ravenet-alerts' });
const ALERTS_KEY = 'mapAlerts';

/** A location-pinned Alert broadcast, shown as a marker on the map. */
export interface MapAlert {
  id: number;         // packet id (or local id for own alerts)
  from: number;       // sender nodeNum
  senderName: string;
  text: string;
  lat: number;
  lon: number;
  rxTime: number;     // unix seconds
}

interface AlertState {
  alerts: Record<number, MapAlert>;
  addAlert:     (alert: MapAlert) => void;
  /** Local-only: clears the alert from THIS phone's map. */
  dismissAlert: (id: number) => void;
  /** Node-swap merge: rewrites any alert's `from` referencing `oldNum` to `newNum`. */
  migrateNodeNum: (oldNum: number, newNum: number) => void;
  clearAlerts:  () => void;
}

function _load(): Record<number, MapAlert> {
  try {
    const raw = _storage.getString(ALERTS_KEY);
    return raw ? JSON.parse(raw) : {};
  } catch {
    return {};
  }
}

function _save(alerts: Record<number, MapAlert>): void {
  try { _storage.set(ALERTS_KEY, JSON.stringify(alerts)); } catch { /* non-fatal */ }
}

export const useAlertStore = create<AlertState>((set, get) => ({
  alerts: _load(),

  addAlert(alert) {
    if (get().alerts[alert.id]) return; // dedupe re-broadcasts
    const next = { ...get().alerts, [alert.id]: alert };
    _save(next);
    set({ alerts: next });
  },

  dismissAlert(id) {
    if (!get().alerts[id]) return;
    const next = { ...get().alerts };
    delete next[id];
    _save(next);
    set({ alerts: next });
  },

  migrateNodeNum(oldNum, newNum) {
    let changed = false;
    const next: Record<number, MapAlert> = {};
    for (const [id, alert] of Object.entries(get().alerts)) {
      if (alert.from === oldNum) { changed = true; next[Number(id)] = { ...alert, from: newNum }; }
      else next[Number(id)] = alert;
    }
    if (!changed) return;
    _save(next);
    set({ alerts: next });
  },

  clearAlerts() {
    _storage.delete(ALERTS_KEY);
    set({ alerts: {} });
  },
}));
