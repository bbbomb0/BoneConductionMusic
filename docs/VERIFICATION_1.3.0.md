# 1.3.0 发布验证

日期：2026-12-01。此页区分本次发布检查与功能基线的既有真机验收，不把历史长测计入新包测试时长

## 发布内容

| 项目 | 结果 |
|---|---|
| 版本 | 1.3.0 / build15，沿用既有 Debug 测试签名 |
| 安装身份 | io.github.bbbomb0.soundengine；与旧包独立，不能覆盖或自动继承数据 |
| 工程 | GitHub 仓库与 Gradle rootProject 名称为 SoundEngine，现有分支与 fork 保留 |
| 功能基线 | 已验收的 1.2.6 / build14 停止确认修复版 |
| 功能冻结 | 除 AboutSheet 版本记录、代码贡献者署名与项目链接外，198 个 App main 文件逐字节保持基线；app/build.gradle 与 settings.gradle 另改版本/安装身份/工程名 |
| native 资产 | APK 的 18 个 assets / lib 条目与 build14 原包逐字节一致 |
| PR #2 | 保留原作者提交与合并父链，人声清晰整合进统一 PcmProcessor；没有恢复已撤回的动态实现 |
| 独立示例 | MiuixHapticsReference 的 23 个源码/工程文件保持本地验收快照 |

精确哈希见 [发布来源](releases/v1.3.0-provenance.json) 和 [源码冻结清单](releases/v1.3.0-source-freeze.json)

## 本次执行

| 检查 | 观察结果 |
|---|---|
| 主 App JVM | 86 项，通过，失败与错误均为 0 |
| 主 App 构建 | assembleDebug、lintDebug、assembleDebugAndroidTest 通过；lint 无 Error/Fatal |
| 独立 Miuix 示例 | 3 项 JVM 测试、assembleDebug、lintDebug 通过 |
| PR #2 原始 PcmToneTest | 独立编译并运行 4 项测试，通过 |
| 安装与元数据 | 最终新包安装成功，设备 base.apk SHA256 与发布文件一致，applicationId=io.github.bbbomb0.soundengine / versionName=1.3.0 / versionCode=15 |
| 版本记录 | DEX 包含 1.3.0 与 1.2.6 条目，真机截图已确认布局与文案 |
| 代码贡献者 | 关于页显示“代码贡献者 · 本地主机”，注明人声清晰 / PR #2，目标酷安链接随 DEX 编译 |
| README 图片 | 实际 Activity 窗口 PixelCopy，含真实 PCM 输出首图；无合成运行状态或系统私人浮窗 |
| 设置迁移 | 旧包已保存设置先独立备份，再写入新包私有目录，迁移与截图后的原始字节一致；旧包及数据保留 |
| 本次短时音乐输出 | 最终新包获得真实系统音频输入，保持 35%、0 ms、128×4；拍摄后正常停止，路由 Off、HAL STOP 确认、投屏 null；不将软件凭据等同新的主观听感验收 |

最终新包完成了安装、设置迁移、版本记录、署名 UI 和一次短时真实音频启动/正常停止检查，没有重新声称完成 15 分钟音乐长测。逐图所用包的 SHA256 见 [截图清单](releases/v1.3.0-screenshots.json)

复核冻结源码：

```bash
python tools/verify_release_source.py
```

默认验证当前提交的 Git blob，避免本机 checkout 行尾设置干扰原始字节核对。也支持 --working-tree 和 --index

从源码 ZIP 解压后没有 .git 目录，改用 python tools/verify_release_source.py --working-tree

## native 重建

使用 NDK r26d / CMake 3.22.1，输出到独立目录，未覆盖验收资产

| 产物 | 编译 | 与随包文件的完整 SHA256 |
|---|---|---|
| pcm_handoff | 通过 | 一致 |
| pcm_streamer | 通过 | 一致 |
| arm64-v8a/libhapticogg.so | 通过 | 不同 |
| armeabi-v7a/libhapticogg.so | 通过 | 不同 |

本次没有进一步证明 OGG 库完整哈希差异的原因，不声称全部 native 文件或整个 APK 可字节复现。两套 OGG JNI 的 vendored 源码和许可均随仓库提供，发布仍保留已验收资产。tinyalsa 从目标设备只读导出，仅用于本地链接，未提交或随 Release 分发

构建命令见 [native 说明](NATIVE_BUILD_1.3.0.md)，逐项原始与重建哈希见发布来源 JSON

## 继承的真机结果

以下为此前功能基线的用户反馈与记录，均非本次 final APK 的新增长测：

- 用户确认 PCM 正常，频谱随低音、语音与高音变化，暂停媒体后回到静止
- 原曲与人声清晰切换符合预期，约 15 分钟连续播放未感觉越来越晚，播放与停止无明显异常
- 最终停止确认修复曾完成 6 轮数字零输入竞争检查，应用与同会话原生释放凭据均确认
- 100 轮并发停止的确定性探针中，修复前 app_released=1 / app_unconfirmed=99；修复后 app_released=100 / app_unconfirmed=0；回滚副本恢复原先结果，退出码均为 0

这里不据此推导零欠载、零延迟、客观声学频响或所有设备兼容。EPIPE 恢复计数可能增长，根因仍开放；15 份 HAL 静态正例与 8 个负例也不等于 15 台真机。设备原始日志、会话标识、ROM 库和个人配置保留在私有证据目录，不公开上传
