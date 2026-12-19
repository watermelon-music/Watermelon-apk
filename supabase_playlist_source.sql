-- ============================================================
-- Playlist source: where each playlist came from.
--   created  – made in the app with "Create playlist" (counts toward the 5-playlist limit)
--   blend    – Blend with a friend                    (counts toward the limit)
--   spotify / youtube / ytmusic – imported            (unlimited)
--   shared   – copied from a friend's QR code / link (unlimited)
-- Run once in Supabase → SQL Editor. Safe to re-run.
-- ============================================================

ALTER TABLE public.playlists
  ADD COLUMN IF NOT EXISTS source text NOT NULL DEFAULT 'created',
  ADD COLUMN IF NOT EXISTS source_url text;

ALTER TABLE public.playlists DROP CONSTRAINT IF EXISTS playlists_source_check;
ALTER TABLE public.playlists
  ADD CONSTRAINT playlists_source_check
  CHECK (source IN ('created', 'blend', 'spotify', 'youtube', 'ytmusic', 'shared'));

-- Backfill playlists imported/blended before this column existed (the app wrote these descriptions).
UPDATE public.playlists SET source = 'spotify' WHERE source = 'created' AND description LIKE 'Imported from Spotify%';
UPDATE public.playlists SET source = 'youtube' WHERE source = 'created' AND description LIKE 'Imported from YouTube%';
UPDATE public.playlists SET source = 'blend'   WHERE source = 'created' AND description LIKE 'Blend with %';
UPDATE public.playlists SET source = 'shared'  WHERE source = 'created' AND description LIKE 'Shared by %';

CREATE INDEX IF NOT EXISTS playlists_user_source_idx ON public.playlists (user_id, source);

-- The in-app limit for created + blended playlists.
UPDATE public.remote_config SET free_max_playlists = 5;
