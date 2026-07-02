# Watermelon Release Notes

## v1.0.47 (versionCode 48)
**Date:** 2026-07-03

### ✨ Features & Improvements
- **Payments**: Completely removed Razorpay and integrated Cashfree Payments for Premium subscriptions.
- **Premium UI**: Entirely revamped the Premium dashboard UI with new gold gradients, badges, and smooth animations.
- **Ad-Free Experience**: Premium users now have all ads (banners, interstitials, and audio ads) 100% disabled across the entire app.
- **Notifications**: Replaced the default engagement notification tone with a custom Minecraft sound effect. Notification channels have been bumped to v4 to enforce the new sound for existing users.

### 🐛 Bug Fixes
- **Downloads**: Fixed GitHub Actions CI pipeline to correctly upload release APKs automatically, replacing the broken upload paths.
- **Updates**: Fixed the in-app updater and website API to fetch releases from the `/releases` endpoint instead of `/releases/latest` to correctly detect pre-releases.
- **API Backend**: Fixed a bug where the API was only counting downloads for the latest release instead of summing across all historical releases.
- **Web**: Fixed broken "Download APK" links on the website to pull the true `browser_download_url` dynamically.
- **Web**: Automated the web Changelog page to load in real-time from GitHub releases.
- **Web**: Leaderboard and Stats pages now properly force dynamic rendering, ensuring numbers are always real-time instead of stale cache.

---

## v1.0.21 (versionCode 22)
**Date:** 2026-06-19

### 🎨 UI Improvements
- **Home Screen**: Removed hardcoded white box containers from Bollywood, Hollywood, Pop, Rock, Classical sections — now follows theme colors properly
- **Home Screen**: Removed excessive left/right padding — song rows swipe edge-to-edge
- **Radio**: Fixed "← India" / "← Language" back navigation being pushed down — now sits directly below tabs
- **Update Dialog**: Redesigned with gradient header, version badge pill, scrollable changelog, rounded progress bar, and side-by-side action buttons

### 🐛 Bug Fixes
- **In-App Updater**: Fixed update checker pointing to old personal repo (`SatyamPote/Watermelon-apk`) instead of org repo (`watermelon-music/Watermelon-apk`) — this is why update notifications were never showing
- **Theme Switching**: Themes now apply correctly via `Activity.recreate()`

---

## v1.0.18 (versionCode 19)
**Date:** 2026-06-19

### 🐛 Bug Fixes
- **Login**: Fixed "HTTP request localhost" error — CI builds now inject Supabase/API secrets into `local.properties` from GitHub Secrets
- **Build**: Added missing Timber dependency to `feature-auth` module

---

## v1.0.14 (versionCode 15)
**Date:** 2026-06-19

### 🐛 Bug Fixes
- **Login / Sign-in**: Fixed generic "Something went wrong" error — app now shows the **real reason** login failed (wrong password, unverified email, network error, rate limit, etc.)
- **Sign-up**: Fixed silent failure when passwords don't match — now shows clear inline error message
- **Sign-up**: Fixed navigation not working after successful registration — app now correctly navigates to the email verification screen
- **Sign-up / Login**: Added input validation — empty fields are caught immediately before hitting the server
- **Startup**: Removed `updateYoutubeDL()` call from app startup — this was causing slow launches and potential ANR on some devices
- **Home refresh**: Added `refresh()` function to HomeViewModel — home screen can now be manually refreshed

### 🔒 Production Hardening
- Added release signing configuration to `app/build.gradle.kts`
- Added comprehensive ProGuard / R8 rules for all libraries (Hilt, Supabase, Firebase, Razorpay, OkHttp, Media3, Coil, YoutubeDL, NewPipe, Kotlin serialization)
- Timber debug logs (`d`, `v`, `i`) are stripped from release builds via ProGuard

---

## v1.0.13 (versionCode 14)
- Telegram `/refresh` command for remote home catalog refresh
- Daily auto-refresh at 5:30 AM IST
- Release signing with debug keystore for consistent installs
- Repository migration to watermelon-music organization

---

## v1.0.12 (versionCode 13)
- Home screen recommendations & queue improvements
- Image quality improvements (maxresdefault thumbnails with hqdefault fallback)

## v1.0.11 (versionCode 12)
- SMTP / email transactional setup via Resend API
- Email verification flow improvements

## v1.0.10 (versionCode 11)
- Initial CI/CD pipeline on GitHub Actions
- Premium subscription via Razorpay
- Download manager
