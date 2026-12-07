import type { SupabaseClient } from '@supabase/supabase-js';

/** Called after the Conex owner check. Only aggregate counts leave the server. */
export async function readDistributionAccountCounts(client: SupabaseClient, now = Date.now()) {
  // au_user_activity has one row per account and an index on last_active_at.
  const [auth, activity] = await Promise.allSettled([
    client.auth.admin.listUsers({ page: 1, perPage: 1 }),
    client.from('au_user_activity')
      .select('user_id', { count: 'exact', head: true })
      .gt('last_active_at', new Date(now - 86_400_000).toISOString())
      .lte('last_active_at', new Date(now).toISOString()),
  ]);

  const page = auth.status === 'fulfilled' && !auth.value.error ? auth.value.data : null;
  const count = activity.status === 'fulfilled' && !activity.value.error ? activity.value.count : null;

  // Auth JS returns a default total of zero if pagination headers are missing.
  // An empty first page confirms an empty directory. A full page needs a positive total.
  let registeredAccounts: number | null = null;
  if (page && 'total' in page && Array.isArray(page.users) && Number.isSafeInteger(page.total)) {
    if (page.users.length === 0 && page.total === 0) registeredAccounts = 0;
    if (page.users.length === 1 && page.total >= 1) registeredAccounts = page.total;
  }
  return {
    registeredAccounts,
    activeLast24h: count !== null && Number.isSafeInteger(count) && count >= 0 ? count : null,
  };
}
