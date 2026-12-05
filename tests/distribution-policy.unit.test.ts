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

test('public download distinguishes test builds from approved production releases', () => {
  const page = readFileSync('src/app/download/page.tsx', 'utf8');
  assert.match(page, /Android test release/);
  assert.match(page, /Production distribution is pending security and release review/);
  assert.match(page, /Test version \{release.versionName\}/);
  assert.match(page, /Download test APK/);
  assert.match(page, /Do not bypass browser or Android security warnings/);
  assert.match(page, /If Play Protect flags the app as harmful, don’t install it/);
  assert.doesNotMatch(page, /Download anyway/);
  assert.match(page, /same package and signing identity/);
});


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
  assert.match(panel, /Registered account totals remain in the Users tab/);
  assert.doesNotMatch(panel, /\bfetch\s*\(|localStorage|sessionStorage/);
  const page = readFileSync('src/app/conex/page.tsx', 'utf8');
  const unlocked = page.indexOf('if (step === 3)');
  const tab = page.indexOf('<TabsContent value="distribution"');
  assert.ok(unlocked >= 0 && tab > unlocked);
});
