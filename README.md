# livesub

给 [offline-translator](https://github.com/DavidVentura/offline-translator) 加实时字幕：抓手机正在播放的系统音频，本地 VAD、识别、翻译，输出一条悬浮字幕。全链路离线。

- 包名 `dev.davidv.translator.livesub`，可与原版共存
- arm64-v8a / minSdk 24 / GPL-3.0 / debug 签名

## 技术选型

| 环节 | 选型 | 关键点 |
|---|---|---|
| 采音（自动切换） | 有 root：AudioMix 在 uid 1000 由 `app_process64` 起 helper dex，经抽象 socket 回传；无 root：Shizuku UserService 代调 `createProjection`，App 进程内 AudioRecord 采 USAGE_MEDIA | A 直接 16 kHz 单声道；B 需录音权限 + `appops PROJECT_MEDIA allow`；两路均真机实测出字幕 |
| VAD | sherpa-onnx 2.0.4 Silero VAD | 短切句参数 0.25 / 2.5 / 0.15 |
| ASR | SenseVoice int8；同一套引擎兼容 paraformer / whisper / dolphin 配置 | 语音进行中每 0.8 s 增量解码，partial 先上屏，final 替换，同句去重 |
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
| capture | `RootCaptureClient.kt` | 自动选通道：有 root 走 helper socket；无 root 走 Shizuku MediaProjection；都没有则等外部 helper |
| capture | `ShizukuCaptureService.kt` / `ShizukuPlaybackCapture.kt` | UserService（Binder 子类 + Context 构造）代调 `createProjection`，App 进程内建 AudioRecord |
| capture | `PcmFrameDecoder.kt` | `[4B LE len][PCM16 LE]` 帧解析 |
| pipeline | `RingBuffer.kt` / `VadAsrEngine.kt` / `PipelineController.kt` | 缓冲、VAD+ASR、事件合并 |
| pipeline | `SlimtMtEngine.kt` / `MtEngine.kt` / `TextFilter.kt` | 上游翻译桥接、文本过滤 |
| model | `ModelManager.kt` | 7 候选模型 + VAD，hf-mirror 下载、删除、切换、SAF 导入 |
| service | `SubtitleService.kt` | 前台服务，承载 pipeline |
| tile | `SubtitleTileService.kt` | 字幕 QS 磁贴 |
| ui | `SubtitleOverlay.kt` / `LivesubSettingsCard.kt` | 悬浮条、设置页卡片 |

## 依赖

| 依赖 | 版本 | 来源 |
|---|---|---|
| sherpa-onnx static-link-onnxruntime | 2.0.4 | k2-fsa/sherpa-onnx release AAR，CI 下载到 `app/libs/` |
| dev.rikka.shizuku api / provider | 13.1.5 | Maven Central |
| Rust uniffi + cargo-ndk + CMake + MNN | 上游锁定 | 上游 `app/build.gradle.kts`，编译链不可绕过 |
| SenseVoice int8 | 239 MB | hf-mirror |
| Silero VAD | 2.33 MB | hf-mirror |

模型放 `Android/data/dev.davidv.translator.livesub/files/models/`，结构 `vad/silero_vad.onnx`、`asr/<model>/model.int8.onnx + tokens.txt`。

## 上游仓库

[DavidVentura/offline-translator](https://github.com/DavidVentura/offline-translator)，以 v0.8.7 为基线。本仓库只放叠加层，不含上游源码：

| 路径 | 作用 |
|---|---|
| `overlay/` | 叠加到上游的新增/替换文件：livesub 包 12 个 kt、1 个 java、resources、`assets/capture-helper.dex` |
| `apply_overlay.py` | 复制 overlay，改 `applicationId`、minSdk 24、加 sherpa/Shizuku 依赖、关 lintVital、Manifest 注册服务与 ShizukuProvider、proguard keep `com.k2fsa.sherpa.onnx.**`、把 `LivesubSettingsCard` 注入上游 `SettingsScreen` |
| `.github/workflows/build.yml` | CI：clone 上游 → apply_overlay → 取 AAR → docker build → `assembleNoAccessibilityRelease -PtargetAbi=arm64-v8a` → upload artifact |

## 构建

CI 在 push 到 `main` 或手动触发时跑，约 16–20 分钟，产物为 artifact `livesub-arm64-apk`。

本地复现需 Linux + Docker：

```sh
git clone --depth 1 https://github.com/DavidVentura/offline-translator.git upstream
python3 apply_overlay.py upstream
sed -n '/Download sherpa/,/Build APK/p' .github/workflows/build.yml   # 参考取 AAR 与 docker 命令
```

## 运行

采音通道自动切换：有 root 优先 root（KernelSU 允许本应用）；无 root 时走 Shizuku（系统有 Shizuku/Sui 服务 + 设置页「请求 Shizuku」+ 录音权限）。Shizuku 通道还要一次性 `appops set dev.davidv.translator.livesub PROJECT_MEDIA allow`（root 或 adb 执行）。

启动：

```sh
am start-foreground-service -n dev.davidv.translator.livesub/dev.davidv.translator.livesub.service.SubtitleService \
  -a dev.davidv.translator.livesub.START
```

或点「字幕」磁贴。设置页「字幕」卡片内改语言、透明度、字号、线程数、模型。

## 限制

- 日→中、韩→中依赖上游语言包，缺包回退原文
- Shizuku 采音只覆盖 USAGE_MEDIA 播放，且不捕获本应用自身 uid 的播放
- 覆盖安装需要同一签名 key
