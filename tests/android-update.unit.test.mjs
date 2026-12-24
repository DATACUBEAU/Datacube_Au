import { test } from 'node:test';
import assert from 'node:assert/strict';
import { GET } from '../src/app/api/android-update/route.ts';

function release(versionCode) {
  const releaseSha = versionCode.toString(16).padStart(12, '0') + 'a'.repeat(28);
  const tag_name = 'android-test-' + releaseSha.slice(0, 12);
  const base = 'https://github.com/DATACUBEAU/Datacube_Au/releases/download/' + tag_name + '/';
  const apk = 'DataCube-AU-Android-arm64.apk';
  const sizeBytes = 2000000;
  const assets = [
    { name: 'datacube-update.json', size: 600, browser_download_url: base + 'datacube-update.json' },
    { name: apk, size: sizeBytes, browser_download_url: base + apk },
  ];
  return { tag_name, assets, manifest: {
    schema: 1, versionCode, sizeBytes, releaseSha, apkUrl: base + apk, sha256: 'c'.repeat(64)
  } };
}

function catalog(t, rows, beforeManifest = () => {}) {
  const signals = [];
  t.mock.method(globalThis, 'fetch', async (url, { signal }) => {
    signals.push(signal);
    if (String(url).startsWith('https://api.github.com/')) return Response.json(rows);
    const row = rows.find(r => r.assets?.[0]?.browser_download_url === String(url));
    beforeManifest(row, signal);
    return Response.json(row.manifest);
  });
  return signals;
}

test('use the highest verified version and a single deadline across all batches', async t => {
  const signals = catalog(t, [9,11,10,8,7,6,5,12].map(release));
  const reply = await GET();
  assert.equal(reply.status, 200);
  assert.equal((await reply.json()).versionCode, 12);
  assert.equal(signals.length, 9);
  assert.equal(new Set(signals).size, 1);
});

test('a partially uploaded public release cannot masquerade as an older current version', async t => {
  const interrupted = release(9);
  interrupted.assets.pop();
  const signals = catalog(t, [interrupted, release(8)]);
  assert.equal((await GET()).status, 503);
  assert.equal(signals.length, 1);
});

test('ignore drafts, unrelated releases and invalid older manifests', async t => {
  const bad = release(12);
  bad.manifest.sizeBytes++;
  catalog(t, [{ ...release(14), draft: true }, { tag_name: 'web' }, release(9), bad]);
  assert.equal((await (await GET()).json()).versionCode, 9);
});

test('stop scheduling when the shared budget expires', async t => {
  const controller = new AbortController();
  t.mock.method(AbortSignal, 'timeout', () => controller.signal);
  const signals = catalog(t, [15,14,13,12,11,10,9,8].map(release), row => {
    if (row.manifest.versionCode === 14) controller.abort();
  });
  assert.equal((await GET()).status, 503);
  assert.ok(signals.length <= 7);
});

test('reject unexpected metadata destinations before requesting them', async t => {
  const row = release(10);
  row.assets[0].browser_download_url += '?unexpected';
  const signals = catalog(t, [row]);
  assert.equal((await GET()).status, 503);
  assert.equal(signals.length, 1);
});
