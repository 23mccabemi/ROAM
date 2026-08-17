import Geolocation from '@react-native-community/geolocation';

import { meshtasticService } from './meshtastic';
import { haversineDistance } from '../utils/haversine';
import {
  DEADZONE_METERS, POLL_INTERVAL_MS,
  SAVER_DEADZONE_METERS, SAVER_POLL_INTERVAL_MS,
} from '../utils/constants';
import { useCrewStore } from '../store/crewStore';
import { useNodeStore } from '../store/nodeStore';

interface LatLon { lat: number; lon: number; altitude?: number }

// Power Saver stretches the GPS poll interval and widens the deadzone —
// read fresh on every cycle so toggling the setting applies without restart.
function pollIntervalMs(): number {
  return useNodeStore.getState().powerSaver ? SAVER_POLL_INTERVAL_MS : POLL_INTERVAL_MS;
}
function deadzoneMeters(): number {
  return useNodeStore.getState().powerSaver ? SAVER_DEADZONE_METERS : DEADZONE_METERS;
}

class LocationService {
  private lastSent:  LatLon | null = null;
  private lastKnown: LatLon | null = null;
  private timer: ReturnType<typeof setTimeout> | null = null;
  private running = false;

  start(): void {
    if (this.running) return;
    this.running = true;
    this._poll();
    this._scheduleNext();
  }

  stop(): void {
    this.running = false;
    if (this.timer) {
      clearTimeout(this.timer);
      this.timer = null;
    }
  }

  // Self-rescheduling timeout (not setInterval) so each cycle picks up the
  // current power mode's interval.
  private _scheduleNext(): void {
    if (!this.running) return;
    this.timer = setTimeout(() => {
      this._poll();
      this._scheduleNext();
    }, pollIntervalMs());
  }

  /** Returns the most recent GPS fix, or null if none yet. */
  get currentPosition(): LatLon | null {
    return this.lastKnown;
  }

  /**
   * Push the last known GPS fix into the crew store immediately.
   * Called after myNodeNum is set so the dot appears without waiting for the next poll.
   */
  nudgeOwnDot(): void {
    if (this.lastKnown) {
      this._updateOwnDot(this.lastKnown.lat, this.lastKnown.lon, this.lastKnown.altitude ?? 0);
    }
  }

  /**
   * Force-send current position once, ignoring the deadzone.
   * Used by crew ping response. Falls back to the last known position if a
   * fresh GPS fix can't be obtained quickly (e.g. indoors).
   */
  async sendCurrentPositionOnce(): Promise<void> {
    console.log('[Location] sendCurrentPositionOnce called');
    return new Promise(resolve => {
      Geolocation.getCurrentPosition(
        async pos => {
          const { latitude: lat, longitude: lon, altitude } = pos.coords;
          const alt = altitude ?? 0;
          console.log(`[Location] sendOnce: GPS fix lat=${lat.toFixed(6)} lon=${lon.toFixed(6)}`);
          this.lastKnown = { lat, lon, altitude: alt };
          this._updateOwnDot(lat, lon, alt);
          try {
            await meshtasticService.sendPosition(lat, lon, alt);
            this.lastSent = { lat, lon };
          } catch { /* not connected */ }
          resolve();
        },
        async _err => {
          // Fresh fix failed — use the last known position if we have one.
          if (this.lastKnown) {
            console.log(`[Location] sendOnce: GPS miss — using lastKnown lat=${this.lastKnown.lat.toFixed(6)} lon=${this.lastKnown.lon.toFixed(6)}`);
            try {
              await meshtasticService.sendPosition(
                this.lastKnown.lat,
                this.lastKnown.lon,
                this.lastKnown.altitude ?? 0,
              );
            } catch { /* not connected */ }
          } else {
            console.warn('[Location] sendOnce: no GPS fix and no lastKnown — cannot send position');
          }
          resolve();
        },
        // Allow up to 60-second-old cached positions and skip high-accuracy
        // (satellite) mode so the OS returns a fast network/WiFi fix indoors.
        { enableHighAccuracy: false, timeout: 5_000, maximumAge: 60_000 },
      );
    });
  }

  private _updateOwnDot(lat: number, lon: number, altitude: number): void {
    const myNum = useNodeStore.getState().myNodeNum;
    console.log(`[Location] _updateOwnDot myNum=${myNum} lat=${lat.toFixed(6)} lon=${lon.toFixed(6)}`);
    if (myNum === null) return;
    useCrewStore.getState().updatePosition({
      nodeNum:  myNum,
      lat,
      lon,
      altitude,
      time: Math.floor(Date.now() / 1000),
    });
  }

  private _poll(): void {
    Geolocation.getCurrentPosition(
      async pos => {
        const { latitude: lat, longitude: lon, altitude } = pos.coords;
        const alt = altitude ?? 0;
        this.lastKnown = { lat, lon, altitude: alt };

        // Always update own dot on the map regardless of sharing/deadzone.
        this._updateOwnDot(lat, lon, alt);

        const sharing = useNodeStore.getState().locationSharingEnabled;
        const moved   =
          this.lastSent === null ||
          haversineDistance(lat, lon, this.lastSent.lat, this.lastSent.lon) > deadzoneMeters();

        console.log(`[Location] poll: lat=${lat.toFixed(6)} lon=${lon.toFixed(6)} sharing=${sharing} moved=${moved}`);
        if (sharing && moved) {
          try {
            await meshtasticService.sendPosition(lat, lon, alt);
            this.lastSent = { lat, lon };
          } catch { /* not connected — will retry next tick */ }
        }
      },
      err => {
        console.warn('[Location] poll: GPS unavailable —', err?.message ?? err?.code);
        // If we already have a lastKnown, keep the dot visible.
        // No LoRa transmission — don't spam stale coordinates.
      },
      // Accept positions up to one poll-interval old; skip satellite fix so the
      // OS uses network/WiFi positioning quickly when indoors.
      { enableHighAccuracy: false, timeout: 8_000, maximumAge: pollIntervalMs() },
    );
  }
}

export const locationService = new LocationService();
