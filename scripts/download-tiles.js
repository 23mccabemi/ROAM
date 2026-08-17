#!/usr/bin/env node
// Downloads OSM raster tiles for a festival venue and places them in
// the Android asset folder. Run once before each release build.
//
// Usage:
//   node scripts/download-tiles.js --lat 51.5074 --lng -0.1278 --radius 2 --minzoom 12 --maxzoom 17
//
// --lat / --lng   : venue centre coordinates
// --radius        : area radius in km (default 2)
// --minzoom       : minimum zoom level to download (default 12)
// --maxzoom       : maximum zoom level to download (default 17)
//
// Tiles are written to:
//   android/app/src/main/assets/map-tiles/{z}/{x}/{y}.png   (Android)
//   ios/RaveNet/map-tiles/{z}/{x}/{y}.png                   (iOS, then add folder ref in Xcode)

const https  = require('https');
const http   = require('http');
const fs     = require('fs');
const path   = require('path');

// ── CLI args ──────────────────────────────────────────────────────────────────
const args = process.argv.slice(2).reduce((acc, v, i, arr) => {
  if (v.startsWith('--')) acc[v.slice(2)] = arr[i + 1];
  return acc;
}, {});

const LAT      = parseFloat(args.lat      ?? '51.5074');
const LNG      = parseFloat(args.lng      ?? '-0.1278');
const RADIUS   = parseFloat(args.radius   ?? '2');
const MIN_ZOOM = parseInt(  args.minzoom  ?? '12', 10);
const MAX_ZOOM = parseInt(  args.maxzoom  ?? '17', 10);

const OUT_ANDROID = path.resolve(__dirname, '../android/app/src/main/assets/map-tiles');
const OUT_IOS     = path.resolve(__dirname, '../ios/RaveNet/map-tiles');
const TILE_SERVER = 'https://tile.openstreetmap.org';

// ── Tile math ─────────────────────────────────────────────────────────────────
function latLngToTile(lat, lng, zoom) {
  const n = Math.pow(2, zoom);
  const x = Math.floor((lng + 180) / 360 * n);
  const y = Math.floor(
    (1 - Math.log(Math.tan(lat * Math.PI / 180) + 1 / Math.cos(lat * Math.PI / 180)) / Math.PI) / 2 * n
  );
  return { x, y };
}

function getBBox(lat, lng, radiusKm) {
  const dLat = radiusKm / 111.32;
  const dLng = radiusKm / (111.32 * Math.cos(lat * Math.PI / 180));
  return { n: lat + dLat, s: lat - dLat, e: lng + dLng, w: lng - dLng };
}

// ── Downloader ────────────────────────────────────────────────────────────────
function downloadTile(z, x, y) {
  return new Promise((resolve, reject) => {
    const url  = `${TILE_SERVER}/${z}/${x}/${y}.png`;
    const dest = path.join(OUT_ANDROID, String(z), String(x), `${y}.png`);
    fs.mkdirSync(path.dirname(dest), { recursive: true });

    const file = fs.createWriteStream(dest);
    const get  = url.startsWith('https') ? https : http;

    get.get(url, { headers: { 'User-Agent': 'RaveNet-TileDownloader/1.0 festival-offline-app' } }, res => {
      if (res.statusCode !== 200) {
        file.close();
        return reject(new Error(`HTTP ${res.statusCode} for ${url}`));
      }
      res.pipe(file);
      file.on('finish', () => {
        file.close();
        // Mirror to iOS output
        const iosDest = path.join(OUT_IOS, String(z), String(x), `${y}.png`);
        fs.mkdirSync(path.dirname(iosDest), { recursive: true });
        fs.copyFileSync(dest, iosDest);
        resolve();
      });
    }).on('error', err => { file.close(); fs.unlinkSync(dest); reject(err); });
  });
}

// ── Main ──────────────────────────────────────────────────────────────────────
async function main() {
  const bbox = getBBox(LAT, LNG, RADIUS);
  let total = 0;
  const queue = [];

  for (let z = MIN_ZOOM; z <= MAX_ZOOM; z++) {
    const nwTile = latLngToTile(bbox.n, bbox.w, z);
    const seTile = latLngToTile(bbox.s, bbox.e, z);
    for (let x = nwTile.x; x <= seTile.x; x++) {
      for (let y = nwTile.y; y <= seTile.y; y++) {
        queue.push({ z, x, y });
        total++;
      }
    }
  }

  console.log(`Downloading ${total} tiles (zoom ${MIN_ZOOM}–${MAX_ZOOM}, ${RADIUS}km radius around ${LAT},${LNG})`);
  console.log('Output:', OUT_ANDROID);

  // Download in batches of 4 to be polite to OSM tile servers
  const BATCH = 4;
  let done = 0;
  for (let i = 0; i < queue.length; i += BATCH) {
    const batch = queue.slice(i, i + BATCH);
    await Promise.all(batch.map(({ z, x, y }) =>
      downloadTile(z, x, y).catch(e => console.warn(`  skip ${z}/${x}/${y}: ${e.message}`))
    ));
    done += batch.length;
    process.stdout.write(`\r  ${done}/${total}`);
    // Small delay to respect OSM usage policy
    await new Promise(r => setTimeout(r, 250));
  }

  console.log('\nDone. Rebuild the native app to pick up the new assets.');
  console.log('iOS: drag the ios/RaveNet/map-tiles folder into Xcode as a folder reference.');
}

main().catch(e => { console.error(e); process.exit(1); });
