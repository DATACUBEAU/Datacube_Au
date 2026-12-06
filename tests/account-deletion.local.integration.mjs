import assert from 'node:assert/strict';
import { randomUUID, randomBytes } from 'node:crypto';
import { createClient } from '@supabase/supabase-js';
import { createRequire } from 'node:module';

const url = new URL(process.env.DATACUBE_TEST_SUPABASE_URL || '');
assert.equal(url.origin, 'http://127.0.0.1:54321', 'Only the disposable CI Supabase stack is allowed');
assert.equal(url.href, url.origin + '/');
assert.ok(process.env.DATACUBE_TEST_SUPABASE_PUBLIC_KEY && process.env.DATACUBE_TEST_SUPABASE_SERVICE_KEY);
const { deleteOwnAccount } = createRequire(import.meta.url)('../.tmp-account-deletion/account-deletion.js');
const options = { auth: { persistSession: false, autoRefreshToken: false, detectSessionInUrl: false } };
const admin = createClient(url.origin, process.env.DATACUBE_TEST_SUPABASE_SERVICE_KEY, options);
const browser = () => createClient(url.origin, process.env.DATACUBE_TEST_SUPABASE_PUBLIC_KEY, options);
const accounts = [];
const bucketName = 'documents';
const files = [];
let createdBucket = false;

function check(result, label) {
  if (result.error) throw new Error(label + ': ' + (result.error.code || result.error.status || 'unknown') + ' ' + (result.error.message || 'empty error body'));
  return result.data;
}
async function fixture() {
  const email = 'deletion-' + randomUUID() + '@example.com';
  const password = randomBytes(24).toString('base64url');
  const { user } = check(await admin.auth.admin.createUser({ email, password, email_confirm: true }), 'create local fixture');
  assert.ok(user?.id);
  accounts.push(user.id);
  const client = browser();
  const { session } = check(await client.auth.signInWithPassword({ email, password }), 'sign in fixture');
  assert.ok(session?.access_token);
  check(await admin.from('au_user_profiles').upsert({ user_id: user.id, tier: 'free' }), 'seed profile');
  return { id: user.id, client, session };
}

