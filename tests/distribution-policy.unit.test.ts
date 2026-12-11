import test from 'node:test';
import assert from 'node:assert/strict';
import { resolveDistributionPolicy } from '../src/lib/billing/distribution-policy';

test('exact website and OPPO channels select only their own providers and updater', () => {
  assert.deepEqual(resolveDistributionPolicy(['website']), {
    channel: 'website', provider: 'startio', updateMode: 'direct', adsEnabled: false,
  });
  assert.deepEqual(resolveDistributionPolicy(['oppo']), {
    channel: 'oppo', provider: 'admob', updateMode: 'store', adsEnabled: false,
  });
});

test('unknown and ambiguous inputs fail closed without inventing origin', () => {
  for (const values of [[], ['development'], ['uptodown'], ['OPPO'], [' website'], ['oppo', 'website'], ['oppo', 'oppo'], [''], ['admob']]) {
    assert.deepEqual(resolveDistributionPolicy(values), {
      channel: 'development', provider: null, updateMode: 'none', adsEnabled: false,
    });
  }
});

import { buildSyntheticDistributionReport } from '../src/lib/conex/synthetic-distribution-report';

test('synthetic distribution counts separate channel, installer, version and reward feature', () => {
  const first = {mode:'synthetic',eventId:'fixture-1',consent:true,channel:'website',
    reportedSource:'uptodown',versionCode:2069,metric:'first_launch'};
  const grant = {...first,eventId:'fixture-2',metric:'granted',feature:'image'};
  const report = buildSyntheticDistributionReport([
    first, {...first}, grant, {...grant,eventId:'fixture-3',metric:'committed'},
    {...grant,eventId:'fixture-4',feature:'voice',metric:'verified'},
    {...grant,eventId:'fixture-5',feature:'podcast',metric:'expired'},
    {...first,eventId:'fixture-6',channel:'oppo',reportedSource:'unknown'},
    {...first,eventId:'fixture-7',versionCode:2070},
    {...first,eventId:'fixture-8',consent:false},
  ]);
  assert.equal(report.mode,'synthetic');
  assert.equal(report.storeDownloads,null);
  assert.equal(report.duplicateEvents,1);
  assert.equal(report.excludedByConsent,1);
  assert.equal(report.groups.length,3);
  const direct = report.groups.find(g=>g.channel==='website' && g.versionCode===2069)!;
  assert.equal(direct.reportedSource,'uptodown');
  assert.equal(direct.firstLaunchEvents,1);
  assert.deepEqual(direct.rewardEvents.image,{verified:0,granted:1,expired:0,committed:1});
  assert.equal(direct.rewardEvents.voice.verified,1);
  assert.equal(direct.rewardEvents.podcast.expired,1);
  assert.equal(report.groups.find(g=>g.channel==='oppo')?.reportedSource,'unknown');
});

test('synthetic report rejects ambiguous or identifying payloads and replay conflicts', () => {
  const row = {mode:'synthetic',eventId:'fixture-1',consent:true,channel:'website',
    reportedSource:'other',versionCode:2069,metric:'first_launch'};
  for (const invalid of [
    {...row,mode:'live'}, {...row,eventId:'device-identifier'}, {...row,accountId:'fixture-account'},
    {...row,documentText:'fixture text'}, {...row,channel:'uptodown'}, {...row,reportedSource:'website'},
    {...row,versionCode:0}, {...row,versionCode:1.5}, {...row,metric:'store_download'},
    {...row,metric:'granted'}, {...row,feature:'image'}, {...row,consent:'yes'},
  ]) assert.throws(()=>buildSyntheticDistributionReport([invalid]),/Invalid synthetic event/);
  assert.throws(()=>buildSyntheticDistributionReport([row,{...row,versionCode:2070}]),/Conflicting synthetic event/);
  assert.throws(()=>buildSyntheticDistributionReport(Array(4097).fill(row)),/exceeds limit/);
  assert.deepEqual(buildSyntheticDistributionReport([{...row,consent:false}]).groups,[]);
});


import { readFileSync } from 'node:fs';

