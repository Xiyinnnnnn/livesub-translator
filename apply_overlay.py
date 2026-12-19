#!/usr/bin/env python3
"""把 livesub overlay 叠到 offline-translator 检出目录上（幂等）。
用法: python3 apply_overlay.py <upstream_checkout>

做的事：
1. 复制 overlay/（kt、res、assets/capture-helper.dex）到 upstream
2. app/build.gradle.kts: 加 sherpa static AAR 依赖；关 lintVital；applicationId 改 livesub（与原版共存安装）
3. AndroidManifest.xml:
   - 删 INTERNET / CAMERA 声明（tools:node=remove 对同文件声明无效，实测无效→直接删行）
   - 加 FOREGROUND_SERVICE_MEDIA_PLAYBACK
   - 删 LiveScreenTileService（屏幕翻译磁贴，和字幕磁贴重复/不用）
   - 加 SubtitleTileService + SubtitleService
   - application label 改 "livesub 字幕"
"""
import re
import shutil
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
UP = Path(sys.argv[1]).resolve()
APP_ID = "dev.davidv.translator.livesub"


def copy_overlay():
    src_root = HERE / "overlay"
    n = 0
    for f in sorted(src_root.rglob("*")):
        if f.is_file():
            dst = UP / f.relative_to(src_root)
            dst.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(f, dst)
            n += 1
    print(f"[overlay] copied {n} files")


def patch_gradle():
    p = UP / "app/build.gradle.kts"
    t = p.read_text()
    dep = '  implementation(files("libs/sherpa-onnx-static-link-onnxruntime-2.0.4.aar"))\n'
    if "sherpa-onnx-static-link-onnxruntime" not in t:
        anchor = "  implementation(libs.kotlinx.coroutines.android)\n"
        assert anchor in t, "deps anchor not found"
        t = t.replace(anchor, anchor + dep, 1)
    if "checkReleaseBuilds = false" not in t:
        t, k = re.subn(r"( {2}lint \{\n)", r"\1    checkReleaseBuilds = false\n", t, count=1)
        assert k == 1, "lint block not found"
    t, k = re.subn(r'applicationId = "dev\.davidv\.translator"', f'applicationId = "{APP_ID}"', t)
    assert k == 1, "applicationId not found"
    p.write_text(t)
    print(f"[gradle] sherpa dep + lint off + applicationId={APP_ID}")


def patch_manifest():
    p = UP / "app/src/main/AndroidManifest.xml"
    t = p.read_text()

    # 去 INTERNET / CAMERA（直接删行；tools:node=remove 对同文件声明无效）
    t, n1 = re.subn(r'[ \t]*<uses-permission android:name="android\.permission\.(INTERNET|CAMERA)"[^>]*/>\n', "", t)
    print(f"[manifest] removed INTERNET/CAMERA lines: {n1}")

    # 加前端服务媒体播放权限
    if "FOREGROUND_SERVICE_MEDIA_PLAYBACK" not in t:
        a = '    <uses-permission android:name="android.permission.FOREGROUND_SERVICE" />\n'
        assert a in t, "FGS anchor not found"
        t = t.replace(a, a + '    <uses-permission android:name="android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK" />\n', 1)

    # 删 LiveScreenTileService
    t, n2 = re.subn(r'[ \t]*<service\s+android:name="\.screenTranslate\.LiveScreenTileService".*?</service>\s*', "", t, flags=re.S)
    print(f"[manifest] removed LiveScreenTileService blocks: {n2}")

    # 加 livesub 服务
    if "livesub.tile.SubtitleTileService" not in t:
        block = """        <!-- livesub: 实时字幕磁贴 + 前台服务 -->
        <service
            android:name="dev.davidv.translator.livesub.tile.SubtitleTileService"
            android:exported="true"
            android:icon="@drawable/ic_tile_subtitle"
            android:label="@string/tile_subtitle_label"
            android:permission="android.permission.BIND_QUICK_SETTINGS_TILE">
            <intent-filter>
                <action android:name="android.service.quicksettings.action.QS_TILE" />
            </intent-filter>
        </service>

        <service
            android:name="dev.davidv.translator.livesub.service.SubtitleService"
            android:exported="false"
            android:foregroundServiceType="mediaPlayback" />

    </application>"""
        assert "    </application>" in t, "application close not found"
        t = t.replace("    </application>", block, 1)

    # application label 改成区分名（只改 <application> 标签里的）
    m = re.search(r"<application\b[^>]*>", t, flags=re.S)
    if m and 'android:label="livesub 字幕"' not in m.group(0):
        tag = m.group(0).replace('android:label="@string/app_name"', 'android:label="livesub 字幕"')
        t = t[:m.start()] + tag + t[m.end():]

    p.write_text(t)
    print("[manifest] patched")


def patch_proguard():
    p = UP / "app/proguard-rules.pro"
    t = p.read_text()
    if "com.k2fsa.sherpa.onnx" not in t:
        t += (
            "\n# sherpa-onnx JNI 按字段名反射读取；R8 会把未使用字段优化掉（实测 SileroVadModelConfig.threshold → NoSuchFieldError）\n"
            "-keep class com.k2fsa.sherpa.onnx.** { *; }\n"
        )
        p.write_text(t)
    print("[proguard] sherpa keep added")


copy_overlay()
patch_gradle()
patch_manifest()
patch_proguard()
print("apply_overlay done")
