package dev.davidv.translator.livesub.capture

import android.content.Context
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import java.io.File

/**
 * Shizuku（adb/root）UserService：替 App（普通 uid）调 IMediaProjectionManager.createProjection 拿投影 binder。
 * 真正的 AudioRecord 由 App 自己（uid 有 RECORD_AUDIO）在 App 进程里建——
 * uid 2000 直接 AudioRecord 会被 AudioFlinger EX_SECURITY 拒。
 *
 * Shizuku-API v13 的 UserService.create 契约：类必须实现 IBinder（官方 demo 是 IUserService.Stub），
 * 构造优先用 (Context)，没有才用无参；v18 用了 android.app.Service 子类，强转 IBinder 抛异常、
 * user service 进程启动即退、App 侧 bindUserService 等 8 s 超时。这里两套构造都留。
 */
class ShizukuCaptureService(private val ctx: Context?) : Binder() {
    constructor() : this(null)

    companion object {
        const val TX_CREATE_PROJECTION = 0x51
        const val TX_APPOPS = 0x52
        private const val LOG_DIR = "/data/local/tmp/livesub"
    }

    init {
        svcLog("UserService 构造 ctxPkg=${ctx?.packageName} uid=${android.os.Process.myUid()} pid=${android.os.Process.myPid()}")
    }

    private fun svcLog(msg: String) {
        try {
            val dir = File(LOG_DIR)
            if (!dir.exists()) dir.mkdirs()
            File(dir, "shizuku_svc.log").appendText("${System.currentTimeMillis()} [UserService] $msg\n")
        } catch (_: Throwable) {}
    }

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        if (code == TX_APPOPS) {
            try {
                val pkg = data.readString() ?: ""
                val p = ProcessBuilder("appops", "set", pkg, "PROJECT_MEDIA", "allow")
                    .redirectErrorStream(true).start()
                p.inputStream.use { it.readBytes() }
                val ok = p.waitFor(5, java.util.concurrent.TimeUnit.SECONDS) && p.exitValue() == 0
                svcLog("appops set $pkg PROJECT_MEDIA allow -> $ok")
                reply?.writeNoException()
                reply?.writeInt(if (ok) 1 else 0)
            } catch (t: Throwable) {
                svcLog("appops 异常: $t")
                reply?.writeException(if (t is Exception) t else RuntimeException(t))
            }
            return true
        }
        if (code == TX_CREATE_PROJECTION) {
            try {
                val uid = data.readInt()
                val pkg = data.readString() ?: ""
                svcLog("createProjection uid=$uid pkg=$pkg")
                val b = createProjectionBinder(uid, pkg)
                svcLog("createProjection ok binder=$b")
                reply?.writeNoException()
                reply?.writeStrongBinder(b)
            } catch (t: Throwable) {
                svcLog("createProjection 异常: $t")
                reply?.writeException(if (t is Exception) t else RuntimeException(t))
            }
            return true
        }
        return super.onTransact(code, data, reply, flags)
    }

    /** 反射调 createProjection(uid, pkg, TYPE_SCREEN_CAPTURE, false, userId) */
    private fun createProjectionBinder(uid: Int, pkg: String): IBinder {
        val sm = Class.forName("android.os.ServiceManager")
        val svc = sm.getMethod("getService", String::class.java).invoke(null, "media_projection") as IBinder
        val stub = Class.forName("android.media.projection.IMediaProjectionManager\$Stub")
        val mpm = stub.getMethod("asInterface", IBinder::class.java).invoke(null, svc)
        val cp = mpm.javaClass.getMethod(
            "createProjection",
            Int::class.javaPrimitiveType, String::class.java,
            Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType, Int::class.javaPrimitiveType
        )
        val proj = cp.invoke(mpm, uid, pkg, 0, false, 0)
        return proj.javaClass.getMethod("asBinder").invoke(proj) as IBinder
    }
}
