/** Server-side reward service foundation. No endpoint or provider is enabled by this module.
 * Provider adapters must verify signed callbacks before returning a receipt.
 * The database adapter must atomically enforce both unique intent and provider transaction IDs.
 */
/** Historical V1 lease units; never reinterpret old podcast seconds as generations. */
export const LEGACY_REWARD_UNITS = {
  podcast: 1800,
  image: 10,
  voice: 10,
} as const;

/** Canonical synthetic/test policy. No live provider or endpoint is enabled. */
export const REWARD_UNITS = { podcast: 5, image: 5, voice: 5 } as const;
export const REWARD_WINDOW_MS = 2 * 60 * 60 * 1000;
export type RewardFeature = keyof typeof REWARD_UNITS;
export type RewardProvider = 'admob' | 'startio';
export type VerifiedReceipt = {
  provider: RewardProvider;
  transactionId: string;
  intentId: string;
};
export type RewardIntent = {
  id: string;
  accountId: string;
  feature: RewardFeature;
  provider: RewardProvider;
  expiresAt: number;
};
export type RewardGrant = VerifiedReceipt & {
  accountId: string;
  feature: RewardFeature;
  units: number;
  policyVersion: 2;
  issuedAt: number;
  expiresAt: number;
};
export interface RewardStore {
  findIntent(id: string): Promise<RewardIntent | null>;
  /** Recheck pending intent, ownership, expiry and provider under transaction lock.
   * Unique provider + transaction ID and unique intent ID are required in persistent storage.
   * Duplicate callbacks must return duplicate without crediting the balance twice.
   * Persist rejected verified receipts too, so an active-window rejection cannot
   * be replayed after expiry. Serialize by account + feature; never stack or
   * extend an unexpired window, even when its balance is exhausted.
   * Issue/expiry timestamps must be derived from authoritative server time.
   */
  grantOnce(grant: RewardGrant, now: number): Promise<'granted' | 'duplicate' | 'rejected'>;
}
export interface RewardVerifier {
  verify(rawCallback: string): Promise<VerifiedReceipt | null>;
}
export async function acceptReward(
  provider: RewardProvider,
  rawCallback: string,
  verifiers: Partial<Record<RewardProvider, RewardVerifier>>,
  store: RewardStore,
  now = Date.now(),
): Promise<'granted' | 'duplicate' | 'rejected'> {
  const verifier = verifiers[provider];
  if (!verifier || !rawCallback || rawCallback.length > 8192 || !Number.isSafeInteger(now) || now <= 0 || !Number.isSafeInteger(now + REWARD_WINDOW_MS)) return 'rejected';
  // A provider verification outage must not create a grant. Let the caller
  // distinguish a transient verifier failure from a rejected receipt.
  const receipt = await verifier.verify(rawCallback);
  if (!receipt || receipt.provider !== provider ||
      !receipt.transactionId || receipt.transactionId.length > 256 ||
      !receipt.intentId || receipt.intentId.length > 128) return 'rejected';
  const intent = await store.findIntent(receipt.intentId);
  if (!intent || intent.provider !== provider || intent.id !== receipt.intentId ||
      !Number.isSafeInteger(intent.expiresAt) || intent.expiresAt <= now || !intent.accountId ||
      !Object.prototype.hasOwnProperty.call(REWARD_UNITS, intent.feature)) return 'rejected';
  return store.grantOnce({
    ...receipt, accountId: intent.accountId, feature: intent.feature,
    units: REWARD_UNITS[intent.feature], policyVersion: 2,
    issuedAt: now, expiresAt: now + REWARD_WINDOW_MS,
  }, now);
}

/** Consume only persisted verified grants, never client impression claims.
 * Caller must authenticate the owner before querying records or exposing this result.
 */
export function summarizeRewardGrants(grants: readonly RewardGrant[]) {
  const unique = new Map<string, RewardGrant>();
  for (const grant of grants) {
    const key = JSON.stringify([grant.provider, grant.transactionId]);
    if (!unique.has(key)) unique.set(key, grant);
  }
  const accounts = new Set<string>();
  const byFeature = { podcast: 0, image: 0, voice: 0 };
  const byProvider = { admob: 0, startio: 0 };
  for (const grant of unique.values()) {
    accounts.add(grant.accountId);
    byFeature[grant.feature]++;
    byProvider[grant.provider]++;
  }
  return { verifiedCompletions: unique.size, uniqueAccounts: accounts.size, byFeature, byProvider };
}
