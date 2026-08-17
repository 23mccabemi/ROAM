import { create } from 'zustand';
import { MMKV } from 'react-native-mmkv';
import type { ParsedMessage } from '../services/meshtastic';
import { BROADCAST_ADDR } from '../utils/constants';
import { useCrewStore } from './crewStore';
import { useNodeStore } from './nodeStore';

const _storage = new MMKV({ id: 'ravenet-chat' });
const MSG_KEY   = 'messages';
const MAX_MSGS  = 500;

export interface Message {
  id: number;
  from: number;
  to: number;
  channel: number;
  text: string;
  rxTime: number;
  // 'queued' composed offline (auto-sends on reconnect), 'sending' until ACK,
  // 'delivered' after ACK, 'failed' on error/timeout
  status: 'queued' | 'sending' | 'delivered' | 'failed';
  batteryPct?: number;
  // High-priority group broadcast (rally point, urgent info — below SOS)
  isAlert?: boolean;
  // Map point the alert marks — set only when isAlert is true
  alertLat?: number;
  alertLon?: number;
  // Snapshot of the sender's identity at send/receive time — kept stable in
  // history even if their color or name changes (or they later go offline).
  senderColor?: string;
  senderInitial?: string;
  // Color-change notification — rendered as a centered notice, not a bubble
  kind?: 'color-change';
  newColor?: string;
  senderDisplayName?: string;
  // Group message delivery tracking (only set on own outgoing broadcast messages)
  expectedNodes?: number[];  // crew snapshot at send time
  ackedNodes?: number[];     // nodes that sent back an ACK
}

// addIncoming accepts a ParsedMessage that may already have batteryPct stripped
// from the text by the App-level parseMessageMeta call before the store is hit.
type IncomingMessage = ParsedMessage & {
  batteryPct?: number;
  senderColor?: string;
  senderInitial?: string;
  isAlert?: boolean;
  alertLat?: number;
  alertLon?: number;
};

interface ChatState {
  messages:    Message[];
  unreadNodes: Set<number>; // nodeNums with unread DMs
  unreadGroup: number;      // count of unread group messages
  mutedNodes:  Set<number>; // DM threads with notifications muted
  groupMuted:  boolean;     // group chat notifications muted
  addIncoming:   (msg: IncomingMessage) => void;
  addOutgoing:   (msg: Omit<Message, 'status'>) => void;
  /** Store a message composed while offline — sent later by the outbox. */
  addQueued:     (msg: Omit<Message, 'status'>) => void;
  /** Outbox: a queued message went over the air — becomes a live 'sending'. */
  promoteQueued: (oldId: number, packetId: number) => void;
  addColorChange:(args: { from: number; newColor: string; senderDisplayName: string; rxTime: number }) => void;
  markDelivered: (id: number) => void;
  markFailed:    (id: number) => void;
  markRead:      (nodeNum: number) => void;
  markGroupRead: () => void;
  toggleMuteNode:  (nodeNum: number) => void;
  toggleMuteGroup: () => void;
  addGroupAck:   (messageId: number, fromNodeNum: number) => void;
  /**
   * Node-swap merge: rewrites every message's `from`/`to`/`expectedNodes`/
   * `ackedNodes` referencing `oldNum` to `newNum`. A real rewrite (rather
   * than an alias lookup at read time) keeps `isOwn` checks and DM-thread
   * grouping elsewhere untouched — old history just becomes the new
   * identity's history.
   */
  migrateNodeNum: (oldNum: number, newNum: number) => void;
  clearMessages: () => void;
}

function _loadMessages(): Message[] {
  try {
    const raw = _storage.getString(MSG_KEY);
    if (!raw) return [];
    const parsed: Message[] = JSON.parse(raw);
    // Any message stuck in 'sending' at startup can never be delivered — mark failed.
    return parsed.map(m => m.status === 'sending' ? { ...m, status: 'failed' } : m);
  } catch {
    return [];
  }
}

const MUTED_KEY = 'mutedNodes';
const GROUP_MUTED_KEY = 'groupMuted';

function _loadMutedNodes(): Set<number> {
  try {
    const raw = _storage.getString(MUTED_KEY);
    return raw ? new Set<number>(JSON.parse(raw)) : new Set<number>();
  } catch {
    return new Set<number>();
  }
}

