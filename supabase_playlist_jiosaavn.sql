-- ============================================================
-- Allow JioSaavn as a playlist source (imported, unlimited).
-- Run once in Supabase -> SQL Editor after supabase_playlist_source.sql. Safe to re-run.
-- Until it runs, the app saves JioSaavn imports as source 'created' with an
-- "Imported from JioSaavn" description; the backfill below fixes those rows.
-- ============================================================

ALTER TABLE public.playlists DROP CONSTRAINT IF EXISTS playlists_source_check;
ALTER TABLE public.playlists
  ADD CONSTRAINT playlists_source_check
  CHECK (source IN ('created', 'blend', 'spotify', 'youtube', 'ytmusic', 'jiosaavn', 'shared'));

UPDATE public.playlists SET source = 'jiosaavn'
  WHERE source = 'created' AND description LIKE 'Imported from JioSaavn%';
