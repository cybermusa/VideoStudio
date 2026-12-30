package com.livesubtitle.app

import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.text.TextPaint
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import kotlin.math.ceil

/** Centred subtitle lines with a soft dark glow that follows the letters. No box behind them. */
class HaloText @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private val density = resources.displayMetrics.density
    private val font = resources.getFont(R.font.hind_semibold)
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = font
        textAlign = Paint.Align.CENTER
    }
    private val haloPaint = TextPaint(textPaint).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private var lines = emptyList<String>()
    private var original = ""
    private var size = 0f
    private var shadow = 0

    /** Room is kept for this many lines, so that the subtitle does not jump when one is added. */
    var minLines = 0

    init {
        // Blur is only drawn by the software renderer.
        setLayerType(LAYER_TYPE_SOFTWARE, null)
    }

    fun setLines(lines: List<String>, original: String = "") {
        if (lines == this.lines && original == this.original) return
        this.lines = lines
        this.original = original
        requestLayout()
        invalidate()
    }

    /** [shadow] is 0 (nothing at all) to 20. */
    fun setLook(sizeSp: Int, shadow: Int) {
        size = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sizeSp.toFloat(), resources.displayMetrics)
        this.shadow = shadow
        if (shadow > 0) {
            haloPaint.strokeWidth = stroke()
            haloPaint.maskFilter = BlurMaskFilter(blur(), BlurMaskFilter.Blur.NORMAL)
            haloPaint.color = Color.argb((120 + shadow * 7).coerceAtMost(255), 0, 0, 0)
        }
        requestLayout()
        invalidate()
    }

    /** The share of a view [viewWidth] wide that [text] takes on one line. */
    fun fill(text: String, viewWidth: Int): Float {
        textPaint.textSize = size
        return textPaint.measureText(text) / inner(viewWidth)
    }

    /** How wide this view must be to leave [textWidth] for the text itself. */
    fun widthFor(textWidth: Int) = textWidth + 2 * margin()

    private fun stroke() = density * shadow * 1.1f
    private fun blur() = density * (1f + shadow * 0.35f)
    /** Room around the text so that the glow is never cut into a straight edge. */
    private fun margin() = if (shadow == 0) 0 else ceil(stroke() / 2 + blur() * 2).toInt()
    private fun inner(width: Int) = (width - 2 * margin()).coerceAtLeast(1).toFloat()
    private fun lineHeight() = size * 1.5f
    private fun originalHeight() = if (original.isEmpty()) 0f else lineHeight() * ORIGINAL

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val height = originalHeight() + maxOf(minLines, lines.size) * lineHeight() + 2 * margin()
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), resolveSize(ceil(height).toInt(), heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        // All of the glow first, so that it never darkens a neighbouring line.
        if (shadow > 0) drawLines(canvas, haloPaint)
        drawLines(canvas, textPaint)
    }

    private fun drawLines(canvas: Canvas, paint: TextPaint) {
        val x = width / 2f
        var top = margin().toFloat()
        fun line(text: String, height: Float) {
            val m = paint.fontMetrics
            canvas.drawText(text, x, top + (height - m.descent - m.ascent) / 2, paint)
            top += height
        }
        if (original.isNotEmpty()) {
            paint.textSize = size * ORIGINAL
            if (paint === textPaint) paint.color = context.getColor(R.color.white)
            // The end is what is being said now.
            line(TextUtils.ellipsize(original, paint, inner(width), TextUtils.TruncateAt.START).toString(), originalHeight())
        }
        paint.textSize = size
        if (paint === textPaint) paint.color = context.getColor(R.color.lime)
        lines.forEach { line(it, lineHeight()) }
    }

    private companion object {
        const val ORIGINAL = 0.7f
    }
}