function _saveMutedNodes(muted: Set<number>): void {
  try { _storage.set(MUTED_KEY, JSON.stringify([...muted])); } catch { /* non-fatal */ }
}

// Debounced persistence — group-message ACKs can arrive in bursts (one per crew
// member), and serializing up to MAX_MSGS messages on every ACK causes jank.
// Coalesce writes; MMKV itself is synchronous and fast once we do write.
let _saveTimer: ReturnType<typeof setTimeout> | null = null;
let _pendingSave: Message[] | null = null;

function _saveMessages(messages: Message[]): void {
  _pendingSave = messages;
  if (_saveTimer !== null) return;
  _saveTimer = setTimeout(() => {
    _saveTimer = null;
    const toSave = _pendingSave;
    _pendingSave = null;
    if (!toSave) return;
    try {
      // Keep only the most recent MAX_MSGS messages to bound storage growth.
      const capped = toSave.length > MAX_MSGS
        ? toSave.slice(toSave.length - MAX_MSGS)
        : toSave;
      _storage.set(MSG_KEY, JSON.stringify(capped));
    } catch { /* non-fatal */ }
  }, 400);
}

// Auto-fail a live 'sending' message after 30 s with no ACK — prevents
// messages from hanging in 'sending' forever.
function _armAutoFail(
  id: number,
  set: (fn: (state: { messages: Message[] }) => { messages: Message[] }) => void,
): void {
  setTimeout(() => {
    set(state => {
      const updated = state.messages.map(m =>
        m.id === id && m.status === 'sending' ? { ...m, status: 'failed' as const } : m,
      );
      _saveMessages(updated);
      return { messages: updated };
    });
  }, 30_000);
}

