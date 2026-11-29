# 声动引擎 PCM → 原厂 A2H 交接修复报告

日期：2026-11-30。范围：机主授权的声动引擎源码副本、已连接 K80U 的本应用 PCM 生命周期。仅修改声动引擎，不修改 A2HHook Lite、白名单、vendor、DSP 或固件。

## 结论

build 11 的 PCM writer 退出和 mixer 恢复均可成功，但 HAL 仍把自定义 PCM 视为未结束的触觉流，阻止原厂 A2H。build 12 在验证自身释放后补发原厂 stop 通知，已通过持续酷狗播放的同输入前后对照，正常停止及两类进程强杀均恢复 HAL 状态和 A2H 选择。未新增马达电流、声音频谱或歌曲还原度测量。

## Evidence → Finding → Path

| 证据 | 发现 | 实施路径 |
|---|---|---|
| 当前 ROM HAL 静态分析与只读采样；build 11 停止后 haptic_stream=1，a2h_mode=0，Source Off | mixer Off 不等于 HAL 触觉流结束 | 删除无效 enable 重评估 helper，补原厂 stop socket |
| build 12 同输入停止后 ACK=0100、haptic_stream=0、a2h_mode=1、Source A2H | HAL 已接受流结束，原厂策略重新选择 A2H | 仅发 stopped，不直接选择 A2H |
| 正常 stop、app SIGKILL、wrapper SIGKILL 和重复试验通过 | 异常路径必须走同一释放事务 | Root watcher 与普通 stop 复用 restore |
| 未知 PCM / A2H 占用、恢复失败、ACK 失败及非零退出 fixture | 不能依控件匹配或成功文本推断所有权/成功 | journal + flock + 读回 + 精确 ACK 和退出码检查 |
| 降级 build 11 重现失败，恢复 build 12 再通过 | 结果与修改相关 | 保留独立 APK 回归记录及源码归档回滚 |

原始命令、stdout、stderr 和 exit status 保存在本地四角色验证包中；研究偏移与 HAL 文件只留本地，不作为应用写内存逻辑。

## 设备匹配

- REDMI K80 Ultra，dali / 25060RK16C。
- ROM：OS4.0.3.0.XONCNXM。
- HAL 文件：/vendor/lib64/hw/audio.primary.mediatek.so。
- SHA256：e65ebef97c34c0dd7e1b586f683e742238d56bcfaa85715a8c6b1c630b603af8。

未知 ROM 或不同文件哈希不发送停止包，界面明确报告未验证。无需把研究中发现的内部偏移写入应用。

## 实现

`pcm_route.sh:restore()` 停止同 boot/PID/starttime/token 的 writer，恢复基线并读回；仍持有 root flock 时创建 token 释放收据。`pcm_handoff.cpp` 核验 root 私有目录、锁 inode 和 FD、收据及 writer 已退出，再匹配 ROM / HAL 文件。独占打开 card0/device8 的 PCM 节点，确认源和两通道 Off，发送 72 字节 SOCK_SEQPACKET stopped 消息，要求 ACK 为两字节 01 00。节点仅被保留，不配置、不写音频。

收到 ACK 后读取 selector，记录 HAL 停止确认与源选择。通知失败不伪装成 A2H 成功，原因写入 last-handoff；PCM 已成功释放的事实仍单独保留。停止包触发原厂策略重评估，不绕过系统音乐触感开关或 Lite 应用策略。

## 验证与复现

1. 保持媒体音量不变；暂停白名单音乐，等待 A2H 释放。
2. 打开声动引擎，启动麦克风 PCM，确认源为 PCM / writer 活动。
3. 恢复白名单酷狗播放，并保持播放不中断。
4. 停止声动引擎，检查本代 ROUTE_RESTORED、hal_stop=confirmed、无 writer 和 journal；满足原厂策略时 next_source=A2H。
5. 分别终止本应用进程和已记录的 wrapper，再观察相同恢复。
6. 改回 build 11，在同输入下重现停止后 HAL 残留；随后恢复 build 12，再验收通过。

自动回归命令：

```powershell
python tools/build_pcm_handoff.py --ndk ../.tools/android-ndk-r26d
./gradlew.bat assembleDebug testDebugUnitTest lintDebug --console=plain
python tools/test_pcm_route.py . --label MODIFIED
```

第三条需要 ADB 环境变量指向已获 Root 授权的开发设备。它把实际脚本重定向到模拟 mixer，验证 4 项路由、3 项生命周期和 4 项通知结果，不触及真实 mixer。8 项 JUnit 验证增益安全门及有界 PCM 队列；lint 和构建通过。

## 使用方案与边界

安装 build 12 测试 APK 可覆盖相同 Debug 签名安装并保留设置。未保存增益时默认 35%，已保存增益不重置，66% 安全门保留；本修改不更改静音媒体仍可输出 PCM 的处理。应用不更改系统媒体音量。

PCM 与 A2H 仍互斥。外部 A2H 正在使用时本应用安全拒绝接管；先暂停该音源，待 A2H 结束再启动 PCM。停止后由系统按真实播放、系统开关及白名单决定是否回 A2H。其他音源、ROM、蓝牙、USB、后台策略不能据此宣称全部通过。

保留 1.2.5 原仓库和基线 ZIP；源码补丁可重建候选，ROLLBACK.sh 在独立归档副本恢复原始哈希。正式 Release 仍为 1.2.5，1.2.6 build 12 为测试候选。
