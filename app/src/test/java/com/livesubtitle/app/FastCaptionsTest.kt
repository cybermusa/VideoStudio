package com.livesubtitle.app

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FastCaptionsTest {
    private var now = 10_000L
    private val calls = ArrayDeque<Pair<TextRequest, (TextResult) -> Unit>>()
    private val shown = mutableListOf<String>()
    private val saved = mutableListOf<String>()
    private var gaveUp = 0
    private val c = FastCaptions({ r, d -> calls.addLast(r to d) }, { now }, { t, _ -> shown += t }, { _, t -> saved += t }, { gaveUp++ })

    private fun answer(result: TextResult? = null) = calls.removeFirst().let { (r, d) -> d(result ?: TextResult.Ok("<${r.line}>")); r.line }

    @Test fun showsTranslationBeforeTheSentenceEnds() {
        c.onInterim("where are")
        answer()
        assertEquals("<where are>", shown.last())
        c.onInterim("where are you")
        assertTrue("requests are spaced out", calls.isEmpty())
        now += 400; c.tick()
        c.onInterim("where are you going") // arrives while the request is running
        assertEquals("where are you", answer())
        now += 400; c.tick()
        assertEquals("where are you going", answer())
        c.onFinal("where are you going?")
        assertEquals("where are you going?", answer())
        assertEquals("<where are you going?>", shown.last())
        assertEquals(listOf("<where are you going?>"), saved)
    }

    @Test fun lateDraftDoesNotReplaceTheFinalLine() {
        c.onInterim("hello my")
        c.onFinal("hello my friend.")
        val draft = calls.removeFirst()
        answer()
        draft.second(TextResult.Ok("LATE"))
        assertEquals("<hello my friend.>", shown.last())
        assertEquals(1, saved.size)
    }

    @Test fun sameTextIsNotTranslatedTwice() {
        c.onInterim("I know.")
        answer()
        c.onFinal("I know.")
        assertTrue(calls.isEmpty())
        assertEquals(listOf("<I know.>"), saved)
    }

    @Test fun lineWithoutPunctuationClosesAfterAPause() {
        c.onFinal("come here"); answer()
        now += 900; c.tick()
        assertEquals(listOf("<come here>"), saved)
    }

    @Test fun guessThatRepeatsTheFinalPartIsNotDoubled() {
        c.onFinal("come here"); answer()
        now += 400
        c.onInterim("come here now")
        assertEquals("come here now", answer())
    }

    @Test fun limitedKeyGivesUpOnce() {
        c.onInterim("one two")
        repeat(6) { if (calls.isNotEmpty()) answer(TextResult.Limited); now += 10_100; c.onInterim("one two $it") }
        assertEquals(1, gaveUp)
    }

    @Test fun longSpeechIsCutIntoSubtitles() {
        val long = List(80) { "word$it" }.joinToString(" ")
        val pieces = FastCaptions.split(long)
        assertTrue(pieces.all { it.length <= 140 })
        assertEquals(long, pieces.joinToString(" "))
        assertEquals("C is here now", FastCaptions.window("A".repeat(135) + ". C is here now"))
    }

    @Test fun textTranslatorSpeaksGeminiFormat() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(404))
            server.enqueue(MockResponse().setBody("""{"candidates":[{"content":{"parts":[{"text":"তুমি কোথায়?\n"}]}}]}"""))
            server.enqueue(MockResponse().setResponseCode(429))
            val t = TextTranslator("KEY", "Hindi", "Bangla", server.url("/").toString().trimEnd('/'))
            val got = LinkedBlockingQueue<TextResult>()
            t.translate(TextRequest("तुम कहाँ हो", listOf("x"), "")) { got.add(it) }
            assertEquals(TextResult.Ok("তুমি কোথায়?"), got.poll(5, TimeUnit.SECONDS))
            assertTrue(server.takeRequest().path!!.contains("gemini-3.5-flash-lite:generateContent"))
            val second = server.takeRequest()
            assertTrue(second.path!!.contains("gemini-3.1-flash-lite"))
            assertEquals("KEY", second.getHeader("x-goog-api-key"))
            val sent = JSONObject(second.body.readUtf8()).getJSONArray("contents").getJSONObject(0).getJSONArray("parts").getJSONObject(0).getString("text")
            assertEquals("तुम कहाँ हो", JSONObject(sent).getString("line"))
            t.translate(TextRequest("a", emptyList(), "")) { got.add(it) }
            assertEquals(TextResult.Limited, got.poll(5, TimeUnit.SECONDS))
            t.stop()
        }
    }
}
