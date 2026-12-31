# Android 本地媒体工具

应用在私有安装目录中启动三个命令行程序。libffmpeg.so、libffprobe.so 为静态链接媒体库的 FFmpeg 8.1.4 工具，libanimation.so 是以 libwebp 和系统 zlib 为基础的动画解码小程序。文件使用 Android 原生库命名及安装方式，作为独立进程运行。无网络协议，输入仅限已复制到工作区的文件。媒体处理不调用 shell。

## 对应源码和编译

同目录的 src 保存实际使用的源代码包。x264 stable、x265 4.1、libaom 3.13.1、dav1d 1.5.3、libvpx 1.16.0、LAME 3.100、Opus 1.5.2、libwebp 1.6.0、FFmpeg 8.1.4 和构建工具 pkgconf 2.4.3。生成配置、交叉编译标志及源码兼容调整都在脚本中。FFmpeg 启用 GPL 配置。各版权和授权文本见各源码包以及应用 assets 中的 Codecs.txt、Libraries.txt。保留对应源码和构建脚本与预览 APK 一并交付。

本次使用 macOS、Xcode 命令行工具、CMake、Python 3、Meson 1.13.1、Ninja 1.13.2 和 Android NDK 28.2.13676358。配置 ANDROID_HOME 或 ANDROID_NDK_HOME 后，在 native 目录运行以下命令。建议用路径无空格的独立构建目录。

```sh
set -eu
shasum -a 256 -c SHA256SUMS
scripts="$PWD"
work=$(mktemp -d)
cp -R src "$work/"
cd "$work"
python3 -m venv media-tools
. media-tools/bin/activate
python3 -m pip install meson==1.13.1 ninja
for abi in arm64-v8a armeabi-v7a x86_64; do
    JOBS=5 bash "$scripts/build.sh" "$abi"
done
cp -R out/* "$scripts/../app/src/main/jniLibs/"
```

如更换 NDK 或编解码器版本，请从空目录重新构建。检查 ELF LOAD 段对齐和 APK 对齐后，在目标架构上复测。Android 应用构建另见上级 README。

公开构建在复制完成后于仓库根执行 `python3 native/normalize_paths.py`，把编解码器诊断字符串中的本地 SDK 路径替换为等长构建路径。保留原配置、源归档和许可。此步骤在签名之前进行。
