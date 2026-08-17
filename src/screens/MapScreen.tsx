import React, { useRef, useCallback, useEffect, useState, useMemo } from 'react';
import {
  View, Text, TextInput, TouchableOpacity, Pressable, StyleSheet, SafeAreaView,
} from 'react-native';
import { KeyboardAvoidingView } from 'react-native-keyboard-controller';
import LinearGradient from 'react-native-linear-gradient';
import { useNavigation, useIsFocused } from '@react-navigation/native';
import MapLibreGL, { type CameraRef, type MapViewRef } from '@maplibre/maplibre-react-native';
import { create } from 'zustand';

MapLibreGL.Logger.setLogCallback(log => log.tag === 'Mbgl-HttpRequest');

import Svg, {
  Circle, Path, Text as SvgText, Defs, RadialGradient, Stop, G,
} from 'react-native-svg';
import SOSButton from '../components/SOSButton';
import CrewPinModal from '../components/CrewPinModal';
import CrewSidebar from '../components/CrewSidebar';
import ProfileScreen from './ProfileScreen';
import Icon from '../components/icons/Icon';

import { useCrewStore } from '../store/crewStore';
import { useNodeStore, requireNodeConnection } from '../store/nodeStore';
import { useChatStore } from '../store/chatStore';
import { useAlertStore, type MapAlert } from '../store/alertStore';
import { locationService } from '../services/location';
import { meshtasticService } from '../services/meshtastic';
import { appendMessageMeta, readBatteryPct } from '../services/battery';
import { useTabSwipe } from '../hooks/useTabSwipe';
import { useHeading } from '../hooks/useHeading';
import { Colors } from '../utils/colors';
import { map as themeMap, semantic, border as themeBorder, bg, fontSize as themeFontSize, fontWeight as themeFontWeight, radius as themeRadius, spacing, shadow } from '../utils/theme';
import { colorFromNodeId, initialsFrom } from '../utils/identity';
import { linkStateOf, type LinkState } from '../utils/staleness';
import type { CrewMember } from '../store/crewStore';
import { useDeliveryStore } from '../store/deliveryStore';
import { BROADCAST_ADDR, STATUS_MAX_LEN } from '../utils/constants';

// ─────────────────────────────────────────────────────────────────────────────
// Map style — STATIC module-level constant, never rebuilt at runtime.
// MapLibre reloads its entire style (and re-adds every feature) whenever the
// `mapStyle` prop object changes identity, which previously caused
// "specified child already has parent" crashes when combined with
// MarkerViews. Offline tile layers are deliberately NOT included here — a
// raster source pointing at an asset scheme with no bundled/downloaded tiles
// destabilized the native map view on this build. Offline downloads (in
// Settings) still save tiles to disk; wiring them back into the rendered
// style is a separate, carefully-tested task.
// ─────────────────────────────────────────────────────────────────────────────

const mapStyle = {
  version: 8 as const,
  sources: {
    carto: {
      type:        'raster' as const,
      tiles:       [themeMap.tiles], // dark_all or light_all per theme
      tileSize:     256,
      attribution: '© CARTO, © OpenStreetMap contributors',
      maxzoom:      19,
    },
  },
  layers: [
    { id: 'background',  type: 'background' as const, paint: { 'background-color': themeMap.bg } },
    { id: 'carto-tiles', type: 'raster'      as const, source: 'carto' },
    { id: 'purple-tint', type: 'background'  as const, paint: { 'background-color': themeMap.tint } },
  ],
};

const DEFAULT_CENTER: [number, number] = [-87.6298, 41.8781];
const DEFAULT_ZOOM = 14;

const EMPTY_FLIGHT: GeoJSON.FeatureCollection = { type: 'FeatureCollection', features: [] };

// Map bearing (rotation) — needed so the heading cone points at TRUE map
// north-relative direction: cone rotation = compass heading − map bearing.
// Tiny store so the cone (deep inside memoized markers) can subscribe without
// prop-driven re-renders of the MarkerViews.
const useMapBearing = create<{ bearing: number }>(() => ({ bearing: 0 }));

// Collision-offset TARGETS from the solver, one batched update per solve.
// Each marker subscribes to its own entry and softens the target with a local
// JS spring (useSpringNumber) that drives both the SVG visuals and the tap
// target.
const usePinOffsets = create<{ offsets: Record<number, { x: number; y: number }> }>(() => ({
  offsets: {},
}));

// ─────────────────────────────────────────────────────────────────────────────
// Pulse registry — imperative triggers keyed by nodeNum.
// ─────────────────────────────────────────────────────────────────────────────

type PulseKind = 'outgoing' | 'incoming';
type PulseTrigger = (color: string, kind: PulseKind) => void;
const pulseRegistry = new Map<number, Set<PulseTrigger>>();

function registerPulse(nodeNum: number, trigger: PulseTrigger) {
  let set = pulseRegistry.get(nodeNum);
  if (!set) { set = new Set(); pulseRegistry.set(nodeNum, set); }
  set.add(trigger);
}

function unregisterPulse(nodeNum: number, trigger: PulseTrigger) {
  const set = pulseRegistry.get(nodeNum);
  if (!set) return;
  set.delete(trigger);
  if (set.size === 0) pulseRegistry.delete(nodeNum);
}

function firePulse(nodeNum: number, color: string, kind: PulseKind) {
  pulseRegistry.get(nodeNum)?.forEach(t => t(color, kind));
}

// ─────────────────────────────────────────────────────────────────────────────
// Pin collision offsets — physics-style de-overlap instead of clustering.
//
// Every pin's triangle TIP stays nailed to its true GPS coordinate. When two
// circles would overlap on screen, the solver pushes the circles apart and
// the triangle stretches between the fixed tip and the displaced circle.
// Offset targets land in usePinOffsets; each marker softens them locally
// with a JS spring (useSpringNumber below).
// ─────────────────────────────────────────────────────────────────────────────

// Circle center separation below which pins push apart. The solid circle is
// r=30 with the accent ring (r=33 with the delivery ring) — 74 keeps a clear
// air gap between rings so circles never visually overlap.
const PIN_MIN_DIST_PX = 74;
const PIN_MAX_OFFSET  = 52; // px cap — keeps everything inside the render box

// ─────────────────────────────────────────────────────────────────────────────
// Plain-state animation helpers.
//
// IMPORTANT: no Reanimated inside markers. Reanimated animatedProps on
// react-native-svg elements is unreliable under Fabric/bridgeless — React
// commits reset SVG props to their static render values and the animated
// values reapply a frame later (or never, for elements that stop
// re-committing). That mismatch made pins flicker between sizes during
// movement/pings and left freshly-mounted pins invisible. These hooks drive
// animations with ordinary React state from requestAnimationFrame: what React
// renders is exactly what shows, deterministically.
// ─────────────────────────────────────────────────────────────────────────────

/** Spring-animates toward `target`, returned as React state. */
function useSpringNumber(target: number, stiffness = 150, damping = 16): number {
  const [value, setValue] = useState(target);
  const sim    = useRef({ x: target, v: 0 });
  const rafRef = useRef<number | null>(null);

  useEffect(() => {
    if (rafRef.current != null) cancelAnimationFrame(rafRef.current);
    let last = Date.now();
    const step = () => {
      const now = Date.now();
      const dt  = Math.min(0.05, (now - last) / 1000);
      last = now;
      const s = sim.current;
      s.v += (-stiffness * (s.x - target) - damping * s.v) * dt;
      s.x += s.v * dt;
      if (Math.abs(s.x - target) < 0.25 && Math.abs(s.v) < 0.25) {
        s.x = target; s.v = 0;
        setValue(target);
        rafRef.current = null;
        return;
      }
      setValue(s.x);
      rafRef.current = requestAnimationFrame(step);
    };
    if (sim.current.x !== target || sim.current.v !== 0) {
      rafRef.current = requestAnimationFrame(step);
    }
    return () => {
      if (rafRef.current != null) { cancelAnimationFrame(rafRef.current); rafRef.current = null; }
    };
  }, [target, stiffness, damping]);

  return value;
}

/** Smooth 0→1→0 loop while `active` (throttled to ~30fps), 0 when idle. */
function useOscillator(active: boolean, periodMs: number): number {
  const [v, setV] = useState(0);
  const rafRef = useRef<number | null>(null);

  useEffect(() => {
    if (!active) { setV(0); return; }
    const start = Date.now();
    let lastSet = 0;
    const step = () => {
      const now = Date.now();
      if (now - lastSet >= 33) {
        lastSet = now;
        const t = ((now - start) % periodMs) / periodMs;
        setV(0.5 - 0.5 * Math.cos(t * Math.PI * 2));
      }
      rafRef.current = requestAnimationFrame(step);
    };
    rafRef.current = requestAnimationFrame(step);
    return () => {
      if (rafRef.current != null) { cancelAnimationFrame(rafRef.current); rafRef.current = null; }
    };
  }, [active, periodMs]);

  return v;
}

function metersPerPixel(lat: number, zoom: number): number {
  return (156543.03392 * Math.cos((lat * Math.PI) / 180)) / Math.pow(2, zoom);
}

// ─────────────────────────────────────────────────────────────────────────────
// Pulse ring sizing / marker render box.
// ─────────────────────────────────────────────────────────────────────────────

const PULSE_BASE_SIZE   = 50;  // ring diameter at scale 1
const PULSE_MAX_SCALE   = 3.0; // peak scale reached mid-animation
// Distance from the pin circle's REST center to the render-box edge. Must fit
// the largest thing that can ride with the circle at its largest collision
// displacement: the heading cone (75px) or pulse ring (75px) + max offset
// (46px) ≈ 121px — 130 leaves margin so nothing clips at any push direction.
const PULSE_RENDER_PAD  = 130;
const PULSE_RENDER_SIZE = PULSE_RENDER_PAD * 2;