export const useChatStore = create<ChatState>((set, get) => ({
  messages:    _loadMessages(),
  unreadNodes: new Set<number>(),
  unreadGroup: 0,
  mutedNodes:  _loadMutedNodes(),
  groupMuted:  _storage.getBoolean(GROUP_MUTED_KEY) ?? false,

  addIncoming(parsed) {
    console.log('[Chat] addIncoming id=', parsed.id, 'from=', parsed.from, 'to=', parsed.to, 'text=', JSON.stringify(parsed.text));
    if (parsed.text.startsWith('\x00')) { console.log('[Chat] filtered: control packet'); return; }
    if (get().messages.some(m => m.id === parsed.id && m.from === parsed.from)) { console.log('[Chat] filtered: dedup id=', parsed.id); return; }
    const msg: Message = {
      id:            parsed.id,
      from:          parsed.from,
      to:            parsed.to,
      channel:       parsed.channel,
      text:          parsed.text,
      rxTime:        parsed.rxTime,
      status:        'delivered',
      batteryPct:    parsed.batteryPct,
      senderColor:   parsed.senderColor,
      senderInitial: parsed.senderInitial,
      isAlert:       parsed.isAlert,
      alertLat:      parsed.alertLat,
      alertLon:      parsed.alertLon,
    };
    const next = [...get().messages, msg];
    _saveMessages(next);
    set({ messages: next });
    // Track unread — DMs per-sender, group as a count
    if (parsed.to !== 0 && parsed.to !== 0xFFFFFFFF) {
      const nextUnread = new Set(get().unreadNodes);
      nextUnread.add(parsed.from);
      set({ unreadNodes: nextUnread });
    } else {
      set({ unreadGroup: get().unreadGroup + 1 });
    }
    console.log('[Chat] message added, store size=', get().messages.length);
  },

  addOutgoing(msg) {
    // For group messages, snapshot current crew so we can show per-user delivery dots.
    let extraFields: Pick<Message, 'expectedNodes' | 'ackedNodes'> = {};
    if (msg.to === BROADCAST_ADDR) {
      const members   = useCrewStore.getState().members;
      const myNodeNum = useNodeStore.getState().myNodeNum;
      const expected  = Object.values(members)
        .map(m => m.nodeNum)
        .filter(n => n !== myNodeNum);
      extraFields = { expectedNodes: expected, ackedNodes: [] };
    }

    const newMsg: Message = { ...msg, status: 'sending', ...extraFields };
    const next = [...get().messages, newMsg];
    _saveMessages(next);
    set({ messages: next });
    _armAutoFail(msg.id, set);
  },

  addQueued(msg) {
    const newMsg: Message = { ...msg, status: 'queued' };
    const next = [...get().messages, newMsg];
    _saveMessages(next);
    set({ messages: next });
  },

  promoteQueued(oldId, packetId) {
    let found = false;
    const updated = get().messages.map(m => {
      if (m.id !== oldId || m.status !== 'queued') return m;
      found = true;
      // Broadcasts snapshot the crew NOW (send time), like addOutgoing does.
      let extraFields: Pick<Message, 'expectedNodes' | 'ackedNodes'> = {};
      if (m.to === BROADCAST_ADDR) {
        const members   = useCrewStore.getState().members;
        const myNodeNum = useNodeStore.getState().myNodeNum;
        extraFields = {
          expectedNodes: Object.values(members)
            .map(x => x.nodeNum)
            .filter(n => n !== myNodeNum),
          ackedNodes: [],
        };
      }
      return {
        ...m,
        ...extraFields,
        id:     packetId,
        status: 'sending' as const,
        rxTime: Math.floor(Date.now() / 1000),
      };
    });
    if (!found) return;
    _saveMessages(updated);
    set({ messages: updated });
    _armAutoFail(packetId, set);
  },

  addColorChange({ from, newColor, senderDisplayName, rxTime }) {
    const msg: Message = {
      id:                Date.now() + Math.random(),
      from,
      to:                BROADCAST_ADDR,
      channel:           0,
      text:              '',
      rxTime,
      status:            'delivered',
      kind:              'color-change',
      newColor,
      senderDisplayName,
    };
    const next = [...get().messages, msg];
    _saveMessages(next);
    set({ messages: next });
  },

  markDelivered(id) {
    const updated = get().messages.map(m =>
      m.id === id ? { ...m, status: 'delivered' as const } : m,
    );
    _saveMessages(updated);
    set({ messages: updated });
  },

  markFailed(id) {
    const updated = get().messages.map(m =>
      m.id === id ? { ...m, status: 'failed' as const } : m,
    );
    _saveMessages(updated);
    set({ messages: updated });
  },

  markRead(nodeNum) {
    if (!get().unreadNodes.has(nodeNum)) return;
    const next = new Set(get().unreadNodes);
    next.delete(nodeNum);
    set({ unreadNodes: next });
  },

  markGroupRead() {
    if (get().unreadGroup !== 0) set({ unreadGroup: 0 });
  },

  toggleMuteNode(nodeNum) {
    const next = new Set(get().mutedNodes);
    if (next.has(nodeNum)) next.delete(nodeNum);
    else next.add(nodeNum);
    _saveMutedNodes(next);
    set({ mutedNodes: next });
  },

  toggleMuteGroup() {
    const next = !get().groupMuted;
    _storage.set(GROUP_MUTED_KEY, next);
    set({ groupMuted: next });
  },

  addGroupAck(messageId, fromNodeNum) {
    const updated = get().messages.map(m => {
      if (m.id !== messageId || !m.ackedNodes) return m;
      if (m.ackedNodes.includes(fromNodeNum)) return m;
      return { ...m, ackedNodes: [...m.ackedNodes, fromNodeNum] };
    });
    _saveMessages(updated);
    set({ messages: updated });
  },

  migrateNodeNum(oldNum, newNum) {
    let changed = false;
    const updated = get().messages.map(m => {
      const fromMatch = m.from === oldNum;
      const toMatch   = m.to === oldNum;
      const expectedMatch = m.expectedNodes?.includes(oldNum);
      const ackedMatch     = m.ackedNodes?.includes(oldNum);
      if (!fromMatch && !toMatch && !expectedMatch && !ackedMatch) return m;
      changed = true;
      return {
        ...m,
        from: fromMatch ? newNum : m.from,
        to:   toMatch   ? newNum : m.to,
        expectedNodes: m.expectedNodes?.map(n => n === oldNum ? newNum : n),
        ackedNodes:    m.ackedNodes?.map(n => n === oldNum ? newNum : n),
      };
    });
    if (!changed) return;
    _saveMessages(updated);
    set({ messages: updated });
  },

  clearMessages() {
    // Cancel any pending debounced write so it can't resurrect cleared messages.
    if (_saveTimer !== null) { clearTimeout(_saveTimer); _saveTimer = null; }
    _pendingSave = null;
    _storage.delete(MSG_KEY);
    set({ messages: [], unreadNodes: new Set<number>(), unreadGroup: 0 });
  },
}));
