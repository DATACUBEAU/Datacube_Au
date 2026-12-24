import { test } from 'node:test';
import assert from 'node:assert/strict';
import { collectAccountFiles, deleteOwnAccount, deletionBillingBlocked } from '../src/lib/server/account-deletion.ts';

const id = 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa';

test('billing state must show that renewals are safely stopped', () => {
  assert.equal(deletionBillingBlocked(null), false);
  for (const status of ['active', 'trialing', 'past_due', 'unknown', null]) {
    assert.equal(deletionBillingBlocked({ status }), true);
  }
  assert.equal(deletionBillingBlocked({ status: 'cancelled' }), false);
  assert.equal(deletionBillingBlocked({ status: 'expired', paystack_subscription_code: 'remote' }), true);
  const row = { status: 'non_renewing', cancel_at_period_end: true, paystack_subscription_code: 'remote',
    metadata: { gateway_cancel_mode: 'remote_cancel', resumed_at: '2026-12-02', canceled_at: '2026-12-01' } };
  assert.equal(deletionBillingBlocked(row), true);
  row.metadata.canceled_at = '2026-12-03';
  assert.equal(deletionBillingBlocked(row), false);
});

test('walk nested storage and all pages without accepting ambiguous paths', async () => {
  const files = Array.from({ length: 100 }, (_, index) => ({ name: String(index), id: 'file' }));
  const paths = await collectAccountFiles(async (folder, offset) =>
    folder !== id ? [{ name: 'leaf', id: 'file' }] : offset ? [{ name: 'sub', id: null }] : files, id);
  assert.equal(paths.length, 101);
  assert.equal(paths.at(-1), id + '/sub/leaf');
  await assert.rejects(collectAccountFiles(async () => files, id), /Duplicate/);
  await assert.rejects(collectAccountFiles(async () => [{ name: '../other', id: 'file' }], id), /Unexpected/);
  await assert.rejects(collectAccountFiles(async () => [{ name: 'unknown' }], id), /Unclassified/);
});

// An in-memory implementation of just the queries used by deleteOwnAccount.
// No client library, environment credentials or network operations.
function fixture(fault) {
  let checks = 0;
  let file = true;
  const events = [];
  const errorAt = label => label === fault ? { code: 'failed' } : null;
  const client = {
    from(table) {
      const filters = {};
      let selecting = true, subscription = false, crossOwner = false, guarded = false;
      return {
        select() { return this; },
        limit() { return this; },
        in() { return this; },
        eq(key, value) { filters[key] = value; return this; },
        neq(key, value) { assert.equal(value, id); crossOwner = true; return this; },
        or(query) { assert.ok(query.endsWith('.eq.' + id)); guarded = true; return this; },
        maybeSingle() { subscription = true; return this; },
        delete() { selecting = false; return this; },
        then(resolve) {
          assert.equal(filters.user_id ?? filters.owner_id ?? filters.approved_user_id, id);
          if (table === 'feature_flags') assert.equal(filters.scope, 'user');
          if (!selecting) {
            if (table === 'au_sessions') assert.equal(guarded, true);
            events.push('remove ' + table);
            return resolve({ error: errorAt('remove ' + table) });
          }
          let data = fault === 'residual row' && table === 'au_feedback' && events.length ? [{}] : [];
          if (subscription) data = fault === 'renewing' ? { status: 'active' } : null;
          if (table === 'billing_transactions' && ++checks === 2 && fault === 'payment') data = [{}];
          if (crossOwner && fault === 'mixed') data = [{}];
          return resolve({ data, error: errorAt('read ' + table) });
        }
      };
    },
    storage: {
      async listBuckets() { return { data: [{ id: 'documents' }, { id: 'other' }] }; },
      from(bucket) {
        assert.equal(bucket, 'documents');
        return {
          async list(path) {
            assert.ok([id, 'uploads/' + id].includes(path));
            return { data: file && path === id ? [{ name: 'text', id: 'one' }] : [] };
          },
          async remove(paths) {
            assert.deepEqual(paths, [id + '/text']);
            events.push('storage');
            if (fault !== 'residual') file = false;
            return { error: errorAt('storage') };
          }
        };
      }
    },
    auth: { admin: {
      async signOut(token, scope) {
        assert.equal(scope, 'global');
        assert.equal(token, 'local-fixture');
        events.push('sign out');
        return { error: errorAt('sign out') };
      },
      async deleteUser(subject) {
        assert.equal(subject, id);
        events.push('auth');
        return { error: errorAt('auth') };
      }
    } }
  };
  return { events, run: () => deleteOwnAccount(client, id, 'local-fixture') };
}

for (const fault of ['renewing', 'payment', 'mixed', 'read au_feedback']) {
  test('preflight leaves data intact for ' + fault, async () => {
    const { run, events } = fixture(fault);
    await assert.rejects(run());
    assert.deepEqual(events, []);
  });
}
for (const fault of ['sign out', 'storage', 'remove au_messages', 'residual', 'residual row', 'auth']) {
  test('never report success after failure at ' + fault, async () => {
    const { run, events } = fixture(fault);
    await assert.rejects(run(), /Account deletion failed/);
    if (fault !== 'auth') assert.ok(!events.includes('auth'));
    if (!fault.startsWith('residual')) assert.equal(events.at(-1), fault);
  });
}
test('lock refresh first, preserve transactions and remove auth last', async () => {
  const { run, events } = fixture();
  await run();
  assert.deepEqual(events.slice(0, 2), ['sign out', 'storage']);
  assert.ok(events.includes('remove au_user_profiles'));
  assert.ok(!events.includes('remove billing_transactions'));
  assert.equal(events.at(-1), 'auth');
});
