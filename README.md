# livesub

给 [offline-translator](https://github.com/DavidVentura/offline-translator) 加实时字幕：抓手机正在播放的系统音频，本地 VAD、识别、翻译，输出一条悬浮字幕。全链路离线。

- 包名 `dev.davidv.translator.livesub`，可与原版共存
- arm64-v8a / minSdk 24 / GPL-3.0 / debug 签名
- 最新 APK 与源码从 [Releases](../../releases/latest) 下载

## 技术选型

| 环节 | 选型 | 关键点 |
|---|---|---|
| 采音 A（root） | uid 1000 下 `app_process64` 起 helper dex，AudioMix 采系统音频经抽象 socket 回传 | AudioMix 直接输出 16 kHz 单声道，无需重采样 |
| 采音 B（Shizuku） | Shizuku UserService 代调 `IMediaProjectionManager.createProjection`，把投影 binder 交给 App 进程，`AudioPlaybackCapture` 采 USAGE_MEDIA | AudioRecord 必须在 App 进程内建，uid 2000 建会被 AudioFlinger 拒 |
| 通道选择 | 有 root 走 A，没有 root 且 Shizuku 就绪走 B | 自动选择，不用手动切 |
| VAD | sherpa-onnx 2.0.4 Silero VAD | 短切句参数 0.25 / 2.5 / 0.15 |
| ASR | SenseVoice int8；同一引擎兼容 paraformer / whisper / dolphin 配置 | 语音进行中每 0.8 s 增量解码，partial 先上屏，final 替换，同句去重 |
| 翻译 | 上游 slimt 引擎，`Application.translationService.translate` | src == dst 时直通 |
| 字幕 UI | WindowManager 悬浮窗，M3 深色 | 沉浸模式：轻点出 ⚙/✕，整块可拖动，LTR 左对齐 |
| 控制入口 | QS 磁贴 + `SubtitleService` 前台服务 | 与上游屏幕翻译磁贴独立 |

## 架构

```
AudioMix / MediaProjection
  → 16 kHz mono PCM16 帧
  → RingBuffer
  → Silero VAD → 短切句
  → VadAsrEngine 增量解码 → AsrEvent(text, final)
  → PipelineController → 同句去重
  → SlimtMtEngine 翻译
  → SubtitleOverlay
```

| 模块 | 文件 | 职责 |
|---|---|---|
| capture | `CaptureHelperMain.java` | uid 1000 helper，注册 AudioMix 并写抽象 socket |
| capture | `RootCaptureClient.kt` | 通道选择：有 root 起 helper 连 socket；否则 Shizuku 路线；都没有则等外部 helper |
| capture | `ShizukuCaptureService.kt` / `ShizukuPlaybackCapture.kt` | UserService 返回投影 binder；App 进程内建 MediaProjection + AudioRecord |
| capture | `PcmFrameDecoder.kt` | `[4B LE len][PCM16 LE]` 帧解析 |
| pipeline | `RingBuffer.kt` / `VadAsrEngine.kt` / `PipelineController.kt` | 缓冲、VAD+ASR、事件合并 |
| pipeline | `SlimtMtEngine.kt` / `MtEngine.kt` / `TextFilter.kt` | 上游翻译桥接、文本过滤 |
| model | `ModelManager.kt` | 7 候选模型 + VAD，hf-mirror 下载、删除、切换、SAF 导入 |
| service | `SubtitleService.kt` | 前台服务，承载 pipeline |
| tile | `SubtitleTileService.kt` | 字幕 QS 磁贴 |
| ui | `SubtitleOverlay.kt` / `LivesubSettingsCard.kt` | 悬浮条、设置页卡片 |

## 安装与授权

装完 APK 后给两项权限，再二选一给采音授权、下载模型：

```sh
su -c 'pm grant dev.davidv.translator.livesub android.permission.RECORD_AUDIO'
su -c 'appops set dev.davidv.translator.livesub SYSTEM_ALERT_WINDOW allow'
```

> `PROJECT_MEDIA` 不用手敲：**拿到特权后启动字幕时应用会自己授**——有 root 走 `su -c appops set <pkg> PROJECT_MEDIA allow`，只有 Shizuku（adb 授权）则走 `Shizuku.newProcess` 跑同一条命令（都在 `startForeground` 之前做，否则带 mediaProjection 的前台服务会被拒）。

| 项 | 做法 |
|---|---|
| 采音 A | KernelSU 授权本应用 root（启动字幕自动补 `PROJECT_MEDIA` appop）|
| 采音 B | 装 Shizuku（或 KernelSU 的 Sui），设置页「字幕」卡片点「请求 Shizuku」（同样自动补 `PROJECT_MEDIA` appop）|
| 模型 | 设置页「模型管理」选模型下载（SenseVoice int8 239 MB + Silero VAD 2.33 MB，hf-mirror），或 SAF 导入已有文件 |

模型放 `Android/data/dev.davidv.translator.livesub/files/models/`，结构 `vad/silero_vad.onnx`、`asr/<model>/model.int8.onnx + tokens.txt`。

## 运行

```sh
am start-foreground-service -n dev.davidv.translator.livesub/dev.davidv.translator.livesub.service.SubtitleService \
  -a dev.davidv.translator.livesub.START
```

或点「字幕」磁贴。设置页「字幕」卡片内改语言、透明度、字号、线程数、模型；停止用同 `-n` 加 `-a dev.davidv.translator.livesub.STOP`。

## 依赖

| 依赖 | 版本 | 来源 |
|---|---|---|
| sherpa-onnx static-link-onnxruntime | 2.0.4 | k2-fsa/sherpa-onnx release AAR，CI 下载到 `app/libs/` |
| dev.rikka.shizuku api / provider | 13.1.5 | Maven Central |
| Rust uniffi + cargo-ndk + CMake + MNN | 上游锁定 | 上游 `app/build.gradle.kts`，编译链不可绕过 |
| SenseVoice int8 | 239 MB | hf-mirror |
| Silero VAD | 2.33 MB | hf-mirror |

## 上游仓库

[DavidVentura/offline-translator](https://github.com/DavidVentura/offline-translator)，以 v0.8.7 为基线。本仓库只放叠加层，不含上游源码：

| 路径 | 作用 |
|---|---|
| `overlay-phone/` / `overlay-tv/` | 两棵独立源码树：手机版（含悬浮窗/设置卡片/磁贴）与 TV 精简版（TvMainActivity + 悬浮字幕），`apply_overlay.py --tv` 选树 |
| `apply_overlay.py` | 复制 overlay（`--tv` 选投影树），改 `applicationId`、minSdk 24、加 sherpa/Shizuku 依赖、关 lintVital、Manifest 注册服务（FGS type `mediaPlayback\|mediaProjection`）与 ShizukuProvider、注入 `RECORD_AUDIO`、proguard keep `com.k2fsa.sherpa.onnx.**` 与 `ShizukuCaptureService`、把 `LivesubSettingsCard` 注入上游 `SettingsScreen` |
| `.github/workflows/build.yml` | CI：clone 上游 → apply_overlay → 取 AAR → docker build → `assembleNoAccessibilityRelease -PtargetAbi=arm64-v8a` → upload artifact，约 16–20 分钟 |

## 构建

CI 在 push 到 `main` 或手动触发时跑，matrix `variant=[phone,tv]` 并行两个 job，产物为 artifact `livesub-phone-apk` / `livesub-tv-apk`。

本地复现需 Linux + Docker：

```sh
git clone --depth 1 https://github.com/DavidVentura/offline-translator.git upstream
python3 apply_overlay.py upstream
sed -n '/Download sherpa/,/Build APK/p' .github/workflows/build.yml   # 参考取 AAR 与 docker 命令
```

## 限制

- MediaProjection（Shizuku 通道）采不到本应用自己 uid 的播放，测这条通道要用别的 App 放音
- 日→中、韩→中依赖上游语言包，缺包回退原文
- 仅 arm64-v8a、minSdk 24
- debug 签名，覆盖安装需要同一 key
- Honor 系机型会过滤应用 logcat，调试日志看 `/data/user/0/dev.davidv.translator.livesub/files/livesub_capture.log`
