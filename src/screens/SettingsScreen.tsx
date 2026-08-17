import React, { useState, useCallback, useEffect } from 'react';
import {
  View, Text, TextInput, TouchableOpacity, Switch,
  ScrollView, StyleSheet, SafeAreaView, ActivityIndicator, Alert,
} from 'react-native';
import { KeyboardAwareScrollView } from 'react-native-keyboard-controller';
import type { Device } from 'react-native-ble-plx';

import { meshtasticService } from '../services/meshtastic';
import { locationService } from '../services/location';
import {
  useOfflineTiles, refreshOfflineTileState, downloadTilesAround, deleteDownloadedTiles,
} from '../services/tiles';
import { useNodeStore } from '../store/nodeStore';
import { useTabSwipe } from '../hooks/useTabSwipe';
import { Colors } from '../utils/colors';
import {
  fontSize as themeFontSize, fontWeight as themeFontWeight, radius as themeRadius, spacing,
  themeMode, setThemeMode, map as themeMap,
} from '../utils/theme';
import { MAP_COLORS } from '../utils/constants';

type ScanPhase = 'idle' | 'scanning' | 'done';

export default function SettingsScreen() {
  const [scanPhase,   setScanPhase]   = useState<ScanPhase>('idle');
  const [devices,     setDevices]     = useState<Device[]>([]);
  const [connecting,  setConnecting]  = useState<string | null>(null);
  const [nameEditing,     setNameEditing]     = useState(false);
  const [nameDraft,       setNameDraft]       = useState('');
  const [nodeNameEditing, setNodeNameEditing] = useState(false);
  const [nodeNameDraft,   setNodeNameDraft]   = useState('');
  const [screenOn,        setScreenOn]        = useState(false);

  const connectionState        = useNodeStore(s => s.connectionState);
  const myNodeNum              = useNodeStore(s => s.myNodeNum);
  const connectedDeviceName    = useNodeStore(s => s.connectedDeviceName);
  const setConnectedDevice     = useNodeStore(s => s.setConnectedDevice);
  const setConnectedDeviceName = useNodeStore(s => s.setConnectedDeviceName);
  const displayName        = useNodeStore(s => s.displayName);
  const setDisplayName     = useNodeStore(s => s.setDisplayName);
  const locationSharing    = useNodeStore(s => s.locationSharingEnabled);
  const setLocationSharing = useNodeStore(s => s.setLocationSharing);
  const myColor            = useNodeStore(s => s.myColor);
  const setMyColor         = useNodeStore(s => s.setMyColor);
  const powerSaver         = useNodeStore(s => s.powerSaver);
  const setPowerSaver      = useNodeStore(s => s.setPowerSaver);
  const swipe              = useTabSwipe('Settings');

  // Theme applies on next launch (tokens are baked at startup) — track the
  // pending choice locally so the switch reflects the tap immediately.
  const [lightPending, setLightPending] = useState(themeMode === 'light');
  const toggleTheme = useCallback((v: boolean) => {
    setLightPending(v);
    setThemeMode(v ? 'light' : 'dark');
    Alert.alert('Theme Saved', 'Close and reopen the app to apply the new theme.');
  }, []);

  // ── Offline map downloads ─────────────────────────────────────────────────
  const tilesDownloading = useOfflineTiles(s => s.downloading);
  const tilesProgress    = useOfflineTiles(s => s.progress);
  const tileCount        = useOfflineTiles(s => s.downloadedTileCount);
  const [tileMsg, setTileMsg] = useState<string | null>(null);

  useEffect(() => {
    refreshOfflineTileState().catch(() => {});
  }, []);

  const handleDownloadTiles = useCallback(async () => {
    const pos = locationService.currentPosition;
    if (!pos) {
      Alert.alert('No GPS Fix', 'Wait for a location fix, then try again.');
      return;
    }
    setTileMsg(null);
    const res = await downloadTilesAround(pos.lat, pos.lon, themeMap.tiles);
    setTileMsg(res.ok
      ? `Saved ${res.saved} of ${res.total} tiles for offline use.`
      : 'Download failed — check your internet connection.');
  }, []);

  const handleDeleteTiles = useCallback(() => {
    Alert.alert(
      'Delete Offline Maps?',
      'Removes all downloaded map tiles from this phone.',
      [
        { text: 'Cancel', style: 'cancel' },
        { text: 'Delete', style: 'destructive', onPress: () => { deleteDownloadedTiles().catch(() => {}); } },
      ],
    );
  }, []);

  // ── BLE scan ──────────────────────────────────────────────────────────────

  const startScan = useCallback(async () => {
    setScanPhase('scanning');
    setDevices([]);
    try {
      const found = await meshtasticService.scanForDevices(8000);
      setDevices(found);
    } catch {
      Alert.alert('Scan Failed', 'Could not scan for Bluetooth devices. Make sure Bluetooth is on.');
    } finally {
      setScanPhase('done');
    }
  }, []);

  const connectToDevice = useCallback(async (device: Device) => {
    setConnecting(device.id);
    try {
      await meshtasticService.connect(device.id);
      setConnectedDevice(device.id);
      setConnectedDeviceName(device.name ?? null);
    } catch {
      Alert.alert('Connection Failed', `Could not connect to ${device.name ?? device.id}.`);
    } finally {
      setConnecting(null);
    }
  }, [setConnectedDevice, setConnectedDeviceName]);

  const disconnectDevice = useCallback(async () => {
    await meshtasticService.disconnect();
    setConnectedDevice(null);
    setConnectedDeviceName(null);
    setDevices([]);
    setScanPhase('idle');
  }, [setConnectedDevice, setConnectedDeviceName]);

  // ── Switch Node ───────────────────────────────────────────────────────────
  // Unlike Disconnect, this announces the swap to the crew first (while still
  // connected to the OLD node) so their phones can merge your old identity
  // into the new one automatically, instead of keeping it as a permanent
  // separate "member." Crew roster, chat history, and the channel key are
  // untouched — only the node-hardware link is being re-pointed.
  const handleSwitchNode = useCallback(() => {
    Alert.alert(
      'Switch Node?',
      "Your crew, chat history, and channel key stay exactly as they are — this only re-links which physical node is you. Your crew will be notified so your old node doesn't linger as a separate member.",
      [
        { text: 'Cancel', style: 'cancel' },
        {
          text: 'Switch',
          onPress: async () => {
            await useNodeStore.getState().initiateSwitchNode();
            await disconnectDevice();
            Alert.alert('Ready to Switch', 'Now scan and connect to the new node.');
          },
        },
      ],
    );
  }, [disconnectDevice]);

  // ── Screen toggle ────────────────────────────────────────────────────────

  const toggleScreen = useCallback(async (value: boolean) => {
    setScreenOn(value);
    console.log('[RaveNet:toggleScreen] toggling OLED', { value, myNodeNum });
    try {
      await meshtasticService.setScreenEnabled(value, myNodeNum);
      console.log('[RaveNet:toggleScreen] setScreenEnabled resolved OK');
    } catch (err) {
      console.error('[RaveNet:toggleScreen] setScreenEnabled threw:', err);
      setScreenOn(!value);
      Alert.alert('Failed', `Could not update screen setting.\n\nError: ${String(err)}`);
    }
  }, [myNodeNum]);

  // ── Node name ─────────────────────────────────────────────────────────────

  const startEditNodeName = useCallback(() => {
    setNodeNameDraft('');
    setNodeNameEditing(true);
  }, []);

  const saveNodeName = useCallback(async () => {
    const trimmed = nodeNameDraft.trim().slice(0, 32);
    const short   = trimmed.slice(0, 4).toUpperCase();
    console.log('[RaveNet:saveNodeName] UI save triggered', { trimmed, short, nodeNameDraft });
    setNodeNameEditing(false);
    if (!trimmed) {
      console.warn('[RaveNet:saveNodeName] SKIP — trimmed name is empty');
      return;
    }
    try {
      await meshtasticService.setNodeName(trimmed, short, myNodeNum);
      console.log('[RaveNet:saveNodeName] setNodeName resolved without error');
      Alert.alert('Sent', `Name "${trimmed}" sent to node. Check the Meshtastic OLED or reconnect to verify.`);
    } catch (err) {
      console.error('[RaveNet:saveNodeName] setNodeName threw:', err);
      Alert.alert('Failed', `Could not update node name.\n\nError: ${String(err)}`);
    }
  }, [nodeNameDraft, myNodeNum]);

  // ── Display name ──────────────────────────────────────────────────────────

  const startEditName = useCallback(() => {
    setNameDraft(displayName);
    setNameEditing(true);
  }, [displayName]);

  const saveName = useCallback(async () => {
    const trimmed = nameDraft.trim().slice(0, 32);
    setDisplayName(trimmed);
    setNameEditing(false);
    if (trimmed && connectionState === 'connected') {
      try {
        await meshtasticService.sendNodeInfo(trimmed, trimmed.slice(0, 4).toUpperCase());
      } catch { /* not critical */ }
    }
  }, [nameDraft, setDisplayName, connectionState]);

  const isConnected = connectionState === 'connected';

  return (
    <SafeAreaView style={styles.root} {...swipe}>
      <View style={styles.header}>
        <Text style={styles.headerTitle}>Settings</Text>
      </View>

      {/* KeyboardAwareScrollView (not a plain ScrollView) so focusing the
          name inputs scrolls them clear of the keyboard instead of leaving
          them hidden underneath it. */}
      <KeyboardAwareScrollView
        bottomOffset={20}
        keyboardShouldPersistTaps="handled">
          <View>
            {/* ── Profile ──────────────────────────────────────── */}
            <SectionHeader title="Profile" />

            <View style={styles.card}>
              <View style={styles.row}>
                <View style={styles.rowLeft}>
                  <Text style={styles.rowLabel}>Display Name</Text>
                  <Text style={styles.rowSublabel}>Shown to other crew members</Text>
                </View>
                {nameEditing ? (
                  <View style={styles.nameEditRow}>
                    <TextInput
                      style={styles.nameInput}
                      value={nameDraft}
                      onChangeText={setNameDraft}
                      autoFocus
                      maxLength={32}
                      returnKeyType="done"
                      onSubmitEditing={saveName}
                      placeholderTextColor={Colors.textMuted}
                      placeholder="Your name"
                    />
                    <TouchableOpacity onPress={saveName}>
                      <Text style={styles.nameSaveBtn}>Save</Text>
                    </TouchableOpacity>
                  </View>
                ) : (
                  <TouchableOpacity onPress={startEditName}>
                    <Text style={[styles.valueText, !displayName && styles.valuePlaceholder]}>
                      {displayName || 'Set name…'}
                    </Text>
                  </TouchableOpacity>
                )}
              </View>
            </View>

            {/* ── Map dot color ────────────────────────────────── */}
            <View style={styles.card}>
              <View style={[styles.row, { borderBottomWidth: 0 }]}>
                <View style={styles.rowLeft}>
                  <Text style={styles.rowLabel}>Dot Color</Text>
                  <Text style={styles.rowSublabel}>Your color on the crew map</Text>
                </View>
                <View style={[
                  styles.dotPreview,
                  { backgroundColor: myColor || Colors.purpleDeep },
                ]}>
                  <Text style={styles.dotPreviewText}>
                    {(displayName || 'Me')[0]!.toUpperCase()}
                  </Text>
                </View>
              </View>
              <ScrollView
                horizontal
                showsHorizontalScrollIndicator={false}
                contentContainerStyle={styles.colorRow}>
                {MAP_COLORS.map(c => (
                  <TouchableOpacity
                    key={c}
                    style={[styles.colorSwatch, { backgroundColor: c },
                      myColor === c && styles.colorSwatchSelected]}
                    onPress={() => setMyColor(c)}
                  />
                ))}
              </ScrollView>
            </View>

            {/* ── Node connection ─────────────────────────────── */}
            <SectionHeader title="Node Connection" />

            <View style={styles.card}>
              <Row
                label="Status"
                right={<ConnectionBadge state={connectionState} />}
              />
              {connectedDeviceName !== null && (
                <Row
                  label="Device"
                  right={<Text style={styles.valueText}>{connectedDeviceName}</Text>}
                />
              )}
              {isConnected && (
                <Row
                  label="Node Name"
                  sublabel="Name shown on the Meshtastic device"
                  right={
                    nodeNameEditing ? (
                      <View style={styles.nameEditRow}>
                        <TextInput
                          style={styles.nameInput}
                          value={nodeNameDraft}
                          onChangeText={setNodeNameDraft}
                          autoFocus
                          maxLength={32}
                          returnKeyType="done"
                          onSubmitEditing={saveNodeName}
                          placeholder="Node name"
                          placeholderTextColor={Colors.textMuted}
                        />
                        <TouchableOpacity onPress={saveNodeName}>
                          <Text style={styles.nameSaveBtn}>Save</Text>
                        </TouchableOpacity>
                      </View>
                    ) : (
                      <TouchableOpacity onPress={startEditNodeName}>
                        <Text style={styles.valuePlaceholder}>Rename…</Text>
                      </TouchableOpacity>
                    )
                  }
                />
              )}
            </View>

            {isConnected ? (
              <>
                <TouchableOpacity style={styles.secondaryBtn} onPress={handleSwitchNode}>
                  <Text style={styles.secondaryBtnText}>Switch Node</Text>
                </TouchableOpacity>
                <TouchableOpacity style={styles.dangerBtn} onPress={disconnectDevice}>
                  <Text style={styles.dangerBtnText}>Disconnect</Text>
                </TouchableOpacity>
              </>
            ) : (
              <TouchableOpacity
                style={[styles.primaryBtn, scanPhase === 'scanning' && styles.btnDisabled]}
                onPress={startScan}
                disabled={scanPhase === 'scanning'}>
                {scanPhase === 'scanning'
                  ? <ActivityIndicator color="#fff" size="small" />
                  : <Text style={styles.primaryBtnText}>Scan for Nodes</Text>
                }
              </TouchableOpacity>
            )}

            {(scanPhase === 'done' || devices.length > 0) && !isConnected && (
              <View style={styles.card}>
                {devices.length === 0
                  ? <Text style={styles.emptyDevices}>No nodes found nearby.{'\n'}Tap Scan to search.</Text>
                  : devices.map(d => (
                    <TouchableOpacity
                      key={d.id}
                      style={styles.deviceRow}
                      onPress={() => connectToDevice(d)}
                      disabled={connecting !== null}>
                      <View>
                        <Text style={styles.deviceName}>{d.name ?? 'Unnamed Node'}</Text>
                        <Text style={styles.deviceId}>{d.id}</Text>
                      </View>
                      {connecting === d.id
                        ? <ActivityIndicator color={Colors.purple} size="small" />
                        : <Text style={styles.connectArrow}>›</Text>
                      }
                    </TouchableOpacity>
                  ))
                }
              </View>
            )}

            {/* ── Node power controls ─────────────────────────── */}
            <SectionHeader title="Node Power" />

            <View style={styles.card}>
              <Row
                label="Location Sharing"
                sublabel="Share GPS with crew over LoRa — phone GPS always on"
                right={
                  <Switch
                    value={locationSharing}
                    onValueChange={setLocationSharing}
                    trackColor={{ false: Colors.bgCard, true: Colors.purple }}
                    thumbColor={locationSharing ? Colors.lavender : '#666'}
                  />
                }
              />
              <Row
                label="Node Screen"
                sublabel="OLED display on the node — keep off to save battery"
                right={
                  <Switch
                    value={screenOn}
                    onValueChange={toggleScreen}
                    disabled={!isConnected}
                    trackColor={{ false: Colors.bgCard, true: Colors.purple }}
                    thumbColor={screenOn ? Colors.lavender : '#666'}
                  />
                }
              />
              <Row
                label="Power Saver"
                sublabel="GPS every 3 min and a wider movement threshold — for multi-day use"
                right={
                  <Switch
                    value={powerSaver}
                    onValueChange={setPowerSaver}
                    trackColor={{ false: Colors.bgCard, true: Colors.purple }}
                    thumbColor={powerSaver ? Colors.lavender : '#666'}
                  />
                }
              />
            </View>

            {/* ── Appearance ───────────────────────────────────── */}
            <SectionHeader title="Appearance" />

            <View style={styles.card}>
              <Row
                label="Light Theme"
                sublabel="High-visibility for daylight — applies after reopening the app"
                right={
                  <Switch
                    value={lightPending}
                    onValueChange={toggleTheme}
                    trackColor={{ false: Colors.bgCard, true: Colors.purple }}
                    thumbColor={lightPending ? Colors.lavender : '#666'}
                  />
                }
              />
            </View>

            {/* ── Offline maps ─────────────────────────────────── */}
            <SectionHeader title="Offline Maps" />

            <View style={styles.card}>
              <Row
                label="Saved Area"
                sublabel="Map keeps working with no cell service"
                right={
                  <Text style={styles.valueText}>
                    {tilesDownloading && tilesProgress
                      ? `${tilesProgress.done}/${tilesProgress.total}…`
                      : tileCount > 0 ? `${tileCount} tiles` : 'None'}
                  </Text>
                }
              />
            </View>

            <TouchableOpacity
              style={[styles.primaryBtn, tilesDownloading && styles.btnDisabled]}
              onPress={handleDownloadTiles}
              disabled={tilesDownloading}>
              {tilesDownloading
                ? <ActivityIndicator color="#fff" size="small" />
                : <Text style={styles.primaryBtnText}>Download Map Around Me</Text>}
            </TouchableOpacity>

            {tileMsg ? <Text style={styles.tileMsg}>{tileMsg}</Text> : null}

            {tileCount > 0 && !tilesDownloading && (
              <TouchableOpacity style={styles.dangerBtn} onPress={handleDeleteTiles}>
                <Text style={styles.dangerBtnText}>Delete Offline Maps</Text>
              </TouchableOpacity>
            )}

            <View style={styles.footer}>
              <Text style={styles.footerText}>RaveNet — offline group communication</Text>
            </View>
          </View>
      </KeyboardAwareScrollView>
    </SafeAreaView>
  );
}

