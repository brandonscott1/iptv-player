# Changelog

## 2.0 (builds 103+)

The first 2.x release: a full audit of the app for security, performance and reliability.

### Security
- **Verified updates.** Before installing, an update must match the SHA-256 that GitHub
  publishes for the file, be Halo (same package), not be older than the installed build and be
  signed with the same key. Only https download links are accepted, and leftover downloads are deleted.
- **Stricter connections to Halo's own services.** GitHub, TMDB, Wyzie and the intro databases
  are HTTPS-only and trust only the system's certificates, so a user-installed certificate can't
  intercept updates or lookups. IPTV providers still work over http.
- **No backups of logins.** `allowBackup=false` plus data-extraction rules: no adb backup, cloud
  backup or Android 12+ device transfer of provider logins, profiles or PINs.
- **PIN lock-out.** After 5 wrong PINs a profile locks for 30s, doubling up to 15 minutes. The lock
  survives restarting Halo.
- **CI:** the third-party release action is pinned to a commit.

### Performance
- **Baseline profile.** Halo's code, OkHttp, Coil and Media3 are compiled ahead of time when the
  APK is installed (ProfileInstaller), so screens are smooth from the first launch.
- Home, Guide and Live no longer recompose on every pixel of scrolling.
- The saved library is tidied once per copy instead of on every start.
- Up to 10 downloads at once per server (was 5), so posters fill in faster.
- Diagnostics log and watch progress are written on background threads.
- The HTTP cache is kept under 250 MB (oldest first).
- Media3 1.5.1 → 1.6.1 (MPEG-TS/WebVTT fixes); the player falls back to another decoder if one fails.
- R8 now optimises the whole app (the data layer was excluded since the days of Java
  serialisation); class names are kept so Diagnostics reports stay readable.

### Reliability
- An unexpected error in background library or playback work is logged in Diagnostics instead
  of closing Halo.
- Saves of the library and of the kids checks can't overlap.
- Subtitle downloads over 8 MB are refused.
- Diagnostics shows how long Halo took to show your library after launch.

### Features
- **Version 2.0.<build>**, shown in Settings.
- **What's new** after an update (from the release notes), and a one-off notice when a newer
  build is available.
- Settings rows say what selecting them does (Open, Switch, Refresh, Reset, Check/Install), and
  App update checks again when selected.
- **Match frame rate**, **hold to fast-scroll**, **Because you watched** rotation, the clearer
  progress bar, genre tile pictures, stricter collections and film universes (from the builds just before 2.0).

### Quality
- Lint runs on every build (report published next to the screenshots); CI checks the baseline
  profile is in the APK.
- New tests: update parsing and checksums, PIN lock-out, log redaction, frame-rate choice and cache trimming.
