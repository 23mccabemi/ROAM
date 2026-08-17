import React from 'react';
import { View, Text, TouchableOpacity, StyleSheet } from 'react-native';
import type { Message } from '../store/chatStore';
import { useCrewStore } from '../store/crewStore';
import { Colors } from '../utils/colors';
import { accent, semantic, fontSize as themeFontSize, fontWeight as themeFontWeight, spacing } from '../utils/theme';
import { BROADCAST_ADDR } from '../utils/constants';
import { colorFromNodeId } from '../utils/identity';
import IdentityCircle from './IdentityCircle';
import Icon from './icons/Icon';

interface Props {
  message:        Message;
  isOwn:          boolean;
  senderName:     string;
  senderNodeNum:  number;
  colorOverride?: string;
  onAvatarPress:  () => void;
  isFirstInRun?:  boolean;
  isLastInRun?:   boolean;
}

export default function MessageBubble({
  message,
  isOwn,
  senderName,
  senderNodeNum,
  colorOverride,
  onAvatarPress,
  isFirstInRun = true,
  isLastInRun  = true,
}: Props) {
  const time = new Date(message.rxTime * 1000).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' });
  // Prefer the snapshot baked into the message at send/receive time — keeps
  // history visually stable even if the sender later changes their color/name
  // or drops off the mesh. Falls back to a live lookup for older messages
  // saved before this field existed.
  const senderColor = message.senderColor ?? colorOverride ?? colorFromNodeId(senderNodeNum);

  const isGroupMsg = message.to === BROADCAST_ADDR;
  const showGroupDots = isOwn && isGroupMsg && (message.expectedNodes?.length ?? 0) > 0;

  const avatar = (
    <TouchableOpacity
      onPress={onAvatarPress}
      hitSlop={{ top: 8, bottom: 8, left: 8, right: 8 }}>
      <IdentityCircle
        nodeNum={senderNodeNum}
        name={senderName || '??'}
        size={32}
        colorOverride={senderColor}
        lettersOverride={message.senderInitial}
      />
    </TouchableOpacity>
  );

  return (
    <View style={[styles.row, isOwn ? styles.rowOwn : styles.rowOther, !isFirstInRun && styles.rowGrouped]}>
      {!isOwn && (
        isLastInRun ? avatar : <View style={styles.avatarSpacer} />
      )}

      <View style={[styles.bubbleCol, isOwn ? styles.bubbleColOwn : styles.bubbleColOther]}>

        {!isOwn && isFirstInRun && (
          <Text style={[styles.senderName, { color: senderColor }]} numberOfLines={1}>
            {senderName}
          </Text>
        )}
        {showGroupDots && (
          <GroupDeliveryDots message={message} />
        )}
        <View style={[
          styles.bubble,
          isOwn ? styles.bubbleOwn : styles.bubbleOther,
          message.isAlert && styles.bubbleAlert,
        ]}>
          {message.isAlert && (
            <View style={styles.alertTag}>
              <Icon name="alert" size={12} color={semantic.yellow} />
              <Text style={styles.alertTagText}>ALERT</Text>
            </View>
          )}
          <Text style={isOwn ? styles.textOwn : styles.text}>{message.text}</Text>
          <View style={styles.meta}>
            {/* Own bubble is always deep purple → light text; other bubble is
                a themed surface → themed muted text (readable in light mode) */}
            <Text style={isOwn ? styles.timeOwn : styles.timeOther}>{time}</Text>
            {isOwn && !showGroupDots && (
              <StatusIcon status={message.status} />
            )}
          </View>
        </View>
      </View>

    </View>
  );
}

// ── Group delivery dots ───────────────────────────────────────────────────────

const MAX_VISIBLE_DOTS = 6;

