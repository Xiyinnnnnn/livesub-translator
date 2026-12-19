package dev.davidv.translator.livesub.ui

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class SubtitleOverlay(
    private val context: Context,
    private val onTogglePause: () -> Unit,
    private val onToggleLang: (String) -> Unit
) {
    private val wm = context.getSystemService(WindowManager::class.java)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var rootView: LinearLayout? = null
    private var tvSource: TextView? = null
    private var tvTranslated: TextView? = null
    private var currentLang = "en"
    private var showBilingual = false
    private var alphaLevel = 0.85f

    private val layoutParams = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        y = 120
    }

    fun show() {
        mainHandler.post {
            if (rootView != null) return@post
            val d = context.resources.displayMetrics.density
            val container = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(Color.argb((alphaLevel * 200).toInt(), 0, 0, 0))
                val pad = (10 * d).toInt()
                setPadding(pad, pad, pad, pad)
                minimumWidth = (280 * d).toInt()
            }

            val bar = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            val btnLang = Button(context).apply {
                text = "EN"
                textSize = 11f
                setOnClickListener {
                    currentLang = if (currentLang == "en") "ja" else "en"
                    text = currentLang.uppercase()
                    onToggleLang(currentLang)
                }
            }
            val btnBi = Button(context).apply {
                text = "双语"
                textSize = 11f
                setOnClickListener {
                    showBilingual = !showBilingual
                    tvSource?.visibility = if (showBilingual) View.VISIBLE else View.GONE
                }
            }
            val btnPause = Button(context).apply {
                text = "暂停"
                textSize = 11f
                setOnClickListener { onTogglePause() }
            }
            val btnAlpha = Button(context).apply {
                text = "透明"
                textSize = 11f
                setOnClickListener {
                    alphaLevel = if (alphaLevel > 0.5f) 0.45f else 0.85f
                    container.setBackgroundColor(Color.argb((alphaLevel * 200).toInt(), 0, 0, 0))
                }
            }
            bar.addView(btnLang)
            bar.addView(btnBi)
            bar.addView(btnPause)
            bar.addView(btnAlpha)

            val src = TextView(context).apply {
                setTextColor(Color.LTGRAY)
                textSize = 13f
                maxLines = 1
                visibility = View.GONE
            }
            val dst = TextView(context).apply {
                setTextColor(Color.WHITE)
                textSize = 16f
                minLines = 2
                maxLines = 2
            }

            container.addView(bar)
            container.addView(src)
            container.addView(dst)
            attachDrag(container)
            wm.addView(container, layoutParams)
            rootView = container
            tvSource = src
            tvTranslated = dst
        }
    }

    fun render(translated: String, source: String?) {
        mainHandler.post {
            tvTranslated?.text = translated
            tvSource?.text = source ?: ""
        }
    }

    fun hide() {
        mainHandler.post {
            rootView?.let {
                try { wm.removeView(it) } catch (_: Exception) {}
            }
            rootView = null
        }
    }

    private fun attachDrag(view: View) {
        var initY = 0
        var touchY = 0f
        view.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initY = layoutParams.y
                    touchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    layoutParams.y = (initY + (touchY - event.rawY)).toInt().coerceAtLeast(0)
                    try { wm.updateViewLayout(view, layoutParams) } catch (_: Exception) {}
                    true
                }
                else -> false
            }
        }
    }
}
