import { Platform } from 'react-native';
import {
  check, request, requestMultiple, PERMISSIONS, RESULTS,
} from 'react-native-permissions';

/**
 * Request all permissions the app needs at launch.
 * iOS: camera + location prompts appear at feature use via OS; BLE is automatic.
 * Android: we batch-request everything upfront so the user isn't interrupted later.
 */
export async function requestAllPermissions(): Promise<void> {
  if (Platform.OS !== 'android') return;

  const api = Platform.Version as number;

  // ── BLE (Android 12+) ────────────────────────────────────────────────────
  if (api >= 31) {
    await requestMultiple([
      PERMISSIONS.ANDROID.BLUETOOTH_SCAN,
      PERMISSIONS.ANDROID.BLUETOOTH_CONNECT,
    ]);
  }

  // ── Camera (QR scanner) ──────────────────────────────────────────────────
  await request(PERMISSIONS.ANDROID.CAMERA);

  // ── Foreground location ──────────────────────────────────────────────────
  const fineResult = await request(PERMISSIONS.ANDROID.ACCESS_FINE_LOCATION);

  // ── Background location (Android 10+, must follow foreground grant) ──────
  if (api >= 29 && fineResult === RESULTS.GRANTED) {
    const bgResult = await check(PERMISSIONS.ANDROID.ACCESS_BACKGROUND_LOCATION);
    if (bgResult !== RESULTS.GRANTED) {
      await request(PERMISSIONS.ANDROID.ACCESS_BACKGROUND_LOCATION);
    }
  }
}
