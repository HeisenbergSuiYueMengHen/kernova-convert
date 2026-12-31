# Convert 发布

版本只属于 com.kernova.convert。本库唯一的 APK 是 Kernova-Convert-0.y.z.apk。治理与共享库各自固定提交，不跟发产品标签。

1. 修改 VERSION 与 CHANGELOG.md，API 28 以上的安装码取 y × 10000 + z × 10。仅允许 0.y.z，每段至多 999。禁止降级或复用已发布的标签。用 Git 子模块固定依赖，调整后在同一个 PR 复核构建和交互。
2. 运行 `python3 release.py check`、`python3 -m unittest` 和 `python3 release.py package`。需要 Android Build Tools 36.0.0 和本机预览签名。产物在 build/distribution 下。验证升级和取消路径。核查证据与许可，保留原生工具和对应源码。正式版另需受控签名和全量验收。
3. main 检查通过后，用 `git tag -a v$(cat VERSION) -m "Kernova Convert $(cat VERSION)"`，再执行 `git push origin v$(cat VERSION)`。标签和主线的 CI 都通过后，发布者用 gh、curl 和 `python3 release.py publish` 发布。
4. 发布脚本限制 GitHub 所有人与仓库 ID、包名、版本、签名指纹和来源。先上传草稿，按文件恢复，校验 GitHub 返回的摘要后发布到普通 Release，使测试用户可从 latest 查询。禁止把密钥或凭据写进提交和日志。下载后可运行 `shasum -a 256 -c SHA256SUMS`。故障通过更高修复号向前更新。
