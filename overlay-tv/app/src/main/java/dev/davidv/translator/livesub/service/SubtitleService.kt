package dev.davidv.translator.livesub.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import android.widget.Toast
import androidx.core.app.NotificationCompat
import dev.davidv.translator.R
import dev.davidv.translator.TranslationResult
import dev.davidv.translator.TranslatorApplication
import dev.davidv.translator.livesub.capture.RootCaptureClient
import dev.davidv.translator.livesub.model.ModelManager
import dev.davidv.translator.livesub.pipeline.PipelineController
import dev.davidv.translator.livesub.pipeline.SlimtMtEngine
import dev.davidv.translator.livesub.pipeline.VadAsrEngine
import dev.davidv.translator.livesub.ui.SubtitleOverlay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class SubtitleService : Service() {

    companion object {
        private const val TAG = "SubtitleService"
        const val ACTION_START = "dev.davidv.translator.livesub.START"
        const val ACTION_STOP = "dev.davidv.translator.livesub.STOP"
        private const val CHANNEL_ID = "livesub_fg"
        private const val NOTIF_ID = 3001

        @Volatile
        var isRunning: Boolean = false
            private set
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var overlay: SubtitleOverlay? = null
    private var controller: PipelineController? = null
    private var captureClient: RootCaptureClient? = null
    private var vadAsr: VadAsrEngine? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopPipeline()
                stopSelf()
            }
            ACTION_START, null -> if (!isRunning) startPipeline()
        }
        return START_NOT_STICKY
    }

    private fun startPipeline() {
        // 必须最先 startForeground：startForegroundService 后数秒内不调会被系统杀
        // 实测：先做 su 探测再 startForeground → RemoteServiceException$ForegroundServiceDidNotStartInTimeException
        val notif = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ensureProjectMediaAppOp()
            startForeground(
                NOTIF_ID, notif,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIF_ID, notif)
        }

        val models = ModelManager(this).checkModels()
        if (!models.isComplete) {
            Toast.makeText(this, getString(R.string.livesub_err_no_models), Toast.LENGTH_LONG).show()
            stopPipeline()
            stopSelf()
            return
        }

        isRunning = true

        val ui = SubtitleOverlay(
            context = this,
            onClose = { stopPipeline(); stopSelf() },
            onLangChange = { lang -> controller?.setSourceLang(lang) }
        ).also {
            overlay = it
            it.show()
            it.render("字幕已就绪（等待音频）", null)
        }

        // 模型加载 / 采音通道 accept 都会阻塞，放 IO 线程，避免 ANR
        scope.launch(Dispatchers.IO) { initPipeline(models, ui) }
    }

    private fun initPipeline(models: ModelManager.ModelReport, ui: SubtitleOverlay) {
        try {
            val threads = getSharedPreferences("livesub_ui", MODE_PRIVATE)
                .getInt("asr_num_threads", 1)
                .coerceIn(1, 4)
            val engine = VadAsrEngine(models, numThreads = threads, partialIntervalMs = 2500, partialMaxSeconds = 3).also { vadAsr = it }
            val app = application as TranslatorApplication
            val translateFn: suspend (String, String, String) -> String = { text, src, dst ->
                if (src == dst) {
                    text  // 中文字幕：不翻译，识别文本直接上屏
                } else {
                    val catalog = app.catalogRepository.catalog.value
                    val from = catalog.languageByCode(src)
                    val to = catalog.languageByCode(dst)
                    if (from == null || to == null) {
                        text
                    } else {
                        val direct = app.translationService.translate(from, to, text)
                        if (direct is TranslationResult.Success) {
                            direct.result.translated
                        } else {
                            // 直译缺失时走 xx -> en -> zh
                            val en = catalog.languageByCode("en")
                            if (en == null || src == "en") {
                                text
                            } else {
                                val r1 = app.translationService.translate(from, en, text)
                                if (r1 !is TranslationResult.Success) {
                                    text
                                } else {
                                    val r2 = app.translationService.translate(en, to, r1.result.translated)
                                    if (r2 is TranslationResult.Success) r2.result.translated else text
                                }
                            }
                        }
                    }
                }
            }
            val mtEngine = SlimtMtEngine(translateFn)
            val pipe = PipelineController(
                vadAsr = engine,
                mtEngine = mtEngine,
                onSubtitle = { source, translated, final ->
                    ui.render(translated.ifBlank { source }, source)
                    appendOutLog((if (final) "ASR" else "PARTIAL") + "\t" + source + "\t" + translated)
                }
            ).also {
                controller = it
                it.setSourceLang(ui.lang)
                it.start(scope)
            }

            captureClient = RootCaptureClient(
                context = this,
                onPcmFrame = { pcm -> pipe.offerPcm(pcm) }
            ).also { client ->
                scope.launch(Dispatchers.IO) { client.start() }
            }
        } catch (e: Exception) {
            Log.e(TAG, "初始化字幕管线失败", e)
            ui.render("初始化失败：${e.message}", null)
            stopPipeline()
            stopSelf()
        }
    }


    /**
     * 自己把 PROJECT_MEDIA appop 授上（否则带 mediaProjection 的 FGS 会被系统拒掉崩掉）。
     * 两条特权通道都自动授：1) root → su -c appops；2) Shizuku（adb 授权）→ Shizuku.newProcess 跑同一条命令。
     */
    private fun ensureProjectMediaAppOp() {
        val cmd = "appops set $packageName PROJECT_MEDIA allow"
        try {
            val p = ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start()
            if (p.waitFor(3, java.util.concurrent.TimeUnit.SECONDS) && p.exitValue() == 0) return
        } catch (_: Throwable) {
        }
        try {
            if (rikka.shizuku.Shizuku.pingBinder() &&
                rikka.shizuku.Shizuku.checkSelfPermission() == android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                val t = Thread {
                    try {
                        rikka.shizuku.Shizuku.newProcess(arrayOf("sh", "-c", cmd), null, null).waitFor()
                    } catch (_: Throwable) {
                    }
                }
                t.start()
                t.join(3000)
            }
        } catch (_: Throwable) {
        }
    }

    /** 识别/翻译结果落文件（极米 logcat 读不了，质量/延迟测试靠它）。 */
    private fun appendOutLog(line: String) {
        try {
            java.io.File(filesDir, "livesub_out.log").appendText("${System.currentTimeMillis()} $line\n")
        } catch (_: Throwable) {
        }
    }

    private fun stopPipeline() {
        isRunning = false
        captureClient?.stop()
        captureClient = null
        controller?.stop()
        controller = null
        vadAsr?.close()
        vadAsr = null
        overlay?.hide()
        overlay = null
    }

    override fun onDestroy() {
        stopPipeline()
        scope.cancel()
        super.onDestroy()
    }

    private fun buildNotification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                getString(R.string.livesub_channel_name),
                NotificationManager.IMPORTANCE_LOW
            )
        )

        val stopPi = PendingIntent.getService(
            this,
            3002,
            Intent(this, SubtitleService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.tile_subtitle_label))
            .setContentText(getString(R.string.livesub_running))
            .setSmallIcon(R.drawable.ic_tile_subtitle)
            .addAction(0, "停止", stopPi)
            .setOngoing(true)
            .build()
    }
}
