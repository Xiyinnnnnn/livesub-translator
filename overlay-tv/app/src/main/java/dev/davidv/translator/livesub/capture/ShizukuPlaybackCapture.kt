package dev.davidv.translator.livesub.capture

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.IBinder
import android.os.Parcel
import android.util.Log
import androidx.core.content.ContextCompat
import rikka.shizuku.Shizuku
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** Shizuku(adb) 拿 MediaProjection → App 进程内 AudioPlaybackCapture 读 USAGE_MEDIA */
class ShizukuPlaybackCapture(
    private val context: Context,
    private val onFrame: (FloatArray) -> Unit,
    private val logFn: (String) -> Unit = {}
) {
    companion object {
        private const val TAG = "ShizukuCapture"
        private const val RATE = 16_000
        private const val EXTRA_KEY = "android.media.projection.extra.EXTRA_MEDIA_PROJECTION"
    }

    private fun log(msg: String) {
        try { Log.i(TAG, msg) } catch (_: Throwable) {}
        try { logFn(msg) } catch (_: Throwable) {}
    }

    fun isReady(): Boolean {
        val ping = try { Shizuku.pingBinder() } catch (t: Throwable) { log("pingBinder 异常: $t"); false }
        var perm = false
        try {
            perm = Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (t: Throwable) { log("checkSelfPermission 异常: $t") }
        val rec = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        log("isReady: ping=$ping shizukuPerm=$perm recordAudio=$rec")
        return ping && perm && rec
    }

    /** 阻塞循环；running 返回 false 结束。调用方放 IO 线程。 */
    fun run(running: () -> Boolean) {
        log("Shizuku server: " + serverInfo())
        log("run: bindUserService 开始")
        val svc = bindUserService()
        log("UserService 已连接")
        grantAppOp(svc)
        val projBinder = requestProjection(svc)
        log("createProjection 返回 binder")
        val projection = mediaProjectionOf(projBinder)
        log("MediaProjection 构造完成")
        val cfg = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA).build()
        val builder = AudioRecord.Builder()
        try {
            AudioRecord.Builder::class.java.getMethod("setContext", Context::class.java)
                .invoke(builder, context)
        } catch (t: Throwable) { log("setContext 反射失败: $t") }
        val rec = builder
            .setAudioFormat(AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO).build())
            .setBufferSizeInBytes(RATE * 2)
            .setAudioPlaybackCaptureConfig(cfg)
            .build()
        log("AudioRecord build 完成 state=${rec.state}")
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release(); throw IOException("AudioRecord 初始化失败 state=${rec.state}")
        }
        try {
            rec.startRecording()
            log("startRecording ok")
            val buf = ShortArray(640)
            var frames = 0
            var peak = 0
            var next = RATE * 5
            while (running()) {
                val n = rec.read(buf, 0, buf.size)
                if (n > 0) {
                    var m = 0
                    for (i in 0 until n) {
                        val v = if (buf[i] < 0) -buf[i].toInt() else buf[i].toInt()
                        if (v > m) m = v
                    }
                    if (m > peak) peak = m
                    frames += n
                    onFrame(FloatArray(n) { buf[it] / 32768f })
                    if (frames >= next) { log("已读 frames=$frames peak=$peak"); next += RATE * 5 }
                }
            }
        } catch (t: Throwable) {
            log("读循环异常: $t")
            throw t
        } finally {
            try { rec.stop() } catch (_: Throwable) {}
            rec.release()
            try { projection.stop() } catch (_: Throwable) {}
        }
    }

    private fun serverInfo(): String = try {
        "uid=" + Shizuku.getUid() + " ver=" + Shizuku.getVersion() +
            " patch=" + Shizuku.getServerPatchVersion() + " selinux=" + Shizuku.getSELinuxContext()
    } catch (t: Throwable) { "serverInfo 异常: " + t }

    private fun bindUserService(): IBinder {
        val latch = CountDownLatch(1)
        val ref = AtomicReference<IBinder?>(null)
        val args = Shizuku.UserServiceArgs(ComponentName(context, ShizukuCaptureService::class.java))
            .daemon(false).debuggable(false).version(1)
            .tag("livesub")
            .processNameSuffix("livesub_capture")
        try {
            Shizuku.bindUserService(args, object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                    log("onServiceConnected $name")
                    ref.set(service); latch.countDown()
                }
                override fun onServiceDisconnected(name: ComponentName?) {
                    log("UserService 断开 $name")
                }
            })
        } catch (t: Throwable) {
            log("bindUserService 抛异常: $t")
            throw t
        }
        if (!latch.await(20, TimeUnit.SECONDS)) throw IOException("Shizuku UserService 连接超时")
        return ref.get() ?: throw IOException("Shizuku UserService 为空")
    }

    /** 让 UserService（uid 2000）代跑 appops set <pkg> PROJECT_MEDIA allow；否则 mediaProjection FGS 被拒。 */
    private fun grantAppOp(service: IBinder) {
        val data = Parcel.obtain(); val reply = Parcel.obtain()
        try {
            data.writeString(context.packageName)
            service.transact(ShizukuCaptureService.TX_APPOPS, data, reply, 0)
            reply.readException()
            log("appops PROJECT_MEDIA allow -> " + reply.readInt())
        } catch (t: Throwable) {
            log("appops 事务失败: $t")
        } finally { data.recycle(); reply.recycle() }
    }

    private fun requestProjection(service: IBinder): IBinder {
        val data = Parcel.obtain(); val reply = Parcel.obtain()
        try {
            data.writeInt(android.os.Process.myUid())
            data.writeString(context.packageName)
            service.transact(ShizukuCaptureService.TX_CREATE_PROJECTION, data, reply, 0)
            reply.readException()
            return reply.readStrongBinder() ?: throw IOException("projection binder 为空")
        } finally { data.recycle(); reply.recycle() }
    }

    private fun mediaProjectionOf(binder: IBinder): MediaProjection {
        try {
            val intent = Intent()
            val put = Intent::class.java.getDeclaredMethod("putExtra", String::class.java, IBinder::class.java)
            put.isAccessible = true
            put.invoke(intent, EXTRA_KEY, binder)
            val mp = context.getSystemService(MediaProjectionManager::class.java)?.getMediaProjection(-1, intent)
            if (mp != null) { log("getMediaProjection(intent) 成功"); return mp }
            log("getMediaProjection 返回 null，转反射构造")
        } catch (t: Throwable) { log("intent 路线失败: $t") }
        val mpCls = Class.forName("android.media.projection.MediaProjection")
        val ifaceCls = Class.forName("android.media.projection.IMediaProjection")
        val stubCls = Class.forName("android.media.projection.IMediaProjection\$Stub")
        val iface = stubCls.getMethod("asInterface", IBinder::class.java).invoke(null, binder)
        val ctor = mpCls.getDeclaredConstructor(Context::class.java, ifaceCls)
        ctor.isAccessible = true
        return ctor.newInstance(context, iface) as MediaProjection
    }
}
