import type { RewardIntent, RewardStore } from './reward-engine';

type GrantResult = 'granted' | 'duplicate' | 'rejected';
type Query = <T>(sql: string, params: string[]) => Promise<{ rows: T[] }>;

/** Server-only port for the disposable V2 schema. The caller supplies a parameterized PG client. */
export function createPostgresRewardStore(query: Query): RewardStore {
  return {
    async findIntent(id) {
      // The first expired JavaScript clock tick rounds up. PostgreSQL still
      // checks the original microsecond deadline when it commits a grant.
      const result = await query<RewardIntent>(
        'select id, account_id as "accountId", feature, provider, ' +
        'ceil(extract(epoch from expires_at) * 1000)::double precision as "expiresAt" ' +
        'from reward_v2_candidate.intents where id = $1',
        [id],
      );
      return result.rows[0] ?? null;
    },

    async grantOnce(receipt) {
      // The database resolves the account and feature from its own intent and timestamps the grant.
      const result = await query<{ outcome: GrantResult }>(
        'select reward_v2_candidate.grant_verified($1, $2, $3) as outcome',
        [receipt.intentId, receipt.provider, receipt.transactionId],
      );
      const outcome = result.rows[0]?.outcome;
      if (outcome !== 'granted' && outcome !== 'duplicate' && outcome !== 'rejected') {
        throw new Error('Missing durable reward outcome');
      }
      return outcome;
    },
  };
}
