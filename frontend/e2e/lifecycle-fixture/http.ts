import { normalizeAppError } from '../../src/utils/appError';

async function request(method: string, config: any) {
  const url = new URL(`/backend${config.url}`, window.location.origin);
  Object.entries(config.params || {}).forEach(([key, value]) => {
    if (value !== undefined && value !== null) url.searchParams.set(key, String(value));
  });
  const response = await fetch(url, {
    method,
    headers: { 'Content-Type': 'application/json' },
    body: method === 'GET' ? undefined : JSON.stringify(config.data || config.params || {}),
  });
  const data = await response.json();
  if (!response.ok) throw normalizeAppError({ status: response.status, data } as any, '请求失败，请重试');
  return data.data;
}
export default {
  get: <T>(config: any) => request('GET', config) as Promise<T>,
  post: (config: any) => request('POST', config),
};