test('public download uses neutral release wording and preserves installation safety guidance', () => {
  const page = readFileSync('src/app/download/page.tsx', 'utf8');
  assert.match(page, /Download DataCube AU/);
  assert.match(page, /Version \\{release.versionName\\}/);
  assert.match(page, /ARM64 APK/);
  assert.match(page, /Get the latest DataCube AU Android application/);
  assert.match(page, /Do not bypass Android security warnings/);
  assert.match(page, /same package and signing identity/);
  assert.doesNotMatch(page, /Android test release|Production distribution is pending|Test version|Download test APK/);
  assert.doesNotMatch(page, /Download anyway/);
});;


import { buildDistributionPreview } from '../src/lib/conex/distribution-preview';

test('Conex preview never represents synthetic activity as live metrics', () => {
  const preview = buildDistributionPreview();
  assert.equal(preview.mode, 'synthetic');
  assert.deepEqual(preview.live, { impressions: null, rewardedCompletions: null, revenue: null, storeDownloads: null });
  assert.equal(preview.report.groups.length, 2);
  assert.equal(preview.report.duplicateEvents, 1);
  assert.equal(preview.report.excludedByConsent, 1);
  assert.equal(preview.report.groups.reduce((n, row) => n + row.firstLaunchEvents, 0), 2);
  const website = preview.report.groups.find(group => group.channel === 'website')!;
  const oppo = preview.report.groups.find(group => group.channel === 'oppo')!;
  assert.deepEqual(website.rewardEvents.image, { verified: 1, granted: 1, expired: 0, committed: 1 });
  assert.deepEqual(website.rewardEvents.voice, { verified: 1, granted: 1, expired: 1, committed: 0 });
  assert.deepEqual(oppo.rewardEvents.podcast, { verified: 1, granted: 1, expired: 0, committed: 0 });
  const panel = readFileSync('src/components/admin/conex-distribution-preview.tsx', 'utf8');
  assert.match(panel, /No provider reporting is connected/);
  assert.match(panel, /Fixed synthetic fixtures only/);
  assert.match(panel, /Synthetic reward lifecycle by feature/);
  assert.match(panel, /counts\.verified/);
  assert.match(panel, /counts\.expired/);
  assert.match(panel, /not unique users, remaining allowance, actual ad views or revenue/);
  assert.match(panel, /Unavailable/);
  assert.match(panel, /fetchAdmin\('\/api\/admin\/users\?summary=distribution'/);
  assert.match(panel, /buildProviderReport\(day, \[\], \[\]\)/);
  assert.doesNotMatch(panel, /\bfetch\s*\(|localStorage|sessionStorage/);
  const page = readFileSync('src/app/conex/page.tsx', 'utf8');
  const unlocked = page.indexOf('if (step === 3)');
  const tab = page.indexOf('<TabsContent value="distribution"');
  assert.ok(unlocked >= 0 && tab > unlocked);
});

import { buildProviderReport, type ProviderDay } from '../src/lib/conex/provider-report';

import { createClient } from '@supabase/supabase-js';
import { readDistributionAccountCounts } from '../src/lib/server/distribution-account-counts';

test('owner summary reads only the auth total and exact recent account count', async () => {
  const now = Date.parse('2026-12-02T16:30:00Z');
  const calls: string[] = [];
  let authHeaders: Record<string, string> = { Link: '</admin/users?page=2>; rel="next"', 'X-Total-Count': '45' };
  let users: unknown[] = [{ id: 'isolated-fixture' }];
  let activityStatus = 200;
  const client = createClient('https://summary.invalid', 'fixture', {
    auth: { persistSession: false, autoRefreshToken: false },
    global: { fetch: async (input, init) => {
      const url = new URL(String(input));
      calls.push(init?.method + ' ' + url.pathname);
      if (url.pathname === '/auth/v1/admin/users') {
        assert.equal(url.searchParams.get('page'), '1');
        assert.equal(url.searchParams.get('per_page'), '1');
        return Response.json({ users }, { headers: authHeaders });
      }
      assert.equal(url.pathname, '/rest/v1/au_user_activity');
      assert.equal(url.searchParams.get('select'), 'user_id');
      assert.equal(new Headers(init?.headers).get('Prefer'), 'count=exact');
      assert.deepEqual(url.searchParams.getAll('last_active_at'), [
        'gt.2026-12-01T16:30:00.000Z', 'lte.2026-12-02T16:30:00.000Z',
      ]);
      return new Response(null, { status: activityStatus, headers: { 'Content-Range': '0-0/7' } });
    } },
  });
  assert.deepEqual(await readDistributionAccountCounts(client, now), { registeredAccounts: 45, activeLast24h: 7 });
  assert.deepEqual(calls.sort(), ['GET /auth/v1/admin/users', 'HEAD /rest/v1/au_user_activity']);
  authHeaders = {};
  assert.deepEqual(await readDistributionAccountCounts(client, now), { registeredAccounts: null, activeLast24h: 7 });
  users = [];
  activityStatus = 403;
  assert.deepEqual(await readDistributionAccountCounts(client, now), { registeredAccounts: 0, activeLast24h: null });
  const route = readFileSync('src/app/api/admin/users/route.ts', 'utf8');
  assert.match(route, /get\('summary'\) === 'distribution'\) \{\s+const \{ supabase \} = await requireAdmin\(req\);\s+const counts = await readDistributionAccountCounts\(supabase\)/);
});

test('report keeps provider revenue and downloads source-specific and requires complete periods', () => {
  const fixture: ProviderDay = { source: 'AdMob', day: '2026-12-01', nativeImpressions: 3,
    rewardedCompletions: 1, requests: 4, filledRequests: 0, currency: 'USD', revenueMicros: 125000 };
  const report = buildProviderReport('2026-12-02', [fixture, { ...fixture, day: '2026-12-02' }], [
    { source: 'Uptodown', day: '2026-12-02', downloads: 0 },
  ]);
  assert.equal(report.providers[0].fillRate, 0);
  assert.equal(report.providers[0].nativeImpressions, 3);
  assert.deepEqual(report.providers[0].monthRevenue, { currency: 'USD', revenueMicros: 250000 });
  assert.equal(report.providers[0].weekRevenue, null); // Monday Nov 30 is missing.
  assert.equal(report.providers[1].dayRevenue, null);
  assert.equal(report.marketplaces[0].downloads, null);
  assert.equal(report.marketplaces[1].downloads, 0);
  const mixed = buildProviderReport('2026-12-02', [fixture, { ...fixture, day: '2026-12-02', currency: 'NGN' }], []);
  assert.equal(mixed.providers[0].monthRevenue, null);
  assert.throws(() => buildProviderReport(fixture.day, [fixture, fixture], []), /Duplicate/);
  assert.throws(() => buildProviderReport('2026-02-31', [], []), /date/);
  assert.throws(() => buildProviderReport(fixture.day, [{ ...fixture, filledRequests: 5 }], []), /Invalid/);
  const monday = buildProviderReport('2026-11-30', [{ ...fixture, day: '2026-11-30', requests: 0 }], []);
  assert.equal(monday.providers[0].fillRate, null);
  assert.deepEqual(monday.providers[0].dayRevenue, monday.providers[0].weekRevenue);
  assert.equal(monday.providers[0].monthRevenue, null);
});

test('build and reward aggregates retain the reporting date, unit and source boundaries', () => {
  const day = '2026-12-06';
  const build = { day, channel: 'website' as const, versionCode: 2191, firstLaunches: 7 };
  const reward = { day, feature: 'image' as const, grants: 2, consumedOperations: 3, expiredWindows: 0 };
  const report = buildProviderReport(day, [], [], [build, { ...build, day: '2026-12-05' }], [reward]);
  assert.deepEqual(report.builds, [{ channel: 'website', versionCode: 2191, firstLaunches: 7 }]);
  assert.deepEqual(report.rewards, [{ feature: 'image', grants: 2, consumedOperations: 3, expiredWindows: 0 }]);
  assert.ok(report.marketplaces.every(row => row.downloads === null));
  assert.ok(report.providers.every(row => row.rewardedCompletions === null && row.dayRevenue === null));
  assert.throws(() => buildProviderReport(day, [], [], [build, build]), /Duplicate/);
  assert.throws(() => buildProviderReport(day, [], [], [], [reward, reward]), /Duplicate/);
  assert.throws(() => buildProviderReport(day, [], [], [{ ...build, versionCode: 0 }]), /Invalid/);
  assert.throws(() => buildProviderReport(day, [], [], [], [{ ...reward, consumedOperations: -1 }]), /Invalid/);
});
