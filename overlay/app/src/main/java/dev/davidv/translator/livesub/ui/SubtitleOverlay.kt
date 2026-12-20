package dev.davidv.translator.livesub.ui

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import dev.davidv.translator.livesub.model.ModelManager

/**
 * 字幕悬浮窗（Material 3 深色风格）。
 * 主界面只有字幕文本 + 右上角 ⚙（设置）与 ✕（关闭）；整块卡片可拖动。
 * 设置页（由 ⚙ 开关）：语言档位（英→中 / 日→中）、背景透明度滑条、字号滑条。
 */
class SubtitleOverlay(
    private val context: Context,
    private val onClose: () -> Unit = {},
    private val onLangChange: (String) -> Unit = {}
) {
    companion object {
        /** TV / 投影（Leanback 或 uiMode=television）：无触摸，字号默认更大。 */
        fun isTv(context: Context): Boolean =
            (context.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK) ==
                Configuration.UI_MODE_TYPE_TELEVISION ||
                context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)

        fun defaultFontSp(context: Context): Int = if (isTv(context)) 34 else 18

        private const val PREFS = "livesub_ui"
        private const val KEY_LANG = "lang"
        private const val KEY_ALPHA = "bg_alpha"   // 0..100
        private const val KEY_FONT = "font_sp"     // 12..44
        private const val FONT_MIN = 12
        private const val FONT_MAX = 44
        private const val SURFACE = 0xFF1C1B1F.toInt()
        private const val ON_SURFACE = 0xFFE6E1E5.toInt()
        private const val ON_SURFACE_VARIANT = 0xFFCAC4D0.toInt()
        private const val PRIMARY = 0xFFD0BCFF.toInt()
        private const val ON_PRIMARY_CONTAINER = 0xFFEADDFF.toInt()
        private const val PRIMARY_CONTAINER = 0xFF4F378B.toInt()
        private const val SURFACE_CONTAINER = 0xFF2B2930.toInt()
        private const val OUTLINE_VARIANT = 0xFF49454F.toInt()
    }

    private val wm = context.getSystemService(WindowManager::class.java)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val density = context.resources.displayMetrics.density

    private val tvMode: Boolean = isTv(context)
    private val modelManager = ModelManager(context)
    var lang: String = modelManager.langOf(modelManager.selectedId)
        private set
    private var bgAlphaPercent: Int = prefs.getInt(KEY_ALPHA, 88)
    private var fontSp: Int = prefs.getInt(KEY_FONT, defaultFontSp(context))

    private var root: LinearLayout? = null
    private var settingsPanel: LinearLayout? = null
    private var controlBar: View? = null
    private var tvTranslated: TextView? = null
    private val langChips = mutableListOf<Pair<TextView, String>>()
    private var seekAlpha: SeekBar? = null
    private var seekFont: SeekBar? = null
    private var labelFont: TextView? = null

    private val layoutParams = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT
    ).apply { gravity = Gravity.TOP or Gravity.START }

    private fun dp(v: Int): Int = (v * density).toInt()

    private fun pill(color: Int, radiusDp: Int = 20): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(color)
        }

    private fun ripple(bg: GradientDrawable, rippleColor: Int): RippleDrawable =
        RippleDrawable(ColorStateList.valueOf(rippleColor), bg, null)

    fun show() {
        mainHandler.post {
            if (root != null) return@post
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutDirection = View.LAYOUT_DIRECTION_LTR
                setPadding(dp(14), dp(6), dp(10), dp(12))
            }
            val bar = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            bar.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            bar.addView(iconButton("\u2699", "设置") { toggleSettings() })
            bar.addView(iconButton("\u2715", "关闭") { onClose() })
            card.addView(bar)
            controlBar = bar
            bar.visibility = View.GONE // 沉浸模式：默认只显示字幕

            tvTranslated = TextView(context).apply {
                setTextColor(ON_SURFACE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, fontSp.toFloat())
                maxLines = 3
                includeFontPadding = false
                gravity = Gravity.START
                textAlignment = View.TEXT_ALIGNMENT_GRAVITY
                if (tvMode) {
                    maxWidth = (context.resources.displayMetrics.widthPixels * 0.88f).toInt()
                    gravity = Gravity.CENTER
                }
                layoutDirection = View.LAYOUT_DIRECTION_LTR
                text = "字幕已就绪（等待音频）"
            }
            card.addView(tvTranslated)
            settingsPanel = buildSettingsPanel()
            card.addView(settingsPanel)
            attachDrag(card)
            root = card
            applyBackground()
            updateLanguageChips()
            layoutParams.x = dp(16)
            layoutParams.y = dp(200)
            prefs.registerOnSharedPreferenceChangeListener(prefListener)
            wm.addView(card, layoutParams)
            card.post {
                val dm = context.resources.displayMetrics
                layoutParams.x = ((dm.widthPixels - card.width) / 2)
                layoutParams.y = (dm.heightPixels * (if (tvMode) 0.80f else 0.70f)).toInt()
                clampToSafeArea(card)
                try { wm.updateViewLayout(card, layoutParams) } catch (_: Exception) {}
            }
        }
    }

    fun render(translated: String, source: String?) {
        mainHandler.post { tvTranslated?.text = translated }
    }

    fun hide() {
        mainHandler.post {
            root?.let { try { wm.removeView(it) } catch (_: Exception) {} }
            root = null
            prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
        }
    }

    private fun iconButton(text: String, desc: String, onClick: () -> Unit): TextView =
        TextView(context).apply {
            this.text = text
            textSize = 14f
            setTextColor(ON_SURFACE_VARIANT)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginStart = dp(2) }
            val bg = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(SURFACE_CONTAINER)
            }
            background = ripple(bg, 0x33D0BCFF)
            contentDescription = desc
            setOnClickListener { onClick() }
        }

    private fun label(text: String): TextView =
        TextView(context).apply {
            this.text = text
            textSize = 12f
            setTextColor(ON_SURFACE_VARIANT)
            setPadding(0, dp(8), 0, dp(2))
        }

    private fun languageChip(text: String, code: String): TextView =
        TextView(context).apply {
            this.text = text
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(6), dp(14), dp(6))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8) }
            setOnClickListener {
                lang = code
                modelManager.setLang(modelManager.selectedId, code)
                updateLanguageChips()
                onLangChange(code)
            }
        }

    private fun buildSettingsPanel(): LinearLayout {
        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        }

        panel.addView(label("翻译语言"))
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        langChips.clear()
        for (code in modelManager.languagesOf(modelManager.selectedId)) {
            val chip = languageChip(ModelManager.langLabel(code), code)
            langChips.add(chip to code)
            row.addView(chip)
        }
        panel.addView(row)

        panel.addView(label("背景透明度"))
        val sbAlpha = SeekBar(context).apply {
            max = 100
            progress = bgAlphaPercent
            progressTintList = ColorStateList.valueOf(PRIMARY)
            thumbTintList = ColorStateList.valueOf(PRIMARY)
            progressBackgroundTintList = ColorStateList.valueOf(OUTLINE_VARIANT)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, p: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    bgAlphaPercent = p
                    prefs.edit().putInt(KEY_ALPHA, p).apply()
                    applyBackground()
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        seekAlpha = sbAlpha
        panel.addView(sbAlpha)

        labelFont = label("字号 ${fontSp}sp")
        panel.addView(labelFont)
        val sbFont = SeekBar(context).apply {
            max = FONT_MAX - FONT_MIN
            progress = (fontSp - FONT_MIN).coerceIn(0, FONT_MAX - FONT_MIN)
            progressTintList = ColorStateList.valueOf(PRIMARY)
            thumbTintList = ColorStateList.valueOf(PRIMARY)
            progressBackgroundTintList = ColorStateList.valueOf(OUTLINE_VARIANT)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, p: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    fontSp = FONT_MIN + p
                    labelFont?.text = "字号 ${fontSp}sp"
                    prefs.edit().putInt(KEY_FONT, fontSp).apply()
                    tvTranslated?.setTextSize(TypedValue.COMPLEX_UNIT_SP, fontSp.toFloat())
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        seekFont = sbFont
        panel.addView(sbFont)
        return panel
    }

    private fun toggleSettings() {
        mainHandler.post {
            val p = settingsPanel ?: return@post
            p.visibility = if (p.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
    }

    private fun updateLanguageChips() {
        for ((chip, code) in langChips) {
            val selected = code == lang
            chip.setTextColor(if (selected) ON_PRIMARY_CONTAINER else ON_SURFACE_VARIANT)
            chip.background = pill(if (selected) PRIMARY_CONTAINER else SURFACE_CONTAINER, 16)
        }
    }

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { sp, key ->
        when (key) {
            KEY_FONT -> {
                fontSp = sp.getInt(KEY_FONT, defaultFontSp(context))
                mainHandler.post {
                    tvTranslated?.setTextSize(TypedValue.COMPLEX_UNIT_SP, fontSp.toFloat())
                    labelFont?.text = "字号 ${fontSp}sp"
                    seekFont?.progress = (fontSp - FONT_MIN).coerceIn(0, FONT_MAX - FONT_MIN)
                }
            }
            KEY_ALPHA -> {
                bgAlphaPercent = sp.getInt(KEY_ALPHA, bgAlphaPercent)
                mainHandler.post {
                    applyBackground()
                    seekAlpha?.progress = bgAlphaPercent
                }
            }
        }
    }

    /** 5% 安全区夹紧（投影/电视常有 overscan）。 */
    private fun clampToSafeArea(v: View) {
        val dm = context.resources.displayMetrics
        val mx = (dm.widthPixels * 0.05f).toInt()
        val my = (dm.heightPixels * 0.05f).toInt()
        layoutParams.x = layoutParams.x.coerceIn(mx, (dm.widthPixels - v.width - mx).coerceAtLeast(mx))
        layoutParams.y = layoutParams.y.coerceIn(my, (dm.heightPixels - v.height - my).coerceAtLeast(my))
    }

    private fun applyBackground() {
        val a = (bgAlphaPercent / 100f * 0.92f * 255f).toInt().coerceIn(0, 235)
        root?.background = GradientDrawable().apply {
            cornerRadius = dp(20).toFloat()
            setColor(Color.argb(a, 0x1C, 0x1B, 0x1F))
        }
    }

    private fun toggleControls() {
        mainHandler.post {
            val bar = controlBar ?: return@post
            val show = bar.visibility != View.VISIBLE
            bar.visibility = if (show) View.VISIBLE else View.GONE
            if (!show) settingsPanel?.visibility = View.GONE
        }
    }

    private fun attachDrag(view: View) {
        var startX = 0
        var startY = 0
        var downX = 0f
        var downY = 0f
        val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop
        var dragging = false
        view.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = layoutParams.x
                    startY = layoutParams.y
                    downX = e.rawX
                    downY = e.rawY
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!dragging && (Math.abs(dx) > slop || Math.abs(dy) > slop)) dragging = true
                    if (dragging) {
                        layoutParams.x = (startX + dx).toInt()
                        layoutParams.y = (startY + dy).toInt()
                        clampToSafeArea(v)
                        try { wm.updateViewLayout(v, layoutParams) } catch (_: Exception) {}
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragging) toggleControls() // 轻点字幕 → 控件浮现/收起
                    true
                }
                else -> false
            }
        }
    }
}
