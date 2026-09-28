# 骨传导音乐 · Shizuku 版

<p align="center">
  <img src="assets/icon.svg" alt="骨传导音乐图标" width="112" />
</p>

<h1 align="center">骨传导音乐</h1>
<p align="center">
  <b>把音乐节奏变成实时触觉反馈</b><br />
  仅 Shizuku 权限版本 · Miuix 风格设置界面
</p>

<p align="center">
  <a href="https://github.com/bbbomb0/BoneConductionMusic/stargazers"><img src="https://img.shields.io/github/stars/bbbomb0/BoneConductionMusic?style=flat&label=stars" alt="GitHub stars" /></a>
  <a href="https://github.com/bbbomb0/BoneConductionMusic/issues"><img src="https://img.shields.io/github/issues/bbbomb0/BoneConductionMusic" alt="GitHub issues" /></a>
  <img src="https://img.shields.io/badge/Android-10%2B-3DDC84?logo=android&logoColor=white" alt="Android 10+" />
  <img src="https://img.shields.io/badge/privilege-Shizuku-4776E6" alt="Shizuku" />
  <img src="https://img.shields.io/badge/license-Apache--2.0-blue" alt="Apache License 2.0" />
</p>

<p align="center">
  <a href="#构建">从源码构建</a> ·
  <a href="https://github.com/bbbomb0/BoneConductionMusic/issues">反馈问题</a> ·
  <a href="https://github.com/bbbomb0/BoneConductionMusic/blob/main/CHANGELOG.md">更新记录</a>
</p>

---

## 简介

骨传导音乐将系统播放音频或麦克风输入转换为实时触觉信号，通过手机马达提供随音乐变化的节奏反馈。系统音频采集由 Android MediaProjection 提供；需要静音原应用时，可用 Shizuku 对识别到的音频会话执行操作。

本仓库当前发布的是**仅 Shizuku 版**：不请求 Root、不安装内核模块、不修改 `/vendor` 或系统 HAL。是否能通过触觉声道驱动特定设备发出可听的机械共振声，取决于设备马达、音频 HAL、ROM 和系统策略。

> [!NOTE]
> 原设计作者已授权本项目开源。根据原作者提供的实机验证信息，已在**作者的一加 13**上通过 **ShizukuADB 权限**实现骨传导马达共振发声功能。这是该设备上的验证结果，不代表所有 Android 手机都支持相同输出。

## 功能

| 能力 | 说明 |
| --- | --- |
| 系统音频输入 | 使用 MediaProjection 与 AudioPlaybackCapture 实时捕获可录制的媒体/游戏音频；不保存屏幕画面 |
| 麦克风输入 | 实时采集麦克风并生成触觉输出 |
| 音频触觉输出 | 在设备支持时使用带 `ANDROID_HAPTIC` 触觉声道的 OGG 分片播放 |
| 兼容输出 | 设备不支持音频触觉或 native 编码库不可用时，回退到 `VibrationEffect` 振幅波形 |
| Shizuku 静音 | 识别系统音频会话并尝试静音原应用音轨；兼容性由 ROM 的音效实现决定 |
| 参数与回放 | 调节输出强度、选择捕获音频回放、听筒路由和 OGG 强制试播实验模式 |
| 运行控制 | 前台服务、持续通知、停止按钮、快捷设置磁贴和触觉输出自检 |
| 界面 | 使用 Miuix 0.9.4 的主题、分组卡片和设置行，适配系统浅色/深色主题 |

## 兼容性

| 项目 | 要求/说明 |
| --- | --- |
| Android | Android 10（API 29）及以上 |
| 权限方案 | Shizuku；应用本身不使用 Root |
| Shizuku | 启动 Shizuku 服务，并在授权提示中允许本应用 |
| 系统音频采集 | 需授予录屏/系统音频捕获确认；受 DRM 或应用录制策略限制的声音不会被捕获 |
| 马达输出 | 由 Android 音频 HAL、ROM、设备振动器和音频触觉策略决定；请以设备实际反馈为准 |
| 已验证设备 | 原设计作者的一加 13：ShizukuADB 权限下骨传导马达共振发声功能已实机验证 |

