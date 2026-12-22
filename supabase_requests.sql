-- Blend and collaboration requests: adding someone by username sends a request,
-- and nothing happens until they accept it. Invite links still work instantly
-- (opening the link is the acceptance). Safe to run more than once.
-- Needs supabase_people_lookup.sql (find_user_by_username) to have been run.

CREATE TABLE IF NOT EXISTS public.friend_requests (
  id           uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  kind         text NOT NULL CHECK (kind IN ('blend', 'collab')),
  from_user    uuid NOT NULL REFERENCES auth.users (id) ON DELETE CASCADE,
  to_user      uuid NOT NULL REFERENCES auth.users (id) ON DELETE CASCADE,
  playlist_id  uuid REFERENCES public.playlists (id) ON DELETE CASCADE,
  status       text NOT NULL DEFAULT 'pending' CHECK (status IN ('pending', 'accepted', 'declined')),
  created_at   timestamptz NOT NULL DEFAULT now(),
  responded_at timestamptz
);
CREATE INDEX IF NOT EXISTS friend_requests_to_idx   ON public.friend_requests (to_user, status);
CREATE INDEX IF NOT EXISTS friend_requests_from_idx ON public.friend_requests (from_user, status);

ALTER TABLE public.friend_requests ENABLE ROW LEVEL SECURITY;
DROP POLICY IF EXISTS "friend_requests: see own" ON public.friend_requests;
CREATE POLICY "friend_requests: see own" ON public.friend_requests
  FOR SELECT USING (auth.uid() = from_user OR auth.uid() = to_user);
-- No insert/update policies: requests only change through the functions below.

-- Send a Blend request to @username.
CREATE OR REPLACE FUNCTION public.send_blend_request(p_username text)
RETURNS uuid
LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
DECLARE v_friend uuid;
BEGIN
  IF auth.uid() IS NULL THEN RAISE EXCEPTION 'Sign in first'; END IF;
  SELECT f.id INTO v_friend FROM public.find_user_by_username(p_username) f;
  IF v_friend IS NULL THEN RAISE EXCEPTION 'No Watermelon user with that username'; END IF;
  IF v_friend = auth.uid() THEN RAISE EXCEPTION 'That''s you'; END IF;
  -- They already asked you: accept theirs instead of sending a second one.
  IF EXISTS (SELECT 1 FROM public.friend_requests WHERE kind = 'blend' AND status = 'pending'
             AND from_user = v_friend AND to_user = auth.uid()) THEN
    RAISE EXCEPTION 'They already sent you a Blend request';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM public.friend_requests WHERE kind = 'blend' AND status = 'pending'
                 AND from_user = auth.uid() AND to_user = v_friend) THEN
    INSERT INTO public.friend_requests (kind, from_user, to_user) VALUES ('blend', auth.uid(), v_friend);
  END IF;
  RETURN v_friend;
END $$;

-- Invite @username to collaborate on one of your playlists.
CREATE OR REPLACE FUNCTION public.send_collab_request(p_playlist uuid, p_username text)
RETURNS uuid
LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
DECLARE v_owner uuid; v_friend uuid;
BEGIN
  IF auth.uid() IS NULL THEN RAISE EXCEPTION 'Sign in first'; END IF;
  SELECT user_id INTO v_owner FROM public.playlists WHERE id = p_playlist;
  IF v_owner IS NULL OR v_owner <> auth.uid() THEN
    RAISE EXCEPTION 'Only the owner can add people to this playlist';
  END IF;
  SELECT f.id INTO v_friend FROM public.find_user_by_username(p_username) f;
  IF v_friend IS NULL THEN RAISE EXCEPTION 'No Watermelon user with that username'; END IF;
  IF v_friend = auth.uid() THEN RAISE EXCEPTION 'That''s you'; END IF;
  IF EXISTS (SELECT 1 FROM public.playlist_collaborators WHERE playlist_id = p_playlist AND user_id = v_friend) THEN
    RAISE EXCEPTION 'Already a collaborator';
  END IF;
  UPDATE public.playlists
     SET is_collaborative = true,
         collab_code = coalesce(collab_code, substr(md5(random()::text || clock_timestamp()::text), 1, 12))
   WHERE id = p_playlist;
  IF NOT EXISTS (SELECT 1 FROM public.friend_requests WHERE kind = 'collab' AND status = 'pending'
                 AND from_user = auth.uid() AND to_user = v_friend AND playlist_id = p_playlist) THEN
    INSERT INTO public.friend_requests (kind, from_user, to_user, playlist_id)
    VALUES ('collab', auth.uid(), v_friend, p_playlist);
  END IF;
  RETURN v_friend;
