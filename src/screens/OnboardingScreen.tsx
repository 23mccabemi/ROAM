import React, { useState, useRef, useCallback, useEffect } from 'react';
import {
  View, Text, TouchableOpacity, TextInput, StyleSheet,
  SafeAreaView, Alert, Dimensions, Share, ActivityIndicator,
  ScrollView,
} from 'react-native';
import { KeyboardAvoidingView } from 'react-native-keyboard-controller';
import QRCode from 'react-native-qrcode-svg';
import { Camera, CameraType } from 'react-native-camera-kit';
import type { Device } from 'react-native-ble-plx';

import {
  getStoredKey,
  getStoredCrewCode,
  storeKey,
  storeCrewCode,
  encodeQRPayload,
  decodeQRPayload,
  deriveKeyFromCode,
  generateCrewAndDeriveKey,
} from '../services/crypto';
import { meshtasticService } from '../services/meshtastic';
import { useNodeStore } from '../store/nodeStore';
import { Colors } from '../utils/colors';
import { fontSize as themeFontSize, fontWeight as themeFontWeight, radius as themeRadius, spacing } from '../utils/theme';
import Icon from '../components/icons/Icon';
import type { OnReadCodeData } from 'react-native-camera-kit/dist/CameraProps';

type Step = 0 | 1 | 2;
type Mode = 'join' | 'create';
type JoinTab = 'qr' | 'code';

interface Props {
  onKeySet: () => void;
}

const { width: SCREEN_W } = Dimensions.get('window');

// ── Main screen ───────────────────────────────────────────────────────────────

export default function OnboardingScreen({ onKeySet }: Props) {
  const [step, setStep] = useState<Step>(0);
  const [mode, setMode] = useState<Mode>('join');

  const connectionState = useNodeStore(s => s.connectionState);

  // Auto-advance from step 0 to step 1 when BLE connection completes.
  useEffect(() => {
    if (connectionState === 'connected' && step === 0) {
      const t = setTimeout(() => setStep(1), 600);
      return () => clearTimeout(t);
    }
  }, [connectionState, step]);

  function goJoin()   { setMode('join');   setStep(2); }
  function goCreate() { setMode('create'); setStep(2); }
  function goBack()   { setStep(s => (s > 0 ? (s - 1) as Step : 0)); }

  return (
    <SafeAreaView style={styles.root}>
      <View style={styles.titleRow}>
        <Text style={styles.title}>ROAM</Text>
        <Text style={styles.subtitle}>
          {step === 0 ? 'Connect your node' :
           step === 1 ? 'Set up your group' :
           mode === 'join' ? 'Join a group' : 'Create a group'}
        </Text>
      </View>

      {step === 0 && <ConnectStep />}
      {step === 1 && <ChooseStep onJoin={goJoin} onCreate={goCreate} />}
      {step === 2 && mode === 'join'   && <JoinStep   onKeySet={onKeySet} onBack={goBack} />}
      {step === 2 && mode === 'create' && <CreateStep onKeySet={onKeySet} onBack={goBack} />}
    </SafeAreaView>
  );
}

// ── Step 0: Connect to node ───────────────────────────────────────────────────

