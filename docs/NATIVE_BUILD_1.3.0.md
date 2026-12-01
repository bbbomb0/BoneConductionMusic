# 重建 native 组件

普通 APK 构建使用已随源码提供的二进制资产。以下命令只在需要重建时使用；重建后应另做目标 ROM 验证，不能把“可编译”写成“全部硬件兼容”

需要 Android NDK r26d。OGG JNI 另需 Android SDK 中的 CMake 与 Ninja

## 停止助手

```bash
python tools/build_pcm_handoff.py --ndk /path/to/android-ndk --output /tmp/pcm_handoff
```

从 pcm_handoff.cpp 与 haptic_stop_protocol.c 一起构建 AArch64 / API29 PIE；只读识别已证明的 STOP 消息语义，不写 HAL 进程内存。未知 ELF 布局拒绝继续，不猜新偏移

## PCM writer

```bash
python tools/build_pcm_writer.py --ndk /path/to/android-ndk --tinyalsa /path/to/target/libtinyalsa.so --output /tmp/pcm_streamer
```

tinyalsa 必须来自你要验证的目标 ROM，仅用于链接，不随项目分发。计数 getter 不能替代完整硬件 XRUN 测量；避免在写入循环重新加入会改变设备状态的查询

## OGG JNI

```bash
python tools/build_haptic_ogg.py --ndk /path/to/android-ndk --sdk /path/to/android-sdk --output-dir /tmp/hapticogg-jniLibs
```

两套 ABI 的源码与许可随 app/src/main/cpp/hapticogg 提供。使用独立输出目录可保留当前验收资产；省略 --output-dir 时会更新 app/src/main/jniLibs 内两个 libhapticogg.so

本次使用 NDK r26d、CMake 3.22.1 实际重建全部四个 native 产物，均编译成功。停止助手与 writer 和随包文件逐字节一致；两套 OGG JNI 库的完整 SHA256 不同，因此不声称整个 APK 或全部 native 库可字节复现。发布 APK 继续保留已经验收的原始 native 资产，逐项结果见 [验证记录](VERIFICATION_1.3.0.md)
