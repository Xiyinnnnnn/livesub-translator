# livesub

给 [offline-translator](https://github.com/DavidVentura/offline-translator) 加实时字幕：抓设备正在播放的系统音频，本地 VAD → 识别 → 翻译，输出一条悬浮字幕。全链路离线。

- 包名 `dev.davidv.translator.livesub`，可与原版共存；arm64-v8a / minSdk 24 / GPL-3.0 / debug 签名
- Releases：手机 `v0.8.8-livesub.N`、投影 `v0.8.8-livesub.N-tv`，各带 APK + 源码 zip

## 数据流

```
AudioMix / MediaProjection → 16 kHz mono PCM16 → RingBuffer → AudioGain → Silero VAD 短切句
  → VadAsrEngine 增量解码 → PipelineController 同句去重 → SlimtMtEngine 翻译 → SubtitleOverlay
```

## 技术选型

| 环节 | 做法 | 关键点 |
|---|---|---|
| 采音 A（root） | uid 1000 `app_process64` 起 helper dex，AudioMix 经抽象 socket 回传 | 直接 16 kHz 单声道 |
| 采音 B（Shizuku） | UserService 代调 `createProjection`，投影 binder 交 App，`AudioPlaybackCapture` 采 USAGE_MEDIA | AudioRecord 必须 App 进程内建，uid 2000 建会被拒 |
| 通道选择 | 有 root 走 A，否则 Shizuku 就绪走 B | 自动，不用手切 |
| 音量前处理 | `AudioGain`：512 样本包络跟踪，抬到 −20 dBFS RMS（≤ +30 dB），只放大不缩小、峰值 0.99、−30 dB 以下冻结 | 做在 VAD 之前，电平太低 VAD/ASR 都会误识；不做人声分离 |
| VAD | sherpa-onnx 2.0.4 Silero | threshold 0.5 / minSpeech 0.25 s / minSilence 0.6 s / maxSpeech 5 s |
| ASR | sherpa-onnx；7 个候选可换（SenseVoice / Paraformer / Whisper / Dolphin） | Dolphin base 最省；语音中约每 1.1 s 出 partial，final 替换，同句去重 |
| 翻译 | 上游 slimt `Application.translationService` | src == dst 直通；手机版可加自定义语言 |
| 字幕 UI | WindowManager 悬浮窗 M3 深色 | 手机版轻点出 ⚙/✕、可拖；TV 版只读 |
| 控制入口 | 手机：QS 磁贴 + 设置页「字幕」卡片；TV：`TvMainActivity` 首页 | 都挂 `SubtitleService` 前台服务 |

## 代码位置（两棵叠加树 `overlay-phone/`、`overlay-tv/`）

| 模块 | 文件 | 职责 |
|---|---|---|
| capture | `CaptureHelperMain.java` / `RootCaptureClient.kt` | helper dex 注册 AudioMix；通道选择、连 socket |
| capture | `ShizukuCaptureService.kt` / `ShizukuPlaybackCapture.kt` | UserService（含 appops 事务）返回投影 binder；App 内建 MediaProjection + AudioRecord |
| capture | `PcmFrameDecoder.kt` | `[4B LE len][PCM16 LE]` 帧解析 |
| pipeline | `RingBuffer.kt` / `AudioGain.kt` / `VadAsrEngine.kt` / `PipelineController.kt` | 缓冲、增益、VAD+ASR、事件合并 |
| pipeline | `SlimtMtEngine.kt` / `MtEngine.kt` / `TextFilter.kt` | 翻译桥接、文本过滤 |
| model | `ModelManager.kt` | 7 候选 + VAD：下载、删除、切换当前；手机版另有 SAF 导入、自定义翻译语言 |
| service | `SubtitleService.kt` | 前台服务，承载 pipeline |
| ui（手机） | `SubtitleOverlay.kt` / `LivesubSettingsCard.kt` / `SubtitleTileService.kt` | 可拖悬浮条、设置卡片、QS 磁贴 |
| ui（TV） | `TvMainActivity.kt` / `ModelDownloads.kt` / `SubtitleOverlay.kt` | 首页（启停/字号/透明度/位置/语言）、模型弹窗（设为当前/下载/删除 + VAD）、只读字幕 |

## 安装与授权

```sh
adb install -r livesub-phone-vNN-release.apk     # 投影包同理
su -c 'pm grant dev.davidv.translator.livesub android.permission.RECORD_AUDIO'
su -c 'appops set dev.davidv.translator.livesub SYSTEM_ALERT_WINDOW allow'
```

`PROJECT_MEDIA` 启动字幕时自动设：有 root 走 `su -c appops`，只有 Shizuku 时由 UserService 代跑。

| 项 | 做法 |
|---|---|
| 采音 A | KernelSU 授权本应用 root |
| 采音 B | 装 Shizuku（或 Sui），设置页「字幕」卡片点「请求 Shizuku」 |
| 模型 | 「模型管理」下载 / 设为当前 / 删除；VAD `silero_vad.onnx` 必装 |

模型目录 `Android/data/dev.davidv.translator.livesub/files/models/`：`vad/silero_vad.onnx`、`asr/<model>/{model.int8.onnx, tokens.txt}`（whisper 系是 encoder/decoder）。

## 运行

```sh
am start-foreground-service -n dev.davidv.translator.livesub/...service.SubtitleService -a dev.davidv.translator.livesub.START
# 停止：同 -n 加 -a dev.davidv.translator.livesub.STOP
```

手机也可点「字幕」磁贴；投影先开首页 `am start -n dev.davidv.translator.livesub/.ui.TvMainActivity`，遥控器操作。

## 构建

CI（push `main` 或手动触发）matrix `variant=[phone,tv]` 并行：clone 上游 → `apply_overlay.py [--tv]` → 取 sherpa AAR → docker gradle `assembleNoAccessibilityRelease` → artifact `livesub-phone-apk` / `livesub-tv-apk`，约 16–20 分钟。

依赖：sherpa-onnx static-link-onnxruntime 2.0.4（`app/libs/`）、rikka.shizuku api/provider 13.1.5、上游 Rust/CMake/MNN 链路；模型从 hf-mirror 应用内下载。

`apply_overlay.py`：复制 overlay、改 applicationId、minSdk 24、加 sherpa/Shizuku 依赖、关 lintVital、补 Manifest 服务与 ShizukuProvider、注入 `RECORD_AUDIO`、proguard keep sherpa 与 `ShizukuCaptureService`、注入设置卡片；`--tv` 时 Manifest 只留 providers + TvMainActivity + SubtitleService。

## 限制

- Shizuku 通道采不到本应用自己 uid 的播放，测它要用别的 App 放音
- 日→中、韩→中靠上游语言包，缺包回退原文
- 仅 arm64-v8a、minSdk 24、debug 签名
- 部分机型/投影过滤 logcat：调试看 `files/livesub_capture.log`（采音）、`files/livesub_out.log`（识别/翻译结果）
