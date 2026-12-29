package com.livesubtitle.app

/** Joins the small pieces of transcript Gemini streams into subtitle-sized lines. Not thread safe. */
class LineBuilder(private val onLine: (original: String, translated: String) -> Unit) {
    private val original = StringBuilder()
    private val translated = StringBuilder()
    private var lastAt = 0L

    val currentOriginal get() = original.toString().trim()
    val currentTranslated get() = translated.toString().trim()

    fun addOriginal(text: String) {
        original.append(text)
    }

    /** Returns true if this piece closed a line. */
    fun addTranslated(text: String, now: Long): Boolean {
        translated.append(text)
        lastAt = now
        val line = currentTranslated
        val sentenceEnd = line.length >= MIN_SENTENCE && line.last() in ".?!।？！。…"
        val tooLong = line.length >= MAX_LINE && text.lastOrNull()?.isWhitespace() == true
        if (sentenceEnd || tooLong || line.length >= HARD_MAX) {
            flush()
            return true
        }
        return false
    }

    fun flushIfIdle(now: Long) {
        if (translated.isNotEmpty() && now - lastAt >= IDLE_MS) flush()
    }

    fun flush() {
        val o = currentOriginal
        val t = currentTranslated
        original.clear()
        translated.clear()
        if (t.isNotEmpty()) onLine(o, t)
    }

    private companion object {
        const val MIN_SENTENCE = 12
        const val MAX_LINE = 110
        const val HARD_MAX = 160
        const val IDLE_MS = 2500L
    }
}
