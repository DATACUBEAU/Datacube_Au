-- Verified online rewards. The service role alone may call these functions.
-- V1 reward amounts and signed leases remain independent of this five-operation policy.
begin;

create schema au_reward_v2;
revoke all on schema au_reward_v2 from public, anon, authenticated;
grant usage on schema au_reward_v2 to service_role;

create table au_reward_v2.intents (
  id text primary key check (id ~ '^[A-Za-z0-9_-]{16,128}$'),
  account_id uuid not null references auth.users(id) on delete cascade,
  feature text not null check (feature in ('image', 'voice', 'podcast')),
  provider text not null check (provider in ('admob', 'startio')),
  refill_of text,
  created_at timestamptz not null default clock_timestamp(),
  expires_at timestamptz not null check (isfinite(expires_at) and expires_at > created_at)
);
create index on au_reward_v2.intents(account_id);

-- Keep the receipt even when an active window prevents the verified completion from granting.
create table au_reward_v2.receipts (
  intent_id text primary key references au_reward_v2.intents(id) on delete cascade,
  provider text not null check (provider in ('admob', 'startio')),
  transaction_id text not null check (length(transaction_id) between 1 and 256),
  granted boolean not null default false,
  unique(provider, transaction_id)
);

create table au_reward_v2.windows (
  account_id uuid not null references auth.users(id) on delete cascade,
  feature text not null check (feature in ('image', 'voice', 'podcast')),
  intent_id text not null unique references au_reward_v2.receipts(intent_id) on delete cascade,
  issued_at timestamptz not null check (isfinite(issued_at)),
  remaining integer not null check (remaining between 0 and 5),
  primary key(account_id, feature)
);

-- Operations retain the grant they originally reserved, including after its window is replaced.
create table au_reward_v2.operations (
  account_id uuid not null references auth.users(id) on delete cascade,
  feature text not null check (feature in ('image', 'voice', 'podcast')),
  operation_id text not null check (operation_id ~ '^[A-Za-z0-9_-]{16,128}$'),
  intent_id text not null references au_reward_v2.receipts(intent_id) on delete cascade,
  status text not null check (status in ('reserved', 'released', 'committed')),
  primary key(account_id, feature, operation_id)
);
create index on au_reward_v2.operations(intent_id);

alter table au_reward_v2.intents enable row level security;
alter table au_reward_v2.receipts enable row level security;
alter table au_reward_v2.windows enable row level security;
alter table au_reward_v2.operations enable row level security;

-- All mutations take the same transaction lock, including the first grant before a
-- window row exists. A hash collision can only serialize two independent scopes.
create function au_reward_v2.lock_scope(p_account uuid, p_feature text)
returns void language sql strict security invoker set search_path = '' as $$
  select pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(p_account::text || ':' || p_feature, 0))
$$;

-- The trusted caller verifies the provider signature first. Ownership, units,
-- feature and issuance time are all derived independently of the callback's claims.
create function au_reward_v2.grant_verified(p_intent text, p_provider text, p_transaction text)
returns text language plpgsql security invoker set search_path = '' as $$
declare
  intent au_reward_v2.intents%rowtype;
  issued timestamptz;
begin
  if p_transaction is null or length(p_transaction) not between 1 and 256 then
    return 'rejected';
  end if;
  select * into intent from au_reward_v2.intents
    where id = p_intent and provider = p_provider;
  if not found then return 'rejected'; end if;

  insert into au_reward_v2.receipts(intent_id, provider, transaction_id)
    values (intent.id, intent.provider, p_transaction) on conflict do nothing;
  if not found then return 'duplicate'; end if;

  perform au_reward_v2.lock_scope(intent.account_id, intent.feature);
  issued := clock_timestamp();
  if issued < intent.created_at or issued >= intent.expires_at then return 'rejected'; end if;
  -- A refill targets exactly one exhausted batch and never advances issued_at.
  -- A delayed callback cannot cross the original deadline or refill twice.
  if intent.refill_of is not null then
    update au_reward_v2.windows set remaining=5,intent_id=intent.id
      where account_id=intent.account_id and feature=intent.feature
        and intent_id=intent.refill_of and remaining=0
        and issued >= issued_at and issued < issued_at + interval '2 hours';
  else
  insert into au_reward_v2.windows as w(account_id, feature, intent_id, issued_at, remaining)
    values (intent.account_id, intent.feature, intent.id, date_trunc('milliseconds', issued), 5)
    on conflict(account_id, feature) do update
      set intent_id = excluded.intent_id, issued_at = excluded.issued_at, remaining = excluded.remaining
      where excluded.issued_at >= w.issued_at + interval '2 hours'
        and intent.created_at >= w.issued_at + interval '2 hours';
  end if;
  if not found then return 'rejected'; end if;
  update au_reward_v2.receipts set granted = true where intent_id = intent.id;
  return 'granted';
end;
$$;

create function au_reward_v2.balance(p_account uuid, p_feature text)
returns integer language sql security invoker set search_path = '' as $$
  select coalesce((
    select remaining from au_reward_v2.windows
    where account_id = p_account and feature = p_feature and issued_at <= statement_timestamp()
      and statement_timestamp() < issued_at + interval '2 hours'
  ), 0)
$$;

create function au_reward_v2.reserve(p_account uuid, p_feature text, p_operation text)
returns text language plpgsql security invoker set search_path = '' as $$
declare
  prior text;
  original_grant text;
  observed timestamptz;
