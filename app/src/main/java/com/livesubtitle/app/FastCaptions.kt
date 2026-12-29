package com.livesubtitle.app

/**
 * Turns a live transcript into subtitles without waiting for the sentence to end: the unfinished
 * line is translated again and again while it grows, and once more when it is final.
 * Not thread safe: call everything, including the translate callbacks, on one thread.
 */
class FastCaptions(
    private val translate: (TextRequest, (TextResult) -> Unit) -> Unit,
    private val clock: () -> Long,
    private val show: (translated: String, original: String) -> Unit,
    private val save: (original: String, translated: String) -> Unit,
    private val giveUp: () -> Unit,
) {
    private class Final(val source: String, val number: Int, var tries: Int = 0)

    private var settled = "" // final transcript not yet sent off as a line
    private var interim = "" // the current guess for what comes after it
    private var heardAt = 0L

    private var utterance = 0 // drafts of earlier utterances are ignored
    private var draftSource = ""
    private var draft = ""
    private var draftBusy = false
    private var draftNotBefore = 0L

    private val finals = ArrayDeque<Final>()
    private var finalBusy = false
    private var finalNotBefore = 0L
    private var finalCount = 0

    private var previous = ""
    private var previousNumber = 0
    private val history = ArrayDeque<String>()
    private var limitedInARow = 0
    private var dead = false

    fun onInterim(text: String) {
        // Some guesses repeat the part that is already final.
        interim = text.trim().removePrefix(settled.trim()).trim()
        heardAt = clock()
        pump()
    }

    fun onFinal(text: String) {
        settled += text
        interim = ""
        heardAt = clock()
        if (endsSentence(settled)) closeLine() else pump()
    }

    fun onTurnComplete() = closeLine()

    /** Call a few times per second. */
    fun tick() {
        val quiet = clock() - heardAt
        if (interim.isEmpty() && settled.isNotBlank() && quiet >= SETTLE_MS) closeLine()
        // A guess that was never confirmed, for example because the connection dropped.
        if (interim.isNotEmpty() && quiet >= ABANDONED_MS) {
            settled = current()
            interim = ""
            closeLine()
        }
        pump()
    }

    /** Saves what is on screen but not confirmed yet. */
    fun finish() {
        if (draft.isNotEmpty()) save(draftSource, draft)
        dead = true
    }

    private fun current() = listOf(settled.trim(), interim).filter { it.isNotEmpty() }.joinToString(" ")

    private fun closeLine() {
        val text = settled.trim()
        settled = ""
        if (text.isEmpty()) return
        val pieces = split(text)
        if (pieces.size == 1 && pieces[0] == draftSource && draft.isNotEmpty() && finals.isEmpty() && !finalBusy) {
            done(Final(text, ++finalCount), draft)
        } else {
            pieces.forEach { finals.addLast(Final(it, ++finalCount)) }
            // Keep the draft on screen until the final wording is here.
            if (draft.isNotEmpty()) setPrevious(draft, finalCount - 1)
        }
        utterance++
        draftSource = ""
        draft = ""
        pump()
    }

    private fun pump() {
        if (dead) return
        val now = clock()
        val final = finals.firstOrNull()
        if (final != null && !finalBusy && now >= finalNotBefore) {
            finalBusy = true
            translate(TextRequest(final.source, history.toList(), "")) { finalResult(final, it) }
        }
        val source = window(current())
        if (!draftBusy && now >= draftNotBefore && source != draftSource && source.length >= MIN_DRAFT) {
            draftBusy = true
            draftNotBefore = now + DRAFT_GAP_MS
            val mine = utterance
            translate(TextRequest(source, history.toList(), draft)) { draftResult(mine, source, it) }
        }
    }

    private fun draftResult(mine: Int, source: String, result: TextResult) {
        draftBusy = false
        if (dead || problem(result)) return
        when (result) {
            is TextResult.Ok -> if (mine == utterance) {
                draftSource = source
                draft = result.text
                render()
            }
            TextResult.Limited -> draftNotBefore = clock() + LIMITED_PAUSE_MS
            else -> draftNotBefore = clock() + RETRY_MS
        }
        pump()
    }

    private fun finalResult(final: Final, result: TextResult) {
        finalBusy = false
        if (dead || problem(result)) return
        if (result is TextResult.Ok) {
            finals.removeFirst()
            done(final, result.text)
        } else {
            finalNotBefore = clock() + RETRY_MS
            if (++final.tries >= MAX_TRIES) finals.removeFirst()
        }
        pump()
    }

    /** True if this ended the fast mode. */
    private fun problem(result: TextResult): Boolean {
        when (result) {
            is TextResult.Ok -> limitedInARow = 0
            TextResult.Limited -> limitedInARow++
            else -> Unit
        }
        if (result != TextResult.Rejected && limitedInARow < MAX_LIMITED) return false
        dead = true
        giveUp()
        return true
    }

    private fun done(final: Final, translated: String) {
        save(final.source, translated)
        history.addLast(translated)
        while (history.size > 3) history.removeFirst()
        if (final.number >= previousNumber) {
            setPrevious(translated, final.number)
            render()
        }
    }

    private fun setPrevious(text: String, number: Int) {
        previous = text
        previousNumber = number
    }

    private fun render() {
        show(draft.ifEmpty { previous }, draftSource)
    }

    companion object {
        private const val SETTLE_MS = 800L
        private const val ABANDONED_MS = 5000L
        private const val DRAFT_GAP_MS = 400L
        private const val RETRY_MS = 1000L
        private const val LIMITED_PAUSE_MS = 10_000L
        private const val MAX_LIMITED = 4
        private const val MAX_TRIES = 3
        private const val MIN_DRAFT = 3
        private const val ENDS = ".?!।؟？！。…"

        private fun endsSentence(s: String) = s.trimEnd().lastOrNull()?.let { it in ENDS } == true

        /** Chinese, Japanese and Korean say much more per character. */
        private fun limit(s: String) = if (s.any { it in '\u3040'..'\u9FFF' || it in '\uAC00'..'\uD7AF' }) 60 else 140

        /** Sentences, joined while they fit in one subtitle; one that is too long is cut at a space. */
        fun split(text: String): List<String> {
            val limit = limit(text)
            val out = mutableListOf<String>()
            for (sentence in Regex("[^$ENDS]+[$ENDS]*|[$ENDS]+").findAll(text).map { it.value.trim() }.filter { it.isNotEmpty() }) {
                var rest = sentence
                if (out.isNotEmpty() && out.last().length + rest.length < limit) {
                    out[out.size - 1] = out.last() + " " + rest
                    continue
                }
                while (rest.length > limit) {
                    val cut = rest.lastIndexOf(' ', limit).takeIf { it > limit / 2 } ?: limit
                    out += rest.substring(0, cut).trim()
                    rest = rest.substring(cut).trim()
                }
                if (rest.isNotEmpty()) out += rest
            }
            return out
        }

        /** The part of a long unfinished line that is worth showing now. */
        fun window(text: String) = split(text).lastOrNull().orEmpty()
    }
}
