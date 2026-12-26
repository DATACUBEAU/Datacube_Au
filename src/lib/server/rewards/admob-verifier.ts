import { createPublicKey, verify } from 'node:crypto';
import { createAdMobKeyResolver } from './admob-keys';
import type { RewardVerifier, VerifiedReceipt } from './reward-engine';

/** Verify the original signed callback before trusting any fields.
 * The injected key resolver must use Google's official key service and cache
 * its keys for at most 24 hours. Never accept keys supplied by a callback.
 * The rewards endpoint supplies the configured unit allowlist.
 */
export function createAdMobVerifier(
  resolveKey: ((keyId: string) => Promise<string | null>) | undefined,
  allowedAdUnits: ReadonlySet<string>,
): RewardVerifier {
  const lookupKey = resolveKey ?? createAdMobKeyResolver();
  return {
    async verify(rawCallback: string): Promise<VerifiedReceipt | null> {
      if (!allowedAdUnits.size) return null;
      const params = await signedFields(rawCallback, lookupKey);
      if (!params) return null;
      const unit = params.get('ad_unit');
      const intentId = params.get('custom_data');
      const transactionId = params.get('transaction_id');
      const timestamp = params.get('timestamp');
      if (!unit || !allowedAdUnits.has(unit) ||
          !intentId || !/^[A-Za-z0-9_-]{16,128}$/.test(intentId) ||
          !transactionId || !/^[A-Fa-f0-9]{1,128}$/.test(transactionId) ||
          !timestamp || !/^[0-9]{10,17}$/.test(timestamp)) return null;
      return { provider: 'admob', intentId, transactionId };
    },
  };
}

// Dashboard fixtures may carry synthetic ad unit and transaction fields.
// This check only proves delivery and can never produce a creditable receipt.
export async function verifyDashboardProbe(
  raw: string, lookupKey: (id: string) => Promise<string | null>,
): Promise<boolean> {
  // Distinguish provider test failures without collecting callback parameters.
  const params = await signedFields(raw, lookupKey, true);
  return params?.get('custom_data') === 'au_dashboard_probe_v2';
}

async function signedFields(rawCallback: string, lookupKey: (id: string) => Promise<string | null>, diagnostic = false) {
  if (rawCallback.length > 8192) return null;
  // Accept a raw query string (without ?). Never reserialize or reorder it.
  const match = /^(.*)&signature=([A-Za-z0-9_-]+(?:=|%3[Dd]){0,2})&key_id=([0-9]{1,20})$/.exec(rawCallback);
  if (!match || !match[1]) {
    if (diagnostic) console.warn('reward probe: malformed signature envelope');
    return null;
  }
  const [, signed, signature, keyId] = match;
  const params = new URLSearchParams(signed);
  const seen = new Set<string>();
  for (const name of params.keys()) {
    if (seen.has(name) || name === 'signature' || name === 'key_id') return null;
    seen.add(name);
  }
  const pem = await lookupKey(keyId);
  if (!pem) {
    if (diagnostic) console.warn('reward probe: unknown signing key');
    return null;
  }
  try {
    const key = createPublicKey(pem);
    if (key.asymmetricKeyType !== 'ec' || key.asymmetricKeyDetails?.namedCurve !== 'prime256v1') return null;
    const bytes = Buffer.from(decodeURIComponent(signature), 'base64url');
    const valid = (input: string) => verify('sha256', Buffer.from(input, 'utf8'), key, bytes);
    if (!valid(signed)) {
      // Some URL serializers normalize spaces in the human-readable item name.
      // Only restore that field's equivalent encoding. Never change grant identifiers.
      const item = /(^|&)reward_item=([^&]*)/;
      const restored = ['%20', '+', ' '].some(space => {
        const candidate = signed.replace(item, field => field.replace(/%20|\+/g, space));
        return candidate !== signed && valid(candidate);
      });
      if (!restored) {
        if (diagnostic) {
          const known = new Set(['ad_network','ad_unit','custom_data','reward_amount','reward_item','timestamp','transaction_id','user_id']);
          const shape = signed.split('&').map(field => {
            const name = field.split('=')[0];
            return known.has(name) ? name + (field.includes('%') ? '(escaped)' : field.includes('+') ? '(plus)' : '') : 'other';
          });
          console.warn('reward probe: invalid signature', shape.join(','));
        }
        return null;
      }
    }
  } catch {
    return null;
  }
  return params;
}
