# 声动引擎 · 音频耦合触觉

<p align="center">
  <img src="assets/icon-preview.png" alt="共振结应用图标" width="168" />
</p>

<p align="center">
  <strong>把世界调为静音，聆听赛博马达的声音</strong><br />
  Android 音频采集 · 0916C PCM 直通 · Miuix 界面
</p>

<p align="center">
  <a href="https://github.com/bbbomb0/BoneConductionMusic/releases/latest"><img src="https://img.shields.io/github/v/release/bbbomb0/BoneConductionMusic?label=latest" alt="Latest release" /></a>
  <img src="https://img.shields.io/badge/Android-10%2B-3DDC84?logo=android&logoColor=white" alt="Android 10+" />
  <img src="https://img.shields.io/badge/UI-Miuix%200.9.4-3482FF" alt="Miuix 0.9.4" />
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-GPL--3.0-blue.svg" alt="GPL-3.0" /></a>
</p>

**声动引擎**把获准捕获的系统播放音频或麦克风输入送往触觉输出。对 REDMI K80 Ultra，它使用 CS40L26 的 **PCM 输出源**驱动 0916C 马达，而不是把歌曲压成 `VibrationEffect` 波形。其他 Android 设备使用系统实际支持的兼容触觉路径。

> 0916C PCM 已验证设备：REDMI K80 Ultra，设备代号 **`dali`**，型号 **`25060RK16C`**，HyperOS **`OS4.0.3.0.XONCNXM`**。其他机型和 ROM 的专用路由尚未验证。

## 1.2.6 · 停止之后，交还路由

