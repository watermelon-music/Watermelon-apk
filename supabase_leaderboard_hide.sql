-- Hide chosen accounts from every public leaderboard (app, website, API).
-- They still count in totals and still appear in the Telegram admin bot.
-- Safe to run more than once.

ALTER TABLE public.profiles
  ADD COLUMN IF NOT EXISTS hide_from_leaderboard boolean NOT NULL DEFAULT false;

-- Same columns as before; only the WHERE clause gains the new condition.
CREATE OR REPLACE VIEW public.leaderboard_global AS
SELECT
  id AS user_id,
  username,
  display_name,
  avatar_url,
  xp_total,
  xp_level,
  rank_tier,
  streak_days,
  hours_listened,
  songs_completed,
  ROW_NUMBER() OVER (ORDER BY xp_total DESC) AS rank_position
FROM public.profiles
WHERE is_banned = FALSE AND hide_from_leaderboard = FALSE
ORDER BY xp_total DESC;

CREATE OR REPLACE VIEW public.leaderboard_streaks AS
SELECT
  id AS user_id,
  username,
  display_name,
  avatar_url,
  streak_days,
  longest_streak,
  ROW_NUMBER() OVER (ORDER BY streak_days DESC) AS rank_position
FROM public.profiles
WHERE is_banned = FALSE AND hide_from_leaderboard = FALSE
ORDER BY streak_days DESC;

-- To hide yourself: use the Telegram bot (/user your@email → "Hide from leaderboard"),
-- or run:  UPDATE public.profiles SET hide_from_leaderboard = true WHERE email = 'your@email';
