-- Run after the migration on an isolated PostgreSQL fixture only.
begin;
insert into auth.users(id) values ('aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa');
set local role service_role;
do $$
declare
  u uuid := 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa';
  orig text := 'original_reward_01';
  topup text := 'verified_refill_01';
  deadline timestamptz;
  data jsonb;
begin
  assert public.au_reward_action_v2(u,'image','intent',orig)->>'state'='ready';
  assert public.au_reward_verify_v2(orig,'receipt1')='granted';
  assert public.au_reward_verify_v2(orig,'receipt1')='duplicate';
  assert public.au_reward_action_v2(u,'image','intent',topup)->>'state'='active';
  assert public.au_reward_action_v2(u,'voice','status',topup)->>'state'='watch';
  update au_reward_v2.windows set issued_at=issued_at-interval '30 minutes' where account_id=u
    returning issued_at+interval '2 hours' into deadline;
  for i in 1..5 loop
    data:=public.au_reward_action_v2(u,'image','use','operation_number_'||i);
    assert data->>'state'='allowed' and (data->>'remaining')::int=5-i;
  end loop;
  assert public.au_reward_action_v2(u,'image','use','operation_number_6')->>'state'='watch';
  assert public.au_reward_action_v2(u,'image','intent',topup)->>'state'='ready';
  assert public.au_reward_verify_v2(topup,'receipt1')='duplicate';
  assert public.au_reward_verify_v2(topup,'receipt2')='granted';
  assert public.au_reward_verify_v2(topup,'receipt2')='duplicate';
  data:=public.au_reward_action_v2(u,'image','status',orig);
  assert (data->>'remaining')::int=5 and (data->>'expiresAt')::timestamptz=deadline;
  assert public.au_reward_action_v2(u,'image','use','operation_number_1')->>'state'='retry';
  update au_reward_v2.windows set remaining=0 where account_id=u;
  assert public.au_reward_action_v2(u,'image','intent','late_intent_00001')->>'state'='ready';
  update au_reward_v2.windows set issued_at=clock_timestamp()-interval '2 hours' where account_id=u;
  assert public.au_reward_verify_v2('late_intent_00001','receipt3')='rejected';
  assert public.au_reward_action_v2(u,'image','intent','fresh_intent_0001')->>'state'='ready';
  assert public.au_reward_verify_v2('fresh_intent_0001','receipt4')='granted';
  data:=public.au_reward_action_v2(u,'image','status',orig);
  assert (data->>'remaining')::int=5 and (data->>'expiresAt')::timestamptz > deadline;
end;
$$;
rollback;
