-- ============================================================
-- Playlist source: where each playlist came from (includes JioSaavn).
--   created  – made in the app with "Create playlist" (counts toward the 5-playlist limit)
--   blend    – Blend with a friend                    (counts toward the limit)
--   spotify / youtube / ytmusic / jiosaavn – imported (unlimited)
--   shared   – copied from a friend's QR code / link (unlimited)
-- Self-contained: also does everything in supabase_playlist_source.sql, so run only this.
-- Run once in Supabase -> SQL Editor. Safe to re-run.
-- ============================================================

ALTER TABLE public.playlists
  ADD COLUMN IF NOT EXISTS source text NOT NULL DEFAULT 'created',
  ADD COLUMN IF NOT EXISTS source_url text;

ALTER TABLE public.playlists DROP CONSTRAINT IF EXISTS playlists_source_check;
ALTER TABLE public.playlists
  ADD CONSTRAINT playlists_source_check
  CHECK (source IN ('created', 'blend', 'spotify', 'youtube', 'ytmusic', 'jiosaavn', 'shared'));

-- Backfill playlists saved before this column existed (the app wrote these descriptions).
-- "YouTube Music" must come before "YouTube".
UPDATE public.playlists SET source = 'jiosaavn' WHERE source = 'created' AND description LIKE 'Imported from JioSaavn%';
UPDATE public.playlists SET source = 'spotify'  WHERE source = 'created' AND description LIKE 'Imported from Spotify%';
UPDATE public.playlists SET source = 'ytmusic'  WHERE source = 'created' AND description LIKE 'Imported from YouTube Music%';
UPDATE public.playlists SET source = 'youtube'  WHERE source = 'created' AND description LIKE 'Imported from YouTube%';
UPDATE public.playlists SET source = 'blend'    WHERE source = 'created' AND description LIKE 'Blend with %';
UPDATE public.playlists SET source = 'shared'   WHERE source = 'created' AND description LIKE 'Shared by %';

CREATE INDEX IF NOT EXISTS playlists_user_source_idx ON public.playlists (user_id, source);

-- The in-app limit for created + blended playlists (only if the config table exists).
DO $$
BEGIN
  IF to_regclass('public.remote_config') IS NOT NULL THEN
    UPDATE public.remote_config SET free_max_playlists = 5;
  END IF;
END $$;
