-- Listening summary per user, per song, per day: the phone keeps every play and uploads this
-- small summary, so stats and the Recap survive a new phone or a reinstall.
-- About 30x smaller than one row per play. Safe to run more than once.

CREATE TABLE IF NOT EXISTS public.listen_days (
  user_id   uuid   NOT NULL REFERENCES auth.users (id) ON DELETE CASCADE,
  day       date   NOT NULL,          -- the phone's local date
  song_id   text   NOT NULL,
  title     text   NOT NULL,
  artist    text,
  cover_url text,
  plays     int    NOT NULL DEFAULT 0,
  -- listened milliseconds by time of day: 05-11, 12-16, 17-20, 21-04
  ms_morning   int NOT NULL DEFAULT 0,
  ms_afternoon int NOT NULL DEFAULT 0,
  ms_evening   int NOT NULL DEFAULT 0,
  ms_night     int NOT NULL DEFAULT 0,
  first_at  timestamptz,
  last_at   timestamptz,
  PRIMARY KEY (user_id, day, song_id)
);

-- Added after the first version (safe if they already exist).
ALTER TABLE public.listen_days ADD COLUMN IF NOT EXISTS last_at timestamptz;
ALTER TABLE public.listen_days ADD COLUMN IF NOT EXISTS ms_total int
  GENERATED ALWAYS AS (ms_morning + ms_afternoon + ms_evening + ms_night) STORED;
CREATE INDEX IF NOT EXISTS listen_days_user_day ON public.listen_days (user_id, day);

-- Easy reading in the Table editor: minutes per user per song per day.
CREATE OR REPLACE VIEW public.listen_days_readable WITH (security_invoker = true) AS
  SELECT d.user_id, p.username, d.day, d.title, d.artist, d.plays,
         round(d.ms_total / 60000.0, 1) AS minutes, d.first_at, d.last_at
  FROM public.listen_days d LEFT JOIN public.profiles p ON p.id = d.user_id;

ALTER TABLE public.listen_days ENABLE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS "listen_days: read own" ON public.listen_days;
CREATE POLICY "listen_days: read own" ON public.listen_days FOR SELECT USING (auth.uid() = user_id);
-- No insert/update policy: writes only go through upload_listen_days below.

-- Upload from the phone: a JSON array of day rows. Re-sending the same day is safe; the larger
-- value wins, so two phones on one account don't erase each other.
CREATE OR REPLACE FUNCTION public.upload_listen_days(p_rows jsonb)
RETURNS int
LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
DECLARE
  v_uid uuid := auth.uid();
  v_n int;
BEGIN
  IF v_uid IS NULL THEN RAISE EXCEPTION 'not signed in'; END IF;
  IF jsonb_array_length(p_rows) > 2000 THEN RAISE EXCEPTION 'too many rows'; END IF;

  INSERT INTO public.listen_days AS d
    (user_id, day, song_id, title, artist, cover_url, plays, ms_morning, ms_afternoon, ms_evening, ms_night, first_at, last_at)
  SELECT v_uid, (r->>'day')::date, left(r->>'song_id', 200), left(coalesce(r->>'title', ''), 300),
         left(r->>'artist', 200), left(r->>'cover_url', 500),
         least(greatest(coalesce((r->>'plays')::int, 0), 0), 2000),
         least(greatest(coalesce((r->>'ms_morning')::int, 0), 0), 25200000),
         least(greatest(coalesce((r->>'ms_afternoon')::int, 0), 0), 18000000),
         least(greatest(coalesce((r->>'ms_evening')::int, 0), 0), 14400000),
         least(greatest(coalesce((r->>'ms_night')::int, 0), 0), 28800000),
         (r->>'first_at')::timestamptz, (r->>'last_at')::timestamptz
  FROM jsonb_array_elements(p_rows) r
  WHERE r->>'song_id' IS NOT NULL
    AND (r->>'day')::date BETWEEN current_date - 800 AND current_date + 1
  ON CONFLICT (user_id, day, song_id) DO UPDATE SET
    title        = EXCLUDED.title,
    artist       = coalesce(EXCLUDED.artist, d.artist),
    cover_url    = coalesce(EXCLUDED.cover_url, d.cover_url),
    plays        = greatest(d.plays, EXCLUDED.plays),
    ms_morning   = greatest(d.ms_morning, EXCLUDED.ms_morning),
    ms_afternoon = greatest(d.ms_afternoon, EXCLUDED.ms_afternoon),
    ms_evening   = greatest(d.ms_evening, EXCLUDED.ms_evening),
    ms_night     = greatest(d.ms_night, EXCLUDED.ms_night),
    first_at     = least(d.first_at, EXCLUDED.first_at),
    last_at      = greatest(d.last_at, EXCLUDED.last_at);
  GET DIAGNOSTICS v_n = ROW_COUNT;
  RETURN v_n;
END $$;

REVOKE ALL ON FUNCTION public.upload_listen_days(jsonb) FROM public, anon;
GRANT EXECUTE ON FUNCTION public.upload_listen_days(jsonb) TO authenticated;

-- Size check for the admin: rows and MB used by this table.
CREATE OR REPLACE FUNCTION public.listen_days_size()
RETURNS TABLE (rows bigint, mb numeric)
LANGUAGE sql SECURITY DEFINER SET search_path = public AS $$
  SELECT (SELECT count(*) FROM public.listen_days),
         round(pg_total_relation_size('public.listen_days') / 1048576.0, 2);
$$;
REVOKE ALL ON FUNCTION public.listen_days_size() FROM public, anon, authenticated;
