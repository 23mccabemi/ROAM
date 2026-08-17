import React, { useEffect, useRef, useState } from 'react';
import {
  View, Text, TouchableOpacity, ScrollView,
  StyleSheet, Animated, Dimensions, Pressable, Modal, Alert,
} from 'react-native';
import QRCode from 'react-native-qrcode-svg';

import { useCrewStore } from '../store/crewStore';
import { useChatStore } from '../store/chatStore';
import { useNodeStore } from '../store/nodeStore';
import { useAlertStore } from '../store/alertStore';
import { Colors } from '../utils/colors';
import { fontSize as themeFontSize, fontWeight as themeFontWeight, radius as themeRadius, spacing } from '../utils/theme';
import { BROADCAST_ADDR } from '../utils/constants';
import IdentityCircle from './IdentityCircle';
import Icon from './icons/Icon';
import { getStoredCrewCode, getStoredKey, encodeQRPayload, clearKey } from '../services/crypto';

const SIDEBAR_W = Dimensions.get('window').width * 0.78;

interface Props {
  visible:        boolean;
  onClose:        () => void;
  onSelectMember: (nodeNum: number) => void;
  onSelectDM:     (nodeNum: number) => void;
  onSelectGroup:  () => void;
}

export default function CrewSidebar({ visible, onClose, onSelectMember, onSelectDM, onSelectGroup }: Props) {
  const translateX      = useRef(new Animated.Value(-SIDEBAR_W)).current;
  const backdropOpacity = useRef(new Animated.Value(0)).current;
  const [showInvite, setShowInvite] = useState(false);

  useEffect(() => {
    Animated.parallel([
      Animated.timing(translateX, {
        toValue:         visible ? 0 : -SIDEBAR_W,
        duration:        260,
        useNativeDriver: true,
      }),
      Animated.timing(backdropOpacity, {
        toValue:         visible ? 1 : 0,
        duration:        220,
        useNativeDriver: true,
      }),
    ]).start();
  }, [visible, translateX, backdropOpacity]);

  const members     = useCrewStore(s => s.members);
  const messages    = useChatStore(s => s.messages);
  const unreadNodes = useChatStore(s => s.unreadNodes);
  const unreadGroup = useChatStore(s => s.unreadGroup);
  const mutedNodes  = useChatStore(s => s.mutedNodes);
  const groupMuted  = useChatStore(s => s.groupMuted);
  const toggleMuteNode  = useChatStore(s => s.toggleMuteNode);
  const toggleMuteGroup = useChatStore(s => s.toggleMuteGroup);
  const myNodeNum   = useNodeStore(s => s.myNodeNum);

  function handleLeave() {
    Alert.alert(
      'Leave Group?',
      'This clears your group key, message history, and remembered members. You will need a new code or QR to rejoin.',
      [
        { text: 'Cancel', style: 'cancel' },
        {
          text: 'Leave',
          style: 'destructive',
          onPress: () => {
            onClose();
            clearKey();
            useChatStore.getState().clearMessages();
            // Crew membership is persisted indefinitely now (that's the point —
            // members stay remembered while offline), so it must be explicitly
            // wiped here or the next crew you join would inherit this one's roster.
            useCrewStore.getState().clearMembers();
            useNodeStore.getState().setCrewKeySet(false);
            useAlertStore.getState().clearAlerts();
          },
        },
      ],
    );
  }

  // Single pass over messages: one entry per DM partner with their most recent
  // message, sorted newest-first.
  const dmThreads = React.useMemo(() => {
    const latest = new Map<number, (typeof messages)[number]>();
    for (const m of messages) {
      if (m.to === BROADCAST_ADDR || m.kind === 'color-change') continue;
      const other = m.from === myNodeNum ? m.to : m.from;
      if (other === myNodeNum || other === 0) continue;
      const prev = latest.get(other);
      if (!prev || m.rxTime > prev.rxTime) latest.set(other, m);
    }
    return [...latest.entries()]
      .map(([nodeNum, lastMsg]) => ({ nodeNum, lastMsg }))
      .sort((a, b) => b.lastMsg.rxTime - a.lastMsg.rxTime);
  }, [messages, myNodeNum]);

  const crewList = Object.values(members).filter(m => m.nodeNum !== myNodeNum);

  return (
    <>
      <Animated.View
        style={[styles.backdrop, { opacity: backdropOpacity }]}
        pointerEvents={visible ? 'auto' : 'none'}>
        <Pressable style={StyleSheet.absoluteFill} onPress={onClose} />
      </Animated.View>

      <InviteModal visible={showInvite} onClose={() => setShowInvite(false)} />

      <Animated.View style={[styles.sidebar, { transform: [{ translateX }] }]}>
        <View style={styles.header}>
          <Text style={styles.headerTitle}>ROAM</Text>
          <TouchableOpacity onPress={onClose} hitSlop={{ top: 12, bottom: 12, left: 12, right: 12 }} style={styles.closeBtn}>
            <Icon name="close" size={20} color={Colors.textMuted} />
          </TouchableOpacity>
        </View>

        <ScrollView style={styles.scroll} showsVerticalScrollIndicator={false}>
          <Text style={styles.sectionLabel}>GROUP</Text>
          <TouchableOpacity
            style={styles.actionRow}
            onPress={() => setShowInvite(true)}>
            <View style={styles.actionIcon}>
              <Icon name="qr" size={20} color={Colors.purple} />
            </View>
            <Text style={styles.actionLabel}>Invite to Group</Text>
            <Icon name="chevron-right" size={20} color={Colors.purple} />
          </TouchableOpacity>

          {/* ── Chats: group + DM threads, each with a mute bell ── */}
          <Text style={[styles.sectionLabel, { marginTop: 12 }]}>CHATS</Text>

          <TouchableOpacity
            style={styles.dmRow}
            activeOpacity={0.7}
            onPress={() => { onClose(); onSelectGroup(); }}>
            <View style={styles.groupIcon}>
              <Icon name="users" size={20} color={Colors.purple} />
            </View>
            <View style={styles.memberInfo}>
              <Text style={styles.memberName}>Group Chat</Text>
              <Text style={styles.dmPreview} numberOfLines={1}>Everyone in the group</Text>
            </View>
            {unreadGroup > 0 && (
              <View style={styles.unreadBadge}>
                <Text style={styles.unreadBadgeText}>{unreadGroup > 99 ? '99+' : unreadGroup}</Text>
              </View>
            )}
            <MuteBell muted={groupMuted} onToggle={toggleMuteGroup} />
          </TouchableOpacity>

          {dmThreads.map(({ nodeNum, lastMsg }) => {
            const m    = members[nodeNum];
            const name = m?.longName || m?.shortName || `#${nodeNum.toString(16).toUpperCase()}`;
            return (
              <TouchableOpacity
                key={nodeNum}
                style={styles.dmRow}
                activeOpacity={0.7}
                onPress={() => { onClose(); onSelectDM(nodeNum); }}>
                <IdentityCircle
                  nodeNum={nodeNum}
                  name={name}
                  size={40}
                  colorOverride={m?.color}
                />
                <View style={styles.memberInfo}>
                  <Text style={styles.memberName} numberOfLines={1}>{name}</Text>
                  <Text style={styles.dmPreview} numberOfLines={1}>{lastMsg.text}</Text>
                </View>
                {unreadNodes.has(nodeNum) && <View style={styles.unreadDot} />}
                <MuteBell muted={mutedNodes.has(nodeNum)} onToggle={() => toggleMuteNode(nodeNum)} />
              </TouchableOpacity>
            );
          })}

          {/* ── Crew members ── */}
          <Text style={[styles.sectionLabel, { marginTop: 20 }]}>MEMBERS</Text>
          {crewList.length === 0 ? (
            <Text style={styles.emptyText}>{'No members nearby yet.\nThey\'ll appear once they\'re on the mesh.'}</Text>
          ) : (
            crewList.map(member => (
              <TouchableOpacity
                key={member.nodeNum}
                style={styles.memberRow}
                activeOpacity={0.7}
                onPress={() => { onClose(); onSelectMember(member.nodeNum); }}>
                <IdentityCircle
                  nodeNum={member.nodeNum}
                  name={member.longName || member.shortName || '??'}
                  size={40}
                  colorOverride={member.color}
                />
                <View style={styles.memberInfo}>
                  <Text style={styles.memberName} numberOfLines={1}>
                    {member.longName || member.shortName || `#${member.nodeNum.toString(16).toUpperCase()}`}
                  </Text>
                  <View style={styles.memberMetaRow}>
                    {member.status
                      ? <Text style={styles.memberMeta} numberOfLines={1}>{member.status}</Text>
                      : null}
                    {member.batteryPct !== undefined
                      ? <><Icon name="battery" size={13} color={Colors.textMuted} /><Text style={styles.memberMeta}>{member.batteryPct}%</Text></>
                      : !member.status
                        ? <Text style={styles.memberMeta}>No battery info</Text>
                        : null}
                  </View>
                </View>
                <Icon name="chevron-right" size={20} color={Colors.purple} />
              </TouchableOpacity>
            ))
          )}

          <View style={{ height: 16 }} />
        </ScrollView>

        {/* Leave Crew — fixed at bottom of sidebar */}
        <View style={styles.leaveRow}>
          <TouchableOpacity onPress={handleLeave} style={styles.leaveBtn}>
            <Icon name="log-out" size={18} color={Colors.pink} />
            <Text style={styles.leaveBtnText}>Leave Group</Text>
          </TouchableOpacity>
        </View>
      </Animated.View>
    </>
  );
}

