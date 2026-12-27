import assert from 'node:assert/strict';
import { readBoundedWebhookBody } from '../src/lib/server/webhook-body.js';
import { readFileSync } from 'node:fs';
import { AU_LAUNCH_POLICY, newCheckoutAvailability } from '../src/lib/billing/local-launch-policy.js';
import {
  BILLING_PLAN_CODES,
  DEFAULT_BILLING_PLAN_CATALOG,
  materializeBillingPlanRow,
  resolveBillingPlanKeyByAmount,
} from '../src/lib/server/billing-plan-catalog.js';
import {
  BILLING_RENEWAL_MAX_ATTEMPTS,
  buildRenewalRetryState,
  buildRenewalSuccessMetadata,
  classifyRenewalFailure,
} from '../src/lib/server/billing-renewal.js';
import {
  BILLING_ACTION_TOKEN_HEADER,
  BILLING_PLAN_CHECKSUM_HEADER,
  attachBillingSessionArtifacts,
  buildBillingPlanSnapshot,
  readBillingActionSignature,
} from '../src/lib/server/billing-session.js';
import {
  consumeBillingRateLimit,
  hashBillingRequestPayload,
  normalizeBillingIdempotencyKey,
} from '../src/lib/server/billing-request-guard.js';
import {
  resolveDisplayedPlanCode,
  shouldApplyBillingStatusResponse,
} from '../src/lib/billing/plan-refresh-state.js';
import {
  coercePaymentMethodForGateway,
  getDefaultPaymentMethodForGateway,
  getSupportedPaymentMethodsForGateway,
  isPaymentMethodSupportedForGateway,
} from '../src/lib/payments/payment-gateway.js';

let failed = 0;

type AsyncTest = () => void | Promise<void>;

async function run(name: string, fn: AsyncTest) {
  try {
    await fn();
    console.log(`PASS ${name}`);
  } catch (error: any) {
    failed += 1;
    console.error(`FAIL ${name}`);
    console.error(error?.stack || error);
  }
}

function createMockResponse() {
  const cookies = new Map<string, { value: string; options: Record<string, unknown> }>();
  const headers = new Map<string, string>();
  return {
    cookies: {
      set(name: string, value: string, options: Record<string, unknown>) {
        cookies.set(name, { value, options });
      },
      get(name: string) {
        return cookies.get(name);
      },
    },
    headers: {
      set(name: string, value: string) {
        headers.set(name.toLowerCase(), value);
      },
      get(name: string) {
        return headers.get(name.toLowerCase()) ?? null;
      },
    },
  };
}

function withEnv(
  overrides: Record<string, string | undefined>,
  fn: () => void,
) {
  const previous = new Map<string, string | undefined>();
  for (const [key, value] of Object.entries(overrides)) {
    previous.set(key, process.env[key]);
    if (value == null) {
      delete process.env[key];
    } else {
      process.env[key] = value;
    }
  }

  try {
    fn();
  } finally {
    for (const [key, value] of previous.entries()) {
      if (value == null) {
        delete process.env[key];
      } else {
        process.env[key] = value;
      }
    }
  }
}

