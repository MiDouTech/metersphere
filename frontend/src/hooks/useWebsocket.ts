import { getSocket } from '@/api/modules/project-management/commonScript';

export interface WebsocketParams {
  reportId: string | number;
  socketUrl?: string;
  host?: string;
  onMessage?: (event: MessageEvent) => void;
}

export default function useWebsocket(options: WebsocketParams) {
  const websocket = ref<WebSocket>();
  async function createSocket() {
    const socket = await getSocket(options.reportId, options.socketUrl, options.host);
    websocket.value = socket;
    return new Promise((resolve, reject) => {
      socket.addEventListener('message', (event) => {
        if (options.onMessage) {
          options.onMessage(event);
        }
      });
      socket.addEventListener('open', () => {
        resolve(true);
      });
      socket.addEventListener('error', reject, { once: true });
    });
  }

  return {
    websocket,
    createSocket,
  };
}
