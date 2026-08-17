import { Platform } from 'react-native';
import RNFS from 'react-native-fs';
import { create } from 'zustand';

// ── Bundled (build-time) tiles ────────────────────────────────────────────────
// Generated with `node scripts/download-tiles.js` and shipped inside the app:
//   Android  →  android/app/src/main/assets/map-tiles/{z}/{x}/{y}.png
//   iOS      →  ios/RaveNet/map-tiles/ (folder reference in Xcode)
export const TILE_URL: string = Platform.OS === 'android'
  ? 'asset://map-tiles/{z}/{x}/{y}.png'
  : `file://${RNFS.MainBundlePath}/map-tiles/{z}/{x}/{y}.png`;

// ── User-downloaded tiles ("save this area" in Settings) ─────────────────────
const DL_DIR = `${RNFS.DocumentDirectoryPath}/map-tiles`;
export const DOWNLOADED_TILE_URL = `file://${DL_DIR}/{z}/{x}/{y}.png`;

const DOWNLOAD_ZOOMS = [12, 13, 14, 15, 16];
const RADIUS_KM      = 2.5;  // area saved around the user's position
const MAX_TILES      = 900;  // hard cap (~20 MB) per download pass
const CONCURRENCY    = 5;

interface OfflineTilesState {
  bundled:    boolean; // build-time tiles present in the app package
  downloaded: boolean; // any user-downloaded tiles on disk
  downloadedTileCount: number;
  downloading: boolean;
  progress: { done: number; total: number } | null;
}

export const useOfflineTiles = create<OfflineTilesState>(() => ({
  bundled:    false,
  downloaded: false,
  downloadedTileCount: 0,
  downloading: false,
  progress: null,
}));

async function countFiles(dir: string): Promise<number> {
  const entries = await RNFS.readDir(dir);
  let n = 0;
  for (const e of entries) {
    if (e.isDirectory()) n += await countFiles(e.path);
    else n++;
  }
  return n;
}

/** Re-checks what offline tile sets exist; updates the store. */
export async function refreshOfflineTileState(): Promise<void> {
  let bundled = false;
  try {
    bundled = Platform.OS === 'android'
      ? await RNFS.existsAssets('map-tiles')
      : await RNFS.exists(`${RNFS.MainBundlePath}/map-tiles`);
  } catch { /* treat as absent */ }

  let count = 0;
  try {
    if (await RNFS.exists(DL_DIR)) count = await countFiles(DL_DIR);
  } catch { /* treat as absent */ }

  useOfflineTiles.setState({
    bundled,
    downloaded: count > 0,
    downloadedTileCount: count,
  });
}

// Web-mercator tile math
function lonToTileX(lon: number, z: number): number {
  return Math.floor(((lon + 180) / 360) * 2 ** z);
}
function latToTileY(lat: number, z: number): number {
  const rad = (lat * Math.PI) / 180;
  return Math.floor(
    ((1 - Math.log(Math.tan(rad) + 1 / Math.cos(rad)) / Math.PI) / 2) * 2 ** z,
  );
}

/**
 * Downloads basemap tiles covering RADIUS_KM around (lat, lon) at zooms 12–16
 * into app storage, so the map keeps rendering with no connectivity. Safe to
 * re-run — existing tiles are skipped. Progress streams through the store.
 */
export async function downloadTilesAround(
  lat: number,
  lon: number,
  sourceUrlTemplate: string,
): Promise<{ ok: boolean; saved: number; total: number }> {
  if (useOfflineTiles.getState().downloading) return { ok: false, saved: 0, total: 0 };

  const dLat = RADIUS_KM / 111;
  const dLon = RADIUS_KM / (111 * Math.cos((lat * Math.PI) / 180));

  const jobs: { z: number; x: number; y: number }[] = [];
  for (const z of DOWNLOAD_ZOOMS) {
    const x0 = lonToTileX(lon - dLon, z);
    const x1 = lonToTileX(lon + dLon, z);
    const y0 = latToTileY(lat + dLat, z);
    const y1 = latToTileY(lat - dLat, z);
    for (let x = x0; x <= x1; x++) {
      for (let y = y0; y <= y1; y++) jobs.push({ z, x, y });
    }
  }

  const list  = jobs.slice(0, MAX_TILES);
  const total = list.length;
  useOfflineTiles.setState({ downloading: true, progress: { done: 0, total } });

  let done = 0;
  let saved = 0;
  const queue = [...list];

  const worker = async () => {
    for (;;) {
      const t = queue.shift();
      if (!t) return;
      const dir  = `${DL_DIR}/${t.z}/${t.x}`;
      const dest = `${dir}/${t.y}.png`;
      try {
        if (await RNFS.exists(dest)) {
          saved++;
        } else {
          await RNFS.mkdir(dir);
          const url = sourceUrlTemplate
            .replace('{z}', String(t.z))
            .replace('{x}', String(t.x))
            .replace('{y}', String(t.y));
          const res = await RNFS.downloadFile({ fromUrl: url, toFile: dest }).promise;
          if (res.statusCode === 200) {
            saved++;
          } else {
            try { await RNFS.unlink(dest); } catch { /* partial file cleanup */ }
          }
        }
      } catch { /* skip tile — offline area just has a hole */ }
      done++;
      useOfflineTiles.setState({ progress: { done, total } });
    }
  };

  await Promise.all(Array.from({ length: CONCURRENCY }, worker));

  useOfflineTiles.setState({ downloading: false, progress: null });
  await refreshOfflineTileState();
  return { ok: saved > 0, saved, total };
}

/** Removes all user-downloaded tiles (bundled tiles are untouched). */
export async function deleteDownloadedTiles(): Promise<void> {
  try {
    if (await RNFS.exists(DL_DIR)) await RNFS.unlink(DL_DIR);
  } catch { /* non-fatal */ }
  await refreshOfflineTileState();
}
