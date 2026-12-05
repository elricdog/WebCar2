<p align="center">
  <img src="docs/images/banner.png" alt="WebCar2" width="720" />
</p>

<h1 align="center">WebCar2</h1>

<p align="center">
  <b>English</b> · <a href="README.ca.md">Català</a><br/>
  📥 <a href="install.md"><b>Install guide</b></a> — get the APK on any Android Auto head unit, no store needed
</p>

**WebCar2** is a native Android Auto browser that turns the head-unit screen of your car
into a full web browser and app launcher for the times the car is parked. It combines a
phone-style WebView browser with a true Android Auto (Car App Library) interface, speech
recognition and text-to-speech, a bookmark lobby with drag-to-reorder tiles, QR code
sharing, a plugin picker for the WebCar plugin suite, a guided permission setup and a
fully automated self-update system.

It is built on top of [AABrowser by Kododake](https://github.com/kododake/AABrowser) and
extends it with the WebCar ecosystem: dynamic plugin discovery, permission guide and
self-update from a private release server.

> [!NOTE]
> **Requires Android 15 or later** (minSdk 35) on a phone that projects to an
> Android Auto head unit, or a native Android Automotive unit.

---

## Install

Download a signed APK from the [latest release](../../releases) and install it on your
phone or Android Automotive unit. No Google Play needed. Step-by-step instructions
(enabling unknown sources in Android Auto developer settings, choosing the right APK,
sideloading, updates and troubleshooting) are in [install.md](install.md) — available in
[English](install.md) and [Català](install.ca.md).

## Support the project

WebCar2 is free, open source and has no ads. If you enjoy it and want to support its
development, you can invite the author a coffee:

[![PayPal](https://img.shields.io/badge/PayPal-donate-00457C?style=for-the-badge&logo=paypal)](https://paypal.me/elricdog)
[![GitHub Sponsors](https://img.shields.io/badge/GitHub%20Sponsors-sponsor-EA4AA8?style=for-the-badge&logo=githubsponsors)](https://github.com/sponsors/elricdog)

## 1. Feature overview

| | |
|---|---|
| Lobby | First screen with a 3-column grid of bookmark tiles (emoji icon + label), drag-to-reorder with a 3-second long press, and an "Open Browser" shortcut |
| Browser | Full WebView browser with Material 3 UI, address bar with search, back/forward/reload, fullscreen video, desktop-site toggle and per-site user-agent profiles (Chrome / Safari, mobile / desktop) |
| Android Auto | Car App Library session with a bookmark list template on the car display, a WebView rendered on the AA surface, and two input modes: classic touch or cursor trackpad with adjustable speeds |
| Speech | On-device speech recognition bridge and text-to-speech with proper audio focus, usable by web pages through the WebCar plugin suite |
| Bookmarks | Full manager: add/rename/delete, emoji icon picker with a curated palette, per-bookmark UA mode and video-mode (hardware canvas for video capture) toggles, JSON export/import |
| QR sharing | Generate a QR code of the current URL to open it on another device; also accepts URLs and text shared from other apps |
| Plugin picker | One-tap discovery of the WebCar plugin suite from the official catalog in this repo (`plugins/plugins.json`): every new plugin published on the server and catalog appears in the app automatically — radio, games (Tetris, Arkanoid), AI assistant, fuel prices, weather and more |
| Permission guide | A first-run card list that checks every permission (microphone, location, camera, notifications, draw-over-apps, Android Auto) and opens the exact system screen to grant it, with a live status summary and a 🔐 badge in the lobby |
| Self update | Once a day on start (and on demand from the menu), the app checks GitHub Releases for a newer version, downloads the matching APK (debug or release variant) with the system DownloadManager and opens the installer automatically; the user only confirms |
| Remote trackpad | A dedicated activity that turns the phone screen into a remote control for the car display |
| Analytics | Optional, anonymous usage counts via a self-hosted Umami instance; no personal data, no third-party trackers |

## 2. Technology stack

| | |
|---|---|
| Language | Kotlin |
| UI | Views + Material Design 3 (DynamicColors) |
| Car integration | AndroidX Car App Library 1.7 (templates, car surface, car context) |
| Web | Android WebView + Android WebKit (permission requests, geolocation) |
| Speech | SpeechRecognizer + TextToSpeech bridges exposed to JS via `@JavascriptInterface` |
| QR | ZXing |
| Build | Gradle (Kotlin DSL) + version catalog, minSdk 35 / compileSdk 36 |

### Project structure

```
AABrowser-main/
├── app/                    The Android application
│   └── src/main/java/com/kododake/aabrowser/
│       ├── MainActivity            Browser UI, bookmarks, plugins, updates
│       ├── LobbyActivity           First screen: bookmark grid + permission guide
│       ├── PermissionGuideActivity Step-by-step permission setup
│       ├── UpdateManager           Self-update: check, download, install
│       ├── AABrowserCarSession     Car App Library session
│       ├── WebViewCarScreen        WebView on the AA car surface
│       ├── web/                    WebView config, speech bridges
│       ├── data/                   BrowserPreferences (bookmarks, settings)
│       └── model/                  Bookmark, UA profiles, touch modes
├── gradle/                 Gradle wrapper and version catalog
├── scripts/                Icon generation helpers
└── version.properties      VERSION_CODE / VERSION_NAME (single source of truth)
```

## 3. Building the application

Requirements:

- JDK 17 or newer
- Android SDK with platform 36 and build tools 36.x

```
echo "sdk.dir=/path/to/Android/Sdk" > local.properties

./gradlew assembleDebug        # build the debug APK
./gradlew assembleRelease      # build the release APK
./gradlew installDebug         # install on a connected device
```

The application requires no API keys. `local.properties` is the only local configuration.

### Release signing

Release builds are signed automatically when signing properties are available
(`RELEASE_STORE_FILE`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD`
via `gradle.properties`, `local.properties` or environment variables); without them the
release APKs are signed with the debug key and a warning is printed. Keystores and
password files are gitignored and must never be committed. Keep a safe backup of the
release keystore: without it you cannot publish updates that replace an installed version.

## 4. Self update

The official update channel is **GitHub Releases** of this repository. Once a day on
start (and on demand from the menu), the app queries the GitHub Releases API for the
latest `vX.Y.Z` tag, finds the asset matching the installed variant
(`AABrowser-X.Y.Z.apk` for release, `AABrowser-X.Y.Z_debug.apk` for debug), downloads
it with the system DownloadManager and opens the installer automatically when it
completes. The user only confirms. Checks are throttled to once a day; the menu has a
"Check for updates now" button that bypasses the throttle. A version can be dismissed
and won't be offered again.

## 5. WebCar plugins

The app can add companion web plugins (radio, games, AI assistant, fuel prices, weather,
news…) as bookmarks. All plugins are pure HTML/JS served from **GitHub Pages** at
`https://elricdog.github.io/WebCar2/plugins/`, and the plugin **catalog** lives in this
repository at [`plugins/plugins.json`](plugins/plugins.json).

In the app, **Bookmarks → 🧩 Add WebCar plugin** fetches the catalog and adds any plugin
as a bookmark with one tap. To publish a new plugin: drop a `.html` file in the
`plugins/` folder and add an entry to `plugins/plugins.json` — no app update needed.

The AI-powered plugins (Ask, Tasks, Quiz, News summaries, Paint image generation) have
no backend: each one shows a 🤖 button that opens a settings dialog where the user
enters their own AI engine — any OpenAI-compatible endpoint (URL + key + model) or a
Google Gemini API key. The configuration is stored only on the device. Without a
configured engine, the non-AI features of each plugin keep working and the AI features
show a helpful message.

## 6. Permissions

| Permission | Why |
|---|---|
| INTERNET | Browsing, plugin list, self update |
| RECORD_AUDIO | Speech recognition for voice commands and pages |
| MODIFY_AUDIO_SETTINGS | Audio focus handling for TTS and media |
| POST_NOTIFICATIONS | Download and update notifications |
| ACCESS_FINE_LOCATION / ACCESS_COARSE_LOCATION | Geolocation requested by web pages |
| CAMERA | Pages that use the camera (QR scans, video calls) |
| READ_MEDIA_IMAGES / READ_MEDIA_VIDEO | Media pickers in pages |
| SYSTEM_ALERT_WINDOW | Optional: cursor overlay for the AA trackpad mode |
| REQUEST_INSTALL_PACKAGES | Launching the installer for confirmed self updates |

The in-app permission guide (first run, or menu → 🔐 Permissions) opens the exact system
screen for each one.

## 7. License and attribution

This application is free software: you can redistribute it and/or modify it under the
terms of the GNU General Public License, version 3.

WebCar2 is a derivative work of [AABrowser](https://github.com/kododake/AABrowser) by
Kododake. Original copyright belongs to the AABrowser authors; the WebCar2 additions
(permission guide, plugin picker, self update, lobby, games integration) are copyright
© 2026 Oriol Ribell Bachs (elricdog). If you use this code, please keep the attribution
to both repositories.