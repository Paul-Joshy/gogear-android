# GoGear Classic (Android)

A standalone, zero-dependency classic iPod / Philips GoGear Click Wheel media player for Android—designed for pure, distraction-free offline consumption.

## Features
- **Pure Click Wheel UI:** LCD touch is disabled; navigate exclusively with the tactile scroll wheel (18° discrete detents, synthesized mechanical click sound, haptic feedback).
- **100% Standalone & Offline:** Scans local Music (MP3, M4A, FLAC, OGG, OPUS, WAV) and Videos (MP4, MKV, WEBM) via Android `MediaStore`—no Termux, MPD, or external players required.
- **Music & Video:**
  - `Artists` (Albums drill-down + flat song list)
  - `Albums` (Artists drill-down + song list)
  - `Tracks`
  - `Playlists` (`.m3u` playlists + built-in **Genius Mixes** using local play frequency & transition order)
  - `Videos` (plays inside the LCD with background playback, resume timestamps, and wheel scrubbing)
- **Audio Output & Earpiece Mode:** Switch between Phone Speakers, Bluetooth, Wired Earphones, and **Call Earpiece** (with automatic proximity sensor screen-off!).
- **Pro-User Config:** Customize via `config.json` in the app's external files directory, and drop `.m3u` playlists into `playlists/`.
- **5 Built-in Themes:** GoGear Navy, Classic Silver, Classic Black, Gruvbox Term, Matrix Term.

## Build
Requires JDK 17 and Android SDK (`build-tools/36.1.0` + `platforms/android-36.1`):
```bash
./build-apk.sh
```
Produces `GoGear-Standalone.apk` (~45 KB, zero third-party dependencies, F-Droid friendly).

## License
MIT
