'use client';

import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { buildDistributionPreview } from '@/lib/conex/distribution-preview';

export function ConexDistributionPreview() {
  const { report } = buildDistributionPreview();
  return (
    <section className="space-y-4 min-w-0" aria-labelledby="distribution-title">
      <div>
        <h2 id="distribution-title" className="text-xl font-semibold">Distribution &amp; advertising</h2>
        <p className="text-sm text-muted-foreground">Live advertising is disabled. No provider reporting is connected.</p>
      </div>
      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-4">
        {['Ad impressions', 'Rewarded ad completions', 'Provider revenue', 'Store downloads'].map(label => (
          <Card key={label}>
            <CardHeader className="pb-2">
              <CardTitle className="text-sm font-medium">{label}</CardTitle>
            </CardHeader>
            <CardContent>
              <p className="text-lg font-semibold">Unavailable</p>
              <p className="text-xs text-muted-foreground">No live data source</p>
            </CardContent>
          </Card>
        ))}
      </div>
      <p className="text-sm text-muted-foreground">Registered account totals remain in the Users tab. Account counts, first launches, downloads and ad impressions are different measurements.</p>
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
