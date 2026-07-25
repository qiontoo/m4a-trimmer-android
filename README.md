# M4A 音频裁剪

一款完全离线的 Android M4A/AAC 开头裁剪工具。使用 Kotlin、Jetpack Compose、Material 3、`MediaExtractor`、`MediaMuxer` 和 `MediaCodec`，最低支持 Android 8.0（API 26）。

## 安装

1. 下载 GitHub Release 或项目构建产物中的 `app-debug.apk`。
2. 在 Android 系统设置中允许当前文件管理器安装未知来源应用。
3. 打开 APK 完成安装。应用不申请网络权限、存储权限或其他敏感权限。

本地构建后的 APK 位于：

```text
app/build/outputs/apk/debug/app-debug.apk
```

## 支持格式

- 输入：扩展名为 `.m4a`，且容器中包含 AAC 音频轨道。
- 输出：只包含 AAC 音频轨道的 M4A 文件。
- 裁剪时直接复制 AAC 压缩采样，不重新编码，不降低音质。
- 不复制输入中的视频轨道、封面视频轨道或其他非音频轨道。

## 安全机制

“保存为新文件”是默认方式。“替换原文件”只有在 Storage Access Framework 确认提供方允许写入时才可选择，并要求二次确认。

替换过程依次执行：缓存备份原文件、生成裁剪临时文件、使用 `MediaCodec` 完整解码临时文件、校验时长误差不超过 1 秒、写回原 URI、再次完整解码验证、删除备份。写回或最终验证失败时会立即尝试用缓存备份恢复，并验证恢复结果。临时结果验证成功前不会删除、清空或覆盖原文件。

## 已知限制

- 仅支持 AAC 编码的 M4A 文件，不支持 MP3、FLAC、Opus、DRM 或损坏文件。
- 裁剪点会落在删除时长之后的首个可用 AAC 采样边界，通常有几十毫秒级差异。
- 部分云盘或只读文档提供方不支持覆盖原 URI，此时只能另存为新文件。
- 页面旋转和应用切换不会中断当前任务；系统强制结束应用进程时，未完成任务不会自动恢复。
- Debug APK 使用 Android SDK 调试签名，适合直接安装和个人使用；正式商店发布应改用独立发行密钥。

## 构建与测试

环境：JDK 17、Android SDK 35、Gradle Wrapper 8.10.2。

```powershell
.\gradlew.bat testDebugUnitTest lintDebug assembleDebug
.\gradlew.bat connectedDebugAndroidTest
```

Windows 上若工程父目录含中文字符，部分 Gradle Test Worker 版本会错误编码测试类路径。`scripts/sync.ps1` 会自动建立临时 ASCII 盘符映射后构建；也可手动用 `subst` 映射后运行上述命令，源码位置不会改变。

仪器测试使用项目内 6 秒 AAC-LC/M4A 测试音频，重复验证另存为和替换原文件流程，包括临时文件完整解码、写回顺序、最终文件完整解码及缓存备份清理。

### 实际验证结果

2026-07-25 已实际运行并通过：

- JVM 单元测试 7/7：时间转换、输入校验和裁剪后时长计算。
- Android Lint：通过，无报错。
- Debug APK 和仪器测试 APK：编译成功。
- Android API 35 模拟器仪器测试 2/2：6 秒 AAC-LC/M4A 删除开头 2 秒后另存为新文件，以及按安全顺序替换原文件；两个结果均完成解码和时长校验。
- GitHub Actions 记录：[Android quality #30157511112](https://github.com/qiontoo/m4a-trimmer-android/actions/runs/30157511112)。

本地 Debug APK SHA-256：

```text
E658DD8DA8D66F2B184AB96E182EA01998C86E0B048F3F5D21CDDE7238E0F7AC
```

## 同步

仓库配置了 `.githooks/post-commit`，本机启用 `core.hooksPath=.githooks` 后每次提交会自动推送到 GitHub。也可运行：

```powershell
.\scripts\sync.ps1 -Message "说明本次更改"
```

同步脚本会先运行单元测试、Lint 和 APK 构建，通过后才提交并推送。
