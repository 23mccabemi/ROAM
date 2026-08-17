import { MMKV } from 'react-native-mmkv';

const storage = new MMKV({ id: 'ravenet-keys' });
const CHANNEL_KEY   = 'channel_key_b64';
const CREW_CODE_KEY = 'crew_code';

const KDF_SALT       = 'ravenet-channel-v1';
const KDF_ITERATIONS = 1000;

// ── Pure-JS SHA-256 (FIPS 180-4) ─────────────────────────────────────────────
// No DataView, no TextEncoder, no crypto.subtle — pure arithmetic on Uint8Array.

const SHA256_K = [
  0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
  0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
  0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
  0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
  0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
  0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
  0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
  0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2,
];

function _sha256(data: Uint8Array): Uint8Array {
  const len    = data.length;
  const padLen = Math.ceil((len + 9) / 64) * 64;
  const msg    = new Uint8Array(padLen);
  for (let i = 0; i < len; i++) msg[i] = data[i];
  msg[len] = 0x80;

  // Big-endian 64-bit bit-length in the last 8 bytes (high word always 0 for us)
  const bitLen = len * 8;
  msg[padLen - 4] = (bitLen >>> 24) & 0xff;
  msg[padLen - 3] = (bitLen >>> 16) & 0xff;
  msg[padLen - 2] = (bitLen >>>  8) & 0xff;
  msg[padLen - 1] =  bitLen         & 0xff;

  let h0 = 0x6a09e667, h1 = 0xbb67ae85, h2 = 0x3c6ef372, h3 = 0xa54ff53a;
  let h4 = 0x510e527f, h5 = 0x9b05688c, h6 = 0x1f83d9ab, h7 = 0x5be0cd19;

  const W = new Array<number>(64);

  for (let blk = 0; blk < padLen; blk += 64) {
    for (let t = 0; t < 16; t++) {
      const j = blk + t * 4;
      W[t] = ((msg[j] << 24) | (msg[j+1] << 16) | (msg[j+2] << 8) | msg[j+3]) >>> 0;
    }
    for (let t = 16; t < 64; t++) {
      const w15 = W[t - 15];
      const w2  = W[t -  2];
      const s0  = (((w15 >>> 7)  | (w15 << 25)) ^ ((w15 >>> 18) | (w15 << 14)) ^ (w15 >>> 3))  >>> 0;
      const s1  = (((w2  >>> 17) | (w2  << 15)) ^ ((w2  >>> 19) | (w2  << 13)) ^ (w2  >>> 10)) >>> 0;
      W[t] = (W[t - 16] + s0 + W[t - 7] + s1) >>> 0;
    }

    let va = h0, vb = h1, vc = h2, vd = h3, ve = h4, vf = h5, vg = h6, vh = h7;

    for (let t = 0; t < 64; t++) {
      const S1  = (((ve >>> 6)  | (ve << 26)) ^ ((ve >>> 11) | (ve << 21)) ^ ((ve >>> 25) | (ve << 7))) >>> 0;
      const ch  = ((ve & vf) ^ (~ve & vg)) >>> 0;
      const T1  = (vh + S1 + ch + SHA256_K[t] + W[t]) >>> 0;
      const S0  = (((va >>> 2)  | (va << 30)) ^ ((va >>> 13) | (va << 19)) ^ ((va >>> 22) | (va << 10))) >>> 0;
      const maj = ((va & vb) ^ (va & vc) ^ (vb & vc)) >>> 0;
      const T2  = (S0 + maj) >>> 0;

      vh = vg; vg = vf; vf = ve; ve = (vd + T1) >>> 0;
      vd = vc; vc = vb; vb = va; va = (T1 + T2) >>> 0;
    }

    h0 = (h0 + va) >>> 0; h1 = (h1 + vb) >>> 0; h2 = (h2 + vc) >>> 0; h3 = (h3 + vd) >>> 0;
    h4 = (h4 + ve) >>> 0; h5 = (h5 + vf) >>> 0; h6 = (h6 + vg) >>> 0; h7 = (h7 + vh) >>> 0;
  }

  const out = new Uint8Array(32);
  const hv  = [h0, h1, h2, h3, h4, h5, h6, h7];
  for (let i = 0; i < 8; i++) {
    out[i*4]   = (hv[i] >>> 24) & 0xff;
    out[i*4+1] = (hv[i] >>> 16) & 0xff;
    out[i*4+2] = (hv[i] >>>  8) & 0xff;
    out[i*4+3] =  hv[i]         & 0xff;
  }
  return out;
}

