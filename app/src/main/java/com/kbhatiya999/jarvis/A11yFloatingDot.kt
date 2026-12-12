package com.kbhatiya999.jarvis

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.ImageView

/**
 * Read-only floating Jarvis status icon positioned in the top-right corner:
 * full color when Jarvis Accessibility is ON, grayscale with a diagonal slash when OFF.
 * Non-touchable (`FLAG_NOT_TOUCHABLE | FLAG_NOT_FOCUSABLE`) so all taps pass through.
 */
internal object A11yFloatingDot {
    private val main = Handler(Looper.getMainLooper())
    private var view: SlashedIconView? = null
    private var lastEnabled: Boolean? = null
    private val greyFilter by lazy {
        ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
    }

    fun sync(context: Context, enabled: Boolean) {
        val app = context.applicationContext
        main.post {
            if (!Settings.canDrawOverlays(app)) {
                remove(app)
                return@post
            }
            val wm = app.getSystemService(WindowManager::class.java) ?: return@post
            val existing = view
            if (existing != null && existing.isAttachedToWindow) {
                if (lastEnabled != enabled) {
                    applyStyle(existing, enabled)
                    lastEnabled = enabled
                }
                return@post
            }
            val sizePx = dp(app, 18)
            val icon = SlashedIconView(app).apply {
                setImageResource(R.drawable.ic_launcher)
                scaleType = ImageView.ScaleType.FIT_CENTER
                applyStyle(this, enabled)
            }
            val statusBarH = statusBarHeight(app)
            val params = WindowManager.LayoutParams(
                sizePx,
                sizePx,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.END
                x = dp(app, 22)
                y = ((statusBarH - sizePx) / 2 + dp(app, 6)).coerceAtLeast(dp(app, 10))
            }
            try {
                wm.addView(icon, params)
                view = icon
                lastEnabled = enabled
            } catch (_: Exception) {
                view = null
            }
        }
    }

    private fun applyStyle(icon: SlashedIconView, enabled: Boolean) {
        icon.colorFilter = if (enabled) null else greyFilter
        icon.alpha = if (enabled) 1f else 0.65f
        icon.slashed = !enabled
    }

    private fun remove(context: Context) {
        val existing = view ?: return
        view = null
        lastEnabled = null
        val wm = context.getSystemService(WindowManager::class.java) ?: return
        try {
            if (existing.isAttachedToWindow) wm.removeView(existing)
        } catch (_: Exception) {
        }
    }

    private fun statusBarHeight(context: Context): Int {
        val resId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (resId > 0) context.resources.getDimensionPixelSize(resId) else dp(context, 28)
    }

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt().coerceAtLeast(1)

    private class SlashedIconView(context: Context) : ImageView(context) {
        var slashed: Boolean = false
            set(value) {
                if (field != value) {
                    field = value
                    invalidate()
                }
            }

        private val slashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#EF4444")
            strokeWidth = context.resources.displayMetrics.density * 2.2f
            strokeCap = Paint.Cap.ROUND
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (slashed) {
                val pad = width * 0.14f
                canvas.drawLine(pad, pad, width - pad, height - pad, slashPaint)
            }
        }
    }
}
