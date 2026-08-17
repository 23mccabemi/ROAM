# RaveNet — Project Context for Claude Code

## What This Is
RaveNet is a React Native mobile app (iOS + Android) built on top of the Meshtastic SDK.
It is a purpose-built festival communication tool that strips Meshtastic down to only what
matters at a rave: group chat, direct messages, and GPS tracking for your crew.
Everything non-essential is disabled to maximize battery life on the Meshtastic node.

---

## Hardware Context
- **Node:** Heltec LoRa 32 V3
  - No onboard GPS (phone GPS is used instead)
  - 1000mAh battery — node battery life is the #1 hardware constraint
  - OLED display: disabled via app toggle (all info shown in app only)
  - BLE: persistent connection maintained at all times
  - LoRa radio: 915MHz, LongFast preset, hop limit 3, AES-256 encryption
- **Phone:** provides GPS, runs the app, connects to node over BLE

---

## Core Principles
1. **Node battery is sacred.** Every feature decision must consider node power draw.
2. **No unnecessary transmissions.** If it doesn't need to go over the air, it doesn't.
3. **Simple UI.** This is used in dark crowded environments by people who may be impaired.
4. **Phone GPS only.** The node has no GPS. All location data originates from the phone.
5. **Persistent BLE.** Keep a stable BLE connection between phone and node at all times.

---

## Tech Stack
- **Framework:** React Native with TypeScript
- **Meshtastic integration:** Meshtastic JS/TS SDK (BLE transport)
- **Maps:** MapLibre with offline tile caching (no cell service at festivals)
- **Navigation:** React Navigation
- **State:** Zustand
- **Storage:** MMKV (fast local storage for messages, contacts, map tiles)

---

## Features to Build

### Chat
- Group channels (shared channel key set at onboarding)
- Direct messages (node-to-node encrypted)
- Message delivery indicators (ACK tracking via Meshtastic)
- Battery percentage appended to every outgoing message as metadata
  - Shown as a small indicator next to sender name, e.g. "Jake 🔋 72%"
  - Read from phone BatteryManager / UIDevice at send time — NOT periodic telemetry

### Location / Map
- Phone GPS polled every 30 seconds
- **20-foot (6 meter) deadzone filter:** only transmit a new GPS packet if the user
  has moved more than 6 meters from the last transmitted coordinate
  - Use haversine distance formula for the comparison
  - If stationary, zero transmissions — this is the biggest battery saver
- Crew member dots shown on MapLibre map with offline tiles
- **Crew ping:** one-tap button that sends a single request packet to the group,
  asking all members to respond with their current GPS once
- **Quick-status stamps:** pre-set one-tap statuses that attach to a user's map dot
  - Options: "At Main Stage" / "At Camp" / "Heading Back" / "Lost" / "Bar"
  - Sent as a tiny metadata field, not a full message

### Safety
- **SOS button:** one tap broadcasts a priority-flooded packet with GPS + user ID
  - Max hop count, bypasses all filters, goes immediately
  - Confirmation dialog before sending to prevent accidental triggers
  - All crew members receive a loud push notification

### Node Power Controls (settings screen)
- **OLED toggle:** disable/enable node display via Meshtastic admin packet
- **Node GPS disable:** always off (V3 has no GPS, keep setting locked off)
- All other Meshtastic telemetry disabled (see Disabled Features below)

---

## What Is Disabled on the Node
These Meshtastic features must be turned off and never re-enabled:

- Node telemetry broadcasts (device metrics)
- Neighbor info packets
- Environment sensor telemetry
- Position precision beacons
- Traceroute
- Network topology pings
- MQTT bridge
- Any periodic background transmissions not initiated by user action

Only three packet types should ever go over the air:
1. GPS coordinate update (only when >6m movement detected, max every 30s)
2. Chat message (group or DM), with battery% appended
3. SOS broadcast (user-initiated only)

---

## UI Guidelines
- **Night mode locked on by default** — dark background, high contrast text
- **Large tap targets** — minimum 48x48pt, bigger where possible
- **Minimal chrome** — two main views: Chat and Map, toggled by a bottom tab bar
- **No onboarding friction** — channel key shared via QR code scan at the start of the night
- Crew member list accessible from both views
- Font sizes large enough to read while moving

---

## GPS Deadzone Logic (critical — implement carefully)
```typescript
const DEADZONE_METERS = 6; // ~20 feet
const POLL_INTERVAL_MS = 30000; // 30 seconds

function haversineDistance(lat1: number, lon1: number, lat2: number, lon2: number): number {
  const R = 6371000; // Earth radius in meters
  const dLat = (lat2 - lat1) * Math.PI / 180;
  const dLon = (lon2 - lon1) * Math.PI / 180;
  const a =
    Math.sin(dLat / 2) ** 2 +
    Math.cos(lat1 * Math.PI / 180) *
    Math.cos(lat2 * Math.PI / 180) *
    Math.sin(dLon / 2) ** 2;
  return R * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
}

// Only transmit if distance from last sent position exceeds deadzone
function shouldTransmitLocation(current: Coords, lastSent: Coords): boolean {
  return haversineDistance(current.lat, current.lon, lastSent.lat, lastSent.lon) > DEADZONE_METERS;
}
```

---

## Project Structure (target)
```
ravenet/
├── CLAUDE.md                  ← this file
├── src/
│   ├── app/                   ← React Navigation root
│   ├── screens/
│   │   ├── ChatScreen.tsx
│   │   ├── MapScreen.tsx
│   │   └── SettingsScreen.tsx
│   ├── components/
│   │   ├── MessageBubble.tsx
│   │   ├── CrewDot.tsx
│   │   ├── SOSButton.tsx
│   │   └── QuickStatus.tsx
│   ├── services/
│   │   ├── meshtastic.ts      ← BLE connection + packet handling
│   │   ├── location.ts        ← GPS polling + deadzone filter
│   │   ├── battery.ts         ← battery% read at send time
│   │   └── crypto.ts          ← channel key management
│   ├── store/
│   │   ├── chatStore.ts       ← Zustand: messages, channels, DMs
│   │   ├── crewStore.ts       ← Zustand: crew members, positions, statuses
│   │   └── nodeStore.ts       ← Zustand: node connection state, settings
│   └── utils/
│       ├── haversine.ts       ← distance calculation
│       └── constants.ts       ← DEADZONE_METERS, POLL_INTERVAL, etc.
├── assets/
│   └── map-tiles/             ← cached offline MapLibre tiles
└── package.json
```

---

## Key Decisions Log
- TX power tuning: deferred, not a priority right now
- BLE connection: persistent (no sleep interval) to ensure location + messages stay live
- Node display: OLED off via app toggle — everything surfaced in the app UI
- Battery telemetry: attached to messages only, never broadcast independently
- Node GPS: permanently disabled (Heltec V3 has no GPS module)
- Map tiles: cached offline before the festival, no cell dependency

---

## What to Build First (priority order)
1. React Native project scaffold with TypeScript
2. Meshtastic BLE connection service (connect, maintain, reconnect on drop)
3. GPS location service with deadzone filter
4. Basic chat UI (group channel, send/receive messages)
5. Map screen with crew dots
6. Battery% on message send
7. SOS button
8. Quick-status stamps
9. Node settings screen (OLED toggle)
10. QR code channel key sharing
