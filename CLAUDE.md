# ROAM: notes for Claude

Android app (Kotlin, Compose) for groups off-grid, over Meshtastic LoRa radios. Read docs/ARCHITECTURE.md before changing anything in `radio` or `engine`.

## Building and releasing
- Michael works from his phone. Google's and Maven's servers are often blocked in Claude's workspace, so GitHub Actions does the compiling.
- Every push to `main` that passes tests becomes release `v2.0.<run number>`, and phones offer it as an update. The first lines of the commit message are shown as "What's new", so write them for the people using the app.
- Logs, screenshots of every screen and the emulator run land on the `ci-logs` branch, or `ci-logs-<branch>` for side branches (`status.txt`, `build.log`, `screens/`, `smoke/`).
- The repo is public. Never commit keys. Signing uses the `ROAM_SIGNING_KEY` secret. Never change the signing key or the application id: phones would refuse the update.

## Rules that must hold
1. The radio's battery comes first. Don't send anything over the air without a reason, and never on a timer except the location keepalive an active SOS, and an open Find screen close to the person.
2. Sharing off means no position leaves the phone, apart from the user's own SOS.
3. The interface never claims more than the radio proved.
4. SOS works without GPS, without a connected radio (it waits, loudly) and through restarts.
5. Don't copy code from Meshtastic (GPLv3; ROAM is MIT). Check field numbers against the official protobufs and add a vector to `WireTest`.

## Style
- Follow docs/DESIGN.md: familiar, calm, dark by default, three tabs, people bring the colour. Michael rejected a stark, wordy "field instrument" look. No glows, gradients or emoji as icons.
- Plain, short sentences in the interface and docs. No em dashes.
