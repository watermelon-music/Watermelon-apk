-- ============================================================
-- Blend v2: device-first Blends.
--   * Each phone builds the mix itself from both people's shared "taste" (top songs).
--   * Each member keeps their own copy of the Blend playlist.
--   * Deleting a Blend on one phone marks it deleted here; the other phone removes
--     its copy on its next sync (two-sided deletion).
-- The server only stores this small sync state; it never computes the mix.
-- Run once in Supabase -> SQL Editor. Safe to re-run. Older app versions keep
-- using POST /api/blend and are unaffected.
-- ============================================================

-- A user's top songs, published only once they create or join a Blend.
-- songs: [{ "song_id", "title", "artist", "cover_url", "audio_url", "weight" }] (max 60)
CREATE TABLE IF NOT EXISTS public.blend_taste (
  user_id    uuid PRIMARY KEY REFERENCES auth.users (id) ON DELETE CASCADE,
  songs      jsonb NOT NULL DEFAULT '[]'::jsonb CHECK (jsonb_typeof(songs) = 'array'),
  updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS public.blends (
  id          uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_a      uuid NOT NULL REFERENCES auth.users (id) ON DELETE CASCADE,  -- who created it
  user_b      uuid NOT NULL REFERENCES auth.users (id) ON DELETE CASCADE,
  playlist_a  uuid,          -- user_a's own copy (public.playlists.id)
  playlist_b  uuid,          -- user_b's own copy
  refreshed_a timestamptz,   -- when user_a's copy was last rebuilt
  refreshed_b timestamptz,
  created_at  timestamptz NOT NULL DEFAULT now(),
  deleted_at  timestamptz,   -- tombstone: set by whoever deletes the Blend
  deleted_by  uuid,
  CHECK (user_a <> user_b)
);

-- One active Blend per pair of friends.
CREATE UNIQUE INDEX IF NOT EXISTS blends_active_pair_idx
  ON public.blends (LEAST(user_a, user_b), GREATEST(user_a, user_b))
  WHERE deleted_at IS NULL;
CREATE INDEX IF NOT EXISTS blends_user_a_idx ON public.blends (user_a);
CREATE INDEX IF NOT EXISTS blends_user_b_idx ON public.blends (user_b);

-- Members may only change their own copy/refresh columns and the tombstone.
CREATE OR REPLACE FUNCTION public.blends_guard() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
  IF NEW.user_a <> OLD.user_a OR NEW.user_b <> OLD.user_b OR NEW.created_at <> OLD.created_at THEN
    RAISE EXCEPTION 'Blend members cannot be changed';
  END IF;
  IF auth.uid() = OLD.user_a AND (NEW.playlist_b IS DISTINCT FROM OLD.playlist_b OR NEW.refreshed_b IS DISTINCT FROM OLD.refreshed_b) THEN
    RAISE EXCEPTION 'You can only update your own copy of the Blend';
  END IF;
  IF auth.uid() = OLD.user_b AND (NEW.playlist_a IS DISTINCT FROM OLD.playlist_a OR NEW.refreshed_a IS DISTINCT FROM OLD.refreshed_a) THEN
    RAISE EXCEPTION 'You can only update your own copy of the Blend';
  END IF;
  IF OLD.deleted_at IS NOT NULL AND NEW.deleted_at IS NULL THEN
    RAISE EXCEPTION 'A deleted Blend cannot be restored';
  END IF;
  IF NEW.deleted_at IS NOT NULL AND OLD.deleted_at IS NULL THEN
    NEW.deleted_by := auth.uid();
  END IF;
  RETURN NEW;
END $$;

DROP TRIGGER IF EXISTS blends_guard_trg ON public.blends;
CREATE TRIGGER blends_guard_trg BEFORE UPDATE ON public.blends
  FOR EACH ROW EXECUTE FUNCTION public.blends_guard();

ALTER TABLE public.blends ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.blend_taste ENABLE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS "Blends: members read" ON public.blends;
CREATE POLICY "Blends: members read" ON public.blends
  FOR SELECT USING (auth.uid() IN (user_a, user_b));

DROP POLICY IF EXISTS "Blends: create as user_a" ON public.blends;
CREATE POLICY "Blends: create as user_a" ON public.blends
  FOR INSERT WITH CHECK (auth.uid() = user_a);

DROP POLICY IF EXISTS "Blends: members update" ON public.blends;
CREATE POLICY "Blends: members update" ON public.blends
  FOR UPDATE USING (auth.uid() IN (user_a, user_b)) WITH CHECK (auth.uid() IN (user_a, user_b));

DROP POLICY IF EXISTS "Taste: own row" ON public.blend_taste;
CREATE POLICY "Taste: own row" ON public.blend_taste
  FOR ALL USING (auth.uid() = user_id) WITH CHECK (auth.uid() = user_id);

-- A friend's taste is readable only while you share an active Blend.
DROP POLICY IF EXISTS "Taste: blend partners read" ON public.blend_taste;
CREATE POLICY "Taste: blend partners read" ON public.blend_taste
  FOR SELECT USING (
    EXISTS (
      SELECT 1 FROM public.blends b
      WHERE b.deleted_at IS NULL
        AND ((b.user_a = auth.uid() AND b.user_b = blend_taste.user_id)
          OR (b.user_b = auth.uid() AND b.user_a = blend_taste.user_id))
    )
  );
