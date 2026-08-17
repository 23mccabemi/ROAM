/**
 * Meshtastic BLE service for RaveNet.
 *
 * Implements the Meshtastic 2.x BLE protocol using react-native-ble-plx:
 *   - SERVICE_UUID  6ba1b218-15a8-461f-9fa8-5d77cd7b32a2
 *   - TORADIO       f75c76d2-129e-4dad-a1dd-7866124401e7  (write)
 *   - FROMRADIO     2c55e69e-4993-11ed-b878-0242ac120002  (read)
 *   - FROMNUM       ed9da18c-a800-4f66-a670-aa7547edcdd3  (notify)
 *
 * Packet flow:
 *   Send: encode ToRadio protobuf → base64 → write to TORADIO
 *   Recv: FROMNUM notification → drain FROMRADIO reads → decode FromRadio protobuf
 *
 * Protobuf is handled by protobufjs using a minimal inline schema covering only
 * the packet types RaveNet sends/receives.
 */

import { BleManager, Device, Characteristic, BleError, State } from 'react-native-ble-plx';
import protobuf from 'protobufjs';
import { EventEmitter } from 'events';
import { MMKV } from 'react-native-mmkv';

const _prefs = new MMKV({ id: 'ravenet-prefs' });
const LAST_DEVICE_KEY = 'last_device_id';

/** Returns the device ID that was last successfully targeted by connect(). */
export function getLastConnectedDeviceId(): string | null {
  return _prefs.getString(LAST_DEVICE_KEY) ?? null;
}

import {
  MESH_SERVICE_UUID,
  TORADIO_UUID,
  FROMRADIO_UUID,
  FROMNUM_UUID,
  BROADCAST_ADDR,
  DEFAULT_HOP_LIMIT,
  SOS_HOP_LIMIT,
  PortNum,
  RECONNECT_DELAY_MS,
  MAX_RECONNECT_ATTEMPTS,
} from '../utils/constants';

// ─────────────────────────────────────────────────────────────────────────────
// Meshtastic protobuf schema (minimal subset used by RaveNet)
// ─────────────────────────────────────────────────────────────────────────────

const MESH_PROTO_JSON = {
  nested: {
    meshtastic: {
      nested: {
        PortNum: {
          values: {
            UNKNOWN_APP: 0,
            TEXT_MESSAGE_APP: 1,
            POSITION_APP: 3,
            NODEINFO_APP: 4,
            ROUTING_APP: 5,
            ADMIN_APP: 6,
            TELEMETRY_APP: 67,
          },
        },
        Data: {
          fields: {
            portnum:      { id: 1, type: 'PortNum' },
            payload:      { id: 2, type: 'bytes' },
            wantResponse: { id: 3, type: 'bool' },
            dest:         { id: 4, type: 'fixed32' },
            source:       { id: 5, type: 'fixed32' },
            requestId:    { id: 6, type: 'fixed32' },
            replyId:      { id: 7, type: 'fixed32' },
            emoji:        { id: 8, type: 'uint32' },
          },
        },
        MeshPacket: {
          oneofs: {
            payloadVariant: { oneof: ['decoded', 'encrypted'] },
          },
          fields: {
            from:      { id: 1,  type: 'fixed32' },
            to:        { id: 2,  type: 'fixed32' },
            channel:   { id: 3,  type: 'uint32' },
            decoded:   { id: 4,  type: 'Data' },
            encrypted: { id: 5,  type: 'bytes' },
            id:          { id: 6,  type: 'fixed32' },
            rxTime:      { id: 7,  type: 'fixed32' },
            rxSnr:       { id: 8,  type: 'float'   },
            hopLimit:    { id: 10, type: 'uint32'  },
            wantAck:   { id: 11, type: 'bool' },
            priority:  { id: 12, type: 'uint32' },
            rxRssi:    { id: 13, type: 'int32' },
            viaMqtt:      { id: 15, type: 'bool'    },
            hopStart:     { id: 16, type: 'uint32'  },
            publicKey:    { id: 17, type: 'bytes'   },
            pkiEncrypted: { id: 18, type: 'bool'    },
          },
        },
        Position: {
          fields: {
            latitudeI:  { id: 1, type: 'sint32' },
            longitudeI: { id: 2, type: 'sint32' },
            altitude:   { id: 3, type: 'int32' },
            time:       { id: 4, type: 'uint32' },
            timestamp:  { id: 9, type: 'uint32' },
          },
        },
        User: {
          fields: {
            id:        { id: 1, type: 'string' },
            longName:  { id: 2, type: 'string' },
            shortName: { id: 3, type: 'string' },
            macaddr:   { id: 4, type: 'bytes' },
          },
        },
        NodeInfo: {
          fields: {
            num:      { id: 1, type: 'uint32' },
            user:     { id: 2, type: 'User' },
            position: { id: 3, type: 'Position' },
            snr:      { id: 4, type: 'float' },
            lastHeard: { id: 5, type: 'fixed32' },
            deviceMetrics: { id: 6, type: 'DeviceMetrics' },
            isFavorite: { id: 9, type: 'bool' },
          },
        },
        DeviceMetrics: {
          fields: {
            batteryLevel:       { id: 1, type: 'uint32' },
            voltage:            { id: 2, type: 'float' },
            channelUtilization: { id: 3, type: 'float' },
            airUtilTx:          { id: 4, type: 'float' },
            uptimeSeconds:      { id: 5, type: 'uint32' },
          },
        },
        Telemetry: {
          oneofs: {
            variant: { oneof: ['deviceMetrics'] },
          },
          fields: {
            time:          { id: 1, type: 'fixed32' },
            deviceMetrics: { id: 2, type: 'DeviceMetrics' },
          },
        },
        MyNodeInfo: {
          fields: {
            myNodeNum:  { id: 1, type: 'uint32' },
          },
        },
        Routing: {
          oneofs: {
            variant: { oneof: ['routeReply', 'errorReason'] },
          },
          fields: {
            routeReply:  { id: 1, type: 'RouteDiscovery' },
            errorReason: { id: 3, type: 'Routing.Error' },
          },
          nested: {
            Error: {
              values: {
                NONE: 0,
                NO_ROUTE: 1,
                GOT_NAK: 2,
                TIMEOUT: 3,
                NO_INTERFACE: 4,
                MAX_RETRANSMIT: 5,
                NO_CHANNEL: 6,
                TOO_LARGE: 7,
                NO_RESPONSE: 8,
                DUTY_CYCLE_LIMIT: 9,
                BAD_REQUEST: 32,
                NOT_AUTHORIZED: 33,
              },
            },
          },
        },
        RouteDiscovery: {
          fields: {
            route: { id: 1, type: 'uint32', rule: 'repeated', packed: true },
          },
        },
        Config: {
          oneofs: {
            payloadVariant: { oneof: ['device', 'position', 'power', 'network', 'display', 'lora', 'bluetooth'] },
          },
          fields: {
            device:    { id: 1, type: 'DeviceConfig' },
            position:  { id: 2, type: 'PositionConfig' },
            power:     { id: 3, type: 'PowerConfig' },
            network:   { id: 4, type: 'NetworkConfig' },
            display:   { id: 5, type: 'DisplayConfig' },
            lora:      { id: 6, type: 'LoraConfig' },
            bluetooth: { id: 7, type: 'BluetoothConfig' },
          },
          nested: {
            DeviceConfig:    { fields: {} },
            PositionConfig:  { fields: {} },
            PowerConfig:     { fields: {} },
            NetworkConfig:   { fields: {} },
            DisplayConfig: {
              fields: {
                screenOnSecs: { id: 1, type: 'uint32' },
                oled:         { id: 7, type: 'uint32' },
              },
            },
            LoraConfig:      { fields: {} },
            BluetoothConfig: { fields: {} },
          },
        },
        AdminMessage: {
          oneofs: {
            payloadVariant: {
              oneof: [
                'getOwnerRequest', 'getOwnerResponse',
                'getConfigRequest', 'getConfigResponse',
                'setOwner', 'setConfig',
                'beginEditSettings', 'commitEditSettings',
              ],
            },
          },
          fields: {
            getOwnerRequest:      { id: 3,  type: 'bool'   },
            getOwnerResponse:     { id: 4,  type: 'User'   },
            getConfigRequest:     { id: 5,  type: 'uint32' },
            getConfigResponse:    { id: 6,  type: 'Config' },
            setOwner:             { id: 32, type: 'User'   },
            setConfig:            { id: 34, type: 'Config' },
            beginEditSettings:    { id: 64, type: 'bool'   },
            commitEditSettings:   { id: 65, type: 'bool'   },
          },
        },
        ToRadio: {
          oneofs: {
            payloadVariant: { oneof: ['packet', 'wantConfigId'] },
          },
          fields: {
            packet:       { id: 1, type: 'MeshPacket' },
            wantConfigId: { id: 3, type: 'uint32' },
          },
        },
        FromRadio: {
          oneofs: {
            payloadVariant: {
              oneof: ['packet', 'myInfo', 'nodeInfo', 'configCompleteId', 'logRecord'],
            },
          },
          fields: {
            num:            { id: 1, type: 'uint32' },
            packet:         { id: 2, type: 'MeshPacket' },
            myInfo:         { id: 3, type: 'MyNodeInfo' },
            nodeInfo:       { id: 4, type: 'NodeInfo' },
            configCompleteId: { id: 7, type: 'uint32' },
            logRecord:      { id: 6, type: 'bytes' },
          },
        },
      },
    },
  },
};

