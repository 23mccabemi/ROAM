import { create } from 'zustand';
import { MMKV } from 'react-native-mmkv';
import { meshtasticService, type ConnectionState } from '../services/meshtastic';
import { getStoredKey } from '../services/crypto';

const _storage = new MMKV({ id: 'ravenet-prefs' });

// ── Node-swap identity handoff ────────────────────────────────────────────────
// A two-phase handshake lets switching to a different physical node merge
// cleanly on every crew member's phone instead of leaving a permanent ghost
// entry. Phase 1 (retire) is sent from the OLD node before it's disconnected
// — its packet `from` field is set by that radio's own hardware, so it can't
// be forged by anyone who merely holds the shared channel key. Phase 2
// (claim) is sent from the NEW node once connected; only a request/response
// pair for the SAME token is trusted to merge two identities. See App.tsx's
// onMyInfo handler for where the claim is sent and the merge is triggered.
const PENDING_RETIREMENT_TTL_MS = 48 * 60 * 60 * 1000; // 48h

interface PendingRetirement { oldNum: number; receivedAt: number }

function _pruneRetirements(map: Record<string, PendingRetirement>): Record<string, PendingRetirement> {
  const cutoff = Date.now() - PENDING_RETIREMENT_TTL_MS;
  const next: Record<string, PendingRetirement> = {};
  for (const [token, entry] of Object.entries(map)) {
    if (entry.receivedAt >= cutoff) next[token] = entry;
  }
  return next;
}

function _loadPendingRetirements(): Record<string, PendingRetirement> {
  try {
    const raw = _storage.getString('pendingRetirements');
    if (!raw) return {};
    return _pruneRetirements(JSON.parse(raw));
  } catch {
    return {};
  }
}

function _saveRetirements(map: Record<string, PendingRetirement>): void {
  try { _storage.set('pendingRetirements', JSON.stringify(map)); } catch { /* non-fatal */ }
}

// Synchronous helpers used by App.tsx before the store mounts
export function getStoredFirstName(): string { return _storage.getString('firstName') ?? ''; }
export function getStoredLastName():  string { return _storage.getString('lastName')  ?? ''; }

function _derivedDisplayName(first: string, last: string): string {
  return [first, last].filter(Boolean).join(' ');
}

const _storedFirst      = _storage.getString('firstName')         ?? '';
const _storedLast       = _storage.getString('lastName')          ?? '';
const _storedNodeNum    = _storage.getNumber('myNodeNum')         ?? null;
const _storedDeviceName = _storage.getString('connectedDeviceName') ?? null;

interface NodeState {
  connectionState:        ConnectionState;
  myNodeNum:              number | null;
  connectedDeviceId:      string | null;
  connectedDeviceName:    string | null;
  firstName:              string;
  lastName:               string;
  displayName:            string;
  locationSharingEnabled: boolean;
  myColor:                string;
  lastSentColor:          string;
  myStatus:               string; // custom status text (max STATUS_MAX_LEN)
  powerSaver:             boolean; // longer GPS interval + larger deadzone
  mapFocusNodeNum:        number | null;
  pendingDMNodeNum:       number | null; // set by MapScreen to open a DM from Chat tab
  crewKeySet:             boolean;       // true when a valid crew key is stored
  // Alert text handed off from ChatScreen to MapScreen for placement. Set when
  // the user hits send with the alert toggle armed; cleared on send or cancel.
  pendingAlertText:       string | null;
  // True while the user has X-ed out of the "Connect your node" popup —
  // they can browse the app while reconnection runs in the background.
  // Cleared on successful connect and by requireNodeConnection().
  connectPromptDismissed: boolean;
  // Set by initiateSwitchNode() and consumed by App.tsx's onMyInfo handler
  // once the new node connects — persisted so the handshake survives an app
  // restart between disconnecting the old node and connecting the new one.
  pendingRetireToken:     string | null;
  pendingRetireOldNum:    number | null;
  // Retirements WE'VE RECEIVED from other crew members' old nodes, keyed by
  // token, awaiting a matching claim from their new node.
  pendingRetirements:     Record<string, PendingRetirement>;

  setConnectionState:      (state: ConnectionState) => void;
  setMyNodeNum:            (num: number) => void;
  setConnectedDevice:      (id: string | null) => void;
  setConnectedDeviceName:  (name: string | null) => void;
  setFirstName:        (name: string) => void;
  setLastName:         (name: string) => void;
  setDisplayName:      (name: string) => void;
  setLocationSharing:  (enabled: boolean) => void;
  setMyColor:          (color: string) => void;
  setLastSentColor:    (color: string) => void;
  setMyStatus:         (status: string) => void;
  setPowerSaver:       (v: boolean) => void;
  setMapFocusNode:     (num: number | null) => void;
  setPendingDM:        (num: number | null) => void;
  setCrewKeySet:       (v: boolean) => void;
  setConnectPromptDismissed: (v: boolean) => void;
  setPendingAlertText: (text: string | null) => void;
  // Kicks off a node switch: generates a token, remembers it (with the
  // CURRENT nodeNum as the one retiring), and broadcasts the retirement from
  // the still-connected old node. Call this BEFORE disconnecting — the old
  // radio can't send anything once it's gone.
  initiateSwitchNode:  () => Promise<void>;
  setPendingRetire:    (token: string | null, oldNum: number | null) => void;
  addPendingRetirement: (token: string, oldNum: number) => void;
  /** Looks up (and consumes) a received retirement by token; null if none/expired. */
  takePendingRetirement: (token: string) => number | null;
}

