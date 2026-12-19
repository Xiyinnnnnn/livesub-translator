package dev.davidv.translator.livesub.capture

import android.content.Context
import android.content.pm.PackageManager
import android.net.LocalServerSocket
import android.net.LocalSocket
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import rikka.shizuku.Shizuku

/**
 * 采音客户端（已按本机实测改造）：
 *  1) 不用 libsu；root 只做搬运+启动脚本，helper 必须 `su 1000` 起（uid0 被 audioflinger 拒）
 *  2) helper 用 Java 版 capture-helper.dex（javac+d8 可产，无需 kotlinc）
 *  3) 抽象 socket 通道已实测跨 uid 连通（Termux 作服务端 ← uid1000 helper）
 * 调用方：必须先在非主线程调 start()（accept() 会阻塞）。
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
            val out = p.inputStream.bufferedReader().readText()
            p.waitFor()
            out.contains("uid=0")
        } catch (e: Exception) {
            false
        }
    }

    private val running = AtomicBoolean(false)
    private var serverSocket: LocalServerSocket? = null
    private var clientSocket: LocalSocket? = null

    /** 阻塞读帧；调用方放 IO 线程。 */
    fun start() {
        if (!running.compareAndSet(false, true)) return
        try {
            val server = LocalServerSocket(socketName)
            serverSocket = server
            // 有 root 自己拉 helper；无 root（KSU 未授权）则等外部（Termux）起的 helper 连进来
            if (hasRoot()) {
                deployAndLaunchHelper()
            } else if (tryShizukuLaunch()) {
                Log.i(TAG, "已通过 Shizuku 启动 helper")
            } else {
                Log.w(TAG, "无 root/Shizuku，等待外部 helper 连接 socket=$socketName")
            }
            val client = server.accept()
            clientSocket = client
            val decoder = PcmFrameDecoder(client.inputStream)
            while (running.get()) {
                val frame = decoder.readNextFrame() ?: break
                onPcmFrame(frame)
            }
        } catch (e: Exception) {
            if (running.get()) Log.e(TAG, "采音通道异常", e)
        } finally {
            stop()
        }
    }

    private fun isRootAvailable(): Boolean = hasRoot()

    /** 无 root 时用 Shizuku（adb shell 权限）bind 自己的 UserService 跑 helper。 */
    private fun tryShizukuLaunch(): Boolean = try {
        if (!Shizuku.pingBinder() || Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            false
        } else {
            val args = Shizuku.UserServiceArgs(
                android.content.ComponentName(context, ShizukuCaptureService::class.java)
            ).daemon(false).debuggable(false).version(1)
            Shizuku.bindUserService(args, object : android.content.ServiceConnection {
                override fun onServiceConnected(name: android.content.ComponentName?, service: android.os.IBinder?) {
                    Log.i(TAG, "Shizuku UserService connected")
                }

                override fun onServiceDisconnected(name: android.content.ComponentName?) {
                    Log.w(TAG, "Shizuku UserService disconnected")
                }
            })
            true
        }
    } catch (t: Throwable) {
        Log.w(TAG, "Shizuku 启动失败: $t")
        false
    }

    private fun runRoot(cmd: String) {
        val p = ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        val rc = p.waitFor()
        if (rc != 0) Log.w(TAG, "su cmd rc=$rc out=$out")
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
