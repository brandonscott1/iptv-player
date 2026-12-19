# Halo (GlassTV)

IPTV player for Fire TV (Fire TV Stick 4K / 4K Max), built with Kotlin, Jetpack Compose and Media3.

**Version 2.0** – see [CHANGELOG.md](CHANGELOG.md) and [docs/SECURITY.md](docs/SECURITY.md).

## v1 features
- **Providers:** Xtream Codes logins and M3U playlists (with XMLTV guides), in priority order.
- **Multi-provider failover:** the same channel (or film) found on several providers is merged into one entry. If the playing source errors or stalls for 10 s, playback switches to the next provider automatically.
- **Screens:** Home, Live TV (channel list + banner), Guide, Films, Series, Search, Settings.
- **Continue Watching** and watched ticks for films and episodes.

## Remote controls
| Where | Key | Action |
|---|---|---|
| Live, full screen | ▲ / ▼ (or CH+/CH−) | Next / previous channel |
| Live, full screen | OK | Show banner (OK on the channel chip opens the list) |
| Live, full screen | ◀ / Back | Channel list |
| Live, channel list | OK / → / ☰ | Watch / full screen / toggle favourite |
| Films & series | OK · ◀ · ▶ | Play/pause · −10 s · +30 s |

## Install on Fire TV
Each push to `main` builds an APK in GitHub Actions and attaches it to the **Latest build** release as `GlassTV.apk`.
1. On the Fire TV: Settings → My Fire TV → Developer options → turn on **Install unknown apps** for Downloader (or **ADB debugging**).
2. Download `GlassTV.apk` and install it (Downloader app, or `adb install -r GlassTV.apk`).

The APK is always signed with the same sideload key (`app/glasstv-sideload.keystore`), so new builds install over the old one.
