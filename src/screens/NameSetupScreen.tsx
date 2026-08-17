import React, { useState, useRef } from 'react';
import {
  View, Text, TextInput, TouchableOpacity, StyleSheet,
  SafeAreaView,
} from 'react-native';
import { KeyboardAvoidingView } from 'react-native-keyboard-controller';
import { useNodeStore } from '../store/nodeStore';
import { Colors } from '../utils/colors';
import { fontSize as themeFontSize, fontWeight as themeFontWeight, radius as themeRadius, spacing } from '../utils/theme';

interface Props {
  onNameSet: () => void;
}

export default function NameSetupScreen({ onNameSet }: Props) {
  const [firstName, setFirstName] = useState('');
  const [lastName,  setLastName]  = useState('');

  const lastRef = useRef<TextInput>(null);

  const storeFN = useNodeStore(s => s.setFirstName);
  const storeLN = useNodeStore(s => s.setLastName);

  const canContinue = firstName.trim().length > 0 && lastName.trim().length > 0;

  function handleContinue() {
    if (!canContinue) return;
    storeFN(firstName.trim());
    storeLN(lastName.trim());
    onNameSet();
  }

  return (
    <SafeAreaView style={styles.root}>
      <KeyboardAvoidingView
        style={styles.flex}
        behavior="padding">
        <View style={styles.content}>
          <Text style={styles.appName}>ROAM</Text>

          <Text style={styles.headline}>What's your name?</Text>
          <Text style={styles.hint}>
            Your crew will see this on the map and in chat.
          </Text>

          <TextInput
            style={styles.input}
            placeholder="First name"
            placeholderTextColor={Colors.textMuted}
            value={firstName}
            onChangeText={setFirstName}
            autoCapitalize="words"
            returnKeyType="next"
            onSubmitEditing={() => lastRef.current?.focus()}
            autoFocus
          />
          <TextInput
            ref={lastRef}
            style={styles.input}
            placeholder="Last name"
            placeholderTextColor={Colors.textMuted}
            value={lastName}
            onChangeText={setLastName}
            autoCapitalize="words"
            returnKeyType="done"
            onSubmitEditing={handleContinue}
          />

          <TouchableOpacity
            style={[styles.btn, !canContinue && styles.btnDisabled]}
            onPress={handleContinue}
            disabled={!canContinue}>
            <Text style={styles.btnText}>Continue</Text>
          </TouchableOpacity>
        </View>
      </KeyboardAvoidingView>
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  root: { flex: 1, backgroundColor: Colors.bg },
  flex: { flex: 1 },

  content: {
    flex:              1,
    paddingHorizontal: 28,
    justifyContent:    'center',
    paddingBottom:     80,
  },

  appName: {
    color:         Colors.lavender,
    fontSize:      themeFontSize.display,
    fontWeight:    themeFontWeight.black,
    letterSpacing:  2,
    textAlign:     'center',
    marginBottom:   spacing.huge,
  },

  headline: {
    color:      Colors.textPrimary,
    fontSize:   themeFontSize.xxl,
    fontWeight: themeFontWeight.heavy,
    marginBottom: spacing.sm,
  },
  hint: {
    color:      Colors.textMuted,
    fontSize:   themeFontSize.base,
    lineHeight: 22,
    marginBottom: spacing.xxxl,
  },

  input: {
    backgroundColor:   Colors.bgCard,
    borderRadius:       themeRadius.md,
    paddingHorizontal:  spacing.lg,
    paddingVertical:    spacing.md,
    color:             Colors.textPrimary,
    fontSize:           themeFontSize.xl,
    borderWidth:        1,
    borderColor:       Colors.borderSub,
    marginBottom:       spacing.md,
  },

  btn: {
    backgroundColor: Colors.purpleDeep,
    borderRadius:     themeRadius.md,
    paddingVertical:  spacing.lg,
    alignItems:      'center',
    marginTop:        spacing.sm,
  },
  btnDisabled: { opacity: 0.4 },
  btnText:     { color: '#fff', fontSize: themeFontSize.lg, fontWeight: themeFontWeight.bold },
});
