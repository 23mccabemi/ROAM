import { useCrewStore } from '../store/crewStore';
import { useChatStore } from '../store/chatStore';
import { useAlertStore } from '../store/alertStore';
import { useDeliveryStore } from '../store/deliveryStore';
import { useHopStore } from '../store/hopStore';

/**
 * Node-swap identity handoff — folds a retired node's crew entry, chat
 * history, and alerts into its replacement. Called for a teammate's verified
 * retire+claim handshake (App.tsx's onMessage \x00claim: branch), for a
 * phone's OWN post-swap identity (App.tsx's onMyInfo), and for the manual
 * merge fallback (ProfileScreen.tsx) when the old node is dead/lost and the
 * handshake never happened — a human explicitly confirms the merge there
 * instead of trusting an unverified claim. deliveryStore/hopStore are
 * in-memory-only and nodeNum-keyed, so the old entry is simply dropped
 * rather than migrated.
 */
export function mergeRetiredIdentity(oldNum: number, newNum: number): void {
  console.log('[identityMerge] merging retired identity 0x' + oldNum.toString(16), '-> 0x' + newNum.toString(16));
  useCrewStore.getState().mergeInto(oldNum, newNum);
  useChatStore.getState().migrateNodeNum(oldNum, newNum);
  useAlertStore.getState().migrateNodeNum(oldNum, newNum);
  useDeliveryStore.getState().clearStatus(oldNum);
  useDeliveryStore.getState().markUp(oldNum);
  useHopStore.getState().clearHopPath(oldNum);
}
