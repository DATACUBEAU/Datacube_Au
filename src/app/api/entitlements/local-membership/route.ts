import { NextRequest, NextResponse } from 'next/server';
import { requireUserFromRequest } from '@/app/api/proxy/_supabase-auth';
import { createSupabaseAdminClient } from '@/lib/server/supabase-admin';
import { getEffectiveEntitlementsSnapshot } from '@/lib/server/effective-entitlements';
import { AU_LAUNCH_POLICY } from '@/lib/billing/local-launch-policy';
import { resolveDistributionPolicy } from '@/lib/billing/distribution-policy';

export const runtime = 'nodejs';
export const dynamic = 'force-dynamic';
const headers = { 'Cache-Control': 'private, no-store', Vary: 'Authorization' };

// Read-only account status, not a payment or offline authorization endpoint.
export async function GET(req: NextRequest) {
  try {
    const auth = await requireUserFromRequest(req);
    if (!auth.ok || auth.source !== 'header') {
      return NextResponse.json({ error: 'unauthorized' }, { status: 401, headers });
    }
    const snapshot = await getEffectiveEntitlementsSnapshot(createSupabaseAdminClient(), auth.userId);
    if (snapshot.userId !== auth.userId) throw new Error('account_mismatch');
    const policy = resolveDistributionPolicy(req.nextUrl.searchParams.getAll('channel'));
    // Only the new native client understands ad eligibility. Preserve the legacy response.
    const native = req.nextUrl.searchParams.get('native') === '1';
    const adsEnabled = native && snapshot.plan === 'free' && policy.provider !== null;
    return NextResponse.json({
      userId: auth.userId,
      plan: snapshot.plan,
      entitlementEndsAt: snapshot.entitlementEndsAt,
      checkedAt: new Date().toISOString(),
      // Installed Android clients require false for in-app checkout. Billing opens on the web.
      checkoutEnabled: false,
      adsEnabled: native ? adsEnabled : AU_LAUNCH_POLICY.adsEnabled,
      rewardsEnabled: AU_LAUNCH_POLICY.rewardsEnabled,
      cloudEnabled: AU_LAUNCH_POLICY.cloudEnabled,
      distribution: native ? { ...policy, adsEnabled } : policy,
    }, { headers });
  } catch {
    return NextResponse.json({ error: 'membership_unavailable' }, { status: 503, headers });
  }
}
