package com.livesubtitle.app

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.security.MessageDigest

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CaptionsTest {
    private val r = CaptionRoller { it.length / 30f }
    private var now = 0L

    /** Plays [pieces] (time to text) and returns every screen that was shown. */
    private fun play(vararg pieces: Pair<Long, String>, until: Long = 60_000): List<List<String>> {
        val screens = mutableListOf<List<String>>()
        val left = ArrayDeque(pieces.toList())
        while (now < until) {
            while (left.isNotEmpty() && left.first().first <= now) r.add(left.removeFirst().second, now)
            if (r.tick(now)) screens += r.lines
            now += 50
        }
        return screens
    }

    @Test fun burstIsShownCompletelyInTwoSteadyLines() {
        val text = List(60) { "word$it" }.joinToString(" ")
        val screens = play(0L to text)
        assertTrue(screens.all { it.size <= 2 && it.all { l -> l.length <= 30 } })
        // Every word was on screen, in order, and a finished line only ever moves up.
        val seen = screens.flatten().distinct()
        assertEquals(text, seen.filter { l -> seen.none { it != l && it.startsWith(l) } }.joinToString(" "))
        for ((a, b) in screens.zipWithNext()) assertTrue("$a -> $b", b[0] == a.last() || b[0] == a[0] || b.last().startsWith(a.last()))
    }

    @Test fun singleLineKeepsEveryWordLongEnough() {
        r.maxLines = 1
        val words = List(40) { "word$it" }
        val seenAt = mutableMapOf<String, Long>()
        val goneAt = mutableMapOf<String, Long>()
        val left = ArrayDeque(words)
        while (now < 60_000) {
            if (now % 400 == 0L && left.isNotEmpty()) r.add(left.removeFirst() + " ", now) // normal speech
            if (r.tick(now)) {
                assertEquals(1, r.lines.size)
                val shown = r.lines[0].split(" ")
                for (w in shown) seenAt.putIfAbsent(w, now)
                for (w in seenAt.keys - shown.toSet()) goneAt.putIfAbsent(w, now)
            }
            now += 50
        }
        assertEquals(words, seenAt.keys.toList())
        assertTrue(goneAt.all { (w, t) -> t - seenAt[w]!! >= 600 })
    }

    @Test fun resizingWrapsWhatIsShown() {
        var width = 30f
        val r = CaptionRoller { it.length / width }
        r.add("one two three four five six seven. ", 0)
        r.tick(0); r.tick(5000)
        width = 15f
        r.refit()
        assertTrue(r.lines.size <= 2 && r.lines.all { it.length <= 15 })
    }

    @Test fun piecesOfAWordAreJoined() {
        val screens = play(0L to "হ্যা", 100L to "লো বন্ধু", 200L to "।", until = 3000)
        assertEquals(listOf("হ্যালো বন্ধু।"), screens.last())
    }

    @Test fun newSceneStartsClean() {
        assertEquals(listOf("Second one here."), play(0L to "First one here. ", 6000L to "Second one here.", until = 9000).last())
    }

    @Test fun shortTextAppearsQuickly() {
        r.add("Yes. ", 0)
        assertFalse(r.tick(0))
        assertTrue(r.tick(450))
    }

    @Test fun wrapKeepsEverything() {
        assertEquals(listOf("aaa bbb", "ccc"), CaptionRoller.wrap("aaa bbb ccc") { it.length / 8f })
    }

    private val apk = ByteArray(200_000) { it.toByte() }
    private val sha = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }

    @Test fun updateIsFetchedAndVerified() {
        MockWebServer().use { server ->
            val base = server.url("/").toString()
            fun info(url: String, hash: String) = """{"versionCode":9,"versionName":"2.0","notes":"n","url":"$url","sha256":"$hash","size":${apk.size}}"""
            server.enqueue(MockResponse().setBody(info(base + "a.apk", sha)))
            server.enqueue(MockResponse().setBody(Buffer().write(apk)))
            val release = Updater.fetch(base)
            assertEquals(9L, release.code)
            val folder = File(RuntimeEnvironment.getApplication().cacheDir, "update")
            val percents = mutableListOf<Int>()
            assertArrayEquals(apk, Updater.download(release, folder) { percents += it }.readBytes())
            assertEquals(100, percents.last())
            Updater.download(release, folder) {} // already here: no request
            assertEquals(2, server.requestCount)

            server.enqueue(MockResponse().setBody(Buffer().write(apk)))
            assertThrows(IOException::class.java) { Updater.download(release.copy(code = 10, sha256 = "0".repeat(64)), folder) {} }
            assertTrue(folder.list()!!.isEmpty())
            assertThrows(IOException::class.java) { Updater.parse(info("https://example.com/a.apk", sha), base) }
        }
    }
}
