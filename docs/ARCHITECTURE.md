# ROAM architecture

Native Android (Kotlin, Jetpack Compose), one module. ROAM works with nodes running stock Meshtastic firmware 2.7.26 or later.

| Package | Job |
| --- | --- |
| `model` | Plain data classes. No Android types. |
| `radio` | Bluetooth, Meshtastic's wire format, sync, send queue. Implements `Radio`. |
| `engine` | Crew, members, messages, places, location, SOS, storage, notifications, the background service. Implements `RoamApi`. |
| `ui` | Screens. They only talk to `RoamApi`. |
| `map` | Map view and saved offline areas. |
| `update` | In-app updates from GitHub releases. |

## Decisions

1. **The crew channel is the radio's primary channel, with a random 256-bit key and a blank name.** A blank name makes the firmware pick the same frequency as the public channel for the preset, so other people's nodes relay the crew's packets without being able to read them. No LoRa setting changes, so no restart. `position_precision` is always written as 32: with 0, the firmware removes the coordinates. The old channel is backed up first and put back when the crew is left.
2. **Invites are standard Meshtastic channel links.** `https://meshtastic.org/e/#<ChannelSet>`, so the official app can join too. The crew's name goes in a query parameter (`?crew=`) that other apps ignore.
3. **Standard packet types wherever one exists.** Chat is TEXT, location is POSITION, places are WAYPOINT, SOS is ALERT. Stock apps and node screens understand them. PRIVATE (256) carries only what Meshtastic has no type for.
4. **SOS never depends on PRIVATE.** Router nodes that hold the crew key drop unknown packet types.
5. **What the app says about delivery is what the radio proved.** "Relayed" isn't "read". An SOS says "seen" only when a person's phone reported it.
6. **Nothing is transmitted without a reason.** No ping on connect, no periodic profile broadcasts. Location goes out on movement, plus one keepalive every 15 minutes.
7. **Location sharing off means off.** One function sends positions, and it checks the switch. The only exception is the user's own SOS.
8. **The wire format is written by hand from field numbers.** Meshtastic's protobuf files are GPLv3 and ROAM is MIT, so they can't be bundled. `WireTest` holds byte vectors made with the official definitions.
9. **Config writes patch raw bytes.** The firmware replaces a whole config message on write, so ROAM edits one field in the bytes it read and sends everything else back untouched.

## ROAM packets (port 256)

`'R' 'M' <version=1> <type> <body>`. Integers are little-endian.

| Type | Body | Sent |
| --- | --- | --- |
| 1 Profile | userId u64, color u8, phoneBattery u8 (255 = unknown), nameLen u8, name UTF-8 (max 24 bytes), status UTF-8 (max 60 bytes) | On joining, on change, and in answer to a location request, at most every 30 minutes unless changed |
| 2 Location request | none | When someone taps "Ask for location" |
| 3 SOS seen | sosNode u32, flags u8 (1 = on my way) | When a person opens an SOS or says they're coming |

SOS text (port 11): `SOS <name> <lat>,<lon> \u0007`, or `SOS <name> no location yet \u0007`. Safe: `SAFE <name>`.

## Limits worth remembering

- 200 bytes of text per message, one text every 2 s, one position, waypoint or alert every 10 s.
- The radio holds few packets for a phone that's away, so messages can be missed.
- One phone per radio at a time.
