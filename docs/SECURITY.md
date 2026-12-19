# Security notes (v2.0 audit)

## Fixed in 2.0
See CHANGELOG.md: verified updates, HTTPS-only/system-CA-only for Halo's own services, no
backups, PIN lock-out, pinned CI action and redacted diagnostics (already in 1.x, now tested).

## Known and accepted (decisions for later)
| Item | Risk | Why it's not changed yet / options |
|---|---|---|
| Signing keystore is in the public repo (`app/glasstv-sideload.keystore`, password `android`) | Anyone could sign an APK that Android accepts as an update to Halo. The in-app updater now refuses anything that doesn't match GitHub's checksum for the real release, but an APK side-loaded by hand would still install over Halo. | Rotating the key means uninstalling Halo once (Android won't update across keys). Best done together with moving releases to a separate repo or making this one private. Held off by choice. |
| TMDB and Wyzie keys are built into the APK | They can be extracted from a public APK. Both are free, rate-limited keys tied to non-commercial use. | Fine for personal use. A small proxy would be needed to hide them if Halo is ever shared widely. |
| Provider logins are stored unencrypted in the app's private storage | Readable only with root or physical extraction; no longer leaves via backups. | Keystore encryption is possible, but a keystore reset (seen on some Fire OS updates) would wipe every login. Not worth the risk for a single-user TV. |
| Cleartext http and user certificates are allowed for IPTV providers | Provider traffic can be watched on the local network. | Most providers only offer http; some use their own certificates. Required for compatibility. |
| PINs are 4 digits (salted, 5,000× SHA-256) | Offline guessing is quick if the prefs file were extracted. | They are parental locks, not account passwords; the on-screen lock-out stops guessing at the TV. |
