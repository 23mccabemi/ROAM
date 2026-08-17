/**
 * Store-and-forward outbox — messages composed while the node was unreachable
 * sit in chatStore with status 'queued'; this flushes them (oldest first) once
 * the BLE link is back. Called from App.tsx shortly after each reconnect.
 */

import { useChatStore } from '../store/chatStore';
import { useNodeStore } from '../store/nodeStore';
import { useCrewStore } from '../store/crewStore';
import { meshtasticService } from './meshtastic';
import { readBatteryPct, appendMessageMeta } from './battery';

let _flushing = false;

export async function flushQueuedMessages(): Promise<void> {
  if (_flushing) return;
  _flushing = true;
  try {
    const queued = useChatStore.getState().messages
      .filter(m => m.status === 'queued')
      .sort((a, b) => a.rxTime - b.rxTime);
    if (queued.length === 0) return;

    const pct = await readBatteryPct();

    for (const msg of queued) {
      const nodeState = useNodeStore.getState();
      if (nodeState.connectionState !== 'connected') break; // link dropped mid-flush

      const myNodeNum      = nodeState.myNodeNum;
      const nodeBatteryPct = myNodeNum !== null
        ? useCrewStore.getState().members[myNodeNum]?.nodeBatteryPct
        : undefined;

      const payload = appendMessageMeta(msg.text, {
        batteryPct: pct,
        nodeBatteryPct,
        name:   nodeState.displayName || undefined,
        status: nodeState.myStatus || undefined,
        alert:  msg.isAlert || undefined,
        alertLat: msg.alertLat,
        alertLon: msg.alertLon,
      });

      try {
        const packetId = await meshtasticService.sendMessage(payload, msg.to, msg.channel);
        useChatStore.getState().promoteQueued(msg.id, packetId);
      } catch {
        break; // send failed — leave this and the rest queued for next connect
      }
    }
  } finally {
    _flushing = false;
  }
}
