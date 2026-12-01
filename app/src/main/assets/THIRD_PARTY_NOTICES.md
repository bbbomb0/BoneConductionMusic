# 第三方声明

本项目包含或依赖下列第三方组件。各组件仍按各自许可证发布；仓库根目录 GNU GPL v3.0 只授权本项目原创源代码，不替代第三方许可。

| 组件 | 用途 | 来源 / 许可 |
| --- | --- | --- |
| Miuix 0.9.4 | Compose UI、Preference 与连续深度 Nav 组件 | [compose-miuix-ui/miuix](https://github.com/compose-miuix-ui/miuix)，Apache-2.0 |
| AndroidX Activity Compose | Activity / Compose 集成与 Activity Result API | [AndroidX](https://developer.android.com/jetpack/androidx)，Apache-2.0 |
| Kotlin serialization | 关于页路由键的保存与恢复 | [JetBrains/kotlinx.serialization](https://github.com/Kotlin/kotlinx.serialization)，Apache-2.0 |
| Lucide Heart | 关于页赞赏入口图标 | 来自 A2HHook 保留的 Lucide vector；ISC / Feather 声明全文见 [licenses/Lucide.txt](licenses/Lucide.txt) |
| A2HHook / Lite 关于页资产 | GitHub、QQ、酷安、赞赏方式图标及三个本地二维码 | 按项目机主明确要求从其 A2HHook / Lite 资料复用，保持原始字节；品牌归各自权利人所有，二维码不属于本项目 GPL-3.0 授权的程序代码 |
| `com.gaolou.boneconduction.OggEncoder` 与 `app/src/main/jniLibs/*/libhapticogg.so` | ANDROID_HAPTIC OGG 音频编码 JNI 接口及预编译实现 | 为兼容原设计提供的独立第三方组件；本项目按原设计作者授权保留。GPL-3.0 不对这些文件进行再许可 |

分发包含上述依赖的 APK 或重新打包内容时，请一并遵守相应第三方许可证及其随包版权声明。

`pcm_streamer.cpp` 为本项目 PCM writer 实现；随包 arm64 可执行文件动态依赖目标 ROM 提供的 tinyalsa。ROM 的 `libtinyalsa.so` 不包含在仓库或 APK 中。资产来源及 SHA-256 列在 [About 资产清单](assets/about-assets.json)。


# 本次候选补充（以下更新 native 对应源码说明，既有条目保留）

# 第三方来源与许可证

应用保持 GPL-3.0。未改变原有图标、关于页、署名和赞赏资源。

| 组件 | 固定来源 | 许可与本次动作 |
|---|---|---|
| audio-coupled-haptics | Hong-agent，04ebab9307f8ae577066bdb0b0746a1c24b6ce48 | MIT；版权与全文在 licenses/audio-coupled-haptics-MIT.txt。采样算法为本项目新实现；沿用其 OGG JNI 编码器并仅适配 JNI 类名 |
| libvorbis | 参考树 vendored source；info.c 与官方 v1.3.7 去 CRLF 后相同 | BSD；全文 licenses/libvorbis-COPYING.txt。构建实际使用的完整源码随 app/src/main/cpp/hapticogg/third_party 提供 |
| libogg | 参考树 vendored source；framing.c 与官方 v1.3.5 去 CRLF 后相同 | BSD；全文 licenses/libogg-COPYING.txt。不能仅由该单文件判定整个源码树逐文件等同官方 tag |
| Miuix | 0.9.4 / 39c40f99844227b853f0049a0933b1f3ae6c00ba | Apache-2.0；依赖版本保持。既有主题与资源保留 |
| PCM writer / handoff | build12 feb91460723a02cb68bc7040ff68948a235682bb | 应用源码；writer 仅新增成功 pcm_write 帧计数。handoff 字节保持 |

原有闭合来源不明的 libhapticogg.so 已记录在 BASELINE.zip；候选的两 ABI 库由本次附带源码和 NDK r26d 实际编译，源码/二进制哈希记录于交付根目录 native-provenance.json 与 native-build/binaries.json。这证明本次构建对应关系，不声称历史二进制已获得可复现构建证明。

libtinyalsa.so 仅使用既有目标 ROM 档案链接 PCM writer，不分发 ROM 库。候选仍依赖运行设备的 tinyalsa ABI，未知 ROM 不据此承诺兼容。