本次发布 **1.2.6 / build 12**，基于 [PR #1](https://github.com/bbbomb0/BoneConductionMusic/pull/1) 合入后的源码，保留已验收 APK 的原始字节。它修复未知 PCM 被认领、恢复失败假报成功、停止被管道阻塞，以及 PCM 释放后原厂 A2H 仍被 HAL 残留触觉流状态阻挡的问题。

在上述 K80U / ROM 上，保持酷狗播放时停止 PCM，已验证 HAL 的 `haptic_stream` 从 1 清为 0、`a2h_mode` 变为 1，并自动选回 A2H；应用进程与 Root wrapper 强杀也通过。修复在本应用 writer 退出、mixer 恢复读回后，经原厂 socket 补发停止通知；它校验本应用所有权、ROM / HAL 哈希并独占 PCM 节点，**不强制选择 A2H、不写 HAL 内存或 DSP、不修改 Lite / 白名单 / 系统音量**。

**验收范围：** 这验证了 HAL 状态及路由交接，没有新增马达电流或声学还原测量。其他 ROM 不发送未经验证的停止包，并明确报告尚未适配。详细复现与边界见 [PCM 生命周期修复说明](docs/PCM_LIFECYCLE_1.2.6.md)。下载见 [1.2.6 Release](https://github.com/bbbomb0/BoneConductionMusic/releases/tag/v1.2.6)，文件校验与发布范围见 [发布说明](docs/releases/v1.2.6.md)。

## 可以做什么

- **系统音频 → PCM**：通过 Android `MediaProjection` / `AudioPlaybackCapture` 读取设备正在播放的音频；抖音已在 K80U 上经系统授权捕获并测得非零 PCM 输入。
- **麦克风 → PCM**：需要录音权限。K80U 的 PCM 初始化失败会明确报错，不会静默切换到兼容波形输出。
- **0916C 原始 PCM 直通**：K80U 使用 48 kHz、单声道 PCM 路径，并在写入前按增益缩放、限制峰值。
- **静音扬声器不等于静音马达**：手机媒体音量为零时，PCM 仍可送到马达驱动。真实机主已确认 0916C 随歌曲振动并伴随发声；可听程度受接触方式、机身结构和环境影响，不承诺扬声器级保真。
- **安全失败**：只在识别到目标机型时启用 K80U 路径；遇到 Root 授权、PCM writer 或路由问题时停止并显示诊断，不猜测性改写未知状态。
- **原生 Miuix 0.9.4**：可折叠大标题、原生滚动、弹簧开关、主题 / 强调色下拉、箭头设置行与 Folme 展开收起；默认使用原生蓝与浅色 / OLED 深色。关于页使用连续深度导航与手势。
- **无 Shizuku**：应用已移除 Shizuku SDK、Provider、权限、服务桥接和会话静音代码。K80U 的专用 PCM 路由需要 KernelSU 在启动时按需授权 Root；其他设备不需要该 K80U 路由。

## 界面预览

<p align="center">
  <img src="assets/screenshots/home-dark.png" alt="声动引擎深色主页" width="30%" />
  <img src="assets/screenshots/about-dark.png" alt="关于页深色主题" width="30%" />
  <img src="assets/screenshots/about-light.png" alt="关于页浅色主题" width="30%" />
</p>

<p align="center">
  <img src="assets/screenshots/settings-light.png" alt="Miuix 原生下拉与设置行" width="30%" />
  <img src="assets/screenshots/settings-dark.png" alt="Miuix 原生深色设置" width="30%" />
  <img src="assets/screenshots/gain-warning.png" alt="高增益安全警告，仅显示倒计时" width="30%" />
</p>

截图来自目标设备，保留机主当前系统字体。验证范围与实测边界见 [1.2.5 验证记录](docs/VERIFICATION_1.2.5.md)。

## 音频捕获限制

系统音频捕获须先由用户在 Android 系统弹窗授权。Android 只允许捕获符合播放用途与有效 capture policy 的音轨；源应用主动禁止录音、DRM 内容或 ROM 策略都可能使输入为零。抖音曾在本机授权后成功进入 PCM 路径，但这不代表所有版本、内容或设备都必然可捕获。麦克风输入需要运行时录音权限。

本项目不会自动更改媒体音量或静音源应用。请在公开 Issue 中不要附带包含账号、设备序列号或私人音频内容的完整系统转储。

## PCM 与 A2H：两条互斥路由

CS40L26 的输出源一次只能选择 **PCM** 或 **A2H**，不能同时选择。

- 本应用的“歌曲直通”选择 **PCM**：捕获到的 PCM 被送往 0916C 驱动。
- A2HHook 白名单只影响独立启用的 **A2H** 链路；它不是本应用 PCM 输入的前置条件。
- A2H 白名单状态、音乐触感震动和本应用 PCM 直通是不同的观察项，不能互相替代。
- 若要单独测试 A2H，先停止声动引擎，再按 A2HHook 自己的说明设置 A2H 路由；不要在 PCM 播放中并行更改 CS40L26 源选择。

当次 K80U 配置的白名单读回和 Douyin PCM 捕获证据单独整理在 [A2H 白名单行为记录](docs/A2H_WHITELIST_BEHAVIOR.md)；这些设备快照不是固定应用配置。

## 安装与使用

1. 从 [GitHub Releases](https://github.com/bbbomb0/BoneConductionMusic/releases/latest) 下载 APK，或按下方说明自行构建。
2. 在 K80U 首次启用 0916C PCM 直通时，按 KernelSU 提示允许本应用获取 Root；本应用不依赖 Shizuku。
3. 打开应用，确认目标设备显示 **0916C PCM 直通**，再选择 **系统音频** 或 **麦克风**。
4. 系统音频需要确认 Android 屏幕 / 音频捕获授权；麦克风需要授予录音权限。
5. 需要停止时，使用应用内按钮、前台通知或快捷设置磁贴停止引擎。

当前 1.2.6 为 **构建号 12**（GitHub 标签 `v1.2.6`），随附 **Debug 签名测试 APK**，可覆盖本项目此前使用相同签名的测试安装并保留设置。若系统提示签名不一致，请先备份个人设置，再选择保留原版或自行构建；不要直接清除数据来排查引擎问题。

### PCM 增益

新安装且从未保存过增益的设备默认 **35%**。已保存的增益会跨版本保留，不会在升级时被重置。K80U PCM writer 另外实施峰值硬限幅（±8192 / 32767）；请从较低增益开始，逐步确认机身温度、振动和声音表现。

调至 **66% 或更高**时，应用会弹出不能通过外部点击或返回关闭的安全警告，并显示 30 秒倒计时。确认完成前，新增益不会保存或送入引擎；警告界面不显示点击次数。点击“不接受”会先停止采集和马达输出、恢复路由，再移除本应用后台任务并退出，**不会清空个人设置**。已有高增益保存值仍会保留，但在新进程使用前需完成确认。

### 兼容触觉

未匹配 K80U 的 Android 设备使用系统提供的触觉能力。兼容触觉路径可能把声音特征转换为振动波形；这与 0916C 的原始歌曲 PCM 直通不是同一种输出，不应以兼容波形测试结果推断 PCM 支持。

## 测试工具

- **低电平单音自检**：在 K80U 上用 PCM 路径输出低电平 2.5 kHz 音调，检查路由和 writer。
- **麦克风 → 0916C 联测音**：手动触发短测试音，检查采集与 PCM 输出；运行前先停止实时引擎。
- **输入电平**：显示捕获到的 PCM 峰值，便于判断源应用是否允许录制。
- **渐进设置**：高级参数可展开 / 收起；快捷磁贴与前台通知提供同一引擎的状态入口。

## 构建

需要 **JDK 21**，以及 Android SDK Platform 37 / Build Tools 37.0.0。Gradle Wrapper 会下载项目锁定的 Gradle；Miuix Nav 0.9.4 的内联 API 使用 JVM 21 目标。

Windows PowerShell：

```powershell
.\gradlew.bat :app:assembleDebug
```

macOS / Linux：

```bash
./gradlew :app:assembleDebug
```

Debug APK 输出：`app/build/outputs/apk/debug/app-debug.apk`。项目使用 Android Gradle Plugin 9.4.1、Kotlin Compose Compiler 2.4.20、Miuix 0.9.4。APK 不包含 KernelSU 或其他 Root 管理器；它们由设备机主自行安装和授权。

### 重建 PCM writer

普通 APK 构建使用 `app/src/main/assets/pcm_streamer` 中已在目标 ROM 验证的 arm64 writer。对应实现位于 `app/src/main/cpp/pcm_streamer.cpp`；源码额外提供 ready / error 输出，便于重新编译后的诊断。重建时需 Android NDK 和目标 ROM 的 `libtinyalsa.so`（仅用于链接，不随仓库分发）：

```bash
python tools/build_pcm_writer.py --ndk /path/to/android-ndk --tinyalsa /path/to/libtinyalsa.so --output /tmp/pcm_streamer
```

该命令不会自动替换随包 writer，也不承诺与预编译文件逐字节相同。请先在相同 ROM 的隔离测试中验证 ABI、启动、停止与路由恢复，再将新文件替换到 assets 中重新构建 APK。

## 隐私与安全

- 音频在本机实时处理，不上传或保存歌曲内容；应用不要求 Internet 权限。
- 系统音频由 Android MediaProjection 授权，麦克风由 Android 运行时权限控制。
- K80U Root 权限只用于执行项目内 PCM 路由脚本和 writer；不修改 `/vendor`、DSP 固件或 A2HHook 配置。
- PCM 与 A2H 输出源互斥。路由冲突或启动错误时应停止测试并查看状态，不要手工写入未知 mixer 控件。

## 更新记录

| 版本 | 主要变化 |
| --- | --- |
| **1.2.6** | 本应用 PCM 所有权、停止与异常退出回收、HAL STOP/ACK 交接，恢复结果逐项读回 |
| **1.2.5** | K80U 0916C PCM、66% 起的增益确认、无 Shizuku、原生 Miuix 大标题 / 开关 / 下拉 / 关于页，以及图标和开源资源。 |
| **1.1.0** | 建立 Android 系统音频 / 麦克风采集、触觉输出、状态卡片和 Miuix 设置界面。 |

## 参考与致谢

- UI 组件与语义主题：[Miuix](https://github.com/compose-miuix-ui/miuix)（Apache-2.0）。
- 原厂 A2H 研究：[A2HHook](https://github.com/bbbomb0/A2HHook)。关于页的层级与转场参考 A2HHook Lite 的设计思路，应用图标“共振结”为本项目专用资源。
- HyperOS 视觉信息架构参考 [HyperLight](https://github.com/KiminonawaResa/HyperLight) 与 [HyperCeiler](https://github.com/ReChronoRain/HyperCeiler)；README 的功能分层与安装 / 限制导航也参考 [OptiScaler](https://github.com/optiscaler/OptiScaler) 的开源文档组织方式。文案均按本项目现状重新编写。
- 系统音频捕获行为以 [Android 官方媒体捕获文档](https://developer.android.com/media/platform/av-capture) 为准。
- 作者：[酷安 @bb_bomb](https://www.coolapk.com/u/21330825)。支持者：[凡a心](https://www.coolapk.com/u/12028269)。应用内点击酷安主页优先直达酷安 App。
- 关于页提供 GitHub、交流 QQ 群与微信支付 / 微信赞赏 / 支付宝三个自愿赞赏入口；赞赏图标和本地二维码按机主要求复用 A2HHook / Lite 资产，不在应用内发起支付。

## 许可证

本仓库原创代码按 [GNU GPL v3.0](LICENSE) 发布。第三方依赖、预编译 native 组件与其许可范围见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) 和 [NOTICE](NOTICE)；GPL-3.0 不会替代第三方各自的许可。

遇到问题请提交 [GitHub Issues](https://github.com/bbbomb0/BoneConductionMusic/issues)，并提供设备型号、Android / HyperOS 版本、音源类型、可复现步骤和应用状态文本。
