import React, { useState, useRef, useCallback, useEffect, useMemo } from 'react';
import {
  View, Text, TextInput, TouchableOpacity, FlatList,
  StyleSheet, ActivityIndicator,
  SafeAreaView, ListRenderItemInfo,
} from 'react-native';
import { KeyboardAvoidingView } from 'react-native-keyboard-controller';
import { useNavigation } from '@react-navigation/native';

import MessageBubble from '../components/MessageBubble';
import CrewSidebar from '../components/CrewSidebar';
import Icon from '../components/icons/Icon';
import ProfileScreen from './ProfileScreen';
import { useChatStore, type Message } from '../store/chatStore';
import { useCrewStore } from '../store/crewStore';
import { useNodeStore, requireNodeConnection } from '../store/nodeStore';
import { meshtasticService } from '../services/meshtastic';
import { readBatteryPct, appendMessageMeta } from '../services/battery';
import { useTabSwipe } from '../hooks/useTabSwipe';
import { Colors } from '../utils/colors';
import { bg, accent, semantic, fontSize as themeFontSize, fontWeight as themeFontWeight, spacing, radius as themeRadius } from '../utils/theme';
import { BROADCAST_ADDR } from '../utils/constants';
import { initialsFrom } from '../utils/identity';

export default function ChatScreen() {
  const [draft,        setDraft]        = useState('');
  const [sending,      setSending]      = useState(false);
  const [sendError,    setSendError]    = useState<string | null>(null);
  const [sidebarOpen,  setSidebarOpen]  = useState(false);
  const [activeDM,     setActiveDM]     = useState<number | null>(null);
  const [profileNode,  setProfileNode]  = useState<number | null>(null);
  const [searchActive, setSearchActive] = useState(false);
  const [searchQuery,  setSearchQuery]  = useState('');
  const [alertMode,    setAlertMode]    = useState(false); // next send goes out as an Alert

  const listRef  = useRef<FlatList<Message>>(null);
  const swipe    = useTabSwipe('Chat');
  const navigation = useNavigation();

  const messages        = useChatStore(s => s.messages);
  const addOutgoing     = useChatStore(s => s.addOutgoing);
  const addQueued       = useChatStore(s => s.addQueued);
  const markRead        = useChatStore(s => s.markRead);
  const markGroupRead   = useChatStore(s => s.markGroupRead);
  const myNodeNum       = useNodeStore(s => s.myNodeNum);
  const displayName     = useNodeStore(s => s.displayName);
  const myColor         = useNodeStore(s => s.myColor);
  const connectionState  = useNodeStore(s => s.connectionState);
  const pendingDMNodeNum = useNodeStore(s => s.pendingDMNodeNum);
  const setPendingDM     = useNodeStore(s => s.setPendingDM);
  const members          = useCrewStore(s => s.members);

  // Filter messages for current view — memoized so unrelated state changes
  // (draft keystrokes, sidebar toggles) don't re-filter the whole history.
  const visibleMessages = useMemo(() => (
    activeDM !== null
      ? messages.filter(m =>
          m.to !== BROADCAST_ADDR &&
          (m.from === activeDM || m.to === activeDM),
        )
      : messages.filter(m => m.to === BROADCAST_ADDR || m.to === 0)
  ), [messages, activeDM]);

  const displayedMessages = useMemo(() => (
    searchActive && searchQuery.trim()
      ? visibleMessages.filter(m =>
          m.text.toLowerCase().includes(searchQuery.toLowerCase()),
        )
      : visibleMessages
  ), [visibleMessages, searchActive, searchQuery]);

  useEffect(() => {
    if (visibleMessages.length > 0) {
      setTimeout(() => listRef.current?.scrollToEnd({ animated: true }), 80);
    }
  }, [visibleMessages.length]);

  // Open DM thread requested from MapScreen unread tap
  useEffect(() => {
    if (pendingDMNodeNum !== null) {
      setActiveDM(pendingDMNodeNum);
      setPendingDM(null);
    }
  }, [pendingDMNodeNum, setPendingDM]);

  // Mark the visible thread read — both on switching threads and as new
  // messages arrive while the thread is open.
  useEffect(() => {
    if (activeDM !== null) markRead(activeDM);
    else markGroupRead();
  }, [activeDM, messages.length, markRead, markGroupRead]);

  const senderName = useCallback(
    (nodeNum: number): string => {
      if (nodeNum === myNodeNum) return displayName || 'You';
      const m = members[nodeNum];
      return m?.longName || m?.shortName || `#${nodeNum.toString(16).toUpperCase()}`;
    },
    [members, myNodeNum, displayName],
  );

  const handleFindOnMap = useCallback((nodeNum: number) => {
    setProfileNode(null);
    useNodeStore.getState().setMapFocusNode(nodeNum);
    navigation.navigate('Map' as never);
  }, [navigation]);

  const handleSend = useCallback(async () => {
    const text = draft.trim();
    if (!text || sending) return;

    const to      = activeDM !== null ? activeDM : BROADCAST_ADDR;
    const isAlert = alertMode && activeDM === null;

    // Alerts end on the Map — hand off the text and jump there for placement;
    // the actual send happens from MapScreen once the user picks a point.
    if (isAlert) {
      useNodeStore.getState().setPendingAlertText(text);
      setDraft('');
      setAlertMode(false);
      navigation.navigate('Map' as never);
      return;
    }

    // No node link: queue the message for automatic send on reconnect
    // (store-and-forward), and surface the connect popup.
    if (!requireNodeConnection()) {
      addQueued({
        id:            Date.now() + Math.random(),
        from:          myNodeNum ?? 0,
        to,
        channel:       0,
        text,
        rxTime:        Math.floor(Date.now() / 1000),
        isAlert:       isAlert || undefined,
        senderColor:   myColor || undefined,
        senderInitial: initialsFrom(displayName || 'You'),
      });
      setDraft('');
      setAlertMode(false);
      return;
    }

    setSending(true);
    setSendError(null);
    setDraft('');

    try {
      const pct           = await readBatteryPct();
      const lastSentColor = useNodeStore.getState().lastSentColor;
      const colorChanged  = !!myColor && myColor !== lastSentColor;
      const colorToSend   = colorChanged ? myColor : undefined;
      // Node battery + status ride along as metadata — no separate transmissions
      const nodeBatteryPct = myNodeNum !== null
        ? useCrewStore.getState().members[myNodeNum]?.nodeBatteryPct
        : undefined;
      const myStatus = useNodeStore.getState().myStatus;
      const payload  = appendMessageMeta(text, {
        batteryPct:     pct,
        nodeBatteryPct,
        name:           displayName || undefined,
        color:          colorToSend,
        status:         myStatus || undefined,
        alert:          isAlert || undefined,
      });

      const packetId = await meshtasticService.sendMessage(payload, to, 0);
      if (colorChanged) useNodeStore.getState().setLastSentColor(myColor);

      addOutgoing({
        id:            packetId,
        from:          myNodeNum ?? 0,
        to,
        channel:       0,
        text,
        rxTime:        Math.floor(Date.now() / 1000),
        batteryPct:    pct,
        isAlert:       isAlert || undefined,
        senderColor:   myColor || undefined,
        senderInitial: initialsFrom(displayName || 'You'),
      });
      setAlertMode(false);
    } catch (err) {
      const msg = err instanceof Error ? err.message : String(err);
      console.error('[Chat] Send failed:', msg);
      setSendError(msg);
    } finally {
      setSending(false);
    }
  }, [draft, sending, addOutgoing, addQueued, myNodeNum, displayName, activeDM, myColor, alertMode, navigation]);

  const renderItem = useCallback(
    ({ item, index }: ListRenderItemInfo<Message>) => {
      if (item.kind === 'color-change') {
        return (
          <ColorChangeNotice
            senderName={item.senderDisplayName ?? ''}
            newColor={item.newColor ?? '#ffffff'}
          />
        );
      }
      const isOwn         = item.from === myNodeNum;
      const colorOverride = isOwn
        ? (myColor || undefined)
        : (members[item.from]?.color || undefined);

      const prevMsg      = displayedMessages[index - 1];
      const nextMsg      = displayedMessages[index + 1];
      const isFirstInRun = !prevMsg || prevMsg.from !== item.from || prevMsg.kind === 'color-change';
      const isLastInRun  = !nextMsg || nextMsg.from !== item.from || nextMsg.kind === 'color-change';

      return (
        <MessageBubble
          message={item}
          isOwn={isOwn}
          senderName={senderName(item.from)}
          senderNodeNum={item.from}
          colorOverride={colorOverride}
          isFirstInRun={isFirstInRun}
          isLastInRun={isLastInRun}
          onAvatarPress={() => {
            if (item.from !== myNodeNum) setProfileNode(item.from);
            else setProfileNode(myNodeNum);
          }}
        />
      );
    },
    [myNodeNum, myColor, members, senderName, displayedMessages],
  );

  const isConnected = connectionState === 'connected';

  // DM header name
  const dmPartnerName = activeDM !== null
    ? (members[activeDM]?.longName || members[activeDM]?.shortName || `#${activeDM.toString(16).toUpperCase()}`)
    : null;

  return (
    <SafeAreaView style={styles.root} {...swipe}>
      {/* Header — in a DM, the left button is a back arrow to the group chat */}
      <View style={styles.header}>
        {activeDM !== null ? (
          <TouchableOpacity
            onPress={() => setActiveDM(null)}
            hitSlop={{ top: 10, bottom: 10, left: 10, right: 10 }}
            style={styles.menuBtn}>
            <Icon name="chevron-left" size={26} color={Colors.purple} />
          </TouchableOpacity>
        ) : (
          <TouchableOpacity
            onPress={() => setSidebarOpen(true)}
            hitSlop={{ top: 10, bottom: 10, left: 10, right: 10 }}
            style={styles.menuBtn}>
            <Icon name="menu" size={24} color={Colors.textPrimary} />
          </TouchableOpacity>
        )}

        <View style={styles.headerTitleWrap}>
          <Text style={styles.headerTitle} numberOfLines={1}>
            {activeDM !== null ? dmPartnerName : 'Group Chat'}
          </Text>
          {activeDM !== null && (
            <Text style={styles.headerSubtitle}>Direct message</Text>
          )}
        </View>

        <TouchableOpacity
          onPress={() => { setSearchActive(v => !v); setSearchQuery(''); }}
          style={styles.menuBtn}
          hitSlop={{ top: 10, bottom: 10, left: 10, right: 10 }}>
          <Icon name={searchActive ? 'close' : 'search'} size={22} color={Colors.textPrimary} />
        </TouchableOpacity>
      </View>

      {searchActive && (
        <View style={styles.searchBar}>
          <TextInput
            style={styles.searchInput}
            value={searchQuery}
            onChangeText={setSearchQuery}
            placeholder="Search messages…"
            placeholderTextColor={Colors.textMuted}
            autoFocus
            returnKeyType="search"
          />
        </View>
      )}

      {/* No keyboardVerticalOffset: this view's frame already stops above the
          tab bar, so the computed padding lands the input flush on the
          keyboard. Any offset here shows up as a visible gap. */}
      <KeyboardAvoidingView
        style={styles.flex}
        behavior="padding">

        <FlatList
          ref={listRef}
          data={displayedMessages}
          keyExtractor={m => String(m.id)}
          renderItem={renderItem}
          contentContainerStyle={styles.list}
          ListEmptyComponent={<EmptyState connected={isConnected} isDM={activeDM !== null} />}
          maintainVisibleContentPosition={{ minIndexForVisible: 0 }}
        />

        {sendError ? (
          <View style={styles.errorBar}>
            <Text style={styles.errorText}>Send failed: {sendError}</Text>
          </View>
        ) : null}

        <View style={styles.inputBar}>
          {/* Alert tier — group broadcasts only: loud notification on every
              phone, bypasses mutes (rally point / urgent info, below SOS) */}
          {activeDM === null && (
            <TouchableOpacity
              style={[styles.alertToggle, alertMode && styles.alertToggleActive]}
              onPress={() => setAlertMode(v => !v)}
              hitSlop={{ top: 10, bottom: 10, left: 10, right: 10 }}>
              <Icon name="alert" size={18} color={alertMode ? '#fff' : semantic.yellow} />
            </TouchableOpacity>
          )}
          <TextInput
            style={styles.input}
            value={draft}
            onChangeText={setDraft}
            placeholder={
              activeDM !== null ? `Message ${dmPartnerName}…`
              : alertMode        ? 'Send an ALERT to everyone…'
              : 'Message group…'
            }
            placeholderTextColor={alertMode ? semantic.yellow : Colors.textMuted}
            multiline
            maxLength={200}
            returnKeyType="send"
            onSubmitEditing={handleSend}
            blurOnSubmit={false}
          />
          {/* Stays tappable while disconnected — the tap surfaces the
              connect-node popup via requireNodeConnection() */}
          <TouchableOpacity
            style={[styles.sendBtn, !draft.trim() && styles.sendBtnDisabled]}
            onPress={handleSend}
            disabled={!draft.trim() || sending}
            hitSlop={{ top: 10, bottom: 10, left: 10, right: 10 }}>
            {sending
              ? <ActivityIndicator color="#fff" size="small" />
              : <Icon name="send" size={20} color="#fff" />
            }
          </TouchableOpacity>
        </View>
      </KeyboardAvoidingView>

      {/* Sidebar overlay — always mounted so the slide-out animation plays */}
      <View
        style={StyleSheet.absoluteFill}
        pointerEvents={sidebarOpen ? 'box-none' : 'none'}>
        <CrewSidebar
          visible={sidebarOpen}
          onClose={() => setSidebarOpen(false)}
          onSelectMember={nodeNum => setProfileNode(nodeNum)}
          onSelectDM={nodeNum => setActiveDM(nodeNum)}
          onSelectGroup={() => setActiveDM(null)}
        />
      </View>

      {/* Profile modal */}
      <ProfileScreen
        visible={profileNode !== null}
        nodeNum={profileNode}
        onClose={() => setProfileNode(null)}
        onOpenDM={nodeNum => {
          setProfileNode(null);
          setActiveDM(nodeNum);
        }}
        onFindOnMap={handleFindOnMap}
      />
    </SafeAreaView>
  );
}

