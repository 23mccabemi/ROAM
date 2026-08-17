import React from 'react';
import { View, Text, StyleSheet } from 'react-native';
import { colorFromNodeId, initialsFrom } from '../utils/identity';

interface Props {
  nodeNum:         number;
  name:            string;
  size?:           number;
  colorOverride?:  string;
  lettersOverride?: string;
}

export default function IdentityCircle({ nodeNum, name, size = 36, colorOverride, lettersOverride }: Props) {
  const bg      = colorOverride ?? colorFromNodeId(nodeNum);
  const letters = lettersOverride || initialsFrom(name || '??');

  return (
    <View style={[
      styles.circle,
      { width: size, height: size, borderRadius: size / 2, backgroundColor: bg },
    ]}>
      <Text style={[styles.text, { fontSize: Math.round(size * 0.34) }]}>{letters}</Text>
    </View>
  );
}

const styles = StyleSheet.create({
  circle: { alignItems: 'center', justifyContent: 'center' },
  text:   { color: '#fff', fontWeight: '700' },
});
