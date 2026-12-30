package com.livesubtitle.app

/**
 * Turns streamed text into at most [maxLines] steady subtitle lines, the way video apps do it:
 * a line appears as a phrase, is never re-wrapped, and moves up when the next one needs room.
 * Text that arrives in a burst waits its turn, so nothing is skipped.
 * [fill] tells how much of the available width a text takes (1 = all of it).
 */
class CaptionRoller(private val fill: (String) -> Float) {
    /** [glue]: continues the word before it. */
    private class Word(val text: String, val glue: Boolean, val at: Long)

    var lines: List<String> = emptyList()
        private set
    var maxLines = 2
    val idle get() = queue.isEmpty() && tail.isEmpty()

    private val queue = ArrayDeque<Word>()
    private var tail = "" // a word that may not be complete yet
    private var tailAt = 0L
    private var glueNext = false
    private var open = false // the last line can still take words
    private var changedAt = 0L
    private var rolledAt = 0L

    fun clear() {
        queue.clear()
        lines = emptyList()
        tail = ""
        glueNext = false
        open = false
    }

    fun add(text: String, now: Long) {
        for (c in text) {
            if (c.isWhitespace()) {
                push(now)
                glueNext = false
            } else {
                if (tail.isEmpty()) tailAt = now
                tail += c
            }
        }
        if (tail.lastOrNull()?.let { it in ENDS } == true) push(now)
    }

    private fun push(now: Long) {
        if (tail.isEmpty()) return
        queue.addLast(Word(tail, glueNext, now))
        tail = ""
        glueNext = true
    }

    /** Wraps what is on screen again, after the text size or [maxLines] changed. */
    fun refit() {
        lines = wrap(lines.joinToString(" "), fill).takeLast(maxLines)
    }

    /** Returns true when [lines] changed. */
    fun tick(now: Long): Boolean {
        if (tail.isNotEmpty() && now - tailAt >= WORD_MS) push(now)
        val first = queue.firstOrNull() ?: return false
        if (lines.isNotEmpty() && now - changedAt >= FRESH_MS) {
            lines = emptyList()
            open = false
        }
        if (open && fill(join(lines.last(), first)) > 1f) open = false

        var line = if (open) lines.last() else ""
        var used = 0
        var full = false
        var ended = false
        for (word in queue) {
            val longer = join(line, word)
            if (line.isNotEmpty() && fill(longer) > 1f) {
                full = true
                break
            }
            line = longer
            used++
            if (line.last() in ENDS && fill(line) >= SENTENCE_FILL) {
                ended = true
                break
            }
        }
        if (!full && !ended && now - first.at < PHRASE_MS) return false
        if (open) {
            if (now - changedAt < EXTEND_MS) return false
            lines = lines.dropLast(1) + line
        } else {
            if (lines.size >= maxLines) {
                if (now - rolledAt < dwell()) return false
                // With a single line, the words added last disappear with it: leave time to read them too.
                if (maxLines == 1 && now - changedAt < dwell() / 2) return false
            }
            lines = (lines + line).takeLast(maxLines)
            rolledAt = now
        }
        repeat(used) { queue.removeFirst() }
        open = !ended
        changedAt = now
        return true
    }

    private fun join(line: String, word: Word) = if (line.isEmpty() || word.glue) line + word.text else "$line ${word.text}"

    /** Reading time for a line; shorter when much is waiting, so the subtitle does not fall behind. */
    private fun dwell(): Long {
        val waiting = queue.sumOf { it.text.length + 1 }
        return if (waiting > 160) 500 else if (waiting > 70) 900 else 1300
    }

    companion object {
        private const val WORD_MS = 500L
        private const val PHRASE_MS = 450L
        private const val EXTEND_MS = 250L
        private const val FRESH_MS = 2500L
        private const val SENTENCE_FILL = 0.45f
        private const val ENDS = ".?!।؟？！。…"

        /** Plain wrapping, for messages and for text that is replaced as a whole. */
        fun wrap(text: String, fill: (String) -> Float): List<String> = text.split('\n').flatMap { part ->
            val out = mutableListOf<String>()
            for (word in part.split(' ').filter { it.isNotEmpty() }) {
                if (out.isNotEmpty() && fill(out.last() + " " + word) <= 1f) out[out.size - 1] = out.last() + " " + word
                else out += word
            }
            out
        }
    }
}
