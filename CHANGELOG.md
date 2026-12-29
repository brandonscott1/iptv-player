# Changelog

## 2.1 – Subtitles missing lines

- **Fixed:** with a full and a "forced" (foreign speech only) track in the video, the forced one was shown, because files
  mark it as the default and the player library puts that first (`SubtitleTracks`, checked against the library itself).
- **Fixed:** any subtitle track in the video, in any language, stopped Halo looking online. Every `.ts` file claims to have one.
- A track that turns out to be partial without saying so is noticed within two minutes and replaced with the full one online.
- One disc of a two-disc film no longer counts as full subtitles. If nothing complete is found, Halo says so.
- Checked with 44 real files (58,652 lines): Halo's own reading and timing of online subtitles loses none.

## 2.1 – Missing episodes

- **Fixed (since build 139):** an episode given the same link as another one was hidden. Only exact repeats are now.
- An episode the provider numbered wrongly, or labelled with the wrong season, goes in the gap it belongs in (`placeEpisodes`).
- A season with a gap says so beside the episode count. Diagnostics has the provider's own titles either side of it.
- With a gap, the episode list is checked again after 30 minutes rather than 6 hours.

## 2.1 – Crash review and lighter start-up

- **Start-up:** the library update no longer starts the moment Halo opens. It waits until the remote has been still
  for a while and nothing is playing (sooner if the library is over a day old), and runs at low priority. Channel logos
  are no longer re-matched at every start, and the title index is ~20 times quicker (`TitleKeys`, checked against the
  full rules). Up Next, Because you watched and artwork look-ups start once Home has settled.
- **Crashes fixed:** series with an episode listed twice; repeated cast members, collections, or films sharing a name
  with no poster; stream types Halo has no player for; errors in screen work (`SafeEffect`, `safeState`,
  `rememberSafeScope` replace the Compose originals, which close the app on any error); a failed button press.
- **Library:** an update that fails, runs out of memory or finds the provider offline keeps what you had, channels included.
- **Films and Series** make their cards as they scroll into view instead of building a list of the whole library.
- **If it does crash:** Halo notes where, then reopens itself (once a minute at most). After a freeze or a
  memory kill it asks Android why it closed and shows that next time.
- **Tests:** `CrashTest` opens every screen with bad data, then presses random buttons while the library changes
  underneath. It must pass before a build is published.

## 2.1.130

- **Fixed the memory leak** behind the lag, dropped frames and crashes: lookup tables kept up to
  three replaced libraries in memory (~100 MB each on a 138,000-title provider). Measured with a
  library that size: 136/238/339/441 MB over successive updates before, a steady 136 MB after.
- Starting a video stops a library update and drops its working copy (it restarts afterwards).
- Refreshes reuse unchanged items; title matching uses ~1 MB instead of ~23 MB; the background
  check no longer queues a job per title.
- MemoryTest guards against the leak returning.

## 2.1 (builds 122+)

### Playback
- **Frame-rate matching for live TV:** live streams rarely state their frame rate, so Halo
  measures it from the first frames (UK channels → 50 Hz). Films still use the file's own rate.
- **Sleep timer** (30/60/90/120 min) in the film player and in a channel's options; a minute's
  warning, then it pauses.
- Memory fixes from 2.0.115–120: library updates wait until playback stops, a capped video buffer,
  a longer sound buffer, and caches cleared when a video starts.

### Finding things
- **Programme reminders** from the Guide, with a "Watch / Dismiss" card a minute before.
- **Ranked search:** exact names, then starts-with, then word matches, most popular first;
  accents and punctuation ignored.
- Titles written in capitals are tidied ("YOU CAN SEE EVERYTHING" → "You Can See Everything");
  acronyms stay. Continue Watching uses clean names.

### Start-up
- The library appears before the guide finishes loading, and Home shows last time's carousel
  straight away. Opening something too early waits for the library instead of "not available".
- A failed or empty library refresh keeps the films and series you had.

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
