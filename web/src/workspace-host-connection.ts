import { BrowserSecureChannel } from './secure-channel-client';
import { BridgeRequestManager, type BridgeRequestOptions } from './bridge-request-manager';
import { loadOrCreateBrowserDeviceIdentity } from './device-identity';
import { sendWebSocketFrame } from './websocket-send';
import type { BridgeMessage } from './app-types';

export type HostRequest = <T>(route: string, action: string, payload: Record<string, unknown>) => Promise<T>;
type Peer = {
  channel: BrowserSecureChannel;
  requests: BridgeRequestManager;
  ready: Promise<void>;
  cancel(reason: string): void;
};

/** Connections belong to one authenticated socket. Never replay a file write or terminal input after a disconnect. */
export class WorkspaceHostConnection {
  private peers = new Map<string, Peer>();
  constructor(readonly socket: WebSocket, private readonly getIdentity = loadOrCreateBrowserDeviceIdentity) {
    socket.addEventListener('close', () => this.clear(), { once: true });
  }
  private connect(route: string): Peer {
    let complete!: () => void;
    let fail!: (error: Error) => void;
    const ready = new Promise<void>((resolve, reject) => {
      complete = resolve;
      fail = reject;
    });
    const timer = setTimeout(() => peer.cancel('workspace_host_handshake_timeout'), 12000);
    const channel = new BrowserSecureChannel({
      identity: this.getIdentity(),
      routeDeviceId: route,
      send: (frame, options) => sendWebSocketFrame(this.socket, frame, options),
      onFrame: (frame) => requests.handle(frame as BridgeMessage),
      onReady: () => {
        clearTimeout(timer);
        complete();
      },
      onError: () => peer.cancel('workspace_host_disconnected'),
    });
    const requests = new BridgeRequestManager({
      isConnected: () => channel.isReady(),
      send: (frame) => channel.sendFrame(frame),
    });
    const peer: Peer = {
      ready,
      requests,
      channel,
      cancel: (reason) => {
        clearTimeout(timer);
        this.peers.delete(route);
        channel.clear();
        fail(new Error(reason));
        requests.rejectAll(reason);
      },
    };
    this.peers.set(route, peer);
    if (!channel.start()) peer.cancel('workspace_host_disconnected');
    return peer;
  }
  async request<T>(route: string, action: string, payload: Record<string, unknown>, options?: BridgeRequestOptions): Promise<T> {
    if (!route || this.socket.readyState !== WebSocket.OPEN) throw new Error('workspace_host_disconnected');
    const peer = this.peers.get(route) ?? this.connect(route);
    await peer.ready;
    return peer.requests.request<T>(action, payload, options);
  }
  release(route: string) { this.peers.get(route)?.cancel('workspace_host_disconnected'); }
  handle(frame: BridgeMessage & { deviceId?: string }) {
    return frame.deviceId && this.peers.get(frame.deviceId)?.channel.handle(frame);
  }
  updatePresence(routes: string[]) {
    for (const [route, peer] of this.peers) {
      if (!routes.includes(route)) peer.cancel('workspace_host_disconnected');
    }
  }
  clear() {
    for (const peer of this.peers.values()) peer.cancel('workspace_host_disconnected');
  }
}
