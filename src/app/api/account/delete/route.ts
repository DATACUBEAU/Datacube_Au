import { NextRequest, NextResponse } from 'next/server';
import { requireUserFromRequest } from '@/app/api/proxy/_supabase-auth';
import { createSupabaseAdminClient } from '@/lib/server/supabase-admin';
import { isProtectedOwnerUserId } from '@/lib/admin/protected-owner';
import { AccountDeletionBlocked, deleteOwnAccount } from '@/lib/server/account-deletion';
import { readBoundedWebhookBody } from '@/lib/server/webhook-body';
import { randomUUID } from 'crypto';

export const runtime = 'nodejs';

export async function POST(req: NextRequest) {
  const requestId = randomUUID();
  const reply = (body: Record<string, unknown>, status: number) =>
    NextResponse.json({ ...body, requestId }, { status, headers: { 'Cache-Control': 'no-store, private' } });
  try {
    const auth = await requireUserFromRequest(req);
    if (!auth.ok) return reply({ error: 'unauthorized', message: 'Authentication required.' }, 401);
    if (isProtectedOwnerUserId(auth.userId)) return reply({
      error: 'protected_owner_account', message: 'The protected platform owner account cannot be deleted.'
    }, 403);
    const raw = await readBoundedWebhookBody(req, 4096);
    if (raw === null) return reply({ error: 'payload_too_large' }, 413);
    let body;
    try { body = JSON.parse(raw); } catch { return reply({ error: 'invalid_json' }, 400); }
    if (body?.confirmation !== 'DELETE MY ACCOUNT') return reply({
      error: 'confirmation_required', message: 'You must type "DELETE MY ACCOUNT" to confirm.'
    }, 400);
    // A different account can be active in another tab at confirmation time.
    if (body.expectedUserId !== auth.userId) return reply({
      error: 'account_changed', message: 'Refresh Settings and confirm which account you want to delete.'
    }, 409);
    await deleteOwnAccount(createSupabaseAdminClient(), auth.userId, auth.accessToken);
    return reply({
      ok: true,
      message: 'Your account has been deleted. Financial transaction and required audit records may be retained. Files stored locally on your devices are not removed by this website.'
    }, 200);
  } catch (error) {
    if (error instanceof AccountDeletionBlocked) return reply({ error: error.code, message: error.message }, 409);
    // Avoid logging user identifiers, email addresses, tokens or storage names.
    console.error('[account-delete] cleanup did not complete', { requestId });
    return reply({
      ok: false, error: 'deletion_failed',
      message: 'Account deletion could not be completed. Some cleanup may already have occurred. Sign in again and retry or contact support. Reference ' + requestId
    }, 500);
  }
}
