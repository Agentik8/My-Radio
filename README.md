# My Radio 2.0

A lightweight Android radio player for user-supplied HTTP(S) streams.

## Features
- Add, edit, and delete up to 200 radio stations.
- Local station storage; Android cloud/device backup is disabled for app data.
- Background playback through a foreground media service and Android MediaSession.
- Play/pause, previous/next, cyclic station navigation, and optional station artwork.
- ICY track metadata and a bounded local recent-track history.
- Optional diagnostic journal with a 300-line limit; stream URLs and authentication tokens are not written to the journal.
- No advertising SDK, analytics SDK, account system, or application backend.
- Audio focus is not requested; playback can coexist with other audio apps.
- Seek controls are enabled only when the stream exposes a finite seekable timeline.

## Network and privacy
- HTTPS is recommended.
- HTTP streams remain supported because many user-provided radio stations still publish only HTTP. Saving an HTTP station requires an explicit confirmation because the stream is not encrypted.
- Station URLs are redacted in the station list. The full URL is retained locally because it is required to play the station.
- Typing a URL does not trigger a network request or remote station-name lookup. If the name is omitted, it is generated locally from the host name.
- Artwork URLs must use HTTP or HTTPS and are length-limited.
- App data backup is disabled. Uninstalling the app or clearing its data removes the locally stored station list and history.

## Build
Requires JDK 17, Gradle 9.4.1, and Android SDK platform 37 / build-tools 36.0.0.

Debug build:
```sh
gradle --no-daemon assembleDebug
```

Release build requires a persistent signing keystore. Set:
- `ANDROID_KEYSTORE_PATH`
- `ANDROID_KEYSTORE_PASSWORD`
- `ANDROID_KEY_ALIAS`
- `ANDROID_KEY_PASSWORD`

Then run:
```sh
gradle --no-daemon assembleRelease
```

The GitHub Actions release workflow expects the corresponding repository secrets:
- `ANDROID_KEYSTORE_BASE64` — base64-encoded keystore file
- `ANDROID_KEYSTORE_PASSWORD`
- `ANDROID_KEY_ALIAS`
- `ANDROID_KEY_PASSWORD`

A release is published only when a `v*` tag is pushed. Pull-request builds receive read-only repository permissions and produce a debug artifact only. Previous GitHub Releases are not deleted.

## Supported streams
Use direct stream URLs (MP3, AAC, HLS, etc.) that you are authorized to play. Some stations may require headers or may return an HTML page instead of audio. The artwork field accepts a direct image URL.
