-- The cleanup worker's row deletes have finished when the queued writes arrive.
-- Roll back every fixture, including the synthetic account removal.
begin;
do $$
declare
  departing uuid := gen_random_uuid();
  staying uuid := gen_random_uuid();
  marker text := 'deletion-fixture-' || departing;
begin
  insert into auth.users (id, email) values
    (departing, departing || '@example.test'), (staying, staying || '@example.test');

  delete from public.au_user_feedback where user_id = departing;
  delete from public.au_activity_log where user_id = departing;
  insert into public.au_user_feedback (user_id, section) values
    (departing, marker), (staying, marker), (null, marker);
  insert into public.au_activity_log (user_id, event_name) values
    (departing, marker), (staying, marker), (null, marker);

  delete from auth.users where id = departing;
  if (select count(*) from public.au_user_feedback where section = marker and user_id is null) <> 1
    or (select count(*) from public.au_user_feedback where section = marker and user_id = staying) <> 1
    or (select count(*) from public.au_user_feedback where section = marker) <> 2 then
    raise exception 'Late account feedback must be erased while anonymous and other-account feedback survives';
  end if;
  if (select count(*) from public.au_activity_log where event_name = marker and user_id is null) <> 1
    or (select count(*) from public.au_activity_log where event_name = marker and user_id = staying) <> 1
    or (select count(*) from public.au_activity_log where event_name = marker) <> 2 then
    raise exception 'Late account activity must be erased while anonymous and other-account activity survives';
  end if;

  begin
    insert into public.au_user_feedback (user_id, section) values (departing, marker);
    raise exception 'Feedback write after auth removal unexpectedly succeeded';
  exception when foreign_key_violation then null;
  end;
  begin
    insert into public.au_activity_log (user_id, event_name) values (departing, marker);
    raise exception 'Activity write after auth removal unexpectedly succeeded';
  exception when foreign_key_violation then null;
  end;
end $$;
rollback;
