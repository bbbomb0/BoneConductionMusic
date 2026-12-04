# 1.3.0 实现与边界

## 项目与安装身份

GitHub 仓库和 Gradle 工程名为 SoundEngine，1.3.0 安装包的 applicationId 为 io.github.bbbomb0.soundengine。内部 namespace 与既有 JNI 桥接类名保留，避免为了外部包名重排已验收的音频实现。Android 以 applicationId 区分应用，新包不能自动覆盖旧包或读取旧包私有设置；本次开发设备的迁移是独立验证操作，不是 App 自带自动迁移功能

## 音频主链

系统音频或麦克风采集 → urgent-audio capture thread 内联单声道 DSP / 同步 → 唯一增益与 ±8192 限幅 → 有界 Java PCM 队列 → framed-v1 或 generation-checked shm-v2 → native tinyalsa PCM writer

原曲关闭新增处理时保持旧 PCM 数值路径。人声清晰最初由 PR #2 提供，当前实现进入统一 PcmProcessor，并由 VoiceClarityTest 覆盖开关、滤波响应、限幅与参数保存；没有把 PR #2 已撤回的动态效果重新塞回引擎

处理模式是用户可选的软件 DSP，不修改芯片固件。0 ms 表示不额外排队；负同步减少可减少的采集等待，不能预测未来音频。缓冲切换不重新申请投屏授权，仍可能有短暂间隙

实时 PCM 调用新增 caller-owned 输出缓冲，DSP 每块不再创建新的 `byte[]`。Java writer 块池扩到 32 块并在引擎启动时预分配；压力超过有界块池时淘汰旧队列音频并累计丢帧，不在 capture 线程临时创建缓冲。

## 视觉支路

最终 PCM → 32 个预分配视觉槽（只在播放页可见时复制）→ 8192 帧环形窗 → 最新 2048 帧 Hann / 减 DC / FFT → 32 个近似对数频带 → UI Canvas

先提交音频，再将小块样本复制到独立视觉槽。FFT 不在音频线程执行，视觉支路不要求音频线程等待；槽在 worker 慢于生产者时会覆盖旧块并计数，不回放积压动画

48 kHz / 2048 点，频点间隔 23.4375 Hz。幅值 A=2·max(|FFT[k]|)/sum(Hann)，dBFS=20log10(A)，显示 clamp((dBFS+78)/66,0,1)。起音 35 ms、释放 200 ms、峰值保持 130 ms。频谱不是硬件马达振幅、频响或声压测量

## 停止主链

停止接收 → 清空待处理块 → 串行完成原生 STOP 与会话回执 → 中断/等待处理线程 → 确认本地线程、writer 与路由已释放

PcmProcessingOutput.stop 先等待 delegate.stop，再中断处理线程，防止多个 stop 调用打断正在等待回执的线程。缺失凭据、本地线程未退出或真正恢复失败仍保留阻止重启的保护

## Miuix 交互

主 App 与独立示例保持同一套语义：反馈服务于有效操作；PCM、自检或未完成释放时，界面触感让出马达；系统禁用触感、减少动态效果等偏好继续受到尊重。动画与频谱不进入实时 DSP 线程