// ─────────────────────────────────────────────────────────────────────────────
// UTF-8 decoder — TextDecoder is absent on some Hermes builds
// ─────────────────────────────────────────────────────────────────────────────

function decodeUtf8(bytes: ArrayLike<number>): string {
  let result = '';
  let i = 0;
  while (i < bytes.length) {
    const b = bytes[i];
    if (b < 0x80) {
      result += String.fromCharCode(b);
      i += 1;
    } else if ((b & 0xE0) === 0xC0 && i + 1 < bytes.length) {
      result += String.fromCodePoint(((b & 0x1F) << 6) | (bytes[i + 1] & 0x3F));
      i += 2;
    } else if ((b & 0xF0) === 0xE0 && i + 2 < bytes.length) {
      result += String.fromCodePoint(((b & 0x0F) << 12) | ((bytes[i + 1] & 0x3F) << 6) | (bytes[i + 2] & 0x3F));
      i += 3;
    } else if ((b & 0xF8) === 0xF0 && i + 3 < bytes.length) {
      result += String.fromCodePoint(((b & 0x07) << 18) | ((bytes[i + 1] & 0x3F) << 12) | ((bytes[i + 2] & 0x3F) << 6) | (bytes[i + 3] & 0x3F));
      i += 4;
    } else {
      i += 1; // skip invalid byte
    }
  }
  return result;
}

// ─────────────────────────────────────────────────────────────────────────────
// Base64 helpers — Buffer is not available in React Native / Hermes
// ─────────────────────────────────────────────────────────────────────────────

function uint8ToBase64(bytes: Uint8Array): string {
  let binary = '';
  for (let i = 0; i < bytes.length; i++) {
    binary += String.fromCharCode(bytes[i]);
  }
  return btoa(binary);
}

function base64ToUint8(b64: string): Uint8Array {
  const binary = atob(b64);
  const out = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) {
    out[i] = binary.charCodeAt(i);
  }
  return out;
}

// ─────────────────────────────────────────────────────────────────────────────
// Types
// ─────────────────────────────────────────────────────────────────────────────

export type ConnectionState = 'disconnected' | 'scanning' | 'connecting' | 'connected' | 'error';

export interface ParsedPosition {
  nodeNum: number;
  lat: number;
  lon: number;
  altitude: number;
  time: number;
}

export interface ParsedMessage {
  from: number;
  to: number;
  channel: number;
  text: string;
  id: number;
  rxTime: number;
  wantAck: boolean;
  hopsUsed: number;
}

export interface ParsedNodeInfo {
  num: number;
  longName: string;
  shortName: string;
  lat?: number;
  lon?: number;
  snr?: number;
  lastHeard?: number;
  nodeBatteryPct?: number;
}

export interface ParsedDeviceMetrics {
  nodeNum: number;
  batteryLevel: number; // 0–100 (firmware may report >100 when plugged in; clamped)
}

export interface ParsedAck {
  requestId: number;
  from: number;
  success: boolean;
  hopsUsed: number;
}

// ─────────────────────────────────────────────────────────────────────────────
// MeshtasticService
// ─────────────────────────────────────────────────────────────────────────────

// Stable prefix shared by all known Meshtastic firmware versions.
const MESH_SERVICE_PREFIX = '6ba1b218-15a8-461f-9fa8-5d';