function ConnectStep() {
  const connectionState   = useNodeStore(s => s.connectionState);
  const [scanning, setScanning]     = useState(false);
  const [devices, setDevices]       = useState<Device[]>([]);
  const [connecting, setConnecting] = useState<string | null>(null);

  async function handleScan() {
    setScanning(true);
    setDevices([]);
    if (useNodeStore.getState().connectionState !== 'connected') {
      await meshtasticService.disconnect().catch(() => {});
    }
    try {
      const found = await meshtasticService.scanForDevices(8000);
      const sorted = [...found]
        .sort((a, b) => {
          const aName = (a.name ?? a.localName ?? '').toLowerCase();
          const bName = (b.name ?? b.localName ?? '').toLowerCase();
          // Any device whose name starts with 'm' goes to the top.
          const aM = aName.startsWith('m');
          const bM = bName.startsWith('m');
          if (aM !== bM) return aM ? -1 : 1;
          return (b.rssi ?? -200) - (a.rssi ?? -200);
        })
        .slice(0, 10);
      setDevices(sorted);
      if (sorted.length === 0) Alert.alert('No devices found', 'Make sure your node is powered on and nearby.');
    } catch {
      Alert.alert('Scan failed', 'Make sure Bluetooth is enabled and try again.');
    } finally {
      setScanning(false);
    }
  }

  async function handleConnect(device: Device) {
    setConnecting(device.id);
    try {
      await meshtasticService.connect(device.id);
      if (useNodeStore.getState().connectionState !== 'connected') {
        const reason = meshtasticService.lastError ?? 'Unknown error';
        Alert.alert('Connection failed', reason);
      }
    } catch (e) {
      Alert.alert('Connection failed', e instanceof Error ? e.message : String(e));
    } finally {
      setConnecting(null);
    }
  }

  const isConnected = connectionState === 'connected';

  return (
    <View style={styles.connectWrap}>
      {/* Status row */}
      <View style={styles.statusRow}>
        <View style={[styles.statusDot, isConnected ? styles.dotOn : styles.dotOff]} />
        <Text style={styles.statusText}>
          {isConnected
            ? 'Node connected — hang tight…'
            : connectionState === 'connecting' ? 'Connecting…'
            : connectionState === 'scanning'   ? 'Scanning…'
            : 'Node not connected'}
        </Text>
        {!isConnected && connectionState !== 'connecting' && connectionState !== 'scanning' && (
          <TouchableOpacity
            style={[styles.scanBtn, scanning && styles.btnDisabled]}
            onPress={handleScan}
            disabled={scanning}>
            {scanning
              ? <ActivityIndicator color={Colors.lavender} size="small" />
              : <Text style={styles.scanBtnText}>Scan</Text>
            }
          </TouchableOpacity>
        )}
      </View>

      {/* Device list */}
      {devices.length > 0 && (
        <ScrollView
          style={styles.deviceList}
          showsVerticalScrollIndicator={devices.length > 5}>
          {devices.map(d => (
            <TouchableOpacity
              key={d.id}
              style={styles.deviceRow}
              onPress={() => handleConnect(d)}
              disabled={connecting !== null}>
              {connecting === d.id
                ? <ActivityIndicator color={Colors.purple} size="small" style={{ marginRight: 8 }} />
                : <View style={styles.deviceDot} />
              }
              <Text style={styles.deviceName}>{d.name ?? d.localName ?? d.id}</Text>
              {d.rssi != null && <Text style={styles.deviceRssi}>{d.rssi} dBm</Text>}
            </TouchableOpacity>
          ))}
        </ScrollView>
      )}

      {/* Prompt to scan when no devices shown yet */}
      {!isConnected && devices.length === 0 && connectionState !== 'scanning' && connectionState !== 'connecting' && (
        <Text style={styles.promptText}>Tap Scan to find nearby nodes.</Text>
      )}
    </View>
  );
}

// ── Step 1: Choose join or create ─────────────────────────────────────────────

function ChooseStep({ onJoin, onCreate }: { onJoin: () => void; onCreate: () => void }) {
  return (
    <View style={styles.chooseWrap}>
      <TouchableOpacity style={styles.chooseBtn} onPress={onJoin}>
        <Text style={styles.chooseBtnTitle}>Join Existing Group</Text>
        <Text style={styles.chooseBtnSub}>Scan a QR code or enter a 6-digit code</Text>
      </TouchableOpacity>

      <TouchableOpacity style={[styles.chooseBtn, styles.chooseBtnSecondary]} onPress={onCreate}>
        <Text style={styles.chooseBtnTitle}>Create New Group</Text>
        <Text style={styles.chooseBtnSub}>Generate a fresh channel key for tonight</Text>
      </TouchableOpacity>
    </View>
  );
}

// ── Step 2a: Join — QR scan or code entry ─────────────────────────────────────

function JoinStep({ onKeySet, onBack }: { onKeySet: () => void; onBack: () => void }) {
  const [joinTab, setJoinTab] = useState<JoinTab>('qr');

  return (
    <View style={styles.stepWrap}>
      {/* Back */}
      <TouchableOpacity style={styles.backBtn} onPress={onBack}>
        <View style={styles.backBtnInner}>
          <Icon name="chevron-left" size={22} color={Colors.purple} />
          <Text style={styles.backBtnText}>Back</Text>
        </View>
      </TouchableOpacity>

      {/* Tab bar */}
      <View style={styles.tabBar}>
        <TabBtn label="Scan QR"    active={joinTab === 'qr'}   onPress={() => setJoinTab('qr')} />
        <TabBtn label="Enter Code" active={joinTab === 'code'} onPress={() => setJoinTab('code')} />
      </View>

      {/* Tab content */}
      <View style={styles.tabContent}>
        {joinTab === 'qr'   && <ScanTab   onKeySet={onKeySet} />}
        {joinTab === 'code' && <EnterCodeTab onKeySet={onKeySet} />}
      </View>
    </View>
  );
}

