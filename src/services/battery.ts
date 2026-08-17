import DeviceInfo from 'react-native-device-info';

/** Read battery percentage (0–100) from the phone at the moment of the call. */
export async function readBatteryPct(): Promise<number> {
  const level = await DeviceInfo.getBatteryLevel();
  if (level < 0) return 100;
  return Math.round(level * 100);
}

// ── Message metadata encoding ─────────────────────────────────────────────────
// Outgoing messages carry null-byte-delimited metadata after the user text:
//   "<text>\x00bat:72\x00nbat:85\x00name:Jake\x00color:#A855F7\x00st:at the rail"
// Receivers strip these suffixes for display and parse values separately.
//   bat   = phone battery %          nbat = node battery %
//   name  = sender display name      color = map dot hex color
//   st    = custom status (max 20 chars)

export interface MessageMeta {
  text: string;
  batteryPct?: number;     // phone battery
  nodeBatteryPct?: number; // Meshtastic node battery
  displayName?: string;
  color?: string;
  status?: string;         // custom status text
  alert?: boolean;         // high-priority broadcast (below SOS)
  alertLat?: number;       // map point the alert marks
  alertLon?: number;
}

export interface OutgoingMeta {
  batteryPct: number;
  nodeBatteryPct?: number;
  name?: string;
  color?: string;
  status?: string;
  alert?: boolean;
  alertLat?: number;
  alertLon?: number;
}

/** Append metadata fields to a message payload. */
export function appendMessageMeta(text: string, meta: OutgoingMeta): string {
  let out = `${text}\x00bat:${meta.batteryPct}`;
  if (meta.nodeBatteryPct != null) out += `\x00nbat:${meta.nodeBatteryPct}`;
  if (meta.name)   out += `\x00name:${meta.name}`;
  if (meta.color)  out += `\x00color:${meta.color}`;
  if (meta.status) out += `\x00st:${meta.status}`;
  if (meta.alert)  out += '\x00al:1';
  if (meta.alertLat != null && meta.alertLon != null) {
    out += `\x00aloc:${meta.alertLat.toFixed(6)},${meta.alertLon.toFixed(6)}`;
  }
  return out;
}

/** Parse metadata from a received message. Order-independent. */
export function parseMessageMeta(raw: string): MessageMeta {
  const nullIdx = raw.indexOf('\x00');
  if (nullIdx === -1) return { text: raw };

  const meta: MessageMeta = { text: raw.slice(0, nullIdx) };
  const fields = raw.slice(nullIdx + 1).split('\x00');

  for (const field of fields) {
    const sep = field.indexOf(':');
    if (sep === -1) continue;
    const key   = field.slice(0, sep);
    const value = field.slice(sep + 1);
    switch (key) {
      case 'bat': {
        const pct = parseInt(value, 10);
        if (Number.isFinite(pct)) meta.batteryPct = pct;
        break;
      }
      case 'nbat': {
        const pct = parseInt(value, 10);
        if (Number.isFinite(pct)) meta.nodeBatteryPct = pct;
        break;
      }
      case 'name':  if (value) meta.displayName = value; break;
      case 'color': if (value) meta.color = value; break;
      case 'st':    meta.status = value; break; // empty string = cleared status
      case 'al':    meta.alert = value === '1'; break;
      case 'aloc': {
        const [latStr, lonStr] = value.split(',');
        const lat = parseFloat(latStr);
        const lon = parseFloat(lonStr);
        if (Number.isFinite(lat) && Number.isFinite(lon)) {
          meta.alertLat = lat;
          meta.alertLon = lon;
        }
        break;
      }
    }
  }
  return meta;
}
