# Miuix 触感交互参考 App

一个可独立构建、可安装的 Android + Jetpack Compose + Miuix 0.9.4 示例工程。覆盖系统主题、Miuix `ThemeController` / `MiuixTheme` / `Scaffold` / `NavigationBar` / `OverlayDialog`，以及开关、滑块、页面前进与返回、展开/收起、长按、拖拽边界和滚动末端反馈。

## 构建与运行

需要 JDK 21、Android SDK 37 和可用网络或已经缓存的 Android Gradle 依赖：

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug lintDebug --console=plain
```

APK 输出在 `app/build/outputs/apk/debug/app-debug.apk`。可从 Android Studio 打开本目录，或用 `adb install -r app/build/outputs/apk/debug/app-debug.apk` 安装。

## 示例页

| 页面 | 交互 |
|---|---|
| 基础触感 | Miuix 开关自身的 Toggle 反馈、关键刻度滑块、展开/收起、等宽并排确认操作 |
| 手势与转场 | 长按、拖拽边界一次性反馈、列表滚动首尾反馈、前进/返回方向动画 |
| 交互设置 | 深浅主题、界面触感、减少动态效果、模拟 PCM 占用即时屏蔽反馈 |

“模拟 PCM / 自检占用”只切换应用状态，不调用 `Vibrator`、AudioTrack、Root、0916C HAL 或系统音量 API。所有自定义界面反馈经过 `HapticInteractionController` 的 45ms 去重；Miuix 内部反馈、滑块反馈和 `scrollEndHaptic` 经 `GuardedHapticFeedback` 实时门控。关闭系统触感、关闭 App 触感、减少动态效果或 PCM/自检占用都会阻止新的 UI 触感调用。

减少动态效果会禁用页面与展开/收起动画。页面自己的滚动位置通过按页 `LazyListState` 和 `SaveableStateHolder` 保存。状态和业务逻辑由 App 持有；组件仅负责渲染，展开不会改变开关状态。

## 与“声动引擎”的 PCM 通路隔离

Android/Miuix `LocalHapticFeedback` 是离散 UI 操作语义反馈。真实应用的 PCM 音频耦合输出有自己的捕获、缓冲与系统路由；二者争用同一马达可能干扰歌曲输出。因此运行输出、自检或资源释放未结束时，主 App 会对 **Miuix 内置开关、滑块、滚动反馈以及自定义反馈**统一做实时屏蔽。UI 交互反馈绝不从音频/DSP 线程调用。

本示例不提供未经验证的马达驱动方案，也不把一笔 Compose 写入解释为真实机身已经响应。它只展示 Miuix/Android 提供的语义 UI 触感用法。

## 工程结构

- `app/src/main/java/.../HapticInteractionController.kt`：UI 触感语义映射、去重与输出占用门控。
- `app/src/main/java/.../ReferenceMotion.kt`：前进/返回方向转场与减少动态效果分支。
- `app/src/main/java/.../MiuixHapticsReferenceApp.kt`：三个完整可操作页面、主题与示例。
- `app/src/main/java/.../ReferenceNavigation.kt`：Miuix 底部导航。
- `app/src/test/.../HapticInteractionControllerTest.kt`：语义映射、PCM 占用屏蔽、重复调用节流。
- `app/src/test/.../GuardedHapticFeedbackTest.kt`：provider 门控即时生效，不等待重组。

本工程源码按 `LICENSE` 中的 GPL v3 许可；组件和测试依赖许可见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

## 参考来源

- Miuix 固定版本 `0.9.4`：<https://github.com/compose-miuix-ui/miuix/releases/tag/v0.9.4>。使用已核对的公开组件 API；不复制展示应用的私有导航设施。
- Miuix `OverlayDialog`：<https://github.com/compose-miuix-ui/miuix/blob/v0.9.4/docs/components/overlaydialog.md>。确认操作区使用 `Row` 布局并为按钮分配权重。
- Android Compose 用户触感样例：<https://github.com/android/platform-samples/tree/main/samples/user-interface/haptics>。将触感用于有意义的用户操作，并接受系统触感偏好。
- `Hong-agent/audio-coupled-haptics`：<https://github.com/Hong-agent/audio-coupled-haptics>。作为设备音频耦合链路研究资料；其设备音频路径和本项目的 Compose UI 触感是两个明确隔离的系统。
- `KernelSU`：<https://github.com/tiann/KernelSU>。仅参考设置类 App 中的克制分组与工程化表达，不复用其代码或 Root 能力。

动画使用 Compose `AnimatedContent` 的方向组合。切换页面在卡片重叠、列表状态、前后台期间仍由 App 管理；新增转场不依赖 `miuix-nav`，因为这里的三个主标签是固定目的地，不需要再引入第二套 Back Stack。