// ── Step 2b: Create — generate key, show code + QR ───────────────────────────

function CreateStep({ onKeySet, onBack }: { onKeySet: () => void; onBack: () => void }) {
  const [code, setCode]             = useState<string | null>(null);
  const [keyB64, setKeyB64]         = useState<string | null>(null);
  const [generating, setGenerating] = useState(false);
  const [genError, setGenError]     = useState<string | null>(null);

  useEffect(() => {
    const existingKey  = getStoredKey();
    const existingCode = getStoredCrewCode();
    if (existingKey && existingCode) {
      setCode(existingCode);
      setKeyB64(existingKey);
    } else {
      generate();
    }
  // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  async function generate() {
    setGenerating(true);
    setGenError(null);
    try {
      const newCode = await generateCrewAndDeriveKey();
      setCode(newCode);
      setKeyB64(getStoredKey());
    } catch (e) {
      const msg = e instanceof Error ? e.message : String(e);
      setGenError(`Key generation failed: ${msg}`);
    } finally {
      setGenerating(false);
    }
  }

  async function handleShare() {
    if (!code) return;
    try {
      await Share.share({
        message:
          `Join my RaveNet group!\n\n` +
          `Group code: ${formatCode(code)}\n\n` +
          `Open ROAM → Enter Code → type ${formatCode(code)}`,
      });
    } catch { /* user cancelled */ }
  }

  const qrPayload = keyB64 ? encodeQRPayload(keyB64) : null;

  return (
    <ScrollView contentContainerStyle={styles.createWrap}>
      {/* Back */}
      <TouchableOpacity style={styles.backBtn} onPress={onBack}>
        <View style={styles.backBtnInner}>
          <Icon name="chevron-left" size={22} color={Colors.purple} />
          <Text style={styles.backBtnText}>Back</Text>
        </View>
      </TouchableOpacity>

      {genError ? (
        <View style={styles.generatingBox}>
          <Text style={styles.genErrorText}>{genError}</Text>
          <TouchableOpacity style={[styles.primaryBtn, { marginTop: 20 }]} onPress={generate}>
            <Text style={styles.primaryBtnText}>Try Again</Text>
          </TouchableOpacity>
        </View>
      ) : generating || !code || !qrPayload ? (
        <View style={styles.generatingBox}>
          <ActivityIndicator color={Colors.purple} size="large" />
          <Text style={styles.generatingLabel}>Generating group key…</Text>
        </View>
      ) : (
        <>
          <Text style={styles.hint}>
            Share this code or QR with your group before you head out.
          </Text>

          <View style={styles.codeDisplay}>
            <Text style={styles.codeLabel}>Group Code</Text>
            <Text style={styles.codeValue}>{formatCode(code)}</Text>
          </View>

          <View style={styles.qrBox}>
            <QRCode
              value={qrPayload}
              size={SCREEN_W * 0.42}
              color={Colors.lavender}
              backgroundColor={Colors.bgCard}
              quietZone={12}
            />
          </View>

          <TouchableOpacity style={styles.primaryBtn} onPress={onKeySet}>
            <Text style={styles.primaryBtnText}>Go to Chats</Text>
          </TouchableOpacity>

          <TouchableOpacity style={styles.ghostBtn} onPress={handleShare}>
            <Text style={styles.ghostBtnText}>Share Code via Text</Text>
          </TouchableOpacity>
        </>
      )}
    </ScrollView>
  );
}

// ── QR scan tab (unchanged logic) ─────────────────────────────────────────────

function ScanTab({ onKeySet }: { onKeySet: () => void }) {
  const [scanned, setScanned] = useState(false);

  const handleScan = useCallback((event: OnReadCodeData) => {
    if (scanned) return;
    const key = decodeQRPayload(event.nativeEvent.codeStringValue);
    if (!key) return;

    setScanned(true);
    storeKey(key);
    Alert.alert('Group channel set', "Key loaded from QR. You're in.", [
      { text: "Let's go", onPress: onKeySet },
    ]);
  }, [scanned, onKeySet]);

  return (
    <View style={styles.tabInner}>
      <Text style={styles.hint}>Point at a group member's QR code.</Text>

      <View style={styles.cameraBox}>
        {scanned ? (
          <View style={styles.successBox}>
            <Text style={styles.successIcon}>✓</Text>
            <Text style={styles.successLabel}>Key scanned</Text>
          </View>
        ) : (
          <Camera
            style={{ flex: 1 }}
            cameraType={CameraType.Back}
            scanBarcode
            showFrame
            frameColor={Colors.purple}
            laserColor="transparent"
            onReadCode={handleScan}
          />
        )}
      </View>

      <Text style={styles.hintSmall}>Only RaveNet QR codes are accepted.</Text>
    </View>
  );
}

// ── 6-digit code entry tab (unchanged logic) ──────────────────────────────────

function EnterCodeTab({ onKeySet }: { onKeySet: () => void }) {
  const [digits, setDigits]     = useState('');
  const [deriving, setDeriving] = useState(false);
  const inputRef = useRef<TextInput>(null);

  const canJoin = digits.length === 6 && !deriving;

  async function handleJoin() {
    if (!canJoin) return;
    setDeriving(true);
    try {
      const keyB64 = await deriveKeyFromCode(digits);
      storeKey(keyB64);
      storeCrewCode(digits);
      onKeySet();
    } catch {
      Alert.alert('Error', 'Could not derive key. Try again.');
      setDeriving(false);
    }
  }

  return (
    <KeyboardAvoidingView
      style={styles.tabInner}
      behavior="padding">

      <Text style={styles.hint}>
        Enter the 6-digit code your group organizer shared.
      </Text>

      <TouchableOpacity
        style={styles.digitRow}
        onPress={() => inputRef.current?.focus()}
        activeOpacity={1}>
        {[0, 1, 2, 3, 4, 5].map(i => (
          <View
            key={i}
            style={[
              styles.digitBox,
              digits[i]           ? styles.digitBoxFilled : null,
              i === digits.length ? styles.digitBoxCursor : null,
            ]}>
            <Text style={styles.digitChar}>{digits[i] ?? ''}</Text>
          </View>
        ))}
      </TouchableOpacity>

      <TextInput
        ref={inputRef}
        style={styles.hiddenInput}
        keyboardType="number-pad"
        maxLength={6}
        value={digits}
        onChangeText={v => setDigits(v.replace(/\D/g, ''))}
        autoFocus
      />

      <TouchableOpacity
        style={[styles.primaryBtn, !canJoin && styles.btnDisabled]}
        onPress={handleJoin}
        disabled={!canJoin}>
        {deriving
          ? <ActivityIndicator color="#fff" />
          : <Text style={styles.primaryBtnText}>Join Group</Text>
        }
      </TouchableOpacity>

      {deriving && (
        <Text style={styles.derivingHint}>Deriving encryption key…</Text>
      )}
    </KeyboardAvoidingView>
  );
}

// ── Shared helpers ─────────────────────────────────────────────────────────────

function TabBtn({ label, active, onPress }: { label: string; active: boolean; onPress: () => void }) {
  return (
    <TouchableOpacity style={[styles.tab, active && styles.tabActive]} onPress={onPress}>
      <Text style={[styles.tabText, active && styles.tabTextActive]}>{label}</Text>
    </TouchableOpacity>
  );
}

function formatCode(code: string): string {
  return `${code.slice(0, 3)} ${code.slice(3)}`;
}

// ── Styles ────────────────────────────────────────────────────────────────────

const styles = StyleSheet.create({
  root: { flex: 1, backgroundColor: Colors.bg },

  titleRow: { alignItems: 'center', paddingTop: spacing.xxl, paddingBottom: spacing.xl },
  title: { color: Colors.lavender, fontSize: themeFontSize.display, fontWeight: themeFontWeight.black, letterSpacing: 2 },
  subtitle: { color: Colors.textMuted, fontSize: themeFontSize.md, marginTop: 4 },

  // ── Step 0: Connect ──
  connectWrap: {
    marginHorizontal: spacing.lg,
    backgroundColor:  Colors.bgCard,
    borderRadius:     themeRadius.lg,
    borderWidth:      1,
    borderColor:      Colors.borderSub,
    padding:          spacing.md,
    flex:             1,
  },
  statusRow: { flexDirection: 'row', alignItems: 'center', gap: spacing.sm },
  statusDot: { width: 10, height: 10, borderRadius: 5 },
  dotOn:     { backgroundColor: Colors.purple },
  dotOff:    { backgroundColor: Colors.pink },
  statusText: { flex: 1, color: Colors.textMuted, fontSize: themeFontSize.md },
  scanBtn: {
    backgroundColor:  Colors.purpleDeep,
    borderRadius:      themeRadius.sm,
    paddingHorizontal: spacing.md,
    paddingVertical:   spacing.xs,
  },
  scanBtnText: { color: Colors.lavender, fontSize: themeFontSize.md, fontWeight: themeFontWeight.bold },
  deviceList: { marginTop: 10, maxHeight: 5 * 44 },
  deviceRow: {
    flexDirection:    'row',
    alignItems:       'center',
    paddingVertical:   spacing.sm,
    paddingHorizontal: spacing.xs,
    borderRadius:      themeRadius.sm,
    backgroundColor:  Colors.bg,
    gap:               spacing.sm,
    marginBottom:      2,
  },
  deviceDot: { width: 8, height: 8, borderRadius: 4, backgroundColor: Colors.purple },
  deviceName: { flex: 1, color: Colors.textPrimary, fontSize: themeFontSize.md },
  deviceRssi: { color: Colors.textMuted, fontSize: themeFontSize.sm },
  promptText: { color: Colors.textMuted, fontSize: themeFontSize.md, textAlign: 'center', marginTop: 20 },

  // ── Step 1: Choose ──
  chooseWrap: {
    flex:              1,
    paddingHorizontal: spacing.xl,
    paddingTop:        spacing.md,
    gap:               spacing.md,
  },
  chooseBtn: {
    backgroundColor:  Colors.purpleDeep,
    borderRadius:     themeRadius.lg,
    paddingVertical:  spacing.xxl,
    paddingHorizontal: spacing.xxl,
    alignItems:       'center',
  },
  chooseBtnSecondary: { backgroundColor: Colors.bgCard, borderWidth: 1, borderColor: Colors.borderSub },
  chooseBtnTitle: { color: Colors.textPrimary, fontSize: themeFontSize.xl, fontWeight: themeFontWeight.heavy },
  chooseBtnSub:   { color: Colors.textMuted, fontSize: themeFontSize.md, marginTop: 6, textAlign: 'center' },

  // ── Step 2 wrappers ──
  stepWrap: { flex: 1 },
  createWrap: { paddingHorizontal: spacing.xl, paddingBottom: spacing.xxxl },

  backBtn: { paddingHorizontal: spacing.lg, paddingVertical: spacing.sm },
  backBtnInner: { flexDirection: 'row', alignItems: 'center', gap: 2 },
  backBtnText: { color: Colors.purple, fontSize: themeFontSize.lg, fontWeight: themeFontWeight.semibold },

  // ── Tab bar (Join step) ──
  tabBar: {
    flexDirection:    'row',
    marginHorizontal:  spacing.lg,
    backgroundColor:  Colors.bgCard,
    borderRadius:      themeRadius.md,
    padding:           spacing.xs,
    borderWidth:       1,
    borderColor:      Colors.borderSub,
    marginBottom:      spacing.md,
  },
  tab:          { flex: 1, paddingVertical: 9, alignItems: 'center', borderRadius: themeRadius.sm },
  tabActive:    { backgroundColor: Colors.purpleDeep },
  tabText:      { color: Colors.textMuted, fontSize: themeFontSize.md, fontWeight: themeFontWeight.semibold },
  tabTextActive:{ color: Colors.lavender },

  tabContent: { flex: 1 },
  tabInner:   { flex: 1, alignItems: 'center', paddingHorizontal: spacing.xl, paddingTop: spacing.sm },

  // ── Camera / QR scan ──
  cameraBox: {
    width:        SCREEN_W - 40,
    aspectRatio:  1,
    borderRadius:  themeRadius.lg,
    overflow:     'hidden',
    borderWidth:   2,
    borderColor:  Colors.purple,
    marginBottom:  spacing.md,
  },
  successBox: {
    flex: 1, backgroundColor: Colors.purpleDeep, alignItems: 'center', justifyContent: 'center',
  },
  successIcon:  { fontSize: 56, color: Colors.lavender },
  successLabel: { color: Colors.lavender, fontSize: themeFontSize.xl, fontWeight: themeFontWeight.bold, marginTop: 10 },

  // ── Code entry ──
  digitRow: { flexDirection: 'row', gap: 10, marginVertical: spacing.xxl },
  digitBox: {
    width:            44,
    height:           56,
    borderRadius:     themeRadius.sm,
    borderWidth:       2,
    borderColor:     Colors.borderSub,
    backgroundColor: Colors.bgCard,
    alignItems:      'center',
    justifyContent:  'center',
  },
  digitBoxFilled: { borderColor: Colors.purple },
  digitBoxCursor: { borderColor: Colors.pinkLight },
  digitChar: { color: Colors.textPrimary, fontSize: 24, fontWeight: themeFontWeight.bold },
  hiddenInput: { position: 'absolute', opacity: 0, width: 0, height: 0 },
  derivingHint: { color: Colors.textMuted, fontSize: themeFontSize.md, marginTop: spacing.md },

  // ── Create crew ──
  generatingBox: { flex: 1, alignItems: 'center', justifyContent: 'center', gap: spacing.lg, minHeight: 200 },
  generatingLabel: { color: Colors.textMuted, fontSize: themeFontSize.base },
  genErrorText: { color: Colors.pink, fontSize: themeFontSize.md, textAlign: 'center', lineHeight: 20, paddingHorizontal: spacing.sm },

  codeDisplay: {
    alignItems:       'center',
    backgroundColor:  Colors.bgCard,
    borderRadius:     themeRadius.lg,
    paddingVertical:   spacing.lg,
    paddingHorizontal: spacing.xxxl,
    borderWidth:       1,
    borderColor:      Colors.borderSub,
    marginBottom:     spacing.lg,
    width:            '100%',
  },
  codeLabel: { color: Colors.textMuted, fontSize: themeFontSize.sm, fontWeight: themeFontWeight.semibold, letterSpacing: 1 },
  codeValue: { color: Colors.lavender, fontSize: 42, fontWeight: themeFontWeight.black, letterSpacing: 8, marginTop: 4 },

  qrBox: {
    padding:         spacing.md,
    backgroundColor: Colors.bgCard,
    borderRadius:    themeRadius.lg,
    borderWidth:     1,
    borderColor:    Colors.borderSub,
    marginBottom:   spacing.lg,
    alignSelf:      'center',
  },

  // ── Modem tags ──
  modemRow: { flexDirection: 'row', gap: spacing.sm, marginBottom: spacing.xl },
  modemTag: {
    backgroundColor:  Colors.bgCard,
    borderRadius:      themeRadius.sm,
    paddingHorizontal: spacing.sm,
    paddingVertical:    spacing.xs,
    borderWidth:       1,
    borderColor:      Colors.borderSub,
    alignItems:       'center',
  },
  modemTagLabel: { color: Colors.textMuted, fontSize: themeFontSize.xs, fontWeight: themeFontWeight.semibold },
  modemTagValue: { color: Colors.purple,    fontSize: themeFontSize.md, fontWeight: themeFontWeight.bold, marginTop: 2 },

  // ── Hints ──
  hint: { color: Colors.textMuted, fontSize: themeFontSize.md, textAlign: 'center', lineHeight: 20, marginBottom: spacing.lg },
  hintSmall: { color: Colors.borderSub, fontSize: themeFontSize.sm, textAlign: 'center', marginTop: 10 },

  // ── Buttons ──
  primaryBtn: {
    backgroundColor:  Colors.purpleDeep,
    borderRadius:      themeRadius.md,
    paddingVertical:   spacing.md,
    width:            '100%',
    alignItems:       'center',
    marginBottom:      10,
  },
  btnDisabled:    { opacity: 0.4 },
  primaryBtnText: { color: '#fff', fontSize: themeFontSize.lg, fontWeight: themeFontWeight.bold },

  ghostBtn: { paddingVertical: spacing.md, width: '100%', alignItems: 'center' },
  ghostBtnText: { color: Colors.textMuted, fontSize: themeFontSize.md },
});
