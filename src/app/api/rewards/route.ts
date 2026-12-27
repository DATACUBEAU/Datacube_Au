import { randomUUID } from 'node:crypto';
import type { NextRequest } from 'next/server';
import { requireUserFromRequest } from '@/app/api/proxy/_supabase-auth';
import { createSupabaseAdminClient } from '@/lib/server/supabase-admin';
import { getEffectiveEntitlementsSnapshot } from '@/lib/server/effective-entitlements';
import { readBoundedWebhookBody } from '@/lib/server/webhook-body';
import { createAdMobKeyResolver } from '@/lib/server/rewards/admob-keys';
import { createAdMobVerifier, verifyDashboardProbe } from '@/lib/server/rewards/admob-verifier';
import { acceptReward, REWARD_UNITS, type RewardIntent, type RewardStore } from '@/lib/server/rewards/reward-engine';

export const runtime = 'nodejs';
export const dynamic = 'force-dynamic';
const reply = (data: unknown, status = 200) => Response.json(data, {
  status, headers: { 'Cache-Control': 'private, no-store' },
});
const unit = process.env.ADMOB_REWARDED_AD_UNIT_ID?.trim() ?? '';
const configured = unit.length > 0 && /^ca-app-pub-[0-9]{16}\/[0-9]{10}$/.test(unit) &&
  !unit.startsWith('ca-app-pub-3940256099942544/');
const lookupKey = createAdMobKeyResolver();
const verifier = createAdMobVerifier(lookupKey, new Set([unit.split('/')[1], unit]));

// Accept the original signed query only. No device callback can issue a grant.
export async function GET(req: NextRequest) {
  if (!configured) return reply({}, 503);
  try {
    const raw = req.url.slice(req.url.indexOf('?') + 1);
    // The dashboard sends a signed test without a user grant. Never touch the ledger.
    if (new URLSearchParams(raw).get('custom_data') === 'au_dashboard_probe_v2') {
      const valid = await verifyDashboardProbe(raw, lookupKey);
      return reply({}, valid ? 200 : 422);
    }
    const db = createSupabaseAdminClient();
    const store: RewardStore = {
      async findIntent(id) {
        const { data, error } = await db.rpc('au_reward_intent_v2', { p_id: id });
        if (error) throw error;
        return data as RewardIntent | null;
      },
      async grantOnce(receipt) {
        const { data, error } = await db.rpc('au_reward_verify_v2', {
          p_id: receipt.intentId, p_transaction: receipt.transactionId,
        });
        if (error || !['granted', 'duplicate', 'rejected'].includes(data)) throw new Error('grant unavailable');
        return data;
      },
    };
    const result = await acceptReward('admob', raw, { admob: verifier }, store);
    return reply({}, result === 'rejected' ? 400 : 200);
  } catch { return reply({}, 503); }
}

export async function POST(req: NextRequest) {
  try {
    const auth = await requireUserFromRequest(req);
    if (!auth.ok || auth.source !== 'header') return reply({}, 401);
    const raw = await readBoundedWebhookBody(req, 1024);
    if (!raw) return reply({}, 400);
    const body = new URLSearchParams(raw);
    const feature = body.get('feature');
    const action = body.get('action');
    // Settings on both clients may only read the signed-in account's balances.
    // Never accept an operation, placement or feature from a summary request.
    const summary = raw === 'action=summary';
    if (!summary && (!feature || !Object.prototype.hasOwnProperty.call(REWARD_UNITS, feature) ||
        !action || !['status','intent','use'].includes(action) ||
        body.get('channel') !== 'oppo' || body.get('unit') !== unit || !configured ||
        process.env.AU_REWARDS_V2 !== 'enabled')) return reply({}, 403);
    const db = createSupabaseAdminClient();
    const account = await getEffectiveEntitlementsSnapshot(db, auth.userId);
    if (account.userId !== auth.userId) return reply({}, 403);
    if (['pro','promo_pro','premium','admin'].includes(account.plan)) return reply({ state: 'exempt' });
    if (account.plan !== 'free') return reply({}, 403);
    if (summary) {
      if (!configured || process.env.AU_REWARDS_V2 !== 'enabled') return reply({ state: 'unavailable' });
      const balances = await Promise.all(Object.entries(REWARD_UNITS).map(async ([key, limit]) => {
        const { data, error } = await db.rpc('au_reward_action_v2', {
          p_account: auth.userId, p_feature: key, p_action: 'status', p_id: randomUUID(),
        });
        if (error || !data || !Number.isInteger(data.remaining) || data.remaining < 0 || data.remaining > limit ||
            data.state !== (data.remaining > 0 ? 'active' : 'watch') ||
            (data.expiresAt === null ? data.remaining !== 0 : !Number.isFinite(Date.parse(data.expiresAt)))) {
          throw new Error('Invalid reward status');
        }
        return { feature: key, remaining: data.remaining, limit, expiresAt: data.expiresAt };
      }));
      return reply({ state: 'summary', balances, serverNow: Date.now() });
    }
    const operation = body.get('operation');
    if (action === 'use' && (!operation || !/^[a-f0-9-]{36}$/.test(operation))) return reply({}, 400);
    const { data, error } = await db.rpc('au_reward_action_v2', {
      p_account: auth.userId, p_feature: feature, p_action: action, p_id: action === 'use' ? operation : randomUUID(),
    });
    if (error || !data?.state) return reply({}, 503);
    return reply(data);
  } catch { return reply({}, 503); }
}
