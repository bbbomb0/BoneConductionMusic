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