class MeshtasticService extends EventEmitter {
  private ble = new BleManager();
  private device: Device | null = null;
  private deviceId: string | null = null;
  // Populated after connection — firmware versions differ in the last UUID bytes.
  private meshSvc: string = MESH_SERVICE_UUID;
  private root: protobuf.Root;
  private ToRadio: protobuf.Type;
  private FromRadio: protobuf.Type;
  private Position: protobuf.Type;
  private myNodeNum: number | null = null;
  private reconnectAttempts = 0;
  // Bumped by connect()/stopReconnecting()/disconnect() to invalidate any
  // pending or in-flight _connect() call — see stopReconnecting() for why.
  private _connectGeneration = 0;
  // Serializes every BLE read/write to the node so a write (message send)
  // can never interleave with a read (drain) on the same GATT connection —
  // Android's BLE stack handles concurrent characteristic ops on one
  // connection very poorly (corrupted reads, "characteristic read failed",
  // occasional native crashes).
  private _gattQueue: Promise<unknown> = Promise.resolve();
  private reconnectTimer: ReturnType<typeof setTimeout> | null = null;
  private fromNumSubscription:    { remove: () => void } | null = null;
  private disconnectSubscription: { remove: () => void } | null = null;
  private packetCounter = Math.floor(Math.random() * 0xffff);
  // Persisted across app restarts — commitEditSettings restarts BLE once. If the
  // app restarts before the node does, we'd fire it again without this guard.
  private _displaySettingsApplied = _prefs.getBoolean('displaySettingsApplied') ?? false;
  // Prevents concurrent FROMRADIO reads — Android BLE can queue multiple
  // FROMNUM notifications in rapid succession and we must not interleave reads.
  private _isDraining = false;
  // Prevents a second _connect from starting while one is already in-flight.
  // Needed because onDeviceDisconnected + a failed _drainFromRadio can both
  // trigger _scheduleReconnect simultaneously.
  private _isConnecting = false;
  // Periodic poll timer — fallback for missed FROMNUM notifications (known
  // Android BLE issue: notifications sometimes silently stop after the initial
  // config dump).
  private _pollTimer: ReturnType<typeof setInterval> | null = null;

  constructor() {
    super();
    this.root      = protobuf.Root.fromJSON(MESH_PROTO_JSON);
    this.ToRadio   = this.root.lookupType('meshtastic.ToRadio');
    this.FromRadio = this.root.lookupType('meshtastic.FromRadio');
    this.Position  = this.root.lookupType('meshtastic.Position');
  }

  // ── Public API ─────────────────────────────────────────────────────────────

  /** Scan for Meshtastic nodes; resolves to a list of discovered devices. */
  async scanForDevices(timeoutMs = 10_000): Promise<Device[]> {
    // A background auto-reconnect can be mid-flight (e.g. the "connect your
    // node" screen scanning right after a drop). Two concurrent BLE
    // operations — a connect attempt and a scan — fighting over the same
    // radio is a well-known source of instability on Android (the connecting
    // device can also vanish from scan results). Stop it before we scan.
    this.stopReconnecting();
    this.emit('connectionChange', 'scanning' as ConnectionState);

    // Grab already-connected devices first.
    let alreadyConnected: Device[] = [];
    try {
      alreadyConnected = await this.ble.connectedDevices([MESH_SERVICE_UUID]);
    } catch { /* not fatal */ }

    const found: Device[] = [...alreadyConnected];

    await new Promise<void>((resolve, reject) => {
      // Do NOT pass a service UUID filter — Meshtastic nodes advertise their
      // service UUID in the scan response packet, which Android's filter ignores.
      // Filter instead by name in the callback.
      this.ble.startDeviceScan(
        null,
        { allowDuplicates: false },
        (error, device) => {
          if (error) {
            this.ble.stopDeviceScan();
            reject(error);
            return;
          }
          if (device && !found.some(d => d.id === device.id)) {
            found.push(device);
          }
        },
      );

      setTimeout(() => {
        this.ble.stopDeviceScan();
        resolve();
      }, timeoutMs);
    });

    this.emit('connectionChange', 'disconnected' as ConnectionState);
    return found;
  }


  /** Connect to a specific device by ID. Enables auto-reconnect on drop. */
  async connect(deviceId: string): Promise<void> {
    _prefs.set(LAST_DEVICE_KEY, deviceId);
    this.deviceId = deviceId;
    this.reconnectAttempts = 0;
    this._connectGeneration++; // invalidate any pending/in-flight reconnect
    this._clearReconnectTimer();
    await this._connect(deviceId);
  }

  /**
   * Cancels any pending auto-reconnect timer and marks in-flight connect
   * attempts as stale (they check the generation at each await point and
   * bail out, dropping the connection they were setting up). Called before
   * any manual scan so the two never contend for the BLE radio at once.
   */
  stopReconnecting(): void {
    this._connectGeneration++;
    this._clearReconnectTimer();
  }

  async disconnect(): Promise<void> {
    this._connectGeneration++;
    this._clearReconnectTimer();
    this._stopPollTimer();
    this._isConnecting = false;
    this.deviceId = null;
    this.fromNumSubscription?.remove();
    this.fromNumSubscription = null;
    this.disconnectSubscription?.remove();
    this.disconnectSubscription = null;
    if (this.device) {
      try { await this.device.cancelConnection(); } catch { /* already gone */ }
      this.device = null;
    }
    this._emitConnection('disconnected');
  }

  /** Send a text message to a channel (0 = primary channel) or node address. Returns the packet ID. */
  async sendMessage(text: string, to = BROADCAST_ADDR, channel = 0): Promise<number> {
    const payload = new TextEncoder().encode(text);

    return this._sendPacket({
      to,
      channel,
      decoded: { portnum: PortNum.TEXT_MESSAGE_APP, payload },
      wantAck: true,
      hopLimit: DEFAULT_HOP_LIMIT,
    });
  }

  /**
   * Send a position update as a TEXT_MESSAGE_APP control packet.
   * Format: "\x00pos:lat,lon,alt" — received by RaveNet peers and parsed in
   * App.tsx.  We deliberately avoid POSITION_APP here because the Heltec V3
   * firmware treats BLE-injected POSITION_APP packets as "set local position"
   * and does NOT re-broadcast them over LoRa.  TEXT_MESSAGE_APP is routed
   * through the mesh exactly like a chat message.
   */
  async sendPosition(lat: number, lon: number, altitude = 0): Promise<void> {
    console.log(`[RaveNet] sendPosition (text) lat=${lat.toFixed(6)} lon=${lon.toFixed(6)}`);
    const text = `\x00pos:${lat.toFixed(6)},${lon.toFixed(6)},${Math.round(altitude)}`;
    await this.sendMessage(text, BROADCAST_ADDR, 0);
  }

  /**
   * SOS broadcast — max hops, priority flood, bypasses all filters.
   * Caller must show confirmation dialog before calling this.
   *
   * Sent as a "\x00sos:lat,lon" control message (not POSITION_APP) so that
   * receivers can distinguish it from a routine position update and raise a
   * loud alarm. One packet carries both the alarm and the coordinates.
   */
  async sendSOS(lat: number, lon: number): Promise<void> {
    const payload = new TextEncoder().encode(`\x00sos:${lat.toFixed(6)},${lon.toFixed(6)}`);

    await this._sendPacket({
      to: BROADCAST_ADDR,
      channel: 0,
      decoded: { portnum: PortNum.TEXT_MESSAGE_APP, payload },
      wantAck: false,
      hopLimit: SOS_HOP_LIMIT,
      priority: 120, // MeshPacket.Priority.MAX
    });
  }

