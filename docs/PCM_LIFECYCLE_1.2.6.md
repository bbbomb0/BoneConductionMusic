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

ROUTE_RESTORED仅表示本应用writer已退出且启动基线Off/通道Off读回匹配。HAL_REEVAL=requested仅表示已请求AudioManager参数重评估；二者都不是A2H活动、出振或声学测量。系统音乐触感关闭或未知时不请求enable。

## 尚未解决的跨项目边界

实机观察：PCM停止后SourceOff、两通道Off、无writer和owner，但酷狗持续播放时没有自动回到A2H。一条mediaHapticFeedback=enable通知没有使选择器恢复；实验disable/enable也未恢复，最终代码已去除该循环。先前重新建立播放时曾观察A2H选择，不能推断全部场景均可恢复。

后续Lite/HAL工作需要同时记录前台策略、播放track/port/session、真实振动流状态与A2H源读回；不要用补丁verified或无错误日志替代输出验收。本候选不会通过强制A2H掩盖这一边界，也不应作为端到端A2H问题全部解决的正式版本发布。

## 复现与验证

1. 在系统未占用A2H且SourceOff时启动PCM；记录token、writer PID/starttime和PCM FD。
2. 使用应用按钮/通知/磁贴停止，确认ROUTE_RESTORED属于同token且SourceOff、通道Off、无writer和pcm-state。
3. 分别终止本应用进程和自己的wrapper；监督器应在数秒内回收同一代次，绝不杀其他PID。
4. 从未知PCM或A2H启动应拒绝，且控件保持原值；注入恢复setter失败应报错，不出现成功确认。
5. 更改低于66%的增益，writer PID/token保持不变；高增益仍经过原安全确认。
6. 保持酷狗播放并停止PCM，区分PCM释放结果与HAL/A2H恢复结果。当前第6项的A2H恢复仍未通过。

构建：JDK21、Android SDK37、Miuix0.9.4；运行gradlew assembleDebug testDebugUnitTest lintDebug。native writer及Root DEX可由tools/build_pcm_writer.py、tools/build_pcm_handoff.py从公开源码重建；ROM tinyalsa仅用于链接，不分发。

参考：[Android AudioRecord](https://developer.android.com/reference/android/media/AudioRecord)、[Linux PR_SET_PDEATHSIG](https://man7.org/linux/man-pages/man2/PR_SET_PDEATHSIG.2const.html)。设备结论以本次K80U实测为准。

脚本集成回归：设置ADB环境变量指向授权调试设备后，运行python tools/test_pcm_route.py . --label MODIFIED。它将生产路由脚本中的mixer和所有权目录重定向至/data/local/tmp/bcm-pcm-fixture，使用文件模拟器验证；不会写真实mixer。实验仅适用于有Root授权的开发设备，并会创建本测试自己的临时进程。
