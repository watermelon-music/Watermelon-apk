-- ============================================================
-- Collaborative playlists.
--   * The owner turns "Collaborative" on and shares an invite link (it carries collab_code).
--   * A friend who opens the link joins as a collaborator: they can add and remove songs.
--   * Only the owner can rename, delete, or turn collaboration off (which removes everyone).
-- Run once in Supabase -> SQL Editor. Safe to re-run. Changes no existing rows.
-- ============================================================

ALTER TABLE public.playlists
  ADD COLUMN IF NOT EXISTS is_collaborative boolean NOT NULL DEFAULT false,
  ADD COLUMN IF NOT EXISTS collab_code text;

-- Who added each song (filled in automatically).
ALTER TABLE public.playlist_songs
  ADD COLUMN IF NOT EXISTS added_by uuid DEFAULT auth.uid();

CREATE TABLE IF NOT EXISTS public.playlist_collaborators (
  playlist_id uuid NOT NULL REFERENCES public.playlists (id) ON DELETE CASCADE,
  user_id     uuid NOT NULL REFERENCES auth.users (id) ON DELETE CASCADE,
  joined_at   timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (playlist_id, user_id)
);
CREATE INDEX IF NOT EXISTS playlist_collaborators_user_idx ON public.playlist_collaborators (user_id);

-- Helpers run with the definer's rights, so policies on playlists and collaborators
-- can check each other without recursing.
CREATE OR REPLACE FUNCTION public.is_playlist_owner(p_playlist uuid) RETURNS boolean
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = public AS $$
  SELECT EXISTS (SELECT 1 FROM public.playlists WHERE id = p_playlist AND user_id = auth.uid());
$$;

CREATE OR REPLACE FUNCTION public.is_playlist_collaborator(p_playlist uuid) RETURNS boolean
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = public AS $$
  SELECT EXISTS (
    SELECT 1 FROM public.playlist_collaborators c
    JOIN public.playlists p ON p.id = c.playlist_id
    WHERE c.playlist_id = p_playlist AND c.user_id = auth.uid() AND p.is_collaborative
  );
$$;

-- Join with an invite code. Returns the playlist id.
CREATE OR REPLACE FUNCTION public.join_collaborative_playlist(p_playlist uuid, p_code text) RETURNS uuid
LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
DECLARE
  v_owner uuid;
BEGIN
  IF auth.uid() IS NULL THEN
    RAISE EXCEPTION 'Sign in to join this playlist';
  END IF;
  SELECT user_id INTO v_owner FROM public.playlists
    WHERE id = p_playlist AND is_collaborative AND collab_code IS NOT NULL AND collab_code = p_code;
  IF v_owner IS NULL THEN
    RAISE EXCEPTION 'This invite link is no longer valid';
  END IF;
  IF v_owner = auth.uid() THEN
    RETURN p_playlist; -- the owner opened their own link
  END IF;
  INSERT INTO public.playlist_collaborators (playlist_id, user_id) VALUES (p_playlist, auth.uid())
    ON CONFLICT DO NOTHING;
  RETURN p_playlist;
END $$;

REVOKE ALL ON FUNCTION public.join_collaborative_playlist(uuid, text) FROM public;
GRANT EXECUTE ON FUNCTION public.join_collaborative_playlist(uuid, text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.is_playlist_owner(uuid) TO authenticated;
GRANT EXECUTE ON FUNCTION public.is_playlist_collaborator(uuid) TO authenticated;

ALTER TABLE public.playlist_collaborators ENABLE ROW LEVEL SECURITY;

-- Members see who else is in the playlist.
DROP POLICY IF EXISTS "Collaborators: members read" ON public.playlist_collaborators;
CREATE POLICY "Collaborators: members read" ON public.playlist_collaborators
  FOR SELECT USING (
    user_id = auth.uid() OR public.is_playlist_owner(playlist_id) OR public.is_playlist_collaborator(playlist_id)
  );

-- A collaborator can leave; the owner can remove anyone. Joining only goes through the function.
DROP POLICY IF EXISTS "Collaborators: leave or remove" ON public.playlist_collaborators;
CREATE POLICY "Collaborators: leave or remove" ON public.playlist_collaborators
  FOR DELETE USING (user_id = auth.uid() OR public.is_playlist_owner(playlist_id));

-- Collaborators can see the playlist (existing owner/public policies are unchanged).
DROP POLICY IF EXISTS "Playlists: collaborators view" ON public.playlists;
CREATE POLICY "Playlists: collaborators view" ON public.playlists
  FOR SELECT USING (public.is_playlist_collaborator(id));

-- Collaborators can read, add and remove songs.
DROP POLICY IF EXISTS "PlaylistSongs: collaborators edit" ON public.playlist_songs;
CREATE POLICY "PlaylistSongs: collaborators edit" ON public.playlist_songs
  FOR ALL USING (public.is_playlist_collaborator(playlist_id))
  WITH CHECK (public.is_playlist_collaborator(playlist_id));
