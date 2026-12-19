# livesub-translator

`dev.davidv.translator` 的实时字幕 overlay（云端 GitHub Actions 编译用）。

- 上游：https://github.com/DavidVentura/offline-translator （GPL-3.0）
- 本仓只放 overlay 文件 + `apply_overlay.py`：把 overlay 叠到上游检出上，并打 3 处补丁
  （build.gradle.kts 加 sherpa 依赖 + 关 lintVital；AndroidManifest 加权限/服务、去 INTERNET/CAMERA）
- `.github/workflows/build.yml`：clone 上游 → apply_overlay → 下 sherpa-onnx static AAR →
  docker（上游 Dockerfile / fdroidserver 镜像，按 sha 缓存到 ghcr）→
  `./gradlew assembleNoAccessibilityRelease -PtargetAbi=arm64-v8a` → 上传 APK artifact
- 模型（Silero VAD + SenseVoice int8）不在此仓，需推到设备
  `Android/data/dev.davidv.translator/files/models/`
