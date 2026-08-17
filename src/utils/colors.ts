// Shim — do not add new tokens here. Import from theme.ts directly in new code.
import { bg, border, accent, semantic, text } from './theme';

export const Colors = {
  bg:           bg.base,
  bgCard:       bg.surface,
  bgInput:      bg.surface,
  bgHeader:     bg.header,
  borderSub:    border.default,
  purple:       accent.base,
  purpleDark:   accent.dark,
  purpleDeep:   accent.dark,
  lavender:     accent.light,
  pink:         semantic.pink,
  pinkLight:    semantic.pinkLight,
  blue:         semantic.blue,
  textPrimary:  text.primary,
  textMuted:    text.muted,
  textSender:   semantic.pinkLight,
  connected:    accent.base,
  connecting:   semantic.blue,
  disconnected: semantic.pink,
  error:        semantic.pink,
};
