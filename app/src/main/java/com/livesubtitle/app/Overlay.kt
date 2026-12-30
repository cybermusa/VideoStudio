package com.livesubtitle.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * The floating subtitle. One finger moves it up or down, two fingers change the text size.
 * It hides when nobody speaks. Main thread only.
 */
@SuppressLint("ClickableViewAccessibility")
class Overlay(private val context: Context, private val settings: Settings) {
    private val windows = context.getSystemService(WindowManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private fun dp(v: Int) = (v * context.resources.displayMetrics.density).toInt()

    val view = HaloText(context).apply {
        visibility = View.GONE
    }
    private val params = WindowManager.LayoutParams(
        0, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        y = settings.overlayY.takeIf { it >= 0 }?.coerceAtMost(maxY()) ?: dp(40)
    }
    private val hide = Runnable { view.visibility = View.GONE }

    private fun fill(text: String) = view.fill(text, params.width)
    private val roller = CaptionRoller(::fill)
    private var original = ""
    /** The text of [replace] or [message]; null while streamed lines are on screen. */
    private var whole: String? = null
    private var isMessage = false
    private var look: Triple<Int, Int, Int>? = null
    private val roll = object : Runnable {
        override fun run() {
            if (roller.tick(SystemClock.elapsedRealtime())) {
                whole = null
                display(CAPTION_MS)
            }
            if (!roller.idle) handler.postDelayed(this, 50)
        }
    }

    init {
        applyLook()
        var startY = 0
        var touchY = 0f
        var span = 0f // between two fingers; 0 while only one is used
        var startSize = 0
        view.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startY = params.y
                    touchY = e.rawY
                    span = 0f
                    handler.removeCallbacks(hide)
                }
                MotionEvent.ACTION_POINTER_DOWN -> if (e.pointerCount == 2) {
                    span = span(e)
                    startSize = settings.textSize
                }
                MotionEvent.ACTION_MOVE -> if (span == 0f) {
                    params.y = (startY + (touchY - e.rawY).toInt()).coerceIn(0, maxY())
                    windows.updateViewLayout(view, params)
                } else if (e.pointerCount >= 2) {
                    val size = (startSize * span(e) / span).roundToInt().coerceIn(Settings.MIN_SIZE, Settings.MAX_SIZE)
                    if (size != settings.textSize) {
                        settings.textSize = size
                        applyLook()
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (span == 0f) settings.overlayY = params.y
                    handler.removeCallbacks(hide)
                    handler.postDelayed(hide, CAPTION_MS)
                }
            }
            true
        }
        windows.addView(view, params)
    }

    /** On the screen itself, because the window changes under the fingers. */
    private fun span(e: MotionEvent) = hypot(e.getRawX(0) - e.getRawX(1), e.getRawY(0) - e.getRawY(1)).coerceAtLeast(dp(24).toFloat())

    /** Takes over size, shadow and number of lines from the settings, also for the text on screen. */
    fun applyLook() {
        val now = Triple(settings.textSize, settings.shadow, settings.lines)
        if (now == look) return
        look = now
        view.minLines = settings.lines
        view.setLook(settings.textSize, settings.shadow)
        roller.maxLines = settings.lines
        params.width = width()
        if (view.isAttachedToWindow) windows.updateViewLayout(view, params)
        roller.refit()
        showLines()
    }

    /** The text keeps to the middle three quarters of the screen, like the captions of video apps. */
    private fun width(): Int {
        val screen = context.resources.displayMetrics.widthPixels
        return view.widthFor(minOf((screen * 0.74f).toInt(), dp(560))).coerceAtMost(screen)
    }
    private fun maxY() = (context.resources.displayMetrics.heightPixels - dp(80)).coerceAtLeast(0)

    /** The next piece of translation, exactly as it was streamed. */
    fun caption(piece: String, original: String) {
        this.original = original
        roller.add(piece, SystemClock.elapsedRealtime())
        handler.removeCallbacks(roll)
        roll.run()
    }

    /** A whole translation that replaces the one on screen; its end is what counts. */
    fun replace(text: String, original: String) {
        stopRolling()
        this.original = original
        whole = text
        isMessage = false
        display(CAPTION_MS)
    }

    /** Something from the app itself, shown in full. */
    fun message(text: String, hideAfterMs: Long = CAPTION_MS) {
        stopRolling()
        original = ""
        whole = text
        isMessage = true
        display(hideAfterMs)
    }

    private fun stopRolling() {
        handler.removeCallbacks(roll)
        roller.clear()
    }

    private fun showLines() {
        val lines = whole?.let { text -> CaptionRoller.wrap(text, ::fill).let { if (isMessage) it else it.takeLast(settings.lines) } }
        view.setLines(lines ?: roller.lines, if (settings.showOriginal) original else "")
    }

    private fun display(hideAfterMs: Long) {
        showLines()
        view.visibility = View.VISIBLE
        handler.removeCallbacks(hide)
        handler.postDelayed(hide, hideAfterMs)
    }

    fun onRotated() {
        params.width = width()
        params.y = params.y.coerceIn(0, maxY())
        // Lines made for the old width might not fit any more.
        stopRolling()
        view.visibility = View.GONE
        windows.updateViewLayout(view, params)
    }

    fun remove() {
        handler.removeCallbacksAndMessages(null)
        windows.removeView(view)
    }

    private companion object {
        const val CAPTION_MS = 5000L
    }
}
