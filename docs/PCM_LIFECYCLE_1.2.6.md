# 1.2.6 PCM 生命周期修复与验收

本次只修改声动引擎。历史故障不能仅凭截图唯一归因；当前已用实际脚本fixture复现并修复两项独立缺陷。

## 已验证修复

| 证据 | 发现 | 修复路径 |
|---|---|---|
| build10脚本从未知PCM启动后退出仍为PCM,1,0 | ROUTE_ADOPTED无所有权证明 | 拒绝未知路由；只恢复自身同boot持有的journal |
| 注入tinymix恢复失败，build10仍打印ROUTE_RESTORED、exit0 | 恢复假成功 | setter状态检查+逐项读回，失败exit46、保留journal |
| 阻塞OutputStream单元测试 | 采集和stop不能共用阻塞write锁 | 四块有界队列，独立Root停止控制 |
| 实机正常Stop、app SIGKILL、wrapper SIGKILL | su退出不等同于writer退出 | kernel flock、PID+starttime+boot+token、独立watcher和native父进程死亡信号 |
| 实机51%→31%时writer PID和token不变 | 参数reload不应反复拆路由 | PCM增益热更新 |

系统捕获抖音测得非零输入峰值20604；麦克风实际持有/dev/snd/pcmC0D8p。未改变PCM 48kHz mono/card0/device8、35%未保存默认、已有增益保留、66%安全确认、硬限幅或系统音量语义。未进行新声学保真或马达电流校准。

## 所有权与交接

Root私有目录为/data/adb/soundengine，权限0700。pcm-gate为永久inode的内核排他锁；不删除锁文件。pcm-state由token最后提交，包含boot、app/shell/writer PID与starttime、启动基线。PID存在不代表数据活动；诊断应结合FD和实际音轨。

外部Root工具可只读观察以上字段，不能凭相同PCM控件值接管未知owner。旧版本/其他应用没有journal的PCM一律拒绝，留给明确取证后的人工恢复；不自动清理未知进程。恢复失败保留journal，后续可验证重试；跨boot旧journal只丢弃，不据旧值写硬件。

## HAL 残留状态与解决方案（build 12）

匹配当前 ROM 的 HAL 文件后，只读采样及受控同输入对照确认：`updateA2HMode()` 在看到 PCM 时把内部 `haptic_stream` 置为 1；只恢复 mixer 为 Off 不会清掉该状态。原厂振动服务另有 start / stop socket 通知，自定义 ALSA writer 原先漏发 stop。单次 `mediaHapticFeedback=enable` 无法替代该通知，build 12 已删除这段无效 DEX helper。

| 证据 | 发现 | 修复路径 |
|---|---|---|
| build 11：同一首酷狗持续播放，停止后 Source Off、haptic_stream=1、a2h_mode=0 | mixer 释放与 HAL 流结束是两个事件 | 释放后补齐原厂 stop socket 通知 |
| build 12：相同输入和停止动作，ACK=0100，haptic_stream=0、a2h_mode=1、Source A2H | 原厂策略恢复选择 A2H | 保留系统自身策略，不直接写 A2H selector |
| build 12：app SIGKILL、wrapper SIGKILL | 异常路径也需交接 | 同一个 Root 监督器 restore 流程发 stop |
| mock helper：错误 ACK / 非零 exit / 未知 profile | 收到文本不等于确认成功 | 只有准确 stdout 与 exit 0 同时成立才记 confirmed |

流程：终止自己的 writer → 恢复 Off / 两通道 / slot 并读回 → 在同一个 kernel flock 内提交同 boot/token 的释放收据 → native helper 再查收据、writer 身份与 ROM / HAL 哈希 → 独占打开 PCM 节点（不配置、不写入）→ 复查 Source Off / 通道 Off → 发送 stop 并检查 ACK → 清理 journal。

`/dev/socket/vibrator_audio_socket_0` 使用 AF_UNIX / SOCK_SEQPACKET。当前 ROM 的 stop 包为 72 字节：little-endian uint32 magic=42、第二 uint32=1、offset 8 为 0，其余清零；必须收到两字节 `01 00`。外层总超时 2 秒，接收等待 700 ms。本应用绝不发送 start 包，绝不通过此 socket 传 PCM。

已验证 profile：device=dali，ROM=OS4.0.3.0.XONCNXM，HAL 文件 `/vendor/lib64/hw/audio.primary.mediatek.so` SHA256 为 `e65ebef97c34c0dd7e1b586f683e742238d56bcfaa85715a8c6b1c630b603af8`。未知 profile 跳过通知，保留 PCM 释放结果并在界面报告未验证；连接、占用、ACK 或超时失败也独立报告，不能假称 A2H 恢复。不对其他机型直接套用包格式或研究偏移。

`ROUTE_RESTORED` 只确认本应用 PCM 退出和启动基线读回；`hal_stop=confirmed` 确认停止包 ACK；`next_source=A2H` 只确认选择器读回。三者均不能代替电流或声学验收。通知失败仍完成已验证的 PCM 释放，失败原因保留在 `/data/adb/soundengine/last-handoff`。未知 owner、外部 A2H 或外部 PCM 不接管。

本次验证没有修改 Lite 配置、系统媒体音量、DSP、vendor 文件或固件。新的恢复方案只作用于声动引擎自己的 PCM 生命周期。更多实测与回滚记录见本地证据包及[专项修复报告](2026-11-30_PCM-A2H-handoff-report.md)。

## 复现与验证

1. 在系统未占用A2H且SourceOff时启动PCM；记录token、writer PID/starttime和PCM FD。
2. 使用应用按钮/通知/磁贴停止，确认ROUTE_RESTORED属于同token且SourceOff、通道Off、无writer和pcm-state。
3. 分别终止本应用进程和自己的wrapper；监督器应在数秒内回收同一代次，绝不杀其他PID。
4. 从未知PCM或A2H启动应拒绝，且控件保持原值；注入恢复setter失败应报错，不出现成功确认。
5. 更改低于66%的增益，writer PID/token保持不变；高增益仍经过原安全确认。
6. 保持酷狗播放并停止PCM，区分PCM释放结果与HAL/A2H恢复结果。build 12 已通过这项 HAL 状态与路由验收；不以此替代出振测量。

构建：JDK21、Android SDK37、Miuix0.9.4；运行gradlew assembleDebug testDebugUnitTest lintDebug。native writer及Root STOP helper可由tools/build_pcm_writer.py、tools/build_pcm_handoff.py从公开源码重建；STOP helper 使用 NDK、无需 ROM 库；writer 的 ROM tinyalsa仅用于链接，不分发。

参考：[Android AudioRecord](https://developer.android.com/reference/android/media/AudioRecord)、[Linux PR_SET_PDEATHSIG](https://man7.org/linux/man-pages/man2/PR_SET_PDEATHSIG.2const.html)。设备结论以本次K80U实测为准。

脚本集成回归：设置ADB环境变量指向授权调试设备后，运行python tools/test_pcm_route.py . --label MODIFIED。它将生产路由脚本中的mixer和所有权目录重定向至/data/local/tmp/bcm-pcm-fixture，使用文件模拟器验证；不会写真实mixer。实验仅适用于有Root授权的开发设备，并会创建本测试自己的临时进程。
