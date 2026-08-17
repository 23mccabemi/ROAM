import { useRef } from 'react';
import { PanResponder, type GestureResponderHandlers } from 'react-native';
import { useNavigation } from '@react-navigation/native';

const TABS = ['Chat', 'Map', 'Settings'] as const;
type TabName = typeof TABS[number];

const SWIPE_MIN_DX = 60;   // minimum horizontal travel to trigger navigation
const DIRECTIONAL_RATIO = 1.5; // dx must be this many times larger than dy

/**
 * Returns `panHandlers` to spread onto a View.
 * Detects left/right swipes and navigates to the adjacent tab.
 *
 * @param current - name of the tab this component belongs to
 */
export function useTabSwipe(current: TabName): GestureResponderHandlers {
  const navigation = useNavigation();

  // Keep mutable refs so the PanResponder closure (created once) always reads
  // the latest navigation object and current tab name without being recreated.
  const navRef = useRef(navigation);
  navRef.current = navigation;

  const curRef = useRef(current);
  curRef.current = current;

  return useRef(
    PanResponder.create({
      onStartShouldSetPanResponder: () => false,
      onMoveShouldSetPanResponder: (_, g) =>
        Math.abs(g.dx) > SWIPE_MIN_DX / 3 &&
        Math.abs(g.dx) > Math.abs(g.dy) * DIRECTIONAL_RATIO,
      onPanResponderRelease: (_, g) => {
        const idx = TABS.indexOf(curRef.current);
        if (g.dx < -SWIPE_MIN_DX && idx < TABS.length - 1) {
          navRef.current.navigate(TABS[idx + 1] as never);
        } else if (g.dx > SWIPE_MIN_DX && idx > 0) {
          navRef.current.navigate(TABS[idx - 1] as never);
        }
      },
    }),
  ).current.panHandlers;
}
