package com.livesubtitle.app

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import kotlin.math.abs

/** Captures what the phone is playing, sends it to Gemini and shows the subtitle. */
class CaptureService : Service(), LiveTranslator.Listener {
    private val main = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var overlay: Overlay? = null
    @Volatile private var translator: LiveTranslator? = null
    private var textTranslator: TextTranslator? = null
    private var fast: FastCaptions? = null
    private lateinit var settings: Settings
    // Held here because SharedPreferences keeps only a weak reference.
    private val settingsChanged = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        overlay?.applyLook()
        if (!testMode && key in Settings.TRANSLATION_KEYS) {
            // Several may change together; reconnect once.
            main.removeCallbacks(restart)
            main.postDelayed(restart, 300)
        }
    }
    private val restart = Runnable { restartTranslation() }
    private var worker: Thread? = null
    private var testMode = false
    private var session = 0L
    private lateinit var db: HistoryDb
    @Volatile private var capturing = false

    private var previousLine = ""
    private val lines = LineBuilder { original, translated ->
        previousLine = translated
        db.addLine(session, original, translated)
    }
    private val idleCheck = object : Runnable {
        override fun run() {
            fast?.tick() ?: lines.flushIfIdle(SystemClock.elapsedRealtime())
            main.postDelayed(this, 200)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null || intent.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (running) return START_NOT_STICKY
        // Android requires the notification to be up before the projection is taken.
        startForeground(1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        running = true
        try {
            begin(intent)
        } catch (e: Exception) {
            fail("চালু করা গেল না: ${e.message}")
        }
        stateChanged?.invoke()
        return START_NOT_STICKY
    }

    private fun begin(intent: Intent) {
        lastError = null
        db = HistoryDb.get(this)
        settings = Settings(this)
        testMode = intent.getBooleanExtra(EXTRA_TEST, false)
        testing = testMode
        @Suppress("DEPRECATION")
        val consent = intent.getParcelableExtra<Intent>(EXTRA_CONSENT)!!
        val p = getSystemService(MediaProjectionManager::class.java).getMediaProjection(Activity.RESULT_OK, consent)!!
        projection = p
        p.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() = stopSelf()
        }, main)

        val recorder = openRecorder(p)
        overlay = Overlay(this, settings)
        settings.prefs.registerOnSharedPreferenceChangeListener(settingsChanged)
        if (testMode) {
            overlay?.message("সাউন্ড টেস্ট চালু। এবার ভিডিও চালান।", hideAfterMs = 60_000)
        } else {
            overlay?.message("Gemini-তে সংযোগ হচ্ছে…", hideAfterMs = 20_000)
            startTranslation()
            main.post(idleCheck)
        }
        capturing = true
        worker = Thread({ capture(recorder) }, "capture").also { it.start() }
    }

    private fun startTranslation() {
        session = db.newSession("${settings.source.label} → ${settings.target.label}")
        if (settings.fast) startFast() else startNormal()
    }

    /** Applies a new language, mode or key to a subtitle that is already running. */
    private fun restartTranslation() {
        if (settings.apiKey.isEmpty()) return
        translator?.stop()
        stopFast()
        lines.flush()
        previousLine = ""
        overlay?.message("নতুন সেটিংস চালু হচ্ছে…", hideAfterMs = 20_000)
        startTranslation()
    }

    /** Speech to text while it is spoken, then quick text translation of every step. */
    private fun startFast() {
        val source = settings.source
        val text = TextTranslator(settings.apiKey, source.name, settings.target.name!!)
        textTranslator = text
        fast = FastCaptions(
            translate = { request, done -> text.translate(request) { result -> main.post { done(result) } } },
            clock = SystemClock::elapsedRealtime,
            show = { translated, original ->
                previousLine = translated
                overlay?.replace(translated, original)
            },
            save = { original, translated -> db.addLine(session, original, translated) },
            giveUp = ::fallBack,
        )
        translator = LiveTranslator(settings.apiKey, source.code?.let { "$it-${source.region}" }, null, this).also { it.start() }
    }

    /** One model that listens and translates: steadier, but several seconds behind. */
    private fun startNormal() {
        translator = LiveTranslator(settings.apiKey, settings.source.code, settings.target.code!!, this).also { it.start() }
    }

    private fun fallBack() {
        if (fast == null) return
        stopFast()
        translator?.stop()
        previousLine = ""
        overlay?.message("দ্রুত মোড এই key-তে চলছে না, সাধারণ মোডে যাচ্ছি…", hideAfterMs = 5000)
        startNormal()
    }

    private fun stopFast() {
        fast?.finish()
        fast = null
        textTranslator?.stop()
        textTranslator = null
    }

    // RECORD_AUDIO is checked in MainActivity before the service starts.
    @SuppressLint("MissingPermission")
    private fun openRecorder(p: MediaProjection): AudioRecord {
        val config = AudioPlaybackCaptureConfiguration.Builder(p)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()
        val recorder = AudioRecord.Builder()
            .setAudioFormat(AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(16_000)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .build())
            .setBufferSizeInBytes(CHUNK_SAMPLES * 2 * 10)
            .setAudioPlaybackCaptureConfig(config)
            .build()
        recorder.startRecording()
        check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "সাউন্ড রেকর্ডার চালু হয়নি" }
        return recorder
    }

    private fun capture(recorder: AudioRecord) {
        val audio = getSystemService(AudioManager::class.java)
        val samples = ShortArray(CHUNK_SAMPLES)
        var silentChunks = 0
        var blockedChunks = 0
        var chunk = 0
        try {
            while (capturing) {
                val n = recorder.read(samples, 0, samples.size)
                if (n < 0) {
                    if (capturing) main.post { fail("সাউন্ড ধরা বন্ধ হয়ে গেছে ($n)") }
                    return
                }
                if (n == 0) continue
                var peak = 0
                for (i in 0 until n) peak = maxOf(peak, abs(samples[i].toInt()))
                silentChunks = if (peak == 0) silentChunks + 1 else 0
                // Something plays but we get pure zeros: that app does not allow capture.
                blockedChunks = if (peak == 0 && audio.isMusicActive) blockedChunks + 1 else 0
                val blocked = blockedChunks >= BLOCKED_AFTER

                if (testMode) {
                    if (chunk++ % 3 == 0) {
                        val percent = peak * 100 / 32768
                        main.post { showTest(peak > 0, percent, blocked) }
                    }
                } else {
                    // A paused movie costs nothing: stop sending after 3 s of digital silence.
                    if (silentChunks < 30) translator?.send(toBytes(samples, n))
                    if (blockedChunks == BLOCKED_AFTER) main.post { overlay?.message(BLOCKED_TEXT, hideAfterMs = 10_000) }
                }
            }
        } finally {
            recorder.release()
        }
    }

    private fun showTest(sound: Boolean, percent: Int, blocked: Boolean) {
        val text = when {
            sound -> "✓ সাউন্ড পাওয়া যাচ্ছে  $percent%\nএই অ্যাপে সাবটাইটেল চলবে"
            blocked -> BLOCKED_TEXT
            else -> "এখন কোনো সাউন্ড নেই। ভিডিও চালান।"
        }
        overlay?.message(text, hideAfterMs = 60_000)
    }

    private fun toBytes(samples: ShortArray, n: Int) = ByteArray(n * 2).also { out ->
        for (i in 0 until n) {
            out[i * 2] = samples[i].toByte()
            out[i * 2 + 1] = (samples[i].toInt() shr 8).toByte()
        }
    }

    // LiveTranslator.Listener: arrives on the translator's thread, handled on main.
    override fun onReady() = ui { if (previousLine.isEmpty()) overlay?.message("প্রস্তুত। মুভি চালান।", hideAfterMs = 4000) }
    override fun onOriginal(text: String) = ui { fast?.onFinal(text) ?: lines.addOriginal(text) }
    override fun onInterim(text: String) = ui { fast?.onInterim(text) }
    override fun onTurnComplete() = ui { fast?.onTurnComplete() }
    override fun onTranslated(text: String) = ui {
        overlay?.caption(text, lines.currentOriginal)
        lines.addTranslated(text, SystemClock.elapsedRealtime())
    }
    override fun onReconnecting(reason: String, attempt: Int) = ui {
        // The first retry is nearly instant and routine: sessions have a time limit.
        if (attempt > 1) overlay?.message("সংযোগ কেটে গেছে, আবার চেষ্টা করছি…")
    }
    override fun onFatal(message: String, badKey: Boolean) = ui { if (fast != null && !badKey) fallBack() else fail(message) }

    private fun ui(block: () -> Unit) {
        main.post { if (running) block() }
    }

    private fun fail(message: String) {
        lastError = message
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        stopSelf()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        overlay?.onRotated()
    }

    override fun onDestroy() {
        capturing = false
        main.removeCallbacksAndMessages(null)
        worker?.join(1000)
        translator?.stop()
        stopFast()
        if (session != 0L) lines.flush()
        if (::settings.isInitialized) settings.prefs.unregisterOnSharedPreferenceChangeListener(settingsChanged)
        overlay?.remove()
        overlay = null
        projection?.stop()
        running = false
        testing = false
        stateChanged?.invoke()
        super.onDestroy()
    }

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("live", "Live Subtitle", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 0, stopIntent(this), PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, "live")
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle("সাবটাইটেল চলছে")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "বন্ধ করুন", stop).build())
            .build()
    }

    companion object {
        private const val ACTION_STOP = "stop"
        private const val EXTRA_CONSENT = "consent"
        private const val EXTRA_TEST = "test"
        private const val CHUNK_SAMPLES = 1600 // 100 ms
        private const val BLOCKED_AFTER = 50 // 5 s
        private const val BLOCKED_TEXT = "✗ এই অ্যাপ সাউন্ড ধরতে দিচ্ছে না। অন্য অ্যাপ বা ব্রাউজারে চালিয়ে দেখুন।"

        var running = false
            private set
        /** The running session is only a sound test. */
        var testing = false
            private set
        var lastError: String? = null
            private set
        /** Set by the visible MainActivity; called on the main thread. */
        var stateChanged: (() -> Unit)? = null

        fun startIntent(context: Context, consent: Intent, test: Boolean): Intent =
            Intent(context, CaptureService::class.java).putExtra(EXTRA_CONSENT, consent).putExtra(EXTRA_TEST, test)

        fun stopIntent(context: Context): Intent = Intent(context, CaptureService::class.java).setAction(ACTION_STOP)
    }
}
