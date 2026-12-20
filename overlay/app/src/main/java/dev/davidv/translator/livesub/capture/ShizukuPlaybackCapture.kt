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

/** 无 root 采音：Shizuku(adb) 拿 MediaProjection → App 进程内 AudioPlaybackCapture 读 USAGE_MEDIA */
class ShizukuPlaybackCapture(
    private val context: Context,
    private val onFrame: (FloatArray) -> Unit
) {
    companion object {
        private const val TAG = "ShizukuCapture"
        private const val RATE = 16_000
        private const val EXTRA_KEY = "android.media.projection.extra.EXTRA_MEDIA_PROJECTION"
    }

    fun isReady(): Boolean {
        if (!Shizuku.pingBinder()) return false
        val granted = try {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (t: Throwable) { false }
        if (!granted) return false
        return ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
    }

    /** 阻塞循环；running 返回 false 结束。调用方放 IO 线程。 */
    fun run(running: () -> Boolean) {
        val projection = mediaProjectionOf(requestProjection(bindUserService()))
        val cfg = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA).build()
        val builder = AudioRecord.Builder()
        try {
            // setContext 是 @hide，编译期没有 → 反射
            AudioRecord.Builder::class.java.getMethod("setContext", Context::class.java).invoke(builder, context)
        } catch (t: Throwable) { Log.w(TAG, "setContext 反射失败: $t") }
        val rec = builder
            .setAudioFormat(AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO).build())
            .setBufferSizeInBytes(RATE * 2)
            .setAudioPlaybackCaptureConfig(cfg)
            .build()
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release(); throw IOException("AudioRecord 初始化失败 state=${rec.state}")
        }
        try {
            rec.startRecording()
            val buf = ShortArray(640)
            while (running()) {
                val n = rec.read(buf, 0, buf.size)
                if (n > 0) onFrame(FloatArray(n) { buf[it] / 32768f })
            }
        } finally {
            try { rec.stop() } catch (_: Throwable) {}
            rec.release()
            try { projection.stop() } catch (_: Throwable) {}
        }
    }

    private fun bindUserService(): IBinder {
        val latch = CountDownLatch(1)
        val ref = AtomicReference<IBinder?>(null)
        val args = Shizuku.UserServiceArgs(ComponentName(context, ShizukuCaptureService::class.java))
            .daemon(false).debuggable(false).version(1)
        Shizuku.bindUserService(args, object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                ref.set(service); latch.countDown()
            }
            override fun onServiceDisconnected(name: ComponentName?) { Log.w(TAG, "UserService 断开") }
        })
        if (!latch.await(8, TimeUnit.SECONDS)) throw IOException("Shizuku UserService 连接超时")
        return ref.get() ?: throw IOException("Shizuku UserService 为空")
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
            if (mp != null) return mp
            Log.w(TAG, "getMediaProjection 返回 null，转反射构造")
        } catch (t: Throwable) { Log.w(TAG, "intent 路线失败: $t") }
        val mpCls = Class.forName("android.media.projection.MediaProjection")
        val ifaceCls = Class.forName("android.media.projection.IMediaProjection")
        val stubCls = Class.forName("android.media.projection.IMediaProjection\$Stub")
        val iface = stubCls.getMethod("asInterface", IBinder::class.java).invoke(null, binder)
        val ctor = mpCls.getDeclaredConstructor(Context::class.java, ifaceCls)
        ctor.isAccessible = true
        return ctor.newInstance(context, iface) as MediaProjection
    }
}
