# 更新记录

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
