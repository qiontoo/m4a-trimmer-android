# 音频裁剪

一款完全离线的 Android 音频开头裁剪工具。使用 Kotlin、Jetpack Compose、Material 3、Android 原生媒体组件和 Media3 Transformer，最低支持 Android 8.0（API 26）。应用不包含网络权限、广告、统计或账号系统。

## 安装

1. 下载 GitHub Release 或项目构建产物中的 `app-debug.apk`。
2. 在 Android 系统设置中允许当前文件管理器安装未知来源应用。
3. 打开 APK 完成安装。应用不申请网络权限、存储权限或其他敏感权限。

本地构建后的 APK 位于：

```text
app/build/outputs/apk/debug/app-debug.apk
```

## 支持格式

- M4A/M4B 中的 AAC：使用 `MediaExtractor` 和 `MediaMuxer` 直接复制 AAC 压缩采样，输出 M4A，不重新编码。
- MP3：直接复制裁剪点之后的 MP3 压缩帧，输出 MP3，不重新编码。
- WAV/PCM、FLAC、OGG/Vorbis、Opus、AMR 及其他系统可解码音频：裁剪并转为 M4A/AAC。具体可用格式取决于设备自带的媒体解码器。
- 只处理第一个可用音频轨道，不复制视频轨道、封面视频轨道或其他非音频轨道。
- DRM 加密、损坏文件、无音频轨道或系统无法解码的格式不受支持，应用会显示具体中文错误。

文件选择器使用 Storage Access Framework 并允许显示所有文件，再由应用读取真实音轨判断格式，避免存储提供方标错 MIME 类型时隐藏 M4A/MP3。应用也注册为音频的“打开方式”“编辑方式”和“分享至”目标，可从文件管理器直接进入裁剪。

## 安全机制

“保存为新文件”是默认方式。“替换原文件”只有在格式无需转码、Storage Access Framework 确认提供方允许写入时才可选择，并要求二次确认。需要转为 M4A/AAC 的输入只能另存，避免把 M4A 内容写回 `.wav`、`.flac` 等原扩展名。

替换过程依次执行：缓存备份原文件、生成裁剪临时文件、使用 `MediaCodec` 完整解码临时文件、校验时长误差不超过 1 秒、写回原 URI、回读最终文件并比对字节数与 SHA-256、检查音频轨道和时长、删除备份。由于最终文件必须与已经完整解码的临时结果逐字节一致，因此无需对同一音频重复完整解码。写回或最终验证失败时会立即尝试用缓存备份恢复，并对恢复文件执行同样的字节一致性、音轨和时长验证。临时结果验证成功前不会删除、清空或覆盖原文件。

复制和校验使用 256 KiB 缓冲区，处理进度按阶段显示稳定的 `0%`～`100%`，并限制为每变化 1% 更新一次，减少长音频处理时的界面刷新开销。

## 已知限制

- 裁剪点会落在删除时长之后的首个可用压缩帧或音频采样边界，通常有几十毫秒级差异。
- 流复制和转码只保留音频内容，不承诺保留封面、章节、歌词、ID3 或其他容器元数据。
- MP3 无损帧复制结果不保留原文件的 ID3/Xing 头；常规播放和解码可用，但部分播放器对 VBR 时长的估算可能有差异。
- 转码格式会产生一次 AAC 有损编码；AAC/M4A 和 MP3 流复制不会产生额外音质损失。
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

仪器测试使用项目内 6 秒 M4A、MP3 和 WAV 测试音频，验证 M4A 另存、安全替换、MP3 无损帧裁剪、WAV 转 M4A、格式识别、最终文件哈希拒绝篡改，以及 VIEW/EDIT/SEND 系统入口。裁剪临时结果执行完整解码和时长误差校验，最终文件执行逐字节一致性、音轨和时长校验。

### 实际验证结果

2026-07-25 v1.1.1 本地已实际运行并通过：

- JVM 单元测试 7/7：时间转换、输入校验和裁剪后时长计算。
- Android Lint：通过，无报错。
- Debug APK 和包含 7 项测试的仪器测试 APK：编译成功。
- Android API 35 模拟器仪器测试 7/7：M4A 另存和安全替换、确定进度、最终文件哈希防篡改、MP3 无损帧裁剪、WAV 转 M4A、MP3/WAV 格式识别，以及 VIEW/EDIT/SEND 系统入口全部通过。
- GitHub Actions 记录：[Android quality #30161586258](https://github.com/qiontoo/m4a-trimmer-android/actions/runs/30161586258)。
- 最终 APK 未声明 `INTERNET`、`ACCESS_NETWORK_STATE` 或存储权限。

本地 Debug APK SHA-256：

```text
09F74239B20CDEA1D17821A0CB02A0EACBAF80DCFA57DED3301F6622837B4E6C
```

## 同步

仓库配置了 `.githooks/post-commit`，本机启用 `core.hooksPath=.githooks` 后每次提交会自动推送到 GitHub。也可运行：

```powershell
.\scripts\sync.ps1 -Message "说明本次更改"
```

同步脚本会先运行单元测试、Lint 和 APK 构建，通过后才提交并推送。
