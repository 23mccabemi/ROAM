import React, { useCallback, useEffect, useState } from 'react';
import {
  View, Text, TouchableOpacity, ScrollView, StyleSheet, ActivityIndicator,
} from 'react-native';
import type { Device } from 'react-native-ble-plx';

import { meshtasticService, getLastConnectedDeviceId } from '../services/meshtastic';
import { useNodeStore } from '../store/nodeStore';
import Icon from './icons/Icon';
import { Colors } from '../utils/colors';
import {
  fontSize as themeFontSize, fontWeight as themeFontWeight,
  radius as themeRadius, spacing, shadow,
} from '../utils/theme';

/**
 * "Connect your node" overlay — shown whenever there's no BLE link to the
 * node. Dismissible via the X: the user can browse the app while the service
 * keeps reconnecting to the previously paired node in the background, but any
 * node-dependent action (send, ping, status, SOS) re-surfaces this popup via
 * requireNodeConnection(). Scans automatically and lists devices in a
 * scrollable wheel, Meshtastic-looking names (starting with 'M') first.
 */
export default function ConnectNodeOverlay() {
  const connectionState = useNodeStore(s => s.connectionState);
  const dismissed       = useNodeStore(s => s.connectPromptDismissed);
  const setDismissed    = useNodeStore(s => s.setConnectPromptDismissed);
  const setConnectedDevice     = useNodeStore(s => s.setConnectedDevice);
  const setConnectedDeviceName = useNodeStore(s => s.setConnectedDeviceName);

  const [devices,      setDevices]      = useState<Device[]>([]);
  const [scanning,     setScanning]     = useState(false);
  const [connectingId, setConnectingId] = useState<string | null>(null);

  const visible = connectionState !== 'connected' && !dismissed;

  const handleDismiss = useCallback(() => {
    setDismissed(true);
    // Keep trying the previously paired node in the background so the app
    // reconnects on its own while the user browses.
    const lastId = getLastConnectedDeviceId();
    if (lastId && connectionState !== 'connecting') {
      meshtasticService.connect(lastId).catch(() => {});
    }
  }, [setDismissed, connectionState]);

  const runScan = useCallback(async () => {
    if (scanning) return;
    setScanning(true);
    try {
      const found = await meshtasticService.scanForDevices(6000);
      // Devices whose name starts with 'M' (Meshtastic_xxxx) first, then the
      // rest alphabetically; unnamed devices sink to the bottom.
      const sorted = [...found].sort((a, b) => {
        const an = a.name ?? '';
        const bn = b.name ?? '';
        const aM = an.toUpperCase().startsWith('M') ? 0 : an ? 1 : 2;
        const bM = bn.toUpperCase().startsWith('M') ? 0 : bn ? 1 : 2;
        if (aM !== bM) return aM - bM;
        return an.localeCompare(bn);
      });
      setDevices(sorted);
    } catch { /* BLE off / permission — the empty state hints at rescanning */ }
    finally { setScanning(false); }
  }, [scanning]);

  // Auto-scan whenever the overlay appears
  useEffect(() => {
    if (visible && !scanning && devices.length === 0) {
      runScan();
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [visible]);

  const connectTo = useCallback(async (device: Device) => {
    if (connectingId) return;
    setConnectingId(device.id);
    try {
      await meshtasticService.connect(device.id);
      setConnectedDevice(device.id);
      setConnectedDeviceName(device.name ?? null);
    } catch { /* stays visible — user can retry */ }
    finally { setConnectingId(null); }
  }, [connectingId, setConnectedDevice, setConnectedDeviceName]);

  if (!visible) return null;

  const busy = connectingId !== null || connectionState === 'connecting';

  return (
    <View style={styles.backdrop} pointerEvents="auto">
      <View style={[styles.card, shadow.overlay]}>
        <TouchableOpacity
          style={styles.closeBtn}
          onPress={handleDismiss}
          hitSlop={{ top: 12, bottom: 12, left: 12, right: 12 }}>
          <Icon name="close" size={20} color={Colors.textMuted} />
        </TouchableOpacity>
        <Text style={styles.title}>Connect Your Node</Text>
        <Text style={styles.subtitle}>
          {busy ? 'Connecting…' : scanning ? 'Scanning for nodes…' : 'Pick your Meshtastic node to join the mesh'}
        </Text>

        <ScrollView style={styles.list} showsVerticalScrollIndicator>
          {devices.length === 0 && !scanning ? (
            <Text style={styles.emptyText}>
              No Bluetooth devices found.{'\n'}Make sure your node is powered on.
            </Text>
          ) : (
            devices.map(d => (
              <TouchableOpacity
                key={d.id}
                style={styles.deviceRow}
                activeOpacity={0.7}
                disabled={busy}
                onPress={() => connectTo(d)}>
                <View style={styles.deviceInfo}>
                  <Text style={styles.deviceName} numberOfLines={1}>
                    {d.name ?? 'Unnamed device'}
                  </Text>
                  <Text style={styles.deviceId} numberOfLines={1}>{d.id}</Text>
                </View>
                {connectingId === d.id
                  ? <ActivityIndicator color={Colors.purple} size="small" />
                  : <Icon name="chevron-right" size={20} color={Colors.purple} />}
              </TouchableOpacity>
            ))
          )}
          {scanning && (
            <View style={styles.scanningRow}>
              <ActivityIndicator color={Colors.purple} size="small" />
              <Text style={styles.scanningText}>Scanning…</Text>
            </View>
          )}
        </ScrollView>

        <TouchableOpacity
          style={[styles.rescanBtn, (scanning || busy) && styles.rescanBtnDisabled]}
          onPress={runScan}
          disabled={scanning || busy}
          activeOpacity={0.8}>
          <Text style={styles.rescanText}>{scanning ? 'Scanning…' : 'Scan Again'}</Text>
        </TouchableOpacity>
      </View>
    </View>
  );
}

const styles = StyleSheet.create({
  backdrop: {
    ...StyleSheet.absoluteFillObject,
    backgroundColor:   'rgba(0,0,0,0.75)',
    alignItems:        'center',
    justifyContent:    'center',
    paddingHorizontal:  spacing.xxl,
    zIndex:             100,
  },
  card: {
    width:           '100%',
    maxWidth:         360,
    backgroundColor: Colors.bgHeader,
    borderRadius:     themeRadius.lg,
    borderWidth:      1,
    borderColor:     Colors.borderSub,
    padding:          spacing.xl,
  },
  closeBtn: {
    position: 'absolute',
    top:       spacing.md,
    right:     spacing.md,
    zIndex:    1,
    padding:   spacing.xs,
  },
  title: {
    color:      Colors.textPrimary,
    fontSize:   themeFontSize.xxl,
    fontWeight: themeFontWeight.bold,
    textAlign:  'center',
    lineHeight:  28,
  },
  subtitle: {
    color:        Colors.textMuted,
    fontSize:     themeFontSize.md,
    textAlign:    'center',
    lineHeight:    19,
    marginTop:     spacing.xs,
    marginBottom:  spacing.md,
  },

  list: {
    maxHeight:       300,
    backgroundColor: Colors.bgCard,
    borderRadius:     themeRadius.md,
    borderWidth:      1,
    borderColor:     Colors.borderSub,
  },
  deviceRow: {
    flexDirection:     'row',
    alignItems:        'center',
    justifyContent:    'space-between',
    paddingHorizontal:  spacing.lg,
    paddingVertical:    spacing.md,
    minHeight:          56,
    borderBottomColor: Colors.borderSub,
    borderBottomWidth: StyleSheet.hairlineWidth,
  },
  deviceInfo: { flex: 1, minWidth: 0, marginRight: spacing.md },
  deviceName: { color: Colors.textPrimary, fontSize: themeFontSize.base, fontWeight: themeFontWeight.semibold, lineHeight: 20 },
  deviceId:   { color: Colors.textMuted, fontSize: themeFontSize.xs, lineHeight: 15, marginTop: 1 },

  emptyText: {
    color:      Colors.textMuted,
    fontSize:   themeFontSize.md,
    textAlign:  'center',
    lineHeight:  20,
    padding:     spacing.xl,
  },
  scanningRow: {
    flexDirection:  'row',
    alignItems:     'center',
    justifyContent: 'center',
    gap:             spacing.sm,
    paddingVertical: spacing.md,
  },
  scanningText: { color: Colors.textMuted, fontSize: themeFontSize.md },

  rescanBtn: {
    marginTop:       spacing.md,
    minHeight:        48,
    borderRadius:     themeRadius.md,
    backgroundColor: Colors.purpleDeep,
    alignItems:      'center',
    justifyContent:  'center',
  },
  rescanBtnDisabled: { opacity: 0.5 },
  rescanText: { color: '#fff', fontSize: themeFontSize.lg, fontWeight: themeFontWeight.bold },
});
