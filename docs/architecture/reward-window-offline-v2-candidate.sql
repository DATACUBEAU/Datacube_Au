-- Apply only after the disposable reward-window-v2-candidate.sql.
-- The server must authenticate the account and prove device ownership before calling claim_lease.
begin;

create table reward_v2_candidate.leases (
  intent_id text primary key references reward_v2_candidate.receipts(intent_id) on delete cascade,
  account_id uuid not null references auth.users(id) on delete cascade,
  device_id text not null check (device_id ~ '^[A-Za-z0-9_-]{16,128}$'),
  feature text not null check (feature in ('image','voice','podcast')),
  units integer not null check (units between 1 and 5),
  sequence bigint generated always as identity (maxvalue 9007199254740991) unique,
  issued_ms bigint not null check (issued_ms between 1 and 9007199254740991 - 7200000)
);
create index on reward_v2_candidate.leases(account_id);
alter table reward_v2_candidate.leases enable row level security;
revoke all on reward_v2_candidate.leases from public, anon, authenticated, service_role;
grant select, insert on reward_v2_candidate.leases to service_role;

-- The verified intent doubles as the offer challenge and the immutable lease ID.
-- A retry on the same device returns identical signing fields. Other devices cannot
-- receive a second allocation. Unused device units lapse with the original window.
create function reward_v2_candidate.claim_lease(p_account uuid, p_device text, p_feature text, p_intent text)
returns jsonb language plpgsql security invoker set search_path = '' as $$
declare
  win reward_v2_candidate.windows%rowtype;
  lease reward_v2_candidate.leases%rowtype;
  observed timestamptz;
begin
  if p_account is null or p_device is null or p_device !~ '^[A-Za-z0-9_-]{16,128}$'
     or p_feature is null or p_feature not in ('image','voice','podcast') or p_intent is null then
    return null;
  end if;
  perform reward_v2_candidate.lock_scope(p_account, p_feature);
  observed := clock_timestamp();
  select * into win from reward_v2_candidate.windows
    where account_id = p_account and feature = p_feature and intent_id = p_intent
      and issued_at <= observed and observed < issued_at + interval '2 hours';
  if not found then return null; end if;

  select * into lease from reward_v2_candidate.leases where intent_id = win.intent_id;
  if found then
    if lease.device_id <> p_device then return null; end if;
  else
    if win.remaining = 0 then return null; end if;
    insert into reward_v2_candidate.leases(intent_id, account_id, device_id, feature, units, issued_ms)
      values (win.intent_id, win.account_id, p_device, win.feature, win.remaining,
              (extract(epoch from win.issued_at) * 1000)::bigint)
      returning * into lease;
    update reward_v2_candidate.windows set remaining = 0 where intent_id = win.intent_id;
  end if;

  return jsonb_build_object('id', lease.intent_id, 'accountId', lease.account_id, 'deviceId', lease.device_id,
    'feature', lease.feature, 'units', lease.units, 'sequence', lease.sequence,
    'issuedAt', lease.issued_ms, 'expiresAt', lease.issued_ms + 7200000);
end;
$$;

revoke all on function reward_v2_candidate.claim_lease(uuid,text,text,text) from public, anon, authenticated;
grant execute on function reward_v2_candidate.claim_lease(uuid,text,text,text) to service_role;
commit;
