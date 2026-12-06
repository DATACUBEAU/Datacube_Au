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
    { ...base, eventId: 'fixture-6', metric: 'verified', feature: 'image' },
    { ...base, eventId: 'fixture-7', metric: 'verified', feature: 'voice' },
    { ...base, eventId: 'fixture-8', metric: 'granted', feature: 'voice' },
    { ...base, eventId: 'fixture-9', metric: 'expired', feature: 'voice' },
    { ...base, eventId: 'fixture-10', channel: 'oppo', reportedSource: 'oppo', metric: 'verified', feature: 'podcast' },
    { ...base, eventId: 'fixture-11', channel: 'oppo', reportedSource: 'oppo', metric: 'granted', feature: 'podcast' },
  ]);
  return {
    mode: 'synthetic' as const,
    live: { impressions: null, rewardedCompletions: null, revenue: null, storeDownloads: null },
    report,
  };
}
