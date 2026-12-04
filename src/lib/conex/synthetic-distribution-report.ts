import type { DistributionChannel } from '../billing/distribution-policy';

type ReportedSource = 'oppo' | 'uptodown' | 'other' | 'unknown';
type Feature = 'image' | 'voice' | 'podcast';
type RewardMetric = 'verified' | 'granted' | 'expired' | 'committed';
type FixtureEvent = {
  mode: 'synthetic';
  eventId: string;
  consent: boolean;
  channel: DistributionChannel;
  reportedSource: ReportedSource;
  versionCode: number;
} & ({ metric: 'first_launch'; feature?: never } | { metric: RewardMetric; feature: Feature });

type Group = {
  channel: DistributionChannel;
  reportedSource: ReportedSource;
  versionCode: number;
  firstLaunchEvents: number;
  rewardEvents: Record<Feature, Record<RewardMetric, number>>;
};
const allowed = new Set(['mode','eventId','consent','channel','reportedSource','versionCode','metric','feature']);
const channels = new Set(['website','oppo','development']);
const sources = new Set(['oppo','uptodown','other','unknown']);
const features = new Set(['image','voice','podcast']);
const rewards = new Set(['verified','granted','expired','committed']);

function parse(raw: unknown): FixtureEvent {
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) throw new Error('Invalid synthetic event');
  const row = raw as Record<string, unknown>;
  if (Object.keys(row).some(k => !allowed.has(k)) ||
      row.mode !== 'synthetic' || typeof row.eventId !== 'string' || !/^fixture-[0-9]{1,12}$/.test(row.eventId) ||
      typeof row.consent !== 'boolean' || typeof row.channel !== 'string' || !channels.has(row.channel) ||
      typeof row.reportedSource !== 'string' || !sources.has(row.reportedSource) ||
      typeof row.versionCode !== 'number' || !Number.isInteger(row.versionCode) ||
      row.versionCode < 1 || row.versionCode > 2_100_000_000 ||
      (row.metric === 'first_launch' ? 'feature' in row :
        typeof row.metric !== 'string' || !rewards.has(row.metric) ||
        typeof row.feature !== 'string' || !features.has(row.feature)))
    throw new Error('Invalid synthetic event');
  return row as FixtureEvent;
}
function emptyRewardCounts(): Record<RewardMetric, number> {
  return {verified:0,granted:0,expired:0,committed:0};
}

/** Pure fixture report only: no account/device identifiers, telemetry, IO,
 * database, provider requests, real download data or production caller.
 * Event counts are not unique people, installations, revenue or verified grants.
 * A conflicting replay fails the whole fixture rather than counting twice. */
export function buildSyntheticDistributionReport(input: readonly unknown[]): {
  mode: 'synthetic';
  storeDownloads: null;
  groups: Group[];
  duplicateEvents: number;
  excludedByConsent: number;
} {
  if (input.length > 4096) throw new Error('Synthetic fixture exceeds limit');
  const groups = new Map<string, Group>();
  const seen = new Map<string,string>();
  let duplicateEvents = 0;
  let excludedByConsent = 0;
  for (const raw of input) {
    const event = parse(raw);
    // Canonical tuple: property order cannot affect replay detection.
    const tuple = JSON.stringify([event.consent,event.channel,event.reportedSource,event.versionCode,event.metric,event.feature ?? null]);
    const prior = seen.get(event.eventId);
    if (prior !== undefined) {
      if (prior !== tuple) throw new Error('Conflicting synthetic event replay');
      duplicateEvents++;
      continue;
    }
    seen.set(event.eventId,tuple);
    if (!event.consent) { excludedByConsent++; continue; }
    const key = JSON.stringify([event.channel,event.reportedSource,event.versionCode]);
    let group = groups.get(key);
    if (!group) {
      group = {
        channel:event.channel,reportedSource:event.reportedSource,versionCode:event.versionCode,firstLaunchEvents:0,
        rewardEvents:{image:emptyRewardCounts(),voice:emptyRewardCounts(),podcast:emptyRewardCounts()},
      };
      groups.set(key,group);
    }
    if (event.metric === 'first_launch') group.firstLaunchEvents++;
    else group.rewardEvents[event.feature][event.metric]++;
  }
  return {mode:'synthetic',storeDownloads:null,groups:[...groups.values()].sort((a,b) =>
    a.channel.localeCompare(b.channel) || a.reportedSource.localeCompare(b.reportedSource) || a.versionCode-b.versionCode),
    duplicateEvents,excludedByConsent};
}