## 安装与使用

1. 安装并启动 [Shizuku](https://github.com/RikkaApps/Shizuku)，按 Shizuku 官方说明通过无线调试或受支持的 ADB 方式启动服务。
2. 安装本项目 APK，打开应用并点击 **配置 Shizuku**，在 Shizuku 授权窗口中允许权限。
3. 点击 **启动系统音频**，确认 Android 的屏幕/系统音频捕获提示；或者点击 **启动麦克风**并授予录音权限。
4. 首次使用时授予通知权限，让 Android 前台服务可以持续运行。
5. 在 **触觉参数**中按需调整强度和回放设置；通过 **触觉输出自检**确认当前设备的马达输出。
6. 点击 **停止骨传导**结束处理，也可以通过持续通知或快捷设置磁贴停止服务。

未配置 Shizuku 时，应用仍可运行设备本身支持的触觉输出，但不能自动静音系统原声。系统音频采集与麦克风采集分别使用系统确认/录音权限，按需授权即可。

## 参数说明

- **震感强度**：调节振幅波形与音频触觉输出增益，范围 10%–200%。
- **用 Shizuku 静音原声**：尝试静音被识别的系统音频会话，避免原声与回放叠加。个别 ROM 不允许该操作。
- **回放捕获到的音频**：默认关闭。开启后可能听到第二个有延迟的声音。
- **从听筒回放**：将应用自己的捕获回放路由到听筒。
- **强制试播 Android OGG 触觉**：默认关闭的实验选项。它只跳过能力标志检查并按媒体用法试播，不会绕过 ROM/HAL 门控，也不写系统配置；系统解析 OGG 不代表马达一定有输出。

## 隐私与安全边界

- 音频和麦克风数据只用于本机实时处理，不上传网络。
- 音频编码分片短暂写入应用私有缓存，以维持连续播放；停止后由应用清理。
- 应用不包含 Root 授权请求，不写 `/vendor`、HAL 文件、系统属性或模块配置。
- 系统音频捕获无法保证覆盖 DRM、通话音频或明确禁止录音的应用。

## 构建

需要 JDK 17 或更新版本，以及 Android SDK Platform 37 / Build Tools 37.0.0。依赖从 Google Maven 和 Maven Central 解析。

```powershell
.\gradlew.bat :app:assembleDebug
```

macOS/Linux：

```bash
./gradlew :app:assembleDebug
```

Debug APK 输出到 `app/build/outputs/apk/debug/app-debug.apk`。项目使用 Gradle 9.7.1、Android Gradle Plugin 9.4.1、Kotlin Compose Compiler 2.4.20 和 Miuix 0.9.4。

## 开发路线

当前仓库以仅 Shizuku 版作为第一个公开版本。后续计划在**同一 GitHub 项目**中增加 **K80U（REDMI K80 Ultra）专属 Root 版**，并与本版分开说明、构建和发布；该版本尚未包含在当前仓库发布内容中。

## 致谢与授权

- 原设计作者：[CoolAPK 用户主页](http://www.coolapk.com/u/20321986)。本项目在原设计作者授权下开源，并根据其一加 13 上的 ShizukuADB 实机验证信息记录设备能力。
- UI 组件：[Miuix](https://github.com/compose-miuix-ui/miuix)。
- 高权限 Android 服务接口：[Shizuku](https://github.com/RikkaApps/Shizuku)。

## 许可证

本仓库原创源代码按 [Apache License 2.0](LICENSE) 发布。第三方依赖和随包提供的预编译库保留其各自权利与许可范围；详见 [第三方声明](THIRD_PARTY_NOTICES.md)。项目授权与原作者署名不改变第三方组件各自的许可证。
