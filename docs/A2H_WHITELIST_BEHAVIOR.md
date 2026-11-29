# K80U 上 PCM 捕获与 A2H 白名单的边界

**记录范围：** REDMI K80 Ultra（`dali` / `25060RK16C`），HyperOS `OS4.0.3.0.XONCNXM`；以下为 2026-11-29 的一次设备快照，不代表其他 ROM、其他时间或所有 A2HHook 配置。

## 结论

本应用的系统音频直通使用 CS40L26 的 **PCM** 输出源。A2HHook 的应用白名单是另一条 **A2H** 路由的门控状态，抖音未列入该次 A2H 白名单，但抖音音频仍经 Android `MediaProjection` 获得非零 PCM 输入并送入 0916C PCM 路径。因此，**该次 PCM 捕获不依赖抖音进入 A2HHook 白名单**。

这项记录不等于 A2H 白名单本身的独立声学 A/B 验收；没有仅凭白名单状态或驱动计数声称 A2H 马达输出成功。

## 设备快照

| 项目 | 该次读回 / 观察 |
| --- | --- |
| A2HHook 模式 | whitelist |
| 配置 revision | 260（当次状态） |
| 当次已启用包 | `cn.kuwo.player`、`com.netease.cloudmusic`、`com.kugou.android.lite` |
| 当次抖音白名单项 | `com.ss.android.ugc.aweme`：disabled |
| Douyin 系统捕获 | 用户授权后 PCM 输入峰值非零 |
| Douyin 测试输出源 | `Haptics Source=PCM`、PCM slot 2、DL8 CH1 On / CH2 Off |

白名单是随用户和模块配置变化的状态表；上表仅描述这一次只读快照。不要把包名列表写死为应用的运行前提。

## 为什么 PCM 与 A2H 不能叠加

K80U 本机 mixer 暴露 `Haptics Source` 选择器；该次只读枚举为 `Off / PCM / A2H`。CS40L26 公开 codec 驱动实现也将 PCM 和 A2H 接到同一个输出选择节点。该 upstream 驱动只作为设计实现参照，不是此 MediaTek ROM 的源代码；本机结论以 K80U 当次 mixer 读回为准。

因此，声动引擎的歌曲直通选 PCM；独立测试原厂 A2H 时，应先停止 PCM 引擎，再切换到 A2H。不要在播放中同时打开两种源，也不要把 A2HHook 白名单启用误读为当前输出已选 A2H。

## Android 捕获的额外条件

`MediaProjection` 需要系统授权；播放端还须允许 playback capture。DRM、源应用显式禁止录音、音频 usage 或 ROM 策略都可能阻止捕获。抖音在本次配置下成功进入 PCM 只证明当次播放会话可捕获，并不保证其所有版本或所有内容均可捕获。[Android 官方 playback capture 说明](https://developer.android.com/media/platform/av-capture)

## 后续单独验证 A2H 时

1. 停止本应用 PCM 引擎和 writer，确认输出源不再是 PCM。
2. 保存当时 A2HHook 配置与 mixer 状态；选择 A2H 后，再用一个启用包和一个禁用包做对照。
3. 同时记录前台包名、输出源、驱动观测和停止后的恢复状态。
4. 不把白名单配置、`playing=false` 或未校准的 VMON/IMON 计数单独当作马达声学输出结论。

用户此前确认媒体音量为零时马达仍随歌曲输出振动并伴随声音；这是 PCM 路径的用户实测，不是 A2H 白名单声学测试，也不代表校准过的 SPL 或音频保真度。
