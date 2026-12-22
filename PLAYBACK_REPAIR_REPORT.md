# Watermelon Music — Playback Repair: final report

Date: 2026-12-22 · Tested on a Samsung Galaxy S25 Ultra (Android 16) with debug builds · Nothing published or deployed.

Statuses: **FIXED AND VERIFIED** (seen working on the phone) · **IMPLEMENTED BUT NEEDS DEVICE TESTING** (built and unit-tested, not fully exercised on a phone) · **NOT IMPLEMENTED — WITH REASON**.

| # | Area | Status | Evidence / what's left |
|---|------|--------|------------------------|
| 1 | Songs stopping after 10–20 s | FIXED AND VERIFIED | Requests use a closed byte range (`range=0-<clen-1>`); YouTube started rejecting open-ended ranges with 403 on 2026-12-22. Recovery retries no longer loop. Chaleya, Co2, Kesariya, Tum Hi Ho played past the old cut-off. |
| 2 | Imported local audio | FIXED AND VERIFIED | "Open with Watermelon" for audio files and "Import from your phone" (pick songs, or .m3u/.m3u8/.pls). Verified: Cheri Cheri Lady opened from Files (title, artist, cover, length); an .m3u matched Co2 on the phone and Tum Hi Ho online; a picked song still played after the app was force-closed and reopened. A full phone reboot wasn't tested. |
| 3 | Fast downloads, duplicate detection | FIXED AND VERIFIED | 5-song playlist downloaded in under 10 s (reuses cached audio); tapping Download again said "All 5 songs are already downloaded" and fetched nothing. |
| 4 | Metadata and artwork | FIXED AND VERIFIED | Metadata shows immediately; songs without a cover (e.g. from playlist files) now use the matched video's thumbnail in the player and Continue Listening (verified with Tum Hi Ho). |
| 5 | Recommendations / autoplay: music only | IMPLEMENTED BUT NEEDS DEVICE TESTING | All three autoplay sources (YouTube "Up next", daily mix, search engine) and a final check use the music filter (no podcasts, trailers, interviews, vlogs, shorts, hour-long mixes). Unit test `MusicOnlyAutoplayTest`. Not observed over a long autoplay session. |
| 6 | Blend | IMPLEMENTED BUT NEEDS DEVICE TESTING | Device-first: the phone builds the mix (shared songs first, then alternating, music only, no duplicates), refreshes every 7 days in the background, deletion removes it for both people, both profile photos shown. "From <playlist>" in the player verified. Needs a two-account test. |
| 7 | Download an entire playlist | FIXED AND VERIFIED | "My top tracks playlist": progress card (total / already downloaded / completed / remaining), finished 5 of 5. Cancel and retry not exercised. |
| 8 | Collaborative playlists | FIXED AND VERIFIED (by the owner) | Owner adds a friend by @username (or invite link) from the people icon next to Share; the owner confirmed it works after running `supabase_people_lookup.sql`. Cause of the earlier "private"/"Only you so far": profiles are readable only by their owner, so friends' profiles came back empty; lookups now go through functions that return public fields only. |
| 9 | Streaming quality (Auto/Low/Medium/High/Maximum) | FIXED AND VERIFIED | Settings → Streaming quality. Low → itag 139 (48 kbps), Medium → itag 250 (70 kbps), both played. Auto on mobile data, High and Maximum not tested on their own. |
| 10 | Default music player + Google Assistant | FIXED AND VERIFIED (intents) | Android lists Watermelon in "Open with" for audio; the app never forces itself to be the default. Assistant's play-from-search intent with "Kesariya" found the song and played it. A spoken Assistant request wasn't tested. |
| 10b | MediaLibraryService (browse from Android Auto, car, watch) | NOT IMPLEMENTED — WITH REASON | Voice "play X on Watermelon" works through the play-from-search intent. The play queue lives in the player screen's ViewModel; a car plays with no screen open, so browsing needs the queue moved into PlaybackService — a rewrite of the just-repaired playback path, and it can't be tested here without Android Auto developer mode and a head unit. |
| 10c | Bixby | NOT IMPLEMENTED — WITH REASON | Bixby doesn't use Google's media intents and has no public API for third-party music apps without a Samsung partnership. Google Assistant support doesn't enable Bixby. |
| 11 | Home order | FIXED AND VERIFIED | Continue Listening first, then Made for You, then Top Hits. Continue Listening resumes where the song stopped. |
| 12 | Regression | DONE | `gradlew testDebugUnitTest`: 39 tests, 0 failures. Debug build installs and runs. |

## Also done in this round
- Imports: JioSaavn (verified), and only songs are kept from imports (podcasts and videos are skipped). Amazon Music and SoundCloud: **not implemented**, because both need private API keys; their public pages don't contain playlist data.
- Ads: rewarded videos give 10 ad-free minutes each, and these stack. Ad breaks follow a 3 → 5 → 10 minute pattern while the app is open, with a 5-second "Skip / Watch now" intro, never in the background. The ad-free chip was verified; a scheduled break was **not** observed on the phone.
- Home "Create New Playlist" (add-to-playlist sheet) now works; removed the unused Downloads stub.
- New UI uses the theme's own surface and accent colours.
- Holiday hat and snowfall were added, then removed at the user's request.

## Added after the report (2026-12-22)
- Each account's data stays separate: logout clears likes, history, Made for You, playlists; signing in restores the account's last 14 days of plays (verified: 50 plays restored).
- Blend: server gives both people their own copy (pushed, live). Ishu's Blend must be created again to get it; not yet confirmed working.
- Playlist header: a nature scene drawn per playlist instead of the 4-cover collage (verified on 5 playlists).
- No hard-coded server addresses left in app code (manifest keeps the link host, as Android requires).
- The "cancelled" release runs were cancelled manually from the owner's GitHub account.

- Blend can also be started with a friend's @username.
- Remaining Library and playlist sheets, dialogs, fields and buttons use the theme colours.

## Needs the owner
1. Run `supabase_collaborative_playlists.sql` in Supabase → SQL Editor (the Blend and JioSaavn migrations are already run).
2. Two-account checks: a Blend (both photos, delete on one phone removes it from the other) and a collaborative playlist (invite, add a song from each side, leave).
3. Publishing: pushing to `main` builds and publishes an APK. Nothing has been pushed; recent release runs ended "cancelled" and haven't been investigated.
4. Music permission: it's only requested when importing a playlist file; it can be turned off in Android settings.