/**
 * Expanding/contracting ring — pure SVG circle at LOCAL origin (0,0) whose
 * radius/opacity are plain React state advanced by requestAnimationFrame for
 * the ~850ms a pulse lasts. Renders nothing while idle.
 */
function PulseRing({ nodeNums }: { nodeNums: number[] }) {
  const [pulse, setPulse] = useState<{ r: number; opacity: number; color: string } | null>(null);
  const rafRef = useRef<number | null>(null);

  const registryKey = nodeNums.join(',');
  useEffect(() => {
    const trigger: PulseTrigger = (color, kind) => {
      if (rafRef.current != null) cancelAnimationFrame(rafRef.current);
      const start = Date.now();
      const DURATION = 850;
      const frame = () => {
        const t = Math.min(1, (Date.now() - start) / DURATION);
        if (t >= 1) {
          rafRef.current = null;
          setPulse(null);
          return;
        }
        // outgoing: expand 0.9→max (ease-out)  incoming: contract max→0.6 (ease-in)
        const scale = kind === 'outgoing'
          ? 0.9 + (PULSE_MAX_SCALE - 0.9) * (1 - Math.pow(1 - t, 3))
          : PULSE_MAX_SCALE + (0.6 - PULSE_MAX_SCALE) * (t * t * t);
        const startOpacity = kind === 'outgoing' ? 0.9 : 0.75;
        setPulse({
          r:       (PULSE_BASE_SIZE / 2) * scale,
          opacity: startOpacity * (1 - t) * (1 - t),
          color,
        });
        rafRef.current = requestAnimationFrame(frame);
      };
      rafRef.current = requestAnimationFrame(frame);
    };
    for (const n of nodeNums) registerPulse(n, trigger);
    return () => {
      for (const n of nodeNums) unregisterPulse(n, trigger);
      if (rafRef.current != null) { cancelAnimationFrame(rafRef.current); rafRef.current = null; }
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [registryKey]);

  if (!pulse) return null;
  return (
    <Circle
      cx={0} cy={0}
      r={pulse.r}
      fill="none"
      stroke={pulse.color}
      strokeWidth={2.5}
      opacity={pulse.opacity}
    />
  );
}

// ─────────────────────────────────────────────────────────────────────────────
// MapScreen
// ─────────────────────────────────────────────────────────────────────────────

export default function MapScreen() {
  const cameraRef  = useRef<CameraRef>(null);
  const mapRef     = useRef<MapViewRef>(null);
  const navigation = useNavigation();
  // MarkerView children get natively REPARENTED into MapLibre's marker
  // container. Both mechanisms the tab navigator uses to hide inactive
  // screens (react-native-screens detach OR ResourceSavingView's
  // removeClippedSubviews) try to detach/re-attach the screen's native
  // subtree — and re-attaching a view that MapLibre still holds crashes with
  // "specified child already has a parent". So markers must be UNMOUNTED
  // (clean MapLibre removal) whenever this tab isn't focused.
  const isFocused = useIsFocused();

  const [pingPending,     setPingPending]     = useState(false);
  const [staleTick,       setStaleTick]       = useState(0);
  const [zoom,            setZoom]            = useState(DEFAULT_ZOOM);
  const [selectedNode,    setSelectedNode]    = useState<number | null>(null);
  const [sidebarOpen,     setSidebarOpen]     = useState(false);
  const [profileNode,     setProfileNode]     = useState<number | null>(null);
  const [statusEditorOpen, setStatusEditorOpen] = useState(false);
  const [alertDraftCoord, setAlertDraftCoord] = useState<[number, number] | null>(null);
  const [selectedAlertId, setSelectedAlertId] = useState<number | null>(null);
  const zoomRef             = useRef(DEFAULT_ZOOM);
  const txTimeoutsRef       = useRef<Record<number, ReturnType<typeof setTimeout>>>({});
  const pingRetryRef        = useRef(0);                        // retries remaining during ping sequence
  const pingAbortRef        = useRef<(() => void) | null>(null);// call to abort remaining retries early

  const swipe           = useTabSwipe('Map');
  const members         = useCrewStore(s => s.members);
  const myNodeNum       = useNodeStore(s => s.myNodeNum);
  const myColor         = useNodeStore(s => s.myColor);
  const myDisplayName   = useNodeStore(s => s.displayName);
  const setPendingDM    = useNodeStore(s => s.setPendingDM);
  const unreadNodes     = useChatStore(s => s.unreadNodes);
  const markRead        = useChatStore(s => s.markRead);
  const downNodes       = useDeliveryStore(s => s.down);
  const pendingAlertText   = useNodeStore(s => s.pendingAlertText);
  const setPendingAlertText = useNodeStore(s => s.setPendingAlertText);
  const alerts             = useAlertStore(s => s.alerts);

  const myMember     = myNodeNum !== null ? members[myNodeNum] : null;
  const focusNodeNum = useNodeStore(s => s.mapFocusNodeNum);
  const setMapFocus  = useNodeStore(s => s.setMapFocusNode);

  const crewWithPos = useMemo(
    () => Object.values(members).filter(m => m.lat != null && m.lon != null),
    [members],
  );

  const crewList = Object.values(members).filter(
    m => m.lat != null || m.nodeNum === myNodeNum,
  );
  const locatedCount = crewList.filter(
    m => m.lat != null && m.lon != null && m.nodeNum !== myNodeNum,
  ).length;

  // ── Staleness tick (30s) — refreshes link-state buckets ────────────────────
  useEffect(() => {
    const t = setInterval(() => setStaleTick(n => n + 1), 30_000);
    return () => clearInterval(t);
  }, []);
  void staleTick; // consumed implicitly: re-render recomputes linkStateOf below

  // ── Cleanup on unmount ────────────────────────────────────────────────────
  useEffect(() => {
    const timeouts = txTimeoutsRef.current;
    return () => {
      Object.values(timeouts).forEach(clearTimeout);
    };
  }, []);

  // The native MLRNCamera stores the last stop from setCamera/fitBounds
  // PERMANENTLY and re-applies it whenever the camera feature re-attaches to
  // the map. After each programmatic move settles, overwrite the stored stop
  // with an EMPTY one — the native side keeps all current camera values for
  // fields a stop doesn't provide, so re-applies become no-ops.
  const neutralizeTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);
  const scheduleCameraNeutralize = useCallback((afterMs: number) => {
    if (neutralizeTimerRef.current) clearTimeout(neutralizeTimerRef.current);
    neutralizeTimerRef.current = setTimeout(() => {
      neutralizeTimerRef.current = null;
      cameraRef.current?.setCamera({ animationDuration: 0 });
    }, afterMs);
  }, []);
  useEffect(() => () => {
    if (neutralizeTimerRef.current) clearTimeout(neutralizeTimerRef.current);
  }, []);

  // Also mirrors any programmatic zoomLevel into state — a second source of
  // zoom truth in case region events are missed.
  const moveCamera = useCallback((opts: Parameters<NonNullable<typeof cameraRef.current>['setCamera']>[0]) => {
    cameraRef.current?.setCamera(opts);
    const duration = (opts as { animationDuration?: number }).animationDuration ?? 0;
    scheduleCameraNeutralize(duration + 250);
    const z = (opts as { zoomLevel?: number }).zoomLevel;
    if (typeof z === 'number' && Math.abs(z - zoomRef.current) >= 0.25) {
      zoomRef.current = z;
      setZoom(z);
    }
  }, [scheduleCameraNeutralize]);

  // ── Stuck-marker nudge ─────────────────────────────────────────────────────
  // MapLibre only assigns a freshly-mounted MarkerView its real screen
  // position on the next camera transaction. When a new member pin mounts,
  // fire a zero-duration camera "move" to the map's EXACT current zoom —
  // invisible, but it forces marker repositioning.
  const memberSig     = crewWithPos.map(m => m.nodeNum).join('|');
  const nudgeTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);
  useEffect(() => {
    if (!isFocused) return; // markers are unmounted while unfocused
    if (nudgeTimerRef.current) clearTimeout(nudgeTimerRef.current);
    nudgeTimerRef.current = setTimeout(async () => {
      nudgeTimerRef.current = null;
      try {
        const exactZoom = await mapRef.current?.getZoom();
        if (exactZoom == null) return;
        cameraRef.current?.setCamera({ zoomLevel: exactZoom, animationDuration: 0 });
        scheduleCameraNeutralize(150);
      } catch { /* map not ready */ }
    }, 250);
    return () => {
      if (nudgeTimerRef.current) { clearTimeout(nudgeTimerRef.current); nudgeTimerRef.current = null; }
    };
    // isFocused in deps: returning to the tab remounts all markers, which
    // need the same repositioning kick as freshly-added ones.
  }, [memberSig, isFocused, scheduleCameraNeutralize]);

  // ── Pin collision solver ───────────────────────────────────────────────────
  // Converts member geo positions to screen px at the current zoom, then
  // iteratively pushes overlapping circles apart. Targets are applied through
  // springs, so pins "give" on contact and relax back upright when space opens.
  const posSig = crewWithPos
    .map(m => `${m.nodeNum}:${m.lat!.toFixed(6)}:${m.lon!.toFixed(6)}`)
    .join('|');
  useEffect(() => {
    if (crewWithPos.length === 0) return;
    const lat0 = crewWithPos[0]!.lat!;
    const lon0 = crewWithPos[0]!.lon!;
    const mpp    = metersPerPixel(lat0, zoomRef.current);
    const cosLat = Math.cos((lat0 * Math.PI) / 180);

    const pins = crewWithPos.map(m => ({
      n:  m.nodeNum,
      x:  ((m.lon! - lon0) * 111_320 * cosLat) / mpp,
      y:  (-(m.lat! - lat0) * 110_540) / mpp,
      ox: 0,
      oy: 0,
    }));

    const ITERATIONS = 26;
    for (let it = 0; it < ITERATIONS; it++) {
      for (let i = 0; i < pins.length; i++) {
        for (let j = i + 1; j < pins.length; j++) {
          const a = pins[i]!, b = pins[j]!;
          let ddx = (b.x + b.ox) - (a.x + a.ox);
          let ddy = (b.y + b.oy) - (a.y + a.oy);
          let d   = Math.hypot(ddx, ddy);
          if (d >= PIN_MIN_DIST_PX) continue;
          if (d < 0.01) {
            // Exactly stacked — split deterministically by node ids
            const ang = (((a.n + b.n) * 47) % 360) * (Math.PI / 180);
            ddx = Math.cos(ang); ddy = Math.sin(ang); d = 1;
          }
          const push = (PIN_MIN_DIST_PX - d) / 2;
          const ux = ddx / d, uy = ddy / d;
          a.ox -= ux * push; a.oy -= uy * push;
          b.ox += ux * push; b.oy += uy * push;
        }
      }
    }

    const nextOffsets: Record<number, { x: number; y: number }> = {};
    for (const p of pins) {
      const mag = Math.hypot(p.ox, p.oy);
      if (mag > PIN_MAX_OFFSET) {
        p.ox *= PIN_MAX_OFFSET / mag;
        p.oy *= PIN_MAX_OFFSET / mag;
      }
      nextOffsets[p.n] = { x: Math.round(p.ox * 10) / 10, y: Math.round(p.oy * 10) / 10 };
    }
    // One batched update — each marker springs toward its target locally.
    usePinOffsets.setState({ offsets: nextOffsets });
  }, [posSig, zoom, crewWithPos]);

  // ── Send-flight animation — a dot travels from your pin to each target ─────
  const [flightShape, setFlightShape] = useState<GeoJSON.FeatureCollection>(EMPTY_FLIGHT);
  const flightTimerRef = useRef<ReturnType<typeof setInterval> | null>(null);

  const launchFlight = useCallback((
    from: { lat: number; lon: number },
    targets: { lat: number; lon: number }[],
    color: string,
  ) => {
    if (targets.length === 0) return;
    if (flightTimerRef.current) clearInterval(flightTimerRef.current);
    const start = Date.now();
    const DURATION = 700;
    flightTimerRef.current = setInterval(() => {
      const t = Math.min(1, (Date.now() - start) / DURATION);
      if (t >= 1) {
        clearInterval(flightTimerRef.current!);
        flightTimerRef.current = null;
        setFlightShape(EMPTY_FLIGHT);
        return;
      }
      const e = 1 - Math.pow(1 - t, 2); // ease-out
      setFlightShape({
        type: 'FeatureCollection',
        features: targets.map(tg => ({
          type:       'Feature',
          properties: { color },
          geometry:   {
            type:        'Point',
            coordinates: [from.lon + (tg.lon - from.lon) * e, from.lat + (tg.lat - from.lat) * e],
          },
        })),
      });
    }, 33);
  }, []);
  useEffect(() => () => {
    if (flightTimerRef.current) clearInterval(flightTimerRef.current);
  }, []);

  // Region events: track zoom (for the collision solver) and map bearing (for
  // the heading cone). The camera NEVER auto-recenters or auto-zooms on GPS
  // updates — reorienting is manual.
  const onRegionChange = useCallback((feature: { properties: { zoomLevel: number; heading: number } }) => {
    const { zoomLevel, heading } = feature.properties;
    if (Math.abs(zoomLevel - zoomRef.current) >= 0.25) {
      zoomRef.current = zoomLevel;
      setZoom(zoomLevel);
    }
    if (typeof heading === 'number' &&
        Math.abs(heading - useMapBearing.getState().bearing) >= 1) {
      useMapBearing.setState({ bearing: heading });
    }
  }, []);

  // ── Camera: one-time centering on the FIRST GPS fix ───────────────────────
  const didFirstCenterRef = useRef(false);
  useEffect(() => {
    if (didFirstCenterRef.current) return;
    if (myMember?.lat == null || myMember?.lon == null) return;
    didFirstCenterRef.current = true;
    moveCamera({ centerCoordinate: [myMember.lon, myMember.lat], zoomLevel: 15, animationDuration: 800 });
  }, [myMember?.lat, myMember?.lon, moveCamera]);

  // ── Camera: focus on specific member ──────────────────────────────────────
  useEffect(() => {
    if (focusNodeNum == null) return;
    const target = members[focusNodeNum];
    if (target?.lat != null && target?.lon != null) {
      moveCamera({ centerCoordinate: [target.lon, target.lat], zoomLevel: 17, animationDuration: 700 });
    }
    setMapFocus(null);
  }, [focusNodeNum, members, setMapFocus, moveCamera]);

  // ── Handles a confirmed receive from a remote node ──────────────────────────
  const handleNodeReceived = useCallback((nodeNum: number) => {
    // First response during a ping sequence cancels remaining retries
    pingAbortRef.current?.();

    if (txTimeoutsRef.current[nodeNum]) {
      clearTimeout(txTimeoutsRef.current[nodeNum]);
      delete txTimeoutsRef.current[nodeNum];
    }

    // Pin indicator: green "received" flash, then clear. Any packet from them
    // also clears the persistent "connection down" state.
    useDeliveryStore.getState().markUp(nodeNum);
    useDeliveryStore.getState().setStatus(nodeNum, 'ok');
    setTimeout(() => useDeliveryStore.getState().clearStatus(nodeNum, 'ok'), 2200);
  }, []);

  // ── Outgoing packet: own-pin pulse + per-target delivery tracking ──────────
  useEffect(() => {
    function onPacketSent(info: { to: number }) {
      const myNum = myNodeNum;
      if (myNum !== null) {
        const color = useNodeStore.getState().myColor || Colors.purple;
        firePulse(myNum, color, 'outgoing');
      }

      // Expected receivers: the DM target for direct sends, every known crew
      // member for broadcasts.
      const allMembers = useCrewStore.getState().members;
      const txNodes = info.to !== BROADCAST_ADDR
        ? (allMembers[info.to] ? [info.to] : [])
        : Object.values(allMembers)
            .filter(mbr => mbr.nodeNum !== myNum)
            .map(mbr => mbr.nodeNum);

      // Visual: a dot flies from our pin to each positioned target
      const me = myNum !== null ? allMembers[myNum] : undefined;
      if (me?.lat != null && me?.lon != null) {
        const targets = txNodes
          .map(n => allMembers[n])
          .filter(mbr => mbr?.lat != null && mbr?.lon != null)
          .map(mbr => ({ lat: mbr!.lat!, lon: mbr!.lon! }));
        launchFlight(
          { lat: me.lat, lon: me.lon },
          targets,
          useNodeStore.getState().myColor || Colors.purple,
        );
      }

      // Timeout spans all remaining ping retries so the indicator never turns
      // red mid-sequence; single sends get a flat window that covers a
      // multi-hop ACK round trip.
      const retriesLeft = pingRetryRef.current;
      const timeoutMs   = retriesLeft > 0 ? retriesLeft * 5000 + 1000 : 6000;
      for (const n of txNodes) {
        useDeliveryStore.getState().setStatus(n, 'sending');
        if (txTimeoutsRef.current[n]) clearTimeout(txTimeoutsRef.current[n]);
        txTimeoutsRef.current[n] = setTimeout(() => {
          delete txTimeoutsRef.current[n];
          // Transient red flash + persistent "down" until they're heard again
          useDeliveryStore.getState().setStatus(n, 'fail');
          useDeliveryStore.getState().markDown(n);
          setTimeout(() => useDeliveryStore.getState().clearStatus(n, 'fail'), 3000);
        }, timeoutMs);
      }
    }
    meshtasticService.on('packetSent', onPacketSent);
    return () => { meshtasticService.off('packetSent', onPacketSent); };
  }, [myNodeNum, launchFlight]);

  // ── Incoming: pulse + delivery confirmation ─────────────────────────────────
  useEffect(() => {
    function pulseFrom(nodeNum: number) {
      const them = useCrewStore.getState().members[nodeNum];
      if (!them?.lon || !them?.lat) return;
      firePulse(nodeNum, them.color || colorFromNodeId(nodeNum), 'incoming');
      handleNodeReceived(nodeNum);
    }
    const onMessage  = (msg: { from: number })    => pulseFrom(msg.from);
    const onPosition = (pos: { nodeNum: number }) => pulseFrom(pos.nodeNum);
    // Mesh ACKs are the authoritative "they received it" signal — a node can
    // confirm delivery without sending any message/position of its own.
    const onAck = (ack: { from: number; success: boolean }) => {
      if (ack.success && ack.from) handleNodeReceived(ack.from);
    };
    meshtasticService.on('message',  onMessage);
    meshtasticService.on('position', onPosition);
    meshtasticService.on('ack',      onAck);
    return () => {
      meshtasticService.off('message',  onMessage);
      meshtasticService.off('position', onPosition);
      meshtasticService.off('ack',      onAck);
    };
  }, [handleNodeReceived]);

  const centerOnMe = useCallback(() => {
    const pos = locationService.currentPosition;
    if (!pos) return;
    moveCamera({ centerCoordinate: [pos.lon, pos.lat], zoomLevel: 16, animationDuration: 500 });
  }, [moveCamera]);

  // Fit the camera to the bounding box of all located crew (self included) —
  // one tap on Ping answers "where is everyone" visually.
  const fitToCrew = useCallback(() => {
    const positioned = Object.values(useCrewStore.getState().members)
      .filter(m => m.lat != null && m.lon != null);
    if (positioned.length < 2) return;
    const lats = positioned.map(m => m.lat!);
    const lons = positioned.map(m => m.lon!);
    cameraRef.current?.fitBounds(
      [Math.max(...lons), Math.max(...lats)], // NE
      [Math.min(...lons), Math.min(...lats)], // SW
      60,   // padding px
      700,  // animation ms
    );
    scheduleCameraNeutralize(950); // fitBounds stores a stop too — neutralize it
  }, [scheduleCameraNeutralize]);

  const pingCrew = useCallback(async () => {
    if (pingPending) return;
    // No node link — surface the connect popup instead of a dead ping
    if (!requireNodeConnection()) return;
    setPingPending(true);
    fitToCrew();
    try {
      for (let attempt = 3; attempt >= 1; attempt--) {
        pingRetryRef.current = attempt;
        try { await meshtasticService.sendCrewPing(); } catch {}
        if (attempt > 1) {
          // Wait 5 s between retries, but allow early exit when a response arrives
          const aborted = await new Promise<boolean>(resolve => {
            const t = setTimeout(() => resolve(false), 5000);
            pingAbortRef.current = () => { clearTimeout(t); resolve(true); };
          });
          pingAbortRef.current = null;
          if (aborted) break;
        }
      }
    } finally {
      pingRetryRef.current  = 0;
      pingAbortRef.current  = null;
      setTimeout(() => setPingPending(false), 5000);
    }
  }, [pingPending, fitToCrew]);

  const handleMarkerTap = useCallback((nodeNum: number) => {
    setSelectedNode(nodeNum);
  }, []);

  const handleMessage = useCallback((nodeNum: number) => {
    markRead(nodeNum);
    setSelectedNode(null);
    setPendingDM(nodeNum);
    navigation.navigate('Chat' as never);
  }, [markRead, setPendingDM, navigation]);

  const handleAlertTap = useCallback((id: number) => {
    setSelectedAlertId(id);
  }, []);

  // ── Alert placement — Chat hands off pendingAlertText, then the user taps
  // the map to drop (or move) a draft pin before confirming the send ────────
  const handleMapPress = useCallback((feature: GeoJSON.Feature) => {
    if (pendingAlertText == null) return; // not in placement mode — ignore
    if (feature.geometry.type !== 'Point') return;
    const [lon, lat] = feature.geometry.coordinates as [number, number];
    setAlertDraftCoord([lon, lat]);
  }, [pendingAlertText]);

  const cancelAlertPlacement = useCallback(() => {
    setPendingAlertText(null);
    setAlertDraftCoord(null);
  }, [setPendingAlertText]);

  const sendPlacedAlert = useCallback(async () => {
    if (!alertDraftCoord || pendingAlertText == null) return;
    const [lon, lat] = alertDraftCoord;
    const text = pendingAlertText;
    const localId = Date.now() + Math.random();
    const rxTime  = Math.floor(Date.now() / 1000);

    // Local map shows the pin immediately regardless of connection state.
    useAlertStore.getState().addAlert({
      id: localId,
      from: myNodeNum ?? 0,
      senderName: myDisplayName || 'You',
      text,
      lat,
      lon,
      rxTime,
    });
    setPendingAlertText(null);
    setAlertDraftCoord(null);

    const queueForRetry = () => useChatStore.getState().addQueued({
      id:            localId,
      from:          myNodeNum ?? 0,
      to:            BROADCAST_ADDR,
      channel:       0,
      text,
      rxTime,
      isAlert:       true,
      alertLat:      lat,
      alertLon:      lon,
      senderColor:   myColor || undefined,
      senderInitial: initialsFrom(myDisplayName || 'You'),
    });

    if (!requireNodeConnection()) {
      queueForRetry();
      return;
    }

    try {
      const pct = await readBatteryPct();
      const nodeBatteryPct = myNodeNum !== null
        ? useCrewStore.getState().members[myNodeNum]?.nodeBatteryPct
        : undefined;
      const myStatus = useNodeStore.getState().myStatus;
      const payload  = appendMessageMeta(text, {
        batteryPct: pct,
        nodeBatteryPct,
        name:       myDisplayName || undefined,
        status:     myStatus || undefined,
        alert:      true,
        alertLat:   lat,
        alertLon:   lon,
      });
      const packetId = await meshtasticService.sendMessage(payload, BROADCAST_ADDR, 0);
      useChatStore.getState().addOutgoing({
        id:            packetId,
        from:          myNodeNum ?? 0,
        to:            BROADCAST_ADDR,
        channel:       0,
        text,
        rxTime,
        batteryPct:    pct,
        isAlert:       true,
        alertLat:      lat,
        alertLon:      lon,
        senderColor:   myColor || undefined,
        senderInitial: initialsFrom(myDisplayName || 'You'),
      });
    } catch {
      queueForRetry(); // send failed after the connection check — don't lose it
    }
  }, [alertDraftCoord, pendingAlertText, myNodeNum, myDisplayName, myColor, setPendingAlertText]);

  const initialCenter: [number, number] = myMember?.lat != null && myMember?.lon != null
    ? [myMember.lon, myMember.lat]
    : DEFAULT_CENTER;

  const selectedMember = selectedNode !== null ? (members[selectedNode] ?? null) : null;

  return (
    <SafeAreaView style={styles.root}>
      {/* ── Header ─────────────────────────────────────────────── */}
      <View style={styles.header}>
        <View>
          <Text style={styles.headerTitle}>Group Map</Text>
          <Text style={styles.headerSub}>
            {locatedCount === 0
              ? 'No other members located yet'
              : `${locatedCount} other member${locatedCount !== 1 ? 's' : ''} located`}
          </Text>
        </View>
        <TouchableOpacity
          onPress={pingCrew}
          disabled={pingPending}
          activeOpacity={0.8}
          style={[styles.pingBtnWrap, pingPending && styles.pingBtnActive]}>
          <LinearGradient
            colors={pingPending ? [bg.surface, bg.surface] : [Colors.purpleDeep, '#3E1A87']}
            start={{ x: 0, y: 0 }}
            end={{ x: 1, y: 1 }}
            style={styles.pingBtn}>
            <Text style={[styles.pingBtnText, pingPending && styles.pingBtnTextActive]}>
              {pingPending ? 'Pinging…' : 'Ping Group'}
            </Text>
          </LinearGradient>
        </TouchableOpacity>
      </View>

      {/* ── Map ────────────────────────────────────────────────── */}
      <View style={styles.mapContainer}>
        <MapLibreGL.MapView
          ref={mapRef}
          style={styles.map}
          mapStyle={mapStyle}
          logoEnabled={false}
          attributionEnabled={false}
          compassEnabled
          onPress={handleMapPress}
          onRegionIsChanging={onRegionChange}
          onRegionDidChange={onRegionChange}>
          {/* defaultSettings ONLY — never live centerCoordinate/zoomLevel
              props (prop changes are treated as flight commands) */}
          <MapLibreGL.Camera
            ref={cameraRef}
            defaultSettings={{ centerCoordinate: initialCenter, zoomLevel: DEFAULT_ZOOM }}
          />

          {/* Send-flight dots — ALWAYS mounted (empty when idle) so the
              MapView's child order never changes */}
          <MapLibreGL.ShapeSource id="txFlight" shape={flightShape}>
            <MapLibreGL.CircleLayer
              id="txFlightDots"
              style={{
                circleRadius:  5,
                circleColor:   ['get', 'color'],
                circleOpacity: 0.95,
                circleBlur:    0.35,
              } as any}
            />
          </MapLibreGL.ShapeSource>

          {/* Member pins — one persistent MarkerView per positioned member.
              Overlaps are resolved by the collision solver (circles push
              apart, tail tips stay on the true coordinates). Unmounted while
              the tab is unfocused — see the isFocused note above. */}
          {isFocused && crewWithPos.map(m => {
            const isMe = m.nodeNum === myNodeNum;
            const down = !isMe && downNodes.has(m.nodeNum);
            const link: LinkState | undefined =
              isMe ? undefined : down ? 'down' : linkStateOf(m);
            return (
              <CrewMarkerView
                key={String(m.nodeNum)}
                member={m}
                isMe={isMe}
                myDisplayName={myDisplayName}
                myColor={myColor}
                hasUnread={!isMe && unreadNodes.has(m.nodeNum)}
                // Full opacity for live AND aging (yellow) — only a failed
                // transmission (red/down) fades the pin, until reconnected.
                opacity={down ? 0.45 : 1}
                link={link}
                onPress={handleMarkerTap}
              />
            );
          })}

          {/* Alert pins — placed (persisted) alerts plus the in-progress
              draft while the user is choosing where to drop one. */}
          {isFocused && Object.values(alerts).map(a => (
            <AlertMarkerView
              key={`alert-${a.id}`}
              id={a.id}
              lat={a.lat}
              lon={a.lon}
              onPress={handleAlertTap}
            />
          ))}
          {isFocused && alertDraftCoord && (
            <AlertMarkerView lat={alertDraftCoord[1]} lon={alertDraftCoord[0]} draft />
          )}
        </MapLibreGL.MapView>

        {/* Alert placement banner — shown while handing an alert off from Chat */}
        {pendingAlertText != null && (
          <View style={styles.alertBanner} pointerEvents="box-none">
            <View style={styles.alertBannerRow}>
              <Icon name="alert" size={18} color={semantic.yellow} />
              <Text style={styles.alertBannerText} numberOfLines={2}>
                {alertDraftCoord
                  ? 'Tap "Send Alert Here" to broadcast, or tap the map to move it.'
                  : 'Tap the map to place your alert.'}
              </Text>
              <TouchableOpacity
                onPress={cancelAlertPlacement}
                hitSlop={{ top: 10, bottom: 10, left: 10, right: 10 }}>
                <Icon name="close" size={20} color={Colors.textPrimary} />
              </TouchableOpacity>
            </View>
            {alertDraftCoord && (
              <TouchableOpacity
                style={styles.sendAlertBtn}
                activeOpacity={0.8}
                onPress={sendPlacedAlert}>
                <Text style={styles.sendAlertBtnText}>Send Alert Here</Text>
              </TouchableOpacity>
            )}
          </View>
        )}

        {/* Nodes nearby pill */}
        <NodesPill count={locatedCount} />

        {/* Center-on-me FAB */}
        <TouchableOpacity style={styles.fabWrap} onPress={centerOnMe} activeOpacity={0.8}>
          <LinearGradient
            colors={[Colors.purple, Colors.purpleDeep]}
            start={{ x: 0, y: 0 }}
            end={{ x: 1, y: 1 }}
            style={styles.fab}>
            <Icon name="center-map" size={22} color="#fff" />
          </LinearGradient>
        </TouchableOpacity>
      </View>

      {/* ── Crew pin pop-up ───────────────────────────────────── */}
      {selectedMember && (
        <CrewPinModal
          member={selectedMember}
          onClose={() => setSelectedNode(null)}
          onMessage={handleMessage}
        />
      )}

      {/* ── Alert pin pop-up ─────────────────────────────────── */}
      {selectedAlertId != null && alerts[selectedAlertId] && (
        <AlertDetailOverlay
          alert={alerts[selectedAlertId]!}
          onClose={() => setSelectedAlertId(null)}
          onDismiss={id => useAlertStore.getState().dismissAlert(id)}
        />
      )}

      {/* ── Bottom action bar ─────────────────────────────────── */}
      <View style={styles.actionBar} {...swipe}>
        <SOSButton />
        <MyStatusChip onPress={() => setStatusEditorOpen(true)} />
        <CrewListChip count={crewList.length} onPress={() => setSidebarOpen(true)} />
      </View>

      {/* Status editor — plain overlay, NOT a native Modal (stacking native
          Modals with the always-mounted ProfileScreen breaks on Android) */}
      {statusEditorOpen && (
        <StatusEditorOverlay onClose={() => setStatusEditorOpen(false)} />
      )}

      {/* Crew sidebar — same one Chat uses, reachable from the Map too */}
      <View
        style={StyleSheet.absoluteFill}
        pointerEvents={sidebarOpen ? 'box-none' : 'none'}>
        <CrewSidebar
          visible={sidebarOpen}
          onClose={() => setSidebarOpen(false)}
          onSelectMember={nodeNum => setProfileNode(nodeNum)}
          onSelectDM={handleMessage}
          onSelectGroup={() => navigation.navigate('Chat' as never)}
        />
      </View>

      {/* Profile modal (opened from the sidebar) */}
      <ProfileScreen
        visible={profileNode !== null}
        nodeNum={profileNode}
        onClose={() => setProfileNode(null)}
        onOpenDM={handleMessage}
        onFindOnMap={nodeNum => {
          setProfileNode(null);
          setMapFocus(nodeNum);
        }}
      />
    </SafeAreaView>
  );
}

