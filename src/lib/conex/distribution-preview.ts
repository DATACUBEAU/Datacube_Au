import { buildSyntheticDistributionReport } from './synthetic-distribution-report';

/** Fixed, non-personal samples. Never populated from accounts, clients or providers. */
export function buildDistributionPreview() {
  const base = { mode: 'synthetic', consent: true, channel: 'website',
    reportedSource: 'uptodown', versionCode: 2069 };
  const first = { ...base, eventId: 'fixture-1', metric: 'first_launch' };
  const report = buildSyntheticDistributionReport([
    first, { ...first },
    { ...base, eventId: 'fixture-2', metric: 'granted', feature: 'image' },
    { ...base, eventId: 'fixture-3', metric: 'committed', feature: 'image' },
    { ...base, eventId: 'fixture-4', channel: 'oppo', reportedSource: 'oppo', metric: 'first_launch' },
    { ...base, eventId: 'fixture-5', consent: false, metric: 'first_launch' },
  ]);
  return {
    mode: 'synthetic' as const,
    live: { impressions: null, rewardedCompletions: null, revenue: null, storeDownloads: null },
    report,
  };
}
