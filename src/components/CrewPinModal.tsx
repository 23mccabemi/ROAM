import React from 'react';
import { View, Text, TouchableOpacity, Pressable, StyleSheet } from 'react-native';

import IdentityCircle from './IdentityCircle';
import Icon from './icons/Icon';
import type { CrewMember } from '../store/crewStore';
import { useHopStore } from '../store/hopStore';
import { useDeliveryStore } from '../store/deliveryStore';
import { linkStateOf } from '../utils/staleness';
import { semantic, map as themeMap, bg } from '../utils/theme';
import { Colors } from '../utils/colors';
import {
  fontSize as themeFontSize, fontWeight as themeFontWeight,
  radius as themeRadius, spacing, shadow,
} from '../utils/theme';

interface Props {
  member:    CrewMember | null;
  onClose:   () => void;
  onMessage: (nodeNum: number) => void;
}

/** "Updated 3 mins ago" from a Date.now()-based timestamp. */
function updatedAgo(ms?: number): string {
  if (ms == null) return 'No location yet';
  const s = Math.floor((Date.now() - ms) / 1000);
  if (s < 30)    return 'Updated just now';
  if (s < 60)    return `Updated ${s} secs ago`;
  const m = Math.floor(s / 60);
  if (m < 60)    return `Updated ${m} min${m !== 1 ? 's' : ''} ago`;
  const h = Math.floor(m / 60);
  return `Updated ${h} hour${h !== 1 ? 's' : ''} ago`;
}

export default function CrewPinModal({ member, onClose, onMessage }: Props) {
  // Hooks before the null guard — hooks must run unconditionally
  const hopsUsed = useHopStore(s => (member ? s.paths[member.nodeNum]?.hopsUsed : undefined));
  const isDown   = useDeliveryStore(s => (member ? s.down.has(member.nodeNum) : false));

  if (!member) return null;

  const name   = member.longName || member.shortName || `#${member.nodeNum.toString(16).toUpperCase()}`;
  const nodeId = `!${member.nodeNum.toString(16).padStart(8, '0')}`;

  const link = isDown ? 'down' : linkStateOf(member);
  const linkLabel = link === 'live'  ? 'Live'
                  : link === 'aging' ? 'Quiet (5+ min)'
                  : 'Unreachable';
  const linkColor = link === 'live'  ? semantic.green
                  : link === 'aging' ? semantic.yellow
                  : semantic.red;
  const routeLabel = hopsUsed != null && hopsUsed > 0
    ? `${hopsUsed} hop${hopsUsed !== 1 ? 's' : ''} via mesh`
    : 'Direct';

  // Plain absolutely-positioned overlay rather than RN's native <Modal>.
  // MapScreen can have this mounted at the same time as ProfileScreen's Modal
  // (always rendered, just visibility-toggled) — stacking multiple native
  // Modals is a known Android bug where content renders collapsed at (0,0)
  // while the modal's window still swallows all touches, i.e. exactly a
  // "stuck in the top-left corner, can't tap anything else" glitch. A normal
  // View in the regular tree has no such native-window conflict and is
  // guaranteed to lay out (and center) correctly.
  return (
    <View style={StyleSheet.absoluteFillObject} pointerEvents="box-none">
      <Pressable style={styles.backdrop} onPress={onClose}>
        {/* stopPropagation so taps inside the card don't dismiss */}
        <Pressable style={[styles.card, shadow.overlay]} onPress={e => e.stopPropagation()}>
          {/* Header — identity circle + name */}
          <View style={styles.headerRow}>
            <IdentityCircle
              nodeNum={member.nodeNum}
              name={name}
              size={48}
              colorOverride={member.color}
            />
            <View style={styles.headerText}>
              <Text style={styles.name} numberOfLines={1}>{name}</Text>
              {member.status ? (
                <Text style={styles.status} numberOfLines={1}>{member.status}</Text>
              ) : null}
            </View>
            <TouchableOpacity
              onPress={onClose}
              hitSlop={{ top: 12, bottom: 12, left: 12, right: 12 }}
              style={styles.closeBtn}>
              <Icon name="close" size={18} color={Colors.textMuted} />
            </TouchableOpacity>
          </View>

          {/* Stats */}
          <View style={styles.statsBlock}>
            <StatRow label="Node" value={nodeId} />
            <View style={styles.statRow}>
              <Text style={styles.statLabel}>Signal</Text>
              <View style={styles.signalValue}>
                <View style={[styles.signalDot, { backgroundColor: linkColor }]} />
                <Text style={styles.statValue}>{linkLabel}</Text>
              </View>
            </View>
            <StatRow label="Route" value={routeLabel} />
            <StatRow
              label="Node Battery"
              value={member.nodeBatteryPct != null ? `${member.nodeBatteryPct}%` : '—'}
            />
            <StatRow
              label="Phone Battery"
              value={member.batteryPct != null ? `${member.batteryPct}%` : '—'}
            />
          </View>

          <Text style={styles.updatedAgo}>{updatedAgo(member.positionUpdatedAt)}</Text>

          <TouchableOpacity
            style={styles.messageBtn}
            activeOpacity={0.8}
            onPress={() => onMessage(member.nodeNum)}>
            <Icon name="chat" size={18} color="#fff" />
            <Text style={styles.messageBtnText}>Message</Text>
          </TouchableOpacity>
        </Pressable>
      </Pressable>
    </View>
  );
}

