import React, { useEffect, useRef, useState } from 'react';
import { NavigationContainer, createNavigationContainerRef } from '@react-navigation/native';
import { createBottomTabNavigator, BottomTabBar } from '@react-navigation/bottom-tabs';
import { SafeAreaProvider } from 'react-native-safe-area-context';
import { KeyboardProvider } from 'react-native-keyboard-controller';
import { Text, StyleSheet, Alert, AppState } from 'react-native';
import Icon from './src/components/icons/Icon';

import ChatScreen         from './src/screens/ChatScreen';
import MapScreen          from './src/screens/MapScreen';
import SettingsScreen     from './src/screens/SettingsScreen';
import OnboardingScreen   from './src/screens/OnboardingScreen';
import NodeStatusBar      from './src/components/NodeStatusBar';
import ConnectNodeOverlay from './src/components/ConnectNodeOverlay';

import { requestAllPermissions } from './src/services/permissions';
import { getStoredFirstName } from './src/store/nodeStore';
import NameSetupScreen from './src/screens/NameSetupScreen';

import { Colors } from './src/utils/colors';
import { text as themeText, fontSize as themeFontSize, fontWeight as themeFontWeight } from './src/utils/theme';
import { meshtasticService, getLastConnectedDeviceId } from './src/services/meshtastic';
import { locationService }     from './src/services/location';
import { parseMessageMeta }    from './src/services/battery';
import { notificationService } from './src/services/notifications';
import { flushQueuedMessages } from './src/services/outbox';
import { initialsFrom }        from './src/utils/identity';

import { useNodeStore } from './src/store/nodeStore';
import { useChatStore } from './src/store/chatStore';
import { useCrewStore } from './src/store/crewStore';
import { useHopStore, computeHopWaypoints } from './src/store/hopStore';
import { useAlertStore } from './src/store/alertStore';
import { mergeRetiredIdentity } from './src/services/identityMerge';

import type {
  ConnectionState,
  ParsedMessage,
  ParsedPosition,
  ParsedNodeInfo,
  ParsedAck,
  ParsedDeviceMetrics,
} from './src/services/meshtastic';
import { BROADCAST_ADDR, STATUS_MAX_LEN } from './src/utils/constants';

const Tab = createBottomTabNavigator();

// Module-level ref so event handlers (SOS alerts) can navigate outside screens.
const navigationRef = createNavigationContainerRef();

