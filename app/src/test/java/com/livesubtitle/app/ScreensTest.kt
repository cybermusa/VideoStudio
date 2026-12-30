package com.livesubtitle.app

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import android.widget.FrameLayout
import android.widget.ListView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSettings
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h860dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreensTest {
    private val app get() = RuntimeEnvironment.getApplication()

    private fun shot(v: View, name: String) {
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(b).apply { drawColor(Color.BLACK) })
        File("build/shots").mkdirs()
        File("build/shots/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private inline fun <reified T : android.app.Activity> open() = Robolectric.buildActivity(T::class.java).setup()

    @Test fun fastModeIsOffUntilChosenEvenAfterUpdate() {
        Settings(app).prefs.edit().putBoolean("fast", true).commit() // left behind by 1.1
        val a = open<SettingsActivity>().get()
        assertFalse(a.findViewById<android.widget.Switch>(R.id.fast).isChecked)
        a.findViewById<View>(R.id.fastRow).performClick()
        assertTrue(Settings(app).fast)
        assertTrue(open<SettingsActivity>().get().findViewById<android.widget.Switch>(R.id.fast).isChecked)
    }

    @Test fun screens() {
        shot(open<MainActivity>().get().window.decorView, "main")
        shot(open<SettingsActivity>().get().window.decorView, "settings")
        Settings(app).run { fast = true; showOriginal = true }
        shot(open<SettingsActivity>().get().window.decorView, "settings_on")
        shot(open<StyleActivity>().get().window.decorView, "style")
        shot(open<KeyActivity>().get().window.decorView, "key")
    }

    @Test fun homeChoosesLanguagesAndAsksForKey() {
        val a = open<MainActivity>().get()
        val s = Settings(app)
        fun pick(row: Int, i: Int) {
            a.findViewById<View>(row).performClick()
            org.robolectric.Shadows.shadowOf(org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()).clickOnItem(i)
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
        }
        pick(R.id.sourceRow, 3); assertEquals("ko", s.source.code)
        assertEquals("কোরিয়ান", a.findViewById<android.widget.TextView>(R.id.source).text)
        pick(R.id.sourceRow, 0); assertNull(s.source.code)
        pick(R.id.targetRow, 1); assertEquals("en", s.target.code)
        a.findViewById<View>(R.id.start).performClick()
        assertEquals(KeyActivity::class.java.name, org.robolectric.Shadows.shadowOf(a).nextStartedActivity.component!!.className)
    }

    @Test fun barMovesBetweenMainScreens() {
        fun next(a: android.app.Activity, id: Int): Intent? {
            a.findViewById<View>(id).performClick()
            return org.robolectric.Shadows.shadowOf(a).nextStartedActivity
        }
        val home = open<MainActivity>().get()
        assertNull(next(home, R.id.navHome))
        assertEquals(HistoryActivity::class.java.name, next(home, R.id.navHistory)!!.component!!.className)
        assertFalse(home.isFinishing)
        val history = open<HistoryActivity>().get()
        assertEquals(SettingsActivity::class.java.name, next(history, R.id.navSettings)!!.component!!.className)
        assertTrue(history.isFinishing)
        val back = next(open<SettingsActivity>().get(), R.id.navHome)!!
        assertEquals(MainActivity::class.java.name, back.component!!.className)
        assertTrue(back.flags and Intent.FLAG_ACTIVITY_CLEAR_TOP != 0)
    }

    @Test @Config(sdk = [34], qualifiers = "w640dp-h320dp-land-xhdpi")
    fun homeFitsLandscape() {
        val a = open<MainActivity>().get()
        shot(a.window.decorView, "land")
        assertTrue(a.findViewById<View>(R.id.start).height > 0)
    }

    @Test fun styleAndKeyAreSaved() {
        val s = Settings(app)
        val style = open<StyleActivity>().get()
        style.findViewById<android.widget.SeekBar>(R.id.size).progress = 10; assertEquals(24, s.textSize)
        style.findViewById<android.widget.SeekBar>(R.id.shadow).progress = 0; assertEquals(0, s.shadow)
        style.findViewById<View>(R.id.showOriginalRow).performClick(); assertTrue(s.showOriginal)
        val c = open<KeyActivity>()
        val key = c.get().findViewById<android.widget.EditText>(R.id.key)
        key.setText(" abc ")
        c.get().findViewById<View>(R.id.showKey).performClick(); assertNull(key.transformationMethod)
        c.pause()
        assertEquals("abc", s.apiKey)
    }

    @Test fun soundTestIsStartedFromSettings() {
        val a = open<SettingsActivity>().get()
        a.findViewById<View>(R.id.test).performClick()
        val i = org.robolectric.Shadows.shadowOf(a).nextStartedActivity
        assertEquals(MainActivity.ACTION_TEST, i.action)
        // Without the overlay permission home explains it first.
        Robolectric.buildActivity(MainActivity::class.java, i).setup()
        assertNotNull(org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog())
    }

    @Test fun keyCheck() {
        okhttp3.mockwebserver.MockWebServer().use { server ->
            for (code in listOf(200, 400, 503)) server.enqueue(okhttp3.mockwebserver.MockResponse().setResponseCode(code))
            val got = java.util.concurrent.LinkedBlockingQueue<KeyCheck.Result>()
            val check = KeyCheck(server.url("/").toString().trimEnd('/'))
            val results = List(3) { check.run("K") { got.add(it) }; got.poll(5, java.util.concurrent.TimeUnit.SECONDS) }
            assertEquals(listOf(KeyCheck.Result.GOOD, KeyCheck.Result.BAD, KeyCheck.Result.UNKNOWN), results)
            check.run("বাংলা") { got.add(it) }
            assertEquals(KeyCheck.Result.BAD, got.poll(5, java.util.concurrent.TimeUnit.SECONDS))
        }
    }

    @Test fun deleteAllHistory() {
        val db = HistoryDb.get(app)
        repeat(2) { db.addLine(db.newSession("x"), "o", "t") }
        val a = Robolectric.buildActivity(HistoryActivity::class.java).setup().get()
        a.findViewById<View>(R.id.delete).performClick()
        org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog().getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertTrue(db.sessions().isEmpty())
        assertEquals(View.GONE, a.findViewById<View>(R.id.delete).visibility)
    }

    @Test fun historyIsSavedShownAndDeleted() {
        val db = HistoryDb.get(app)
        val id = db.newSession("হিন্দি (Hindi) → বাংলা")
        val lines = LineBuilder { o, t -> db.addLine(id, o, t) }
        lines.addOriginal("तुम कहाँ जा रहे हो?")
        assertFalse(lines.addTranslated("তুমি কোথায় ", 0))
        assertTrue(lines.addTranslated("যাচ্ছ?", 100))
        lines.addTranslated("আমি বাড়ি যাচ্ছি", 200)
        lines.flushIfIdle(1000)
        assertEquals(1, db.lines(id).size)
        lines.flushIfIdle(3000)
        assertEquals(listOf("তুমি কোথায় যাচ্ছ?", "আমি বাড়ি যাচ্ছি"), db.lines(id).map { it.translated })
        db.newSession("empty")
        assertEquals(1, db.sessions().size)

        val list = Robolectric.buildActivity(HistoryActivity::class.java).setup().get()
        assertEquals(1, list.findViewById<ListView>(R.id.list).count)
        shot(list.window.decorView, "sessions")
        val one = Robolectric.buildActivity(HistoryActivity::class.java, Intent().putExtra("session", id).putExtra("title", "29 Dec 2026, 9:10 PM")).setup().get()
        shot(one.window.decorView, "lines")
        db.delete(id)
        assertTrue(db.sessions().isEmpty() && db.lines(id).isEmpty())
    }

    @Test fun overlay() {
        ShadowSettings.setCanDrawOverlays(true)
        val settings = Settings(app)
        settings.showOriginal = true
        val o = Overlay(app, settings)
        o.replace("একদম প্রথম কথা যেটা আর দেখানোর দরকার নেই। তুমি কোথায় যাচ্ছ? আমি তো তোমার জন্যই অপেক্ষা করছিলাম।", "मैं घर जा रहा हूँ")
        assertEquals(View.VISIBLE, o.view.visibility)
        for (shadow in listOf(0, 5, 12, 20)) {
            settings.shadow = shadow
            o.applyLook()
            o.view.measure(View.MeasureSpec.makeMeasureSpec(768, View.MeasureSpec.EXACTLY), 0)
            o.view.layout(0, 0, 768, o.view.measuredHeight)
            val b = Bitmap.createBitmap(768, o.view.height, Bitmap.Config.ARGB_8888)
            o.view.draw(Canvas(b).apply { drawColor(Color.WHITE) })
            // Never a box: every edge of the window stays clear, and at 0 nothing dark is drawn.
            val edge = (0 until 768).flatMap { listOf(b.getPixel(it, 0), b.getPixel(it, b.height - 1)) }
            assertTrue("edge at $shadow", edge.all { Color.red(it) > 235 })
            val dark = (0 until 768 step 2).sumOf { x -> (0 until b.height step 2).count { y -> b.getPixel(x, y).let { Color.green(it) < 120 } } }
            assertEquals("dark at $shadow", shadow > 0, dark > 0)
            File("build/shots").mkdirs()
            File("build/shots/halo$shadow.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        o.onRotated()
        o.remove()
    }
}