// ── Mute bell toggle ─────────────────────────────────────────────────────────

function MuteBell({ muted, onToggle }: { muted: boolean; onToggle: () => void }) {
  return (
    <TouchableOpacity
      onPress={onToggle}
      hitSlop={{ top: 10, bottom: 10, left: 10, right: 10 }}
      style={styles.muteBtn}>
      <Icon
        name={muted ? 'bell-off' : 'bell'}
        size={18}
        color={muted ? Colors.textMuted : Colors.purple}
      />
    </TouchableOpacity>
  );
}

// ── Invite modal ─────────────────────────────────────────────────────────────

function InviteModal({ visible, onClose }: { visible: boolean; onClose: () => void }) {
  const crewCode = getStoredCrewCode();
  const keyB64   = getStoredKey();
  const qrValue  = keyB64 ? encodeQRPayload(keyB64) : null;

  // Format code as "123 456" for readability
  const formattedCode = crewCode
    ? `${crewCode.slice(0, 3)} ${crewCode.slice(3)}`
    : '— — —';

  return (
    <Modal
      visible={visible}
      transparent
      animationType="fade"
      onRequestClose={onClose}>
      <Pressable style={inviteStyles.backdrop} onPress={onClose}>
        <Pressable style={inviteStyles.sheet} onPress={e => e.stopPropagation()}>
          <View style={inviteStyles.header}>
            <Text style={inviteStyles.title}>Invite to Group</Text>
            <TouchableOpacity onPress={onClose} hitSlop={{ top: 12, bottom: 12, left: 12, right: 12 }}>
              <Icon name="close" size={20} color={Colors.textMuted} />
            </TouchableOpacity>
          </View>

          {qrValue ? (
            <View style={inviteStyles.qrWrap}>
              <QRCode
                value={qrValue}
                size={200}
                color="#fff"
                backgroundColor={Colors.bgCard}
              />
            </View>
          ) : (
            <View style={inviteStyles.qrPlaceholder}>
              <Text style={inviteStyles.noKeyText}>No group key set</Text>
            </View>
          )}

          <Text style={inviteStyles.orLabel}>or enter this code</Text>

          <View style={inviteStyles.codeBox}>
            <Text style={inviteStyles.codeText}>{formattedCode}</Text>
          </View>

          <Text style={inviteStyles.hint}>
            Scan the QR code or type the code in the app to join this group's channel.
          </Text>
        </Pressable>
      </Pressable>
    </Modal>
  );
}

