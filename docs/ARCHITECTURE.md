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

1. **The crew channel is the radio's primary channel, with a random 256-bit key and a blank name.** A blank name makes the firmware pick the same frequency as the public channel for the preset, so other people's nodes relay the crew's packets without being able to read them. Creating a crew changes no LoRa setting, so there's no restart; joining one changes them only if they differ from the invite's. What the radio had before ROAM is backed up once, kept through any number of crews, and put back when the crew is left. Each part is written only if it differs, and ROAM gives up after 5 refusals. A radio with custom LoRa settings (no preset) isn't changed at all, because ROAM couldn't put those back.
2. **Invites are standard Meshtastic channel links.** `https://meshtastic.org/e/#<ChannelSet>`, so the official app can join too. The crew's name goes in a query parameter (`?crew=`) that other apps ignore.
3. **Standard packet types wherever one exists.** Chat is TEXT, location is POSITION, places are WAYPOINT, SOS is ALERT. Stock apps and node screens understand them. PRIVATE (256) carries only what Meshtastic has no type for.
4. **SOS never depends on PRIVATE.** Router nodes that hold the crew key drop unknown packet types.
5. **What the app says about delivery is what the radio proved.** "Relayed" isn't "read". An SOS says "seen" only when a person's phone reported it.
6. **Nothing is transmitted without a reason.** No ping on connect, no periodic profile broadcasts. Location goes out on movement, plus one keepalive every 15 minutes.
7. **Location sharing off means off.** One function sends positions, and it checks the switch. The only exception is the user's own SOS. The radio also repeats its last position by itself, so the crew channel's `position_precision` follows the switch: 32 when sharing or during the user's own SOS, otherwise 0, which makes the firmware remove the coordinates. Invites always carry 32. In the background, the GPS runs only while sharing or during that SOS.
8. **The wire format is written by hand from field numbers.** Meshtastic's protobuf files are GPLv3 and ROAM is MIT, so they can't be bundled. `WireTest` holds byte vectors made with the official definitions.
9. **Config writes patch raw bytes.** The firmware replaces a whole config message on write, so ROAM edits one field in the bytes it read and sends everything else back untouched.
10. **Group packets carry the group's key.** The radio layer lets one go only when channel 0 has that key at the moment of writing, so nothing reaches a public channel after a radio swap or a reset. It waits instead.
11. **The sender's number proves nothing.** Only packets on the crew channel, or encrypted with a known member's own key and addressed to this phone, are read. Private messages from anyone else are ignored.
12. **An SOS counts as sent when the radio accepts it**, not when it's queued. If it's refused, or there's no region, radio or crew channel, the SOS says why. It repeats every 30 seconds until relayed or seen, then every 2 minutes for an hour, and says so when it stops.
13. **The service comes back by itself** after a phone restart or an update, with the radio only. Android allows location once the app has been opened. If Android refuses the service, a quiet notification says ROAM isn't listening.
14. **Find asks only while it helps.** With the Find screen in front, ROAM asks that one person for their position: at once, then at most every 45 seconds, and only while either of the two is moving. Without an answer the gap doubles, up to 8 minutes. The other phone answers under the same rules as always, so its sharing switch and its one answer per 30 seconds still hold.
15. **"Moving" is worked out by the receiver** from the last two positions and their errors. Nothing is added to a packet for it. A moving person's position counts as old after 6 minutes instead of 30.
16. **Separation alerts and the range log only listen.** An alert needs positions that prove the distance with both errors counted in, someone who was near before, and 20 seconds of it. "Quiet" counts from when this radio could last hear the group, so a radio left behind doesn't make everyone else quiet. The range log keeps 25 m squares on this phone, at most 3,000, and is wiped with the group.
17. **Practice mode is a second `RoamApi`** (`PracticeRoam`) that is given no radio, no storage and no notifications. It only reads the phone's own position and compass. `RoamApp.engine` stays the user's own, so the service, its alarms and its messages carry on. An incoming SOS or a tapped notification ends practice. There is no practice SOS: someone who needs help must never end up in a pretend one.
18. **No answer is never shown as trouble.** A check-in says "No answer yet" and when that person was last heard, because out of range and in a pocket look the same.
19. **The last stretch of Find uses Bluetooth between the phones, and light.** Within about 150 m by GPS, the finder's phone asks the other to broadcast, and shows its signal strength as warmer or colder. Never as a distance: a crowd weakens the signal as much as distance does. The broadcast is 6 random bytes and an 8-byte HMAC over them and the node number, with a key derived from the group's. It changes every minute together with the phone's Bluetooth address, so only the group can recognize it. It follows the location switch. Accepting a light request turns it on too, because that's agreeing to be found. Someone could record a code and replay it elsewhere for a while, which would mislead a finder but reveals nothing. The question to broadcast is renewed every 8 minutes while Find stays open: a user is waiting on it.
20. **A light request can ring a silenced phone,** so it's limited: only from the group, addressed to one person, 40 seconds, once a minute per sender, quiet if the sender is muted or the setting is off, and never over an SOS alarm. The light blinks once a second, under the three flashes a second that can trigger seizures, and stops after 5 minutes.

## ROAM packets (port 256)

`'R' 'M' <version=1> <type> <body>`. Integers are little-endian.

| Type | Body | Sent |
| --- | --- | --- |
| 1 Profile | userId u64, color u8, phoneBattery u8 (255 = unknown), nameLen u8, name UTF-8 (max 24 bytes), status UTF-8 (max 60 bytes) | On joining, on change, and in answer to a location request, at most every 30 minutes unless changed |
| 2 Location request | none | When someone taps "Ask for location" |
| 3 SOS seen | sosNode u32, flags u8 (1 = on my way) | When a person opens an SOS or says they're coming |
| 4 Everyone OK? | id u16 (1 to 4095) | When someone taps "Ask everyone", at most every 5 minutes. Asking again repeats the id |
| 5 Check-in answer | id u16, flags u8 (1 = OK, 0 = needs a hand) | When a person taps an answer. Goes to the whole group, so everyone sees it |
| 10 Light | session u32, what u8 (1 = please light up, 2 = yes, 3 = no, 4 = over) | When someone taps "Light up their phone", and the answers |
| 11 Beacon | on u8 | When Find opens for someone close by, and when it closes |

Types 6 to 9 are free.

Check-in text (port 1), for phones without ROAM: `Everyone OK? Reply OK if you are. #<id>`, with the id as three hex digits. It's sent along with type 4 only when the group has someone who never sent a ROAM profile, was heard in the last day and hasn't answered. ROAM reads it as the same question, so nobody is asked twice. From people without ROAM, a plain "ok" or "yes" counts as an answer. Anything else stays an ordinary message.

SOS text (port 11): `SOS <name> <lat>,<lon> #<call> \u0007`, or `SOS <name> no location yet #<call> \u0007`. Safe: `SAFE <name>`. `<call>` is three hex digits, the same for every repeat of one SOS and different for the next, so closing one never hides a new one. An alert without it still counts as an SOS.

## Limits worth remembering

- 200 bytes of text per message, one text every 2 s, one position, waypoint or alert every 10 s.
- The radio holds few packets for a phone that's away, so messages can be missed.
- One phone per radio at a time.