// ── Sub-components ─────────────────────────────────────────────────────────

function ColorChangeNotice({ senderName, newColor }: { senderName: string; newColor: string }) {
  return (
    <View style={styles.colorNotice}>
      <View style={styles.colorNoticeRow}>
        <Text style={styles.colorNoticeText}>{senderName} is now </Text>
        <View style={[styles.colorNoticeDot, { backgroundColor: newColor }]} />
      </View>
      <View style={styles.colorNoticeUnderline} />
    </View>
  );
}

function EmptyState({ connected, isDM }: { connected: boolean; isDM: boolean }) {
  return (
    <View style={styles.empty}>
      <Text style={styles.emptyText}>
        {!connected
          ? 'Not connected.\nGet closer to your node.'
          : isDM
            ? 'No messages yet.\nSay something.'
            : 'Quiet in here.\nSay something to kick things off.'}
      </Text>
    </View>
  );
}

// ── Styles ──────────────────────────────────────────────────────────────────

const styles = StyleSheet.create({
  root: { flex: 1, backgroundColor: Colors.bg },
  flex: { flex: 1 },

  header: {
    flexDirection:     'row',
    alignItems:        'center',
    justifyContent:    'space-between',
    paddingHorizontal:  spacing.md,
    paddingVertical:    spacing.md,
    backgroundColor:   Colors.bgHeader,
    borderBottomColor: Colors.borderSub,
    borderBottomWidth:  1,
  },
  headerTitleWrap: { flex: 1, alignItems: 'center' },
  headerTitle:     { color: Colors.textPrimary, fontSize: themeFontSize.lg, fontWeight: themeFontWeight.bold, lineHeight: 22 },
  headerSubtitle:  { color: Colors.textMuted, fontSize: themeFontSize.xs, lineHeight: 14 },
  menuBtn:         { width: 44, height: 44, alignItems: 'center', justifyContent: 'center' },

  list: { paddingTop: 12, paddingBottom: 8, flexGrow: 1 },

  empty: {
    flex:           1,
    alignItems:     'center',
    justifyContent: 'center',
    marginTop:       80,
  },
  emptyText: {
    color:     Colors.textMuted,
    fontSize:  themeFontSize.base,
    textAlign: 'center',
    lineHeight: 22,
  },

  searchBar: {
    paddingHorizontal: spacing.md,
    paddingVertical:   spacing.xs,
    backgroundColor:   Colors.bgHeader,
    borderBottomColor: Colors.borderSub,
    borderBottomWidth: 1,
  },
  searchInput: {
    backgroundColor:   Colors.bgInput,
    borderRadius:      themeRadius.xl,
    paddingHorizontal: spacing.lg,
    paddingVertical:   spacing.sm,
    color:             Colors.textPrimary,
    fontSize:          themeFontSize.base,
    borderWidth:       1,
    borderColor:       Colors.borderSub,
  },

  errorBar: {
    backgroundColor: bg.elevated,
    paddingHorizontal: spacing.lg,
    paddingVertical: spacing.xs,
    borderTopColor: semantic.red,
    borderTopWidth: 1,
  },
  errorText: { color: semantic.red, fontSize: themeFontSize.sm },

  inputBar: {
    flexDirection:     'row',
    alignItems:        'flex-end',
    paddingHorizontal:  spacing.md,
    paddingVertical:    spacing.sm,
    borderTopColor:    Colors.borderSub,
    borderTopWidth:     1,
    backgroundColor:   Colors.bgHeader,
    gap:                spacing.sm,
  },
  input: {
    flex:              1,
    backgroundColor:   Colors.bgInput,
    borderRadius:       themeRadius.xl,
    paddingHorizontal:  spacing.lg,
    paddingVertical:    spacing.sm,
    color:             Colors.textPrimary,
    fontSize:           themeFontSize.lg,
    maxHeight:          120,
    borderWidth:        1,
    borderColor:       Colors.borderSub,
  },
  sendBtn: {
    width:           44,
    height:          44,
    borderRadius:    themeRadius.full,
    backgroundColor: accent.dark,
    alignItems:      'center',
    justifyContent:  'center',
  },
  sendBtnDisabled: { backgroundColor: accent.dark, opacity: 0.4 },

  alertToggle: {
    width:           44,
    height:          44,
    borderRadius:    themeRadius.full,
    borderWidth:     1,
    borderColor:     semantic.yellow,
    alignItems:      'center',
    justifyContent:  'center',
  },
  alertToggleActive: {
    backgroundColor: semantic.yellow,
    borderColor:     semantic.yellow,
  },

  colorNotice: {
    alignItems:      'center',
    paddingVertical:  10,
    paddingHorizontal: 24,
  },
  colorNoticeRow: {
    flexDirection:  'row',
    alignItems:     'center',
    justifyContent: 'center',
    gap:             6,
  },
  colorNoticeText: {
    color:    Colors.textMuted,
    fontSize: themeFontSize.md,
  },
  colorNoticeDot: {
    width:        12,
    height:       12,
    borderRadius: 6,
  },
  colorNoticeUnderline: {
    marginTop:       6,
    height:          1,
    width:           100,
    backgroundColor: Colors.borderSub,
  },
});
