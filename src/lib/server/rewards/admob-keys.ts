// Google rotates this public key set. Only key IDs are read from SSV callbacks.
const KEY_SERVER = 'https://www.gstatic.com/admob/reward/verifier-keys.json';
const CACHE_MS = 60 * 60 * 1000;
const ROTATION_RETRY_MS = 60 * 1000;

export function createAdMobKeyResolver(fetchKeys: typeof fetch = fetch, clock = () => performance.now()) {
  let keys = new Map<string, string>();
  let loadedAt = -Infinity;
  let lastAttempt = -Infinity;
  let refreshing: Promise<void> | undefined;

  async function refresh() {
    const response = await fetchKeys(KEY_SERVER, {
      cache: 'no-store', redirect: 'error', signal: AbortSignal.timeout(5_000),
    });
    if (!response.ok) throw new Error('AdMob verification keys unavailable');
    const document = await response.json();
    if (!Array.isArray(document?.keys) || !document.keys.length || document.keys.length > 64) {
      throw new Error('Invalid AdMob public key set');
    }
    const next = new Map<string, string>();
    for (const item of document.keys) {
      if (!Number.isSafeInteger(item?.keyId) || item.keyId < 0 || typeof item.pem !== 'string' ||
          !item.pem.startsWith('-----BEGIN PUBLIC KEY-----') || next.has(String(item.keyId))) {
        throw new Error('Invalid AdMob public key record');
      }
      next.set(String(item.keyId), item.pem);
    }
    keys = next;
    loadedAt = clock();
  }

  return async (keyId: string): Promise<string | null> => {
    if (!/^\d{1,20}$/.test(keyId)) return null;
    const now = clock();
    const age = now - loadedAt;
    const fresh = age >= 0 && age < CACHE_MS;
    if (fresh && keys.has(keyId)) return keys.get(keyId)!;
    if (!refreshing) {
      if (now - lastAttempt < ROTATION_RETRY_MS) {
        if (fresh) return null;
        throw new Error('AdMob verification keys unavailable');
      }
      lastAttempt = now;
      refreshing = refresh().finally(() => { refreshing = undefined; });
    }
    await refreshing;
    return keys.get(keyId) ?? null;
  };
}
