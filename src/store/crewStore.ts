import { create } from 'zustand';
import { MMKV } from 'react-native-mmkv';
import type { ParsedPosition, ParsedNodeInfo } from '../services/meshtastic';

const _storage = new MMKV({ id: 'ravenet-crew' });
const MEMBERS_KEY = 'members';

export interface CrewMember {
  nodeNum: number;
  longName: string;
  shortName: string;
  lat?: number;
  lon?: number;
  altitude?: number;
  lastSeen?: number;
  positionUpdatedAt?: number; // Date.now() ms when last position was received
  snr?: number;
  status?: string;         // custom status text (max STATUS_MAX_LEN chars)
  batteryPct?: number;     // phone battery, from message metadata
  nodeBatteryPct?: number; // Meshtastic node battery, from telemetry/metadata
  color?: string;
}

interface CrewState {
  members: Record<number, CrewMember>;
  updateFromNodeInfo: (info: ParsedNodeInfo) => void;
  patchFromNodeInfo:  (info: ParsedNodeInfo) => void;
  updatePosition:     (pos: ParsedPosition) => void;
  setStatus:          (nodeNum: number, status: string) => void;
  setBattery:         (nodeNum: number, pct: number) => void;
  setNodeBattery:     (nodeNum: number, pct: number) => void;
  setColor:           (nodeNum: number, color: string) => void;
  /**
   * Node-swap merge: `newNum` is the live identity going forward. Backfills
   * any identity fields it's missing (name/color/status) from the retiring
   * `oldNum` entry, keeps `newNum`'s own live telemetry, then deletes the old
   * entry. Used both for a phone's own post-swap ghost entry and for a
   * teammate's entry once their retire+claim handshake completes.
   */
  mergeInto:          (oldNum: number, newNum: number) => void;
  clearMembers:       () => void;
}

function _loadMembers(): Record<number, CrewMember> {
  try {
    const raw = _storage.getString(MEMBERS_KEY);
    return raw ? JSON.parse(raw) : {};
  } catch {
    return {};
  }
}

// Debounced persistence — position/battery/status updates can arrive in
// quick bursts (e.g. a fresh config dump right after connect), and
// re-serializing every crew member on each individual update causes jank.
let _saveTimer: ReturnType<typeof setTimeout> | null = null;
let _pendingSave: Record<number, CrewMember> | null = null;

function _saveMembers(members: Record<number, CrewMember>): void {
  _pendingSave = members;
  if (_saveTimer !== null) return;
  _saveTimer = setTimeout(() => {
    _saveTimer = null;
    const toSave = _pendingSave;
    _pendingSave = null;
    if (!toSave) return;
    try { _storage.set(MEMBERS_KEY, JSON.stringify(toSave)); } catch { /* non-fatal */ }
  }, 400);
}

export const useCrewStore = create<CrewState>((set, get) => ({
  // Loaded once at startup so crew who joined in a previous session are
  // remembered immediately — a member stays part of the crew whether they're
  // currently reachable on the mesh or not.
  members: _loadMembers(),

  // Creates or updates a member — used for own node (onMyInfo) and for nodes
  // that embed their displayName in a chat message.
  updateFromNodeInfo(info) {
    const prev = get().members[info.num] ?? {};
    const next = {
      ...get().members,
      [info.num]: {
        ...prev,
        nodeNum:   info.num,
        longName:  info.longName  || prev.longName  || `Node ${info.num}`,
        shortName: info.shortName || prev.shortName || '???',
        lat:       info.lat       ?? prev.lat,
        lon:       info.lon       ?? prev.lon,
        lastSeen:  info.lastHeard ?? prev.lastSeen,
        snr:       info.snr       ?? prev.snr,
        nodeBatteryPct: info.nodeBatteryPct ?? prev.nodeBatteryPct,
      },
    };
    set({ members: next });
    _saveMembers(next);
  },

  // Updates name/snr/lastSeen on an EXISTING member only — used for passive
  // nodeInfo packets from the node's historical database so that nodes the user
  // has never interacted with don't appear in the crew list.
  patchFromNodeInfo(info) {
    const prev = get().members[info.num];
    if (!prev) return;
    const next = {
      ...get().members,
      [info.num]: {
        ...prev,
        longName:  info.longName  || prev.longName,
        shortName: info.shortName || prev.shortName,
        lat:       info.lat       ?? prev.lat,
        lon:       info.lon       ?? prev.lon,
        lastSeen:  info.lastHeard ?? prev.lastSeen,
        snr:       info.snr       ?? prev.snr,
        nodeBatteryPct: info.nodeBatteryPct ?? prev.nodeBatteryPct,
      },
    };
    set({ members: next });
    _saveMembers(next);
  },

  updatePosition(pos) {
    console.log('[CrewStore] updatePosition nodeNum=0x' + pos.nodeNum.toString(16), 'lat='+pos.lat, 'lon='+pos.lon);
    const prev = get().members[pos.nodeNum] ?? {};
    const next = {
      ...get().members,
      [pos.nodeNum]: {
        ...prev,
        nodeNum:  pos.nodeNum,
        longName:  prev.longName  ?? `Node ${pos.nodeNum}`,
        shortName: prev.shortName ?? '???',
        lat:               pos.lat,
        lon:               pos.lon,
        altitude:          pos.altitude,
        lastSeen:          pos.time || Math.floor(Date.now() / 1000),
        positionUpdatedAt: Date.now(),
      },
    };
    set({ members: next });
    _saveMembers(next);
  },

  setStatus(nodeNum, status) {
    const prev = get().members[nodeNum];
    if (!prev) return;
    const next = { ...get().members, [nodeNum]: { ...prev, status } };
    set({ members: next });
    _saveMembers(next);
  },

  setBattery(nodeNum, pct) {
    const prev = get().members[nodeNum];
    if (!prev) return;
    const next = { ...get().members, [nodeNum]: { ...prev, batteryPct: pct } };
    set({ members: next });
    _saveMembers(next);
  },

  setNodeBattery(nodeNum, pct) {
    const prev = get().members[nodeNum];
    if (!prev || prev.nodeBatteryPct === pct) return;
    const next = { ...get().members, [nodeNum]: { ...prev, nodeBatteryPct: pct } };
    set({ members: next });
    _saveMembers(next);
  },

  setColor(nodeNum, color) {
    const prev = get().members[nodeNum];
    if (!prev) return;
    const next = { ...get().members, [nodeNum]: { ...prev, color } };
    set({ members: next });
    _saveMembers(next);
  },

  mergeInto(oldNum, newNum) {
    const old = get().members[oldNum];
    if (!old) return; // nothing to merge — already clean
    const current = get().members[newNum] ?? {};
    const next = { ...get().members };
    delete next[oldNum];
    next[newNum] = {
      ...current,
      nodeNum:   newNum,
      longName:  current.longName  || old.longName,
      shortName: current.shortName || old.shortName,
      color:     current.color     ?? old.color,
      status:    current.status    ?? old.status,
    };
    set({ members: next });
    _saveMembers(next);
  },

  // Only called when the user explicitly leaves a crew — forgetting members
  // is a deliberate reset, not something that happens automatically just
  // because someone's been offline for a while.
  clearMembers() {
    if (_saveTimer !== null) { clearTimeout(_saveTimer); _saveTimer = null; }
    _pendingSave = null;
    _storage.delete(MEMBERS_KEY);
    set({ members: {} });
  },
}));