  /**
   * Request an immediate position report from all crew members (crew ping).
   * Sends a TEXT_MESSAGE_APP packet with a special payload the app recognises
   * and responds to by sending its current GPS once.
   */
  async sendCrewPing(): Promise<void> {
    await this.sendMessage('\x00PING', BROADCAST_ADDR, 0);
  }

  /**
   * Node-swap identity handoff, phase 1: broadcasts that THIS node is
   * retiring, tagged with a token. Must be sent from the OLD node before it
   * disconnects — the packet's `from` field is set by this radio's own
   * hardware, so it can't be forged by another crew member who only holds
   * the shared channel key. See sendNodeClaim for phase 2.
   */
  async sendNodeRetiring(token: string): Promise<void> {
    await this.sendMessage(`\x00retire:${token}`, BROADCAST_ADDR, 0);
  }

  /**
   * Node-swap identity handoff, phase 2: broadcast from the NEW node once
   * connected, carrying the same token as the matching sendNodeRetiring call.
   * Receivers only merge identities when both halves of the handshake arrive.
   */
  async sendNodeClaim(token: string): Promise<void> {
    await this.sendMessage(`\x00claim:${token}`, BROADCAST_ADDR, 0);
  }

  /**
   * Set the node OLED screen to turn off after 10 seconds of inactivity.
   * Called once after connect. The firmware only disconnects BLE if the value
   * actually changed; once saved, subsequent calls are no-ops on the node.
   */
  async applyDisplaySettings(): Promise<void> {
    if (this._displaySettingsApplied) return;
    this._displaySettingsApplied = true;
    _prefs.set('displaySettingsApplied', true);

    const AdminMessage = this.root.lookupType('meshtastic.AdminMessage');
    const to = this.myNodeNum ?? 0xFFFFFFFF;

    const send = async (msg: Record<string, unknown>) => {
      const bytes = AdminMessage.encode(msg).finish();
      await this._sendPacket({
        to, channel: 0,
        decoded:  { portnum: PortNum.ADMIN_APP, payload: bytes },
        wantAck:  false,
        hopLimit: DEFAULT_HOP_LIMIT,
      });
    };

    await send({ beginEditSettings: true });
    await send({ setConfig: { display: { screenOnSecs: 10 } } });
    await send({ commitEditSettings: true });
  }

  /**
   * Set the node's owner name — standalone AdminMessage.setOwner, no
   * begin/commitEditSettings wrapper (that pattern is only for config changes
   * and reboots the node before setOwner is applied).
   */
  async setNodeName(longName: string, shortName: string, fallbackNodeNum?: number | null): Promise<void> {
    // this.myNodeNum can be 0 if a stale myInfo packet overwrote the real value
    // after connect. The caller can pass nodeStore.myNodeNum as a fallback.
    const to = this.myNodeNum || fallbackNodeNum || 0;
    console.log('[RaveNet:setNodeName] called', {
      longName,
      shortName,
      serviceMyNodeNum: this.myNodeNum,
      fallbackNodeNum,
      resolvedTo: to,
      deviceId: this.deviceId ?? '(none)',
    });

    if (!to) {
      console.error('[RaveNet:setNodeName] ABORT — myNodeNum is 0/null and no fallback');
      throw new Error('Not connected: myNodeNum unknown');
    }
    if (!this.deviceId) {
      console.error('[RaveNet:setNodeName] ABORT — no BLE device');
      throw new Error('Not connected: no BLE device');
    }

    const AdminMessage = this.root.lookupType('meshtastic.AdminMessage');
    const nodeId = `!${to.toString(16).padStart(8, '0')}`;
    const short  = shortName.slice(0, 4).toUpperCase();

    const msg = { setOwner: { id: nodeId, longName, shortName: short } };
    console.log('[RaveNet:setNodeName] AdminMessage payload:', JSON.stringify(msg));

    const bytes = AdminMessage.encode(msg).finish();
    console.log('[RaveNet:setNodeName] encoded bytes (hex):', Array.from(bytes).map(b => b.toString(16).padStart(2, '0')).join(''));

    await this._sendPacket({
      to,
      channel:  0,
      decoded:  { portnum: PortNum.ADMIN_APP, payload: bytes },
      wantAck:  true,
      hopLimit: DEFAULT_HOP_LIMIT,
    });
    console.log('[RaveNet:setNodeName] packet sent — watch for NODEINFO broadcast on node');
  }

  /**
   * Turn the node OLED on (no timeout) or off (10-second timeout).
   * commitEditSettings causes the node to reboot — BLE will reconnect automatically.
   */
  async setScreenEnabled(on: boolean, fallbackNodeNum?: number | null): Promise<void> {
    const to = this.myNodeNum || fallbackNodeNum || 0;
    console.log('[RaveNet:setScreenEnabled] called', {
      on,
      serviceMyNodeNum: this.myNodeNum,
      fallbackNodeNum,
      resolvedTo: to,
      deviceId: this.deviceId ?? '(none)',
    });

    if (!to) {
      console.error('[RaveNet:setScreenEnabled] ABORT — myNodeNum is 0/null and no fallback');
      throw new Error('Not connected: myNodeNum unknown');
    }
    if (!this.deviceId) {
      console.error('[RaveNet:setScreenEnabled] ABORT — no BLE device');
      throw new Error('Not connected: no BLE device');
    }

    const AdminMessage = this.root.lookupType('meshtastic.AdminMessage');
    const screenOnSecs = on ? 0 : 10;
    console.log('[RaveNet:setScreenEnabled] sending display config', { screenOnSecs });

    const send = async (label: string, msg: Record<string, unknown>) => {
      const bytes = AdminMessage.encode(msg).finish();
      console.log('[RaveNet:setScreenEnabled]', label, Array.from(bytes).map(b => b.toString(16).padStart(2, '0')).join(''));
      await this._sendPacket({
        to, channel: 0,
        decoded:  { portnum: PortNum.ADMIN_APP, payload: bytes },
        wantAck:  true,
        hopLimit: DEFAULT_HOP_LIMIT,
      });
    };

    await send('beginEditSettings', { beginEditSettings: true });
    await send('setConfig.display', { setConfig: { display: { screenOnSecs } } });
    await send('commitEditSettings', { commitEditSettings: true });
    console.log('[RaveNet:setScreenEnabled] all 3 packets sent — node will reboot and reconnect');
  }

