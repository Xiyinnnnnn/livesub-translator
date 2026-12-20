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
TV = "--tv" in sys.argv[2:]
APP_ID = "dev.davidv.translator.livesub"


def copy_overlay():
    src_root = HERE / ("overlay-tv" if TV else "overlay-phone")
    n = 0
    for f in sorted(src_root.rglob("*")):
        if f.is_file():
            dst = UP / f.relative_to(src_root)
            dst.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(f, dst)
            n += 1
    print(f"[overlay] copied {n} files from {src_root.name}")


def patch_gradle():
    p = UP / "app/build.gradle.kts"
    t = p.read_text()
    dep = ('  implementation(files("libs/sherpa-onnx-static-link-onnxruntime-2.0.4.aar"))\n'
           '  implementation("dev.rikka.shizuku:api:13.1.5")\n'
           '  implementation("dev.rikka.shizuku:provider:13.1.5")\n')
    if "sherpa-onnx-static-link-onnxruntime" not in t:
        anchor = "  implementation(libs.kotlinx.coroutines.android)\n"
        assert anchor in t, "deps anchor not found"
        t = t.replace(anchor, anchor + dep, 1)
    if "checkReleaseBuilds = false" not in t:
        t, k = re.subn(r"( {2}lint \{\n)", r"\1    checkReleaseBuilds = false\n", t, count=1)
        assert k == 1, "lint block not found"
    if f'applicationId = "{APP_ID}"' not in t:
        t, k = re.subn(r'applicationId = "dev\.davidv\.translator"', f'applicationId = "{APP_ID}"', t)
        assert k == 1, "applicationId not found"
    # Shizuku api 13.1.5 要求 minSdk >= 24
    if "minSdk = 24" not in t:
        t, k = re.subn(r"minSdk = 23\b", "minSdk = 24", t)
        assert k == 1, "minSdk not found"
    p.write_text(t)
    print(f"[gradle] sherpa dep + lint off + applicationId={APP_ID}")