// ─────────────────────────────────────────────────────────────────────────────
// My status chip + inline editor — status is set right here on the Map
// ─────────────────────────────────────────────────────────────────────────────

function MyStatusChip({ onPress }: { onPress: () => void }) {
  const myStatus = useNodeStore(s => s.myStatus);
  return (
    <TouchableOpacity
      style={styles.statusChip}
      activeOpacity={0.7}
      onPress={onPress}>
      <Text
        style={[styles.statusChipText, !myStatus && styles.statusChipPlaceholder]}
        numberOfLines={1}>
        {myStatus || 'Set status…'}
      </Text>
    </TouchableOpacity>
  );
}

function StatusEditorOverlay({ onClose }: { onClose: () => void }) {
  const myStatus    = useNodeStore(s => s.myStatus);
  const setMyStatus = useNodeStore(s => s.setMyStatus);
  const myNodeNum   = useNodeStore(s => s.myNodeNum);
  const [draft, setDraft] = useState(myStatus);

  const save = useCallback(async () => {
    // Status must broadcast to the crew — needs the node link
    if (!requireNodeConnection()) return;
    const trimmed = draft.trim().slice(0, STATUS_MAX_LEN);
    setMyStatus(trimmed);
    if (myNodeNum !== null) {
      useCrewStore.getState().setStatus(myNodeNum, trimmed);
    }
    onClose();
    // Broadcast immediately; empty string clears the status crew-wide.
    try {
      await meshtasticService.sendMessage(`\x00st:${trimmed}`, BROADCAST_ADDR, 0);
    } catch { /* not connected — applies locally, rides the next message's metadata */ }
  }, [draft, setMyStatus, myNodeNum, onClose]);

  return (
    <View style={StyleSheet.absoluteFill}>
      <Pressable style={styles.statusBackdrop} onPress={onClose} />
      <KeyboardAvoidingView
        behavior="padding"
        style={styles.statusSheetWrap}
        pointerEvents="box-none">
        <View style={styles.statusSheet}>
          <View style={styles.statusSheetHeader}>
            <Text style={styles.statusSheetTitle}>Set Status</Text>
            <Text style={styles.statusSheetCounter}>
              {draft.length}/{STATUS_MAX_LEN}
            </Text>
          </View>
          <TextInput
            style={styles.statusSheetInput}
            value={draft}
            onChangeText={t => setDraft(t.slice(0, STATUS_MAX_LEN))}
            maxLength={STATUS_MAX_LEN}
            placeholder="e.g. at the rail 🔊"
            placeholderTextColor={Colors.textMuted}
            autoFocus
            returnKeyType="send"
            onSubmitEditing={save}
          />
          <View style={styles.statusSheetActions}>
            <TouchableOpacity style={styles.statusCancelBtn} onPress={onClose} activeOpacity={0.7}>
              <Text style={styles.statusCancelText}>Cancel</Text>
            </TouchableOpacity>
            <TouchableOpacity style={styles.statusSendBtn} onPress={save} activeOpacity={0.8}>
              <Text style={styles.statusSendText}>Send</Text>
            </TouchableOpacity>
          </View>
        </View>
      </KeyboardAvoidingView>
    </View>
  );
}

