import { AU_LAUNCH_POLICY } from './local-launch-policy';

export type DistributionChannel = 'website' | 'oppo' | 'development';
type DistributionPolicy = {
  channel: DistributionChannel;
  provider: 'startio' | 'admob' | null;
  updateMode: 'direct' | 'store' | 'none';
  adsEnabled: false;
};

/** A caller's channel is untrusted routing context, never authorization.
 * Only exact single-value known channels are accepted. No user tracking. */
export function resolveDistributionPolicy(values: readonly string[]): DistributionPolicy {
  const requested = values.length === 1 ? values[0] : null;
  const channel = requested === 'website' || requested === 'oppo' ? requested : 'development';
  return {
    channel,
    provider: channel === 'website' ? 'startio' : channel === 'oppo' ? 'admob' : null,
    updateMode: channel === 'website' ? 'direct' : channel === 'oppo' ? 'store' : 'none',
    adsEnabled: AU_LAUNCH_POLICY.adsEnabled,
  };
}
