<p align="center">
  <img src="assets/flaretune-logo-rounded.svg" alt="FlareTune logo" width="96" height="96">
</p>

<h1 align="center">FlareTune Client</h1>

<p align="center">
  <strong>The native music client for your FlareTune instance.</strong>
</p>

<p align="center">
  <strong><a href="https://github.com/arctan303/FlareTune-Client/releases">Download APK</a></strong> · <a href="#quick-start">Quick start</a> · <a href="#local-build">Local build</a> · <a href="https://github.com/arctan303/FlareTune">Server repository</a>
</p>

<p align="center">
  <a href="README.md">简体中文</a> · English
</p>

FlareTune Client connects to your self-hosted HTTPS [FlareTune](https://github.com/arctan303/FlareTune) instance and focuses on everyday listening and library organization. It is currently available for Android phones and tablets running Android 6.0 or later.

## Built for listening

- **Search and organize.** Browse and search your library alongside enabled external sources. Manage favorites, personal playlists, and pinned albums or artists, with account-isolated play history and queues.
- **Offline and background playback.** Listen in the background with lock screen controls, a sleep timer, playback caching, and manual offline downloads for your own library tracks, while browsing synced content offline.
- **Follow synchronized lyrics.** View line- and word-timed lyrics, toggle translations, request on-demand translation, and search or adjust lyric timing when supported by your server.
- **Multi-account and system integration.** Save and switch between accounts on the same or different instances, sign in with a password or Google (when enabled on the server), and optionally show lyrics over Bluetooth.

The app supports five interface languages and light, dark, and system themes. Available external sources and lyric capabilities depend on your server version and configuration.

## Quick start

1. Download and install the latest signed APK from [Releases](https://github.com/arctan303/FlareTune-Client/releases).
2. Open the app, enter your FlareTune instance HTTPS root URL, and sign in with your account.
3. Start listening, or download tracks, albums, and playlists from your library for offline playback.

This app ships no built-in music catalog and requires your own [FlareTune instance](https://github.com/arctan303/FlareTune/blob/main/README.en.md#quick-start). Instance setup, administration, uploads, and external source configuration remain on the web.

## Platform support

| Platform | Status | Notes |
| --- | --- | --- |
| **Android** | Available | Kotlin, Jetpack Compose, and Media3; supports Android 6.0+ (`minSdk 23`) |
| **Windows** | Planned | Future official desktop client; no project created yet |
| **iOS** | Not planned | No official project or schedule; open to community efforts |

## Local build

Requires JDK 17+ (JDK 21 recommended), Android SDK Platform 36, and Build Tools 36.0.0. Configure the SDK path via `ANDROID_HOME` or `android/local.properties`, then run inside `android/`:

```bash
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

On Windows PowerShell, use `.\gradlew.bat` or run `.\scripts\build-android.ps1` from the repository root. The debug APK is written to `android/app/build/outputs/apk/debug/app-debug.apk`. Release signing keys are not stored in this repository.

## Contributions and license

[Server repository](https://github.com/arctan303/FlareTune) · [Host HTTP API](https://github.com/arctan303/FlareTune/blob/main/server/API.md) · [Issues](https://github.com/arctan303/FlareTune-Client/issues)

`main` is the only long-lived branch. Open pull requests from temporary branches and remove those branches after checks pass and the changes are merged. Never commit account credentials, session cookies, signing keystores, or local environment files when contributing or reporting issues.

Original code and documentation use the [MIT license](LICENSE). See the server repository's [asset licensing](https://github.com/arctan303/FlareTune/blob/main/ASSETS.md) for brand artwork.
