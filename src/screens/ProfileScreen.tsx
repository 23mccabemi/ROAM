import React, { useState, useEffect, useCallback } from 'react';
import {
  Modal, View, Text, TouchableOpacity, ScrollView,
  StyleSheet, SafeAreaView, ActivityIndicator, Alert,
} from 'react-native';

import { useCrewStore } from '../store/crewStore';
import { useChatStore } from '../store/chatStore';
import { useNodeStore, requireNodeConnection } from '../store/nodeStore';
import { meshtasticService } from '../services/meshtastic';
import { haversineDistance } from '../utils/haversine';
import { Colors } from '../utils/colors';
import IdentityCircle from '../components/IdentityCircle';
import Icon from '../components/icons/Icon';
import { mergeRetiredIdentity } from '../services/identityMerge';

interface Props {
  visible:       boolean;
  nodeNum:       number | null;
  onClose:       () => void;
  onOpenDM:      (nodeNum: number) => void;
  onFindOnMap?:  (nodeNum: number) => void;
}

function timeSince(unixSecs: number): string {
  const s = Math.floor(Date.now() / 1000) - unixSecs;
  if (s < 5)     return 'Just now';
  if (s < 60)    return `${s}s ago`;
  if (s < 3600)  return `${Math.floor(s / 60)}m ago`;
  if (s < 86400) return `${Math.floor(s / 3600)}h ago`;
  return `${Math.floor(s / 86400)}d ago`;
}

function formatDist(meters: number): string {
  if (meters < 1000) return `${Math.round(meters)} m`;
  return `${(meters / 1000).toFixed(1)} km`;
}

