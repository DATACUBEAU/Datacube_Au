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