  /** Broadcast our display name to all crew so they see it instead of node ID. */
  async sendNodeInfo(longName: string, shortName: string): Promise<void> {
    const User      = this.root.lookupType('meshtastic.User');
    const userBytes = User.encode({
      id:        this.myNodeNum ? `!${this.myNodeNum.toString(16).padStart(8, '0')}` : '',
      longName,
      shortName: shortName.slice(0, 4),
    }).finish();

    await this._sendPacket({
      to:       BROADCAST_ADDR,
      channel:  0,
      decoded:  { portnum: PortNum.NODEINFO_APP, payload: userBytes },
      wantAck:  false,
      hopLimit: DEFAULT_HOP_LIMIT,
    });
  }

  /** True once we have an established BLE connection and have received myInfo. */
  get isConnected(): boolean {
    return this.device !== null && this.myNodeNum !== null;
  }

  get nodeNum(): number | null {
    return this.myNodeNum;
  }

  // ── Internal: connection lifecycle ─────────────────────────────────────────

  lastError: string | null = null;

  private async _connect(deviceId: string): Promise<void> {
    if (this._isConnecting) return;
    this._isConnecting = true;
    const myGeneration = this._connectGeneration;
    // True once this attempt has been superseded (a newer connect/scan
    // started) — checked at each await point so a stale attempt drops its
    // half-open GATT connection instead of continuing to fight for the radio.
    const isStale = () => myGeneration !== this._connectGeneration;

    this._emitConnection('connecting');
    try {
      await this._waitForBleReady();
      if (isStale()) return;

      // Cancel any existing GATT connection to this device before opening a new
      // one. Use cancelDeviceConnection (not devices()[0].cancelConnection) to
      // avoid corrupting ble-plx's internal device cache.
      try { await this.ble.cancelDeviceConnection(deviceId); } catch { /* not connected, fine */ }

      // Give Android BLE stack time to fully release the previous connection.
      await new Promise(r => setTimeout(r, 1000));
      if (isStale()) return;

      this.device = await this.ble.connectToDevice(deviceId, { autoConnect: false });

      if (isStale()) {
        // Superseded while connectToDevice was in flight — drop this
        // connection rather than configuring it alongside a newer attempt.
        try { await this.device.cancelConnection(); } catch { /* ignore */ }
        this.device = null;
        return;
      }

      // After connectToDevice, use the ID that ble-plx assigned to this
      // connection as the canonical identifier for every subsequent call.
      // The scanned deviceId and the internal ID can differ in case on Android,
      // which causes all service/characteristic lookups to silently fail.
      const cid = this.device.id;
      this.deviceId = cid;

      try { await this.device.requestMTU(512); } catch { /* use default MTU */ }

      await this.ble.discoverAllServicesAndCharacteristicsForDevice(cid);

      // Android's onServicesDiscovered fires before the GATT cache is fully
      // readable — wait long enough for all characteristics to be accessible.
      await new Promise(r => setTimeout(r, 1000));

      // Find the Meshtastic service by stable prefix — the last UUID bytes differ
      // across firmware versions.
      const services = await this.ble.servicesForDevice(cid);
      const meshService = services.find(
        s => s.uuid.toLowerCase().startsWith(MESH_SERVICE_PREFIX),
      );
      if (!meshService) {
        throw new Error(
          `Meshtastic GATT service not found on ${cid}. ` +
          `Device has: ${services.map(s => s.uuid).join(', ') || '(none)'}`,
        );
      }
      this.meshSvc = meshService.uuid;
      console.log('[RaveNet] connected to node, service:', this.meshSvc);

      if (isStale()) {
        try { await this.device.cancelConnection(); } catch { /* ignore */ }
        this.device = null;
        return;
      }

      // Subscribe to FROMNUM notifications. The CCCD descriptor write is async
      // on Android — retry up to 3× with increasing delays if the first attempt
      // reports "not found" (GATT cache not yet ready after service discovery).
      this.fromNumSubscription?.remove();
      await this._subscribeFromNum(cid, 0);

      // Drain any packets queued in FROMRADIO before we send wantConfig
      // (official SDK pattern — clears stale state from a prior session).
      await this._drainFromRadio();

      // Remove any previous disconnect listener before registering a new one.
      // Without this, each reconnect adds another listener and they all fire
      // simultaneously on the next drop, triggering multiple reconnect timers.
      this.disconnectSubscription?.remove();
      this.disconnectSubscription = this.ble.onDeviceDisconnected(cid, (_error, _dev) => {
        this.device = null;
        this._stopPollTimer();
        this._emitConnection('disconnected');
        this._scheduleReconnect();
      });

      this.lastError = null;
      this._emitConnection('connected');
      this.reconnectAttempts = 0;

      // Periodic safety-net poll: Android BLE notifications are unreliable for
      // packets that arrive via LoRa after the initial config dump. If a FROMNUM
      // notification is missed the app would never see incoming messages or
      // positions. Poll every 3 s to catch anything the notification missed.
      this._startPollTimer();

      await this._sendWantConfig();
    } catch (err) {
      this._stopPollTimer();
      this.lastError = err instanceof Error ? err.message : String(err);
      console.error('[RaveNet] connect failed:', this.lastError);
      this._emitConnection('error');
      this._scheduleReconnect();
    } finally {
      this._isConnecting = false;
    }
  }

  private _scheduleReconnect(): void {
    if (!this.deviceId) return;
    if (this.reconnectAttempts >= MAX_RECONNECT_ATTEMPTS) {
      this._emitConnection('error');
      return;
    }
    this.reconnectAttempts++;
    this._clearReconnectTimer();
    const delay = RECONNECT_DELAY_MS * Math.min(this.reconnectAttempts, 5);
    const myGeneration = this._connectGeneration;
    this.reconnectTimer = setTimeout(() => {
      // A manual scan/connect (stopReconnecting) may have fired since this
      // was scheduled — don't contend with it for the radio.
      if (myGeneration !== this._connectGeneration) return;
      this._connect(this.deviceId!);
    }, delay);
  }

  private _clearReconnectTimer(): void {
    if (this.reconnectTimer !== null) {
      clearTimeout(this.reconnectTimer);
      this.reconnectTimer = null;
    }
  }

  private async _subscribeFromNum(cid: string, attempt: number): Promise<void> {
    // Android GATT cache can take several seconds to be fully readable after
    // service discovery — use generous delays, especially on retry.
    const delays = [600, 1500, 2500];
    await new Promise(r => setTimeout(r, delays[attempt] ?? 600));
    this.fromNumSubscription?.remove();
    this.fromNumSubscription = this.ble.monitorCharacteristicForDevice(
      cid,
      this.meshSvc,
      FROMNUM_UUID,
      (error, _char) => {
        if (error) {
          if (attempt < 2 && this.deviceId === cid) {
            console.log(`[RaveNet] FROMNUM retry ${attempt + 1}:`, error.message);
            this._subscribeFromNum(cid, attempt + 1).catch(() => {});
          } else {
            console.log('[RaveNet] FROMNUM unavailable — poll-only mode:', error.message);
          }
          return;
        }
        this._drainFromRadio().catch(e => console.error('[RaveNet] drain error:', e));
      },
    );
  }

