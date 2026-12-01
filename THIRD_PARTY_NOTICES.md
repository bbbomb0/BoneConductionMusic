# 第三方来源与许可证

项目原创代码按 GPL-3.0 发布；这不会替代第三方各自许可。现有作者、原设计署名、图标与自愿赞赏资产保持

| 组件 | 本版本来源与范围 | 许可 |
|---|---|---|
| Miuix | 固定 0.9.4；UI、Preference、Nav 与语义主题 | Apache-2.0 |
| AndroidX Activity Compose | Activity / Compose 集成 | Apache-2.0 |
| Kotlin serialization | 关于页路由状态保存 | Apache-2.0 |
| audio-coupled-haptics | Hong-agent / 04ebab9307f8ae577066bdb0b0746a1c24b6ce48；沿用 OGG JNI 编码实现并适配 JNI 类名 | MIT，全文见 licenses/audio-coupled-haptics-MIT.txt |
| libvorbis / libogg | 实际构建使用的 vendored source 随 app/src/main/cpp/hapticogg/third_party 提供；不声称整个源码树逐文件等同官方 tag | BSD，全文见 licenses/libvorbis-COPYING.txt 与 licenses/libogg-COPYING.txt |
| Lucide Heart | 经 A2HHook 保留的矢量图标 | ISC / Feather，见 licenses/Lucide.txt |
| A2HHook / Lite 资产 | 按项目所有者要求复用关于页图标与支持方式素材；品牌归权利人，二维码不属于 GPL 程序代码许可 | 按授权保留原始字节，清单见 assets/about-assets.json |
| 人声清晰贡献 | 本地主机（酷安 8369382） / localhosts-A（GitHub） / PR #2；合并历史保留，当前功能整合进统一 DSP | 按本项目 GPL-3.0 范围发布 |

当前两 ABI 的 libhapticogg.so 已从随附源码构建；历史 1.2.6 原包包含的旧库与本次重建库不能混为同一份二进制。JNI 保留 com.gaolou.boneconduction.OggEncoder 名称用于兼容既有调用，不代表本项目拥有第三方品牌

PCM writer、路由脚本、停止助手与 ELF 协议探针源码随 app/src/main 提供。ROM 的 libtinyalsa.so 仅用于链接且不随仓库/APK 分发，未知 ROM 仍需独立验证

分发 APK、源码或重打包内容时，应同时遵守上述组件的许可证、NOTICE 与随附版权声明
