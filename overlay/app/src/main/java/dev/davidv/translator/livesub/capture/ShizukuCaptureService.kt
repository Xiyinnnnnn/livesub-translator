package dev.davidv.translator.livesub.capture

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.Parcel

/**
 * Shizuku（adb shell 权限）UserService：只做一件事——
 * 替 App（普通 uid）调 IMediaProjectionManager.createProjection 拿投影 binder。
 * 真正的 AudioRecord 由 App 自己（uid 10234）在 App 进程里建，
 * 因为 uid 2000 直接 AudioRecord 会被 AudioFlinger EX_SECURITY 拒。
 */
class ShizukuCaptureService : Service() {
    companion object {
        const val TX_CREATE_PROJECTION = 0x51
    }

    private val binder = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == TX_CREATE_PROJECTION) {
                try {
                    val uid = data.readInt()
                    val pkg = data.readString() ?: ""
                    reply?.writeNoException()
                    reply?.writeStrongBinder(createProjectionBinder(uid, pkg))
                } catch (t: Throwable) {
                    reply?.writeException(if (t is Exception) t else RuntimeException(t))
                }
                return true
            }
            return super.onTransact(code, data, reply, flags)
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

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