const inviteStyles = StyleSheet.create({
  backdrop: {
    flex:            1,
    backgroundColor: 'rgba(0,0,0,0.7)',
    alignItems:      'center',
    justifyContent:  'center',
    paddingHorizontal: 24,
  },
  sheet: {
    width:           '100%',
    backgroundColor: Colors.bgHeader,
    borderRadius:     20,
    padding:          24,
    borderWidth:       1,
    borderColor:      Colors.borderSub,
    alignItems:       'center',
  },
  header: {
    flexDirection:  'row',
    alignItems:     'center',
    justifyContent: 'space-between',
    width:          '100%',
    marginBottom:    20,
  },
  title: {
    color:      Colors.textPrimary,
    fontSize:   themeFontSize.xl,
    fontWeight: themeFontWeight.bold,
  },
  qrWrap: {
    padding:         16,
    backgroundColor: Colors.bgCard,
    borderRadius:    12,
    marginBottom:    20,
  },
  qrPlaceholder: {
    width:           200,
    height:          200,
    backgroundColor: Colors.bgCard,
    borderRadius:    12,
    alignItems:      'center',
    justifyContent:  'center',
    marginBottom:    20,
  },
  noKeyText: {
    color:    Colors.textMuted,
    fontSize: themeFontSize.md,
  },
  orLabel: {
    color:        Colors.textMuted,
    fontSize:     themeFontSize.md,
    marginBottom:  12,
  },
  codeBox: {
    backgroundColor:  Colors.bgCard,
    borderRadius:      12,
    paddingVertical:   14,
    paddingHorizontal: 32,
    marginBottom:      16,
    borderWidth:        1,
    borderColor:       Colors.borderSub,
  },
  codeText: {
    color:         Colors.textPrimary,
    fontSize:       themeFontSize.xxxl,
    fontWeight:    themeFontWeight.heavy,
    letterSpacing:  8,
    fontVariant:   ['tabular-nums'],
  },
  hint: {
    color:     Colors.textMuted,
    fontSize:  themeFontSize.sm,
    textAlign: 'center',
    lineHeight: 18,
  },
});

// ── Sidebar styles ────────────────────────────────────────────────────────────

