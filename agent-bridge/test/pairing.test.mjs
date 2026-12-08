import assert from 'node:assert/strict';
import { mkdtemp, rm, writeFile } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import test, { mock } from 'node:test';
import { assertPairingPlatform, pairDevice } from '../src/pairing.mjs';

test('pairing link platform must match the installed platform origin', () => {
  assert.doesNotThrow(() => assertPairingPlatform(
    'https://metersphere.example.com/base', 'https://METERSPHERE.example.com:443/pair'));
  assert.throws(() => assertPairingPlatform(
    'https://metersphere.example.com', 'https://attacker.example.com'), /does not match/);
  assert.throws(() => assertPairingPlatform(
    'https://metersphere.example.com', 'not-a-url'), /invalid/);
});

test('pairing request always uses the installed platform URL', async () => {
  const directory = await mkdtemp(path.join(os.tmpdir(), 'metersphere-agent-pairing-'));
  const configPath = path.join(directory, 'config.json');
  await writeFile(configPath, JSON.stringify({
    platformUrl: 'https://metersphere.example.com/installation',
    deviceName: 'Test device', bridgeVersion: '0.1.0', protocolVersion: '1.0',
  }));
  const requestedUrls = [];
  mock.method(globalThis, 'fetch', async (url) => {
    requestedUrls.push(String(url));
    return { ok: false };
  });
  try {
    await assert.rejects(pairDevice({ configPath, pairingCode: 'ABCD-EFGH-JKLM',
      platformUrl: 'https://attacker.example.com' }), /Pairing failed/);
    assert.deepEqual(requestedUrls, ['https://metersphere.example.com/ai/agent-bridge/pairing/consume']);
  } finally {
    mock.restoreAll();
    await rm(directory, { recursive: true, force: true });
  }
});