export default function ProfileScreen({ visible, nodeNum, onClose, onOpenDM, onFindOnMap }: Props) {
  const [pingCooldown, setPingCooldown] = useState(0);
  const [pinging,      setPinging]      = useState(false);
  const [mergePickerOpen, setMergePickerOpen] = useState(false);

  const member     = useCrewStore(s => nodeNum !== null ? s.members[nodeNum]  : undefined);
  const allMembers = useCrewStore(s => s.members);
  const myNodeNum  = useNodeStore(s => s.myNodeNum);
  const myPosition = useCrewStore(s => myNodeNum !== null ? s.members[myNodeNum] : undefined);
  const messages   = useChatStore(s => s.messages);

  // Manual merge candidates — anyone else in the crew (this is the fallback
  // for when the automatic retire+claim handshake never happened, e.g. the
  // old node died before it could announce anything).
  const mergeCandidates = Object.values(allMembers).filter(m => m.nodeNum !== nodeNum);

  const theirMessages = messages
    .filter(m => m.from === nodeNum || (m.to === nodeNum && m.from === myNodeNum))
    .sort((a, b) => a.rxTime - b.rxTime);

  let distanceStr = 'Unknown';
  if (
    myPosition?.lat != null && myPosition?.lon != null &&
    member?.lat     != null && member?.lon     != null
  ) {
    const m = haversineDistance(myPosition.lat, myPosition.lon, member.lat, member.lon);
    distanceStr = formatDist(m);
  }

  useEffect(() => {
    if (pingCooldown <= 0) return;
    const t = setTimeout(() => setPingCooldown(c => c - 1), 1000);
    return () => clearTimeout(t);
  }, [pingCooldown]);

  const handlePing = useCallback(async () => {
    if (!nodeNum || pingCooldown > 0 || pinging) return;
    if (!requireNodeConnection()) {
      // This screen is a native Modal, which would cover the root-level
      // connect popup — close it so the popup is actually visible.
      onClose();
      return;
    }
    setPinging(true);
    try {
      await meshtasticService.sendMessage('\x00PING', nodeNum, 0);
      setPingCooldown(60);
    } catch { /* not connected */ }
    setPinging(false);
  }, [nodeNum, pingCooldown, pinging, onClose]);

  const handleDM = useCallback(() => {
    if (!nodeNum) return;
    onClose();
    onOpenDM(nodeNum);
  }, [nodeNum, onClose, onOpenDM]);

  // Manual node-swap merge fallback — only reached when the automatic
  // retire+claim handshake couldn't happen (old node lost/dead). Human-gated
  // and irreversible on purpose: nothing here is auto-trusted the way a
  // verified claim broadcast is.
  const handleMergeCandidate = useCallback((candidateNodeNum: number, candidateName: string) => {
    if (!nodeNum) return;
    const thisName = member?.longName || member?.shortName || `#${nodeNum.toString(16).toUpperCase()}`;
    Alert.alert(
      'Merge Identities?',
      `This moves "${thisName}"'s crew entry, chat history, and alerts onto "${candidateName}", and removes "${thisName}" as a separate member. This can't be undone.`,
      [
        { text: 'Cancel', style: 'cancel' },
        {
          text: 'Merge',
          style: 'destructive',
          onPress: () => {
            mergeRetiredIdentity(nodeNum, candidateNodeNum);
            setMergePickerOpen(false);
            onClose();
          },
        },
      ],
    );
  }, [nodeNum, member, onClose]);

  if (!member || nodeNum === null) return null;

  const isSelf = nodeNum === myNodeNum;

  const name = member.longName || member.shortName || `#${nodeNum.toString(16).toUpperCase()}`;

  return (
    <Modal
      visible={visible}
      animationType="slide"
      presentationStyle="pageSheet"
      onRequestClose={onClose}>
      <SafeAreaView style={styles.root}>
        <View style={styles.header}>
          <TouchableOpacity onPress={onClose} hitSlop={{ top: 10, bottom: 10, left: 10, right: 10 }}>
            <Text style={styles.backBtn}>‹ Back</Text>
          </TouchableOpacity>
          <Text style={styles.headerTitle}>Profile</Text>
          <View style={{ width: 60 }} />
        </View>

        <ScrollView style={styles.scroll} contentContainerStyle={styles.scrollContent}>
          <View style={styles.heroSection}>
            <IdentityCircle
              nodeNum={nodeNum}
              name={name}
              size={88}
              colorOverride={member.color}
            />
            <Text style={styles.heroName}>{name}</Text>
            {member.shortName && member.shortName !== name && (
              <Text style={styles.heroShort}>{member.shortName}</Text>
            )}
          </View>

          <View style={styles.actionRow}>
            <TouchableOpacity
              style={[styles.actionBtn, pingCooldown > 0 && styles.actionBtnDisabled]}
              onPress={handlePing}
              disabled={pingCooldown > 0 || pinging}>
              {pinging
                ? <ActivityIndicator color="#fff" size="small" />
                : <Text style={styles.actionBtnText}>
                    {pingCooldown > 0 ? `Ping (${pingCooldown}s)` : 'Ping'}
                  </Text>
              }
            </TouchableOpacity>

            <TouchableOpacity style={styles.actionBtn} onPress={handleDM}>
              <Text style={styles.actionBtnText}>Message</Text>
            </TouchableOpacity>
          </View>

          {onFindOnMap && member.lat != null && (
            <TouchableOpacity
              style={styles.findOnMapBtn}
              onPress={() => { onClose(); onFindOnMap(nodeNum!); }}>
              <View style={styles.findOnMapInner}>
                <Icon name="location" size={18} color={Colors.purple} />
                <Text style={styles.findOnMapText}>Find on Map</Text>
              </View>
            </TouchableOpacity>
          )}

          <View style={styles.statsCard}>
            <StatRow label="Phone Battery" value={
              member.batteryPct !== undefined ? `${member.batteryPct}%` : 'N/A'
            } />
            <StatRow label="Node Battery" value={
              member.nodeBatteryPct !== undefined ? `${member.nodeBatteryPct}%` : 'N/A'
            } />
            <StatRow label="Distance"     value={distanceStr} />
            <StatRow label="Last Seen"    value={
              member.lastSeen ? timeSince(member.lastSeen) : 'Unknown'
            } />
            {member.status ? (
              <StatRow label="Status" value={member.status} />
            ) : null}
          </View>

          {!isSelf && mergeCandidates.length > 0 && (
            <View style={styles.mergeSection}>
              <TouchableOpacity onPress={() => setMergePickerOpen(v => !v)}>
                <Text style={styles.mergeLink}>This is actually someone else I know</Text>
              </TouchableOpacity>
              {mergePickerOpen && (
                <View style={styles.mergeList}>
                  <Text style={styles.mergeHint}>
                    Pick who this really is — their old node must have retired
                    (lost, broken, or replaced) for this to make sense.
                  </Text>
                  {mergeCandidates.map(c => {
                    const candidateName = c.longName || c.shortName || `#${c.nodeNum.toString(16).toUpperCase()}`;
                    return (
                      <TouchableOpacity
                        key={c.nodeNum}
                        style={styles.mergeRow}
                        onPress={() => handleMergeCandidate(c.nodeNum, candidateName)}>
                        <Text style={styles.mergeRowText}>{candidateName}</Text>
                      </TouchableOpacity>
                    );
                  })}
                </View>
              )}
            </View>
          )}

          {theirMessages.length > 0 && (
            <>
              <Text style={styles.sectionLabel}>MESSAGE HISTORY</Text>
              <View style={styles.historyCard}>
                {theirMessages.map(m => {
                  const isOwn = m.from === myNodeNum;
                  const time  = new Date(m.rxTime * 1000).toLocaleTimeString([], {
                    hour: '2-digit', minute: '2-digit',
                  });
                  return (
                    <View
                      key={m.id}
                      style={[styles.historyBubble, isOwn ? styles.historyOwn : styles.historyOther]}>
                      <Text style={isOwn ? styles.historyTextOwn : styles.historyText}>{m.text}</Text>
                      <Text style={isOwn ? styles.historyTimeOwn : styles.historyTime}>{time}</Text>
                    </View>
                  );
                })}
              </View>
            </>
          )}

          <View style={{ height: 32 }} />
        </ScrollView>
      </SafeAreaView>
    </Modal>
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
  root:  { flex: 1, backgroundColor: Colors.bg },

  header: {
    flexDirection:     'row',
    alignItems:        'center',
    justifyContent:    'space-between',
    paddingHorizontal:  16,
    paddingVertical:    14,
    backgroundColor:   Colors.bgHeader,
    borderBottomColor: Colors.borderSub,
    borderBottomWidth:  1,
  },
  backBtn:     { color: Colors.purple, fontSize: 16 },
  headerTitle: { color: Colors.textPrimary, fontSize: 17, fontWeight: '700' },

  scroll:        { flex: 1 },
  scrollContent: { paddingBottom: 40 },

  heroSection: {
    alignItems:   'center',
    paddingTop:    32,
    paddingBottom: 24,
    gap:           14,
  },
  heroName:  { color: Colors.textPrimary, fontSize: 22, fontWeight: '700' },
  heroShort: { color: Colors.textMuted, fontSize: 14 },

  actionRow: {
    flexDirection:     'row',
    gap:                12,
    paddingHorizontal:  20,
    marginBottom:       20,
  },
  actionBtn: {
    flex:            1,
    backgroundColor: Colors.purpleDeep,
    borderRadius:    12,
    paddingVertical: 14,
    alignItems:      'center',
  },
  actionBtnDisabled: { opacity: 0.5 },
  actionBtnText:     { color: '#fff', fontSize: 16, fontWeight: '700' },

  findOnMapBtn: {
    marginHorizontal: 20,
    marginBottom:     20,
    borderRadius:     12,
    paddingVertical:  14,
    alignItems:       'center',
    borderWidth:       1,
    borderColor:      Colors.purple,
  },
  findOnMapInner: { flexDirection: 'row', alignItems: 'center', gap: 8 },
  findOnMapText:  { color: Colors.purple, fontSize: 16, fontWeight: '600' },

  statsCard: {
    backgroundColor:  Colors.bgCard,
    marginHorizontal:  16,
    borderRadius:      14,
    borderWidth:        1,
    borderColor:      Colors.borderSub,
    overflow:         'hidden',
    marginBottom:      24,
  },
  statRow: {
    flexDirection:     'row',
    justifyContent:    'space-between',
    alignItems:        'center',
    paddingHorizontal:  16,
    paddingVertical:    14,
    borderBottomColor: Colors.borderSub,
    borderBottomWidth: StyleSheet.hairlineWidth,
  },
  statLabel: { color: Colors.textMuted, fontSize: 15 },
  statValue: { color: Colors.textPrimary, fontSize: 15, fontWeight: '600' },

  mergeSection: { marginHorizontal: 20, marginBottom: 24 },
  mergeLink: {
    color:        Colors.textMuted,
    fontSize:     13,
    textAlign:    'center',
    textDecorationLine: 'underline',
  },
  mergeList: {
    marginTop:        12,
    backgroundColor:  Colors.bgCard,
    borderRadius:     14,
    borderWidth:       1,
    borderColor:      Colors.borderSub,
    overflow:         'hidden',
  },
  mergeHint: {
    color:             Colors.textMuted,
    fontSize:          12,
    lineHeight:        16,
    paddingHorizontal: 16,
    paddingTop:        12,
    paddingBottom:      4,
  },
  mergeRow: {
    paddingHorizontal: 16,
    paddingVertical:   14,
    borderBottomColor: Colors.borderSub,
    borderBottomWidth: StyleSheet.hairlineWidth,
  },
  mergeRowText: { color: Colors.textPrimary, fontSize: 15, fontWeight: '600' },

  sectionLabel: {
    color:             Colors.purple,
    fontSize:          11,
    fontWeight:        '700',
    letterSpacing:      1.2,
    paddingHorizontal:  20,
    marginBottom:       8,
  },

  historyCard: {
    paddingHorizontal: 16,
    gap:               8,
  },
  historyBubble: {
    borderRadius:      14,
    paddingHorizontal: 14,
    paddingVertical:    8,
    maxWidth:          '80%',
  },
  historyOwn:   { backgroundColor: Colors.purpleDark, alignSelf: 'flex-end' },
  historyOther: { backgroundColor: Colors.bgCard,     alignSelf: 'flex-start' },
  // Own bubble is always deep purple → light text; other bubble is a themed
  // surface → themed text so it stays readable in light mode.
  historyTextOwn: { color: '#fff', fontSize: 14, lineHeight: 20 },
  historyText:    { color: Colors.textPrimary, fontSize: 14, lineHeight: 20 },
  historyTimeOwn: { color: 'rgba(255,255,255,0.55)', fontSize: 11, marginTop: 4, textAlign: 'right' },
  historyTime:    { color: Colors.textMuted, fontSize: 11, marginTop: 4, textAlign: 'right' },
});
