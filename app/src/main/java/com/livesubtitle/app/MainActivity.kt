package com.livesubtitle.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast

/** Home: the two languages and one big button. Everything else is in settings. */
class MainActivity : Activity() {
    private lateinit var settings: Settings
    private var testMode = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        testMode = savedInstanceState?.getBoolean("test") ?: false
        setContentView(R.layout.activity_main)
        settings = Settings(this)
        click(R.id.sourceRow) { choose("মুভির ভাষা", SOURCE_LANGUAGES, settings.source) { settings.source = it } }
        click(R.id.targetRow) { choose("যে ভাষায় দেখাবে", TARGET_LANGUAGES, settings.target) { settings.target = it } }
        click(R.id.start) { if (CaptureService.running) stopCapture() else begin(test = false) }
        click(R.id.history) { startActivity(Intent(this, HistoryActivity::class.java)) }
        click(R.id.settings) { startActivity(Intent(this, SettingsActivity::class.java)) }
        if (savedInstanceState == null) testIfAsked(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        testIfAsked(intent)
    }

    /** Settings sends the sound test here, because this screen can ask for what it needs. */
    private fun testIfAsked(intent: Intent) {
        if (intent.action == ACTION_TEST && !CaptureService.running) begin(test = true)
    }

    private fun click(id: Int, action: () -> Unit) = findViewById<View>(id).setOnClickListener { action() }

    private fun choose(title: String, languages: List<Language>, selected: Language, chosen: (Language) -> Unit) {
        AlertDialog.Builder(this).setTitle(title)
            .setSingleChoiceItems(languages.map { it.label }.toTypedArray(), languages.indexOf(selected)) { dialog, i ->
                chosen(languages[i])
                showState()
                dialog.dismiss()
            }
            .setNegativeButton("বাতিল", null)
            .show()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("test", testMode)
    }

    override fun onResume() {
        super.onResume()
        CaptureService.stateChanged = ::showState
        showState()
        Updater.check(this, byUser = false)
        Updater.resumed(this)
    }

    override fun onPause() {
        CaptureService.stateChanged = null
        super.onPause()
    }

    private fun showState() {
        val running = CaptureService.running
        findViewById<TextView>(R.id.source).text = settings.source.label.substringBefore(" (")
        findViewById<TextView>(R.id.target).text = settings.target.label
        findViewById<ImageButton>(R.id.start).run {
            setBackgroundResource(if (running) R.drawable.power_on else R.drawable.power_off)
            imageTintList = ColorStateList.valueOf(getColor(if (running) R.color.lime else R.color.black))
            contentDescription = if (running) "বন্ধ করুন" else "চালু করুন"
        }
        findViewById<TextView>(R.id.state).text =
            if (CaptureService.testing) "সাউন্ড টেস্ট চলছে" else if (running) "সাবটাইটেল চলছে" else "চালু করুন"
        val error = CaptureService.lastError.takeIf { !running && !it.isNullOrEmpty() }
        findViewById<TextView>(R.id.hint).run {
            text = error ?: if (running) "এবার ভিডিও চালান। বন্ধ করতে আবার চাপুন।" else "মুভি শুরুর আগে একবার চাপুন"
            setTextColor(getColor(if (error != null) R.color.red else R.color.gray))
        }
    }

    private fun stopCapture() {
        startService(CaptureService.stopIntent(this))
    }

    private fun begin(test: Boolean) {
        testMode = test
        if (!test && settings.apiKey.isEmpty()) {
            toast("আগে আপনার Gemini API key বসান")
            startActivity(Intent(this, KeyActivity::class.java))
            return
        }
        if (!android.provider.Settings.canDrawOverlays(this)) return askOverlay()
        val wanted = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (wanted.isEmpty()) askCapture() else requestPermissions(wanted.toTypedArray(), REQUEST_PERMISSIONS)
    }

    private fun askOverlay() {
        AlertDialog.Builder(this).setTitle("একটা অনুমতি লাগবে")
            .setMessage("মুভির উপরে লেখা দেখাতে \"অন্য অ্যাপের উপরে দেখানো\" অনুমতি দিন। তারপর ফিরে এসে আবার চালু করুন।")
            .setPositiveButton("অনুমতি দিন") { _, _ ->
                startActivity(Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            }
            .setNegativeButton("বাতিল", null)
            .show()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        // The notification permission is optional; the audio one is not.
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) askCapture()
        else toast("অডিও অনুমতি ছাড়া সাউন্ড ধরা যাবে না। ফোনের Settings থেকে অনুমতি দিন।")
    }

    private fun askCapture() {
        val manager = getSystemService(MediaProjectionManager::class.java)
        // Whole screen, so that switching from this app to the movie keeps working.
        val intent = if (Build.VERSION.SDK_INT >= 34) {
            manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else manager.createScreenCaptureIntent()
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQUEST_CAPTURE)
    }

    @Deprecated("Plain Activity has no other result API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != REQUEST_CAPTURE) return
        if (resultCode == RESULT_OK && data != null) startForegroundService(CaptureService.startIntent(this, data, testMode))
        else toast("অনুমতি না দিলে সাউন্ড ধরা যাবে না")
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    companion object {
        const val ACTION_TEST = "com.livesubtitle.app.TEST"
        private const val REQUEST_PERMISSIONS = 1
        private const val REQUEST_CAPTURE = 2
    }
}
