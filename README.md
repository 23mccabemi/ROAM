# ROAM (Radio over Adhoc Mesh)

**Off-grid communication and location sharing over a LoRa mesh — no cell service, no internet, no infrastructure.**

ROAM is a self-directed project exploring LoRa mesh networking, built on the [Meshtastic](https://meshtastic.org/) platform, as a communication layer that works without cellular service or internet access. Messages and GPS location data relay node to node across the mesh, so the network keeps working even when traditional infrastructure is down — or was never there in the first place.

<p align="center">
  <img width="320" alt="ROAM app — map view" src="https://github.com/user-attachments/assets/07b419c7-1732-4d37-94ed-be3e4d502a8a" />
  <img width="320" alt="ROAM app — chat view" src="https://github.com/user-attachments/assets/08d47409-cb5d-46a5-b09f-f4df79aa9b6a" />
</p>

---

## Contents

- [Current Status](#current-status)
- [Key Features](#key-features)
- [How It Works](#how-it-works)
- [Hardware](#hardware)
- [Firmware](#firmware)
- [The App](#the-app)
- [Building the App](#building-the-app)
- [Field Testing](#field-testing)
- [Lessons Learned](#lessons-learned)
- [Roadmap](#roadmap)

---

## Current Status

| Area | State |
| --- | --- |
| App layer | Working — encrypted messaging and location tracking, running on Meshtastic |
| Current hardware | Working — Heltec WiFi LoRa 32 V3 |
| Next hardware prototype | 3D model complete, physical build not yet started |
| Custom firmware | Not started — runs stock Meshtastic |

### End Goal

An infrastructure where anyone inside a designated off-grid area can communicate and have their location known — either by approved users inside the mesh, or by outside parties through an MQTT bridge.

---

## Key Features

- **Low cost** — built on affordable, off-the-shelf LoRa hardware. No proprietary radios, no subscription fees.
- **Encrypted by default** — AES-256 on all mesh traffic.
- **Multi-hop routing** — messages and location relay node to node with no central server or internet uplink.
- **Location sharing** — GPS position shared across the mesh for approved users, with a planned MQTT bridge for sharing status outside the mesh.
- **User friendly** — usable without a networking or RF background.

---

## How It Works

The phone does the expensive work (GPS, UI, storage, encryption keys); the node does nothing but move packets. This split is what keeps node battery life viable.

```
┌─────────────────────────┐
│  Phone                  │   GPS · map · chat UI · message history
│  (ROAM app)             │
└───────────┬─────────────┘
            │  Bluetooth LE (persistent connection)
┌───────────▼─────────────┐
│  LoRa node              │   915 MHz · AES-256 · multi-hop
│  (Heltec LoRa 32 V3)    │
└───────────┬─────────────┘
            │  LoRa radio
            ▼
   Other nodes in the mesh
            │
            ▼
   Bridge node → MQTT → Internet   (planned)
```

The node carries no GPS of its own — all location data originates from the phone.

---

## Hardware

### Current

- Heltec WiFi LoRa 32 V3
- 1000 mAh battery

<img width="360" alt="Current hardware — Heltec WiFi LoRa 32 V3" src="https://github.com/user-attachments/assets/082b9bf6-cb9b-45e9-b6cd-4c48c83e23aa" />

### Next Prototype

*3D model complete, build pending.*

- Seeed Xiao nRF52840
- Seeed Wio-SX1262
- 600 mAh battery

<img width="180" alt="Next prototype — Xiao nRF52840 + Wio-SX1262" src="https://github.com/user-attachments/assets/17141b37-b9f2-4618-a997-19cb2a1d3d2e" />

The move to the Xiao nRF52840 and Wio-SX1262 targets a smaller footprint and lower power draw while keeping cost per node low.

---

## Firmware

ROAM runs **stock Meshtastic firmware** plus the custom app — no custom firmware or forks yet.

### Node Setup

1. Flash stock Meshtastic firmware to the board using the [Meshtastic web flasher](https://flasher.meshtastic.org/) or CLI.
2. Configure the mesh channel name and set an AES-256 encryption key.
3. Pair the node with the ROAM app over Bluetooth.

---

## The App

A React Native app (Android and iOS) that strips Meshtastic down to what matters in the field: group chat, direct messages, and live location for your group. Everything non-essential is disabled to preserve node battery.

### Features

**Messaging**
- Group channels and direct messages, encrypted node to node
- Delivery tracking via Meshtastic ACKs, including per-node acknowledgement on group broadcasts
- Offline outbox — messages composed without a node connection queue and flush on reconnect
- Sender battery level attached to outgoing messages as metadata rather than as separate telemetry broadcasts

**Map and Location**
- Live group positions on a MapLibre map with offline tile caching, so it works with no cell service
- Phone GPS polled on an interval, with a **6-metre movement deadzone** — if you haven't moved, nothing transmits
- Group ping: one tap asks everyone to report their position once
- Custom status broadcasts and location-pinned alerts
- Hop-path visualisation showing how many relays a packet took

**Safety**
- SOS broadcast — priority-flooded packet with position and user ID, behind a confirmation dialog
- Loud notifications on receiving devices, bypassing mutes

**Power and Connectivity**
- Persistent BLE link with automatic reconnection
- Foreground service keeps the mesh link alive while the app is backgrounded
- Node display and periodic telemetry disabled from the app's settings screen

### Battery Discipline

Node battery is the primary hardware constraint, so the app is deliberately restrictive about what goes over the air. Only three packet types are transmitted:

1. **Position update** — only when movement exceeds the deadzone
2. **Chat message** — group or direct, with battery level piggybacked as metadata
3. **SOS broadcast** — user-initiated only

Device telemetry, neighbour info, environment sensors, position beacons, traceroute, and topology pings are all disabled.

### Tech Stack

| Concern | Choice |
| --- | --- |
| Framework | React Native 0.76 + TypeScript |
| Mesh transport | `react-native-ble-plx` + `protobufjs` (Meshtastic protobufs) |
| Maps | MapLibre, with offline tile caching |
| State | Zustand |
| Storage | MMKV |
| Navigation | React Navigation (bottom tabs) |
| Notifications | Notifee (incl. foreground service) |

### Project Structure

```
src/
├── screens/      Chat, Map, Settings, Onboarding, Profile
├── components/   MessageBubble, CrewSidebar, SOSButton, NodeStatusBar, …
├── services/     meshtastic (BLE + packets), location, battery,
│                 crypto, tiles, notifications, outbox
├── store/        Zustand stores: chat, crew, node, alerts, delivery, hops
├── hooks/        useHeading, useTabSwipe
└── utils/        haversine, constants, theme, colors, identity
```

---

## Building the App

**Prerequisites:** Node.js, JDK 17, Android SDK (Android Studio). For iOS: Xcode and CocoaPods.

```bash
npm install
```

**Android**

```bash
npm run android
# or, for a standalone build with the JS bundled in:
cd android && ./gradlew :app:installRelease
```

**iOS**

```bash
cd ios && pod install && cd ..
npm run ios
```

Release signing reads from `android/keystore.properties`, which is not committed. Create it locally with `storeFile`, `storePassword`, `keyAlias`, and `keyPassword` to produce release builds.

---

## Field Testing

Achieved an approximately **80 mile connection using two hops**, tested from an elevated location — showing the practical range of the mesh goes well beyond a single node's line of sight.

| Date | Distance | Hops | Conditions |
| --- | --- | --- | --- |
| — | ~80 mi | 2 | Elevated location |

---

## Lessons Learned

The current hardware was a good way to get familiar with Meshtastic and prototype the app, but its biggest flaw is **6–8 hour battery life**, driven by the computationally expensive ESP32 chip. That single constraint shapes most of the design decisions above — and motivates the move to the nRF52840.

---

## Roadmap

**Hardware**

- Build and test the Xiao nRF52840 + Wio-SX1262 prototype with the 600 mAh battery
- Design two new node types:
  - **Backbone node** — solar-powered, acts as the mesh backbone, receiving and forwarding packets for users in an area
  - **Bridge node** — internet-connected, bridges the LoRa mesh to the internet for communication beyond the local mesh

**Target architecture**

Personal nodes stay tiny and only send/receive their own packets — no forwarding of other users' traffic — to preserve battery, with GPS and UI offloaded to the user's phone. Those packets reach backbone nodes placed at the high points of an area, which flood between themselves until a packet reaches a bridge node. The bridge identifies the recipient by user ID and hands off to a server, which can reach people outside the mesh entirely — for example an SMS reading:

> *Jackson Gray has a message for you: "Hey, I am heading back to the base camp now." To view location and respond, download this app or click this link for a browser viewer.*

Getting there needs the hardware settled first, then proper software and firmware infrastructure to tie the system together in a comprehensive, user-friendly way.

---

## License

Released under the [MIT License](LICENSE).
