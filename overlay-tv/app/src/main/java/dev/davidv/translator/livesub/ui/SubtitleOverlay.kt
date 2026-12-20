package dev.davidv.translator.livesub.ui

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import dev.davidv.translator.livesub.model.ModelManager

/**
 * TV 字幕悬浮窗：只显示文字（无按钮、无拖动——TV 没触摸；开关在 TvMainActivity 里）。
 * 字号默认 34sp，位置 80% 高度居中，宽度 ≤88% 屏宽，5% 安全区。
 */
class SubtitleOverlay(
    private val context: Context,
    private val onClose: () -> Unit = {},
    private val onLangChange: (String) -> Unit = {}
) {
    companion object {
        private const val PREFS = "livesub_ui"
        private const val KEY_ALPHA = "bg_alpha"
        private const val KEY_FONT = "font_sp"
        private const val KEY_POS_X = "tv_sub_x"
        private const val KEY_POS_Y = "tv_sub_y"
        private const val DEFAULT_FONT = 34
        private const val DEFAULT_POS_X = 50
        private const val DEFAULT_POS_Y = 80
    }

    private val wm = context.getSystemService(WindowManager::class.java)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val modelManager = ModelManager(context)
    var lang: String = modelManager.langOf(modelManager.selectedId)
        private set
    private var bgAlphaPercent: Int = prefs.getInt(KEY_ALPHA, 88)
    private var fontSp: Int = prefs.getInt(KEY_FONT, DEFAULT_FONT)
    private var posX: Int = prefs.getInt(KEY_POS_X, DEFAULT_POS_X)
    private var posY: Int = prefs.getInt(KEY_POS_Y, DEFAULT_POS_Y)

    private var tv: TextView? = null

    private val layoutParams = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT
    ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL }

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { sp, key ->
        when (key) {
            KEY_FONT -> {
                fontSp = sp.getInt(KEY_FONT, DEFAULT_FONT)
                mainHandler.post { tv?.setTextSize(TypedValue.COMPLEX_UNIT_SP, fontSp.toFloat()) }
            }
            KEY_ALPHA -> {
                bgAlphaPercent = sp.getInt(KEY_ALPHA, bgAlphaPercent)
                mainHandler.post { applyBackground() }
            }
            KEY_POS_X -> {
                posX = sp.getInt(KEY_POS_X, DEFAULT_POS_X)
                mainHandler.post { applyPosition() }
            }
            KEY_POS_Y -> {
                posY = sp.getInt(KEY_POS_Y, DEFAULT_POS_Y)
                mainHandler.post { applyPosition() }
            }
        }
    }

    private fun dp(v: Int): Int = (v * context.resources.displayMetrics.density).toInt()

    fun show() {
        mainHandler.post {
            if (tv != null) return@post
            val dm = context.resources.displayMetrics
            val t = TextView(context).apply {
                setTextColor(0xFFE6E1E5.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, fontSp.toFloat())
                maxLines = 2
                includeFontPadding = false
                gravity = Gravity.CENTER
                maxWidth = (dm.widthPixels * 0.88f).toInt()
                setPadding(dp(22), dp(8), dp(22), dp(12))
                text = "字幕已就绪（等待音频）"
            }
            tv = t
            applyBackground()
            applyPosition()
            wm.addView(t, layoutParams)
            prefs.registerOnSharedPreferenceChangeListener(prefListener)
        }
    }

    fun render(translated: String, source: String?) {
        mainHandler.post { tv?.text = translated }
    }

    fun hide() {
        mainHandler.post {
            tv?.let { try { wm.removeView(it) } catch (_: Exception) {} }
            tv = null
            prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
        }
    }

    private fun applyPosition() {
        val dm = context.resources.displayMetrics
        layoutParams.x = ((posX - 50) * dm.widthPixels / 100f).toInt()
        layoutParams.y = (dm.heightPixels * posY / 100f).toInt()
        tv?.let { try { wm.updateViewLayout(it, layoutParams) } catch (_: Exception) {} }
    }

    private fun applyBackground() {
        val a = (bgAlphaPercent / 100f * 0.92f * 255f).toInt().coerceIn(0, 235)
        tv?.background = GradientDrawable().apply {
            cornerRadius = dp(16).toFloat()
            setColor(Color.argb(a, 0x1C, 0x1B, 0x1F))
        }
    }
}
