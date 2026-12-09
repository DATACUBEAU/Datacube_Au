'use client';

import { useEffect, useState } from 'react';
import { fetchAdmin, readCachedAdminResponsePayload } from '@/lib/api/admin-fetch';
import { buildProviderReport } from '@/lib/conex/provider-report';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { buildDistributionPreview } from '@/lib/conex/distribution-preview';

function displayMoney(value: { currency: string; revenueMicros: number } | null) {
  return value ? new Intl.NumberFormat(undefined, {
    style: 'currency', currency: value.currency, maximumFractionDigits: 6,
  }).format(value.revenueMicros / 1_000_000) : 'Unavailable';
}

type AccountCounts = { registeredAccounts: number | null; activeLast24h: number | null };

export function ConexDistributionPreview() {
  const { report } = buildDistributionPreview();
  const [counts, setCounts] = useState<AccountCounts | null>(null);
  useEffect(() => {
    const controller = new AbortController();
    const unavailable = { registeredAccounts: null, activeLast24h: null };
    async function readCounts() {
      try {
        const response = await fetchAdmin('/api/admin/users?summary=distribution', { signal: controller.signal, cache: 'no-store' });
        if (!controller.signal.aborted) setCounts(response.ok ? readCachedAdminResponsePayload<AccountCounts>(response) : unavailable);
      } catch {
        if (!controller.signal.aborted) setCounts(unavailable);
      }
    }
    void readCounts();
    return () => controller.abort();
  }, []);
  const day = new Date(Date.now() - 86_400_000).toISOString().slice(0, 10);
  const live = buildProviderReport(day, [], []);
  const count = (value?: number | null) => counts === null ? 'Loading…' : value?.toLocaleString() ?? 'Unavailable';
  return (
    <section className="space-y-4 min-w-0" aria-labelledby="distribution-title">
      <div>
        <h2 id="distribution-title" className="text-xl font-semibold">Distribution &amp; advertising</h2>
        <p className="text-sm text-muted-foreground">Live advertising is disabled. No provider reporting is connected.</p>
      </div>
      <div className="grid gap-3 sm:grid-cols-2">
        <Card><CardHeader><CardTitle className="text-sm">Registered users</CardTitle></CardHeader>
          <CardContent>{count(counts?.registeredAccounts)}</CardContent></Card>
        <Card><CardHeader><CardTitle className="text-sm">Accounts with recorded activity in the last 24 hours</CardTitle></CardHeader>
          <CardContent>{count(counts?.activeLast24h)}</CardContent></Card>
      </div>
      <div className="overflow-x-auto rounded-lg border">
        <table className="w-full min-w-[660px] text-left text-sm">
          <caption className="p-3 text-left font-medium">Provider reports through {live.day} UTC</caption>
          <thead className="bg-muted/40"><tr>
            {['Provider', 'Native impressions', 'Rewarded completions', 'Request fill rate', 'Daily revenue', 'Week to date', 'Month to date'].map(label =>
              <th key={label} scope="col" className="p-3">{label}</th>)}
          </tr></thead>
          <tbody>{live.providers.map(row => <tr key={row.source} className="border-t">
            <th scope="row" className="p-3">{row.source}</th>
            <td className="p-3">{row.nativeImpressions ?? 'Unavailable'}</td>
            <td className="p-3">{row.rewardedCompletions ?? 'Unavailable'}</td>
            <td className="p-3">{row.fillRate === null ? 'Unavailable' : (row.fillRate * 100).toFixed(1) + '%'}</td>
            <td className="p-3">{displayMoney(row.dayRevenue)}</td>
            <td className="p-3">{displayMoney(row.weekRevenue)}</td>
            <td className="p-3">{displayMoney(row.monthRevenue)}</td>
          </tr>)}</tbody>
        </table>
      </div>
      <Card>
        <CardHeader><CardTitle className="text-base">Distribution and rewards</CardTitle></CardHeader>
        <CardContent className="space-y-2 text-sm">
          {live.marketplaces.map(row => <p key={row.source}>{row.source} downloads · {row.downloads ?? 'Unavailable'}</p>)}
          <p className="font-medium">First launches by channel and application version</p>
          {live.builds.length === 0 ? <p>Unavailable</p> : live.builds.map(row =>
            <p key={row.channel + row.versionCode}>{row.channel === 'oppo' ? 'OPPO' : 'Direct'} · version code {row.versionCode} · {row.firstLaunches.toLocaleString()} first launches</p>)}
          <p className="font-medium">Reward activity by feature</p>
          {live.rewards.length === 0 ? <p>Unavailable</p> : live.rewards.map(row =>
            <p key={row.feature}>{row.feature} · {row.grants.toLocaleString()} grants · {row.consumedOperations.toLocaleString()} operations consumed · {row.expiredWindows.toLocaleString()} windows expired</p>)}
        </CardContent>
      </Card>
      <Card>
        <CardHeader>
          <CardTitle className="text-base">Reporting preview</CardTitle>
          <CardDescription>Fixed synthetic fixtures only. These are not actual users, downloads, watched ads or earnings.</CardDescription>
        </CardHeader>
        <CardContent>
          <details>
            <summary className="cursor-pointer text-sm font-medium">Show sample distribution report</summary>
            <div className="mt-4 overflow-x-auto rounded-lg border">
              <table className="w-full min-w-[520px] text-left text-sm">
                <caption className="sr-only">Synthetic distribution and reward events</caption>
                <thead className="bg-muted/40">
                  <tr>{['Build channel', 'Reported installer', 'Fixture version', 'First-launch events', 'Synthetic grants', 'Synthetic commits'].map(label => <th key={label} scope="col" className="p-3">{label}</th>)}</tr>
                </thead>
                <tbody>
                  {report.groups.map(group => {
                    const rewards = Object.values(group.rewardEvents);
                    return <tr className="border-t" key={JSON.stringify([group.channel, group.reportedSource, group.versionCode])}>
                      <td className="p-3">{group.channel}</td><td className="p-3">{group.reportedSource}</td>
                      <td className="p-3">{group.versionCode}</td><td className="p-3">{group.firstLaunchEvents}</td>
                      <td className="p-3">{rewards.reduce((sum, row) => sum + row.granted, 0)}</td>
                      <td className="p-3">{rewards.reduce((sum, row) => sum + row.committed, 0)}</td>
                    </tr>;
                  })}
                </tbody>
              </table>
            </div>
            <div className="mt-4 overflow-x-auto rounded-lg border">
              <table className="w-full min-w-[560px] text-left text-sm">
                <caption className="p-3 text-left font-medium">Synthetic reward lifecycle by feature</caption>
                <thead className="bg-muted/40">
                  <tr>{['Build / installer / version', 'Feature', 'Verified', 'Granted', 'Expired', 'Committed'].map(label => <th key={label} scope="col" className="p-3">{label}</th>)}</tr>
                </thead>
                <tbody>
                  {report.groups.flatMap(group => Object.entries(group.rewardEvents).map(([feature, counts]) => (
                    <tr className="border-t" key={JSON.stringify([group.channel, group.reportedSource, group.versionCode, feature])}>
                      <td className="p-3">{group.channel} / {group.reportedSource} / {group.versionCode}</td>
                      <th scope="row" className="p-3 font-medium">{feature}</th>
                      <td className="p-3">{counts.verified}</td>
                      <td className="p-3">{counts.granted}</td>
                      <td className="p-3">{counts.expired}</td>
                      <td className="p-3">{counts.committed}</td>
                    </tr>
                  )))}
                </tbody>
              </table>
            </div>
            <p className="mt-2 text-xs text-muted-foreground">Fixture event counts only, not unique users, remaining allowance, actual ad views or revenue.</p>
            <p className="mt-3 text-xs text-muted-foreground">Duplicate fixture events ignored: {report.duplicateEvents}. Excluded by simulated consent: {report.excludedByConsent}.</p>
          </details>
        </CardContent>
      </Card>
    </section>
  );
}
