<p align="center">
  <img src="assets/flaretune-logo-rounded.svg" alt="FlareTune 图标" width="96" height="96">
</p>

<h1 align="center">FlareTune Client</h1>

<p align="center">
  <strong>面向自己 FlareTune 实例的原生音乐客户端。</strong><br>
  The native music client for your FlareTune instance.
</p>

<p align="center">
  <strong><a href="https://github.com/arctan303/FlareTune-Client/releases">下载安装包</a></strong> · <a href="#开始使用">开始使用</a> · <a href="#本地构建">本地构建</a> · <a href="https://github.com/arctan303/FlareTune">服务端仓库</a>
</p>

<p align="center">
  简体中文 · <a href="README.en.md">English</a>
</p>

FlareTune Client 连接到你自己部署的 HTTPS [FlareTune](https://github.com/arctan303/FlareTune) 实例，专注于日常听歌和个人资料库整理。目前提供 Android 版本，适配手机与大屏平板，支持 Android 6.0 及以上系统。

## 专为听歌设计

- **多源曲库与整理。** 同时浏览和搜索本站曲库与实例启用的外部音源。不同来源的歌曲可以放进同一张歌单，在歌单内搜索或按来源筛选。收藏、歌单、固定的专辑和歌手、播放历史与队列按账号隔离。
- **后台播放与跨端接力。** 支持后台播放、通知栏和锁屏控制、定时休眠、音量均衡与音效，以及断网缓冲耗尽后的自动续播；同账号可在另一端暂停时接力近期播放队列。应用不提供手动下载或离线浏览，浏览、搜索和播放需要连接到你的实例。
- **同步歌词。** 支持逐行和逐字时间轴歌词、译文显示切换与按需请求补译，已取得的歌词按账号缓存在本机，并在实例支持时查找候选歌词或微调时间轴。
- **多账号与系统融合。** 可在同实例或跨实例间保存和切换多个账号，支持密码登录及实例开启的 Google 登录，可选开启蓝牙歌词。

客户端支持五种界面语言以及浅色、深色和跟随系统主题。具体可用的外部音源与歌词能力取决于所连接实例的版本和配置。

## 开始使用

1. 前往 [Releases](https://github.com/arctan303/FlareTune-Client/releases) 下载最新正式签名 APK 并安装。
2. 打开应用，输入你的 FlareTune 实例 HTTPS 根地址，使用实例账号登录。
3. 直接开始播放；浏览、搜索和播放需要连接到你的实例。

本应用不包含公共音乐资源，需要先部署自己的 [FlareTune 实例](https://github.com/arctan303/FlareTune#快速部署)。实例初始化、管理员后台、曲库上传与外部音源配置均在 Web 端完成。

## 平台支持

| 平台 | 状态 | 说明 |
| --- | --- | --- |
| **Android** | 已发布 | Kotlin、Jetpack Compose 与 Media3，支持 Android 6.0+（`minSdk 23`） |
| **Windows** | 规划中 | 后续官方桌面端方向，尚未创建工程 |
| **iOS** | 暂未规划 | 暂无官方工程与排期，留给社区参与 |

## 本地构建

需要 JDK 17+（推荐 JDK 21）以及 Android SDK Platform 36 和 Build Tools 36.0.0。通过 `ANDROID_HOME` 或本地 `android/local.properties` 指定 SDK 路径后，在 `android/` 目录运行：

```bash
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

Windows PowerShell 可将 `./gradlew` 替换为 `.\gradlew.bat`，或在仓库根目录运行 `.\scripts\build-android.ps1`。调试包输出至 `android/app/build/outputs/apk/debug/app-debug.apk`；本仓库不包含正式发布签名密钥。

## 参与与许可

[服务端主仓库](https://github.com/arctan303/FlareTune) · [宿主 HTTP 接口](https://github.com/arctan303/FlareTune/blob/main/server/API.md) · [问题反馈](https://github.com/arctan303/FlareTune-Client/issues)

`main` 是唯一长期分支。通过临时分支提交 Pull Request，验证并合入后清理临时分支。提交代码或反馈问题时请勿附带账号凭据、会话 Cookie、签名密钥或本地环境配置。

原创代码和文档采用 [MIT](LICENSE)。品牌图标见主仓库[素材许可](https://github.com/arctan303/FlareTune/blob/main/ASSETS.md)。