function StatRow({ label, value }: { label: string; value: string }) {
  return (
    <View style={styles.statRow}>
      <Text style={styles.statLabel}>{label}</Text>
      <Text style={styles.statValue}>{value}</Text>
    </View>
  );
}

const styles = StyleSheet.create({
  backdrop: {
    flex:              1,
    backgroundColor:   'rgba(0,0,0,0.5)',
    alignItems:        'center',
    justifyContent:    'center',
    paddingHorizontal: spacing.xxl,
  },
  card: {
    width:           '100%',
    maxWidth:         340,
    backgroundColor: themeMap.overlay, // semi-transparent over the map, theme-aware
    borderRadius:     themeRadius.lg,
    borderWidth:      1,
    borderColor:     Colors.borderSub,
    padding:          spacing.lg,
  },

  headerRow: {
    flexDirection: 'row',
    alignItems:    'center',
    gap:            spacing.md,
    marginBottom:   spacing.md,
  },
  headerText: { flex: 1, minWidth: 0 },
  name: {
    color:      Colors.textPrimary,
    fontSize:   themeFontSize.xl,
    fontWeight: themeFontWeight.bold,
    lineHeight: 24,
  },
  status: {
    color:      Colors.lavender,
    fontSize:   themeFontSize.md,
    lineHeight: 19,
    marginTop:   2,
  },
  closeBtn: { padding: spacing.xs },

  statsBlock: {
    backgroundColor:  bg.elevated,
    borderRadius:      themeRadius.md,
    paddingHorizontal: spacing.md,
    marginBottom:      spacing.md,
  },
  statRow: {
    flexDirection:     'row',
    alignItems:        'center',
    justifyContent:    'space-between',
    paddingVertical:    spacing.sm + 2,
    borderBottomColor: Colors.borderSub,
    borderBottomWidth: StyleSheet.hairlineWidth,
  },
  statLabel: { color: Colors.textMuted, fontSize: themeFontSize.md, lineHeight: 19 },
  signalValue: { flexDirection: 'row', alignItems: 'center', gap: 6 },
  signalDot:   { width: 8, height: 8, borderRadius: 4 },
  statValue: {
    color:       Colors.textPrimary,
    fontSize:    themeFontSize.md,
    fontWeight:  themeFontWeight.semibold,
    lineHeight:  19,
    fontVariant: ['tabular-nums'],
  },

  updatedAgo: {
    color:        Colors.textMuted,
    fontSize:     themeFontSize.sm,
    lineHeight:   17,
    textAlign:   'center',
    marginBottom: spacing.md,
  },

  messageBtn: {
    flexDirection:   'row',
    alignItems:      'center',
    justifyContent:  'center',
    gap:              spacing.sm,
    backgroundColor: Colors.purpleDeep,
    borderRadius:     themeRadius.md,
    paddingVertical:  spacing.md,
    minHeight:        48, // large tap target — dark/crowded environment
  },
  messageBtnText: { color: '#fff', fontSize: themeFontSize.lg, fontWeight: themeFontWeight.bold },
});
