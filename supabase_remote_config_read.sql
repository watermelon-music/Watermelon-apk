-- Lets the app read the bot's switches (maintenance, disable YouTube/Audius/Jamendo).
-- Until now "block all" hid the row from the app, so the bot's buttons had no effect in it.
-- Only reading is opened; changing the switches still needs the server key (the bot).
drop policy if exists "RemoteConfig: block all" on public.remote_config;
drop policy if exists "RemoteConfig: anyone can read" on public.remote_config;
create policy "RemoteConfig: anyone can read" on public.remote_config
  for select to anon, authenticated using (true);
grant select on public.remote_config to anon, authenticated;