// ─────────────────────────────────────────────────────────────────────────────
// Pin geometry — every crew member gets the same pin: glow rings + colored
// circle with initial + triangle tail whose tip sits on the GPS location.
// The circle can be displaced by the collision solver; the triangle stretches
// between the fixed tip and the displaced circle.
// ─────────────────────────────────────────────────────────────────────────────

const LM_H  = 104;
const LM_CY = 48;
const LM_R  = 28;
const LM_TIP_Y = LM_H - 13; // tail tip, in pin-content coordinates

// The circle's REST position sits at exactly (PULSE_RENDER_PAD, PULSE_RENDER_PAD)
// — the padded render box's own center — by construction of PULSE_RENDER_PAD.
// All circle-face content below is drawn in LOCAL coordinates relative to
// that point (0,0 = circle center), then the whole group is translated there
// (plus any collision offset) by a single animated SVG transform.
const PIN_ANCHOR_Y = (PULSE_RENDER_PAD - LM_CY + LM_TIP_Y) / PULSE_RENDER_SIZE;

// Triangle geometry in RENDER-BOX (canvas-absolute) coordinates:
const TRI_TIP_X  = PULSE_RENDER_PAD;
const TRI_TIP_Y  = PULSE_RENDER_PAD - LM_CY + LM_TIP_Y; // fixed tip
const TRI_HALF_W = 12;
// How far inside the circle the triangle's base sits, measured from the
// circle center along the circle→tip axis (matches the rest geometry).
const TRI_BASE_INSET = LM_R - 10;
// Rest distance from the tip up to the circle center — also the MINIMUM the
// collision physics may bring them together (tail never compresses under the
// circle; the circle swings around the tip instead).
const PIN_REST_AXIS = TRI_TIP_Y - PULSE_RENDER_PAD;

