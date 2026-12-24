import type { SupabaseClient } from '@supabase/supabase-js';

type Subscription = {
  status?: unknown; cancel_at_period_end?: unknown;
  paystack_subscription_code?: unknown; metadata?: unknown;
};

/** Account removal cannot stand in for provider cancellation. */
export function deletionBillingBlocked(row: Subscription | null): boolean {
  if (row === null) return false;
  if (!row || typeof row !== 'object' || Array.isArray(row)) return true;
  const status = String(row.status || '').trim().toLowerCase();
  if (status === 'canceled' || status === 'cancelled') return false;
  // Billing can mark an entitlement expired at ends_at without calling the
  // gateway. Old cancellation metadata can survive a later subscription.create.
  if (status === 'expired') return row.paystack_subscription_code != null && row.paystack_subscription_code !== '';
  if (status !== 'non_renewing' || row.cancel_at_period_end !== true) return true;
  if (!row.paystack_subscription_code) return false;
  const metadata = row.metadata as Record<string, unknown> | null;
  if (metadata?.gateway_cancel_mode !== 'remote_cancel') return true;
  // Resuming renewals preserves the previous cancellation metadata. Only a
  // cancellation recorded after that resume can authorize deletion again.
  if (metadata.resumed_at == null) return false;
  if (typeof metadata.resumed_at !== 'string' || typeof metadata.canceled_at !== 'string') return true;
  const resumedAt = Date.parse(metadata.resumed_at);
  const canceledAt = Date.parse(metadata.canceled_at);
  return !(canceledAt > resumedAt);
}

export class AccountDeletionBlocked extends Error {
  readonly code: string;
  constructor(code: string, message: string) { super(message); this.code = code; }
}

// Explicit ownership columns from the current schema. Tables with two owner
// fields are handled independently, not with a first-success fallback.
// Financial transaction records and platform audit records are not destroyed.
const USER_DATA: ReadonlyArray<readonly [string, string, string?]> = [
  ['au_messages', 'user_id'],
  ['au_sessions', 'user_id'],
  ['au_sessions', 'owner_id'],
  // au_documents is an intentionally inaccessible, empty compatibility shell.
  // Do not grant service_role access or revive the retired cloud document pipeline.
  // Legacy feedback exists in production even though clean migration replay omits it.
  ['au_feedback', 'user_id'],
  ['au_user_feedback', 'user_id'],
  ['au_activity_log', 'user_id'],
  ['au_events', 'user_id'],
  ['au_debug_logs', 'user_id'],
  ['au_rate_limits', 'owner_id'],
  ['au_mobile_device_authorizations', 'approved_user_id'],
  ['feature_flags', 'user_id', 'user'],
  ['au_user_preferences', 'user_id'],
  ['au_user_entitlements', 'user_id'],
  ['entitlement_grants', 'user_id'],
  ['billing_subscriptions', 'user_id'],
  ['billing_customers', 'user_id'],
  ['au_user_profiles', 'user_id'],
];

/** Keep the operation label even when PostgREST returns an empty error body.
 * Do not include account IDs, raw rows or tokens in error messages. */
function deletionError(stage: string, cause: unknown): Error {
  const detail = cause as { code?: unknown; message?: unknown } | null;
  const code = typeof detail?.code === 'string' && /^[A-Za-z0-9_-]{1,40}$/.test(detail.code) ? ' (' + detail.code + ')' : '';
  return new Error('Account deletion failed at ' + stage + code);
}

type StorageEntry = { name: string; id?: string | null; metadata?: unknown };

/** Collect all files before mutating anything. Reject incomplete traversal. */
export async function collectAccountFiles(
  list: (folder: string, offset: number) => Promise<StorageEntry[]>,
  root: string,
): Promise<string[]> {
  const paths: string[] = [];
  const pending = [root];
  const visited = new Set<string>();
  const seenEntries = new Set<string>();
  const PAGE = 100;
  let pages = 0;
  while (pending.length) {
    const folder = pending.pop()!;
    if (visited.has(folder)) throw new Error('Duplicate storage directory');
    visited.add(folder);
    for (let offset = 0; ; offset += PAGE) {
      if (++pages > 200 || paths.length > 10_000) throw new Error('Account storage cleanup exceeds safe bounds');
      const entries = await list(folder, offset);
      if (!Array.isArray(entries) || entries.length > PAGE) throw new Error('Invalid storage listing');
      for (const entry of entries) {
        if (!entry || typeof entry.name !== 'string' || !entry.name || /[\\/\u0000-\u001f]/.test(entry.name) || entry.name === '.' || entry.name === '..')
          throw new Error('Unexpected storage entry');
        const path = folder + '/' + entry.name;
        if (seenEntries.has(path)) throw new Error('Duplicate storage entry');
        seenEntries.add(path);
        if (typeof entry.id === 'string' && entry.id.length > 0) paths.push(path);
        else if (entry.id === null && entry.metadata == null) pending.push(path);
        else throw new Error('Unclassified storage entry');
      }
      if (entries.length < PAGE) break;
    }
  }
  if (paths.length > 10_000) throw new Error('Account storage cleanup exceeds safe bounds');
  return paths;
}

export async function deleteOwnAccount(supabase: SupabaseClient, userId: string, accessToken: string): Promise<void> {
  if (!accessToken?.trim() || !/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(userId)) {
    throw new Error('Invalid authenticated subject');
  }
  await assertDeletionBillingSettled(supabase, userId);
  await cleanAccount(supabase, userId, accessToken);
}

