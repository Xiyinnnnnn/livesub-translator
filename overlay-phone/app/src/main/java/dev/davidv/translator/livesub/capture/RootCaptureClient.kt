package dev.davidv.translator.livesub.capture

import android.content.Context
import android.net.LocalServerSocket
import android.net.LocalSocket
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 采音客户端：自动选通道——有 root 走 uid1000 helper（AudioMix）；无 root 走 Shizuku MediaProjection（App 进程内 AudioRecord）。
 * helper 必须 `su 1000` 起（uid0 被 audioflinger 拒）。
 * 调用方：必须先在非主线程调 start()（accept()/readLock 会阻塞）。
 */
class RootCaptureClient(
    private val context: Context,
    private val socketName: String = "livesub_pcm",
    private val usageArg: String = "media",
    private val onPcmFrame: (FloatArray) -> Unit
) {
    companion object {
        private const val TAG = "RootCaptureClient"
        private const val HELPER_DEX = "capture-helper.dex"
        private const val TMP_DIR = "/data/local/tmp/livesub"

        /** 只在主线程外调用（ProcessBuilder 阻塞）。 */
        fun hasRoot(): Boolean = try {
            val p = ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start()
            if (!p.waitFor(4, java.util.concurrent.TimeUnit.SECONDS)) {
                p.destroyForcibly()
                false
            } else {
                p.inputStream.bufferedReader().readText().contains("uid=0")
            }
        } catch (e: Exception) {
            false
        }
    }

    private val running = AtomicBoolean(false)
    private var serverSocket: LocalServerSocket? = null
    private var clientSocket: LocalSocket? = null

    private fun log(msg: String) {
        try { Log.i(TAG, msg) } catch (_: Throwable) {}
        try {
            File(context.filesDir, "livesub_capture.log")
                .appendText("${System.currentTimeMillis()} [RootCapture] $msg\n")
        } catch (_: Throwable) {}
    }

    /** 阻塞读帧；调用方放 IO 线程。自动选通道：root 优先，无 root 走 Shizuku，都没有再等外部 helper。 */
    fun start() {
        if (!running.compareAndSet(false, true)) return
        log("start: socket=$socketName usage=$usageArg")
        try {
            // 1) root 优先：su 可用就走 uid1000 helper（AudioMix）
            if (hasRoot()) {
                log("有 root → 走 root/socket helper 通道")
                rootSocketLoop(launchHelper = true)
                return
            }
            // 2) 无 root → Shizuku MediaProjection（App 进程内 AudioRecord）
            val shizuku = ShizukuPlaybackCapture(context, onPcmFrame) { msg -> log(msg) }
            if (shizuku.isReady()) {
                log("无 root，Shizuku 就绪 → App 进程内 MediaProjection 采音")
                try {
                    shizuku.run { running.get() }
                } catch (e: Exception) {
                    if (running.get()) log("Shizuku 采音失败: $e")
                }
                return
            }
            // 3) 都没有 → 等外部 helper 手动连 socket（Termux su 1000 起）
            log("root 未授权、Shizuku 未就绪 → 等外部 helper 连 socket=$socketName")
            rootSocketLoop(launchHelper = false)
        } catch (e: Exception) {
            if (running.get()) log("采音通道异常: $e")
        } finally {
            stop()
        }
    }

    private fun rootSocketLoop(launchHelper: Boolean) {
        val server = LocalServerSocket(socketName)
        serverSocket = server
        if (launchHelper) {
            deployAndLaunchHelper()
            log("已拉起 helper，等 helper 连 socket=$socketName")
        }
        val client = server.accept()
        log("helper 已连上 socket")
        clientSocket = client
        val decoder = PcmFrameDecoder(client.inputStream)
        while (running.get()) {
            val frame = decoder.readNextFrame() ?: break
            onPcmFrame(frame)
        }
    }

    private fun runRoot(cmd: String) {
        val p = ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        val rc = p.waitFor()
        if (rc != 0) log("su cmd rc=$rc out=$out")
    }

    /** 放 dex 到 /data/local/tmp/livesub（uid1000 需可读），写启动脚本，后台起 helper。 */
    private fun deployAndLaunchHelper() {
        val dexInFiles = File(context.filesDir, HELPER_DEX)
        if (!dexInFiles.exists()) {
            context.assets.open(HELPER_DEX).use { i -> FileOutputStream(dexInFiles).use { o -> i.copyTo(o) } }
        }
        runRoot("mkdir -p $TMP_DIR && cp ${dexInFiles.absolutePath} $TMP_DIR/helper.dex && chmod 644 $TMP_DIR/helper.dex")
        val script = "#!/system/bin/sh\n" +
            "exec su 1000 -c 'exec app_process64 -Djava.class.path=$TMP_DIR/helper.dex /system/bin CaptureHelperMain $socketName $usageArg 0'\n"
        val tmp = File(context.cacheDir, "launch.sh").apply { writeText(script) }
        runRoot("cp ${tmp.absolutePath} $TMP_DIR/launch.sh && chmod 755 $TMP_DIR/launch.sh")
        runRoot("setsid sh $TMP_DIR/launch.sh >/dev/null 2>&1 &")
    }

    fun stop() {
        running.set(false)
        try { clientSocket?.close() } catch (_: Exception) {}
        try { serverSocket?.close() } catch (_: Exception) {}
        clientSocket = null
        serverSocket = null
    }
}
