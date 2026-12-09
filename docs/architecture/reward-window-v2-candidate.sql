-- Disposable PostgreSQL acceptance candidate. No live endpoint calls these functions.
-- The companion reward-window-offline-v2-candidate.sql transfers this same budget to a device.
-- V1 reward amounts and signed leases remain independent of this five-operation policy.
begin;

create schema reward_v2_candidate;
revoke all on schema reward_v2_candidate from public, anon, authenticated;
grant usage on schema reward_v2_candidate to service_role;

create table reward_v2_candidate.intents (
  id text primary key check (id ~ '^[A-Za-z0-9_-]{16,128}$'),
  account_id uuid not null references auth.users(id) on delete cascade,
  feature text not null check (feature in ('image', 'voice', 'podcast')),
  provider text not null check (provider in ('admob', 'startio')),
  created_at timestamptz not null default clock_timestamp(),
  expires_at timestamptz not null check (isfinite(expires_at) and expires_at > created_at)
);
create index on reward_v2_candidate.intents(account_id);

-- Keep the receipt even when an active window prevents the verified completion from granting.
create table reward_v2_candidate.receipts (
  intent_id text primary key references reward_v2_candidate.intents(id) on delete cascade,
  provider text not null check (provider in ('admob', 'startio')),
  transaction_id text not null check (length(transaction_id) between 1 and 256),
  granted boolean not null default false,
  unique(provider, transaction_id)
);

create table reward_v2_candidate.windows (
  account_id uuid not null references auth.users(id) on delete cascade,
  feature text not null check (feature in ('image', 'voice', 'podcast')),
  intent_id text not null unique references reward_v2_candidate.receipts(intent_id) on delete cascade,
  issued_at timestamptz not null check (isfinite(issued_at)),
  remaining integer not null check (remaining between 0 and 5),
  primary key(account_id, feature)
);

-- Operations retain the grant they originally reserved, including after its window is replaced.
create table reward_v2_candidate.operations (
  account_id uuid not null references auth.users(id) on delete cascade,
  feature text not null check (feature in ('image', 'voice', 'podcast')),
  operation_id text not null check (operation_id ~ '^[A-Za-z0-9_-]{16,128}$'),
  intent_id text not null references reward_v2_candidate.receipts(intent_id) on delete cascade,
  status text not null check (status in ('reserved', 'released', 'committed')),
  primary key(account_id, feature, operation_id)
);
create index on reward_v2_candidate.operations(intent_id);

alter table reward_v2_candidate.intents enable row level security;
alter table reward_v2_candidate.receipts enable row level security;
alter table reward_v2_candidate.windows enable row level security;
alter table reward_v2_candidate.operations enable row level security;

-- All mutations take the same transaction lock, including the first grant before a
-- window row exists. A hash collision can only serialize two independent scopes.
create function reward_v2_candidate.lock_scope(p_account uuid, p_feature text)
returns void language sql strict security invoker set search_path = '' as $$
  select pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(p_account::text || ':' || p_feature, 0))
$$;

-- The trusted caller verifies the provider signature first. Ownership, units,
-- feature and issuance time are all derived independently of the callback's claims.
create function reward_v2_candidate.grant_verified(p_intent text, p_provider text, p_transaction text)
returns text language plpgsql security invoker set search_path = '' as $$
declare
  intent reward_v2_candidate.intents%rowtype;
  issued timestamptz;