function GroupDeliveryDots({ message }: { message: Message }) {
  const members = useCrewStore(s => s.members);
  const expected = message.expectedNodes ?? [];
  const acked    = new Set(message.ackedNodes ?? []);
  const timedOut = message.status !== 'sending';

  const visible = expected.slice(0, MAX_VISIBLE_DOTS);
  const overflow = expected.length - MAX_VISIBLE_DOTS;

  return (
    <View style={dotStyles.row}>
      {visible.map(nodeNum => {
        const member  = members[nodeNum];
        const color   = member?.color ?? colorFromNodeId(nodeNum);
        const isAcked = acked.has(nodeNum);
        const isFailed = timedOut && !isAcked;
        const opacity  = !timedOut && !isAcked ? 0.35 : 1;

        return (
          <View key={nodeNum} style={[dotStyles.dot, { backgroundColor: color, opacity }]}>
            {isFailed && (
              <View style={dotStyles.slashWrap} pointerEvents="none">
                <View style={dotStyles.slash} />
              </View>
            )}
          </View>
        );
      })}
      {overflow > 0 && (
        <Text style={dotStyles.overflow}>+{overflow}</Text>
      )}
    </View>
  );
}

// ── Single status icon (DMs + own group msgs with no crew snapshot) ───────────

function StatusIcon({ status }: { status: Message['status'] }) {
  if (status === 'queued')    return <Icon name="clock"       size={13} color="rgba(196,181,253,0.65)" />;
  if (status === 'sending')   return <Icon name="status-dot"  size={10} color="rgba(196,181,253,0.65)" />;
  if (status === 'delivered') return <Icon name="check"       size={13} color="rgba(196,181,253,0.65)" />;
  return                             <Icon name="x-fail"      size={13} color={Colors.pink} />;
}

// ── Styles ────────────────────────────────────────────────────────────────────

const styles = StyleSheet.create({
  row: {
    flexDirection:     'row',
    alignItems:        'flex-end',
    paddingHorizontal:  10,
    paddingVertical:     4,
    gap:                 8,
  },
  rowGrouped: { paddingTop: 1 },
  rowOwn:     { justifyContent: 'flex-end' },
  rowOther:   { justifyContent: 'flex-start' },
  avatarSpacer: { width: 32 },

  bubbleCol: {
    maxWidth: '72%',
  },
  bubbleColOwn:   { alignItems: 'flex-end' },
  bubbleColOther: { alignItems: 'flex-start' },

  bubble: {
    borderRadius:      18,
    paddingHorizontal: 14,
    paddingVertical:   10,
  },
  bubbleOwn:   { backgroundColor: accent.dark },
  bubbleOther: { backgroundColor: Colors.bgCard },
  bubbleAlert: { borderWidth: 1.5, borderColor: semantic.yellow },

  alertTag: {
    flexDirection: 'row',
    alignItems:    'center',
    gap:            4,
    marginBottom:   4,
  },
  alertTagText: {
    color:         semantic.yellow,
    fontSize:      themeFontSize.xs,
    fontWeight:    themeFontWeight.heavy,
    letterSpacing: 1,
  },

  // Own bubble background is always deep purple regardless of theme
  textOwn: {
    fontSize:   themeFontSize.lg,
    color:      '#fff',
    lineHeight: 22,
  },
  text: {
    fontSize:   themeFontSize.lg,
    color:      Colors.textPrimary,
    lineHeight: 22,
  },

  senderName: {
    fontSize:     themeFontSize.xs,
    fontWeight:   themeFontWeight.semibold,
    marginBottom: 3,
    paddingLeft:  14,
  },

  meta: {
    flexDirection:  'row',
    justifyContent: 'flex-end',
    alignItems:     'center',
    marginTop:       4,
    gap:             5,
  },
  timeOwn:   { fontSize: themeFontSize.xs, color: 'rgba(255,255,255,0.55)' },
  timeOther: { fontSize: themeFontSize.xs, color: Colors.textMuted },
});

const DOT_SIZE = 9;

const dotStyles = StyleSheet.create({
  row: {
    flexDirection:  'row',
    alignItems:     'center',
    gap:             spacing.xs,
    marginBottom:    spacing.xs,
    paddingRight:    spacing.xs,
  },
  dot: {
    width:        DOT_SIZE,
    height:       DOT_SIZE,
    borderRadius: DOT_SIZE / 2,
    overflow:     'hidden',
  },
  slashWrap: {
    ...StyleSheet.absoluteFillObject,
    alignItems:     'center',
    justifyContent: 'center',
  },
  slash: {
    position:         'absolute',
    width:             1.5,
    height:            DOT_SIZE + 2,
    backgroundColor:  semantic.red,
    transform:        [{ rotate: '45deg' }],
  },
  overflow: {
    color:      Colors.textMuted,
    fontSize:    themeFontSize.xs - 1,
    fontWeight: '700',
  },
});
