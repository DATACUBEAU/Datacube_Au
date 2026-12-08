// Input for a future authorized, server-side report adapter. Accept one finalized
// UTC daily aggregate per source. This module performs no IO.
export type AdSource = 'AdMob' | 'Start.io';
export type Marketplace = 'OPPO App Market' | 'Uptodown';
export type ProviderDay = {
  source: AdSource;
  day: string;
  nativeImpressions: number;
  rewardedCompletions: number;
  requests: number;
  filledRequests: number;
  currency: string;
  revenueMicros: number;
};
export type MarketplaceDay = { source: Marketplace; day: string; downloads: number };

type BuildChannel = 'oppo' | 'website';
export type BuildDay = { day: string; channel: BuildChannel; versionCode: number; firstLaunches: number };
export type RewardDay = {
  day: string; feature: 'image' | 'voice' | 'podcast';
  grants: number; consumedOperations: number; expiredWindows: number;
};

type Money = Pick<ProviderDay, 'currency' | 'revenueMicros'>;

function isCount(value: number) {
  return Number.isSafeInteger(value) && value >= 0;
}

function dateFromDay(day: string) {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(day)) throw new Error('Invalid UTC report date');
  const date = new Date(day + 'T00:00:00Z');
  if (!Number.isFinite(date.getTime()) || date.toISOString().slice(0, 10) !== day) {
    throw new Error('Invalid UTC report date');
  }
  return date;
}

function revenueForDays(days: ReadonlyMap<string, ProviderDay>, end: Date, numberOfDays: number): Money | null {
  let currency: string | undefined;
  let revenueMicros = 0;
  for (let offset = 0; offset < numberOfDays; offset++) {
    const day = new Date(end.getTime() - offset * 86_400_000).toISOString().slice(0, 10);
    const row = days.get(day);
    if (!row || (currency && row.currency !== currency)) return null;
    currency = row.currency;
    revenueMicros += row.revenueMicros;
    if (!Number.isSafeInteger(revenueMicros)) return null;
  }
  return currency ? { currency, revenueMicros } : null;
}

export function buildProviderReport(
  day: string, providers: readonly ProviderDay[], stores: readonly MarketplaceDay[],
  builds: readonly BuildDay[] = [], rewards: readonly RewardDay[] = [],
) {
  const end = dateFromDay(day);
  const byProvider = { AdMob: new Map<string, ProviderDay>(), 'Start.io': new Map<string, ProviderDay>() };
  for (const row of providers) {
    dateFromDay(row.day);
    if (!Object.prototype.hasOwnProperty.call(byProvider, row.source) ||
        ![row.nativeImpressions, row.rewardedCompletions, row.requests, row.filledRequests].every(isCount) ||
        row.filledRequests > row.requests || !/^[A-Z]{3}$/.test(row.currency) || !Number.isSafeInteger(row.revenueMicros)) {
      throw new Error('Invalid provider daily report');
    }
    const days = byProvider[row.source];
    if (days.has(row.day)) throw new Error('Duplicate provider daily report');
    days.set(row.day, row);
  }
  const byStore = { 'OPPO App Market': new Map<string, number>(), Uptodown: new Map<string, number>() };
  for (const row of stores) {
    dateFromDay(row.day);
    if (!Object.prototype.hasOwnProperty.call(byStore, row.source) || !isCount(row.downloads)) throw new Error('Invalid marketplace report');
    const counts = byStore[row.source];
    if (counts.has(row.day)) throw new Error('Duplicate marketplace daily report');
    counts.set(row.day, row.downloads);
  }

  const buildRows = new Map<string, BuildDay>();
  for (const row of builds) {
    dateFromDay(row.day);
    if (!['website', 'oppo'].includes(row.channel) || !Number.isInteger(row.versionCode) ||
        row.versionCode < 1 || row.versionCode > 2_100_000_000 || !isCount(row.firstLaunches)) {
      throw new Error('Invalid build daily report');
    }
    const key = JSON.stringify([row.day, row.channel, row.versionCode]);
    if (buildRows.has(key)) throw new Error('Duplicate build daily report');
    buildRows.set(key, row);
  }
  const rewardRows = new Map<string, RewardDay>();
  for (const row of rewards) {
    dateFromDay(row.day);
    if (!['image', 'voice', 'podcast'].includes(row.feature) ||
        ![row.grants, row.consumedOperations, row.expiredWindows].every(isCount)) {
      throw new Error('Invalid reward daily report');
    }
    const key = JSON.stringify([row.day, row.feature]);
    if (rewardRows.has(key)) throw new Error('Duplicate reward daily report');
    rewardRows.set(key, row);
  }
  return {
    day,
    builds: Array.from(buildRows.values()).filter(row => row.day === day)
      .map(({ channel, versionCode, firstLaunches }) => ({ channel, versionCode, firstLaunches })),
    rewards: Array.from(rewardRows.values()).filter(row => row.day === day)
      .map(({ feature, grants, consumedOperations, expiredWindows }) => ({ feature, grants, consumedOperations, expiredWindows })),
    providers: Object.entries(byProvider).map(([source, days]) => {
      const current = days.get(day);
      return {
        source,
        nativeImpressions: current?.nativeImpressions ?? null,
        rewardedCompletions: current?.rewardedCompletions ?? null,
        fillRate: current?.requests ? current.filledRequests / current.requests : null,
        dayRevenue: revenueForDays(days, end, 1),
        weekRevenue: revenueForDays(days, end, (end.getUTCDay() + 6) % 7 + 1),
        monthRevenue: revenueForDays(days, end, end.getUTCDate()),
      };
    }),
    marketplaces: Object.entries(byStore).map(([source, days]) => ({ source, downloads: days.get(day) ?? null })),
  };
}
