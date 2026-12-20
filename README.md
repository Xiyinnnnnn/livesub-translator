# livesub · 视频实时字幕

给 [offline-translator](https://github.com/DavidVentura/offline-translator) 加了一个实时字幕功能：
手机正在播放的声音 → 本地语音识别 → 本地翻译 → 一条悬浮字幕。
识别和翻译全在手机上离线跑（sherpa-onnx + 上游 slimt），不用联网。

- 包名 `dev.davidv.translator.livesub`，和原版共存
- 只有 arm64、Android 8.0+、debug 签名
- 许可证 GPL-3.0

## 安装

1. 到 Releases 下最新的 `livesub-arm64-vNN-release.apk`（同一页也有源码 zip）
2. 装上，给悬浮窗和通知权限

## 下模型

设置 →「字幕」卡片 → 管理模型 → 下 SenseVoice int8（239 MB，中英日韩）+ Silero VAD。
也可以自己丢到 `Android/data/dev.davidv.translator.livesub/files/models/`。

## 开字幕

先授权采音，二选一：

| 方式 | 做法 | 状态 |
|---|---|---|
| root | KernelSU 里允许本应用 | 可用 |
| Shizuku | 设置页点「请求 Shizuku」，再允许录音权限 | 调试中 |

然后点「字幕」磁贴，或者：

```sh
am start-foreground-service -n dev.davidv.translator.livesub/dev.davidv.translator.livesub.service.SubtitleService -a dev.davidv.translator.livesub.START
```

## 用法

- 字幕条平时只显示字，轻点才出 ⚙ / ✕，整块能拖
- ⚙ 里改语言（英→中 / 日→中 / 韩→中 / 中文字幕）、透明度、字号
- 系统设置页还能调识别线程数、换模型

## 限制

- 日→中、韩→中要先装上游语言包，缺包就显示原文
- 覆盖安装要同一个签名 key
- 本仓库只放叠加层；CI 现拉上游源码叠上去编译，本机不用装 SDK

## 仓库

| 路径 | 说明 |
|---|---|
| `overlay/` | 叠到上游的新增/替换文件 |
| `apply_overlay.py` | 把 overlay 叠到上游并打补丁 |
| `.github/workflows/build.yml` | 云构建 APK（push 到 main 自动跑） |