export async function assertDeletionBillingSettled(supabase: SupabaseClient, userId: string) {
  const { data: subscription, error: billingError } = await supabase.from('billing_subscriptions')
    .select('status,cancel_at_period_end,paystack_subscription_code,metadata').eq('user_id', userId).maybeSingle();
  if (billingError) throw deletionError('subscription preflight', billingError);
  if (deletionBillingBlocked(subscription)) throw new AccountDeletionBlocked(
    'billing_cancellation_required', 'Turn off automatic renewal in Billing before deleting your account. If renewal cannot be verified, contact support.'
  );
  // An unsettled payment must be reconciled first; deleting the customer
  // while a checkout is in flight can orphan a payment.
  const { data: transactions, error: transactionError } = await supabase.from('billing_transactions')
    .select('status').eq('user_id', userId).in('status', ['pending', 'processing', 'initialized']).limit(1);
  if (transactionError || !Array.isArray(transactions)) throw deletionError('transaction preflight', transactionError);
  if (transactions.length) throw new AccountDeletionBlocked('payment_pending', 'A payment is still being processed. Please resolve it before deleting your account.');
}

async function cleanAccount(supabase: SupabaseClient, userId: string, accessToken: string) {
  // Both historic private buckets and both observed ownership layouts.
  const { data: buckets, error: bucketError } = await supabase.storage.listBuckets();
  if (bucketError || !Array.isArray(buckets) || buckets.some(bucket =>
    !bucket || typeof bucket.id !== 'string' || !bucket.id.trim()) ||
    new Set(buckets.map(bucket => bucket.id)).size !== buckets.length) {
    throw deletionError('bucket preflight', bucketError);
  }
  const known = new Set(['DataCube', 'documents', process.env.NEXT_PUBLIC_SUPABASE_BUCKET, process.env.BUCKET].filter(Boolean));
  const fileSets: Array<{ bucket: string; paths: string[] }> = [];
  async function listOwnedFiles(bucketId: string): Promise<string[]> {
    const storage = supabase.storage.from(bucketId);
    const paths = new Set<string>();
    for (const root of [userId, 'uploads/' + userId]) {
      const found = await collectAccountFiles(async (folder, offset) => {
        const { data, error } = await storage.list(folder, { limit: 100, offset, sortBy: { column: 'name', order: 'asc' } });
        if (error || !Array.isArray(data)) throw deletionError('storage listing', error);
        return data;
      }, root);
      found.forEach(path => paths.add(path));
    }
    return [...paths];
  }
  for (const bucket of buckets) {
    if (!known.has(bucket.id)) continue;
    fileSets.push({ bucket: bucket.id, paths: await listOwnedFiles(bucket.id) });
  }
  async function checkOwnedRows(afterRemoval: boolean) {
    // Bounded parallel reads reduce the risk of timing out partway through erasure.
    for (let offset = 0; offset < USER_DATA.length; offset += 4) {
      await Promise.all(USER_DATA.slice(offset, offset + 4).map(async ([table, column, scope]) => {
        let check = supabase.from(table).select(column).eq(column, userId);
        if (scope) check = check.eq('scope', scope);
        const { data, error } = await check.limit(1);
        if (error || !Array.isArray(data) || data.length > (afterRemoval ? 0 : 1)) {
          throw deletionError((afterRemoval ? 'row verification ' : 'schema preflight ') + table + '.' + column, error);
        }
      }));
    }
  }
  // Verify all ownership fields before any irreversible cleanup.
  await checkOwnedRows(false);
  // Do not remove shared or inconsistent legacy rows belonging to another owner.
  for (const [owner, other] of [['user_id', 'owner_id'], ['owner_id', 'user_id']]) {
    const { data, error } = await supabase.from('au_sessions').select(owner)
      .eq(owner, userId).neq(other, userId).limit(1);
    if (error || !Array.isArray(data) || data.length) throw deletionError('session ownership', error);
  }
  // Storage enumeration can take time. Repeat the payment check before mutation.
  await assertDeletionBillingSettled(supabase, userId);
  // Revoke refresh sessions before the first storage or row mutation. Existing
  // access JWTs remain valid until expiry; this is not a distributed write fence.
  const { error: logoutError } = await supabase.auth.admin.signOut(accessToken, 'global');
  if (logoutError) throw deletionError('global session revocation', logoutError);
  // Stop on a real error rather than reporting success after partial cleanup.
  for (const { bucket, paths } of fileSets) {
    for (let i = 0; i < paths.length; i += 100) {
      const { error } = await supabase.storage.from(bucket).remove(paths.slice(i, i + 100));
      if (error) throw deletionError('storage removal', error);
    }
  }
  for (const [table, column, scope] of USER_DATA) {
    let removal = supabase.from(table).delete().eq(column, userId);
    if (scope) removal = removal.eq('scope', scope);
    if (table === 'au_sessions') {
      const other = column === 'user_id' ? 'owner_id' : 'user_id';
      removal = removal.or(other + '.is.null,' + other + '.eq.' + userId);
    }
    const { error } = await removal;
    if (error) throw deletionError('row removal ' + table + '.' + column, error);
  }
  // A successful remove response is not proof that a prefix is empty.
  // Detect residual/new files before removing auth. This is a check, not a
  // write fence: a concurrent upload can still race this final observation.
  for (const { bucket } of fileSets) {
    if ((await listOwnedFiles(bucket)).length !== 0) {
      throw new Error('Account deletion failed at storage verification');
    }
  }
  await checkOwnedRows(true);
  // The auth row is deliberately last; the remaining auth-linked data uses
  // foreign key cascades. Do not claim success if the final operation fails.
  const { error: authError } = await supabase.auth.admin.deleteUser(userId);
  if (authError) throw deletionError('auth removal', authError);
}