async function main() {
  await run('bounded webhook reader preserves Fetch text decoding at the exact byte limit', async () => {
    const bytes = new TextEncoder().encode('\uFEFF{"label":"€"}');
    const stream = new ReadableStream<Uint8Array>({
      start(controller) {
        for (const byte of bytes) controller.enqueue(Uint8Array.of(byte));
        controller.close();
      },
    });
    const request = new Request('https://example.invalid', { method: 'POST', body: stream, duplex: 'half' } as RequestInit);
    assert.equal(await readBoundedWebhookBody(request, bytes.length), '{"label":"€"}');
    assert.equal(await readBoundedWebhookBody(new Request('https://example.invalid'), 1), '');
    const malformed = new Request('https://example.invalid', { method: 'POST', body: Uint8Array.of(255) });
    assert.equal(await readBoundedWebhookBody(malformed, 1), null);
  });

  await run('webhook reader cancels oversized bodies independently of the length header', async () => {
    for (const length of [null, '1', '5']) {
      let cancelled = false;
      let chunksRead = 0;
      const stream = new ReadableStream<Uint8Array>({
        pull(controller) {
          chunksRead++;
          controller.enqueue(Uint8Array.of(1, 2, 3));
          if (chunksRead === 3) controller.close();
        },
        cancel() { cancelled = true; },
      }, { highWaterMark: 0 });
      const headers = new Headers();
      if (length !== null) headers.set('content-length', length);
      const request = new Request('https://example.invalid', { method: 'POST', body: stream, duplex: 'half', headers } as RequestInit);
      assert.equal(await readBoundedWebhookBody(request, 4), null);
      assert.equal(chunksRead, length === '5' ? 0 : 2);
      assert.equal(cancelled, true);
      assert.equal(stream.locked, false);
    }
  });

  await run('billing rate guard separates scopes and bounds active buckets', () => {
    const originalNow = Date.now;
    const start = 1_000_000_000;
    const hit = (scope: string, key: string) =>
      consumeBillingRateLimit({scope,key,maxHits:1,windowMs:60_000});
    try {
      Date.now = () => start;
      // Previously both inputs produced the key 'a:b:c'.
      assert.equal(hit('a:b','c').limited,false);
      assert.equal(hit('a','b:c').limited,false);
      assert.equal(hit('a:b','c').limited,true);
      for (let i = 0; i < 4094; i++) {
        assert.equal(hit('capacity-fixture',String(i)).limited,false);
      }
      assert.equal(hit('capacity-fixture','overflow').limited,true);
      assert.equal(hit('capacity-fixture','0').limited,true);
      Date.now = () => start + 30_001;
      assert.equal(hit('capacity-fixture','overflow').limited,true);
      Date.now = () => start + 60_002;
      assert.equal(hit('capacity-fixture','overflow').limited,false);
      assert.equal(hit('capacity-fixture','0').limited,false);
    } finally {
      Date.now = originalNow;
      hit('capacity-fixture','cleanup');
    }
  });

  await run('website checkout opens without changing native billing or existing rights', () => {
    assert.equal(newCheckoutAvailability().enabled, true);
    assert.equal(newCheckoutAvailability().code, 'available');
    assert.match(readFileSync('src/app/api/entitlements/local-membership/route.ts', 'utf8'), /checkoutEnabled: false/);
    const page = readFileSync('src/app/dashboard/settings/subscription/page.tsx', 'utf8');
    assert.doesNotMatch(page, /Coming soon/);
    assert.match(page, /openManualBankTransfer\(interval\)/);
    assert.match(page, /handlePaymentCheckout\(interval, 'subscription'\)/);
    assert.equal(AU_LAUNCH_POLICY.adsEnabled, false);
    assert.equal(AU_LAUNCH_POLICY.rewardsEnabled, false);
    assert.equal(AU_LAUNCH_POLICY.cloudEnabled, false);
    assert.equal(AU_LAUNCH_POLICY.pro.premiumToolsConfirmed, false);
    assert.equal(AU_LAUNCH_POLICY.pro.weeklyKobo, 150000);
    assert.equal(AU_LAUNCH_POLICY.pro.monthlyKobo, 450000);
    assert.ok(AU_LAUNCH_POLICY.freeCore.includes('text_chat'));
    const initialize = readFileSync('src/app/api/payments/initialize/route.ts','utf8');
    assert.ok(initialize.indexOf('if (!launch.enabled)') < initialize.indexOf('const supabase = createSupabaseAdminClient()'));
    const alias = readFileSync('src/app/api/billing/checkout/route.ts','utf8');
    assert.match(alias, /return initializePOST\(req\)/);
    const billing = readFileSync('src/lib/server/billing.ts','utf8');
    const create = billing.slice(billing.indexOf('export async function createCheckout('));
    assert.ok(create.indexOf('if (!launch.enabled)') < create.indexOf('await ensurePlanCatalog'));
    const capability = billing.slice(billing.indexOf('function buildCheckoutCapability('), billing.indexOf('function paystackCallbackUrl('));
    assert.match(capability, /if \(!launch.enabled\) return/);
  });

  await run('rotated Paystack plan codes are the canonical defaults', () => {
    assert.equal(BILLING_PLAN_CODES.pro_weekly, 'PLN_h3teb0z285iuyet');
    assert.equal(BILLING_PLAN_CODES.pro_monthly, 'PLN_bo7k3ulauwdhzjli');
    assert.equal(
      DEFAULT_BILLING_PLAN_CATALOG.find((plan) => plan.planKey === 'pro_weekly')?.fallbackPaystackPlanCode,
      BILLING_PLAN_CODES.pro_weekly,
    );
    assert.equal(
      DEFAULT_BILLING_PLAN_CATALOG.find((plan) => plan.planKey === 'pro_monthly')?.fallbackPaystackPlanCode,
      BILLING_PLAN_CODES.pro_monthly,
    );
  });

  await run('missing billing plan rows fall back to the default catalog without losing plan pricing', () => {
    const monthly = materializeBillingPlanRow({ planKeyRaw: 'monthly_pro' });
    const weekly = materializeBillingPlanRow({ planKeyRaw: 'weekly' });

    assert.deepEqual(monthly, {
      plan_key: 'pro_monthly',
      interval: 'monthly',
      amount_kobo: 450000,
      paystack_plan_code: BILLING_PLAN_CODES.pro_monthly,
      is_active: true,
      source: 'default_catalog',
    });
    assert.deepEqual(weekly, {
      plan_key: 'pro_weekly',
      interval: 'weekly',
      amount_kobo: 150000,
      paystack_plan_code: BILLING_PLAN_CODES.pro_weekly,
      is_active: true,
      source: 'default_catalog',
    });
  });

  await run('configured Paystack plan codes override stale database plan rows', () => {
    withEnv({
      PAYSTACK_PLAN_MONTHLY_CODE: 'PLN_live_monthly',
      PAYSTACK_PLAN_WEEKLY_CODE: 'PLN_live_weekly',
    }, () => {
      const monthly = materializeBillingPlanRow({
        planKeyRaw: 'pro_monthly',
        row: {
          plan_key: 'pro_monthly',
          interval: 'monthly',
          amount_kobo: 450000,
          paystack_plan_code: 'PLN_stale_monthly',
          is_active: true,
        },
      });
      const weekly = materializeBillingPlanRow({
        planKeyRaw: 'pro_weekly',
        row: {
          plan_key: 'pro_weekly',
          interval: 'weekly',
          amount_kobo: 150000,
          paystack_plan_code: 'PLN_stale_weekly',
          is_active: true,
        },
      });

      assert.equal(monthly?.paystack_plan_code, 'PLN_live_monthly');
      assert.equal(weekly?.paystack_plan_code, 'PLN_live_weekly');
      assert.equal(monthly?.source, 'database');
      assert.equal(weekly?.source, 'database');
    });
  });

  await run('plan keys can be recovered from billed amounts when metadata is missing', () => {
    assert.equal(resolveBillingPlanKeyByAmount(450000), 'pro_monthly');
    assert.equal(resolveBillingPlanKeyByAmount(150000), 'pro_weekly');
    assert.equal(resolveBillingPlanKeyByAmount(9999), null);
  });

  await run('signed billing action tokens bind the request to the authenticated user and checksum', () => {
    const response = createMockResponse();
    const snapshot = buildBillingPlanSnapshot({
      userId: 'user-1',
      status: {
        tier: 'pro',
        entitlementSource: 'paid',
        tier_expires_at: '2026-04-20T00:00:00.000Z',
        currentPlan: {
          managedPlan: 'pro',
          activePlanKey: 'pro_monthly',
          hasPaidEntitlement: true,
        },
      },
    });

    const { requestToken } = attachBillingSessionArtifacts(response as any, snapshot);
    const fakeRequest = {
      headers: {
        get(name: string) {
          if (name === BILLING_ACTION_TOKEN_HEADER) return requestToken;
          if (name === BILLING_PLAN_CHECKSUM_HEADER) return snapshot.checksum;
          return null;
        },
      },
    };

    assert.deepEqual(readBillingActionSignature({ req: fakeRequest as any, userId: 'user-1' }), {
      valid: true,
      checksum: snapshot.checksum,
    });
    assert.equal(
      readBillingActionSignature({
        req: {
          headers: {
            get(name: string) {
              if (name === BILLING_ACTION_TOKEN_HEADER) return requestToken;
              if (name === BILLING_PLAN_CHECKSUM_HEADER) return 'tampered';
              return null;
            },
          },
        } as any,
        userId: 'user-1',
      }).valid,
      false,
    );
  });

  await run('partial billing status snapshots stay unknown instead of implying free', () => {
    const snapshot = buildBillingPlanSnapshot({
      userId: 'user-unknown',
      status: {
        currentPlan: {},
      },
    });

    assert.equal(snapshot.managedPlan, 'unknown');
    assert.equal(snapshot.entitlementSource, 'unknown');
    assert.equal(snapshot.activePlanKey, null);
  });

  await run('renewal failures are terminal immediately with no grace retry window', () => {
    const first = buildRenewalRetryState({
      existingAttemptCount: 0,
      now: new Date('2026-03-20T10:00:00.000Z'),
      failureKind: classifyRenewalFailure({ gatewayResponse: 'network timeout' }),
    });
    const second = buildRenewalRetryState({
      existingAttemptCount: 1,
      now: new Date('2026-03-20T10:00:00.000Z'),
      failureKind: classifyRenewalFailure({ gatewayResponse: 'insufficient funds' }),
    });

    assert.equal(BILLING_RENEWAL_MAX_ATTEMPTS, 1);
    assert.equal(first.status, 'failed');
    assert.equal(first.finalFailure, true);
    assert.equal(first.nextRetryAt, null);
    assert.equal(second.status, 'failed');
    assert.equal(second.finalFailure, true);
    assert.equal(second.nextRetryAt, null);
  });

  await run('renewal success metadata clears retry state and preserves gateway response evidence', () => {
    const metadata = buildRenewalSuccessMetadata({
      reference: 'DCAU-PRO-1',
      paidAt: '2026-03-20T10:00:00.000Z',
      gateway: 'paystack',
      gatewayResponse: { status: 'success' },
    });

    assert.equal(metadata.renewal_attempt_count, 0);
    assert.equal(metadata.renewal_final_failure, false);
    assert.equal(metadata.renewal_next_retry_at, null);
    assert.equal(metadata.renewal_last_reference, 'DCAU-PRO-1');
  });

  await run('payment method capabilities stay aligned with gateway support', () => {
    assert.deepEqual(getSupportedPaymentMethodsForGateway('paystack'), ['subscription', 'transfer']);
    assert.deepEqual(getSupportedPaymentMethodsForGateway('flutterwave'), ['transfer']);
    assert.equal(getDefaultPaymentMethodForGateway('paystack'), 'subscription');
    assert.equal(getDefaultPaymentMethodForGateway('flutterwave'), 'transfer');
    assert.equal(isPaymentMethodSupportedForGateway('paystack', 'subscription'), true);
    assert.equal(isPaymentMethodSupportedForGateway('paystack', 'transfer'), true);
    assert.equal(isPaymentMethodSupportedForGateway('flutterwave', 'subscription'), false);
    assert.equal(isPaymentMethodSupportedForGateway('flutterwave', 'transfer'), true);
    assert.equal(coercePaymentMethodForGateway('flutterwave', 'subscription'), 'transfer');
    assert.equal(coercePaymentMethodForGateway('paystack', 'subscription'), 'subscription');
  });

  await run('billing request idempotency keys are normalized and request bodies hash deterministically', () => {
    assert.equal(normalizeBillingIdempotencyKey(' billing-checkout:1234 '), 'billing-checkout:1234');
    assert.equal(normalizeBillingIdempotencyKey('bad key with spaces'), '');
    assert.equal(
      hashBillingRequestPayload({ plan_key: 'pro_monthly', payment_method: 'subscription' }),
      hashBillingRequestPayload({ payment_method: 'subscription', plan_key: 'pro_monthly' }),
    );
  });

  await run('rate limiting trips after the configured number of hits', () => {
    const first = consumeBillingRateLimit({
      scope: 'checkout',
      key: 'user-1',
      maxHits: 2,
      windowMs: 60_000,
    });
    const second = consumeBillingRateLimit({
      scope: 'checkout',
      key: 'user-1',
      maxHits: 2,
      windowMs: 60_000,
    });
    const third = consumeBillingRateLimit({
      scope: 'checkout',
      key: 'user-1',
      maxHits: 2,
      windowMs: 60_000,
    });

    assert.equal(first.limited, false);
    assert.equal(second.limited, false);
    assert.equal(third.limited, true);
  });

  await run('stale concurrent billing refresh responses are ignored in favor of the latest authoritative snapshot', () => {
    assert.equal(
      shouldApplyBillingStatusResponse({
        requestId: 1,
        activeRequestId: 2,
        currentIssuedAt: '2026-03-20T10:05:00.000Z',
        nextIssuedAt: '2026-03-20T10:00:00.000Z',
      }),
      false,
    );
    assert.equal(
      shouldApplyBillingStatusResponse({
        requestId: 2,
        activeRequestId: 2,
        currentIssuedAt: '2026-03-20T10:00:00.000Z',
        nextIssuedAt: '2026-03-20T10:05:00.000Z',
      }),
      true,
    );
  });

  await run('displayed plan code prefers the canonical limits snapshot over billing-side hints', () => {
    assert.equal(
      resolveDisplayedPlanCode({
        snapshot: { managedPlan: 'pro', checksum: 'abc', issuedAt: '2026-03-20T10:05:00.000Z' },
        currentPlanManagedPlan: 'pro',
        tier: 'pro',
        limitsUsagePlan: 'free',
      }),
      'free',
    );
    assert.equal(
      resolveDisplayedPlanCode({
        snapshot: { managedPlan: 'pro', checksum: 'abc', issuedAt: '2026-03-20T10:05:00.000Z' },
        currentPlanManagedPlan: 'free',
        tier: 'free',
        limitsUsagePlan: null,
      }),
      'pro',
    );
    assert.equal(
      resolveDisplayedPlanCode({
        snapshot: null,
        currentPlanManagedPlan: null,
        tier: null,
        limitsUsagePlan: 'monthly',
      }),
      'monthly',
    );
    assert.equal(
      resolveDisplayedPlanCode({
        snapshot: null,
        currentPlanManagedPlan: null,
        tier: null,
        limitsUsagePlan: null,
      }),
      null,
    );
  });


  await run('webhook claims distinguish received, processing, failed and processed states and allow safe retries', () => {
    const billing = readFileSync('src/lib/server/billing.ts', 'utf8');
    const migration = readFileSync('supabase/migrations/20261115221457_harden_billing_webhook_processing_leases.sql', 'utf8');

    assert.match(billing, /rpc\('claim_billing_webhook_event'/);
    assert.match(billing, /rpc\('mark_billing_webhook_event_processed'/);
    assert.match(billing, /rpc\('mark_billing_webhook_event_failed'/);
    assert.match(billing, /markWebhookEventFailed\([\s\S]*throw error/);
    assert.doesNotMatch(billing, /from\('billing_webhook_events'\)\.insert/);
    assert.match(migration, /status = 'processed'/);
    assert.match(migration, /processing_started_at > now\(\) - make_interval/);
    assert.match(migration, /processing_token = p_claim_token/);
    assert.match(migration, /status = 'failed'/);
    assert.match(migration, /attempt_count = GREATEST/);
  });

  if (failed > 0) {
    process.exit(1);
  }
}

void main();
