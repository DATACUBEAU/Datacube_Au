import test from 'node:test';
import assert from 'node:assert/strict';
import { existsSync, readFileSync } from 'node:fs';
import path from 'node:path';
import { execFileSync } from 'node:child_process';

function readRepoFile(...segments: string[]): string {
  return readFileSync(path.join(process.cwd(), ...segments), 'utf8');
}

test('PWA Supabase requests are NetworkOnly and protected APIs remain excluded from caching', () => {
  const nextConfig = readRepoFile('next.config.ts');
  assert.match(nextConfig, /supabase\\\.co/);
  assert.match(nextConfig, /request\.method === 'GET'/);
  assert.match(nextConfig, /handler:\s*'NetworkOnly'/);
  assert.match(nextConfig, /PWA_RUNTIME_CACHE_NAMES\['supabase-no-cache'\]/);
  assert.doesNotMatch(nextConfig, /PWA_RUNTIME_CACHE_NAMES\['supabase-swr'\]/);
  assert.doesNotMatch(nextConfig, /headers:\s*Object\.fromEntries\(request\?\.headers/);
  for (const protectedPrefix of [
    '/_next/static/chunks/app/api/account/',
    '/_next/static/chunks/app/api/admin/',
    '/_next/static/chunks/app/api/au/',
    '/_next/static/chunks/app/api/auth/',
    '/_next/static/chunks/app/api/billing/',
    '/_next/static/chunks/app/api/chat/',
    '/_next/static/chunks/app/api/entitlements/',
    '/_next/static/chunks/app/api/feature-output/',
    '/_next/static/chunks/app/api/limits/',
    '/_next/static/chunks/app/api/payments/',
  ]) {
    assert.ok(nextConfig.includes(protectedPrefix), `missing protected PWA prefix ${protectedPrefix}`);
  }
});

test('admin provider key responses are masked and never echo raw key rows', () => {
  const handler = readRepoFile('src', 'app', 'api', 'admin', 'handler', 'route.ts');
  const conexPage = readRepoFile('src', 'app', 'conex', 'page.tsx');
  const adminAuth = readRepoFile('src', 'app', 'api', 'admin', 'auth', 'route.ts');
  const adminFetch = readRepoFile('src', 'lib', 'api', 'admin-fetch.ts');
  const featureFlags = readRepoFile('src', 'components', 'feature-flag-provider.tsx');
  const providerColumns = handler.match(/const PROVIDER_KEY_PUBLIC_COLUMNS =\s*\n\s*'([^']+)'/)?.[1] || '';
  assert.match(handler, /requireConexAdmin\(req\)/);
  assert.doesNotMatch(handler, /from\('au_api_keys'\)\.select\('\*'\)/);
  assert.match(providerColumns, /key_last4/);
  assert.doesNotMatch(providerColumns, /key_value/);
  assert.match(handler, /sanitizeProviderKeyRow/);
  assert.match(handler, /key_label/);
  assert.match(handler, /au_provider_key_audit_logs/);
  assert.match(handler, /key_fingerprint/);
  assert.doesNotMatch(handler, /\{\s*ok:\s*true,\s*key:\s*data/);
  assert.doesNotMatch(handler, /select\('\*'\)/);
  assert.doesNotMatch(conexPage, /selectedKey\.key_value/);
  assert.doesNotMatch(conexPage, /k\.key_value/);
  assert.doesNotMatch(conexPage, /localStorage\.getItem\('conex_admin_token'\)/);
  assert.doesNotMatch(conexPage, /localStorage\.setItem\('conex_admin_token'/);
  assert.doesNotMatch(conexPage, /X-Admin-Token/);
  assert.doesNotMatch(adminFetch, /localStorage\.getItem\('conex_admin_token'\)/);
  assert.doesNotMatch(adminFetch, /X-Admin-Token/);
  assert.doesNotMatch(featureFlags, /conex_admin_token/);
  assert.match(adminAuth, /timingSafeEqual/);
  assert.match(adminAuth, /requireConexOwner\(req\)/);
  assert.match(adminAuth, /verifyConexProof/);
  assert.doesNotMatch(adminAuth, /safeUpstreamResponse|functions\/v1\/admin-handler/);
  assert.doesNotMatch(conexPage, /Who are you now|localStorage\.(?:getItem|setItem)\('conex_auth_step'/);
  assert.doesNotMatch(adminAuth, /select\('\*'\)/);
  assert.doesNotMatch(adminAuth, /Non-JSON response from Edge Function:',\s*text/);
  assert.doesNotMatch(conexPage, /Leave blank to keep existing key|Model Registry|plan-limits/);
  assert.match(handler, /LEGACY_ADMIN_CONTROL_RETIRED/);
});

test('tracked and public files do not contain high-confidence raw secret values', () => {
  const trackedFiles = execFileSync('git', ['ls-files'], { encoding: 'utf8' })
    .split('\n')
    .map((file) => file.trim())
    .filter(Boolean);
  const highConfidencePatterns: Array<[RegExp, string]> = [
    [/\beyJ[A-Za-z0-9_-]{20,}\.[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}\b/g, 'jwt'],
    [/\bsk-[A-Za-z0-9_-]{12,}\b/g, 'provider_key'],
    [/\bsb_secret_[A-Za-z0-9_-]{12,}\b/g, 'supabase_secret'],
  ];
  const findings: string[] = [];

  for (const file of trackedFiles) {
    let text = '';
    try {
      text = readFileSync(path.join(process.cwd(), file), 'utf8');
    } catch {
      continue;
    }
    for (const [pattern, label] of highConfidencePatterns) {
      if (pattern.test(text)) {
        findings.push(`${label}:${file}`);
      }
      pattern.lastIndex = 0;
    }
  }

  assert.deepEqual(findings, []);
});

test('service worker and public assets do not carry credential plumbing', () => {
  const publicFiles = execFileSync('git', ['ls-files', 'public'], { encoding: 'utf8' })
    .split('\n')
    .map((file) => file.trim())
    .filter(Boolean);
  const findings: string[] = [];

  for (const file of publicFiles) {
    if (!existsSync(path.join(process.cwd(), file))) continue;
    const text = readFileSync(path.join(process.cwd(), file), 'utf8');
    // These exact response-Vary predicates reject credential-dependent content.
    // Exempt only their complete expression in the generated service workers,
    // not other occurrences of Authorization or any credential value.
    const scanned = file === 'public/sw.js' || file === 'public/worker-b6b5fd1e189c1b82.js'
      ? text
          .split('/cookie|authorization|\\*/i.test(r.headers.get("Vary")||"")').join('')
          .split('/cookie|authorization|\\*/i.test(String(s.headers.get("Vary")||""))').join('')
      : text;
    if (/Authorization|Bearer|service_role|SUPABASE_SERVICE_ROLE|OPENAI_API_KEY|OPENROUTER_API_KEY|ANTHROPIC_API_KEY|QDRANT_API_KEY|VPS_SHARED_SECRET/i.test(scanned)) {
      findings.push(file);
    }
  }

  assert.deepEqual(findings, []);
});

test('in-repository auth diagnostics do not expose token previews; worker source is external', () => {
  const proxyAuth = readRepoFile('src', 'app', 'api', 'proxy', '_supabase-auth.ts');
  assert.doesNotMatch(proxyAuth, /tokenPreview/);
  assert.doesNotMatch(proxyAuth, /token\.slice/);
  assert.equal(existsSync(path.join(process.cwd(), 'rag-worker')), false);
});

test('RAG worker source is deployed separately and is not present in the web repository', () => {
  assert.equal(existsSync(path.join(process.cwd(), 'rag-worker')), false);
});

test('legacy permissive service-role RLS policies are narrowed to service_role in the final schema', () => {
  const migration = readRepoFile(
    'supabase',
    'migrations',
    '20260902165500_scope_service_role_rls_policies.sql',
  );

  for (const [policyName, relation] of [
    ['Service role full access conex config', 'public.au_conex_config'],
    ['Service role only stripe events', 'public.au_stripe_events'],
    ['Service role can manage events', 'public.au_events'],
  ] as const) {
    assert.ok(migration.includes(`to_regclass('${relation}') IS NOT NULL`));
    assert.ok(migration.includes(`DROP POLICY IF EXISTS \"${policyName}\"`));
    const marker = `CREATE POLICY \"${policyName}\"`;
    const policyStart = migration.indexOf(marker);
    assert.ok(policyStart >= 0, `missing replacement policy ${policyName}`);
    const nextPolicy = migration.indexOf('CREATE POLICY', policyStart + marker.length);
    const policySql = migration.slice(policyStart, nextPolicy >= 0 ? nextPolicy : migration.length);
    assert.match(policySql, /\bTO\s+service_role\b/i);
    assert.match(policySql, /USING\s*\(TRUE\)/i);
    assert.match(policySql, /WITH CHECK\s*\(TRUE\)/i);
  }
});

test('authenticated profile updates cannot mutate authorization or billing-controlled columns', () => {
  const identityMigration = readRepoFile(
    'supabase',
    'migrations',
    '20260205000000_placeholder.sql',
  );
  const roleMigration = readRepoFile(
    'supabase',
    'migrations',
    '20260206000007_placeholder.sql',
  );
  const hardeningMigration = readRepoFile(
    'supabase',
    'migrations',
    '20260902194500_protect_profile_privileged_columns.sql',
  );

  assert.match(identityMigration, /Users can update own profile/);
  assert.match(roleMigration, /ADD COLUMN IF NOT EXISTS role TEXT DEFAULT 'user'/);
  assert.match(hardeningMigration, /REVOKE UPDATE ON TABLE public\.au_user_profiles FROM anon, authenticated/i);
  assert.match(hardeningMigration, /GRANT UPDATE \(full_name, avatar_url\) ON TABLE public\.au_user_profiles TO authenticated/i);
  for (const protectedColumn of [
    'role',
    'tier',
    'stripe_customer_id',
    'stripe_subscription_id',
    'stripe_price_id',
    'stripe_current_period_end',
    'stripe_status',
  ]) {
    assert.doesNotMatch(
      hardeningMigration,
      new RegExp(`GRANT UPDATE \\([^)]*\\b${protectedColumn}\\b`, 'i'),
      `privileged profile column ${protectedColumn} must not be browser-updatable`,
    );
  }
});

test('legacy document upload endpoint fails closed because documents are local-first', () => {
  const route = readRepoFile('src', 'app', 'api', 'au', 'document-upload', 'route.ts');

  assert.match(route, /DOCUMENTS_ARE_LOCAL/);
  assert.match(route, /status: 410/);
  assert.match(route, /export async function POST\(\)/);
  assert.match(route, /export async function GET\(\)/);
  assert.doesNotMatch(route, /createSignedUrl|storage\.from|from\('au_documents'\)|from\('au_worker_jobs'\)/);
});

test('retired document upload route returns a fixed safe response without provider diagnostics', () => {
  const route = readRepoFile('src', 'app', 'api', 'au', 'document-upload', 'route.ts');

  assert.match(route, /error: 'DOCUMENTS_ARE_LOCAL'/);
  assert.match(route, /code: 'DOCUMENTS_ARE_LOCAL'/);
  assert.match(route, /status: 410/);
  assert.match(route, /Cache-Control/);
  assert.doesNotMatch(route, /signed_url_failed|insert_failed|job_creation_failed|upload_failed/);
  assert.doesNotMatch(route, /error\?\.message|signedError\.message|insertError\.message|jobError\.message/);
});



test('production profile ACL migrations revoke all browser privilege escalation paths', () => {
  const initialAcl = readRepoFile(
    'supabase',
    'migrations',
    '20261116094720_protect_profile_privileged_columns.sql',
  );
  const finalAcl = readRepoFile(
    'supabase',
    'migrations',
    '20261116094903_restrict_profile_username_updates.sql',
  );

  assert.match(initialAcl, /REVOKE ALL PRIVILEGES ON TABLE public\.au_user_profiles FROM PUBLIC, anon, authenticated/i);
  assert.match(initialAcl, /GRANT SELECT ON TABLE public\.au_user_profiles TO authenticated/i);
  assert.match(initialAcl, /GRANT UPDATE \(full_name, avatar_url, username\)/i);
  assert.match(finalAcl, /REVOKE UPDATE \(username\) ON TABLE public\.au_user_profiles FROM authenticated/i);
  assert.doesNotMatch(finalAcl, /GRANT UPDATE/i);
});


test('Conex challenge requires both stages and keeps device reports optional', () => {
  const route = readRepoFile('src/app/api/admin/auth/route.ts');
  const proof = readRepoFile('src/lib/server/conex-proof.ts');
  const authz = readRepoFile('src/lib/server/authorization.ts');
  const device = readRepoFile('src/app/api/account/device-report/route.ts');
  assert.match(route, /au_rate_limit_hit/);
  assert.match(route, /admin_access_key/);
  assert.match(route, /verifyConexProof/);
  assert.match(proof, /httpOnly: true/);
  assert.match(proof, /sameSite: 'strict'/);
  assert.match(proof, /proof\.session === await sessionBinding\(token\)/);
  assert.match(authz, /!options.ownerCheckOnly && !await verifyConexProof/);
  assert.match(device, /auth\.source !== 'header'/);
  assert.match(device, /device_info: null/);
});

// Optional external AI audits must not block ordinary credential-free CI or pretend to run.
test('optional Strix is manual only; ordinary security checks remain independent', () => {
  const workflow = readRepoFile('.github', 'workflows', 'strix-security-scan.yml');
  assert.match(workflow, /on:\s*\n\s*workflow_dispatch:/);
  assert.doesNotMatch(workflow, /^\s*pull_request:/m);
  assert.match(workflow, /A manually requested scan must not report success without executing/);
  const missing = workflow.match(/if \[ -z "\$\{LLM_API_KEY:-\}" \]; then[\s\S]+?echo "configured=true"/)?.[0] || '';
  assert.match(missing, /exit 1/);
  const critical = readRepoFile('.github', 'workflows', 'critical-saas-gates.yml');
  assert.match(critical, /Static secret, logging, and cleanup security tests/);
  assert.match(critical, /Protected API security tests/);
  const native = readRepoFile('.github', 'workflows', 'android-native.yml');
  assert.match(native, /Verify unsigned native release APK metadata/);
  assert.match(native, /Record unsigned APK review evidence/);
});

test('middleware authorization failures log only bounded codes and correlation identifiers', () => {
  const middleware = readRepoFile('src', 'middleware.ts');
  const block = middleware.slice(middleware.indexOf("const requestId = createSafeRequestId();", middleware.indexOf("return applyProtectedHeaders(NextResponse.next());\n  } catch (error: any)")), middleware.indexOf("const decision = evaluateAccess(", middleware.indexOf("Failed to evaluate protected access")));
  assert.ok(block.includes('requestId'));
  assert.ok(block.includes('{1,40}'));
  assert.ok(block.includes('routeId: rule.id'));
  assert.ok(!block.includes('error?.message'));
  assert.ok(!block.includes('pathname,'));
});

test('valid signed Flutterwave webhooks are authenticated before abuse throttling', () => {
  const route = readRepoFile('src', 'app', 'api', 'webhooks', 'flutterwave', 'route.ts');
  const signatureCheck = route.indexOf('if (!signatureValid)');
  const rateLimitCall = route.indexOf('consumeBillingRateLimit({');

  assert.ok(signatureCheck >= 0, 'Flutterwave webhook signature verification must remain present');
  assert.ok(rateLimitCall > signatureCheck, 'valid signed webhooks must not be throttled before verification');
  assert.ok(
    route.includes("scope: 'flutterwave-webhook-invalid-signature'"),
    'the abuse throttle must remain scoped to invalid-signature traffic',
  );
});
