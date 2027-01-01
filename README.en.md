<p align="center">
  <img src="assets/flaretune-logo-rounded.svg" alt="FlareTune" width="88" height="88">
</p>

<h1 align="center">FlareTune Client</h1>

<p align="center">
  <strong>Music, natively across Windows and Android.</strong><br>
  The native listening experience for your FlareTune hub — built for Windows desktops, Android phones, and tablets.
</p>

<p align="center">
  <a href="https://github.com/arctan303/FlareTune-Client/releases"><strong>Download Releases</strong></a> ·
  <a href="https://flaretune.arcinks.com/en/">Website</a> ·
  <a href="https://github.com/arctan303/FlareTune">Server Repository</a> ·
  <a href="#quick-start">Quick Start</a>
</p>

<p align="center">
  <a href="https://github.com/arctan303/FlareTune-Client/releases"><img src="https://img.shields.io/github/v/release/arctan303/FlareTune-Client?style=flat-square&color=111113" alt="Latest Release"></a>
  <img src="https://img.shields.io/badge/Android-6.0%2B-3ddc84?style=flat-square" alt="Android 6.0+">
  <img src="https://img.shields.io/badge/Windows-10%2F11-0078d4?style=flat-square" alt="Windows 10/11">
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-111113?style=flat-square" alt="MIT License"></a>
</p>

<p align="center">
  <a href="README.md">简体中文</a> · English
</p>

## Latest Client Downloads

| Platform | Direct link to latest | Backup |
| --- | --- | --- |
| **Windows Installer** | [Download NSIS installer](https://flaretune.arcinks.com/dl/windows) | [Official download page](https://flaretune.arcinks.com/en/download/) |
| **Windows Portable** | [Download portable ZIP](https://flaretune.arcinks.com/dl/windows-portable) | [Official download page](https://flaretune.arcinks.com/en/download/) |
| **Android Release** | [Download signed APK](https://flaretune.arcinks.com/dl/android) | [Official download page](https://flaretune.arcinks.com/en/download/) |

> These permanent links always point to the latest mirrored release of each platform. For legacy releases (including mixed tag `v1.1.2` and earlier), see [GitHub Releases](https://github.com/arctan303/FlareTune-Client/releases). Starting with the new independent release line, tags are `android-vX.Y.Z` and `windows-vX.Y.Z` (titles `FlareTune Android X.Y.Z` and `FlareTune Windows X.Y.Z`, no `v` elsewhere).

<br>

<p align="center">
  <img src="assets/preview-desktop-home-en.jpg" alt="Windows Desktop library home" width="760">
</p>

<p align="center">
  <img src="assets/preview-desktop-player-en.jpg" alt="Windows Desktop fullscreen player and synced lyrics" width="760">
</p>

<p align="center">
  <img src="assets/preview-phone-player-en.jpg" alt="Android immersive player" width="260">&nbsp;&nbsp;&nbsp;&nbsp;
  <img src="assets/preview-phone-lyrics-en.jpg" alt="Android word-by-word lyrics" width="260">
</p>

<p align="center">
  <img src="assets/preview-tablet-player-en.jpg" alt="Android tablet landscape player" width="760">
</p>

<p align="center">
  <sub>Explore interactive Web, Desktop, Tablet, and Phone previews at <a href="https://flaretune.arcinks.com/en/">flaretune.arcinks.com/en</a></sub>
</p>

---

## Built for Listening

- **Unified library & mixed playlists.** Browse and search your self-hosted library alongside enabled external sources, mix tracks into the same playlist, and search or filter by source.
- **Native Windows Desktop experience.** Built with Tauri 2, React, and a native Rust audio engine—featuring floating desktop lyrics, a mini player, global shortcuts, system media controls, and both an NSIS installer and portable ZIP.
- **Native Android playback & queue handoff.** Background playback, notification and lock-screen controls, Bluetooth lyrics output, sleep timer, loudness normalization, and automatic resume after network drops. Pause on Windows or Web and pick up the same queue seamlessly on mobile.
- **Immersive synced lyrics.** Fluid artwork atmosphere with line- and word-timed lyrics, translation toggles, on-demand translation, candidate search, and timing calibration—cached locally per account.
- **Multi-account & system integration.** Switch cleanly between accounts across one or more instances (password or self-hosted Google Sign-In), Bluetooth lyrics output, five interface languages, and light, dark, or system themes.

## Quick Start

1. Download the build for your platform from the table above or the [official download page](https://flaretune.arcinks.com/en/download/) (or tap **Check for updates** on the app sign-in screen):
   - **Windows**: `FlareTune-Windows-*-setup.exe` (installer; earlier builds were named `FlareTune-Desktop-*`) or `FlareTune-Windows-*-windows-x64-portable.zip` (portable). Builds are currently unsigned—if SmartScreen prompts, verify the `.sha256` checksum and click **More info → Run anyway**.
   - **Android**: Latest signed `FlareTune-Android-*.apk`. Client and server versions are decoupled: only a `major.minor` generation difference from the adapted server version shows a dismissible notice, never a hard lock or forced logout.
2. Open the app, enter your FlareTune instance HTTPS root URL, and sign in.
3. Start listening.

> Connects to your own self-hosted [FlareTune instance](https://github.com/arctan303/FlareTune/blob/main/README.en.md#quick-start). Library uploads and source configuration are managed on the web.

## Platform Support

| Platform | Status | Notes |
| --- | --- | --- |
| **Android** | Available | Kotlin, Jetpack Compose, and Media3; supports Android 6.0+ (`minSdk 23`) |
| **Windows** | Available | Tauri 2 + React + Rust native audio for Windows 10/11, offered as an NSIS installer and portable ZIP |
| **iOS** | Not planned | No official project or schedule; open to community efforts |

## Local Build

Requires JDK 17+ (JDK 21 recommended), Android SDK Platform 36, and Build Tools 36.0.0. Configure the SDK path via `ANDROID_HOME` or `android/local.properties`, then run inside `android/`:

```bash
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

On Windows PowerShell, use `.\gradlew.bat` or run `.\scripts\build-android.ps1` from the repository root. The debug APK is written to `android/app/build/outputs/apk/debug/app-debug.apk`. Release signing keys are not stored in this repository.

### Windows Desktop

Requires Node.js 22+, stable Rust, and the WebView2 runtime. Run inside `desktop/`:

```bash
npm ci
npm run lint
npm test
npm run build
cargo test --manifest-path src-tauri/Cargo.toml
npx tauri build --bundles nsis
```

> The initial Windows installer and portable build are unsigned. If Windows SmartScreen warns on first launch, verify the matching `.sha256` checksum and choose **More info → Run anyway**.

## Contributions & License

[Website](https://flaretune.arcinks.com/en/) · [Server Repository](https://github.com/arctan303/FlareTune) · [Host HTTP API](https://github.com/arctan303/FlareTune/blob/main/server/API.md) · [Issues](https://github.com/arctan303/FlareTune-Client/issues)

Both Android and Windows clients support Simplified Chinese, English, Traditional Chinese, Japanese, and Korean. **Native speakers are very welcome to open pull requests polishing translations.**

`main` is the only long-lived branch. Pull requests from topic branches are welcome.

Original code and documentation are licensed under [MIT](LICENSE). See the server repository's [asset licensing](https://github.com/arctan303/FlareTune/blob/main/ASSETS.md) for brand artwork.