const styles = StyleSheet.create({
  backdrop: {
    ...StyleSheet.absoluteFillObject,
    backgroundColor: 'rgba(0,0,0,0.55)',
    zIndex: 10,
  },

  sidebar: {
    position:         'absolute',
    left:              0,
    top:               0,
    bottom:            0,
    width:             SIDEBAR_W,
    backgroundColor:   Colors.bgHeader,
    borderRightColor:  Colors.borderSub,
    borderRightWidth:  1,
    zIndex:            11,
  },

  header: {
    flexDirection:     'row',
    alignItems:        'center',
    justifyContent:    'space-between',
    paddingHorizontal:  20,
    paddingVertical:    18,
    borderBottomColor: Colors.borderSub,
    borderBottomWidth:  1,
  },
  headerTitle: { color: Colors.purple, fontSize: themeFontSize.lg, fontWeight: themeFontWeight.heavy, letterSpacing: 1 },
  closeBtn:    { padding: 4 },

  scroll: { flex: 1 },

  sectionLabel: {
    color:             Colors.purple,
    fontSize:          themeFontSize.xs,
    fontWeight:        themeFontWeight.bold,
    letterSpacing:      1,
    paddingHorizontal:  20,
    paddingTop:         20,
    paddingBottom:       8,
  },

  actionRow: {
    flexDirection:     'row',
    alignItems:        'center',
    paddingHorizontal:  16,
    paddingVertical:    14,
    borderBottomColor: Colors.borderSub,
    borderBottomWidth: StyleSheet.hairlineWidth,
    gap:               12,
  },
  actionIcon: {
    width:           38,
    height:          38,
    borderRadius:    10,
    backgroundColor: Colors.bgCard,
    alignItems:      'center',
    justifyContent:  'center',
  },
  actionLabel: {
    flex:       1,
    color:      Colors.textPrimary,
    fontSize:   themeFontSize.base,
    fontWeight: themeFontWeight.semibold,
  },

  memberRow: {
    flexDirection:     'row',
    alignItems:        'center',
    paddingHorizontal:  16,
    paddingVertical:    12,
    borderBottomColor: Colors.borderSub,
    borderBottomWidth: StyleSheet.hairlineWidth,
    gap:               12,
  },
  dmRow: {
    flexDirection:     'row',
    alignItems:        'center',
    paddingHorizontal:  16,
    paddingVertical:    12,
    borderBottomColor: Colors.borderSub,
    borderBottomWidth: StyleSheet.hairlineWidth,
    gap:               12,
  },

  memberInfo:    { flex: 1, minWidth: 0 },
  memberName:    { color: Colors.textPrimary, fontSize: themeFontSize.base, fontWeight: themeFontWeight.semibold, lineHeight: 20 },
  memberMetaRow: { flexDirection: 'row', alignItems: 'center', gap: 4, marginTop: 3 },
  memberMeta:    { color: Colors.textMuted, fontSize: themeFontSize.sm, lineHeight: 17 },
  dmPreview:     { color: Colors.textMuted, fontSize: themeFontSize.sm, lineHeight: 17, marginTop: 2 },

  groupIcon: {
    width:           40,
    height:          40,
    borderRadius:    20,
    backgroundColor: Colors.bgCard,
    borderWidth:     1,
    borderColor:     Colors.borderSub,
    alignItems:      'center',
    justifyContent:  'center',
  },
  muteBtn: { padding: spacing.xs },
  unreadDot: {
    width:           10,
    height:          10,
    borderRadius:     5,
    backgroundColor: Colors.purple,
  },
  unreadBadge: {
    minWidth:          20,
    height:            20,
    borderRadius:      10,
    backgroundColor:  Colors.purple,
    alignItems:       'center',
    justifyContent:   'center',
    paddingHorizontal:  5,
  },
  unreadBadgeText: { color: '#fff', fontSize: themeFontSize.xs, fontWeight: themeFontWeight.bold },

  emptyText: {
    color:             Colors.textMuted,
    fontSize:          themeFontSize.md,
    paddingHorizontal:  20,
    paddingVertical:    12,
  },

  leaveRow: {
    borderTopColor:   Colors.borderSub,
    borderTopWidth:   StyleSheet.hairlineWidth,
    paddingVertical:  spacing.md,
    paddingHorizontal: spacing.xl,
  },
  leaveBtn: {
    flexDirection:     'row',
    alignItems:        'center',
    justifyContent:    'center',
    gap:                spacing.sm,
    borderWidth:        1,
    borderColor:       Colors.pink,
    borderRadius:      themeRadius.lg,
    paddingVertical:   spacing.md,
    paddingHorizontal: spacing.xl,
  },
  leaveBtnText: {
    color:      Colors.pink,
    fontSize:   themeFontSize.md,
    fontWeight: themeFontWeight.semibold,
  },
});