def patch_manifest():
    p = UP / "app/src/main/AndroidManifest.xml"
    t = p.read_text()

    # 保留 INTERNET/CAMERA：用户要词典下载可用（之前删过导致下载不可用，已回退）

    # TV / 投影专属（仅 TV 包）：触摸屏/leanback 非必需 + TV 专用首页入口；普通安卓包一律不碰
    if TV and "android.hardware.touchscreen" not in t:
        a = '        android:name="android.hardware.camera"\n        android:required="false" />'
        assert a in t, "camera feature anchor not found"
        t = t.replace(a, a +
            '\n\n    <uses-feature\n        android:name="android.hardware.touchscreen"\n        android:required="false" />'
            '\n    <uses-feature\n        android:name="android.software.leanback"\n        android:required="false" />', 1)
    # TV 专用首页：遥控器可操作、只有字幕（MainActivity 的翻译 UI 不适合 TV）
    if TV and "livesub.ui.TvMainActivity" not in t:
        act = ('\n        <activity\n'
               '            android:name="dev.davidv.translator.livesub.ui.TvMainActivity"\n'
               '            android:exported="true"\n'
               '            android:label="@string/tile_subtitle_label"\n'
               '            android:theme="@style/Theme.Translator">\n'
               '            <intent-filter>\n'
               '                <action android:name="android.intent.action.MAIN" />\n'
               '                <category android:name="android.intent.category.LAUNCHER" />\n'
               '                <category android:name="android.intent.category.LEANBACK_LAUNCHER" />\n'
               '            </intent-filter>\n'
               '        </activity>\n')
        t = t.replace("    </application>", act + "    </application>", 1)

    # 加前端服务媒体播放权限
    if "FOREGROUND_SERVICE_MEDIA_PLAYBACK" not in t:
        a = '    <uses-permission android:name="android.permission.FOREGROUND_SERVICE" />\n'
        assert a in t, "FGS anchor not found"
        t = t.replace(a, a + '    <uses-permission android:name="android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK" />\n', 1)

    # 屏幕翻译磁贴 LiveScreenTileService 保留（用户要）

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
            android:foregroundServiceType="mediaPlayback|mediaProjection" />

    </application>"""
        assert "    </application>" in t, "application close not found"
        t = t.replace("    </application>", block, 1)

    # application label 改成区分名（只改 <application> 标签里的）
    m = re.search(r"<application\b[^>]*>", t, flags=re.S)
    if m and 'android:label="livesub 字幕"' not in m.group(0):
        tag = m.group(0).replace('android:label="@string/app_name"', 'android:label="livesub 字幕"')
        t = t[:m.start()] + tag + t[m.end():]

    # Shizuku 权限 + provider
    if "moe.shizuku.manager.permission.API_V23" not in t:
        a = '    <uses-permission android:name="android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK" />\n'
        assert a in t, "FGS mediaPlayback anchor not found"
        t = t.replace(a, a + '    <uses-permission android:name="moe.shizuku.manager.permission.API_V23" />\n', 1)
    if "android.permission.RECORD_AUDIO" not in t:
        a = '    <uses-permission android:name="moe.shizuku.manager.permission.API_V23" />\n'
        assert a in t, "shizuku perm anchor not found"
        t = t.replace(a, a + '    <uses-permission android:name="android.permission.RECORD_AUDIO" />\n', 1)
    if "rikka.shizuku.ShizukuProvider" not in t:
        prov = ('        <provider\n'
                '            android:name="rikka.shizuku.ShizukuProvider"\n'
                '            android:authorities="${applicationId}.shizuku"\n'
                '            android:multiprocess="false"\n'
                '            android:enabled="true"\n'
                '            android:exported="true"\n'
                '            android:permission="android.permission.INTERACT_ACROSS_USERS_FULL" />\n\n    </application>')
        assert "    </application>" in t
        t = t.replace("    </application>", prov, 1)

    if TV:
        m = re.search(r"(<application\b[^>]*>)(.*?)(</application>)", t, flags=re.S)
        assert m, "application block not found"
        body = m.group(2)
        blocks = [pm.group(0) for pm in re.finditer(r"<provider\b[^>]*/>|<provider\b.*?</provider>", body, flags=re.S)]
        for pat in (r"<activity\b[^>]*livesub\.ui\.TvMainActivity.*?</activity>",
                    r"<service\b[^>]*livesub\.service\.SubtitleService[^>]*/>"):
            mm = re.search(pat, body, flags=re.S)
            assert mm, "tv keep block not found: " + pat
            blocks.append(mm.group(0))
        t = t[:m.start(2)] + "\n" + "\n".join("        " + b for b in blocks) + "\n    " + t[m.end(2):]
        print("[manifest] TV slim: keep providers + TvMainActivity + SubtitleService")

    p.write_text(t)
    print("[manifest] patched")


def patch_app_effects_tv():
    """TV 精简包删了 MainActivityBrowser(activity-alias)，但上游 AppEffects 启动时会 setComponentEnabledSetting 它 → 抛异常崩。加 try/catch 兜住。"""
    if not TV:
        return
    p = UP / "app/src/main/java/dev/davidv/translator/AppEffects.kt"
    t = p.read_text()
    if "tv: MainActivityBrowser" in t:
        return
    old = """        context.packageManager.setComponentEnabledSetting(
          ComponentName(context, "dev.davidv.translator.MainActivityBrowser"),
          desired,
          PackageManager.DONT_KILL_APP,
        )"""
    new = """        // tv: MainActivityBrowser 在 TV 精简包里不存在，忽略
        try {
          context.packageManager.setComponentEnabledSetting(
            ComponentName(context, "dev.davidv.translator.MainActivityBrowser"),
            desired,
            PackageManager.DONT_KILL_APP,
          )
        } catch (_: Throwable) {
        }"""
    assert old in t, "AppEffects anchor not found"
    p.write_text(t.replace(old, new, 1))
    print("[appeffects] tv guard added")


def patch_proguard():
    p = UP / "app/proguard-rules.pro"
    t = p.read_text()
    if "com.k2fsa.sherpa.onnx" not in t:
        t += (
            "\n# sherpa-onnx JNI 按字段名反射读取；R8 会把未使用字段优化掉（实测 SileroVadModelConfig.threshold → NoSuchFieldError）\n"
            "-keep class com.k2fsa.sherpa.onnx.** { *; }\n"
        )
        p.write_text(t)
    if "ShizukuCaptureService" not in t:
        t += (
            "\n# Shizuku UserService 由反射实例化：类必须实现 IBinder，构造 (Context) / 无参都要留\n"
            "-keep class dev.davidv.translator.livesub.capture.ShizukuCaptureService { *; }\n"
        )
        p.write_text(t)
    print("[proguard] sherpa keep added")



def patch_settings_screen():
    p = UP / "app/src/main/java/dev/davidv/translator/ui/screens/SettingsScreen.kt"
    t = p.read_text()
    if "LivesubSettingsCard" not in t:
        anchor = "import dev.davidv.translator.ui.components.AppCard\n"
        assert anchor in t, "AppCard import not found"
        t = t.replace(anchor, anchor + "import dev.davidv.translator.livesub.ui.LivesubSettingsCard\n", 1)
        marker = "      // General Settings Section\n"
        assert marker in t, "General Settings marker not found"
        t = t.replace(marker, "      LivesubSettingsCard()\n\n" + marker, 1)
        p.write_text(t)
    print("[settings] LivesubSettingsCard injected")


copy_overlay()
patch_gradle()
patch_manifest()
patch_proguard()
patch_app_effects_tv()
if not TV:
    patch_settings_screen()
print("apply_overlay done (tv=%s)" % TV)
