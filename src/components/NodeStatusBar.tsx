import React, { useEffect, useRef } from 'react';
import { Text, Animated, StyleSheet, TouchableOpacity, View } from 'react-native';
import { useNavigation } from '@react-navigation/native';
import Svg, { Rect } from 'react-native-svg';

import { useNodeStore } from '../store/nodeStore';
import { useCrewStore } from '../store/crewStore';
import { Colors } from '../utils/colors';
import { semantic, fontSize as themeFontSize, fontWeight as themeFontWeight } from '../utils/theme';

export default function NodeStatusBar() {
  const connectionState = useNodeStore(s => s.connectionState);
  const myNodeNum       = useNodeStore(s => s.myNodeNum);
  const nodeBattery     = useCrewStore(s =>
    myNodeNum !== null ? s.members[myNodeNum]?.nodeBatteryPct : undefined,
  );
  const navigation = useNavigation();

  const pulse = useRef(new Animated.Value(1)).current;

  // Pulse dot when connecting or scanning
  const isTransient = connectionState === 'connecting' || connectionState === 'scanning';

  useEffect(() => {
    if (!isTransient) {
      pulse.setValue(1);
      return;
    }
    const anim = Animated.loop(
      Animated.sequence([
        Animated.timing(pulse, { toValue: 0.25, duration: 600, useNativeDriver: true }),
        Animated.timing(pulse, { toValue: 1,    duration: 600, useNativeDriver: true }),
      ]),
    );
    anim.start();
    return () => anim.stop();
  }, [isTransient, pulse]);

  const isConnected = connectionState === 'connected';

  const dotColor = isConnected
    ? semantic.green
    : ({
        connecting:   Colors.connecting,
        scanning:     Colors.connecting,
        disconnected: Colors.disconnected,
        error:        Colors.error,
      }[connectionState] ?? Colors.disconnected);

  const label = isConnected
    ? 'Node Connected'
    : isTransient
      ? 'Connecting to node…'
      : 'No node — tap to connect';

  function handlePress() {
    if (!isConnected) {
      // @ts-ignore — Settings tab is in the bottom navigator
      navigation.navigate('Settings');
    }
  }

  return (
    <TouchableOpacity
      style={styles.bar}
      onPress={handlePress}
      activeOpacity={isConnected ? 1 : 0.7}>
      <Animated.View style={[styles.dot, { backgroundColor: dotColor, opacity: pulse }]} />
      <Text style={styles.label}>{label}</Text>
      {isConnected && nodeBattery != null && (
        <View style={styles.batteryWrap}>
          <BatteryIcon pct={nodeBattery} />
          <Text style={[styles.batteryText, nodeBattery <= 15 && styles.batteryTextLow]}>
            {nodeBattery}%
          </Text>
        </View>
      )}
    </TouchableOpacity>
  );
}

// ── 4-bar battery icon ────────────────────────────────────────────────────────
// >75% = 4 bars, >50% = 3, >25% = 2, >15% = 1, ≤15% = one small RED bar.

function BatteryIcon({ pct }: { pct: number }) {
  const W = 27, H = 14;
  const isLow = pct <= 15;
  const bars  = isLow ? 1 : pct > 75 ? 4 : pct > 50 ? 3 : pct > 25 ? 2 : 1;
  const barColor = isLow ? semantic.red : Colors.lavender;

  // Shell interior (inside the 1.3 stroke): x 2.3..21.7, y 2.8..11.2.
  // Bars are laid out to fill that region exactly, centered both ways.
  const SHELL_X = 1,   SHELL_Y = 1.5;
  const SHELL_W = 22,  SHELL_H = 11;
  const BAR_W   = 3.7, BAR_GAP = 1.1;
  const BAR_H   = 7;
  const BARS_TOTAL_W = 4 * BAR_W + 3 * BAR_GAP; // 17.9
  const BAR_X0  = SHELL_X + (SHELL_W - BARS_TOTAL_W) / 2; // centered horizontally
  const BAR_Y   = SHELL_Y + (SHELL_H - BAR_H) / 2;        // centered vertically

  return (
    <Svg width={W} height={H}>
      {/* Shell */}
      <Rect x={SHELL_X} y={SHELL_Y} width={SHELL_W} height={SHELL_H} rx={2.5}
        stroke={Colors.textMuted} strokeWidth={1.3} fill="none" />
      {/* Terminal nub */}
      <Rect x={SHELL_X + SHELL_W + 1} y={H / 2 - 2.2} width={2} height={4.4} rx={1}
        fill={Colors.textMuted} />
      {/* Charge bars — low battery shows one stubby red bar */}
      {Array.from({ length: bars }).map((_, i) => (
        <Rect
          key={i}
          x={BAR_X0 + i * (BAR_W + BAR_GAP)}
          y={BAR_Y}
          width={isLow ? 2.8 : BAR_W}
          height={BAR_H}
          rx={1}
          fill={barColor}
        />
      ))}
    </Svg>
  );
}

const styles = StyleSheet.create({
  bar: {
    flexDirection:    'row',
    alignItems:       'center',
    justifyContent:   'center',
    backgroundColor:  Colors.bgHeader,
    borderBottomWidth: 1,
    borderBottomColor: Colors.borderSub,
    paddingVertical:   6,
    gap:               8,
  },
  dot: {
    width:        8,
    height:       8,
    borderRadius: 4,
  },
  label: {
    color:      Colors.textMuted,
    fontSize:   themeFontSize.sm,
    fontWeight: themeFontWeight.medium,
    lineHeight: 17,
  },
  batteryWrap: {
    flexDirection: 'row',
    alignItems:    'center',
    gap:            5,
    marginLeft:     4,
  },
  batteryText: {
    color:       Colors.textMuted,
    fontSize:    themeFontSize.sm,
    fontWeight:  themeFontWeight.medium,
    lineHeight:  17,
    fontVariant: ['tabular-nums'],
  },
  batteryTextLow: { color: semantic.red },
});
