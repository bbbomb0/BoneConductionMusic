# 更新记录

## 1.2.6 · build 12 · 2026-12-01

- 未知 PCM 不再依据控件组合被认领；按完整控件名与类型验证路由。
- Root kernel flock、boot/PID-starttime/token journal、独立监督器，正常或异常退出都回收本应用 writer；native writer 增加父进程死亡退出保护。
- 恢复命令逐项检查并读回；同一代次恢复确认，失败保留证据并明确报错。
- 有界异步 PCM 队列，阻塞写入不会持有采集/停止公共锁；增益更新保留 writer PID 与路由代次。
- 服务控制在串行后台线程执行，启动失败或运行中断时清理录音、Projection 和前台服务。
- 在已匹配的 dali ROM/HAL 上，经同会话释放凭据、独占 PCM 与控件读回检查后发送原厂 STOP 消息，确认 ACK 后由系统自行恢复 A2H 策略
- 历史实机记录覆盖正常停止、App/wrapper 异常退出和重复交接；确认 HAL 状态与路由恢复，不声称已测马达电流或声学频响

## 1.2.5

- 系统音频与麦克风接入 K80U 0916C 原始 PCM；启动错误明确报告，不静默回退波形。移除 Shizuku 依赖和会话静音代码。
- PCM 增益默认 35%，保留用户保存值。66% 及以上弹出强制安全警告，等待 30 秒或累计点击“接受”10 次后应用；界面只显示倒计时，不显示点击次数或十次点击说明。
- “不接受”先停止采集、自检和 PCM、恢复路由，再移除本应用任务并结束自身进程，不删除个人设置。服务与 sink 同步检查确认状态。
- Miuix 0.9.4 原生可折叠 TopAppBar / MiuixScrollBehavior、Card / SmallTitle、SwitchPreference、OverlayDropdownPreference、ArrowPreference 和 BasicComponent。展开收起使用 Folme 弹簧。
- 完整关于页、作者署名、支持者“凡a心”酷安直达、GitHub / QQ 图标和三种赞赏；保留“共振结”图标、统一通知 / 磁贴及渠道名称。
- 应用版本 1.2.5，构建号 10；高增益状态单元测试及真机验证记录随源码提供。

- 原创代码切换为 GPL-3.0，保留第三方许可与署名。

## 1.1.0

- 历史基线：Android 系统音频 / 麦克风采集、通用触觉输出、Miuix 设置界面、通知和快捷磁贴。
- 基线包含 Shizuku 会话静音；当前版本已移除。
