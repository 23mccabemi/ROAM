/**
 * Local notification service for incoming mesh messages.
 *
 * Everything is generated on-device — the mesh has no internet, so there is no
 * push server. Notifications fire when the app is backgrounded and the source
 * chat (group or DM) is not muted.
 *
 * @notifee/react-native is loaded lazily so the JS bundle still runs if the
 * native module hasn't been rebuilt into the app yet (notifications are then
 * silently disabled).
 */

import { AppState } from 'react-native';
import { useChatStore } from '../store/chatStore';

// eslint-disable-next-line @typescript-eslint/no-explicit-any
let notifee: any = null;
// eslint-disable-next-line @typescript-eslint/no-explicit-any
let AndroidImportance: any = null;
try {
  // eslint-disable-next-line @typescript-eslint/no-var-requires
  const mod = require('@notifee/react-native');
  notifee = mod.default;
  AndroidImportance = mod.AndroidImportance;
  // Foreground-service runner must be registered before any notification is
  // displayed with asForegroundService. The never-resolving promise keeps the
  // service alive until stopForegroundService() is called.
  notifee.registerForegroundService(() => new Promise(() => {}));
} catch {
  console.log('[Notifications] notifee not available — notifications disabled');
}

class NotificationService {
  private messageChannelId: string | null = null;
  private alertChannelId: string | null = null;
  private sosChannelId: string | null = null;
  private meshChannelId: string | null = null;
  private meshServiceActive = false;
  private initPromise: Promise<void> | null = null;

  /** Create the Android channels + request permission. Safe to call repeatedly. */
  init(): Promise<void> {
    if (!notifee) return Promise.resolve();
    if (!this.initPromise) {
      this.initPromise = (async () => {
        try {
          await notifee.requestPermission();
          this.messageChannelId = await notifee.createChannel({
            id:         'messages',
            name:       'Group Messages',
            importance: AndroidImportance?.HIGH ?? 4,
            sound:      'default',
            vibration:  true,
          });
          this.alertChannelId = await notifee.createChannel({
            id:              'alerts',
            name:            'Group Alerts',
            importance:      AndroidImportance?.HIGH ?? 4,
            sound:           'default',
            vibration:       true,
            vibrationPattern: [250, 400, 250, 400],
          });
          this.sosChannelId = await notifee.createChannel({
            id:              'sos',
            name:            'SOS Alerts',
            importance:      AndroidImportance?.HIGH ?? 4,
            sound:           'default',
            vibration:       true,
            vibrationPattern: [300, 500, 300, 500],
            bypassDnd:       true,
          });
          this.meshChannelId = await notifee.createChannel({
            id:         'mesh',
            name:       'Mesh Connection',
            importance: AndroidImportance?.LOW ?? 2, // silent, no heads-up
            vibration:  false,
          });
        } catch (e) {
          console.warn('[Notifications] init failed:', e);
        }
      })();
    }
    return this.initPromise;
  }

  /**
   * SOS alarm — ignores per-chat mutes and Do Not Disturb. Fired when the app
   * is backgrounded; the foreground path shows a full-screen alert instead.
   */
  async notifySOS(senderName: string): Promise<void> {
    if (!notifee) return;
    if (AppState.currentState === 'active') return;

    await this.init();
    if (!this.sosChannelId) return;

    try {
      await notifee.displayNotification({
        title: `🆘 SOS from ${senderName}`,
        body:  'They need help — open the map to see their location.',
        android: {
          channelId:   this.sosChannelId,
          pressAction: { id: 'default' },
          smallIcon:   'ic_launcher',
          ongoing:     false,
          loopSound:   true,
        },
      });
    } catch (e) {
      console.warn('[Notifications] SOS display failed:', e);
    }
  }

  /**
   * Foreground service — keeps the app process, BLE link, and packet handlers
   * alive while backgrounded, so incoming messages are processed and ACKs /
   * ping replies go out without the app being on screen. Started when the
   * node connects, stopped on disconnect. (If the user force-kills the app,
   * Android tears the service down too — nothing can run in that state.)
   */
  async startMeshService(): Promise<void> {
    if (!notifee || this.meshServiceActive) return;
    this.meshServiceActive = true;

    await this.init();
    if (!this.meshChannelId) { this.meshServiceActive = false; return; }

    try {
      await notifee.displayNotification({
        id:    'mesh-service',
        title: 'Mesh active',
        body:  'Connected to your node — receiving group messages in the background.',
        android: {
          channelId:           this.meshChannelId,
          asForegroundService: true,
          ongoing:             true,
          smallIcon:           'ic_launcher',
          pressAction:         { id: 'default' },
        },
      });
    } catch (e) {
      this.meshServiceActive = false;
      console.warn('[Notifications] foreground service failed:', e);
    }
  }

  stopMeshService(): void {
    if (!notifee || !this.meshServiceActive) return;
    this.meshServiceActive = false;
    notifee.stopForegroundService().catch(() => {});
  }

  /**
   * Low node battery warning — fires regardless of app state (fixed id, so
   * repeats replace the existing notification instead of stacking).
   */
  async notifyLowBattery(pct: number): Promise<void> {
    if (!notifee) return;
    await this.init();
    if (!this.messageChannelId) return;
    try {
      await notifee.displayNotification({
        id:    'low-node-battery',
        title: '🪫 Node battery low',
        body:  `Your Meshtastic node is at ${pct}% — charge it soon or you'll drop off the mesh.`,
        android: {
          channelId:   this.messageChannelId,
          pressAction: { id: 'default' },
          smallIcon:   'ic_launcher',
        },
      });
    } catch (e) {
      console.warn('[Notifications] low battery display failed:', e);
    }
  }

  /**
   * Notify about an incoming chat message. No-ops when:
   *  - notifee isn't installed,
   *  - the app is foregrounded (user is already looking at the app),
   *  - the source chat is muted (ALERTS bypass mutes — they're the loud tier
   *    below SOS for rally points / urgent info).
   */
  async notifyMessage(opts: {
    senderName: string; text: string; isDM: boolean; fromNodeNum: number; isAlert?: boolean;
  }): Promise<void> {
    if (!notifee) return;
    if (AppState.currentState === 'active') return;

    if (!opts.isAlert) {
      const { mutedNodes, groupMuted } = useChatStore.getState();
      if (opts.isDM ? mutedNodes.has(opts.fromNodeNum) : groupMuted) return;
    }

    await this.init();
    const channelId = opts.isAlert ? this.alertChannelId : this.messageChannelId;
    if (!channelId) return;

    try {
      await notifee.displayNotification({
        title: opts.isAlert
          ? `⚠️ Alert from ${opts.senderName}`
          : opts.isDM ? opts.senderName : `${opts.senderName} — Group`,
        body:  opts.text,
        android: {
          channelId,
          pressAction: { id: 'default' },
          smallIcon: 'ic_launcher',
        },
      });
    } catch (e) {
      console.warn('[Notifications] display failed:', e);
    }
  }
}

export const notificationService = new NotificationService();