// Triangle tail path, shared by every pin type (crew + alert). Tip stays
// fixed at TRI_TIP_X/Y; the base is welded to the circle at (PULSE_RENDER_PAD
// + ox, PULSE_RENDER_PAD + oy), perpendicular to the tip→circle axis, so the
// two long sides are always exactly the same length (isosceles).
function pinTrianglePath(ox: number, oy: number): string {
  const circleCx = PULSE_RENDER_PAD + ox;
  const circleCy = PULSE_RENDER_PAD + oy;
  const axisX    = circleCx - TRI_TIP_X;
  const axisY    = circleCy - TRI_TIP_Y;
  const axisLen  = Math.hypot(axisX, axisY) || 1;
  const ux       = axisX / axisLen;
  const uy       = axisY / axisLen;
  const baseCx   = circleCx - ux * TRI_BASE_INSET;
  const baseCy   = circleCy - uy * TRI_BASE_INSET;
  const perpX    = -uy;
  const perpY    =  ux;
  return (
    `M ${(baseCx + perpX * TRI_HALF_W).toFixed(2)},${(baseCy + perpY * TRI_HALF_W).toFixed(2)}` +
    ` L ${(baseCx - perpX * TRI_HALF_W).toFixed(2)},${(baseCy - perpY * TRI_HALF_W).toFixed(2)}` +
    ` L ${TRI_TIP_X},${TRI_TIP_Y} Z`
  );
}