export const useNodeStore = create<NodeState>((set, get) => ({
  connectionState:        'disconnected',
  myNodeNum:              _storedNodeNum,
  connectedDeviceId:      null,
  connectedDeviceName:    _storedDeviceName,
  firstName:              _storedFirst,
  lastName:               _storedLast,
  displayName:            _derivedDisplayName(_storedFirst, _storedLast),
  locationSharingEnabled: true,
  myColor:                _storage.getString('myColor') ?? '',
  lastSentColor:          _storage.getString('lastSentColor') ?? '',
  myStatus:               _storage.getString('myStatus') ?? '',
  powerSaver:             _storage.getBoolean('powerSaver') ?? false,
  mapFocusNodeNum:        null,
  pendingDMNodeNum:       null,
  crewKeySet:             getStoredKey() !== null,
  connectPromptDismissed: false,
  pendingAlertText:       null,
  pendingRetireToken:     _storage.getString('pendingRetireToken') ?? null,
  pendingRetireOldNum:    _storage.getNumber('pendingRetireOldNum') ?? null,
  pendingRetirements:     _loadPendingRetirements(),

  setConnectionState: state => set({ connectionState: state }),
  setMyNodeNum:       num   => { _storage.set('myNodeNum', num); set({ myNodeNum: num }); },
  setConnectedDevice: id    => set({ connectedDeviceId: id }),
  setConnectedDeviceName: name => {
    if (name) _storage.set('connectedDeviceName', name);
    else _storage.delete('connectedDeviceName');
    set({ connectedDeviceName: name });
  },

  setFirstName: name => {
    _storage.set('firstName', name);
    const last = _storage.getString('lastName') ?? '';
    set({ firstName: name, displayName: _derivedDisplayName(name, last) });
  },
  setLastName: name => {
    _storage.set('lastName', name);
    const first = _storage.getString('firstName') ?? '';
    set({ lastName: name, displayName: _derivedDisplayName(first, name) });
  },

  // Sets the full display name, persisting it as first/last so it survives
  // restarts (displayName itself is derived state and never stored directly).
  setDisplayName: name => {
    const [first = '', ...rest] = name.trim().split(/\s+/);
    const last = rest.join(' ');
    _storage.set('firstName', first);
    _storage.set('lastName', last);
    set({ firstName: first, lastName: last, displayName: _derivedDisplayName(first, last) });
  },

  setLocationSharing: enabled => set({ locationSharingEnabled: enabled }),
  setMyColor:       color => { _storage.set('myColor', color); set({ myColor: color }); },
  setLastSentColor: color => { _storage.set('lastSentColor', color); set({ lastSentColor: color }); },
  setMyStatus:      status => { _storage.set('myStatus', status); set({ myStatus: status }); },
  setPowerSaver:    v      => { _storage.set('powerSaver', v); set({ powerSaver: v }); },
  setMapFocusNode: num => set({ mapFocusNodeNum: num }),
  setPendingDM:    num => set({ pendingDMNodeNum: num }),
  setCrewKeySet:   v   => set({ crewKeySet: v }),
  setConnectPromptDismissed: v => set({ connectPromptDismissed: v }),
  setPendingAlertText: text => set({ pendingAlertText: text }),

  setPendingRetire: (token, oldNum) => {
    if (token != null && oldNum != null) {
      _storage.set('pendingRetireToken', token);
      _storage.set('pendingRetireOldNum', oldNum);
    } else {
      _storage.delete('pendingRetireToken');
      _storage.delete('pendingRetireOldNum');
    }
    set({ pendingRetireToken: token, pendingRetireOldNum: oldNum });
  },

  initiateSwitchNode: async () => {
    const oldNum = get().myNodeNum;
    if (oldNum == null) return; // not paired to anything yet — nothing to retire
    const token = `${Date.now().toString(36)}${Math.random().toString(36).slice(2, 10)}`;
    get().setPendingRetire(token, oldNum);
    try {
      await meshtasticService.sendNodeRetiring(token);
    } catch {
      // Old node unreachable — the switch proceeds anyway; the manual merge
      // fallback (ProfileScreen) covers crew members who never see a claim.
    }
  },

  addPendingRetirement: (token, oldNum) => {
    const next = _pruneRetirements({ ...get().pendingRetirements, [token]: { oldNum, receivedAt: Date.now() } });
    _saveRetirements(next);
    set({ pendingRetirements: next });
  },

  takePendingRetirement: token => {
    const entry = get().pendingRetirements[token];
    if (!entry) return null;
    const next = { ...get().pendingRetirements };
    delete next[token];
    _saveRetirements(next);
    set({ pendingRetirements: next });
    return entry.oldNum;
  },
}));

/**
 * Gate for actions that need the node link (send message, ping, status
 * broadcast, SOS). Returns true when connected; otherwise re-surfaces the
 * "Connect your node" popup (clearing any dismissal) and returns false —
 * callers should abort their action.
 */
export function requireNodeConnection(): boolean {
  const s = useNodeStore.getState();
  if (s.connectionState === 'connected') return true;
  s.setConnectPromptDismissed(false);
  return false;
}
