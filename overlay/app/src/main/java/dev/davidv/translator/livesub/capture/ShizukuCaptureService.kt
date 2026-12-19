package dev.davidv.translator.livesub.capture

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder

/**
 * Shizuku（adb shell 权限）模式下由 Shizuku 拉起的用户服务：
 * 进程里直接跑与 su 1000 版一致的 CaptureHelperMain（AudioMix 采音 → 连抽象 socket）。
 * 注意：实测本机 uid2000 会被 audioserver 拒 createAudioRecordSink（EX_SECURITY），
 * 这条通道属于实验性，root 才是验证过的主路径。
 */
class ShizukuCaptureService : Service() {
    private val binder = Binder()

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onCreate() {
        super.onCreate()
        Thread({
            try {
                CaptureHelperMain.main(arrayOf("livesub_pcm", "media", "0"))
            } catch (t: Throwable) {
                t.printStackTrace()
            }
        }, "shizuku-capture").start()
    }

    override fun onDestroy() {
        super.onDestroy()
        android.os.Process.killProcess(android.os.Process.myPid())
    }
}