function darkenHex(hex: string, amount: number): string {
  const raw = hex.replace('#', '');
  if (raw.length !== 6) return hex;
  const r = parseInt(raw.slice(0, 2), 16);
  const g = parseInt(raw.slice(2, 4), 16);
  const b = parseInt(raw.slice(4, 6), 16);
  return `#${Math.round(r * (1 - amount)).toString(16).padStart(2, '0')}` +
         `${Math.round(g * (1 - amount)).toString(16).padStart(2, '0')}` +
         `${Math.round(b * (1 - amount)).toString(16).padStart(2, '0')}`;
}

const CONE_SIZE = 150;
const CONE_R    = CONE_SIZE / 2;
const CONE_LINE_Y = 4 - CONE_R; // local-y of the wedge's outer corners
const CONE_ARC_R  = CONE_R - 2;

// ─────────────────────────────────────────────────────────────────────────────
// CrewMarkerView — one persistent, memoized marker per member.
//
// The ENTIRE marker is a single <Svg> — one native view total. Earlier this
// nested three separate Reanimated.View layers (entrance, collision offset,
// pulse) inside the MapLibre MarkerView; stacking multiple independently
// Reanimated-managed native views inside a bridge-based custom native
// component (MarkerView) crashed with "specified child already has parent" —
// a Fabric/legacy-view reparenting race. Every animation here is expressed as
// SVG attribute updates instead (group transforms, radii, opacities), which
// never create or move a native view — just redraws inside the one canvas.
//
// The only OTHER native view is a plain (non-Reanimated) TouchableOpacity for
// tap handling, positioned via ordinary React state, not springs.
// ─────────────────────────────────────────────────────────────────────────────

interface CrewMarkerProps {
  member:        CrewMember;
  isMe:          boolean;
  myDisplayName: string;
  myColor:       string;
  hasUnread:     boolean;
  opacity:       number;
  link?:         LinkState; // undefined for self — no link to your own node
  onPress:       (nodeNum: number) => void;
}

const CrewMarkerView = React.memo(
  function CrewMarkerView({ member, isMe, myDisplayName, myColor, hasUnread, opacity, link, onPress }: CrewMarkerProps) {
    const name     = isMe
      ? (myDisplayName || member.longName || member.shortName || '??')
      : (member.longName || member.shortName || '??');
    const rawColor = isMe ? myColor : member.color;
    const dotColor = (rawColor && rawColor.startsWith('#') && rawColor.length >= 7)
      ? rawColor : colorFromNodeId(member.nodeNum);
    const letters     = initialsFrom(name);
    const accentColor = darkenHex(dotColor, 0.28);
    const coord: [number, number] = [member.lon!, member.lat!];

    // Entrance: invisible hold (MapLibre parks fresh MarkerViews at the screen
    // origin for a few frames), then spring in. Opacity ramps with the scale's
    // progress so the pin fades in as it grows.
    const [entered, setEntered] = useState(false);
    useEffect(() => {
      const t = setTimeout(() => setEntered(true), 120);
      return () => clearTimeout(t);
    }, []);
    const entScale   = useSpringNumber(entered ? 1 : 0.6, 180, 15);
    const entOpacity = entered ? Math.max(0, Math.min(1, (entScale - 0.6) / 0.4)) : 0;

    // Collision offset from the solver, softened by local springs — pins
    // "give" on contact and relax back upright when space opens.
    const offTarget = usePinOffsets(s => s.offsets[member.nodeNum]);
    const rawOx = useSpringNumber(offTarget?.x ?? 0, 150, 15);
    const rawOy = useSpringNumber(offTarget?.y ?? 0, 150, 15);

    // Minimum tail length: the circle may swing around the fixed tip and
    // stretch away from it, but never get CLOSER than its rest distance —
    // otherwise the triangle compresses and the pin vanishes under the circle.
    // Enforced on the rendered values so even spring overshoot can't violate it.
    let ox = rawOx, oy = rawOy;
    {
      const vx  = rawOx;                 // tip→circle-center vector (canvas)
      const vy  = rawOy - PIN_REST_AXIS; // circle rest sits PIN_REST_AXIS above the tip
      const len = Math.hypot(vx, vy);
      if (len < PIN_REST_AXIS) {
        if (len < 0.01) {
          ox = 0; oy = 0; // degenerate (circle exactly on tip) — snap to rest
        } else {
          const s = PIN_REST_AXIS / len;
          ox = vx * s;
          oy = vy * s + PIN_REST_AXIS;
        }
      }
    }

    // Triangle: tip pinned to the anchor point, base welded to the circle.
    // EQUAL-SIDES CONSTRAINT enforced by pinTrianglePath — the base center
    // sits ON the tip→circle-center axis and runs perpendicular to it, so the
    // two long sides always stretch and shrink strictly together.
    const triD = pinTrianglePath(ox, oy);

    const touchSize = (LM_R + 4) * 2;

    return (
      <MapLibreGL.MarkerView coordinate={coord} anchor={{ x: 0.5, y: PIN_ANCHOR_Y }}>
        <View style={{ width: PULSE_RENDER_SIZE, height: PULSE_RENDER_SIZE, opacity }} pointerEvents="box-none">
          <Svg
            width={PULSE_RENDER_SIZE}
            height={PULSE_RENDER_SIZE}
            style={StyleSheet.absoluteFill}
            pointerEvents="none">
            <Path d={triD} fill={accentColor} opacity={entOpacity} />

            <G transform={`translate(${(PULSE_RENDER_PAD + ox).toFixed(2)}, ${(PULSE_RENDER_PAD + oy).toFixed(2)})`}>
              {isMe && <HeadingWedge dotColor={dotColor} />}
              <PulseRing nodeNums={[member.nodeNum]} />
              <G transform={`scale(${entScale.toFixed(3)})`} opacity={entOpacity}>
                <PinFace
                  letters={letters}
                  dotColor={dotColor}
                  accentColor={accentColor}
                  hasUnread={!isMe && hasUnread}
                  deliveryNodeNum={isMe ? undefined : member.nodeNum}
                  link={link}
                />
              </G>
            </G>
          </Svg>

          {/* Tap target rides with the (springed) circle position */}
          {!isMe && (
            <TouchableOpacity
              style={{
                position:     'absolute',
                left:          PULSE_RENDER_PAD - touchSize / 2 + ox,
                top:           PULSE_RENDER_PAD - touchSize / 2 + oy,
                width:         touchSize,
                height:        touchSize,
                borderRadius:  touchSize / 2,
              }}
              activeOpacity={0.6}
              onPress={() => onPress(member.nodeNum)}
            />
          )}
        </View>
      </MapLibreGL.MarkerView>
    );
  },
  (prev, next) => {
    const a = prev.member, b = next.member;
    return (
      a.lat               === b.lat               &&
      a.lon               === b.lon               &&
      a.longName          === b.longName          &&
      a.shortName         === b.shortName         &&
      a.color             === b.color             &&
      a.status            === b.status            &&
      a.snr               === b.snr               &&
      a.positionUpdatedAt === b.positionUpdatedAt &&
      prev.isMe           === next.isMe           &&
      prev.myDisplayName  === next.myDisplayName  &&
      prev.myColor        === next.myColor        &&
      prev.hasUnread      === next.hasUnread      &&
      prev.opacity        === next.opacity        &&
      prev.link           === next.link
    );
  },
);

// ─────────────────────────────────────────────────────────────────────────────
// AlertMarkerView — a location-pinned alert, same single-SVG/mount-hold
// engineering as CrewMarkerView (one native view, no Reanimated) so it can't
// reintroduce the marker-reparenting crash. No collision physics: alerts
// don't currently push against crew pins or each other, so the tail always
// sits at its rest geometry (pinTrianglePath(0, 0)).
// ─────────────────────────────────────────────────────────────────────────────

interface AlertMarkerProps {
  id?:    number; // omitted for the not-yet-sent draft pin
  lat:    number;
  lon:    number;
  draft?: boolean; // semi-transparent, not yet confirmed/sent
  // Stable callback (like CrewMarkerView's handleMarkerTap) — passing an
  // inline arrow per-item here would give this memoized component a new
  // prop identity every parent render, defeating React.memo and forcing a
  // full re-render (SVG rebuild) of every alert pin on every MapScreen
  // re-render (zoom changes, staleTick, incoming packets, etc.).
  onPress?: (id: number) => void;
}

