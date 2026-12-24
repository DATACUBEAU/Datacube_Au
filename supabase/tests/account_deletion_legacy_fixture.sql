-- Disposable CI only. Production has these legacy ownership fields; the
-- historical migration replay does not recreate them. Never apply to a live database.
-- Keep production cleanup fail-closed; do not skip legacy rows on PostgREST errors.
CREATE TABLE IF NOT EXISTS public.au_feedback (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id uuid REFERENCES auth.users(id) ON DELETE SET NULL,
  section text NOT NULL, rating text NOT NULL, comment text,
  metadata jsonb DEFAULT '{}'::jsonb, created_at timestamptz DEFAULT now(),
  idempotency_key text
);
CREATE TABLE IF NOT EXISTS public.au_rate_limits (
  key text PRIMARY KEY, owner_id uuid, ip_hash text, endpoint text NOT NULL,
  window_start timestamptz NOT NULL, window_seconds integer NOT NULL,
  count integer NOT NULL DEFAULT 0, expires_at timestamptz NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(), updated_at timestamptz NOT NULL DEFAULT now()
);
ALTER TABLE public.au_debug_logs ADD COLUMN IF NOT EXISTS user_id uuid;
ALTER TABLE public.au_feedback ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.au_rate_limits ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON public.au_feedback, public.au_rate_limits FROM PUBLIC, anon, authenticated;
GRANT SELECT, INSERT, DELETE ON public.au_feedback, public.au_rate_limits TO service_role;
NOTIFY pgrst, 'reload schema';
