<div align="center">
  <img src="android/res/mipmap-xxhdpi/ic_launcher.png" alt="ytm-rs Android icon" width="96">
  <h1>ytm-rs Android</h1>
  <p><strong>Native Rust YouTube Music client ported to Android — fast, lightweight, and Material/Metrolist-inspired.</strong></p>
  <p>Android port of <a href="https://github.com/grapedjuice/ytm-rs">grapedjuice/ytm-rs</a> built with Rust, egui, rodio/AAudio, JNI, and a universal APK (<code>arm64-v8a</code> + <code>armeabi-v7a</code>).</p>

  <p>
    <a href="https://github.com/zgabas/ytm-rs-android/releases/latest"><img src="https://img.shields.io/github/v/release/zgabas/ytm-rs-android?style=flat-square&color=ff4e45" alt="Latest release"></a>
    <a href="https://github.com/zgabas/ytm-rs-android/releases"><img src="https://img.shields.io/github/downloads/zgabas/ytm-rs-android/total?style=flat-square&color=ff4e45" alt="Downloads"></a>
    <img src="https://img.shields.io/badge/Android-8.0%2B%20(arm64%20%7C%20armv7)-3ddc84?style=flat-square&logo=android&logoColor=white" alt="Android 8.0+ Universal">
    <a href="LICENSE"><img src="https://img.shields.io/github/license/zgabas/ytm-rs-android?style=flat-square&color=333" alt="License: GPL-3.0"></a>
  </p>

  <p>
    <a href="https://github.com/zgabas/ytm-rs-android/releases/latest">Download APK</a> ·
    <a href="#android-port-highlights">Android Features</a> ·
    <a href="#installation-android">Installation</a> ·
    <a href="#building-for-android">Build from Source</a> ·
    <a href="https://github.com/grapedjuice/ytm-rs">Upstream ytm-rs</a>
  </p>
</div>

## About This Port

