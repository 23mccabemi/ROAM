import { MMKV } from 'react-native-mmkv';

// ── Theme mode ────────────────────────────────────────────────────────────────
// Chosen ONCE at module load: every screen's StyleSheet.create reads these
// tokens statically, so a theme change applies on the next app start. The
// purple accent palette is identical in both modes.

const _prefs = new MMKV({ id: 'ravenet-prefs' });

export type ThemeMode = 'dark' | 'light';

export const themeMode: ThemeMode =
  _prefs.getString('themeMode') === 'light' ? 'light' : 'dark';

/** Persist the theme for the next launch (tokens are baked at startup). */
export function setThemeMode(mode: ThemeMode): void {
  _prefs.set('themeMode', mode);
}

const isLight = themeMode === 'light';

// ── Backgrounds ───────────────────────────────────────────────────────────────
export const bg = isLight
  ? {
      base:     '#F4F4F8',
      surface:  '#FFFFFF',
      elevated: '#EAEAF1',
      header:   '#FBFBFD',
    } as const
  : {
      base:     '#0A0A0F',
      surface:  '#141418',
      elevated: '#1C1C22',
      header:   '#0E0E13',
    } as const;

// ── Borders ───────────────────────────────────────────────────────────────────
export const border = isLight
  ? {
      default: '#D9D9E2',
      accent:  'rgba(124, 58, 237, 0.30)',
    } as const
  : {
      default: '#28282F',
      accent:  'rgba(168, 85, 247, 0.25)',
    } as const;

// ── Purple accent (3 tiers) — same in both modes ─────────────────────────────
export const accent = {
  base:  '#A855F7',
  light: '#C4B5FD',
  dark:  '#5B21B6',
  dim:   'rgba(168, 85, 247, 0.12)',
} as const;

// ── Semantic / status colors ──────────────────────────────────────────────────
export const semantic = {
  pink:      '#EC4899',
  pinkLight: '#F472B6',
  blue:      '#60A5FA',
  green:     '#34D399',
  yellow:    isLight ? '#D97706' : '#FACC15', // amber reads better on white
  red:       '#EF4444',
  redDeep:   '#991b1b',
} as const;

// ── Map-specific overlays + basemap ───────────────────────────────────────────
export const map = isLight
  ? {
      bg:      '#E9E9F1',
      tint:    'rgba(140, 80, 235, 0.05)',
      overlay: 'rgba(255, 255, 255, 0.92)',
      tiles:   'https://basemaps.cartocdn.com/light_all/{z}/{x}/{y}@2x.png',
    } as const
  : {
      bg:      '#0D0814',
      tint:    'rgba(100, 30, 180, 0.18)',
      overlay: 'rgba(10, 10, 15, 0.90)',
      tiles:   'https://basemaps.cartocdn.com/dark_all/{z}/{x}/{y}@2x.png',
    } as const;

// ── Text ──────────────────────────────────────────────────────────────────────
export const text = isLight
  ? {
      primary: '#17171D',
      muted:   'rgba(0,0,0,0.55)',
      subtle:  'rgba(0,0,0,0.30)',
    } as const
  : {
      primary: '#FFFFFF',
      muted:   'rgba(255,255,255,0.45)',
      subtle:  'rgba(255,255,255,0.25)',
    } as const;

// ── Typography scale ──────────────────────────────────────────────────────────
export const fontSize = {
  xs:      10,
  sm:      12,
  md:      14,
  base:    15,
  lg:      16,
  xl:      18,
  xxl:     22,
  xxxl:    28,
  display: 34,
} as const;

export const fontWeight = {
  regular:  '400' as const,
  medium:   '500' as const,
  semibold: '600' as const,
  bold:     '700' as const,
  heavy:    '800' as const,
  black:    '900' as const,
} as const;

// ── Spacing scale (8-base) ────────────────────────────────────────────────────
export const spacing = {
  xxs:  2,
  xs:   4,
  sm:   8,
  md:   12,
  lg:   16,
  xl:   20,
  xxl:  24,
  xxxl: 32,
  huge: 48,
} as const;

// ── Border radius scale ───────────────────────────────────────────────────────
export const radius = {
  xs:   4,
  sm:   8,
  md:   12,
  lg:   16,
  xl:   20,
  full: 9999,
} as const;

// ── Shadows ───────────────────────────────────────────────────────────────────
export const shadow = {
  card: {
    shadowColor:   '#000',
    shadowOffset:  { width: 0, height: 2 },
    shadowOpacity: isLight ? 0.12 : 0.3,
    shadowRadius:  8,
    elevation:     4,
  },
  overlay: {
    shadowColor:   '#000',
    shadowOffset:  { width: 0, height: 4 },
    shadowOpacity: isLight ? 0.2 : 0.5,
    shadowRadius:  16,
    elevation:     8,
  },
} as const;