try {
  console.log('Account deletion fixture: creating local accounts');
  const a = await fixture();
  const b = await fixture();
  const buckets = check(await admin.storage.listBuckets(), 'list local buckets');
  if (!buckets.some(bucket => bucket.id === bucketName)) {
    check(await admin.storage.createBucket(bucketName, { public: false }), 'create fixture bucket');
    createdBucket = true;
  }
  const storage = admin.storage.from(bucketName);
  for (const id of [a.id, b.id]) {
    for (const name of [id + '/direct/nested.txt', 'uploads/' + id + '/legacy.txt']) {
      files.push(name);
      check(await storage.upload(name, new Blob(['local fixture only'], { type: 'text/plain' })), 'upload fixture');
    }
  }
  const retired = await admin.from('au_documents').select('id').limit(1);
  assert.equal(retired.error?.code, '42501', 'Retired document shell must remain inaccessible');
  // Wait only for the disposable PostgREST schema reload, then require all legacy
  // fields to be accessible. Do not ignore permission or ownership errors.
  for (let attempt = 0; attempt < 20; attempt++) {
    const result = await admin.from('au_feedback').select('user_id').limit(1);
    if (!result.error) break;
    if (result.error.code !== 'PGRST205' || attempt === 19) check(result, 'legacy schema reload');
    await new Promise(resolve => setTimeout(resolve, 500));
  }
  for (const id of [a.id, b.id]) {
    check(await admin.from('au_feedback').insert({user_id:id, section:'local-test', rating:'positive', comment:'fixture'}), 'seed legacy feedback');
    check(await admin.from('au_debug_logs').insert({user_id:id, source:'local-test', message:'fixture'}), 'seed legacy debug');
    check(await admin.from('au_rate_limits').insert({key:'deletion-fixture-'+id, owner_id:id, endpoint:'fixture', window_start:new Date().toISOString(), window_seconds:60, expires_at:new Date(Date.now()+60000).toISOString()}), 'seed legacy rate limit');
  }
  console.log('Account deletion fixture: local subscription expiry must preserve the account');
  check(await admin.from('billing_subscriptions').upsert({
    user_id: a.id, plan_key: 'pro_monthly', status: 'expired', cancel_at_period_end: true,
    paystack_subscription_code: 'fixture-' + a.id,
  }, { onConflict: 'user_id' }), 'seed locally expired subscription');
  await assert.rejects(deleteOwnAccount(admin, a.id, a.session.access_token), { code: 'billing_cancellation_required' });
  const currentSession = check(await a.client.auth.refreshSession(), 'refresh after blocked deletion').session;
  assert.equal(currentSession.user.id, a.id);
  check(await admin.from('billing_subscriptions').update({ status: 'canceled' }).eq('user_id', a.id), 'record fixture cancellation');
  console.log('Account deletion fixture: failed revocation must leave data intact');
  await assert.rejects(deleteOwnAccount(admin, a.id, 'invalid-local-test-token'), /global session revocation/);
  assert.equal(check(await admin.from('au_user_profiles').select('user_id').eq('user_id', a.id), 'profile after failed revocation').length, 1);
  for (const name of files.filter(name => name.includes(a.id))) {
    assert.equal(await check(await storage.download(name), 'storage after failed revocation').text(), 'local fixture only');
  }
  for (const [table,column] of [['au_feedback','user_id'],['au_debug_logs','user_id'],['au_rate_limits','owner_id']]) {
    assert.equal(check(await admin.from(table).select(column).eq(column,a.id), 'retained after failed revocation '+table).length,1);
  }
  console.log('Account deletion fixture: invoking guarded deletion');
  await deleteOwnAccount(admin, a.id, currentSession.access_token);
  console.log('Account deletion fixture: verifying isolation');
  const deleted = await admin.auth.admin.getUserById(a.id);
  assert.ok(deleted.error && !deleted.data?.user, 'Deleted auth fixture must no longer exist');
  const refresh = await a.client.auth.refreshSession();
  assert.ok(refresh.error && !refresh.data.session, 'Deleted fixture cannot refresh');
  const other = check(await admin.auth.admin.getUserById(b.id), 'get other user');
  assert.equal(other.user.id, b.id);
  const otherRefresh = check(await b.client.auth.refreshSession(), 'refresh other user');
  assert.equal(otherRefresh.user.id, b.id);
  const removed = check(await admin.from('au_user_profiles').select('user_id').eq('user_id', a.id), 'deleted profile lookup');
  assert.equal(removed.length, 0);
  const retained = check(await admin.from('au_user_profiles').select('user_id').eq('user_id', b.id), 'other profile lookup');
  assert.equal(retained.length, 1);
  for (const folder of [a.id + '/direct', 'uploads/' + a.id]) {
    assert.equal(check(await storage.list(folder), 'deleted storage listing').length, 0);
  }
  for (const name of files.filter(name => name.includes(b.id))) {
    assert.equal(await check(await storage.download(name), 'other storage file').text(), 'local fixture only');
  }
  for (const [table,column] of [['au_feedback','user_id'],['au_debug_logs','user_id'],['au_rate_limits','owner_id']]) {
    assert.equal(check(await admin.from(table).select(column).eq(column,a.id), 'deleted '+table).length,0);
    assert.equal(check(await admin.from(table).select(column).eq(column,b.id), 'retained '+table).length,1);
  }
  console.log('PASS account deletion, auth refresh revocation, both storage layouts and other-account isolation');
} finally {
  // Local fixture only. Never delete any unrelated records or storage paths.
  if (files.length) await admin.storage.from(bucketName).remove(files);
  for (const id of accounts) {
    await admin.from('au_feedback').delete().eq('user_id',id);
    await admin.from('au_debug_logs').delete().eq('user_id',id);
    await admin.from('au_rate_limits').delete().eq('owner_id',id);
    await admin.auth.admin.deleteUser(id);
  }
  if (createdBucket) await admin.storage.deleteBucket(bucketName);
}