**ytm-rs Android** brings the native Rust desktop client [`grapedjuice/ytm-rs`](https://github.com/grapedjuice/ytm-rs) directly to Android devices — including older 32-bit `armeabi-v7a` phones (e.g. Exynos 850) and modern 64-bit `arm64-v8a` devices — inside a single universal signed APK without Electron or a browser-wrapped player.

<p align="center">
  <img src="docs/readme/v3/hero.webp" alt="Upstream ytm-rs theme & synced lyrics preview" width="100%">
</p>

## Table of Contents

- [Android Port Highlights](#android-port-highlights)
- [Core ytm-rs Features](#core-ytm-rs-features)
- [Installation (Android)](#installation-android)
- [Usage Tips](#usage-tips)
- [Building for Android](#building-for-android)
- [Upstream Desktop Builds](#upstream-desktop-builds)
- [Notes](#notes)
- [License & Copyright](#license--copyright)
- [Acknowledgements](#acknowledgements)

## Android Port Highlights

- **Universal ABI APK (`arm64-v8a` + `armeabi-v7a`):** runs on both 64-bit and 32-bit Android 8.0+ (`minSdkVersion 26`, `targetSdkVersion 35`) devices.
- **Mobile-first UI (Metrolist-inspired):**
  - **Bottom Navigation Bar:** quick switching between **Home**, **Explore**, **Library**, and **Settings**, respecting Android status bar and gesture navigation insets.
  - **Elevated Slide-out Playlist Drawer:** opaque rounded drawer with full-width playlist names, swipe/scrim dismissal, and instant close on selection.
  - **Compact Mobile Player Bar:** full readable track title and artist alongside cover art, quick **Like (❤️)** button, playback controls, and queue toggle — tap the bar for full-screen **Now Playing**.
  - **Responsive Pages & Grouped Settings:** 2-column mobile carousels/grids, stacked album/playlist headers, adaptive artist banners, and Material-style rounded Settings cards with desktop-only options hidden on Android.
- **Android `MediaSession` & Foreground Playback Service:**
  - Persistent `Notification.MediaStyle` controls on the notification shade and lock screen with album art, seekable progress bar, **Previous / Play-Pause / Next**, and a **Like / Unlike (❤️)** custom action button.
- **Native Android WebView Sign-In:**
  - Built-in `LoginWebViewActivity` supporting both **Google (YouTube Music)** accounts and **Spotify** session login for playlist transfers & sync.

## Core ytm-rs Features

- **Home, Explore, Search & Library:** Listen again, Quick picks, mixes, charts, Liked Music, saved albums/playlists, history, uploads, and optional podcasts.
- **Audio & DSP:** Native audio via `rodio`/AAudio (`Opus` up to ~256 kbps with YouTube Premium, ~130 kbps without), gapless playback, crossfade, volume normalization, 10-band equalizer with presets, playback speed, and SponsorBlock segment skipping.
- **Karaoke Synced Lyrics & 30 Themes:** Word-by-word Better Lyrics rendering, romanization, translations, timing offsets, animated shader backgrounds, and 30 built-in themes (Material 3, Apple Music, Spicy, Spinning Record, reCover, Fluent, and more).
- **Listen Together (Jam):** Synchronized listening sessions with friends over code/link.
- **Spotify Playlist Transfer & Auto-Sync:** Bring playlists and Liked Songs from Spotify into YouTube Music and keep them synced (**Settings › Connections**).
- **Offline Downloads, Last.fm & ListenBrainz:** Download tagged `.m4a` / `.opus` tracks locally and scrobble plays automatically.

## Installation (Android)

1. Download **`ytm-rs-universal.apk`** from the [latest release](https://github.com/zgabas/ytm-rs-android/releases/latest).
2. Open the `.apk` on your Android device (Android 8.0+) and allow installing from unknown sources if prompted.
3. Grant the notification permission when starting playback so lock-screen controls and the notification player appear properly.
4. Go to **Settings › Account › Sign in with Google** to load your feed, library, and likes.

> Or install via ADB from a PC:
> ```sh
> adb install -r ytm-rs-universal.apk
> ```

## Usage Tips

| To… | Do this |
| --- | --- |
| **Sign in (YouTube Music)** | **Settings › Account › Sign in with Google** (opens native Android WebView login). |
| **Sync / Transfer from Spotify** | **Settings › Connections › Transfer from Spotify**, sign in to Spotify or paste a public playlist link, and enable auto-sync. |
| **Like from Notification Bar** | Start playing any track, expand the media player in your notification shade or lock screen, and tap the **❤️** button. |
| **Open Now Playing / Lyrics / Queue** | Tap the bottom mini-player bar (or swipe up) for synced lyrics & artwork; tap the queue icon on the right for **Up next**. |
| **Open Playlists Drawer** | Tap the **≡** menu icon at the top-left. |
| **Change Theme & Accent** | **Settings › Themes** or **Settings › Appearance**. |

## Building for Android

### Prerequisites

- [Rust](https://rustup.rs/) with Android targets:
  ```sh
  rustup target add aarch64-linux-android armv7-linux-androideabi
  cargo install cargo-ndk
  ```
- **Android SDK** (`platforms;android-35`, `build-tools;35.0.1`) & **NDK 27** (`ndk;27.3.13750724`)
- **JDK 17**, **LLVM (`libclang`)** (for `rquickjs` bindgen), and on Windows the GNU toolchain (`stable-x86_64-pc-windows-gnu` + MinGW-w64 / WinLibs).

### Compile Universal Release APK (Windows PowerShell)

```powershell
# 1. Build native Rust libraries for arm64-v8a and armeabi-v7a
cargo +stable-x86_64-pc-windows-gnu ndk -P 26 -t armeabi-v7a -t arm64-v8a -o jniLibs build --lib --release

# 2. Compile Java bridge/MediaPlaybackService, link resources, bundle libc++_shared.so, zipalign & sign APK
powershell -ExecutionPolicy Bypass -File .\android\build_apk.ps1
```

The signed universal APK is generated at `android/ytm-rs-universal.apk`.

## Upstream Desktop Builds

Desktop platforms (Windows, macOS, Linux) and release installers remain maintained upstream at **[grapedjuice/ytm-rs](https://github.com/grapedjuice/ytm-rs)**.

## Notes

- Native UI and audio playback run directly on the device; temporary Android WebView windows are only used during Google/Spotify sign-in.
- ytm-rs collects no telemetry; see [Privacy](PRIVACY.md) for upstream external services (YouTube Music, lyric providers, SponsorBlock, Jam relay).
- This is an unofficial client. Changes to YouTube Music, Google WebView sign-in, or third-party lyric providers may affect behavior.

## License & Copyright

ytm-rs is licensed under **[GPL-3.0](LICENSE)**.

© 2026 zgabas | Source-code: https://github.com/zgabas/ytm-rs-android - All rights reserved to Grapedjuice

## Acknowledgements

- **[grapedjuice/ytm-rs](https://github.com/grapedjuice/ytm-rs)** and all upstream [contributors](https://github.com/grapedjuice/ytm-rs/graphs/contributors) for the original Rust app.
- [egui](https://github.com/emilk/egui), [rodio](https://github.com/RustAudio/rodio), and Symphonia for native UI & audio.
- [yt-dlp/ejs](https://github.com/yt-dlp/ejs) + QuickJS for stream URL decoding.
- [Better Lyrics](https://github.com/better-lyrics) for Kawarp shader backdrop and community theme presets.
- [Metrolist](https://github.com/mostafaalagamy/Metrolist) for Android UI/UX and WebView login inspiration.
- Fonts: Inter, DM Sans, Google Sans Flex, Figtree, Instrument Sans (SIL OFL 1.1). Icons: Lucide & Android Vector Drawables.