const AlertMarkerView = React.memo(function AlertMarkerView({ id, lat, lon, draft, onPress }: AlertMarkerProps) {
  const dotColor    = semantic.yellow;
  const accentColor = darkenHex(dotColor, 0.28);
  const coord: [number, number] = [lon, lat];

  // Same entrance hold as crew pins — MapLibre parks fresh MarkerViews at the
  // screen origin for a few frames before assigning their real position.
  const [entered, setEntered] = useState(false);
  useEffect(() => {
    const t = setTimeout(() => setEntered(true), 120);
    return () => clearTimeout(t);
  }, []);
  const entScale   = useSpringNumber(entered ? 1 : 0.6, 180, 15);
  const entOpacity = entered ? Math.max(0, Math.min(1, (entScale - 0.6) / 0.4)) : 0;

  const triD       = pinTrianglePath(0, 0);
  const touchSize  = (LM_R + 4) * 2;
  const boxOpacity = draft ? 0.55 : 1;

  return (
    <MapLibreGL.MarkerView coordinate={coord} anchor={{ x: 0.5, y: PIN_ANCHOR_Y }}>
      <View style={{ width: PULSE_RENDER_SIZE, height: PULSE_RENDER_SIZE, opacity: boxOpacity }} pointerEvents="box-none">
        <Svg
          width={PULSE_RENDER_SIZE}
          height={PULSE_RENDER_SIZE}
          style={StyleSheet.absoluteFill}
          pointerEvents="none">
          <Path d={triD} fill={accentColor} opacity={entOpacity} />
          <G transform={`translate(${PULSE_RENDER_PAD}, ${PULSE_RENDER_PAD})`}>
            <G transform={`scale(${entScale.toFixed(3)})`} opacity={entOpacity}>
              <Circle cx={0} cy={0} r={LM_R + 12} fill={dotColor} opacity={0.05} />
              <Circle cx={0} cy={0} r={LM_R + 8}  fill={dotColor} opacity={0.10} />
              <Circle cx={0} cy={0} r={LM_R + 4}  fill={dotColor} opacity={0.18} />
              <Circle cx={0} cy={0} r={LM_R + 2}  fill={dotColor} opacity={0.28} />
              <Circle cx={0} cy={0} r={LM_R + 2}  fill={accentColor} />
              <Circle cx={0} cy={0} r={LM_R}      fill={dotColor} />
              <SvgText x={0} y={9} textAnchor="middle" fill="#1A1400" fontSize={24} fontWeight="bold">
                !
              </SvgText>
            </G>
          </G>
        </Svg>

        {/* Placed alerts are tappable (opens details); the draft pin isn't —
            the map's own onPress is what moves it. */}
        {!draft && onPress && id != null && (
          <TouchableOpacity
            style={{
              position:     'absolute',
              left:          PULSE_RENDER_PAD - touchSize / 2,
              top:           PULSE_RENDER_PAD - touchSize / 2,
              width:         touchSize,
              height:        touchSize,
              borderRadius:  touchSize / 2,
            }}
            activeOpacity={0.6}
            onPress={() => onPress(id)}
          />
        )}
      </View>
    </MapLibreGL.MarkerView>
  );
});

// The circle face of a pin: glow rings, unread halo, delivery ring, link dot,
// initial. Pure SVG, drawn at LOCAL (0,0) — the parent group's transform
// places it at the circle's actual position. All blinking is plain state from
// useOscillator; subscribing to the delivery store here re-renders only this
// small SVG subtree.
function PinFace({ letters, dotColor, accentColor, hasUnread, deliveryNodeNum, link }: {
  letters:          string;
  dotColor:         string;
  accentColor:      string;
  hasUnread:        boolean;
  deliveryNodeNum?: number;
  link?:            LinkState;
}) {
  const delivery = useDeliveryStore(
    s => (deliveryNodeNum != null ? s.states[deliveryNodeNum] : undefined),
  );

  const haloOsc = useOscillator(hasUnread, 1800);
  const sendOsc = useOscillator(delivery === 'sending', 900);

  const deliveryColor = delivery === 'ok'   ? semantic.green
                      : delivery === 'fail' ? semantic.red
                      : '#E9D5FF'; // sending — pale lavender pulse
  const deliveryOpacity = delivery === 'sending' ? 0.25 + 0.7 * sendOsc : 1;

  return (
    <>
      <Circle cx={0} cy={0} r={LM_R + 12} fill={dotColor} opacity={0.05} />
      <Circle cx={0} cy={0} r={LM_R + 8}  fill={dotColor} opacity={0.10} />
      <Circle cx={0} cy={0} r={LM_R + 4}  fill={dotColor} opacity={0.18} />
      <Circle cx={0} cy={0} r={LM_R + 2}  fill={dotColor} opacity={0.28} />

      {hasUnread && (
        <Circle cx={0} cy={0} r={LM_R + 5 + 5 * haloOsc} fill="none"
          stroke={dotColor} strokeWidth={2} opacity={0.2 + 0.45 * haloOsc} />
      )}

      <Circle cx={0} cy={0} r={LM_R + 2} fill={accentColor} />
      <Circle cx={0} cy={0} r={LM_R}     fill={dotColor} />

      {/* Delivery status ring — sits just outside the accent ring */}
      {delivery && (
        <Circle cx={0} cy={0} r={LM_R + 5} fill="none"
          stroke={deliveryColor} strokeWidth={3} opacity={deliveryOpacity} />
      )}

      {/* Connection dot — persistent link health on the circle's shoulder:
          green = heard < 5 min, yellow = quiet, red = send failed */}
      {link && (
        <>
          <Circle cx={20} cy={-20} r={7} fill={bg.header} />
          <Circle
            cx={20} cy={-20} r={5}
            fill={link === 'live' ? semantic.green : link === 'aging' ? semantic.yellow : semantic.red}
          />
        </>
      )}

      <SvgText
        x={0}
        y={8}
        textAnchor="middle"
        fill="#fff"
        fontSize={21}
        fontWeight="bold">
        {letters}
      </SvgText>
    </>
  );
}

// ─────────────────────────────────────────────────────────────────────────────
// Heading wedge — which way the phone is facing, relative to the MAP:
// rotation = compass heading − map bearing. Radial gradient fades the beam to
// fully transparent at its outer edge. Pure SVG (own rotated <G>), drawn at
// LOCAL (0,0) inside the marker's outer (translated) group.
// ─────────────────────────────────────────────────────────────────────────────

function HeadingWedge({ dotColor }: { dotColor: string }) {
  const heading    = useHeading();
  const mapBearing = useMapBearing(s => s.bearing);

  // Direction on screen = where the phone points minus how the map is rotated
  const rotation = ((heading - mapBearing) % 360 + 360) % 360;
  const gradientId = `coneFade-${dotColor.replace('#', '')}`;

  return (
    <G transform={`rotate(${Math.round(rotation)})`}>
      <Defs>
        <RadialGradient id={gradientId} cx="50%" cy="50%" r="50%">
          <Stop offset="0%"   stopColor={dotColor} stopOpacity={0.45} />
          <Stop offset="45%"  stopColor={dotColor} stopOpacity={0.3} />
          <Stop offset="100%" stopColor={dotColor} stopOpacity={0} />
        </RadialGradient>
      </Defs>
      {/* Wedge points "up" (screen-up before rotation) from local origin */}
      <Path
        d={`M 0,0 L ${-30},${CONE_LINE_Y} A ${CONE_ARC_R},${CONE_ARC_R} 0 0 1 30,${CONE_LINE_Y} Z`}
        fill={`url(#${gradientId})`}
      />
    </G>
  );
}

function NodesPill({ count }: { count: number }) {
  if (count === 0) return null;
  return (
    <View style={styles.nodesPill} pointerEvents="none">
      <View style={styles.nodesPillDot} />
      <Text style={styles.nodesPillText}>
        {count} {count === 1 ? 'node' : 'nodes'} nearby
      </Text>
    </View>
  );
}

// ─────────────────────────────────────────────────────────────────────────────
// Crew count chip
// ─────────────────────────────────────────────────────────────────────────────

function CrewListChip({ count, onPress }: { count: number; onPress: () => void }) {
  return (
    <TouchableOpacity style={styles.crewChip} onPress={onPress} activeOpacity={0.7}>
      <Text style={styles.crewChipCount}>{count}</Text>
      <Text style={styles.crewChipLabel}>members</Text>
    </TouchableOpacity>
  );
}

// ─────────────────────────────────────────────────────────────────────────────
// Alert pin pop-up — sender, text, relative time, and a LOCAL-only dismiss
// (clears from this phone's map; teammates keep theirs until they dismiss).
// ─────────────────────────────────────────────────────────────────────────────

function timeAgo(rxTimeSec: number): string {
  const s = Math.max(0, Math.floor(Date.now() / 1000) - rxTimeSec);
  if (s < 30) return 'Just now';
  if (s < 60) return `${s} secs ago`;
  const m = Math.floor(s / 60);
  if (m < 60) return `${m} min${m !== 1 ? 's' : ''} ago`;
  const h = Math.floor(m / 60);
  if (h < 24) return `${h} hour${h !== 1 ? 's' : ''} ago`;
  const d = Math.floor(h / 24);
  return `${d} day${d !== 1 ? 's' : ''} ago`;
}

function AlertDetailOverlay({ alert, onClose, onDismiss }: {
  alert:     MapAlert;
  onClose:   () => void;
  onDismiss: (id: number) => void;
}) {
  return (
    <View style={StyleSheet.absoluteFillObject} pointerEvents="box-none">
      <Pressable style={styles.statusBackdrop} onPress={onClose} />
      <View style={styles.alertDetailWrap} pointerEvents="box-none">
        <Pressable style={[styles.alertDetailCard, shadow.overlay]} onPress={e => e.stopPropagation()}>
          <View style={styles.alertDetailHeader}>
            <View style={styles.alertDetailIconWrap}>
              <Icon name="alert" size={20} color={semantic.yellow} />
            </View>
            <View style={styles.headerTextAlert}>
              <Text style={styles.alertDetailSender} numberOfLines={1}>{alert.senderName}</Text>
              <Text style={styles.alertDetailAgo}>{timeAgo(alert.rxTime)}</Text>
            </View>
            <TouchableOpacity
              onPress={onClose}
              hitSlop={{ top: 12, bottom: 12, left: 12, right: 12 }}
              style={styles.closeBtnAlert}>
              <Icon name="close" size={18} color={Colors.textMuted} />
            </TouchableOpacity>
          </View>

          <Text style={styles.alertDetailText}>{alert.text}</Text>

          <TouchableOpacity
            style={styles.dismissAlertBtn}
            activeOpacity={0.8}
            onPress={() => { onDismiss(alert.id); onClose(); }}>
            <Text style={styles.dismissAlertBtnText}>Dismiss from Map</Text>
          </TouchableOpacity>
        </Pressable>
      </View>
    </View>
  );
}

