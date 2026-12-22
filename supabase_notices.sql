-- Notices for the bell: "X deleted your Blend", "X left your playlist", "X deleted a playlist you
-- collaborate on". The server works out who to tell, so nobody can send notices to strangers.
-- Safe to run more than once.

CREATE TABLE IF NOT EXISTS public.user_notices (
  id            uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  to_user       uuid NOT NULL REFERENCES auth.users (id) ON DELETE CASCADE,
  from_user     uuid REFERENCES auth.users (id) ON DELETE SET NULL,
  kind          text NOT NULL CHECK (kind IN ('blend_deleted', 'collab_left', 'collab_deleted')),
  playlist_name text,
  created_at    timestamptz NOT NULL DEFAULT now(),
  read_at       timestamptz
);
CREATE INDEX IF NOT EXISTS user_notices_to_idx ON public.user_notices (to_user, read_at);

ALTER TABLE public.user_notices ENABLE ROW LEVEL SECURITY;
DROP POLICY IF EXISTS "user_notices: see own" ON public.user_notices;
CREATE POLICY "user_notices: see own" ON public.user_notices FOR SELECT USING (auth.uid() = to_user);

-- Call just BEFORE deleting a Blend, deleting a collaborative playlist, or leaving one.
CREATE OR REPLACE FUNCTION public.notify_playlist_exit(p_playlist uuid)
RETURNS integer
LANGUAGE plpgsql SECURITY DEFINER SET search_path = public AS $$
DECLARE
  me uuid := auth.uid();
  v_owner uuid;
  v_name text;
  v_partner uuid;
  n integer := 0;
BEGIN
  IF me IS NULL THEN RETURN 0; END IF;
  SELECT user_id, name INTO v_owner, v_name FROM public.playlists WHERE id = p_playlist;

  -- A Blend: tell the friend.
  SELECT CASE WHEN b.user_a = me THEN b.user_b ELSE b.user_a END INTO v_partner
    FROM public.blends b
   WHERE b.deleted_at IS NULL
     AND (b.playlist_a = p_playlist OR b.playlist_b = p_playlist)
     AND me IN (b.user_a, b.user_b)
   LIMIT 1;
  IF v_partner IS NOT NULL THEN
    INSERT INTO public.user_notices (to_user, from_user, kind, playlist_name) VALUES (v_partner, me, 'blend_deleted', v_name);
    RETURN 1;
  END IF;

  IF v_owner IS NULL THEN RETURN 0; END IF;

  IF v_owner = me THEN
    -- Owner deletes a collaborative playlist: tell every collaborator.
    INSERT INTO public.user_notices (to_user, from_user, kind, playlist_name)
    SELECT c.user_id, me, 'collab_deleted', v_name FROM public.playlist_collaborators c
     WHERE c.playlist_id = p_playlist AND c.user_id <> me;
    GET DIAGNOSTICS n = ROW_COUNT;
  ELSIF EXISTS (SELECT 1 FROM public.playlist_collaborators WHERE playlist_id = p_playlist AND user_id = me) THEN
    -- A collaborator leaves: tell the owner and the other collaborators.
    INSERT INTO public.user_notices (to_user, from_user, kind, playlist_name)
    SELECT u, me, 'collab_left', v_name FROM (
      SELECT v_owner AS u
      UNION
      SELECT c.user_id FROM public.playlist_collaborators c WHERE c.playlist_id = p_playlist AND c.user_id <> me
    ) t;
    GET DIAGNOSTICS n = ROW_COUNT;
  END IF;
  RETURN n;
END $$;

-- Unread notices for the bell, newest first.
CREATE OR REPLACE FUNCTION public.my_notices()
RETURNS TABLE (id uuid, kind text, from_name text, from_avatar text, playlist_name text, created_at timestamptz)
LANGUAGE sql SECURITY DEFINER SET search_path = public STABLE AS $$
  SELECT n.id, n.kind, coalesce(nullif(p.display_name, ''), '@' || p.username, 'Someone'), p.avatar_url, n.playlist_name, n.created_at
    FROM public.user_notices n
    LEFT JOIN public.profiles p ON p.id = n.from_user
   WHERE n.to_user = auth.uid() AND n.read_at IS NULL
   ORDER BY n.created_at DESC
   LIMIT 50;
$$;

CREATE OR REPLACE FUNCTION public.clear_notices(p_ids uuid[])
RETURNS void
LANGUAGE sql SECURITY DEFINER SET search_path = public AS $$
  UPDATE public.user_notices SET read_at = now() WHERE to_user = auth.uid() AND id = ANY (p_ids) AND read_at IS NULL;
$$;

REVOKE ALL ON FUNCTION public.notify_playlist_exit(uuid) FROM public;
REVOKE ALL ON FUNCTION public.my_notices() FROM public;
REVOKE ALL ON FUNCTION public.clear_notices(uuid[]) FROM public;
GRANT EXECUTE ON FUNCTION public.notify_playlist_exit(uuid) TO authenticated;
GRANT EXECUTE ON FUNCTION public.my_notices() TO authenticated;
GRANT EXECUTE ON FUNCTION public.clear_notices(uuid[]) TO authenticated;
