<p align="center">
  <img src="assets/flaretune-logo-rounded.svg" alt="FlareTune" width="88" height="88">
</p>

<h1 align="center">FlareTune Client</h1>

<p align="center">
  <strong>音乐，随身而行。</strong><br>
  为你的 FlareTune 打造的原生听歌体验，覆盖 Windows 桌面端与 Android 手机、大屏平板。
</p>

<p align="center">
  <a href="https://github.com/arctan303/FlareTune-Client/releases"><strong>下载客户端</strong></a> ·
  <a href="https://flaretune.arcinks.com/">访问官网</a> ·
  <a href="https://github.com/arctan303/FlareTune">服务端主仓库</a> ·
  <a href="#开始使用">开始使用</a>
</p>

<p align="center">
  <a href="https://github.com/arctan303/FlareTune-Client/releases"><img src="https://img.shields.io/github/v/release/arctan303/FlareTune-Client?style=flat-square&color=111113" alt="Latest Release"></a>
  <img src="https://img.shields.io/badge/Android-6.0%2B-3ddc84?style=flat-square" alt="Android 6.0+">
  <img src="https://img.shields.io/badge/Windows-10%2F11-0078d4?style=flat-square" alt="Windows 10/11">
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-111113?style=flat-square" alt="MIT License"></a>
</p>

<p align="center">
  简体中文 · <a href="README.en.md">English</a>
</p>

## 最新客户端下载