// ── Sub-components ──────────────────────────────────────────────────────────

function SectionHeader({ title }: { title: string }) {
  return <Text style={styles.sectionHeader}>{title.toUpperCase()}</Text>;
}

function Row({ label, sublabel, right }: { label: string; sublabel?: string; right: React.ReactNode }) {
  return (
    <View style={styles.row}>
      <View style={styles.rowLeft}>
        <Text style={styles.rowLabel}>{label}</Text>
        {sublabel && <Text style={styles.rowSublabel}>{sublabel}</Text>}
      </View>
      <View style={styles.rowRight}>{right}</View>
    </View>
  );
}

function ConnectionBadge({ state }: { state: string }) {
  const color: Record<string, string> = {
    connected:    Colors.connected,
    connecting:   Colors.connecting,
    scanning:     Colors.connecting,
    disconnected: Colors.disconnected,
    error:        Colors.error,
  };
  const label: Record<string, string> = {
    connected:    'Connected',
    connecting:   'Connecting…',
    scanning:     'Scanning…',
    disconnected: 'Disconnected',
    error:        'Error',
  };
  return (
    <View style={[styles.badge, { backgroundColor: color[state] ?? '#555' }]}>
      <Text style={styles.badgeText}>{label[state] ?? state}</Text>
    </View>
  );
}

