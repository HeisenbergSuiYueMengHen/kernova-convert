# Kernova Convert

Android 本地文件转换与 PDF 编辑。仅在本仓库发布 Convert。

[下载最新 APK](https://github.com/HeisenbergSuiYueMengHen/kernova-convert/releases/latest) · [变更记录](CHANGELOG.md) · [发布流程](RELEASE.md) · [Kernova](https://github.com/HeisenbergSuiYueMengHen/kernova)

**迁移旧预览版**　旧更新地址已停止使用。请从上方下载新版覆盖安装一次，之后点击设置里的「检查更新」即可匿名查询。下载完可回到对话框校验 APK。预览版供测试，非商店正式版本。

## 在手机上使用

- 首页提供图片转 PDF、PDF 编辑、图片转换、视频转换、音频转换和快捷工具。点「全部文件」自动判别类型。相册或文件管理器也可分享图片、视频、音频、PDF 和文本到应用。
- 在编辑器点底部模式切换工具。用上方箭头撤销、重做，点「…」改名和设置输出。点左上角关闭可保留当前草稿。导出后还需在任务页保存到系统目录，或者直接分享。
- 图片和 PDF 支持缩略图切换、双击或双指缩放、全屏预览。可点裁剪尺寸精确输入边界。点缩略图左侧的网格进入整理页，长按拖动排序，点圆圈进行批量操作。图片转 PDF 可以设置纸张、方向、页边距、底色和清晰度。
- PDF 点缩略图右侧的加号合并文件，在「页面」里前移、后移、旋转、复制和删除，在「标注」里手写圈画，在「选页」里点缩略图增减页面或输入范围，例如 `1,3-5,8`。页码按当前顺序计算。输出支持合成一份、逐页拆分、逐页转图或提取已有文字。
- 音视频可拖动时间轴两端，点时间数字输入起止秒数。点播放试听源片。视频停止时可在画面上裁剪，底部切换格式、最长边、帧率、质量和声音设置。视频切换到音频格式即可提取音轨。全批次共用输出参数，每项可分别截取。
- 在任务或历史里点文件打开，点分享图标单独分享。向任一侧滑动、长按或点更多，点垃圾桶才移除。可以在提示消失前依次撤销，开始新操作前请完成撤销。已保存的文件仍在原目录。
- 历史里点批次展开文件。可移除单条、整组，或从右上角菜单清空。设置里的「记录保存历史」只影响后续保存，不清除已有记录。
- 批量结果通过系统文件夹选择器保存。一次保留一个工作区，创建新任务前请保存需要的结果。草稿和临时文件保存在应用私有目录。历史记录可关闭，最多保留 40 次保存记录。转换期间请保持应用在前台。

## 格式和边界

| 类型 | 支持范围 |
| --- | --- |
| 静态图片 | 输出 PNG、JPEG、WebP、BMP、TIFF、GIF、ICO、TGA、QOI、PPM、AVIF，以及支持编码的设备上的 HEIC。输入还可尝试 SVG、DNG、PSD、JPEG 2000 等，取决于具体编码和系统解码器。多层文件按可读的合成图处理。 |
| 色彩 | Display P3 与 16 位 PNG 等输入统一转换到 8 位 sRGB。不会保留原始广色域、HDR 增益图或高位深。JPEG、HEIC、AVIF 等输出使用底色合成透明区域。 |
| 视频 | MP4（H.264、H.265、AV1）、MOV、MKV、WebM、AVI、FLV、TS、MPEG、M4V、WMV、3GP。另可导出 GIF 与动态 WebP。输入支持更多容器和编码，包括 FFmpeg 可读的常见本地流。 |
| 音频 | MP3、M4A（AAC）、裸 AAC、FLAC、WAV、Ogg Vorbis、Opus、AIFF、ALAC、AC3、WMA、MP2。输入还包括可解码的 AMR、APE、DTS 等。 |
| PDF | 页面级编辑和矢量笔迹。输出 PDF、PNG、JPEG、WebP 或 TXT。可见边界裁剪不能脱敏，文字提取按原始整页读取。笔迹写入页面内容。已签名、受保护文件、复杂交互表单及特殊字体可能无法编辑或保留。没有 OCR、原文改字或数字签名功能。 |
| 文档 | 纯文本与 Markdown 等可转 TXT、HTML、MD、PDF。HTML 输入按文本提取。DOCX、PPTX、XLSX、ODT、ODS、ODP、EPUB 仅抽取文字后重排。CSV、TSV 与 JSON 对象数组可互转。SRT、VTT、ASS/SSA 字幕可转 SRT、VTT、ASS、TXT、PDF。 |
| 压缩 | 任意文件打包 ZIP，ZIP/JAR/CBZ 与单层 GZ 解压。提取为同一目录中的独立文件，重名编号。最多 1,000 个条目、总计不超过 2 GiB，并受剩余空间约束。 |

不承诺任意格式两两互转。移动设备性能、内存、编码参数、加密和源文件损坏均会影响结果。视频使用首个普通视频轨及首条音轨，转换至 SDR 常用像素格式，尺寸取偶数，不复制独立字幕轨、章节或附件。预览播放依赖 Android 播放器，导出由离线媒体引擎执行。AV1、HEVC、大分辨率和长片的软件编码耗时较长。动画在静态图片模式只取首帧，导出前会确认。动态 WebP 导入使用临时无损 APNG，超大文件受内存与空间保护限制。

每次可选最多 500 个文件，单个文件上限 12 GiB，PDF 总计最多 5,000 页，一次组装最多 48 份不同 PDF。普通文本上限 8 MiB，Office 压缩包上限 100 MiB。大图受像素数和设备堆限制，必要时降低尺寸、DPI 或选均衡。应用不申请全盘读取权限。转换在本地执行，仅手动在线检查更新时连接 GitHub。系统文件提供方仍可能同步云目录。

## 构建

JDK 21、Android SDK 36，最低 API 28。克隆时同时获取锁定的 [KUI](https://github.com/HeisenbergSuiYueMengHen/kernova-kui) 与 [Updates](https://github.com/HeisenbergSuiYueMengHen/kernova-updates)。GitHub 自动生成的源码压缩包不含子模块内容，完整工程请按标签递归克隆。

```sh
git clone --recurse-submodules https://github.com/HeisenbergSuiYueMengHen/kernova-convert.git
cd kernova-convert
git submodule update --init --recursive
./gradlew :app:assembleDebug :app:testDebugUnitTest :updates:testDebugUnitTest
```

包名 com.kernova.convert。源码不含预览私钥，自行构建的 APK 签名与发布包不同。正式发布需独立签名与真机验收。转换逻辑在 app，媒体工具、编译参数、授权文本和对应源码在 [native](native/README.md) 与 [应用授权目录](app/src/main/assets)。FFmpeg 启用 GPL 组件。升级依赖或修改原生程序须复核来源、许可和构建说明。

[Android 规范](https://github.com/HeisenbergSuiYueMengHen/kernova-android-standards) · [UI 审查室](https://github.com/HeisenbergSuiYueMengHen/kernova-ui-review)