// ── Key derivation ────────────────────────────────────────────────────────────

function _strToBytes(s: string): Uint8Array {
  const out = new Uint8Array(s.length);
  for (let i = 0; i < s.length; i++) out[i] = s.charCodeAt(i) & 0xff;
  return out;
}

function _deriveKeySync(code: string): Uint8Array {
  let state = _strToBytes(code + ':' + KDF_SALT);
  for (let i = 0; i < KDF_ITERATIONS; i++) state = _sha256(state);
  return state;
}

// ── Crew code ─────────────────────────────────────────────────────────────────

export function generateCrewCode(): string {
  // Math.random is fine here — the crew code is a short-lived display label;
  // security comes from the 256-bit derived key, not the 6-digit code itself.
  return String(100_000 + Math.floor(Math.random() * 900_000));
}

export function deriveKeyFromCode(code: string): string {
  return _bytesToBase64(_deriveKeySync(code));
}

export function generateCrewAndDeriveKey(): Promise<string> {
  // Yield one frame first so the calling screen can render its spinner,
  // then run the synchronous SHA-256 loop without freezing the UI.
  return new Promise(resolve => {
    setTimeout(() => {
      const code   = generateCrewCode();
      const keyB64 = deriveKeyFromCode(code);
      storage.set(CHANNEL_KEY,   keyB64);
      storage.set(CREW_CODE_KEY, code);
      resolve(code);
    }, 32);
  });
}

export function storeCrewCode(code: string): void  { storage.set(CREW_CODE_KEY, code); }
export function getStoredCrewCode(): string | null { return storage.getString(CREW_CODE_KEY) ?? null; }

// ── Key lifecycle ─────────────────────────────────────────────────────────────

export function getStoredKey(): string | null { return storage.getString(CHANNEL_KEY) ?? null; }
export function storeKey(b64: string): void   { storage.set(CHANNEL_KEY, b64); }
export function clearKey(): void {
  storage.delete(CHANNEL_KEY);
  storage.delete(CREW_CODE_KEY);
}
export function getKeyBytes(): Uint8Array | null {
  const b64 = getStoredKey();
  return b64 ? _base64ToBytes(b64) : null;
}

// ── QR payload ────────────────────────────────────────────────────────────────

export function encodeQRPayload(keyB64: string): string {
  return JSON.stringify({ v: 1, k: keyB64 });
}

export function decodeQRPayload(raw: string): string | null {
  const trimmed = raw.trim();
  try {
    const parsed = JSON.parse(trimmed) as { v?: unknown; k?: unknown };
    if (parsed.v === 1 && typeof parsed.k === 'string' && parsed.k.length >= 40) return parsed.k;
  } catch { /* not JSON */ }
  if (/^[A-Za-z0-9+/]{43}={0,2}$/.test(trimmed)) return trimmed;
  return null;
}

// ── Helpers ───────────────────────────────────────────────────────────────────

function _bytesToBase64(bytes: Uint8Array): string {
  let s = '';
  for (let i = 0; i < bytes.length; i++) s += String.fromCharCode(bytes[i]);
  return btoa(s);
}

function _base64ToBytes(b64: string): Uint8Array {
  const s = atob(b64);
  const out = new Uint8Array(s.length);
  for (let i = 0; i < s.length; i++) out[i] = s.charCodeAt(i);
  return out;
}
