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

/** The floating subtitle. Drag it up or down; it hides when nobody speaks. Main thread only. */
@SuppressLint("ClickableViewAccessibility")
class Overlay(private val context: Context, private val settings: Settings) {
    private val windows = context.getSystemService(WindowManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private fun dp(v: Int) = (v * context.resources.displayMetrics.density).toInt()

    val view = HaloText(context).apply {
        visibility = View.GONE
        minLines = CaptionRoller.MAX_LINES
    }
    private val params = WindowManager.LayoutParams(
        width(), WindowManager.LayoutParams.WRAP_CONTENT,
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
    private val roll = object : Runnable {
        override fun run() {
            if (roller.tick(SystemClock.elapsedRealtime())) display(roller.lines, original, CAPTION_MS)
            if (!roller.idle) handler.postDelayed(this, 50)
        }
    }

    init {
        applyLook()
        var startY = 0
        var touchY = 0f
        view.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { startY = params.y; touchY = e.rawY }
                MotionEvent.ACTION_MOVE -> {
                    params.y = (startY + (touchY - e.rawY).toInt()).coerceIn(0, maxY())
                    windows.updateViewLayout(view, params)
                }
                MotionEvent.ACTION_UP -> settings.overlayY = params.y
            }
            true
        }
        windows.addView(view, params)
    }

    fun applyLook() = view.setLook(settings.textSize, settings.shadow)

    private fun width() = minOf((context.resources.displayMetrics.widthPixels * 0.96f).toInt(), dp(600))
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
        display(CaptionRoller.wrap(text, ::fill).takeLast(CaptionRoller.MAX_LINES), original, CAPTION_MS)
    }

    /** Something from the app itself, shown in full. */
    fun message(text: String, hideAfterMs: Long = CAPTION_MS) {
        stopRolling()
        display(CaptionRoller.wrap(text, ::fill), "", hideAfterMs)
    }

    private fun stopRolling() {
        handler.removeCallbacks(roll)
        roller.clear()
    }

    private fun display(lines: List<String>, original: String, hideAfterMs: Long) {
        view.setLines(lines, if (settings.showOriginal) original else "")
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