| 平台 | 一键下载最新版 | 备用入口 |
| --- | --- | --- |
| **Windows 安装版** | [下载 NSIS 安装包](https://flaretune.arcinks.com/dl/windows) | [官网下载页](https://flaretune.arcinks.com/download/) |
| **Windows 便携版** | [下载便携 ZIP](https://flaretune.arcinks.com/dl/windows-portable) | [官网下载页](https://flaretune.arcinks.com/download/) |
| **Android 正式版** | [下载签名 APK](https://flaretune.arcinks.com/dl/android) | [官网下载页](https://flaretune.arcinks.com/download/) |

> 永久直链始终指向官网镜像中该平台最新正式版；历史旧版本（含早期混合版本 `v1.1.2`）请前往 [GitHub Releases](https://github.com/arctan303/FlareTune-Client/releases)。自新版本起 Android 与 Windows 独立发版，命名分别为 `FlareTune Android X.Y.Z`（`android-vX.Y.Z`）与 `FlareTune Windows X.Y.Z`（`windows-vX.Y.Z`）。

<br>

<p align="center">
  <img src="assets/preview-desktop-home-zh.jpg" alt="Windows 桌面端曲库主页" width="760">
</p>

<p align="center">
  <img src="assets/preview-desktop-player-zh.jpg" alt="Windows 桌面端全屏播放与逐字歌词" width="760">
</p>

<p align="center">
  <img src="assets/preview-phone-player-zh.jpg" alt="Android 沉浸播放界面" width="260">&nbsp;&nbsp;&nbsp;&nbsp;
  <img src="assets/preview-phone-lyrics-zh.jpg" alt="Android 逐字歌词与翻译" width="260">
</p>

<p align="center">
  <img src="assets/preview-tablet-player-zh.jpg" alt="Android 平板横屏播放界面" width="760">
</p>

<p align="center">
  <sub>更多网页、桌面、平板与手机跨屏交互预览，请访问 <a href="https://flaretune.arcinks.com/">flaretune.arcinks.com</a></sub>
</p>

---

## 专为听歌设计

- **多源曲库与混合歌单。** 同时浏览和搜索本站曲库与实例启用的外部音源，将不同来源的歌曲编入同一张歌单，支持歌单内搜索与按来源筛选。
- **Windows 桌面端原生体验。** 基于 Tauri 2 + React + Rust 原生音频引擎构建，支持桌面悬浮歌词、迷你播控、全局快捷键、系统媒体控制与响应式窗口布局，提供 NSIS 安装包与免安装便携版。
- **Android 原生播控与跨端续听接力。** 支持后台播放、通知栏与锁屏控制、蓝牙歌词输出、定时休眠、响度均衡，以及断网缓冲耗尽后的自动续播；同一账号在桌面端或 Web 端暂停后，打开手机即可无缝接力近期播放队列。
- **沉浸式逐字歌词。** 流体封面氛围搭配逐行与逐字时间轴歌词，支持译文切换、按需补译、候选歌词查找与时间轴微调，已获取的歌词按账号缓存在本机。
- **多账号与系统融合。** 支持在同实例或跨实例间保存并快速切换多个账号（支持密码登录及实例开启的 Google 登录）、蓝牙歌词输出、五种界面语言，以及浅色、深色与跟随系统主题。

## 开始使用

1. 从上方「最新客户端下载」表或 [官网下载页](https://flaretune.arcinks.com/download/) 获取对应平台安装包（也可在客户端登录页点击「检查更新」）：
   - **Windows**：下载 `FlareTune-Windows-*-setup.exe`（安装版，旧版文件名为 `FlareTune-Desktop-*`）或 `FlareTune-Windows-*-windows-x64-portable.zip`（免安装便携版）。暂未代码签名，若遇 SmartScreen 提示可核对 `.sha256` 后点击「更多信息 → 仍要运行」。
   - **Android**：下载最新正式签名 `FlareTune-Android-*.apk` 并安装。客户端与服务端版本解耦：仅在服务端 `major.minor` 代际与适配版本不同时给出可关闭提示，不会强制拦截登录或使用。
2. 打开应用，输入你的 FlareTune 实例 HTTPS 根地址并登录。
3. 直接开始听歌。

> 客户端需连接你自己部署的 [FlareTune 实例](https://github.com/arctan303/FlareTune#快速部署) 使用；曲库上传与外部音源配置在 Web 端完成。

## 平台支持

| 平台 | 状态 | 说明 |
| --- | --- | --- |
| **Android** | 已发布 | Kotlin、Jetpack Compose 与 Media3，支持 Android 6.0+（`minSdk 23`） |
| **Windows** | 已发布 | Tauri 2 + React + Rust 原生音频，支持 Windows 10/11，提供 NSIS 安装包与免安装便携版 |
| **iOS** | 暂未规划 | 暂无官方工程与排期，欢迎社区参与 |

## 本地构建

需要 JDK 17+（推荐 JDK 21）以及 Android SDK Platform 36 和 Build Tools 36.0.0。通过 `ANDROID_HOME` 或本地 `android/local.properties` 指定 SDK 路径后，在 `android/` 目录运行：

```bash
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

Windows PowerShell 可将 `./gradlew` 替换为 `.\gradlew.bat`，或在仓库根目录运行 `.\scripts\build-android.ps1`。调试包输出至 `android/app/build/outputs/apk/debug/app-debug.apk`；本仓库不包含正式发布签名密钥。

### Windows 桌面端

需要 Node.js 22+、Rust（stable）及 WebView2 运行时，在 `desktop/` 目录运行：

```bash
npm ci
npm run lint
npm test
npm run build
cargo test --manifest-path src-tauri/Cargo.toml
npx tauri build --bundles nsis
```

> Windows 首版安装包与便携版暂未进行代码签名。首次运行如遇 Windows SmartScreen 提示，可核对同目录 `.sha256` 校验和后点击「更多信息 → 仍要运行」。

## 参与与许可

[官网](https://flaretune.arcinks.com/) · [服务端主仓库](https://github.com/arctan303/FlareTune) · [宿主 HTTP 接口](https://github.com/arctan303/FlareTune/blob/main/server/API.md) · [问题反馈](https://github.com/arctan303/FlareTune-Client/issues)

Android 与 Windows 客户端均支持简体中文、English、繁體中文、日本語、한국어界面，**欢迎母语者提交翻译润色 Pull Request**。

`main` 是唯一长期分支，欢迎通过临时分支提交 Pull Request。

原创代码和文档采用 [MIT](LICENSE)。品牌图标见主仓库 [素材许可](https://github.com/arctan303/FlareTune/blob/main/ASSETS.md)。
