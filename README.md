# SoundEngine · 声动引擎

<p align="center">
  <img src="assets/icon-preview.png" alt="共振结应用图标" width="168" />
</p>

<p align="center">
  <strong>把世界调为静音，聆听赛博马达的声音</strong><br />
  Android 音频采集 · 0916C PCM 直通 · Miuix 界面
</p>

<p align="center">
  <a href="https://github.com/bbbomb0/SoundEngine/releases/latest"><img src="https://img.shields.io/github/v/release/bbbomb0/SoundEngine?label=latest" alt="Latest release" /></a>
  <img src="https://img.shields.io/badge/Android-10%2B-3DDC84?logo=android&logoColor=white" alt="Android 10+" />
  <img src="https://img.shields.io/badge/UI-Miuix%200.9.4-3482FF" alt="Miuix 0.9.4" />
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-GPL--3.0-blue.svg" alt="GPL-3.0" /></a>
</p>

<p align="center">
  <a href="https://github.com/bbbomb0/SoundEngine/releases/latest">下载</a> ·
  <a href="#快速开始">快速开始</a> ·
  <a href="docs/ARCHITECTURE_1.3.0.md">实现与边界</a> ·
  <a href="CHANGELOG.md">版本记录</a>
</p>

**声动引擎**把系统音频或麦克风输入转换成可以感受的触觉。在 REDMI K80 Ultra 上，通过 CS40L26 的 PCM 通路驱动 0916C 马达；用熟悉的音乐，调整属于自己的声音与触感

> 专用 PCM 已在 **REDMI K80 Ultra / dali / 25060RK16C** 验证，需要 Root 授权。其他设备使用系统实际提供的兼容触觉能力，不代表支持相同的 PCM 路由

## 1.3.5，有什么变化

- **schema=2 DSP 与 12 套 0916C 场景预设**：默认按 CS40L26A 实测 `F0 = 130.0 Hz` 陷波与 `58 Hz` 次声波高通，修复 RBJ `peaking`/`highShelf`、Nyquist 钳位、lookahead 真峰值限幅爆音/环绕与分频抽吸（离线 432 s 零硬削波，4× FFT 真峰值 `−0.60 dBmfs`，线圈 `I²R` `0.64×`，热路径 `25.18 µs` / `0 B` 分配）
- **32 槽 `shm-v2` 与稳态零 XRUN**：API 33+ 共享内存环扩至 `32` 槽（`64 KiB`，门铃减少 `−46.1%`），AArch64 `dmb ishld` seqlock 屏障；`512 fr` 突发缓冲 + `IRQ 612` 迁移至 `CPU4`，实机 `416 s`（`19.92M` 帧）稳态 `recovered_xruns = 0`（代价为 SHM→Mic 延迟 `+18.9 ~ +20.8 ms`：`12.83 → 31.75–33.65 ms`）
- **零 fork 监督与更低功耗**：`pcm_route.sh --watch` 重构为零外部 fork（CPU `−76.6%` / VCS `−98.4%`）；前台 CPU `−34.9%`（RenderThread `−58.7%`），切后台频谱与渲染 `0.000%`（总 CPU `5.25%`）；消除 1 Hz `NotifySyncService` 异常日志
- **高增益安全确认收紧与回归测试**：`commitGain()` 不再无条件授予或持久化 `highGainConsent=true`；`116 / 116` JUnit 与 `49 / 49` 离线全曲门禁通过，实机归一化 IMU 振幅 `−4.56 dB`（离线预测 `−4.59 dB`），`300–3.5 kHz` 声学相干性提升 `3.0×–9.8×`

### 1.3.0 基线特性

- **看见频率**：播放页以真实的处理后 PCM 绘制 32 个频带，低频在左、高频在右；暂停或停止后安静下来
- **调整听感**：原曲、人声清晰与自定义处理；按需展开高低通、弱音抑制、动态压缩和峰值控制，常用设置保持直白
- **找到合适的同步**：向左减少采集等待，向右增加等待；九档输出缓冲在 App 内切换，默认 128×4
- **交互更从容**：Miuix 0.9.4 的主题与语义色、页面转场、展开收起和操作触感；尊重系统偏好与减少动态效果设置
- **停止有凭据**：保持 PCM 所有权与释放检查，适配已知 dali HAL 停止协议，修复重复停止导致的红字误报
- **实现完整公开**：DSP、频谱、PCM 路由、native 组件源码与测试一并提供，另附可独立构建的 [Miuix 触感与转场参考 App](examples/MiuixHapticsReference/README.md)

