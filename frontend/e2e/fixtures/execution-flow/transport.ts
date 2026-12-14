async function request(path: string, init?: RequestInit) {
  const r = await fetch(`/ai/execution-flow/${path}`, init);
  if (!r.ok) throw Error('TEST_TRANSPORT');
  return r.json();
}
export const getFlowMetrics = (_p: string, s: string) => request(`${s}/metrics`);
export const getFlowAdvice = (_p: string, s: string, cursor = 0) => request(`${s}/advice?cursor=${cursor}`);
export const getFlowPolicy = () => request('policy');
export const saveFlowPolicy = (p: string, policy: { mode: string; revision: number }, requestId: string) =>
  request('policy', {
    method: 'PUT',
    headers: { 'content-type': 'application/json' },
    body: JSON.stringify({ projectId: p, mode: policy.mode, expectedRevision: policy.revision, requestId }),
  });
