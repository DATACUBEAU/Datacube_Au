import { REWARD_UNITS, REWARD_WINDOW_MS, type RewardFeature, type RewardGrant, type RewardIntent, type RewardStore } from './reward-engine';

type Status = 'reserved' | 'committed' | 'released';
type Window = { grant: RewardGrant; remaining: number };
type Operation = { windowId: string; status: Status };

/** Isolated in-memory contract adapter for synthetic integration only.
 * No persistence, provider SDK, route, or production wiring. Every mutation
 * is synchronous within a single instance; real storage must enforce the
 * same uniqueness, scope and transaction boundaries across processes.
 */
export class SyntheticRewardLedger implements RewardStore {
  private readonly intents = new Map<string, RewardIntent>();
  private readonly intentReceipts = new Set<string>();
  private readonly transactionReceipts = new Set<string>();
  private readonly windows = new Map<string, Window>();
  private readonly operations = new Map<string, Operation>();
  private lastNow = 0;

  constructor(intents: readonly RewardIntent[]) {
    for (const intent of intents) this.intents.set(intent.id, {...intent});
  }

  async findIntent(id: string): Promise<RewardIntent | null> {
    const intent = this.intents.get(id);
    return intent ? {...intent} : null;
  }

  private time(now: number): boolean {
    if (!Number.isSafeInteger(now) || now <= 0 || now < this.lastNow) return false;
    this.lastNow = now;
    return true;
  }

  private scope(account: string, feature: RewardFeature): string {
    return JSON.stringify([account,feature]);
  }

  async grantOnce(grant: RewardGrant, now: number): Promise<'granted' | 'duplicate' | 'rejected'> {
    if (!this.time(now)) return 'rejected';
    const intent = this.intents.get(grant.intentId);
    if (!intent || intent.accountId !== grant.accountId || intent.feature !== grant.feature ||
        intent.provider !== grant.provider || !Number.isSafeInteger(intent.expiresAt) || intent.expiresAt <= now ||
        !grant.transactionId || grant.policyVersion !== 2 || grant.units !== REWARD_UNITS[grant.feature] ||
        grant.issuedAt !== now || grant.expiresAt !== now + REWARD_WINDOW_MS ||
        !Number.isSafeInteger(grant.expiresAt)) return 'rejected';
    const transaction = JSON.stringify([grant.provider,grant.transactionId]);
    if (this.intentReceipts.has(grant.intentId) || this.transactionReceipts.has(transaction)) return 'duplicate';
    // A valid completion rejected for an active window cannot be replayed later.
    this.intentReceipts.add(grant.intentId);
    this.transactionReceipts.add(transaction);
    const scope = this.scope(grant.accountId,grant.feature);
    const current = this.windows.get(scope);
    if (current && now < current.grant.expiresAt) {
      if (current.remaining !== 0) return 'rejected';
      grant = {...grant, issuedAt:current.grant.issuedAt, expiresAt:current.grant.expiresAt};
    }
    this.windows.set(scope,{grant:{...grant},remaining:grant.units});
    return 'granted';
  }

  snapshot(account: string, feature: RewardFeature, now: number): {
    remaining: number; issuedAt: number | null; expiresAt: number | null;
  } {
    const window = this.time(now) ? this.windows.get(this.scope(account,feature)) : undefined;
    return window && now < window.grant.expiresAt
      ? {remaining:window.remaining,issuedAt:window.grant.issuedAt,expiresAt:window.grant.expiresAt}
      : {remaining:0,issuedAt:null,expiresAt:null};
  }

  balance(account: string, feature: RewardFeature, now: number): number {
    return this.snapshot(account,feature,now).remaining;
  }

  reserve(account: string, feature: RewardFeature, operationId: string, now: number): Status | 'already_reserved' | 'rejected' {
    if (!this.time(now) || !operationId || operationId.length > 128) return 'rejected';
    const key = JSON.stringify([account,feature,operationId]);
    const previous = this.operations.get(key);
    // A retry must not allocate again, even in a subsequent window.
    if (previous) {
      // Only a newly returned 'reserved' authorizes starting the operation.
      // Retries can inspect prior status, but cannot start it again.
      return previous.status === 'reserved' ? 'already_reserved' : previous.status;
    }
    const window = this.windows.get(this.scope(account,feature));
    if (!window || now >= window.grant.expiresAt || window.remaining < 1) return 'rejected';
    window.remaining--;
    this.operations.set(key,{windowId:window.grant.intentId,status:'reserved'});
    return 'reserved';
  }

  finish(account: string, feature: RewardFeature, operationId: string, success: boolean, now: number): Status | 'rejected' {
    if (!this.time(now)) return 'rejected';
    const operation = this.operations.get(JSON.stringify([account,feature,operationId]));
    if (!operation) return 'rejected';
    if (operation.status !== 'reserved') return operation.status;
    const window = this.windows.get(this.scope(account,feature));
    // No refund into another window or after expiry. An accepted reservation
    // may settle, but cannot create or extend an allowance.
    if (!success && window && window.grant.intentId === operation.windowId && now < window.grant.expiresAt)
      window.remaining++;
    operation.status = success ? 'committed' : 'released';
    return operation.status;
  }
}
