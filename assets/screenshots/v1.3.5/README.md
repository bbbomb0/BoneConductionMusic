# 1.3.5 界面截图

2026-12-04 在 REDMI K80 Ultra 上安装 1.3.5 / build16 Debug APK 后拍摄，跟随用户已有的浅色主题和设备字体

| 文件 | 页面 |
|---|---|
| playback.png | 播放页，PCM 已停止 |
| playback-running.png | 系统音频 PCM 正在输出，真实音乐频谱；README 首图 |
| tuning.png | 声音调校，默认 0916C 均衡参考（推荐） |
| settings.png | 外观、界面触感与输出设置 |
| about.png | 关于，显示 v1.3.5 · 16 |
| contributors.png | 关于页，显示代码贡献者“本地主机”与 PR #2 |
| history.png | 版本记录，含 1.3.5、1.3.0 与 1.2.6 |

通过测试 APK 中 `ReadmeScreenshotInstrumentation` 对实际 Activity 窗口调用 PixelCopy 拍摄，不含 SystemUI、通知或音乐浮窗；没有替换 Compose 内容或合成频谱。安装前后已保存设置逐字节一致

首图来自真实音乐（*Hotel California Live*，`STREAM_MUSIC = 0`）的系统音频 PCM 输出，保持 35% 增益、−8 ms、256×3 与 `0916C 均衡参考（推荐）`，拍完后通过正常停止按钮结束，已核对路由 Off、HAL STOP 确认与投屏释放。其余截图在停止状态拍摄

逐图文件及实际捕获包的 SHA-256 见 [截图清单](../../../docs/releases/v1.3.5-screenshots.json)

最终主包 SHA256：

```text
43537ae5de5a44d89cebd67e736848cf0e304f01471fe61719f6633368893456
```

复拍：构建并安装主包及 androidTest 包，确认输出已停止且设备已解锁，然后运行以下命令；测试输出 `READY_FOR_HOST_LAUNCH` 后，需在另一终端打开 MainActivity

```bash
adb shell am instrument -w io.github.bbbomb0.soundengine.test/com.k80uu.boneconduction.ReadmeScreenshotInstrumentation
adb shell am start -n io.github.bbbomb0.soundengine/com.k80uu.boneconduction.MainActivity
adb pull /sdcard/Android/data/io.github.bbbomb0.soundengine/files/readme-1.3.5/.
```

真实输出首图使用 `-e capture_running true`，等待用户在 App 中授权系统音频并有实际输入后拍摄，再正常停止；不使用 `auto_start` 或伪造运行状态