本版合入 [PR #2](https://github.com/bbbomb0/SoundEngine/pull/2)，保留贡献者提交历史；人声清晰功能已整合到统一 DSP。功能代码冻结于已验收的 build14 快照，发布整理更新版本记录、代码贡献者署名、工程名与应用标识

## 下载

从 [GitHub Releases](https://github.com/bbbomb0/SoundEngine/releases/latest) 下载 **SoundEngine-1.3.5-build16-debug.apk**，校验文件见同页 `SHA256SUMS.txt`

| 版本 | 用途 |
|---|---|
| [1.3.5 / build16](https://github.com/bbbomb0/SoundEngine/releases/tag/v1.3.5) | 当前推荐版：`schema=2` DSP 与 12 套场景预设、32 槽 `shm-v2`、稳态零 XRUN 与功耗优化 |
| [1.3.0 / build15](https://github.com/bbbomb0/SoundEngine/releases/tag/v1.3.0) | 历史基线版：处理模式、真实频谱、缓冲切换与停止确认修复 |
| [1.2.6 / build12](https://github.com/bbbomb0/SoundEngine/releases/tag/v1.2.6) | PR #1 的原始验收包：PCM 生命周期与原厂 A2H 交接 |

APK 沿用 **1.3.0 相同的 Debug 测试签名与应用包名 `io.github.bbbomb0.soundengine`**，可直接覆盖升级 1.3.0 并保留设置（若需回滚到 1.3.0，请同时备份/恢复 `bone_music.xml`）。从 1.2.6 及更早版本（`com.k80uu.boneconduction`）升级时，1.3.0+ 的应用包名已改为 **io.github.bbbomb0.soundengine**，旧版为 com.k80uu.boneconduction，Android 会将其作为独立应用安装，不能覆盖旧包或自动继承设置与权限。请在新包确认增益并重新授予 Root、录音与捕获权限，验证后再决定是否移除旧包；本次开发设备已单独备份并迁移设置，普通安装不会自动执行迁移。Release 中另存的 build14 原包仅用于验收对照，日常使用请选择 1.3.0 包

## 快速开始

1. 安装并打开 App，在 K80 Ultra 首次启用 PCM 时按 KernelSU 提示授予 Root
2. 确认输出增益，从较低值开始；新安装默认 35%，升级保留已保存值
3. 选择 **系统音频** 并确认 Android 捕获授权，或选择 **麦克风** 并授予录音权限
4. 播放熟悉的内容，在播放页观察状态，按需调整处理模式、音频同步和输出缓冲
5. 使用 **停止输出**、前台通知或快捷设置磁贴结束；若提示释放未确认，先查看运行详情

**媒体音量为 0，PCM 仍可能驱动马达并发声**。媒体音量控制扬声器，不等于关闭 PCM。高增益可能损伤振动单元；66% 及以上仍须完成 App 内的安全确认

### 同步与缓冲怎么选

- **同步 0 ms** 表示不额外添加等待，不表示采集到马达的总延迟为零
- 负值通过缩短采集读取块减少可减少的等待，不能预测或提前取得其他 App 未来的音频
- 提供 128、256、512 帧 × 2、3、4 段，共九档；切换保持当前 writer、会话与投屏授权，仍可能有短暂间隙
- 小缓冲不保证更稳定。判断时同时看连续播放、切歌、恢复计数与实际听感；不以一个数字代替体验

## 界面与交互

沿用“共振结”图标、原生蓝与浅色 / OLED 深色主题。常用设置先说明作用，专业参数放在展开项与运行详情；展开收起不会替你切换开关。PCM、自检或释放未完成时，界面触感会让出同一马达，避免操作反馈干扰音乐输出

<p align="center">
  <img src="assets/screenshots/v1.3.5/playback-running.png" alt="1.3.5 系统音频 PCM 正在输出，显示实时频谱" width="30%" />
  <img src="assets/screenshots/v1.3.5/tuning.png" alt="1.3.5 声音调校，默认 0916C 均衡参考方案" width="30%" />
  <img src="assets/screenshots/v1.3.5/settings.png" alt="1.3.5 外观与界面触感设置" width="30%" />
</p>

以上为 **1.3.5 / build16** 的真机界面，跟随设备字体；首图为系统音频 PCM 正在输出时的实时频谱

<details>
<summary>关于、贡献者与版本记录</summary>

<p align="center">
  <img src="assets/screenshots/v1.3.5/contributors.png" alt="1.3.5 关于页、v1.3.5 · 16 版本标识及代码贡献者本地主机的 PR #2 署名" width="40%" />
  <img src="assets/screenshots/v1.3.5/history.png" alt="App 内已同步更新的 1.3.5、1.3.0 和 1.2.6 版本记录" width="40%" />
</p>

</details>

交互示例工程独立于 PCM 驱动，可用于理解开关、滑块、页面前进 / 返回和减少动态效果的实现

## PCM、A2H 与捕获限制

PCM 与原厂 A2H 是两条互斥的输出路由。本 App 的歌曲直通使用 PCM，A2HHook 白名单不是 PCM 的前置条件；测试 A2H 前应先停止 PCM，避免并行修改同一输出源

系统音频依赖 Android MediaProjection / AudioPlaybackCapture。源 App 禁止捕获、DRM 或 ROM 策略都可能导致零输入；成功捕获过某个 App，不代表它的所有版本和内容都可捕获。App 不会自动更改系统音量，也不需要 Shizuku

**数字频谱分析的是处理后的数字采样，不是硬件振幅或声压测量**。实际同步、声音与振动仍需结合真实体验判断

### 已知边界

- 1.3.5 通过 `512 fr` 突发缓冲、FIFO 托管与 `1.5 ms` lookahead 在实机 `416 s` 测试中将稳态 `recovered_xruns` 降至 `0`（仅停止 EOF 阶段有 1 次良性 `teardown_eof_xruns`），代价是 SHM→Mic 播放延迟增加 **`+18.9 ~ +20.8 ms`**（`12.83 → 31.75–33.65 ms`）；`CS40L26A` `IRQ 610` VBST 降压仍为 `1.92/s`（受限于厂商 DT 策略）
- dali 停止探针对 15 份不同 HAL 做过静态正例和 8 个负例检查，不等于多台设备或所有 ROM 已通过实机验收
- 1.3.0 继承 build14 功能基线的实机反馈；发布整理另改版本标识、版本记录、代码贡献者署名、工程名与应用包名，没有把旧包的 15 分钟长测写成新包重测
- 其他机型、蓝牙、USB 等路径需要各自验证，不据此承诺同等效果

验证范围和证据分层见 [1.3.0 验证记录](docs/VERIFICATION_1.3.0.md)

## 从源码构建

需要 **JDK 21、Android SDK Platform 37、Build Tools 37.0.0**。首次构建需要下载 Gradle 与锁定的依赖

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug lintDebug assembleDebugAndroidTest
```

```bash
./gradlew testDebugUnitTest assembleDebug lintDebug assembleDebugAndroidTest
```

主包输出为 `app/build/outputs/apk/debug/app-debug.apk`。普通 APK 构建直接使用随源码提供的 native 资产；需要重建它们时，按 [native 构建说明](docs/NATIVE_BUILD_1.3.0.md) 配置 NDK。目标 ROM 的 tinyalsa 仅用于链接，不随仓库分发

### 工程入口

| 路径 | 内容 |
|---|---|
| `app/src/main/java` | 音频采集、DSP、频谱、引擎状态与 Compose 界面 |
| `app/src/main/cpp` | PCM writer、停止协议探针、OGG JNI 与随附第三方源码 |
| `app/src/main/assets` | 路由脚本和经过验收的 native 可执行文件 |
| `app/src/test` / `app/src/androidTest` | 算法、边界、停止竞争与 UI 验证 |
| `examples/MiuixHapticsReference` | 可独立构建的 Miuix 触感和页面转场示例 |
| `docs/releases` | 版本说明、验收基线与源码冻结清单 |

## 隐私与反馈

音频在本机实时处理，不上传、不保存歌曲内容；应用不要求 Internet 权限。Root 仅用于本项目的 PCM 路由与停止助手，不修改 vendor、DSP 固件或 A2HHook 设置

遇到问题请提交 [Issue](https://github.com/bbbomb0/SoundEngine/issues)，提供设备与系统版本、音源、复现步骤和必要的运行详情。不要公开设备序列号、账号、私人音频或完整系统转储

## 参考与致谢

- [Miuix](https://github.com/compose-miuix-ui/miuix)：界面组件、主题语义与导航，固定使用 0.9.4
- 代码贡献者 [本地主机（酷安）](https://www.coolapk.com/u/8369382) / [localhosts-A（GitHub）](https://github.com/localhosts-A)：[PR #2](https://github.com/bbbomb0/SoundEngine/pull/2) 的人声清晰对比与初始测试，提交历史保留在合并记录中
- [audio-coupled-haptics](https://github.com/Hong-agent/audio-coupled-haptics)：音频耦合链路与 OGG JNI 参考，固定来源和许可见第三方声明
- [A2HHook](https://github.com/bbbomb0/A2HHook)：原厂 A2H 研究、关于页分层与授权复用的资产
- [HyperLight](https://github.com/KiminonawaResa/HyperLight)、[HyperCeiler](https://github.com/ReChronoRain/HyperCeiler)、[KernelSU](https://github.com/tiann/KernelSU)、[HyperIsland](https://github.com/1812z/HyperIsland)、[md3Music](https://github.com/zzyoxml/md3Music)：视觉信息层次、克制文案与交互组织参考，不据此声称使用其驱动实现
- 作者：[酷安 @bb_bomb](https://www.coolapk.com/u/21330825)；支持者：[凡a心](https://www.coolapk.com/u/12028269)；保留原设计作者及应用内开源署名

## 许可证

项目原创代码按 [GPL-3.0](LICENSE) 发布。第三方依赖与素材各自遵循对应许可，完整说明见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)、[NOTICE](NOTICE) 与 [licenses](licenses)
