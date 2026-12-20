# livesub · 实时字幕（dev.davidv.translator 魔改版）

把 [dev.davidv.translator / offline-translator](https://github.com/DavidVentura/offline-translator)（离线翻译 App，GPL-3.0）
魔改成带「视频实时字幕」的版本：把系统正在播放的媒体声音 → 本地语音识别 → 本地翻译 → 一块 Material 3 悬浮字幕条。

> **魔改说明**：包名改成 `dev.davidv.translator.livesub`，可以和原版 `dev.davidv.translator` 共存（不覆盖、不影响原版）。
> 许可证跟随上游 **GPL-3.0**（见 `LICENSE`）。
> 本仓库**不放上游整棵源码**，只放「叠加层」文件：GitHub Actions 会现拉上游 master，再把 overlay 叠上去编译。

## 功能

- **悬浮字幕条（Material 3 深色卡片）**
  - 沉浸模式：平时只显示字幕文本；**轻点字幕**才浮出 ⚙ / ✕（再点收起）
  - 整块可拖动（拖动与点击用 touchSlop 区分）
  - ⚙ 设置页：翻译语言（**英→中 / 日→中 / 韩→中 / 中文字幕**，跟当前 ASR 模型显示可用档）、背景透明度滑条、字号滑条
- **App 设置页「字幕」卡片**（在系统设置列表最上面）
  - 语言档位 / 透明度 / 字号 / **识别线程数（1–6，默认 4）**
  - **字幕模型管理**：7 个 sherpa-onnx 候选模型 + Silero VAD，可**下载 / 删除 / 设为当前**（hf-mirror 直链），也支持 SAF 导入本地模型文件
  - **采音授权**：请求 root（KernelSU）/ 请求 Shizuku
- **实时性**：Silero VAD 短切句（静音 0.25s / 最长 2.5s）+ 语音进行中每 ~0.9s 的增量解码（partial 先上屏，句子切出后 final 再替换）+ 同句去重
- **翻译**：复用上游 `TranslationService`（slimt）；英→中直译，日→中 / 韩→中缺直译包时走 `xx→en→zh`；中文字幕 = 识别文本直接上屏不翻

## 目录结构

| 路径 | 说明 |
|---|---|
| `overlay/app/src/main/...` | 叠到上游 `app/src/main` 的新增/替换文件（`dev/davidv/translator/livesub/**`、res、assets） |
| `apply_overlay.py` | 把 overlay 叠到上游 checkout，并打补丁：applicationId / label / minSdk 24 / sherpa 依赖 / Shizuku 依赖 / Manifest 服务与 provider / proguard keep / 设置页注入 |
| `.github/workflows/build.yml` | 云构建：clone 上游 → apply_overlay → 下 sherpa static AAR → docker 构建镜像 → `assembleNoAccessibilityRelease -PtargetAbi=arm64-v8a` → 上传 artifact（约 16–18 分钟） |
| `LICENSE` | 上游 GPL-3.0 |

改代码后 push 到 `main` 就会自动跑 Actions；本机不需要 SDK。

## 安装与使用

1. 到 **Releases** 下载最新 `livesub-arm64-*.apk`（debug 签名，仅 arm64，minSdk 24）。
2. 安装（和原版共存）：`adb install -r livesub-arm64-*.apk`，或手机上点安装。
3. **模型**（二选一）：
   - App 里：设置 → 「字幕」卡片 → **管理模型** → SenseVoice int8 / Paraformer / Whisper / Dolphin 任选，点「下载」
   - 手动推：`Android/data/dev.davidv.translator.livesub/files/models/`
     - `vad/silero_vad.onnx`
     - `asr/<modelId>/model.int8.onnx` + `tokens.txt`（whisper 是 `encoder.onnx`/`decoder.onnx`/`tokens.txt`）
4. **授权**（二选一）：
   - **root**：在 KernelSU 管理器里允许本应用；或从 Termux 手动起 helper：
     `su 1000 -c "exec app_process64 -Djava.class.path=/data/local/tmp/livesub/helper.dex /system/bin CaptureHelperMain livesub_pcm media 0"`
   - **Shizuku**：设置页「请求 Shizuku」授权（采音通道仍在打通中）
5. 开启字幕：设置页/通知，或
   ```sh
   am start-foreground-service -n dev.davidv.translator.livesub/dev.davidv.translator.livesub.service.SubtitleService \
     -a dev.davidv.translator.livesub.START
   ```
   需要：悬浮窗权限、通知权限。

## 模型候选（都在设置→字幕→管理模型里一键下）

| 模型 | 类型 | 大小 | 说明 |
|---|---|---|---|
| SenseVoice int8 | sensevoice | 239 MB | 中/英/日/韩/粤（默认） |
| Paraformer 中文 small | paraformer | 82 MB | 中文，小且快 |
| Paraformer 中文 | paraformer | 243 MB | 中文（含方言） |
| Whisper tiny int8 | whisper | 103 MB | 多语 |
| Whisper tiny.en int8 | whisper | 103 MB | 英文 |
| Whisper base int8 | whisper | 160 MB | 多语 |
| Dolphin base int8 | dolphin | 104 MB | 多语含中文方言 |
| Silero VAD | vad | 2.3 MB | 固定 |

## 采音原理（实测结论）

- **root 路线（可用）**：`su 1000` 起一个 app_process helper（`CaptureHelperMain`），用隐藏 `AudioPolicy/AudioMix` 回环 `USAGE_MEDIA`，帧走抽象 socket 给 App。**uid 0 与 uid 2000 都会被 audioflinger 拒**，必须 uid 1000。
- **Shizuku 路线（授权可用，采音调试中）**：adb 权限（uid 2000）走 AudioMix 会被 audioserver `EX_SECURITY` 拒，正在试 `MediaProjection`（AudioPlaybackCapture）方案。

## 已知限制

- 仅 **arm64-v8a**、Android 8.0+（minSdk 24）
- **debug 签名**（测试用），覆盖升级必须同 key
- 日→中 / 韩→中 依赖上游语言包（需安装 ja/en、ko/en、en/zh 语言包）；缺包时回退显示原文
- 去掉的部分：无障碍服务（`noAccessibility` flavor）、`LiveScreenTileService` 曾删过又恢复；INTERNET/CAMERA 保留（词典下载要联网）
- 欢迎 issue，但本仓库只是叠层，Jak 上游行为问题请对照 upstream