  private _startPollTimer(): void {
    this._stopPollTimer();
    this._pollTimer = setInterval(() => {
      this._drainFromRadio().catch(() => {});
    }, 3000);
  }

  private _stopPollTimer(): void {
    if (this._pollTimer !== null) {
      clearInterval(this._pollTimer);
      this._pollTimer = null;
    }
  }

  private _waitForBleReady(): Promise<void> {
    return new Promise(resolve => {
      this.ble.state().then(state => {
        if (state === State.PoweredOn) { resolve(); return; }
        const sub = this.ble.onStateChange(s => {
          if (s === State.PoweredOn) { sub.remove(); resolve(); }
        }, true);
      });
    });
  }

  // ── Internal: packet I/O ───────────────────────────────────────────────────

  private async _sendWantConfig(): Promise<void> {
    const configId = Math.floor(Math.random() * 0xFFFFFFFF);
    const bytes = this.ToRadio.encode({ wantConfigId: configId }).finish();
    await this._writeToRadio(bytes);
  }

  private async _sendPacket(fields: {
    to: number;
    channel: number;
    decoded: { portnum: number; payload: Uint8Array; wantResponse?: boolean };
    wantAck: boolean;
    hopLimit: number;
    priority?: number;
  }): Promise<number> {
    if (!this.deviceId) throw new Error('Not connected');

    this.packetCounter = (this.packetCounter + 1) & 0xFFFFFFFF;
    const id = this.packetCounter;
    const decodedMsg: Record<string, unknown> = {
      portnum: fields.decoded.portnum,
      payload: fields.decoded.payload,
    };
    if (fields.decoded.wantResponse) decodedMsg.wantResponse = true;
    const packet = {
      from:     0,  // let firmware fill in its own node num (matches official SDK)
      to:       fields.to,
      channel:  fields.channel,
      decoded:  decodedMsg,
      id,
      hopLimit: fields.hopLimit,
      wantAck:  fields.wantAck,
      ...(fields.priority !== undefined ? { priority: fields.priority } : {}),
    };

    const bytes = this.ToRadio.encode({ packet }).finish();
    await this._writeToRadio(bytes);
    this.emit('packetSent', { to: fields.to });
    return id;
  }

  /**
   * Runs a single GATT read/write through the shared serial queue. Android's
   * BLE stack cannot reliably handle a write and a read racing on the same
   * connection — it silently corrupts one of them or, worse, fails outright
   * and can bring down the whole native module. Every characteristic
   * operation on the node connection must funnel through here.
   */
  private _enqueueGatt<T>(op: () => Promise<T>): Promise<T> {
    const run = this._gattQueue.then(op, op);
    // Swallow so one failed operation doesn't permanently poison the queue
    // for everything queued after it.
    this._gattQueue = run.then(() => undefined, () => undefined);
    return run;
  }

  private async _writeToRadio(bytes: Uint8Array): Promise<void> {
    if (!this.deviceId || !this.device) throw new Error('Not connected');
    console.log(`[RaveNet] → TORADIO ${bytes.length}B`);
    const b64 = uint8ToBase64(bytes);
    const deviceId = this.deviceId;
    await this._enqueueGatt(() =>
      this.ble.writeCharacteristicWithResponseForDevice(
        deviceId,
        this.meshSvc,
        TORADIO_UUID,
        b64,
      ),
    );
  }

  private async _drainFromRadio(): Promise<void> {
    if (!this.deviceId) return;
    // Drain lock — prevents concurrent reads which would interleave packets.
    if (this._isDraining) return;
    this._isDraining = true;

    try {
      for (let i = 0; i < 100; i++) {
        let char: Characteristic | null;
        const deviceId = this.deviceId;
        try {
          char = await this._enqueueGatt(() =>
            this.ble.readCharacteristicForDevice(
              deviceId,
              this.meshSvc,
              FROMRADIO_UUID,
            ),
          );
        } catch (err) {
          const bleErr = err as BleError;
          if (bleErr?.errorCode === 205) break; // characteristic empty
          console.warn('[RaveNet] FROMRADIO read error:', (err as Error)?.message);
          break;
        }

        if (!char?.value) break;
        const bytes = base64ToUint8(char.value);
        if (bytes.length === 0) break;

        // hex dump intentionally omitted — too noisy during config dump
        this._parseFromRadio(bytes);
      }
    } finally {
      this._isDraining = false;
    }
  }

  // Try to decode a FromRadio proto, automatically stripping any leading header
  // that newer Meshtastic firmware versions prepend to BLE FROMRADIO reads.
  // We try several offsets and use the first that yields a known variant.
  // offset=0 decode without a known variant is saved as a last-resort fallback —
  // we must NOT return it immediately because a later offset may give a proper decode.
  private _tryDecodeFromRadio(bytes: Uint8Array): (protobuf.Message & Record<string, unknown>) | null {
    const KNOWN_VARIANTS = new Set(['packet', 'myInfo', 'nodeInfo', 'configCompleteId', 'logRecord']);
    let zeroFallback: (protobuf.Message & Record<string, unknown>) | null = null;
    for (const offset of [0, 2, 4, 6, 8]) {
      if (offset >= bytes.length) continue;
      const slice = offset === 0 ? bytes : bytes.slice(offset);
      try {
        const msg = this.FromRadio.decode(slice) as protobuf.Message & Record<string, unknown>;
        const which = (msg as Record<string, unknown>).payloadVariant as string | undefined;
        if (which && KNOWN_VARIANTS.has(which)) {
          if (offset > 0) console.log(`[RaveNet] FromRadio header detected — stripped ${offset}B prefix`);
          return msg;
        }
        if (offset === 0 && zeroFallback === null) zeroFallback = msg;
      } catch (e) {
        if (offset === 0) console.warn('[RaveNet] FromRadio protobuf decode threw:', (e as Error)?.message);
      }
    }
    return zeroFallback;
  }

