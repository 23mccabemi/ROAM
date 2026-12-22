# ROAM (Radio over Adhoc Mesh)

**Messages, live locations and SOS for groups with no cell service.** ROAM is an Android app that talks to a small [Meshtastic](https://meshtastic.org/) LoRa radio over Bluetooth. Packets hop from radio to radio, so the group stays in touch with no towers and no internet. Made for hiking and hunting groups, field crews and festival crews.

## What it does

- **Map first.** Everyone's position on street, topo or satellite maps, with distance, direction and how old the position is.
- **Maps that work offline.** Save any area ahead of time.
- **Group chat and private messages.** Written offline, sent when the radio is back. The app says what the radio proved: sent, relayed, or delivered.
- **SOS.** Hold to send. Goes out with or without a GPS fix, repeats until it's relayed, and shows who has seen it and who is coming.
- **Marked places.** Meeting points, camp and warnings, shared with the group.
- **Find someone in a crowd.** An arrow from far away, with a position that refreshes by itself. Up close, a warmer or colder signal between the phones, and a button that makes their phone ring and blink in their color.
- **Everyone OK?** One tap asks the group, one tap answers, and you see who hasn't yet.
- **Separation alert.** Your phone tells you when someone gets too far away or goes quiet. Off until you turn it on.
- **Range log.** Colors the map by where your radio had contact. Kept on your phone only.
- **Practice mode.** A pretend group to try the app with. Needs no radio and sends nothing.
- **Private by default.** Each crew gets a random 256-bit key. Other people's Meshtastic nodes can relay the crew's traffic without being able to read it.
- **Gentle on radio batteries.** Nothing is sent without a reason: location goes out on movement, and there are no background pings.
- **Updates itself** from this repo's releases, when you say so.

ROAM uses standard Meshtastic packets for chat, location, places and SOS, so people using the official app can join a crew with the same invite.

> Mesh radio is best effort. ROAM is not an emergency service and doesn't replace a satellite beacon.

## Install

1. On an Android phone (8.0 or later), download `roam.apk` from the [latest release](https://github.com/23mccabemi/ROAM/releases/latest) and open it.
2. Allow your browser to install apps when Android asks.
3. After that, ROAM checks for new versions itself: **Settings > App updates**.

## Hardware

Any radio on stock Meshtastic firmware 2.7.26 or later. Developed around:

| | Current | Next |
| --- | --- | --- |
| Board | Heltec WiFi LoRa 32 V3 | Seeed XIAO nRF52840 + Wio-SX1262 |
| Battery | 1000 mAh, 6 to 8 hours | 600 mAh |
| State | Working | 3D model done, not built |

The ESP32 chip on the Heltec is the reason for its short battery life, and for the move to the nRF52840.

**Field test:** about 80 miles over two hops from an elevated location.

## How it's built

```
Phone (ROAM)            GPS, maps, messages, keys
   | Bluetooth LE
LoRa radio              stock Meshtastic, AES-256
   | 915 MHz
Other radios            relay hop by hop
```

Kotlin and Jetpack Compose, MapLibre for maps, no Google Play services, no accounts, no server. [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) explains the design decisions and the packet format. The first version of ROAM was a React Native app; it's in this repo's history.

```bash
./gradlew testDebugUnitTest   # tests, and a picture of every screen in app/build/outputs/roborazzi
./gradlew assembleDebug
```

Every push to `main` that passes its tests becomes a release, signed on GitHub with a key kept in the `ROAM_SIGNING_KEY` secret.

## Roadmap

- Build and test the nRF52840 prototype
- **Backbone nodes:** solar powered, on high points, relaying for an area
- **Bridge nodes:** connect the mesh to the internet, so a message can reach someone outside it as an SMS

## License

[MIT](LICENSE). Works with Meshtastic, which is a separate project and doesn't endorse ROAM.
