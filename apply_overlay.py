#!/usr/bin/env python3
"""把 livesub overlay 叠到 offline-translator 检出目录上（幂等）。
用法: python3 apply_overlay.py <upstream_checkout>
"""
import re
import shutil
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
UP = Path(sys.argv[1]).resolve()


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
    dep = '  implementation(files("app/libs/sherpa-onnx-static-link-onnxruntime-2.0.4.aar"))\n'
    if "sherpa-onnx-static-link-onnxruntime" not in t:
        anchor = "  implementation(libs.kotlinx.coroutines.android)\n"
        assert anchor in t, "deps anchor not found"
        t = t.replace(anchor, anchor + dep, 1)
    if "checkReleaseBuilds = false" not in t:
        t, k = re.subn(r"( {2}lint \{\n)", r"\1    checkReleaseBuilds = false\n", t, count=1)
        assert k == 1, "lint block not found"
    p.write_text(t)
    print("[gradle] sherpa dep + lint disabled")


def patch_manifest():
    p = UP / "app/src/main/AndroidManifest.xml"
    t = p.read_text()
    if "FOREGROUND_SERVICE_MEDIA_PLAYBACK" not in t:
        a = '    <uses-permission android:name="android.permission.FOREGROUND_SERVICE" />\n'
        assert a in t, "FGS anchor not found"
        t = t.replace(a, a + '    <uses-permission android:name="android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK" />\n', 1)
    for perm in ("INTERNET", "CAMERA"):
        line = f'    <uses-permission android:name="android.permission.{perm}" tools:node="remove" />\n'
        if line not in t:
            t = t.replace("    <application\n", line + "\n    <application\n", 1)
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
    p.write_text(t)
    print("[manifest] perms + services patched")


copy_overlay()
patch_gradle()
patch_manifest()
print("apply_overlay done")