  private _parseFromRadio(bytes: Uint8Array): void {
    const msg = this._tryDecodeFromRadio(bytes);
    if (!msg) {
      // Protobufjs failed — try hand-rolled parser. This handles DMs that carry
      // extra PKI fields (publicKey, pkiEncrypted) which can confuse protobufjs.
      const packet = this._fallbackParseFRPacket(bytes);
      if (packet) {
        console.log('[RaveNet] FromRadio fallback decode succeeded');
        this.emit('packet', packet);
        try { this._routePacket(packet); } catch (e) { console.error('[RaveNet] _routePacket threw (fallback):', e); }
        return;
      }
      const hex = Array.from(bytes.slice(0, 20)).map(b => b.toString(16).padStart(2, '0')).join(' ');
      console.log('[RaveNet] FromRadio decode skipped (unknown/PKI fields). First 20B:', hex);
      return;
    }

    const which = (msg as Record<string, unknown>).payloadVariant as string | undefined;

    if (which === 'myInfo') {
      const info = msg.myInfo as Record<string, unknown>;
      const num  = (info?.myNodeNum as number) || 0;
      console.log('[RaveNet] myInfo received', { num, prev: this.myNodeNum });
      if (num) {
        this.myNodeNum = num;
        this.emit('myInfo', num);
      } else {
        // Firmware sent myNodeNum=0 (unset uint32 default). Don't overwrite a
        // previously valid node num — this happens on reconnect config dumps.
        console.warn('[RaveNet] myInfo: myNodeNum=0, ignoring (keeping prev=', this.myNodeNum, ')');
      }
      return;
    }

    if (which === 'nodeInfo') {
      const ni = msg.nodeInfo as Record<string, unknown>;
      const user = ni?.user as Record<string, unknown> | undefined;
      const pos  = ni?.position as Record<string, unknown> | undefined;
      const dm   = ni?.deviceMetrics as Record<string, unknown> | undefined;
      const rawBat = dm?.batteryLevel as number | undefined;
      const parsed: ParsedNodeInfo = {
        num:       (ni?.num as number) ?? 0,
        longName:  (user?.longName as string) ?? '',
        shortName: (user?.shortName as string) ?? '',
        lat:       pos?.latitudeI  ? (pos.latitudeI  as number) / 1e7 : undefined,
        lon:       pos?.longitudeI ? (pos.longitudeI as number) / 1e7 : undefined,
        snr:       ni?.snr as number | undefined,
        lastHeard: ni?.lastHeard as number | undefined,
        nodeBatteryPct: rawBat != null ? Math.min(100, rawBat) : undefined,
      };
      this.emit('nodeInfo', parsed);
      return;
    }

    if (which === 'packet') {
      const packet = msg.packet as Record<string, unknown>;
      this.emit('packet', packet);
      try {
        this._routePacket(packet);
      } catch (e) {
        console.error('[RaveNet] _routePacket threw:', e);
      }
      return;
    }

    // configCompleteId, logRecord, heartbeat, queueStatus, etc. — expected after
    // config dump but contain nothing actionable for this app; silently discard.
  }

  private _routePacket(packet: Record<string, unknown>): void {
    const decoded = packet.decoded as Record<string, unknown> | undefined;
    if (!decoded) {
      const from = (packet.from as number) ?? 0;
      // from=0 with no payload = empty node-database slot sent during config dump; skip silently.
      if (from === 0) return;
      // Non-zero from with no decoded = encrypted packet we can't read (channel key mismatch).
      console.log(`[RaveNet] encrypted packet from=0x${from.toString(16).toUpperCase().padStart(8,'0')} — channel key mismatch?`);
      return;
    }

    const portnum = decoded.portnum as number;
    const payload = decoded.payload as Uint8Array | undefined;

    switch (portnum) {
      case PortNum.TEXT_MESSAGE_APP: {
        if (!payload) break;
        // TextDecoder is absent on some Hermes builds — use a manual UTF-8 decoder.
        const text = decodeUtf8(payload as ArrayLike<number>);
        console.log('[RaveNet] TEXT raw:', JSON.stringify(text), 'id=', packet.id, 'to=', packet.to);
        const hopStart = (packet.hopStart as number) ?? 0;
        const hopLimit = (packet.hopLimit as number) ?? 0;
        const parsed: ParsedMessage = {
          from:     (packet.from as number) ?? 0,
          to:       (packet.to as number) ?? BROADCAST_ADDR,
          channel:  (packet.channel as number) ?? 0,
          text,
          id:       (packet.id as number) ?? 0,
          rxTime:   (packet.rxTime as number) ?? Math.floor(Date.now() / 1000),
          wantAck:  (packet.wantAck as boolean) ?? false,
          hopsUsed: Math.max(0, hopStart - hopLimit),
        };
        this.emit('message', parsed);
        break;
      }

      case PortNum.POSITION_APP: {
        if (!payload) break;
        let pos: protobuf.Message & Record<string, unknown>;
        try {
          pos = this.Position.decode(payload) as protobuf.Message & Record<string, unknown>;
        } catch (e) {
          console.warn('[RaveNet] POSITION_APP decode failed:', (e as Error)?.message, 'payload len:', payload.length);
          break;
        }
        const parsed: ParsedPosition = {
          nodeNum:  (packet.from as number) ?? 0,
          lat:      ((pos.latitudeI  as number) ?? 0) / 1e7,
          lon:      ((pos.longitudeI as number) ?? 0) / 1e7,
          altitude: (pos.altitude as number) ?? 0,
          time:     (pos.time as number) ?? 0,
        };
        console.log('[RaveNet] POSITION_APP from', parsed.nodeNum.toString(16), 'lat', parsed.lat, 'lon', parsed.lon);
        console.log('[RaveNet] POSITION_APP emitting to App.tsx');
        this.emit('position', parsed);
        break;
      }

      case PortNum.NODEINFO_APP: {
        if (!payload) break;
        let user: protobuf.Message & Record<string, unknown>;
        try {
          const UserType = this.root.lookupType('meshtastic.User');
          user = UserType.decode(payload) as protobuf.Message & Record<string, unknown>;
        } catch { break; }
        const nodeInfoParsed: ParsedNodeInfo = {
          num:       (packet.from as number) ?? 0,
          longName:  (user.longName  as string) ?? '',
          shortName: (user.shortName as string) ?? '',
        };
        this.emit('nodeInfo', nodeInfoParsed);
        break;
      }

      case PortNum.ROUTING_APP: {
        // requestId (field 6 in Data) is the ID of the original packet being ACKed.
        // Don't use replyId — protobufjs returns 0 (not undefined) for unset uint32
        // fields, so `replyId ?? requestId` would always evaluate to 0.
        const requestId = (decoded.requestId as number) ?? 0;

        // errorReason lives inside the Routing proto bytes in payload, not on Data.
        // For a success ACK, errorReason = NONE = 0 (proto3 default) so the firmware
        // omits the field entirely — payload is absent (undefined) or empty. Treat
        // absent/empty payload as success; only decode when bytes are actually present.
        let success = true;
        if (payload && payload.length > 0) {
          try {
            const RoutingType = this.root.lookupType('meshtastic.Routing');
            const routingMsg = RoutingType.decode(payload) as protobuf.Message & Record<string, unknown>;
            const errorReason = routingMsg.errorReason as number | undefined;
            success = !errorReason || errorReason === 0;
          } catch { /* malformed routing payload — treat as success */ }
        }

        const ackHopStart = (packet.hopStart as number) ?? 0;
        const ackHopLimit = (packet.hopLimit as number) ?? 0;
        this.emit('ack', { requestId, from: (packet.from as number) ?? 0, success, hopsUsed: Math.max(0, ackHopStart - ackHopLimit) });
        break;
      }

      case PortNum.TELEMETRY_APP: {
        // Node battery arrives here — the local node reports its own device
        // metrics over BLE (no LoRa airtime). Remote-node telemetry broadcasts
        // stay disabled; remote battery syncs via message metadata instead.
        if (!payload) break;
        let tel: protobuf.Message & Record<string, unknown>;
        try {
          const TelemetryType = this.root.lookupType('meshtastic.Telemetry');
          tel = TelemetryType.decode(payload) as protobuf.Message & Record<string, unknown>;
        } catch { break; }
        const metrics = tel.deviceMetrics as Record<string, unknown> | undefined;
        const rawLevel = metrics?.batteryLevel as number | undefined;
        if (rawLevel == null) break;
        this.emit('deviceMetrics', {
          nodeNum:      (packet.from as number) || (this.myNodeNum ?? 0),
          batteryLevel: Math.min(100, rawLevel),
        });
        break;
      }
    }
  }

