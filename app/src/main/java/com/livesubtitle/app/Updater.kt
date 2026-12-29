package com.livesubtitle.app

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.content.FileProvider
import okhttp3.CacheControl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

data class Release(val code: Long, val name: String, val notes: String, val url: String, val sha256: String, val size: Long)

sealed interface UpdateState {
    data object None : UpdateState
    data object Checking : UpdateState
    data object Latest : UpdateState
    data class Available(val release: Release) : UpdateState
    data class Downloading(val release: Release, val percent: Int) : UpdateState
    data class Installing(val release: Release) : UpdateState
    /** [release] is null when even the check did not work. */
    data class Failed(val release: Release?) : UpdateState
}

/**
 * New versions from the downloads branch of the app's own repository. One tap downloads and
 * installs. From Android 12 the phone asks nothing once this app may install apps; before that it
 * asks once per update. Android itself refuses an APK that is not signed with the same key.
 * State and listeners belong to the main thread.
 */
object Updater {
    const val BASE = "https://raw.githubusercontent.com/cybermusa/VideoStudio/downloads/"
    private const val TAG = "Updater"
    private const val AGAIN_MS = 10 * 60_000L

    private val main = Handler(Looper.getMainLooper())
    private val http by lazy { OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).build() }
    val listeners = mutableSetOf<() -> Unit>()
    var state: UpdateState = UpdateState.None
        private set(value) {
            field = value
            tell()
        }
    private var checkedAt = -1L
    private var waitingForPermission = false
    private var file: File? = null
    private var asked = false
    /** Android's own question or installer screen, to be opened by the visible activity. */
    private var screen: Intent? = null

    private fun tell() = listeners.toList().forEach { it() }

    private fun installed(context: Context) = context.packageManager.getPackageInfo(context.packageName, 0)
    fun installedName(context: Context): String = installed(context).versionName.orEmpty()

    /** [byUser]: the user pressed the button, so the outcome is shown whatever it is. */
    fun check(context: Context, byUser: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (state is UpdateState.Checking || state is UpdateState.Downloading || state is UpdateState.Installing) return
        if (!byUser && (state is UpdateState.Available || checkedAt >= 0 && now - checkedAt < AGAIN_MS)) return
        checkedAt = now
        if (byUser) state = UpdateState.Checking
        val app = context.applicationContext
        thread(name = "update-check") {
            val found = runCatching { fetch(BASE) }.onFailure { Log.w(TAG, "check: $it") }.getOrNull()
            main.post {
                // The user may have pressed something in the meantime.
                if (state is UpdateState.Downloading || state is UpdateState.Installing) return@post
                if (found == null) checkedAt = -1
                state = when {
                    found == null -> if (byUser || state is UpdateState.Checking) UpdateState.Failed(null) else state
                    found.code > installed(app).longVersionCode -> UpdateState.Available(found)
                    else -> UpdateState.Latest
                }
            }
        }
    }

    /** Blocks. */
    fun fetch(base: String): Release {
        val request = Request.Builder().url(base + "update.json").cacheControl(CacheControl.FORCE_NETWORK).build()
        return http.newCall(request).execute().use {
            if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
            parse(it.body!!.string(), base)
        }
    }

    fun parse(json: String, base: String): Release {
        val o = JSONObject(json)
        val url = o.getString("url")
        if (!url.startsWith(base)) throw IOException("unexpected address")
        return Release(o.getLong("versionCode"), o.getString("versionName"), o.optString("notes"), url, o.getString("sha256"), o.getLong("size"))
    }

    /** The update button. */
    fun start(activity: Activity) {
        val release = when (val s = state) {
            is UpdateState.Available -> s.release
            is UpdateState.Failed -> s.release ?: return check(activity, byUser = true)
            else -> return
        }
        if (!activity.packageManager.canRequestPackageInstalls()) {
            waitingForPermission = true
            activity.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}")))
            return
        }
        val app = activity.applicationContext
        state = UpdateState.Downloading(release, 0)
        thread(name = "update") {
            try {
                val apk = download(release, File(app.cacheDir, "update")) { percent ->
                    main.post { if (state is UpdateState.Downloading) state = UpdateState.Downloading(release, percent) }
                }
                main.post { state = UpdateState.Installing(release) }
                install(app, apk)
            } catch (e: Exception) {
                Log.w(TAG, "update: $e")
                main.post { state = UpdateState.Failed(release) }
            }
        }
    }

    /** Call when an activity comes to the front: goes on by itself after the permission was given. */
    fun resumed(activity: Activity) {
        if (!waitingForPermission) return
        waitingForPermission = false
        if (activity.packageManager.canRequestPackageInstalls()) start(activity)
    }

    /** Blocks. Returns a file that is exactly the published one. */
    fun download(release: Release, folder: File, onPercent: (Int) -> Unit): File {
        val target = File(folder, "LiveSubtitle-${release.code}.apk")
        if (target.length() == release.size && sha256(target) == release.sha256) return target
        folder.mkdirs()
        folder.listFiles()?.forEach { it.delete() } // older downloads
        http.newCall(Request.Builder().url(release.url).build()).execute().use { answer ->
            if (!answer.isSuccessful) throw IOException("HTTP ${answer.code}")
            val from = answer.body!!.byteStream()
            val buffer = ByteArray(64 * 1024)
            var done = 0L
            var shown = -1
            target.outputStream().use { out ->
                while (true) {
                    val n = from.read(buffer)
                    if (n < 0) break
                    done += n
                    if (done > release.size) throw IOException("larger than expected")
                    out.write(buffer, 0, n)
                    val percent = (done * 100 / release.size).toInt()
                    if (percent != shown) onPercent(percent)
                    shown = percent
                }
            }
        }
        if (sha256(target) != release.sha256) {
            target.delete()
            throw IOException("not the published file")
        }
        return target
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { from ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = from.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** Hands the APK to Android. Blocks while it is copied; the answer comes to [Receiver]. */
    private fun install(context: Context, apk: File) {
        val installer = context.packageManager.packageInstaller
        // Leftovers of earlier tries.
        installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
        file = apk
        asked = false
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(context.packageName)
        if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("base.apk", 0, apk.length()).use { to ->
                apk.inputStream().use { it.copyTo(to) }
                session.fsync(to)
            }
            // Mutable: Android adds its answer to the intent.
            val mutable = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            session.commit(PendingIntent.getBroadcast(context, id, Intent(context, Receiver::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or mutable).intentSender)
        }
    }

    /** The visible activity takes the waiting system screen with this and opens it. */
    fun takeScreen(): Intent? = screen.also { screen = null }

    private fun onInstallAnswer(context: Context, intent: Intent) {
        val release = (state as? UpdateState.Installing)?.release
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_SUCCESS -> state = UpdateState.Latest
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                asked = true
                @Suppress("DEPRECATION")
                screen = intent.getParcelableExtra(Intent.EXTRA_INTENT)
                tell()
            }
            else -> {
                Log.w(TAG, "install $status: ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
                val apk = file
                if (!asked && apk != null) {
                    // Some makers' phones refuse a silent install without asking: use their own installer screen.
                    screen = Intent(Intent.ACTION_VIEW)
                        .setDataAndType(FileProvider.getUriForFile(context, "${context.packageName}.update", apk), "application/vnd.android.package-archive")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    file = null
                    state = if (release != null) UpdateState.Available(release) else UpdateState.None
                } else {
                    state = if (release == null) UpdateState.None
                    else if (status == PackageInstaller.STATUS_FAILURE_ABORTED) UpdateState.Available(release)
                    else UpdateState.Failed(release)
                }
            }
        }
    }

    class Receiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = onInstallAnswer(context, intent)
    }

    /** Android closes the app while it updates it, so the new version says that it is there. */
    class UpdatedReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
            File(context.cacheDir, "update").listFiles()?.forEach { it.delete() }
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel("update", "আপডেট", NotificationManager.IMPORTANCE_DEFAULT))
            val open = PendingIntent.getActivity(context, 1, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            manager.notify(2, Notification.Builder(context, "update")
                .setSmallIcon(R.drawable.ic_notify)
                .setContentTitle("আপডেট হয়ে গেছে")
                .setContentText("Live Subtitle ${installedName(context)} খুলতে চাপুন")
                .setContentIntent(open)
                .setAutoCancel(true)
                .build())
        }
    }
}
