import React, { useState } from 'react';
import { TouchableOpacity, Text, StyleSheet, Alert, ActivityIndicator } from 'react-native';
import LinearGradient from 'react-native-linear-gradient';
import { meshtasticService } from '../services/meshtastic';
import { locationService } from '../services/location';
import { requireNodeConnection } from '../store/nodeStore';
import { Colors } from '../utils/colors';
import { semantic } from '../utils/theme';

export default function SOSButton() {
  const [firing, setFiring] = useState(false);

  function handlePress() {
    // SOS can't go anywhere without the node — surface the connect popup
    if (!requireNodeConnection()) return;
    Alert.alert(
      'Send SOS?',
      'This broadcasts your location to all crew members at maximum priority. Only use in a real emergency.',
      [
        { text: 'Cancel', style: 'cancel' },
        {
          text: 'SEND SOS',
          style: 'destructive',
          onPress: fireSOS,
        },
      ],
      { cancelable: true },
    );
  }

  async function fireSOS() {
    setFiring(true);
    try {
      const pos = locationService.currentPosition;
      if (!pos) {
        Alert.alert('No GPS Fix', 'Could not read your location. Try again in a moment.');
        return;
      }
      await meshtasticService.sendSOS(pos.lat, pos.lon);
    } catch (err) {
      Alert.alert('SOS Failed', 'Could not send SOS. Check your node connection.');
    } finally {
      setFiring(false);
    }
  }

  const gradientColors: [string, string] = firing
    ? [semantic.redDeep, '#7f1d1d']
    : [Colors.pink, '#9d174d'];

  return (
    <TouchableOpacity onPress={handlePress} disabled={firing} activeOpacity={0.8} style={styles.shadow}>
      <LinearGradient colors={gradientColors} start={{ x: 0, y: 0 }} end={{ x: 1, y: 1 }} style={styles.btn}>
        {firing
          ? <ActivityIndicator color="#fff" size="small" />
          : <Text style={styles.label}>SOS</Text>
        }
      </LinearGradient>
    </TouchableOpacity>
  );
}

const styles = StyleSheet.create({
  shadow: {
    borderRadius: 32,
  },
  btn: {
    width:           64,
    height:          64,
    borderRadius:    32,
    alignItems:      'center',
    justifyContent:  'center',
    overflow:        'hidden',
  },
  label: {
    color:         '#fff',
    fontSize:       16,
    fontWeight:    '900',
    letterSpacing:   1,
  },
});
