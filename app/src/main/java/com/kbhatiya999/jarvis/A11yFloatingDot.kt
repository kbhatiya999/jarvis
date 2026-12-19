package com.kbhatiya999.jarvis

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.SweepGradient
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView

/**
 * 72/1.2, 72/1.5, 72/1.10 Read-only floating Jarvis status icon positioned just right of the top
 * display cutout (centred vertically in the status bar): full color when ON, time-escalating
 * grey/slash/dot ladder while OFF (0-10m white slash, 10-60m amber slash + 14dp dot, >60m red
 * slash + 18dp dot), dimmed with hollow ring while Pending, and amber-to-red ring when StuckOn.
 * Non-touchable (`FLAG_NOT_TOUCHABLE | FLAG_NOT_FOCUSABLE`); Stealth does not hide it.
 */
internal object A11yFloatingDot {
    private const val TEN_MIN_MS = 10 * 60_000L
    private const val SIXTY_MIN_MS = 60 * 60_000L
    private const val SLOT_DP = 24
    private const val ICON_DP = 22
    private const val CUTOUT_GAP_DP = 10
    private const val RIGHT_CLUSTER_GUARD_DP = 8
    private val AMBER_COLOR = Color.parseColor("#F59E0B")
    private val RED_COLOR = Color.parseColor("#EF4444")

    private enum class DotStyle { ON, OFF_EARLY, OFF_AMBER, OFF_RED, PENDING, STUCK_ON }

    private val main = Handler(Looper.getMainLooper())
    private var container: DotContainer? = null
    private var lastStyle: DotStyle? = null
    private var lastOffSinceMs: Long = 0L
    private var lastAppContext: Context? = null
    private val greyFilter by lazy {
        ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
    }
    private val ladderResync = Runnable {
        val app = lastAppContext ?: return@Runnable
        val state = A11yState.current
        if (state is A11yUi.Off) {
            sync(app, state)
        }
    }

    fun sync(context: Context, enabled: Boolean) {
        sync(context, if (enabled) A11yUi.On else A11yState.offSnapshot(context))
    }