begin
  if p_operation is null or p_operation !~ '^[A-Za-z0-9_-]{16,128}$' then return 'rejected'; end if;
  perform au_reward_v2.lock_scope(p_account, p_feature);
  select status into prior from au_reward_v2.operations
    where account_id = p_account and feature = p_feature and operation_id = p_operation;
  if found then return case when prior = 'reserved' then 'already_reserved' else prior end; end if;
  observed := clock_timestamp();
  update au_reward_v2.windows set remaining = remaining - 1
    where account_id = p_account and feature = p_feature and remaining > 0
      and issued_at <= observed and observed < issued_at + interval '2 hours'
    returning intent_id into original_grant;
  if not found then return 'rejected'; end if;
  insert into au_reward_v2.operations(account_id, feature, operation_id, intent_id, status)
    values (p_account, p_feature, p_operation, original_grant, 'reserved');
  return 'reserved';
end;
$$;

create function au_reward_v2.finish(p_account uuid, p_feature text, p_operation text, p_success boolean)
returns text language plpgsql security invoker set search_path = '' as $$
declare
  op au_reward_v2.operations%rowtype;
  final_status text;
  observed timestamptz;
begin
  if p_success is null then return 'rejected'; end if;
  perform au_reward_v2.lock_scope(p_account, p_feature);
  select * into op from au_reward_v2.operations
    where account_id = p_account and feature = p_feature and operation_id = p_operation;
  if not found then return 'rejected'; end if;
  if op.status <> 'reserved' then return op.status; end if;
  final_status := case when p_success then 'committed' else 'released' end;
  update au_reward_v2.operations set status = final_status
    where account_id = p_account and feature = p_feature and operation_id = p_operation;
  if not p_success then
    observed := clock_timestamp();
    update au_reward_v2.windows set remaining = remaining + 1
      where account_id = p_account and feature = p_feature and intent_id = op.intent_id
        and issued_at <= observed and observed < issued_at + interval '2 hours';
  end if;
  return final_status;
end;
$$;

revoke all on all tables in schema au_reward_v2 from public, anon, authenticated;
revoke all on all functions in schema au_reward_v2 from public, anon, authenticated;
grant select, insert on au_reward_v2.intents to service_role;
grant select, insert, update(granted) on au_reward_v2.receipts to service_role;
grant select, insert, update(intent_id, issued_at, remaining) on au_reward_v2.windows to service_role;
grant select, insert, update(status) on au_reward_v2.operations to service_role;
grant execute on all functions in schema au_reward_v2 to service_role;


create function public.au_reward_action_v2(p_account uuid, p_feature text, p_action text, p_id text)
returns jsonb language plpgsql security invoker set search_path = '' as $$
declare
  stamp timestamptz;
  deadline timestamptz;
  units int;
  batch text;
  result text;
begin
  if p_account is null or p_feature is null or p_feature not in ('image','voice','podcast')
    or p_id is null or p_id !~ '^[A-Za-z0-9_-]{16,128}$' then raise exception 'Invalid scope'; end if;
  perform au_reward_v2.lock_scope(p_account,p_feature);
  stamp := clock_timestamp();
  select remaining, issued_at + interval '2 hours',intent_id into units,deadline,batch
    from au_reward_v2.windows where account_id=p_account and feature=p_feature
    and stamp >= issued_at and stamp < issued_at + interval '2 hours';
  if p_action='use' and units>0 then
    result := au_reward_v2.reserve(p_account,p_feature,p_id);
    if result='reserved' then
      result := au_reward_v2.finish(p_account,p_feature,p_id,true);
      if result <> 'committed' then raise exception 'Operation failed'; end if;
      return jsonb_build_object('state','allowed','remaining',units-1,'expiresAt',deadline);
    end if;
    return jsonb_build_object('state','retry');
  elsif p_action='intent' and coalesce(units,0)=0 then
    if exists(select 1 from au_reward_v2.intents i where account_id=p_account and feature=p_feature
              and not exists(select 1 from au_reward_v2.receipts r where r.intent_id=i.id)
              and refill_of is not distinct from batch and created_at > stamp - interval '20 seconds') then
      return jsonb_build_object('state','retry');
    end if;
    insert into au_reward_v2.intents(id,account_id,feature,provider,created_at,expires_at,refill_of)
      values(p_id,p_account,p_feature,'admob',stamp,least(stamp+interval '30 minutes',deadline),batch);
    return jsonb_build_object('state','ready','intent',p_id,'expiresAt',deadline);
  end if;
  return jsonb_build_object('state',case when coalesce(units,0)=0 then 'watch' else 'active' end,
    'remaining',coalesce(units,0),'expiresAt',deadline);
end;
$$;
create function public.au_reward_intent_v2(p_id text)
returns jsonb language sql stable security invoker set search_path = '' as $$
  select jsonb_build_object('id',id,'accountId',account_id,'feature',feature,'provider',provider,
    'expiresAt',ceil(extract(epoch from expires_at)*1000))
  from au_reward_v2.intents where id=p_id
$$;
create function public.au_reward_verify_v2(p_id text,p_transaction text)
returns text language sql security invoker set search_path = '' as $$
  select au_reward_v2.grant_verified(p_id,'admob',p_transaction)
$$;
revoke all on function public.au_reward_action_v2(uuid,text,text,text), public.au_reward_intent_v2(text),
  public.au_reward_verify_v2(text,text) from public, anon, authenticated;
grant execute on function public.au_reward_action_v2(uuid,text,text,text), public.au_reward_intent_v2(text),
  public.au_reward_verify_v2(text,text) to service_role;
commit;