END $$;

-- Accept or decline a request sent to you. Accepting a collaboration adds you to the playlist;
-- accepting a Blend lets the app create it (the server makes a copy for both people).
CREATE OR REPLACE FUNCTION public.respond_friend_request(p_id uuid, p_accept boolean)
RETURNS TABLE (kind text, from_user uuid, playlist_id uuid)
LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
#variable_conflict use_column
DECLARE r public.friend_requests;
BEGIN
  SELECT * INTO r FROM public.friend_requests fr WHERE fr.id = p_id;
  IF r.id IS NULL OR r.to_user <> auth.uid() THEN RAISE EXCEPTION 'Request not found'; END IF;
  IF r.status <> 'pending' THEN RAISE EXCEPTION 'Already answered'; END IF;
  IF p_accept AND r.kind = 'collab' THEN
    IF r.playlist_id IS NULL OR NOT EXISTS (SELECT 1 FROM public.playlists WHERE id = r.playlist_id) THEN
      RAISE EXCEPTION 'This playlist no longer exists';
    END IF;
    INSERT INTO public.playlist_collaborators (playlist_id, user_id) VALUES (r.playlist_id, auth.uid())
      ON CONFLICT DO NOTHING;
  END IF;
  UPDATE public.friend_requests
     SET status = CASE WHEN p_accept THEN 'accepted' ELSE 'declined' END, responded_at = now()
   WHERE id = p_id;
  RETURN QUERY SELECT r.kind, r.from_user, r.playlist_id;
END $$;

-- Pending requests to you (incoming = true) or from you (incoming = false), with names.
CREATE OR REPLACE FUNCTION public.my_friend_requests(p_incoming boolean)
RETURNS TABLE (id uuid, kind text, other_user uuid, other_name text, other_username text,
               other_avatar text, playlist_id uuid, playlist_name text, created_at timestamptz)
LANGUAGE sql SECURITY DEFINER SET search_path = public STABLE AS $$
  SELECT fr.id, fr.kind,
         CASE WHEN p_incoming THEN fr.from_user ELSE fr.to_user END,
         p.display_name, p.username, p.avatar_url,
         fr.playlist_id, pl.name, fr.created_at
    FROM public.friend_requests fr
    JOIN public.profiles p ON p.id = CASE WHEN p_incoming THEN fr.from_user ELSE fr.to_user END
    LEFT JOIN public.playlists pl ON pl.id = fr.playlist_id
   WHERE fr.status = 'pending'
     AND auth.uid() IS NOT NULL
     AND CASE WHEN p_incoming THEN fr.to_user ELSE fr.from_user END = auth.uid()
   ORDER BY fr.created_at DESC
   LIMIT 50;
$$;

-- Cancel a request you sent.
CREATE OR REPLACE FUNCTION public.cancel_friend_request(p_id uuid)
RETURNS void
LANGUAGE sql SECURITY DEFINER SET search_path = public AS $$
  DELETE FROM public.friend_requests WHERE id = p_id AND from_user = auth.uid() AND status = 'pending';
$$;

REVOKE ALL ON FUNCTION public.send_blend_request(text) FROM public;
REVOKE ALL ON FUNCTION public.send_collab_request(uuid, text) FROM public;
REVOKE ALL ON FUNCTION public.respond_friend_request(uuid, boolean) FROM public;
REVOKE ALL ON FUNCTION public.my_friend_requests(boolean) FROM public;
REVOKE ALL ON FUNCTION public.cancel_friend_request(uuid) FROM public;
GRANT EXECUTE ON FUNCTION public.send_blend_request(text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.send_collab_request(uuid, text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.respond_friend_request(uuid, boolean) TO authenticated;
GRANT EXECUTE ON FUNCTION public.my_friend_requests(boolean) TO authenticated;
GRANT EXECUTE ON FUNCTION public.cancel_friend_request(uuid) TO authenticated;