    fun sync(context: Context, state: A11yUi) {
        val app = context.applicationContext
        lastAppContext = app
        main.post {
            main.removeCallbacks(ladderResync)
            if (!Settings.canDrawOverlays(app)) {
                remove(app)
                return@post
            }
            val now = System.currentTimeMillis()
            val style = styleFor(state, now)
            scheduleNextLadderTick(state, now)

            val wm = app.getSystemService(WindowManager::class.java) ?: return@post
            val existing = container
            if (existing != null && existing.isAttachedToWindow) {
                if (lastStyle != style) {
                    existing.applyStyle(style)
                    lastStyle = style
                }
                val lp = existing.layoutParams as? WindowManager.LayoutParams
                val (newX, newY) = computePosition(app, wm, existing, existing.overlaySizePx())
                val targetGravity = Gravity.TOP or Gravity.START
                if (lp != null && (lp.x != newX || lp.y != newY || lp.gravity != targetGravity)) {
                    lp.gravity = targetGravity
                    lp.x = newX
                    lp.y = newY
                    try {
                        wm.updateViewLayout(existing, lp)
                    } catch (_: Exception) {
                    }
                }
                return@post
            }
            val view = DotContainer(app).apply { applyStyle(style) }
            val (initX, initY) = computePosition(app, wm, view, view.overlaySizePx())
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = initX
                y = initY
            }
            try {
                wm.addView(view, params)
                container = view
                lastStyle = style
            } catch (_: Exception) {
                container = null
            }
        }
    }

    private fun styleFor(state: A11yUi, now: Long): DotStyle = when (state) {
        A11yUi.On -> DotStyle.ON
        is A11yUi.Pending -> DotStyle.PENDING
        A11yUi.StuckOn -> DotStyle.STUCK_ON
        is A11yUi.Off -> {
            lastOffSinceMs = state.sinceMs
            val elapsed = (now - state.sinceMs).coerceAtLeast(0L)
            when {
                elapsed < TEN_MIN_MS -> DotStyle.OFF_EARLY
                elapsed < SIXTY_MIN_MS -> DotStyle.OFF_AMBER
                else -> DotStyle.OFF_RED
            }
        }
    }

    private fun scheduleNextLadderTick(state: A11yUi, now: Long) {
        if (state !is A11yUi.Off) return
        val elapsed = (now - state.sinceMs).coerceAtLeast(0L)
        val delayMs = when {
            elapsed < TEN_MIN_MS -> (TEN_MIN_MS - elapsed) + 250L
            elapsed < SIXTY_MIN_MS -> (SIXTY_MIN_MS - elapsed) + 250L
            else -> null
        }
        if (delayMs != null) {
            main.postDelayed(ladderResync, delayMs)
        }
    }

    private fun remove(context: Context) {
        val existing = container ?: return
        container = null
        lastStyle = null
        val wm = context.getSystemService(WindowManager::class.java) ?: return
        try {
            if (existing.isAttachedToWindow) wm.removeView(existing)
        } catch (_: Exception) {
        }
    }

    private fun computePosition(
        app: Context,
        wm: WindowManager,
        view: View?,
        dotSizePx: Int,
    ): Pair<Int, Int> {
        val statusBarH = statusBarHeight(app)
        val displayWidth = displayWidthPx(app, wm, view)
        val cutoutRect = topCutoutRect(wm, view, statusBarH)
        val rawX = if (cutoutRect != null) {
            cutoutRect.right + dp(app, CUTOUT_GAP_DP)
        } else {
            (displayWidth * 0.55f).toInt()
        }
        val maxRight = (displayWidth * 0.70f).toInt() - dp(app, RIGHT_CLUSTER_GUARD_DP)
        val maxX = (maxRight - dotSizePx).coerceAtLeast(0)
        val x = rawX.coerceIn(0, maxX)
        val y = ((statusBarH - dotSizePx) / 2).coerceAtLeast(0)
        return x to y
    }

    private fun displayWidthPx(app: Context, wm: WindowManager, view: View?): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return wm.currentWindowMetrics.bounds.width()
        }
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        val display = view?.display ?: wm.defaultDisplay
        @Suppress("DEPRECATION")
        display?.getRealMetrics(dm)
        return if (dm.widthPixels > 0) dm.widthPixels else app.resources.displayMetrics.widthPixels
    }

    private fun topCutoutRect(wm: WindowManager, view: View?, statusBarH: Int): Rect? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
        val cutout = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            wm.currentWindowMetrics.windowInsets.displayCutout ?: view?.rootWindowInsets?.displayCutout
        } else {
            val displayCutout = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                @Suppress("DEPRECATION")
                (view?.display ?: wm.defaultDisplay)?.cutout
            } else {
                null
            }
            displayCutout ?: view?.rootWindowInsets?.displayCutout
        } ?: return null
        return cutout.boundingRects
            .filter { !it.isEmpty && it.top < statusBarH }
            .maxByOrNull { it.right }
    }

    private fun statusBarHeight(context: Context): Int {
        val resId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (resId > 0) context.resources.getDimensionPixelSize(resId) else dp(context, 28)
    }

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt().coerceAtLeast(1)

    private class DotContainer(context: Context) : FrameLayout(context) {
        private val iconView = SlashedIconView(context).apply {
            setImageResource(R.drawable.ic_launcher)
            scaleType = ImageView.ScaleType.FIT_CENTER
            val pad = dp(context, 2)
            setPadding(pad, pad, pad, pad)
        }
        private val warningDot = WarningDotView(context)
        private val slotPx = dp(context, SLOT_DP)
        private var currentDotPx = 0

        init {
            minimumWidth = slotPx
            minimumHeight = slotPx
            val iconPx = dp(context, ICON_DP)
            addView(iconView, LayoutParams(iconPx, iconPx, Gravity.TOP or Gravity.START))
            addView(
                warningDot,
                LayoutParams(dp(context, 14), dp(context, 14), Gravity.BOTTOM or Gravity.END),
            )
        }

        fun overlaySizePx(): Int = maxOf(slotPx, currentDotPx)

        fun applyStyle(style: DotStyle) {
            when (style) {
                DotStyle.ON -> {
                    iconView.colorFilter = null
                    iconView.alpha = 1f
                    iconView.slashColor = 0
                    iconView.ringMode = RingMode.NONE
                    hideWarningDot()
                }
                DotStyle.OFF_EARLY -> {
                    iconView.colorFilter = greyFilter
                    iconView.alpha = 0.65f
                    iconView.slashColor = Color.WHITE
                    iconView.ringMode = RingMode.NONE
                    hideWarningDot()
                }
                DotStyle.OFF_AMBER -> {
                    iconView.colorFilter = greyFilter
                    iconView.alpha = 0.65f
                    iconView.slashColor = AMBER_COLOR
                    iconView.ringMode = RingMode.NONE
                    updateWarningDot(dp(context, 14), AMBER_COLOR)
                }
                DotStyle.OFF_RED -> {
                    iconView.colorFilter = greyFilter
                    iconView.alpha = 0.65f
                    iconView.slashColor = RED_COLOR
                    iconView.ringMode = RingMode.NONE
                    updateWarningDot(dp(context, 18), RED_COLOR)
                }
                DotStyle.PENDING -> {
                    iconView.colorFilter = null
                    iconView.alpha = 0.5f
                    iconView.slashColor = 0
                    iconView.ringMode = RingMode.HOLLOW
                    hideWarningDot()
                }
                DotStyle.STUCK_ON -> {
                    iconView.colorFilter = null
                    iconView.alpha = 1f
                    iconView.slashColor = 0
                    iconView.ringMode = RingMode.AMBER_TO_RED
                    hideWarningDot()
                }
            }
        }

        private fun hideWarningDot() {
            currentDotPx = 0
            warningDot.visibility = View.GONE
        }

        private fun updateWarningDot(sizePx: Int, color: Int) {
            currentDotPx = sizePx
            warningDot.dotColor = color
            val lp = warningDot.layoutParams as LayoutParams
            if (lp.width != sizePx || lp.height != sizePx) {
                lp.width = sizePx
                lp.height = sizePx
                warningDot.layoutParams = lp
            }
            warningDot.visibility = View.VISIBLE
        }
    }

    private enum class RingMode { NONE, HOLLOW, AMBER_TO_RED }

    private class SlashedIconView(context: Context) : ImageView(context) {
        var slashColor: Int = 0
            set(value) {
                if (field != value) {
                    field = value
                    invalidate()
                }
            }

        var ringMode: RingMode = RingMode.NONE
            set(value) {
                if (field != value) {
                    field = value
                    invalidate()
                }
            }

        private val slashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeWidth = context.resources.displayMetrics.density * 2.2f
            strokeCap = Paint.Cap.ROUND
        }

        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = context.resources.displayMetrics.density * 1.8f
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (slashColor != 0) {
                slashPaint.color = slashColor
                val pad = width * 0.20f
                canvas.drawLine(pad, pad, width - pad, height - pad, slashPaint)
            }
            when (ringMode) {
                RingMode.NONE -> Unit
                RingMode.HOLLOW -> {
                    ringPaint.shader = null
                    ringPaint.color = 0xCCFFFFFF.toInt()
                    val r = (minOf(width, height) - ringPaint.strokeWidth) / 2f
                    canvas.drawCircle(width / 2f, height / 2f, r, ringPaint)
                }
                RingMode.AMBER_TO_RED -> {
                    val cx = width / 2f
                    val cy = height / 2f
                    ringPaint.shader = SweepGradient(cx, cy, intArrayOf(AMBER_COLOR, RED_COLOR, AMBER_COLOR), null)
                    val r = (minOf(width, height) - ringPaint.strokeWidth) / 2f
                    canvas.drawCircle(cx, cy, r, ringPaint)
                }
            }
        }
    }

    private class WarningDotView(context: Context) : View(context) {
        var dotColor: Int = AMBER_COLOR
            set(value) {
                if (field != value) {
                    field = value
                    invalidate()
                }
            }

        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            fillPaint.color = dotColor
            val r = minOf(width, height) / 2f
            canvas.drawCircle(width / 2f, height / 2f, r, fillPaint)
        }
    }
}