// ─────────────────────────────────────────────────────────────────────────────
// Styles
// ─────────────────────────────────────────────────────────────────────────────

const styles = StyleSheet.create({
  root: { flex: 1, backgroundColor: Colors.bg },

  header: {
    flexDirection:     'row',
    alignItems:        'center',
    justifyContent:    'space-between',
    paddingHorizontal:  spacing.lg,
    paddingVertical:    spacing.md,
    backgroundColor:   Colors.bgHeader,
    borderBottomColor: Colors.borderSub,
    borderBottomWidth:  1,
  },
  headerTitle: { color: Colors.textPrimary, fontSize: themeFontSize.xl, fontWeight: themeFontWeight.bold, lineHeight: 24 },
  headerSub:   { color: Colors.textMuted,   fontSize: themeFontSize.sm, lineHeight: 17, marginTop: 2 },

  pingBtnWrap:     { borderRadius: themeRadius.lg, overflow: 'hidden' },
  pingBtnActive:   { opacity: 0.6 },
  pingBtn: {
    paddingHorizontal: spacing.md,
    paddingVertical:    spacing.sm,
  },
  pingBtnText:       { color: Colors.lavender, fontSize: themeFontSize.md, fontWeight: themeFontWeight.semibold, lineHeight: 19 },
  pingBtnTextActive: { color: Colors.textMuted },

  mapContainer: { flex: 1 },
  map:          { flex: 1 },

  alertBanner: {
    position:          'absolute',
    top:                spacing.md,
    left:               spacing.md,
    right:              spacing.md,
    backgroundColor:   themeMap.overlay,
    borderRadius:       themeRadius.lg,
    borderWidth:        1,
    borderColor:       semantic.yellow,
    padding:            spacing.md,
  },
  alertBannerRow: {
    flexDirection:  'row',
    alignItems:     'center',
    gap:             spacing.sm,
  },
  alertBannerText: {
    flex:       1,
    color:      Colors.textPrimary,
    fontSize:   themeFontSize.sm,
    lineHeight: 17,
  },
  sendAlertBtn: {
    marginTop:       spacing.sm,
    minHeight:        44,
    borderRadius:     themeRadius.md,
    backgroundColor: semantic.yellow,
    alignItems:      'center',
    justifyContent:  'center',
  },
  sendAlertBtnText: { color: '#1A1400', fontSize: themeFontSize.lg, fontWeight: themeFontWeight.bold },

  fabWrap: {
    position:     'absolute',
    bottom:        spacing.lg,
    right:         spacing.lg,
    borderRadius:  themeRadius.xl,
    overflow:     'hidden',
    shadowColor:  Colors.purple,
    shadowOffset: { width: 0, height: 0 },
    shadowOpacity: 0.55,
    shadowRadius:  10,
    elevation:     6,
  },
  fab: {
    width:           48,
    height:          48,
    alignItems:      'center',
    justifyContent:  'center',
  },

  actionBar: {
    flexDirection:     'row',
    alignItems:        'center',
    justifyContent:    'space-around',
    paddingHorizontal:  spacing.lg,
    paddingVertical:    spacing.md,
    backgroundColor:   Colors.bgHeader,
    borderTopColor:    Colors.borderSub,
    borderTopWidth:     1,
  },

  statusChip: {
    backgroundColor:   Colors.bgCard,
    borderRadius:       themeRadius.xl,
    paddingHorizontal:  spacing.lg,
    paddingVertical:    spacing.sm + 2,
    borderWidth:        1,
    borderColor:       Colors.borderSub,
    minWidth:           110,
    maxWidth:           160,
    minHeight:          44,
    alignItems:        'center',
    justifyContent:    'center',
  },
  statusChipText: {
    color:      Colors.lavender,
    fontSize:   themeFontSize.md,
    fontWeight: themeFontWeight.semibold,
    lineHeight: 19,
  },
  statusChipPlaceholder: { color: Colors.textMuted },

  statusBackdrop: {
    ...StyleSheet.absoluteFillObject,
    backgroundColor: 'rgba(0,0,0,0.5)',
  },
  statusSheetWrap: {
    position: 'absolute',
    left:      0,
    right:     0,
    bottom:    0,
  },
  statusSheet: {
    backgroundColor:      Colors.bgHeader,
    borderTopLeftRadius:  themeRadius.xl,
    borderTopRightRadius: themeRadius.xl,
    borderTopWidth:       1,
    borderTopColor:       Colors.borderSub,
    paddingHorizontal:    spacing.xl,
    paddingTop:           spacing.lg,
    paddingBottom:        spacing.xxl,
  },
  statusSheetHeader: {
    flexDirection:  'row',
    alignItems:     'center',
    justifyContent: 'space-between',
    marginBottom:    spacing.md,
  },
  statusSheetTitle:   { color: Colors.textPrimary, fontSize: themeFontSize.lg, fontWeight: themeFontWeight.bold, lineHeight: 22 },
  statusSheetCounter: { color: Colors.textMuted, fontSize: themeFontSize.sm, fontVariant: ['tabular-nums'] },
  statusSheetInput: {
    backgroundColor:   bg.surface,
    borderRadius:       themeRadius.md,
    borderWidth:        1,
    borderColor:       Colors.borderSub,
    paddingHorizontal:  spacing.lg,
    paddingVertical:    spacing.md,
    color:             Colors.textPrimary,
    fontSize:           themeFontSize.lg,
    marginBottom:       spacing.md,
  },
  statusSheetActions: {
    flexDirection: 'row',
    gap:            spacing.md,
  },
  statusCancelBtn: {
    flex:            1,
    alignItems:     'center',
    justifyContent: 'center',
    minHeight:       48,
    borderRadius:    themeRadius.md,
    borderWidth:     1,
    borderColor:    Colors.borderSub,
  },
  statusCancelText: { color: Colors.textMuted, fontSize: themeFontSize.lg, fontWeight: themeFontWeight.semibold },
  statusSendBtn: {
    flex:            1,
    alignItems:     'center',
    justifyContent: 'center',
    minHeight:       48,
    borderRadius:    themeRadius.md,
    backgroundColor: Colors.purpleDeep,
  },
  statusSendText: { color: '#fff', fontSize: themeFontSize.lg, fontWeight: themeFontWeight.bold },

  crewChip:      { alignItems: 'center', justifyContent: 'center', paddingHorizontal: spacing.md, minWidth: 48, minHeight: 48 },
  crewChipCount: { color: Colors.purple, fontSize: themeFontSize.xxl, fontWeight: themeFontWeight.heavy, lineHeight: 28 },
  crewChipLabel: { color: Colors.textMuted, fontSize: themeFontSize.xs, lineHeight: 14 },

  alertDetailWrap: {
    position:       'absolute',
    left:            0,
    right:           0,
    top:             0,
    bottom:          0,
    alignItems:     'center',
    justifyContent: 'center',
    paddingHorizontal: spacing.xxl,
  },
  alertDetailCard: {
    width:           '100%',
    maxWidth:         340,
    backgroundColor: themeMap.overlay,
    borderRadius:     themeRadius.lg,
    borderWidth:      1,
    borderColor:     semantic.yellow,
    padding:          spacing.lg,
  },
  alertDetailHeader: {
    flexDirection: 'row',
    alignItems:    'center',
    gap:            spacing.md,
    marginBottom:   spacing.md,
  },
  alertDetailIconWrap: {
    width:           40,
    height:          40,
    borderRadius:    20,
    backgroundColor: 'rgba(250, 204, 21, 0.15)',
    alignItems:      'center',
    justifyContent:  'center',
  },
  headerTextAlert: { flex: 1, minWidth: 0 },
  alertDetailSender: {
    color:      Colors.textPrimary,
    fontSize:   themeFontSize.lg,
    fontWeight: themeFontWeight.bold,
    lineHeight: 22,
  },
  alertDetailAgo: {
    color:      Colors.textMuted,
    fontSize:   themeFontSize.sm,
    lineHeight: 17,
    marginTop:   2,
  },
  closeBtnAlert: { padding: spacing.xs },
  alertDetailText: {
    color:        Colors.textPrimary,
    fontSize:     themeFontSize.lg,
    lineHeight:   22,
    marginBottom:  spacing.lg,
  },
  dismissAlertBtn: {
    alignItems:      'center',
    justifyContent:  'center',
    minHeight:        48,
    borderRadius:     themeRadius.md,
    borderWidth:      1,
    borderColor:     semantic.yellow,
  },
  dismissAlertBtnText: { color: semantic.yellow, fontSize: themeFontSize.lg, fontWeight: themeFontWeight.bold },

  nodesPill: {
    position:          'absolute',
    top:                spacing.md,
    right:              spacing.md,
    flexDirection:     'row',
    alignItems:        'center',
    gap:                6,
    backgroundColor:  themeMap.overlay,
    borderRadius:       themeRadius.xl,
    borderWidth:         1,
    borderColor:       themeBorder.accent,
    paddingHorizontal:  spacing.md,
    paddingVertical:     6,
  },
  nodesPillDot:  { width: 7, height: 7, borderRadius: 3.5, backgroundColor: Colors.purple },
  nodesPillText: { color: Colors.lavender, fontSize: themeFontSize.sm, fontWeight: themeFontWeight.semibold, lineHeight: 17 },
});