function AppInner() {
  const [hasName, setHasName] = useState<boolean>(() => getStoredFirstName() !== '');
  // Reactive: set to false by Leave Crew action in CrewSidebar, true by OnboardingScreen
  const hasKey = useNodeStore(s => s.crewKeySet);

  const setConnectionState = useNodeStore(s => s.setConnectionState);
  const setMyNodeNum       = useNodeStore(s => s.setMyNodeNum);
  const addIncoming        = useChatStore(s => s.addIncoming);
  const addColorChange     = useChatStore(s => s.addColorChange);
  const markDelivered      = useChatStore(s => s.markDelivered);
  const markFailed         = useChatStore(s => s.markFailed);
  const addGroupAck        = useChatStore(s => s.addGroupAck);
  const updatePosition     = useCrewStore(s => s.updatePosition);
  const patchFromNodeInfo  = useCrewStore(s => s.patchFromNodeInfo);

  // One-time-per-session guard for the low node battery warning.
  const lowBatteryWarnedRef = useRef(false);

  useEffect(() => {
    requestAllPermissions();
    notificationService.init();
  }, []);

  // Auto-connect to the last known node on startup
  useEffect(() => {
    const lastId = getLastConnectedDeviceId();
    if (lastId) {
      meshtasticService.connect(lastId).catch(() => {});
    }
  }, []);

  useEffect(() => {
    // ── Meshtastic event handlers ─────────────────────────────────────────

    function onConnectionChange(state: ConnectionState) {
      setConnectionState(state);
      if (state === 'connected') {
        // Re-arm the connect popup for the NEXT disconnect (a fresh drop
        // should prompt once, dismissible again via its X).
        useNodeStore.getState().setConnectPromptDismissed(false);
        locationService.start();
        // Keep the process + BLE link alive while backgrounded so messages
        // are received and ACKs/ping replies go out without the app on screen.
        notificationService.startMeshService();
        // Immediately ask the mesh who's out there. Small delay lets the
        // node's config dump finish first. Crew that don't answer fail the
        // delivery timeout and drop to red/faded automatically.
        setTimeout(() => {
          meshtasticService.sendCrewPing().catch(() => {});
        }, 2500);
        // Then flush any messages composed while offline (store-and-forward)
        setTimeout(() => {
          flushQueuedMessages().catch(() => {});
        }, 4000);
      } else if (state === 'disconnected' || state === 'error') {
        locationService.stop();
        notificationService.stopMeshService();
      }
    }

    function onMessage(msg: ParsedMessage) {
      console.log('[App] onMessage raw:', JSON.stringify(msg.text).slice(0, 60), 'from=0x' + msg.from.toString(16));
      // Control messages use raw text starting with \x00 — check BEFORE
      // parseMessageMeta, which splits on \x00 and would strip the prefix.
      if (msg.text === '\x00PING') {
        locationService.sendCurrentPositionOnce();
        return;
      }
      if (msg.text.startsWith('\x00pos:')) {
        const parts = msg.text.slice(5).split(',');
        const lat = parseFloat(parts[0] ?? '');
        const lon = parseFloat(parts[1] ?? '');
        const altitude = parseFloat(parts[2] ?? '0');
        if (!isNaN(lat) && !isNaN(lon)) {
          console.log('[App] pos from=0x' + msg.from.toString(16), 'lat=' + lat + ' lon=' + lon);
          updatePosition({ nodeNum: msg.from, lat, lon, altitude, time: msg.rxTime });
        }
        return;
      }
      if (msg.text.startsWith('\x00sos:')) {
        // SOS — update their position, then alarm loudly. Bypasses all mutes.
        const parts = msg.text.slice(5).split(',');
        const lat = parseFloat(parts[0] ?? '');
        const lon = parseFloat(parts[1] ?? '');
        if (!isNaN(lat) && !isNaN(lon)) {
          updatePosition({ nodeNum: msg.from, lat, lon, altitude: 0, time: msg.rxTime });
        }
        const senderName = useCrewStore.getState().members[msg.from]?.longName
          || `#${msg.from.toString(16).toUpperCase()}`;
        notificationService.notifySOS(senderName);
        Alert.alert(
          `🆘 SOS from ${senderName}`,
          'They need help. Their location has been updated on the map.',
          [
            { text: 'Dismiss', style: 'cancel' },
            {
              text: 'View on Map',
              onPress: () => {
                useNodeStore.getState().setMapFocusNode(msg.from);
                if (navigationRef.isReady()) navigationRef.navigate('Map' as never);
              },
            },
          ],
        );
        return;
      }
      if (msg.text.startsWith('\x00st:')) {
        // Custom status broadcast — sent immediately when a user edits their status
        const status = msg.text.slice(4).slice(0, STATUS_MAX_LEN);
        useCrewStore.getState().setStatus(msg.from, status);
        return;
      }
      if (msg.text.startsWith('\x00retire:')) {
        // Node-swap handoff, phase 1: someone's OLD node is retiring. Just
        // remember it — the merge only happens once a MATCHING claim arrives
        // from their new node (see \x00claim: below).
        const token = msg.text.slice(8);
        if (token) useNodeStore.getState().addPendingRetirement(token, msg.from);
        return;
      }
      if (msg.text.startsWith('\x00claim:')) {
        // Node-swap handoff, phase 2: merge only if we recorded a retirement
        // for this exact token, and the claiming node differs from the
        // retiring one (guards against a no-op / self-referential claim).
        const token = msg.text.slice(7);
        const oldNum = token ? useNodeStore.getState().takePendingRetirement(token) : null;
        if (oldNum != null && oldNum !== msg.from) {
          mergeRetiredIdentity(oldNum, msg.from);
        }
        return;
      }

      const { text, batteryPct, nodeBatteryPct, displayName, color, status, alert, alertLat, alertLon } = parseMessageMeta(msg.text);

      // Snapshot the sender's identity (color + initial) into the message itself,
      // so chat history stays visually consistent even if they later change
      // their color/name or go offline. Prefer THIS message's embedded fields
      // (freshest); fall back to whatever crewStore already knows about them.
      const existingMember = useCrewStore.getState().members[msg.from];
      const senderColor     = color ?? existingMember?.color;
      const senderNameForInitial =
        displayName || existingMember?.longName || existingMember?.shortName || '';
      const senderInitial = initialsFrom(
        senderNameForInitial || `#${msg.from.toString(16).toUpperCase()}`,
      );

      addIncoming({
        ...msg, text, batteryPct, senderColor, senderInitial, isAlert: alert, alertLat, alertLon,
      } as Parameters<typeof addIncoming>[0]);

      // Location-pinned alert — drop a warning pin on the map at the
      // sender's chosen coordinates (their OWN copy is added locally by
      // MapScreen at send time, so this only fires for remote senders).
      if (alert && alertLat != null && alertLon != null) {
        useAlertStore.getState().addAlert({
          id:         msg.id,
          from:       msg.from,
          senderName: senderNameForInitial || `#${msg.from.toString(16).toUpperCase()}`,
          text,
          lat:        alertLat,
          lon:        alertLon,
          rxTime:     msg.rxTime,
        });
      }

      if (batteryPct !== undefined) {
        useCrewStore.getState().setBattery(msg.from, batteryPct);
      }
      if (nodeBatteryPct !== undefined) {
        useCrewStore.getState().setNodeBattery(msg.from, nodeBatteryPct);
      }
      if (status !== undefined) {
        useCrewStore.getState().setStatus(msg.from, status.slice(0, STATUS_MAX_LEN));
      }

      // Update display name if sender embedded one in the message
      if (displayName) {
        useCrewStore.getState().updateFromNodeInfo({
          num:       msg.from,
          longName:  displayName,
          shortName: displayName.slice(0, 4).toUpperCase(),
        });
      }

      if (color) {
        const prevColor = useCrewStore.getState().members[msg.from]?.color;
        if (color !== prevColor) {
          const senderName = displayName
            || useCrewStore.getState().members[msg.from]?.longName
            || `#${msg.from.toString(16).toUpperCase()}`;
          addColorChange({ from: msg.from, newColor: color, senderDisplayName: senderName, rxTime: msg.rxTime });
        }
        useCrewStore.getState().setColor(msg.from, color);
      }

      // Local notification (only fires when app is backgrounded and not muted)
      const isDM = msg.to !== 0 && msg.to !== BROADCAST_ADDR;
      const notifyName = displayName
        || useCrewStore.getState().members[msg.from]?.longName
        || `#${msg.from.toString(16).toUpperCase()}`;
      notificationService.notifyMessage({
        senderName:  notifyName,
        text,
        isDM,
        fromNodeNum: msg.from,
        isAlert:     alert,
      });

      // Update hop path for this sender
      if (msg.hopsUsed > 0) {
        const myNum     = useNodeStore.getState().myNodeNum;
        const members   = useCrewStore.getState().members;
        const myMember  = myNum !== null ? members[myNum]   : null;
        const them      = members[msg.from];
        if (myMember?.lat != null && myMember?.lon != null && them?.lat != null && them?.lon != null) {
          const waypoints = computeHopWaypoints(myMember.lon, myMember.lat, them.lon, them.lat, msg.hopsUsed);
          useHopStore.getState().updateHopPath(msg.from, msg.hopsUsed, waypoints);
        }
      }
    }

    function onPosition(pos: ParsedPosition) {
      console.log('[App] onPosition nodeNum=0x' + pos.nodeNum.toString(16), 'lat='+pos.lat.toFixed(6), 'lon='+pos.lon.toFixed(6));
      updatePosition(pos);
    }

    function onNodeInfo(info: ParsedNodeInfo) {
      // Patch-only: don't create phantom crew entries for stale nodes in the
      // Meshtastic node's historical database that never sent us anything.
      patchFromNodeInfo(info);
    }

    function onMyInfo(nodeNum: number) {
      // Node-swap handoff, completing our OWN switch: if we sent a retire
      // announcement before disconnecting the old node (initiateSwitchNode),
      // and this myInfo is for a genuinely different node, send the matching
      // claim and merge our own ghost entry/history locally. Other crew
      // members' phones merge independently once they see this claim.
      const { pendingRetireToken, pendingRetireOldNum } = useNodeStore.getState();
      if (pendingRetireToken && pendingRetireOldNum != null && pendingRetireOldNum !== nodeNum) {
        meshtasticService.sendNodeClaim(pendingRetireToken).catch(() => {});
        mergeRetiredIdentity(pendingRetireOldNum, nodeNum);
        useNodeStore.getState().setPendingRetire(null, null);
      }

      setMyNodeNum(nodeNum);

      // Register ourselves in the crew store so our dot appears on the map.
      const storedName = useNodeStore.getState().displayName;
      useCrewStore.getState().updateFromNodeInfo({
        num:       nodeNum,
        longName:  storedName || 'Me',
        shortName: storedName ? storedName.slice(0, 4).toUpperCase() : 'ME',
      });

      // If the location service already has a GPS fix, push it to the dot immediately
      // rather than waiting up to 30 s for the next poll cycle.
      locationService.nudgeOwnDot();

      // Set screen timeout to 10 s. Small delay lets the wantConfig dump land first.
      setTimeout(() => {
        meshtasticService.applyDisplaySettings().catch(() => {});
      }, 1500);
    }

    function onDeviceMetrics(metrics: ParsedDeviceMetrics) {
      useCrewStore.getState().setNodeBattery(metrics.nodeNum, metrics.batteryLevel);

      // Warn when our own node hits 15% — the node dying takes the whole mesh
      // link with it. One-shot, re-armed after the node charges back over 25%.
      const myNum = useNodeStore.getState().myNodeNum;
      if (metrics.nodeNum !== myNum) return;

      if (metrics.batteryLevel <= 15 && !lowBatteryWarnedRef.current) {
        lowBatteryWarnedRef.current = true;
        notificationService.notifyLowBattery(metrics.batteryLevel);
        if (AppState.currentState === 'active') {
          Alert.alert(
            'Node Battery Low',
            `Your Meshtastic node is at ${metrics.batteryLevel}%. When it dies you drop off the mesh — charge it soon.`,
          );
        }
      } else if (metrics.batteryLevel > 25) {
        lowBatteryWarnedRef.current = false;
      }
    }

    function onAck(ack: ParsedAck) {
      const msg = useChatStore.getState().messages.find(m => m.id === ack.requestId);
      if (msg && msg.to === BROADCAST_ADDR) {
        // Group broadcast: track per-node ACKs; timeout handled by addOutgoing timer.
        if (ack.success && ack.from) addGroupAck(ack.requestId, ack.from);
      } else {
        if (ack.success) markDelivered(ack.requestId);
        else markFailed(ack.requestId);
      }
    }

    meshtasticService.on('connectionChange', onConnectionChange);
    meshtasticService.on('message',          onMessage);
    meshtasticService.on('position',         onPosition);
    meshtasticService.on('nodeInfo',         onNodeInfo);
    meshtasticService.on('myInfo',           onMyInfo);
    meshtasticService.on('ack',              onAck);
    meshtasticService.on('deviceMetrics',    onDeviceMetrics);

    return () => {
      meshtasticService.off('connectionChange', onConnectionChange);
      meshtasticService.off('message',          onMessage);
      meshtasticService.off('position',         onPosition);
      meshtasticService.off('nodeInfo',         onNodeInfo);
      meshtasticService.off('myInfo',           onMyInfo);
      meshtasticService.off('ack',              onAck);
      meshtasticService.off('deviceMetrics',    onDeviceMetrics);

      locationService.stop();
      meshtasticService.disconnect();
    };
  }, [
    setConnectionState, setMyNodeNum,
    addIncoming, addColorChange, markDelivered, markFailed, addGroupAck,
    updatePosition, patchFromNodeInfo,
  ]);

  if (!hasName) {
    return (
      <SafeAreaProvider>
        <NameSetupScreen onNameSet={() => setHasName(true)} />
      </SafeAreaProvider>
    );
  }

  // Gate on channel key — show onboarding until crew key is set
  if (!hasKey) {
    return (
      <SafeAreaProvider>
        <OnboardingScreen onKeySet={() => useNodeStore.getState().setCrewKeySet(true)} />
      </SafeAreaProvider>
    );
  }

  return (
    <SafeAreaProvider>
      <NavigationContainer ref={navigationRef}>
        <Tab.Navigator
          initialRouteName="Map"
          // Keep inactive tab screens attached (hidden, not detached) so the
          // MapView's GL surface isn't torn down on every tab switch. NOTE:
          // this alone does NOT fix the "specified child already has a
          // parent" crash — the fallback hiding path (ResourceSavingView)
          // detaches children too via removeClippedSubviews. The real fix is
          // in MapScreen: MarkerViews unmount whenever the tab loses focus.
          detachInactiveScreens={false}
          tabBar={props => (
            <>
              <NodeStatusBar />
              <BottomTabBar {...props} />
            </>
          )}
          screenOptions={{
            headerShown:             false,
            tabBarStyle:             styles.tabBar,
            tabBarActiveTintColor:   Colors.purple,
            tabBarInactiveTintColor: themeText.muted,
            tabBarLabel: ({ children, color }) => (
              <Text style={[styles.tabLabel, { color }]}>{children}</Text>
            ),
          }}>
          <Tab.Screen
            name="Chat"
            component={ChatScreen}
            options={{ tabBarIcon: ({ color }) => <Icon name="chat" size={22} color={color} /> }}
          />
          <Tab.Screen
            name="Map"
            component={MapScreen}
            options={{ tabBarIcon: ({ color }) => <Icon name="map" size={22} color={color} /> }}
          />
          <Tab.Screen
            name="Settings"
            component={SettingsScreen}
            options={{ tabBarIcon: ({ color }) => <Icon name="settings" size={22} color={color} /> }}
          />
        </Tab.Navigator>
      </NavigationContainer>
      {/* Blocking connect popup — covers the whole app until BLE is up */}
      <ConnectNodeOverlay />
    </SafeAreaProvider>
  );
}

// KeyboardProvider must sit above every screen. Android 15+ force-enables
// edge-to-edge for targetSdk 35+, which makes the manifest's adjustResize a
// no-op — so the keyboard would otherwise cover whatever you're typing in.
// This provider reads the real IME insets and feeds the KeyboardAvoidingViews.
export default function App() {
  return (
    <KeyboardProvider>
      <AppInner />
    </KeyboardProvider>
  );
}

const styles = StyleSheet.create({
  tabBar: {
    backgroundColor: Colors.bgHeader,
    borderTopColor:  Colors.borderSub,
    borderTopWidth:  1,
    height:          60,
    paddingBottom:   8,
  },
  tabLabel: {
    fontSize:   themeFontSize.xs,
    fontWeight: themeFontWeight.semibold,
  },
});
