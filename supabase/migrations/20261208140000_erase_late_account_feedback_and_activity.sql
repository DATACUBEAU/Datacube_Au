-- A write can commit between the service's explicit cleanup and auth removal.
-- Keep its payload tied to the account until the database erases both together.
begin;

alter table public.au_user_feedback
  drop constraint au_user_feedback_user_id_fkey,
  add constraint au_user_feedback_user_id_fkey
    foreign key (user_id) references auth.users(id) on delete cascade not valid;
alter table public.au_activity_log
  drop constraint au_activity_log_user_id_fkey,
  add constraint au_activity_log_user_id_fkey
    foreign key (user_id) references auth.users(id) on delete cascade not valid;

commit;

-- Validate historical links after releasing the locks used to replace the keys.
alter table public.au_user_feedback validate constraint au_user_feedback_user_id_fkey;
alter table public.au_activity_log validate constraint au_activity_log_user_id_fkey;
