import { NextResponse } from 'next/server';

export const dynamic = 'force-dynamic';
export const revalidate = 0;
const OWNER = 'DATACUBEAU';
const REPOSITORY = 'Datacube_Au';
const API = `https://api.github.com/repos/${OWNER}/${REPOSITORY}/releases?per_page=100`;
const ASSET_NAME = 'datacube-update.json';
const MAX_MANIFEST_BYTES = 8192;
const MAX_CATALOG_BYTES = 1024 * 1024;
const FETCH_TIMEOUT_MS = 8000;

type GithubRelease = {
  tag_name?: string;
  draft?: boolean;
  assets?: { name?: string; size?: number; browser_download_url?: string }[];
};

// Bound reads before allocating the entire upstream body. AbortSignal covers
// both response headers and streaming reads.
async function readBoundedJson(reply: Response, maximumBytes: number): Promise<unknown> {
  if (!reply.ok || !reply.body) throw new Error('Release metadata unavailable');
  const declared = Number(reply.headers.get('content-length'));
  if (declared > maximumBytes) {
    await reply.body.cancel();
    throw new Error('Release metadata exceeds size limit');
  }
  const reader = reply.body.getReader();
  const decoder = new TextDecoder('utf-8', { fatal: true });
  let bytes = 0;
  let text = '';
  try {
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      bytes += value.byteLength;
      if (bytes > maximumBytes) {
        await reader.cancel();
        throw new Error('Release metadata exceeds size limit');
      }
      text += decoder.decode(value, { stream: true });
    }
    return JSON.parse(text + decoder.decode());
  } finally {
    reader.releaseLock();
  }
}

async function readRelease(release: GithubRelease) {
    const asset = release.assets?.find((item) => item.name === ASSET_NAME);
    const apk = release.assets?.find((item) => item.name === 'DataCube-AU-Android-arm64.apk');
    if (!asset?.browser_download_url || !apk?.browser_download_url || !release.tag_name ||
        !asset.size || asset.size > MAX_MANIFEST_BYTES) return null;
    const manifestLink = new URL(asset.browser_download_url);
    if (manifestLink.protocol !== 'https:' || manifestLink.hostname !== 'github.com' ||
        manifestLink.pathname !== `/${OWNER}/${REPOSITORY}/releases/download/${release.tag_name}/${ASSET_NAME}`) {
      throw new Error('Unexpected release manifest destination');
    }
    const manifestReply = await fetch(manifestLink, {
      cache: 'no-store', signal: AbortSignal.timeout(FETCH_TIMEOUT_MS),
    });
    const data = await readBoundedJson(manifestReply, MAX_MANIFEST_BYTES) as Record<string, unknown>;
    const expectedUrl = `https://github.com/${OWNER}/${REPOSITORY}/releases/download/${release.tag_name}/DataCube-AU-Android-arm64.apk`;
    const versionCode = data.versionCode;
    const sizeBytes = data.sizeBytes;
    const sha256 = data.sha256;
    if (data.schema !== 1 || typeof versionCode !== 'number' ||
        !Number.isSafeInteger(versionCode) || versionCode < 4 || versionCode > 2100000000 ||
        typeof sizeBytes !== 'number' || !Number.isSafeInteger(sizeBytes) ||
        sizeBytes < 1000000 || sizeBytes > 500000000 ||
        apk.size !== sizeBytes ||
        typeof sha256 !== 'string' || !/^[a-f0-9]{64}$/.test(sha256) ||
        data.apkUrl !== expectedUrl ||
        typeof data.releaseSha !== 'string' ||
        !/^[a-f0-9]{40}$/.test(data.releaseSha) ||
        !data.releaseSha.startsWith((release.tag_name || '').replace('android-test-', ''))) {
      throw new Error('Release manifest failed validation');
    }
    if (apk.browser_download_url !== expectedUrl) throw new Error('Unexpected APK destination');
    return {
      schema: 1,
      versionCode,
      versionName: typeof data.versionName === 'string' ? data.versionName.slice(0, 36) : String(versionCode),
      apkUrl: expectedUrl,
      sha256,
      sizeBytes,
      notes: typeof data.notes === 'string' ? data.notes.slice(0, 500) : 'DataCube AU improvements',
    };
}

/** Serve the highest validated Android version, not merely the most recently published release. */
export async function GET() {
  try {
    const signal = AbortSignal.timeout(FETCH_TIMEOUT_MS);
    const reply = await fetch(API, {
      headers: { Accept: 'application/vnd.github+json', 'User-Agent': 'DataCube-AU-Update-Manifest' },
      cache: 'no-store', signal,
    });
    if (!reply.ok) throw new Error('Release catalog unavailable');
    const catalog = await readBoundedJson(reply, MAX_CATALOG_BYTES);
    if (!Array.isArray(catalog)) throw new Error('Invalid release catalog');
    const releases = catalog as GithubRelease[];
    const candidates = releases.filter((candidate) =>
      !candidate.draft &&
      /^android-test-[a-f0-9]{12}$/.test(candidate.tag_name || '') &&
      candidate.assets?.some((asset) => asset.name === ASSET_NAME && (asset.size || 0) > 0) &&
      candidate.assets?.some((asset) => asset.name === 'DataCube-AU-Android-arm64.apk' && (asset.size || 0) > 0)
    );
    if (!candidates.length) {
      return NextResponse.json({ error: 'No verified Android update published' }, { status: 404 });
    }
    // Validate the newest published candidate first. If it is incomplete or
    // malformed, fail closed rather than silently offering an older APK.
    const newest = await readRelease(candidates[0]);
    if (!newest) throw new Error('The newest Android release is incomplete');

    // GitHub orders releases by publication time, not by the app's versionCode.
    // Check the remaining eligible releases as well and select the highest
    // verified app version. Older malformed releases are ignored.
    let latest = newest;
    for (let i = 1; i < candidates.length; i += 5) {
      const results = await Promise.all(
        candidates.slice(i, i + 5).map((release) => readRelease(release).catch(() => null))
      );
      for (const result of results) {
        if (result && result.versionCode > latest.versionCode) latest = result;
      }
    }
    return NextResponse.json(latest, {
      headers: {
        'Cache-Control': 'no-store',
        'X-Content-Type-Options': 'nosniff',
      },
    });
  } catch {
    return NextResponse.json({ error: 'Update information is temporarily unavailable' },
      { status: 503, headers: { 'Cache-Control': 'no-store' } });
  }
}
