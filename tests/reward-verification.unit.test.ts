import assert from 'node:assert/strict';
import { generateKeyPairSync, sign } from 'node:crypto';
import { createAdMobKeyResolver } from '../src/lib/server/rewards/admob-keys';
import { createAdMobVerifier, verifyDashboardProbe } from '../src/lib/server/rewards/admob-verifier';
import { acceptReward, REWARD_WINDOW_MS, type RewardStore, type RewardGrant, type RewardIntent, type RewardFeature } from '../src/lib/server/rewards/reward-engine';
import { SyntheticRewardLedger } from '../src/lib/server/rewards/synthetic-window';

async function main() {
  const {privateKey, publicKey} = generateKeyPairSync('ec', {namedCurve:'prime256v1'});
  const pem = publicKey.export({type:'spki',format:'pem'}).toString();
  const now = 1795615000000;
  const intentId = 'reward_intent_fixture_001';
  const payload = 'ad_network=123&ad_unit=test-unit&custom_data=' + intentId +
    '&reward_amount=1&reward_item=image&timestamp=' + now + '&transaction_id=abcdef123';
  const signed = (query: string) => query + '&signature=' +
    sign('sha256', Buffer.from(query), privateKey).toString('base64url') + '&key_id=123';
  const verifier = createAdMobVerifier(async id => id === '123' ? pem : null, new Set(['test-unit']));
  const callback = signed(payload);
  const probe = signed('ad_unit=sample&custom_data=au_dashboard_probe_v2&transaction_id=sample');
  assert.equal(await verifyDashboardProbe(probe, async () => pem), true);
  assert.equal(await verifyDashboardProbe(callback, async () => pem), false);
  assert.equal(await verifyDashboardProbe(probe.replace('sample','modified'), async () => pem), false);
  assert.equal(await verifier.verify(probe), null);
  const spaced = signed(payload.replace('reward_item=image','reward_item=AU%20feature%20uses'));
  assert.deepEqual(await verifier.verify(spaced.replace(/%20/g,'+')), await verifier.verify(callback));
  const literal = signed(payload.replace('reward_item=image','reward_item=AU feature uses'));
  assert.deepEqual(await verifier.verify(literal.replace(/ /g,'%20')), await verifier.verify(callback));
  assert.equal(await verifier.verify(spaced.replace('feature','other')), null);
  assert.deepEqual(await verifier.verify(callback), {provider:'admob', intentId, transactionId:'abcdef123'});
  assert.equal(await verifier.verify(callback.replace('reward_amount=1','reward_amount=9')), null);
  assert.equal(await verifier.verify(callback.replace('key_id=123','key_id=999')), null);
  assert.equal(await verifier.verify(signed(payload.replace('test-unit','wrong-unit'))), null);
  assert.equal(await verifier.verify(signed(payload + '&custom_data=duplicate')), null);
  assert.equal(await verifier.verify(callback + '&extra=1'), null);

  // Only the provider's public key endpoint can be consulted. Concurrent requests
  // coalesce, unknown IDs cannot force repeated downloads, and expired keys fail closed.
  let clock = 0;
  let requests = 0;
  let available = true;
  let rotated = false;
  const lookup = createAdMobKeyResolver(async (url, options) => {
    requests++;
    assert.equal(url, 'https://www.gstatic.com/admob/reward/verifier-keys.json');
    assert.equal(options?.redirect, 'error');
    if (!available) return new Response(null, { status: 503 });
    return Response.json({ keys: [{ keyId: rotated ? 456 : 123, pem }] });
  }, () => clock);
  assert.deepEqual(await Promise.all([lookup('123'), lookup('123')]), [pem, pem]);
  assert.equal(await lookup('999'), null);
  assert.equal(requests, 1);
  clock += 60_000;
  rotated = true;
  assert.equal(await lookup('456'), pem);
  assert.equal(await lookup('123'), null);
  assert.equal(requests, 2);
  clock += 3_600_000;
  available = false;
  await assert.rejects(lookup('456'), /unavailable/);
  await assert.rejects(lookup('456'), /unavailable/);
  assert.equal(requests, 3);
  available = true;
  clock += 60_000;
  assert.equal(await lookup('456'), pem);

  const grants: RewardGrant[] = [];
  const store: RewardStore = {
    async findIntent(id) {
      return id === intentId ? {id, accountId:'test-account', provider:'admob', feature:'image', expiresAt:now+60000} : null;
    },
    async grantOnce(grant) {
      if (grants.some(g => g.intentId === grant.intentId || g.transactionId === grant.transactionId)) return 'duplicate';
      grants.push(grant);
      return 'granted';
    },
  };
  assert.equal(await acceptReward('admob',callback,{},store,now),'rejected');
  assert.equal(await acceptReward('admob',callback,{admob:verifier},store,now),'granted');
  assert.equal(await acceptReward('admob',callback,{admob:verifier},store,now),'duplicate');
  assert.equal(grants.length,1);
  assert.equal(grants[0].units,5);
  assert.equal(grants[0].policyVersion,2);
  assert.equal(grants[0].issuedAt,now);
  assert.equal(grants[0].expiresAt,now+REWARD_WINDOW_MS);
  assert.equal(grants[0].accountId,'test-account');
  assert.equal(await acceptReward('admob',callback,{admob:verifier},store,now+60001),'rejected');

  const malformedIntent = { id: intentId, accountId: 'test-account', provider: 'admob' as const,
    feature: 'image' as const, expiresAt: Number.NaN };
  const malformedStore: RewardStore = {
    findIntent: async () => malformedIntent,
    grantOnce: async () => assert.fail('Malformed intent must not reach persistence'),
  };
  assert.equal(await acceptReward('admob', callback, { admob: verifier }, malformedStore, now), 'rejected');
  assert.equal(await new SyntheticRewardLedger([malformedIntent]).grantOnce(grants[0], now), 'rejected');

  // No real provider traffic: deterministic fixtures go through the existing
  // verified-receipt service and the isolated in-memory window adapter.
  const features: RewardFeature[] = ['image','voice','podcast'];
  const intents: RewardIntent[] = features.map(feature => ({
    id: 'fixture-'+feature, accountId:'account-A', feature, provider:'admob',
    expiresAt:now+3*REWARD_WINDOW_MS,
  }));
  intents.push({...intents[0],id:'refill-image'}, {...intents[0],id:'second-image'}, {...intents[0],id:'third-image'},
    {...intents[0],id:'other-account',accountId:'account-B'});
  const ledger = new SyntheticRewardLedger(intents);
  const simulate = (id: string, time: number) => acceptReward('admob',id,{
    admob:{verify:async raw=>({provider:'admob',intentId:raw,transactionId:'tx-'+raw})},
  },ledger,time);
  const simultaneous = await Promise.all([simulate('fixture-image',now),simulate('fixture-image',now)]);
  assert.deepEqual(simultaneous.sort(),['duplicate','granted']);
  assert.equal(await simulate('fixture-voice',now+100),'granted');
  assert.equal(await simulate('fixture-podcast',now+200),'granted');
  assert.equal(await simulate('other-account',now+200),'granted');
  assert.equal(await simulate('second-image',now+200),'rejected');
  for (const feature of features) assert.equal(ledger.balance('account-A',feature,now+200),5);
  const time = now+300;
  assert.equal(ledger.reserve('account-A','image','op-1',time),'reserved');
  assert.equal(ledger.reserve('account-A','image','op-1',time),'already_reserved');
  assert.deepEqual(ledger.snapshot('account-A','image',time),{
    remaining:4,issuedAt:now,expiresAt:now+REWARD_WINDOW_MS,
  });
  assert.equal(ledger.balance('account-A','image',time),4);
  assert.equal(ledger.balance('account-B','image',time),5);
  assert.equal(ledger.finish('account-B','image','op-1',true,time),'rejected');
  assert.equal(ledger.finish('account-A','image','op-1',false,time),'released');
  assert.equal(ledger.finish('account-A','image','op-1',false,time),'released');
  assert.equal(ledger.balance('account-A','image',time),5);
  for(let i=0;i<5;i++){
    assert.equal(ledger.reserve('account-A','image','consume-'+i,time),'reserved');
    assert.equal(ledger.finish('account-A','image','consume-'+i,true,time),'committed');
    assert.equal(ledger.finish('account-A','image','consume-'+i,true,time),'committed');
  }
  assert.equal(ledger.reserve('account-A','image','sixth',time),'rejected');
  assert.equal(ledger.balance('account-A','voice',time),5);
  assert.equal(ledger.reserve('account-A','voice','rollback',time-1),'rejected');
  const after30 = now + 30*60*1000;
  assert.equal(await simulate('refill-image',after30),'granted');
  assert.deepEqual(ledger.snapshot('account-A','image',after30),{
    issuedAt:now,expiresAt:now+REWARD_WINDOW_MS,remaining:5
  });
  assert.equal(await simulate('refill-image',after30),'duplicate');
  assert.equal(ledger.balance('account-A','image',now+REWARD_WINDOW_MS),0);
  assert.equal(ledger.balance('account-A','voice',now+REWARD_WINDOW_MS),5);
  assert.equal(await simulate('second-image',now+REWARD_WINDOW_MS),'duplicate');
  assert.equal(await simulate('third-image',now+REWARD_WINDOW_MS),'granted');
  assert.equal(ledger.balance('account-A','image',now+REWARD_WINDOW_MS),5);
  assert.equal(ledger.reserve('account-A','image','consume-0',now+REWARD_WINDOW_MS),'committed');
  assert.equal(ledger.balance('account-A','image',now+REWARD_WINDOW_MS),5);
  assert.equal(ledger.balance('account-A','voice',now+REWARD_WINDOW_MS+100),0);
  assert.equal(ledger.balance('account-A','podcast',now+REWARD_WINDOW_MS+100),5);
  assert.equal(ledger.balance('account-A','podcast',now+REWARD_WINDOW_MS+200),0);

  // A reservation made just before expiry can settle afterwards, but a
  // failed operation must never refund units into a replacement window.
  const expiryIntents: RewardIntent[] = ['initial', 'replacement'].map(id => ({
    id, accountId:'expiry-account', feature:'image', provider:'admob',
    expiresAt:now+3*REWARD_WINDOW_MS,
  }));
  const expiryLedger = new SyntheticRewardLedger(expiryIntents);
  const fixtureVerifier = {admob:{verify:async (id: string) => ({
    provider:'admob' as const, intentId:id, transactionId:'expiry-tx-'+id,
  })}};
  const deadline = now+REWARD_WINDOW_MS;
  assert.equal(await acceptReward('admob','initial',fixtureVerifier,expiryLedger,now),'granted');
  assert.equal(expiryLedger.reserve('expiry-account','image','late-failure',deadline-1),'reserved');
  assert.equal(expiryLedger.reserve('expiry-account','image','late-success',deadline-1),'reserved');
  assert.equal(expiryLedger.balance('expiry-account','image',deadline-1),3);
  assert.equal(expiryLedger.reserve('expiry-account','image','at-deadline',deadline),'rejected');
  assert.equal(await acceptReward('admob','replacement',fixtureVerifier,expiryLedger,deadline),'granted');
  assert.equal(expiryLedger.finish('expiry-account','image','late-failure',false,deadline),'released');
  assert.equal(expiryLedger.finish('expiry-account','image','late-success',true,deadline),'committed');
  assert.equal(expiryLedger.finish('expiry-account','image','late-failure',false,deadline),'released');
  assert.equal(expiryLedger.reserve('expiry-account','image','late-failure',deadline),'released');
  assert.equal(expiryLedger.balance('expiry-account','image',deadline),5);
  assert.deepEqual(expiryLedger.snapshot('expiry-account','image',deadline), {
    remaining:5,issuedAt:deadline,expiresAt:deadline+REWARD_WINDOW_MS,
  });

}
main().catch(error => { console.error(error); process.exitCode = 1; });
