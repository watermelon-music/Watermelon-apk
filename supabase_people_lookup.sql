-- ============================================================
-- Find friends by username: add a collaborator or start a Blend without a link.
--   * Profiles stay private (users still only read their own row). These functions
--     return only public fields: id, username, display name, photo. Never email or plan.
--   * Lookups need the exact username (no searching or listing everyone).
-- Run once in Supabase -> SQL Editor, after supabase_collaborative_playlists.sql.
-- Safe to re-run.
-- ============================================================

-- One person by exact username (case-insensitive, a leading @ is ignored).
CREATE OR REPLACE FUNCTION public.find_user_by_username(p_username text)
RETURNS TABLE (id uuid, username text, display_name text, avatar_url text)
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = public AS $$
  SELECT p.id, p.username, p.display_name, p.avatar_url
  FROM public.profiles p
  WHERE auth.uid() IS NOT NULL
    AND coalesce(p.is_banned, false) = false
    AND p.username IS NOT NULL
    AND lower(p.username) = lower(ltrim(trim(p_username), '@'))
  LIMIT 1;
$$;

-- Public name and photo for people you already know the id of (Blend partners, playlist members).
CREATE OR REPLACE FUNCTION public.public_profiles(p_ids uuid[])
RETURNS TABLE (id uuid, username text, display_name text, avatar_url text)
LANGUAGE sql STABLE SECURITY DEFINER SET search_path = public AS $$
  SELECT p.id, p.username, p.display_name, p.avatar_url
  FROM public.profiles p
  WHERE auth.uid() IS NOT NULL AND p.id = ANY (p_ids)
  LIMIT 50;
$$;

-- The owner adds a friend by username. Turns the playlist collaborative if it isn't yet.
-- Returns the friend's id.
CREATE OR REPLACE FUNCTION public.add_playlist_collaborator(p_playlist uuid, p_username text)
RETURNS uuid
LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
DECLARE
  v_owner  uuid;
  v_friend uuid;
BEGIN
  IF auth.uid() IS NULL THEN
    RAISE EXCEPTION 'Sign in to add people';
  END IF;
  SELECT user_id INTO v_owner FROM public.playlists WHERE id = p_playlist;
  IF v_owner IS NULL OR v_owner <> auth.uid() THEN
    RAISE EXCEPTION 'Only the owner can add people to this playlist';
  END IF;
  SELECT f.id INTO v_friend FROM public.find_user_by_username(p_username) f;
  IF v_friend IS NULL THEN
    RAISE EXCEPTION 'No Watermelon user with that username';
  END IF;
  IF v_friend = auth.uid() THEN
    RAISE EXCEPTION 'That''s you — add a friend''s username';
  END IF;
  UPDATE public.playlists
     SET is_collaborative = true,
         collab_code = coalesce(collab_code, substr(md5(random()::text || clock_timestamp()::text), 1, 12))
   WHERE id = p_playlist;
  INSERT INTO public.playlist_collaborators (playlist_id, user_id) VALUES (p_playlist, v_friend)
    ON CONFLICT DO NOTHING;
  RETURN v_friend;
END $$;

REVOKE ALL ON FUNCTION public.find_user_by_username(text) FROM public;
REVOKE ALL ON FUNCTION public.public_profiles(uuid[]) FROM public;
REVOKE ALL ON FUNCTION public.add_playlist_collaborator(uuid, text) FROM public;
GRANT EXECUTE ON FUNCTION public.find_user_by_username(text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.public_profiles(uuid[]) TO authenticated;
GRANT EXECUTE ON FUNCTION public.add_playlist_collaborator(uuid, text) TO authenticated;

-- Usernames are looked up case-insensitively.
CREATE INDEX IF NOT EXISTS profiles_username_lower_idx ON public.profiles (lower(username));
