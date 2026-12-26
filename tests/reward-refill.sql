-- Run after the migration on an isolated PostgreSQL fixture only.
begin;
insert into auth.users(id) values ('aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa');
set local role service_role;
do $$
declare
  u uuid := 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa';
  feature_key text;
  orig text;
  topup text;
  deadline timestamptz;
  data jsonb;
begin
  foreach feature_key in array array['image','voice','podcast'] loop
    orig := 'original_reward_01_' || feature_key;
    topup := 'verified_refill_01_' || feature_key;
    assert public.au_reward_action_v2(u,feature_key,'intent',orig)->>'state'='ready';
    assert public.au_reward_verify_v2(orig,'receipt1' || feature_key)='granted';
    assert public.au_reward_verify_v2(orig,'receipt1' || feature_key)='duplicate';
    assert public.au_reward_action_v2(u,feature_key,'intent',topup)->>'state'='active';
    assert public.au_reward_action_v2(u,feature_key,'status',topup)->>'remaining'='5';
    update au_reward_v2.windows set issued_at=issued_at-interval '30 minutes' where account_id=u and feature=feature_key
      returning issued_at+interval '2 hours' into deadline;
    for i in 1..5 loop
      data:=public.au_reward_action_v2(u,feature_key,'use','operation_number_'||i);
      assert data->>'state'='allowed' and (data->>'remaining')::int=5-i;
  end loop;
  assert public.au_reward_action_v2(u,feature_key,'use','operation_number_6')->>'state'='watch';
  assert public.au_reward_action_v2(u,feature_key,'intent',topup)->>'state'='ready';
  assert public.au_reward_verify_v2(topup,'receipt1' || feature_key)='duplicate';
  assert public.au_reward_verify_v2(topup,'receipt2' || feature_key)='granted';
  assert public.au_reward_verify_v2(topup,'receipt2' || feature_key)='duplicate';
  data:=public.au_reward_action_v2(u,feature_key,'status',orig);
  assert (data->>'remaining')::int=5 and (data->>'expiresAt')::timestamptz=deadline;
  assert public.au_reward_action_v2(u,feature_key,'use','operation_number_1')->>'state'='retry';
  update au_reward_v2.windows set remaining=0 where account_id=u and feature=feature_key;
  assert public.au_reward_action_v2(u,feature_key,'intent','late_intent_00001' || feature_key)->>'state'='ready';
  update au_reward_v2.windows set issued_at=clock_timestamp()-interval '2 hours' where account_id=u and feature=feature_key;
  assert public.au_reward_verify_v2('late_intent_00001' || feature_key,'receipt3' || feature_key)='rejected';
  assert public.au_reward_action_v2(u,feature_key,'intent','fresh_intent_0001' || feature_key)->>'state'='ready';
  assert public.au_reward_verify_v2('fresh_intent_0001' || feature_key,'receipt4' || feature_key)='granted';
  data:=public.au_reward_action_v2(u,feature_key,'status',orig);
  assert (data->>'remaining')::int=5 and (data->>'expiresAt')::timestamptz > deadline;
  end loop;
  assert (select count(*) from au_reward_v2.windows where account_id=u and remaining=5)=3;
end;
$$;
rollback;