// ── Styles ───────────────────────────────────────────────────────────────────

const styles = StyleSheet.create({
  root:   { flex: 1, backgroundColor: Colors.bg },

  header: {
    paddingHorizontal:  spacing.lg,
    paddingVertical:    spacing.md,
    backgroundColor:   Colors.bgHeader,
    borderBottomColor: Colors.borderSub,
    borderBottomWidth:  1,
  },
  headerTitle: {
    color:      Colors.textPrimary,
    fontSize:   themeFontSize.xl,
    fontWeight: themeFontWeight.bold,
  },

  sectionHeader: {
    color:             Colors.purple,
    fontSize:          themeFontSize.xs,
    fontWeight:        themeFontWeight.bold,
    letterSpacing:      1,
    marginTop:          spacing.xxl,
    marginBottom:       spacing.sm,
    paddingHorizontal:  spacing.xl,
  },

  card: {
    backgroundColor:   Colors.bgCard,
    marginHorizontal:   spacing.md,
    borderRadius:       themeRadius.lg,
    borderWidth:        1,
    borderColor:       Colors.borderSub,
    overflow:          'hidden',
  },

  row: {
    flexDirection:     'row',
    alignItems:        'center',
    justifyContent:    'space-between',
    paddingHorizontal:  spacing.lg,
    paddingVertical:    spacing.md,
    borderBottomColor: Colors.borderSub,
    borderBottomWidth: StyleSheet.hairlineWidth,
  },
  rowLeft:     { flex: 1, marginRight: spacing.md },
  rowLabel:    { color: Colors.textPrimary, fontSize: themeFontSize.lg },
  rowSublabel: { color: Colors.textMuted, fontSize: themeFontSize.sm, marginTop: 2 },
  rowRight:    { alignItems: 'flex-end' },
  valueText:        { color: Colors.textMuted, fontSize: themeFontSize.base },
  valuePlaceholder: { color: Colors.purple, fontSize: themeFontSize.base },
  valueDisabled:    { color: Colors.borderSub, fontSize: themeFontSize.base },

  nameEditRow: { flexDirection: 'row', alignItems: 'center', gap: spacing.sm },
  nameInput: {
    color:             Colors.textPrimary,
    fontSize:           themeFontSize.base,
    borderBottomColor: Colors.purple,
    borderBottomWidth:  1,
    minWidth:           120,
    paddingVertical:    2,
  },
  nameSaveBtn: { color: Colors.purple, fontSize: themeFontSize.base, fontWeight: themeFontWeight.bold },

  primaryBtn: {
    backgroundColor:   Colors.purpleDeep,
    marginHorizontal:   spacing.md,
    marginTop:          spacing.md,
    borderRadius:       themeRadius.md,
    paddingVertical:    spacing.md,
    alignItems:        'center',
  },
  btnDisabled:     { opacity: 0.5 },
  primaryBtnText:  { color: '#fff', fontSize: themeFontSize.lg, fontWeight: themeFontWeight.bold },

  dangerBtn: {
    backgroundColor:   'transparent',
    marginHorizontal:   spacing.md,
    marginTop:          spacing.md,
    borderRadius:       themeRadius.md,
    paddingVertical:    spacing.md,
    alignItems:        'center',
    borderWidth:        1,
    borderColor:       Colors.pink,
  },
  dangerBtnText: { color: Colors.pink, fontSize: themeFontSize.lg, fontWeight: themeFontWeight.semibold },

  secondaryBtn: {
    backgroundColor:   'transparent',
    marginHorizontal:   spacing.md,
    marginTop:          spacing.md,
    borderRadius:       themeRadius.md,
    paddingVertical:    spacing.md,
    alignItems:        'center',
    borderWidth:        1,
    borderColor:       Colors.purple,
  },
  secondaryBtnText: { color: Colors.purple, fontSize: themeFontSize.lg, fontWeight: themeFontWeight.semibold },

  emptyDevices: {
    color:     Colors.textMuted,
    fontSize:  themeFontSize.md,
    textAlign: 'center',
    padding:   spacing.xl,
  },
  deviceRow: {
    flexDirection:     'row',
    alignItems:        'center',
    justifyContent:    'space-between',
    paddingHorizontal:  spacing.lg,
    paddingVertical:    spacing.md,
    borderBottomColor: Colors.borderSub,
    borderBottomWidth: StyleSheet.hairlineWidth,
  },
  deviceName: { color: Colors.textPrimary, fontSize: themeFontSize.base, fontWeight: themeFontWeight.semibold },
  deviceId:   { color: Colors.textMuted, fontSize: themeFontSize.xs, marginTop: 2 },
  connectArrow: { color: Colors.purple, fontSize: themeFontSize.xxl, fontWeight: themeFontWeight.regular },

  badge: {
    borderRadius:      themeRadius.sm,
    paddingHorizontal: spacing.sm,
    paddingVertical:    4,
  },
  badgeText: { color: '#fff', fontSize: themeFontSize.sm, fontWeight: themeFontWeight.semibold },

  colorRow: {
    paddingHorizontal: spacing.md,
    paddingBottom:     spacing.md,
    gap:               10,
    flexDirection:     'row',
    alignItems:        'center',
  },
  colorSwatch: {
    width:        36,
    height:       36,
    borderRadius: 18,
  },
  colorSwatchSelected: {
    borderWidth:  3,
    borderColor:  '#fff',
  },
  dotPreview: {
    width:          40,
    height:         40,
    borderRadius:   20,
    alignItems:     'center',
    justifyContent: 'center',
  },
  dotPreviewText: { color: '#fff', fontSize: themeFontSize.md, fontWeight: themeFontWeight.heavy },

  tileMsg: {
    color:             Colors.textMuted,
    fontSize:           themeFontSize.sm,
    textAlign:         'center',
    marginTop:          spacing.sm,
    paddingHorizontal:  spacing.xl,
    lineHeight:         17,
  },

  footer: { paddingVertical: spacing.xxxl, alignItems: 'center' },
  footerText: { color: Colors.borderSub, fontSize: themeFontSize.sm },
});