begin
  if p_transaction is null or length(p_transaction) not between 1 and 256 then
    return 'rejected';
  end if;
  select * into intent from reward_v2_candidate.intents
    where id = p_intent and provider = p_provider;
  if not found then return 'rejected'; end if;

  insert into reward_v2_candidate.receipts(intent_id, provider, transaction_id)
    values (intent.id, intent.provider, p_transaction) on conflict do nothing;
  if not found then return 'duplicate'; end if;

  perform reward_v2_candidate.lock_scope(intent.account_id, intent.feature);
  issued := clock_timestamp();
  if issued < intent.created_at or issued >= intent.expires_at then return 'rejected'; end if;
  insert into reward_v2_candidate.windows as w(account_id, feature, intent_id, issued_at, remaining)
    values (intent.account_id, intent.feature, intent.id, date_trunc('milliseconds', issued), 5)
    on conflict(account_id, feature) do update
      set intent_id = excluded.intent_id, issued_at = excluded.issued_at, remaining = excluded.remaining
      where excluded.issued_at >= w.issued_at + interval '2 hours';
  if not found then return 'rejected'; end if;
  update reward_v2_candidate.receipts set granted = true where intent_id = intent.id;
  return 'granted';
end;
$$;

create function reward_v2_candidate.balance(p_account uuid, p_feature text)
returns integer language sql security invoker set search_path = '' as $$
  select coalesce((
    select remaining from reward_v2_candidate.windows
    where account_id = p_account and feature = p_feature and issued_at <= statement_timestamp()
      and statement_timestamp() < issued_at + interval '2 hours'
  ), 0)
$$;

create function reward_v2_candidate.reserve(p_account uuid, p_feature text, p_operation text)
returns text language plpgsql security invoker set search_path = '' as $$
declare
  prior text;
  original_grant text;
  observed timestamptz;
begin
  if p_operation is null or p_operation !~ '^[A-Za-z0-9_-]{16,128}$' then return 'rejected'; end if;
  perform reward_v2_candidate.lock_scope(p_account, p_feature);
  select status into prior from reward_v2_candidate.operations
    where account_id = p_account and feature = p_feature and operation_id = p_operation;
  if found then return case when prior = 'reserved' then 'already_reserved' else prior end; end if;
  observed := clock_timestamp();
  update reward_v2_candidate.windows set remaining = remaining - 1
    where account_id = p_account and feature = p_feature and remaining > 0
      and issued_at <= observed and observed < issued_at + interval '2 hours'
    returning intent_id into original_grant;
  if not found then return 'rejected'; end if;
  insert into reward_v2_candidate.operations(account_id, feature, operation_id, intent_id, status)
    values (p_account, p_feature, p_operation, original_grant, 'reserved');
  return 'reserved';
end;
$$;

create function reward_v2_candidate.finish(p_account uuid, p_feature text, p_operation text, p_success boolean)
returns text language plpgsql security invoker set search_path = '' as $$
declare
  op reward_v2_candidate.operations%rowtype;
  final_status text;
  observed timestamptz;
begin
  if p_success is null then return 'rejected'; end if;
  perform reward_v2_candidate.lock_scope(p_account, p_feature);
  select * into op from reward_v2_candidate.operations
    where account_id = p_account and feature = p_feature and operation_id = p_operation;
  if not found then return 'rejected'; end if;
  if op.status <> 'reserved' then return op.status; end if;
  final_status := case when p_success then 'committed' else 'released' end;
  update reward_v2_candidate.operations set status = final_status
    where account_id = p_account and feature = p_feature and operation_id = p_operation;
  if not p_success then
    observed := clock_timestamp();
    update reward_v2_candidate.windows set remaining = remaining + 1
      where account_id = p_account and feature = p_feature and intent_id = op.intent_id
        and issued_at <= observed and observed < issued_at + interval '2 hours';
  end if;
  return final_status;
end;
$$;

revoke all on all tables in schema reward_v2_candidate from public, anon, authenticated;
revoke all on all functions in schema reward_v2_candidate from public, anon, authenticated;
grant select, insert on reward_v2_candidate.intents to service_role;
grant select, insert, update(granted) on reward_v2_candidate.receipts to service_role;
grant select, insert, update(intent_id, issued_at, remaining) on reward_v2_candidate.windows to service_role;
grant select, insert, update(status) on reward_v2_candidate.operations to service_role;
grant execute on all functions in schema reward_v2_candidate to service_role;

commit;
