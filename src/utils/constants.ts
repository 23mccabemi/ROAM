export const DEADZONE_METERS = 6;
export const POLL_INTERVAL_MS = 30_000;

// Power Saver profile — for multi-day use (camping, disaster recovery) where
// phone battery matters more than location freshness.
export const SAVER_POLL_INTERVAL_MS = 180_000; // 3 min between GPS polls
export const SAVER_DEADZONE_METERS  = 25;      // only transmit on real movement
export const RECONNECT_DELAY_MS = 3_000;
export const MAX_RECONNECT_ATTEMPTS = 10;

// Meshtastic BLE service / characteristic UUIDs
export const MESH_SERVICE_UUID     = '6ba1b218-15a8-461f-9fa8-5d77cd7b32a2';
export const TORADIO_UUID          = 'f75c76d2-129e-4dad-a1dd-7866124401e7';
export const FROMRADIO_UUID        = '2c55e69e-4993-11ed-b878-0242ac120002';
export const FROMNUM_UUID          = 'ed9da18c-a800-4f66-a670-aa7547edcdd3';

// Meshtastic port numbers (from portnums.proto)
// NOTE: ADMIN_APP is 6 in the official protocol — it was previously (incorrectly)
// set to 67, which is TELEMETRY_APP. Admin packets sent on 67 were silently
// ignored by the firmware's admin module.
export const PortNum = {
  UNKNOWN_APP:         0,
  TEXT_MESSAGE_APP:    1,
  REMOTE_HARDWARE_APP: 2,
  POSITION_APP:        3,
  NODEINFO_APP:        4,
  ROUTING_APP:         5,
  ADMIN_APP:           6,
  TELEMETRY_APP:       67,
} as const;

// Meshtastic broadcast address
export const BROADCAST_ADDR = 0xFFFFFFFF;

// SOS priority / hop limit overrides
export const SOS_HOP_LIMIT = 7;
export const DEFAULT_HOP_LIMIT = 3;

// Custom status — free-form user text attached to the map dot (replaces the
// old preset quick-statuses). Kept short so it fits in packet metadata.
export const STATUS_MAX_LEN = 20;

// Map dot accent colors — each user picks one to personalise their crew dot
export const MAP_COLORS = [
  '#A855F7', // purple  (default)
  '#EC4899', // pink
  '#60A5FA', // blue
  '#34D399', // green
  '#FB923C', // orange
  '#F87171', // red
  '#FACC15', // yellow
  '#2DD4BF', // teal
  '#A3E635', // lime
  '#F472B6', // hot-pink
  '#818CF8', // indigo
  '#38BDF8', // sky
] as const;
