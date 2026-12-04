# PCM 管道新鲜度与重同步

PCM 的 capture 与 tinyalsa writer 分线程运行。采集线程不等待原生写入；Java 队列按帧数限制，写入队列在启动时预分配 32 个块。容量以常见的 128 帧小块估算覆盖 80 ms 队列和一个在写块。更小的异常短读若耗尽块池，会计为应用侧丢帧并回收最旧排队块，不在采集线程临时分配新块。

`PcmPipe.offer()` 记录块进入写入队列的 monotonic 时间。这个时刻发生在 `AudioRecord.read()` 返回及 DSP 之后，适用于计算应用队列之后的包龄，不是物理采集时间戳，也不包含完整系统 mixer 等待。Android `AudioRecord.getTimestamp()` 可观察更靠近采集边界的帧/时钟信息；当前运行链尚未将其接入端到端测量。

原生在处理每个输入包时限制包龄：正常状态的门限为当前 ALSA 环长与 24 ms 两者取大值；恢复追赶时使用 6 ms。此门限用于处理已进入应用队列、进程管道或共享映射入口的数据，不能取消已经阻塞的 `pcm_write()`，也不是扬声器到马达的总延迟。

当前应用优先使用 `shm-v2`；系统低于 API 33、映射文件无法创建或 writer 不可用时回退到 `framed-v1`。`shm-v2` 的 8 字节单调 doorbell 序号与槽内 64 位 generation 必须相等。每槽会先发布无效 generation，再写 header 与样本，最后用 Java release store 提交 generation；原生用 acquire load 在复制样本前后核对。若消费者停顿超过 32 槽导致旧 doorbell 指向新一代槽，native 丢弃不匹配的通知、清空本次未提交部分并进入追赶态，不把新样本冒充为旧序号。

`PCM_RESYNC` 与 `PCM_PROGRESS` 分别带有累计 `overwritten_doorbells`、过期丢弃帧和重同步事件。应用 JSON 与运行详情单独列出这些字段。它们描述软件队列/协议清理；tinyalsa 的 `recovered_xruns` 是另外一项库计数。二者都不能证明物理马达响应，也不应合并成“硬件欠载”或“无欠载”。

时间戳仍从处理后的块进入 Java 队列时开始，不是 `AudioRecord` 的捕获边界。为避免隐含精度承诺，报告中应把 SHM 代际覆盖数、应用队列丢帧、原生包龄丢帧、tinyalsa XRUN 计数和用户听感分开记录。
