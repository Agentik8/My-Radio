# My Radio

Android radio player. Add your own HTTP(S) audio stream URLs, station names, and optional artwork/logo URLs.

## Features
- Add, edit, and delete radio stations.
- Station list saved locally on the device.
- Play and pause.
- Optional station artwork loaded from its image URL.
- Seek bar appears enabled only when the stream exposes a finite duration and supports seeking. Most live radio streams are true live streams and cannot be rewound unless the provider supplies a time-shift/DVR stream.
- Debug APK built by GitHub Actions on every push to main.

## Build
Open this project in Android Studio or run `gradle assembleDebug` with Android SDK 35 and JDK 17.

APK: `app/build/outputs/apk/debug/app-debug.apk`

## Notes
Use direct stream URLs (MP3, AAC, HLS, etc.) that you are authorized to play. Some stations may block app playback, require headers, or provide an HTML page instead of an audio stream. The artwork field accepts a direct image URL.
