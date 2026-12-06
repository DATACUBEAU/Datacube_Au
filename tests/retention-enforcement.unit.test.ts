import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import path from 'node:path';
import { requireRetentionLeaseDecision, RetentionLeaseUnavailableError } from '../src/lib/server/retention-lease';
import { collectAccountFiles, deleteOwnAccount, deletionBillingBlocked } from '../src/lib/server/account-deletion';
import type { SupabaseClient } from '@supabase/supabase-js';

let failed = 0;

function readRepoFile(...segments: string[]): string {
  return readFileSync(path.join(process.cwd(), ...segments), 'utf8');
}

async function run(name: string, fn: () => void | Promise<void>) {
  try {
    await fn();
    console.log(`PASS ${name}`);
  } catch (error: any) {
    failed += 1;
    console.error(`FAIL ${name}`);
    console.error(error?.stack || error);
  }
}

async function main() {
  await run('account deletion requires confirmed renewal cancellation', () => {
    assert.equal(deletionBillingBlocked(null), false);
    assert.equal(deletionBillingBlocked({status:'active'}), true);
    assert.equal(deletionBillingBlocked({status:'non_renewing',cancel_at_period_end:true,paystack_subscription_code:'test'}), true);
    assert.equal(deletionBillingBlocked({status:'non_renewing',cancel_at_period_end:true,paystack_subscription_code:'test',metadata:{gateway_cancel_mode:'remote_cancel'}}), false);
    assert.equal(deletionBillingBlocked({status:'expired'}), false);
  });

  await run('local expiry cannot authorize deletion of a renewing provider subscription', () => {
    const expired = { status: 'expired', paystack_subscription_code: 'fixture', cancel_at_period_end: true };
    assert.equal(deletionBillingBlocked(expired), true);
    assert.equal(deletionBillingBlocked({ ...expired, metadata: { gateway_cancel_mode: 'local_schedule' } }), true);

    const cancellation = { gateway_cancel_mode: 'remote_cancel', canceled_at: '2026-12-01T09:00:00Z' };
    assert.equal(deletionBillingBlocked({ ...expired, metadata: cancellation }), true);
    // subscription.disable is the provider's terminal canceled state.
    assert.equal(deletionBillingBlocked({ ...expired, status: 'canceled' }), false);
    const nonRenewing = { ...expired, status: 'non_renewing' };
    const resumed = { ...cancellation, resumed_at: '2026-12-01T10:00:00Z' };
    assert.equal(deletionBillingBlocked({ ...nonRenewing, metadata: resumed }), true);
    assert.equal(deletionBillingBlocked({ ...nonRenewing, metadata: { ...resumed, canceled_at: resumed.resumed_at } }), true);
    assert.equal(deletionBillingBlocked({ ...nonRenewing, metadata: { ...resumed, canceled_at: 'invalid' } }), true);
    assert.equal(deletionBillingBlocked({ ...nonRenewing, metadata: { ...resumed, canceled_at: '2026-12-02T08:00:00Z' } }), false);
  });

  await run('account storage enumeration traverses nested folders and pages', async () => {
    const paths = await collectAccountFiles(async (folder,offset) => {
      if (folder === 'owner' && offset === 0) return Array.from({length:100},(_,i)=>({name:'file'+i,id:String(i)}));
      if (folder === 'owner' && offset === 100) return [{name:'nested',id:null}];
      if (folder === 'owner/nested' && offset === 0) return [{name:'final.pdf',id:'file'}];
      return [];
    },'owner');
    assert.equal(paths.length,101);
    assert.equal(paths[100],'owner/nested/final.pdf');
    await assert.rejects(collectAccountFiles(async()=>{throw new Error('storage listing failed');},'owner'));
    await assert.rejects(collectAccountFiles(async()=>null as never,'owner'), /Invalid storage listing/);
    await assert.rejects(collectAccountFiles(async()=>[{name:'unknown'}],'owner'), /Unclassified storage entry/);
    await assert.rejects(collectAccountFiles(async()=>[{name:'duplicate',id:'a'},{name:'duplicate',id:'b'}],'owner'), /Duplicate storage entry/);
    await assert.rejects(collectAccountFiles(async()=>Array.from({length:100},(_,i)=>({name:'file'+i,id:String(i)})),'owner'), /Duplicate storage entry/);
  });

  await run('account deletion preflights every owner field and never deletes auth on cleanup failure', async () => {
    const operations: string[] = [];
    const client = {
      from(table: string) {
        return {
          select() { return {eq() { return {
            maybeSingle:async()=>({data:null,error:null}),
            limit:async()=>({data:[],error:null}),
            in:()=>({limit:async()=>({data:[],error:null})}),
            then:(resolve:(value:unknown)=>unknown)=>Promise.resolve(resolve({error:null,count:0})),
          }; }}; },
          delete() { return {eq:async()=>{operations.push(table);return {error:table==='au_sessions'?{code:'23503'}:null};}}; },
        };
      },
      storage:{listBuckets:async()=>({data:[],error:null})},
      auth:{admin:{
        signOut:async()=>{operations.push('signout');return {error:null};},
        deleteUser:async()=>{operations.push('auth-delete');return {error:null};},
      }},
    } as unknown as SupabaseClient;
    await assert.rejects(deleteOwnAccount(client,'00000000-0000-4000-8000-000000000001','fixture'),/row removal au_sessions\.user_id \(23503\)/);
    assert.ok(operations.includes('au_sessions'));
    assert.ok(!operations.includes('au_documents'));
    assert.ok(!operations.includes('auth-delete'));
    // Revocation is now required before the first destructive operation.
    assert.deepEqual(operations, ['signout', 'au_messages', 'au_sessions']);
  });

  await run('malformed preflight responses prevent all account deletion mutations', async () => {
    const userId = '00000000-0000-4000-8000-000000000001';
    for (const fault of ['subscription', 'transactions', 'buckets', 'duplicate-buckets', 'schema']) {
      const operations: string[] = [];
      const client = {
        from() {
          return {
            select() { return {eq() { return {
              maybeSingle:async()=>({data:fault === 'subscription' ? undefined : null,error:null}),
              limit:async()=>({data:fault === 'schema' ? null : [],error:null}),
              in:()=>({limit:async()=>({data:fault === 'transactions' ? null : [],error:null})}),
            }; }}; },
            delete() { operations.push('row-delete'); return {eq:async()=>({error:null})}; },
          };
        },
        storage:{
          listBuckets:async()=>({data:fault === 'buckets' ? [{}] :
            fault === 'duplicate-buckets' ? [{id:'documents'},{id:'documents'}] : [],error:null}),
          from:()=>({remove:async()=>{operations.push('storage-remove');return {error:null};}}),
        },
        auth:{admin:{
          signOut:async()=>{operations.push('signout');return {error:null};},
          deleteUser:async()=>{operations.push('auth-delete');return {error:null};},
        }},
      } as unknown as SupabaseClient;
      await assert.rejects(deleteOwnAccount(client,userId,'fixture'),
        /preflight|Turn off automatic renewal/);
      assert.deepEqual(operations, [], fault);
    }
  });

  await run('residual storage prevents final auth removal even after successful remove response', async () => {
    const operations: string[] = [];
    const userId = '00000000-0000-4000-8000-000000000001';
    const client = {
      from() {
        return {
          select() { return {eq() { return {
            maybeSingle:async()=>({data:null,error:null}),
            limit:async()=>({data:[],error:null}),
            in:()=>({limit:async()=>({data:[],error:null})}),
          }; }}; },
          delete() { return {eq:async()=>({error:null})}; },
        };
      },
      storage:{
        listBuckets:async()=>({data:[{id:'documents'}],error:null}),
        from:()=>({
          list:async(folder:string)=>({data:folder===userId?[{name:'residual.pdf',id:'fixture'}]:[],error:null}),
          remove:async()=>{operations.push('remove');return {error:null};},
        }),
      },
      auth:{admin:{
        signOut:async()=>{operations.push('signout');return {error:null};},
        deleteUser:async()=>{operations.push('auth-delete');return {error:null};},
      }},
    } as unknown as SupabaseClient;
    await assert.rejects(deleteOwnAccount(client,userId,'fixture'),/storage verification/);
    assert.deepEqual(operations,['signout','remove']);
  });

  await run('cron retention route is server-secret protected and supports aggregate dry-run', () => {
    const route = readRepoFile('src', 'app', 'api', 'cron', 'retention', 'route.ts');
    assert.match(route, /RETENTION_CRON_SECRET/);
    assert.match(route, /CRON_SECRET/);
    assert.match(route, /x-cron-secret/);
    assert.match(route, /authorization/);
    assert.match(route, /timingSafeEqual/);
    assert.match(route, /Cache-Control/);
    assert.match(route, /no-store/);
    assert.match(route, /dryRunParam/);
    assert.match(route, /documentsQueuedForDeletion/);
    assert.doesNotMatch(route, /fileName/);
    assert.doesNotMatch(route, /filePath/);
  });

  await run('retention production runtime migration creates required objects without deleting data', () => {
    const migration = readRepoFile(
      'supabase',
      'migrations',
      '20260730120000_retention_production_runtime.sql',
    );
    assert.match(migration, /CREATE TABLE IF NOT EXISTS public\.au_retention_runs/);
    assert.match(migration, /CREATE TABLE IF NOT EXISTS public\.au_retention_actions/);
    assert.match(migration, /CREATE TABLE IF NOT EXISTS public\.au_runtime_leases/);
    assert.match(migration, /CREATE TABLE IF NOT EXISTS public\.au_deletion_log/);
    assert.match(migration, /CREATE TABLE IF NOT EXISTS public\.au_user_activity/);
    assert.match(migration, /CREATE OR REPLACE FUNCTION public\.try_claim_retention_lease/);
    assert.match(migration, /CREATE OR REPLACE FUNCTION public\.release_retention_lease/);
    assert.match(migration, /retention_granted_at/);
    assert.match(migration, /retention_expires_at/);
    assert.match(migration, /retention_tier/);
    assert.match(migration, /retention_days/);
    assert.match(migration, /idx_au_documents_retention_deadline/);
    assert.match(migration, /idx_au_user_profiles_last_activity_at/);
    assert.match(migration, /idx_au_user_activity_last_active_at/);
    assert.match(migration, /ENABLE ROW LEVEL SECURITY/);
    assert.match(migration, /REVOKE ALL ON TABLE public\.au_retention_actions FROM anon, authenticated/);
    assert.match(migration, /REVOKE ALL ON TABLE public\.au_user_activity FROM anon, authenticated/);
    assert.match(migration, /GRANT EXECUTE ON FUNCTION public\.try_claim_retention_lease/);
    assert.match(migration, /REVOKE ALL ON FUNCTION public\.log_document_deletion\(\) FROM PUBLIC, anon, authenticated/);
    assert.match(migration, /REVOKE ALL ON FUNCTION public\.inherit_attachment_expiry_from_parent\(\) FROM PUBLIC, anon, authenticated/);
    assert.doesNotMatch(migration, /\bTRUNCATE\b/i);
    assert.doesNotMatch(migration, /\bDROP TABLE\b/i);
    assert.doesNotMatch(migration, /\bDELETE\s+FROM\s+public\.(?!au_runtime_leases\b)/i);
    assert.doesNotMatch(migration, /\bUPDATE\s+public\.au_documents\b/i);
  });

  await run('scheduled retention deletes documents only and does not schedule account deletion', () => {
    const retention = readRepoFile('src', 'lib', 'server', 'retention.ts');
    const runStart = retention.indexOf('export async function runRetentionCleanup');
    const deleteUserStart = retention.indexOf('export async function deleteUserAccountWithRetention');
    const runBody = retention.slice(runStart, deleteUserStart);
    assert.match(runBody, /processDocumentCandidate/);
    assert.doesNotMatch(runBody, /processUserDeletion\(/);
    assert.match(runBody, /processedUsers = 0/);
    assert.match(retention, /scheduledFullDeletionUsers:\s*0/);
  });

  await run('document cleanup is owner-bound across Postgres and Qdrant', () => {
    const retention = readRepoFile('src', 'lib', 'server', 'retention.ts');
    assert.match(retention, /deleteVectorsDirect\(candidate\.documentId, candidate\.ownerId\)/);
    assert.match(retention, /cleanupDocumentArtifacts\(supabase, candidate\.documentId, candidate\.ownerId\)/);
    assert.match(retention, /QDRANT_COLLECTION/);
    assert.match(retention, /key: 'document_id'/);
    assert.match(retention, /key, match: \{ value: ownerId \}/);
    assert.match(retention, /owner_filter_required/);
    assert.match(retention, /ownerColumns: \['owner_id', 'user_id'\]/);
    assert.match(retention, /ownerColumns: \['user_id', 'owner_id'\]/);
    assert.match(retention, /\.eq\('id', candidate\.documentId\)[\s\S]+\.or\(`owner_id\.eq\.\$\{candidate\.ownerId\},user_id\.eq\.\$\{candidate\.ownerId\}`\)/);
  });

  await run('cleanup removes source, generated artifacts, and vector references together', () => {
    const retention = readRepoFile('src', 'lib', 'server', 'retention.ts');
    assert.match(retention, /deleteStorageObject\(supabase, candidate\.row\)/);
    assert.match(retention, /cleanupDocumentArtifacts\(supabase, candidate\.documentId, candidate\.ownerId\)/);
    assert.match(retention, /deleteVectorsDirect\(candidate\.documentId, candidate\.ownerId\)/);
    assert.match(retention, /markDeletionLogsProcessed\(supabase, candidate\.documentId\)/);
    assert.match(retention, /isStorageMissingError/);
  });

  await run('retention action logging is best-effort and cleanup failures leave retry state', () => {
    const retention = readRepoFile('src', 'lib', 'server', 'retention.ts');
    assert.match(retention, /action-log-skipped/);
    assert.match(retention, /retention_actions_table_missing/);
    assert.match(retention, /artifact_cleanup_failed/);
    assert.match(retention, /vector_delete_failed/);
    assert.match(retention, /lastError: artifactError \|\| 'artifact_cleanup_failed'/);
    assert.match(retention, /lastError: message/);
    assert.match(retention, /lastError: deleteError\.message/);
  });

  await run('distributed lease errors and malformed responses fail closed', () => {
    assert.equal(requireRetentionLeaseDecision(true, null), true);
    assert.equal(requireRetentionLeaseDecision(false, null), false);
    for (const payload of [null, undefined, 'true', 1, { claimed: true }, { claimed: 'false' }, []]) {
      assert.throws(() => requireRetentionLeaseDecision(payload, null), RetentionLeaseUnavailableError);
    }
    for (const error of [{ code: '42883' }, { code: 'PGRST202' }, { code: '42501' }, new Error('network')]) {
      assert.throws(() => requireRetentionLeaseDecision(true, error), RetentionLeaseUnavailableError);
    }
  });

  await run('retired lease cannot authorize scheduled cleanup via a local fallback', () => {
    const retirement = readRepoFile('supabase', 'migrations', '20261115183703_retire_legacy_document_pipeline_local_first.sql');
    assert.match(retirement, /drop function if exists public\.try_claim_retention_lease\(text, text, integer\)/i);
    assert.match(retirement, /drop function if exists public\.release_retention_lease\(text, text\)/i);
    const retention = readRepoFile('src', 'lib', 'server', 'retention.ts');
    assert.doesNotMatch(retention, /claimLocalRetentionLease|releaseLocalRetentionLease|RETENTION_LOCAL_LEASE_TTL_MS/);
    const runBody = retention.slice(retention.indexOf('export async function runRetentionCleanup'), retention.indexOf('export async function deleteUserAccountWithRetention'));
    assert.match(runBody, /await claimLease\(supabase, workerId\)[\s\S]*await createRunRecord[\s\S]*await processDocumentCandidate/);
    for (const route of [
      readRepoFile('src', 'app', 'api', 'cron', 'retention', 'route.ts'),
      readRepoFile('src', 'app', 'api', 'admin', 'retention', 'route.ts'),
    ]) {
      assert.match(route, /error instanceof RetentionLeaseUnavailableError/);
      assert.match(route, /retention_lease_unavailable/);
      assert.match(route, /status: 503/);
    }
  });

  await run('authenticated activity is updated through a server-only route', () => {
    const client = readRepoFile('src', 'lib', 'supabase-client', 'client.ts');
    const route = readRepoFile('src', 'app', 'api', 'auth', 'activity', 'route.ts');
    assert.match(client, /safeFetch\('\/api\/auth\/activity'/);
    assert.doesNotMatch(client, /\/rest\/v1\/rpc\/record_user_activity/);
    assert.doesNotMatch(client, /\/rest\/v1\/au_user_activity\?/);
    assert.match(route, /requireUserFromRequest\(req\)/);
    assert.match(route, /createSupabaseAdminClient\(\)/);
    assert.doesNotMatch(route, /\.rpc\('record_user_activity'/);
    assert.match(route, /\.from\('au_user_activity'\)/);
    assert.match(route, /\.from\('au_user_profiles'\)/);
    assert.match(route, /user_id:\s*auth\.userId/);
    assert.doesNotMatch(route, /user_id:\s*body/);
    assert.match(route, /ACTIVITY_RPC_SIGNATURE_MISMATCH/);
    assert.match(route, /activity_update_degraded/);
    assert.match(route, /status:\s*202/);
    assert.match(route, /requestId/);
    assert.match(route, /Cache-Control/);
    assert.match(route, /no-store/);
  });

  await run('retired cloud document upload route fails closed without creating cloud document records', () => {
    const upload = readRepoFile('src', 'app', 'api', 'au', 'document-upload', 'route.ts');

    assert.match(upload, /DOCUMENTS_ARE_LOCAL/);
    assert.match(upload, /Cloud document upload and ingestion have been retired/);
    assert.match(upload, /status:\s*410/);
    assert.match(upload, /Cache-Control/);
    assert.match(upload, /no-store, private/);
    assert.match(upload, /export async function POST\(\)/);
    assert.match(upload, /export async function GET\(\)/);
    assert.doesNotMatch(upload, /createSupabaseAdminClient/);
    assert.doesNotMatch(upload, /\.from\(['"]au_documents['"]\)/);
    assert.doesNotMatch(upload, /\.storage\.from\(/);
  });

  if (failed > 0) {
    process.exit(1);
  }
}

void main();