  // ── Fallback hand-rolled proto3 decoders ────────────────────────────────────
  // Used when protobufjs throws on packets that contain fields unknown to the
  // schema (e.g. Meshtastic 2.5+ PKI fields on DMs). Extracts only what
  // _routePacket needs. Safe against any unknown wire type — just stops parsing.

  private _fallbackParseFRPacket(frBytes: Uint8Array): Record<string, unknown> | null {
    // FromRadio field 2 (packet): tag 0x12, then varint length, then MeshPacket bytes.
    if (frBytes.length < 3 || frBytes[0] !== 0x12) return null;
    let p = 1;
    let pktLen = 0, shift = 0;
    while (p < frBytes.length) {
      const b = frBytes[p++];
      pktLen |= (b & 0x7f) << shift;
      if (!(b & 0x80)) break;
      shift += 7;
    }
    if (pktLen <= 0 || p + pktLen > frBytes.length) return null;
    return this._fallbackParseMeshPacket(frBytes.slice(p, p + pktLen));
  }

  private _fallbackParseMeshPacket(bytes: Uint8Array): Record<string, unknown> | null {
    const out: Record<string, unknown> = {};
    let p = 0;
    const varint = (): number => {
      let v = 0, s = 0;
      while (p < bytes.length) {
        const b = bytes[p++];
        if (s < 32) v |= (b & 0x7f) << s;
        if (!(b & 0x80)) break;
        s += 7;
      }
      return v >>> 0;
    };
    const fixed32 = (): number => {
      if (p + 4 > bytes.length) { p = bytes.length; return 0; }
      const v = (bytes[p] | bytes[p+1]<<8 | bytes[p+2]<<16 | bytes[p+3]<<24) >>> 0;
      p += 4; return v;
    };
    try {
      while (p < bytes.length) {
        const tag   = varint();
        const field = tag >>> 3;
        const wire  = tag & 7;
        if (wire === 0) {
          const v = varint();
          if (field === 3)  out.channel  = v;
          if (field === 10) out.hopLimit = v;
          if (field === 11) out.wantAck  = !!v;
          if (field === 12) out.priority = v;
        } else if (wire === 1) { p += 8; }
        else if (wire === 2) {
          const len = varint(), s = p; p += len;
          if (field === 4) { out.decoded = this._fallbackParseData(bytes.slice(s, p)); out.payloadVariant = 'decoded'; }
          else if (field === 5 && !out.payloadVariant) { out.encrypted = bytes.slice(s, p); out.payloadVariant = 'encrypted'; }
        } else if (wire === 5) {
          const v = fixed32();
          if (field === 1) out.from   = v;
          if (field === 2) out.to     = v;
          if (field === 6) out.id     = v;
          if (field === 7) out.rxTime = v;
        } else { break; }
      }
    } catch { /* partial parse is fine */ }
    return (out.from !== undefined || out.decoded !== undefined) ? out : null;
  }

  private _fallbackParseData(bytes: Uint8Array): Record<string, unknown> {
    const out: Record<string, unknown> = {};
    let p = 0;
    const varint = (): number => {
      let v = 0, s = 0;
      while (p < bytes.length) {
        const b = bytes[p++];
        if (s < 32) v |= (b & 0x7f) << s;
        if (!(b & 0x80)) break;
        s += 7;
      }
      return v >>> 0;
    };
    try {
      while (p < bytes.length) {
        const tag   = varint();
        const field = tag >>> 3;
        const wire  = tag & 7;
        if (wire === 0) {
          const v = varint();
          if (field === 1) out.portnum      = v;
          if (field === 3) out.wantResponse = !!v;
          if (field === 8) out.emoji        = v;
        } else if (wire === 1) { p += 8; }
        else if (wire === 2) {
          const len = varint(), s = p; p += len;
          if (field === 2) out.payload = bytes.slice(s, p);
        } else if (wire === 5) {
          const v = (bytes[p] | bytes[p+1]<<8 | bytes[p+2]<<16 | bytes[p+3]<<24) >>> 0;
          p += 4;
          if (field === 4) out.dest      = v;
          if (field === 5) out.source    = v;
          if (field === 6) out.requestId = v;
          if (field === 7) out.replyId   = v;
        } else { break; }
      }
    } catch { /* partial parse */ }
    return out;
  }

  private _emitConnection(state: ConnectionState): void {
    this.emit('connectionChange', state);
  }

  // ── Typed event emitter overloads ──────────────────────────────────────────

  on(event: 'connectionChange', listener: (state: ConnectionState) => void): this;
  on(event: 'message',          listener: (msg: ParsedMessage) => void): this;
  on(event: 'position',         listener: (pos: ParsedPosition) => void): this;
  on(event: 'nodeInfo',         listener: (info: ParsedNodeInfo) => void): this;
  on(event: 'myInfo',           listener: (nodeNum: number) => void): this;
  on(event: 'ack',              listener: (ack: ParsedAck) => void): this;
  on(event: 'packet',           listener: (raw: Record<string, unknown>) => void): this;
  on(event: 'packetSent',       listener: (info: { to: number }) => void): this;
  on(event: 'deviceMetrics',    listener: (metrics: ParsedDeviceMetrics) => void): this;
  // eslint-disable-next-line @typescript-eslint/no-explicit-any
  on(event: string, listener: (...args: any[]) => void): this {
    return super.on(event, listener);
  }

  // eslint-disable-next-line @typescript-eslint/no-explicit-any
  off(event: string, listener: (...args: any[]) => void): this {
    return super.off(event, listener);
  }
}

export const meshtasticService = new MeshtasticService();
