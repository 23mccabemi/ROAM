package com.michael.roam.update

import android.app.Activity
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.michael.roam.BuildConfig
import com.michael.roam.engine.Notifications
import java.io.File
import java.io.IOException
import java.lang.ref.WeakReference
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import org.json.JSONObject

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    /** Found, but not fetched, because this network may cost money. */
    data class Offered(val version: String, val notes: String, val megabytes: Int) : UpdateState
    data class Downloading(val version: String, /** 0..1 */ val progress: Float) : UpdateState
    /** Downloaded and checked. [problem] says why the last try to install didn't go through. */
    data class Ready(val version: String, val notes: String, val problem: String? = null) : UpdateState
    data class Installing(val version: String) : UpdateState
    data class Failed(val reason: String) : UpdateState
}

/**
 * Updates from this app's GitHub releases. A newer build is downloaded and checked in the
 * background, but only the user installs it: the restart drops the radio link for a moment.
 */
object Updates {
    private const val WORK = "updates"
    private const val CHANNEL = "updates"
    private const val NOTE = 4801

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val busy = Mutex()
    private val flow = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = flow

    private val checked = MutableStateFlow(0L)
    /** When GitHub last answered. 0 for never. */
    val lastCheck: StateFlow<Long> = checked

    private var watching = false
    private var screen: WeakReference<Activity>? = null
    /** Android's own "Update this app?" screen, kept until a ROAM screen can open it. */
    private var question: Intent? = null
    private var asked = false

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private fun auto(c: Context) = prefs(c).getBoolean("auto", true)
    private fun file(c: Context) = File(c.filesDir, "update/roam.apk")
    private val installed get() = BuildConfig.VERSION_CODE.toLong()
    /** A debug build has another name and key, so a release can't replace it. */
    private val canUpdate get() = !BuildConfig.DEBUG

    /** Call once when the app starts. */
    fun schedule(context: Context) {
        val app = context.applicationContext as? Application ?: return
        if (watching || !canUpdate) return
        watching = true
        app.registerActivityLifecycleCallbacks(Watcher)
        scope.launch { restore(app) }
        plan(app)
    }

    fun setAuto(context: Context, on: Boolean) {
        if (auto(context) == on && prefs(context).contains("auto")) return
        prefs(context).edit().putBoolean("auto", on).apply()
        if (canUpdate) plan(context)
    }

    private fun plan(context: Context) {
        val work = WorkManager.getInstance(context.applicationContext)
        if (!auto(context)) { work.cancelUniqueWork(WORK); return }
        val request = PeriodicWorkRequestBuilder<UpdateWorker>(12, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        work.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /** Picks up a download from before the app was closed, or clears out one that has been installed. */
    private fun restore(c: Context) {
        val p = prefs(c)
        checked.value = p.getLong("last_check", 0)
        val ready = readyCode(c)
        if (ready != null) flow.compareAndSet(UpdateState.Idle, readyState(c))
        else if (p.contains("ready_code") || file(c).exists()) {
            forget(c)
            c.getSystemService(NotificationManager::class.java)?.cancel(NOTE)
        }
    }

    private fun readyCode(c: Context) = prefs(c).getLong("ready_code", 0).takeIf { it > installed && file(c).exists() }
    private fun readyState(c: Context, problem: String? = null) =
        UpdateState.Ready("2.0.${prefs(c).getLong("ready_code", 0)}", prefs(c).getString("ready_notes", null).orEmpty(), problem)

    private fun forget(c: Context) {
        file(c).delete()
        prefs(c).edit().remove("ready_code").remove("ready_notes").remove("ready_hash").apply()
    }

    internal fun checkSoon(c: Context, byHand: Boolean) { scope.launch { check(c.applicationContext, byHand) } }

    internal suspend fun checkIfDue(c: Context) {
        val p = prefs(c)
        if (canUpdate && auto(c) && due(p.getLong("last_check", 0), System.currentTimeMillis(), p.getLong("quiet_until", 0))) check(c, false)
    }

    /** Looks for a newer version and fetches it. By itself it stays silent about problems; [byHand] it explains them. */
    suspend fun check(context: Context, byHand: Boolean) = withContext<Unit>(Dispatchers.IO) {
        val c = context.applicationContext
        if (!canUpdate) { if (byHand) flow.value = UpdateState.Failed("This is a test build. It can't update itself."); return@withContext }
        if (!busy.tryLock()) return@withContext
        val before = flow.value
        try {
            if (before is UpdateState.Installing) return@withContext
            if (byHand) flow.value = UpdateState.Checking
            flow.value = look(c, byHand)
        } catch (e: CancellationException) {
            flow.value = before
            throw e
        } catch (e: Problem) {
            settle(c, before, byHand, e.message.orEmpty())
        } catch (_: IOException) {
            settle(c, before, byHand, if (network(c) == null) "No internet. Connect and try again." else "The connection was lost. Try again.")
        } catch (e: Exception) {
            Log.e("ROAM", "Update check", e)
            settle(c, before, byHand, "The update check didn't work. Try again later.")
        } finally {
            busy.unlock()
        }
    }

    private class Problem(text: String) : Exception(text)

    /** After trouble, a version that's already waiting is still worth more than an error. */
    private fun settle(c: Context, before: UpdateState, byHand: Boolean, reason: String) {
        flow.value = when {
            readyCode(c) != null -> readyState(c, reason.takeIf { byHand })
            byHand -> UpdateState.Failed(reason)
            before is UpdateState.Downloading || before is UpdateState.Checking -> UpdateState.Idle
            else -> before
        }
    }

    private suspend fun look(c: Context, byHand: Boolean): UpdateState {
        if (network(c) == null) throw Problem("No internet. Connect and try again.")
        val json = JSONObject(latest(c))
        val list = json.optJSONArray("assets")
        val assets = (0 until (list?.length() ?: 0)).mapNotNull { i ->
            list?.optJSONObject(i)?.let { Asset(it.optString("name"), it.optString("browser_download_url"), it.optLong("size")) }
        }
        val r = releaseOf(json.optString("tag_name"), if (json.isNull("body")) "" else json.optString("body"), assets)
            ?: throw Problem("The latest release has nothing ROAM can install.")
        return when (nextStep(r.code, installed, readyCode(c), byHand, network(c) == true)) {
            Step.UP_TO_DATE -> { forget(c); UpdateState.UpToDate }
            Step.READY -> readyState(c)
            Step.OFFER -> UpdateState.Offered(r.version, r.notes, (r.apk.size / 1_000_000).toInt().coerceAtLeast(1))
            Step.DOWNLOAD -> fetch(c, r)
        }
    }

    /** The release as JSON. GitHub allows 60 questions an hour per address, and an unchanged answer costs none. */
    private fun latest(c: Context): String {
        val p = prefs(c)
        val kept = p.getString("release", null)
        val http = open(LATEST)
        http.setRequestProperty("Accept", "application/vnd.github+json")
        val tag = p.getString("etag", null)
        if (kept != null && tag != null) http.setRequestProperty("If-None-Match", tag)
        try {
            val code = http.responseCode
            val now = System.currentTimeMillis()
            if (code == 200 || code == 304 || code == 404) {
                p.edit().putLong("last_check", now).remove("quiet_until").apply()
                checked.value = now
            }
            if (code == 304 && kept != null) return kept
            if (code != 200) {
                val reset = http.getHeaderField("x-ratelimit-reset")?.toLongOrNull() ?: http.getHeaderField("Retry-After")?.toLongOrNull()?.let { now / 1000 + it }
                if (code == 403 || code == 429) p.edit().putLong("quiet_until", reset?.let { it * 1000 } ?: (now + 3_600_000)).apply()
                throw Problem(problemFor(code, reset, now))
            }
            val body = http.inputStream.use { String(it.readBytes()) }
            p.edit().putString("release", body).putString("etag", http.getHeaderField("ETag")).apply()
            return body
        } finally {
            http.disconnect()
        }
    }

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 30_000
        setRequestProperty("User-Agent", "ROAM/${BuildConfig.VERSION_NAME} (+https://github.com/$REPO)")
    }

    private suspend fun fetch(c: Context, r: Release): UpdateState = withContext(Dispatchers.IO) {
        flow.value = UpdateState.Downloading(r.version, 0f)
        val target = file(c)
        val dir = target.parentFile ?: throw IOException("no folder")
        dir.mkdirs()
        // Android makes its own copy when installing.
        if (r.apk.size > 0 && dir.usableSpace < r.apk.size * 3) throw Problem("There isn't enough free storage for the update.")
        val want = open(r.sha.url).let { http ->
            try {
                if (http.responseCode != 200) throw Problem("The update couldn't be downloaded. Try again later.")
                hashOf(http.inputStream.use { s -> String(s.readBytes()) }) ?: throw Problem("The update couldn't be checked, so it wasn't downloaded.")
            } finally { http.disconnect() }
        }
        val part = File(dir, "roam.part")
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            val http = open(r.apk.url)
            try {
                if (http.responseCode != 200) throw Problem("The update couldn't be downloaded. Try again later.")
                val total = http.contentLengthLong.takeIf { it > 0 } ?: r.apk.size
                var done = 0L
                var shown = 0f
                http.inputStream.use { input ->
                    part.outputStream().use { out ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            out.write(buffer, 0, n)
                            digest.update(buffer, 0, n)
                            done += n
                            val share = if (total > 0) (done.toFloat() / total).coerceAtMost(1f) else 0f
                            if (share - shown >= 0.01f) { shown = share; flow.value = UpdateState.Downloading(r.version, share) }
                        }
                    }
                }
            } finally { http.disconnect() }
            inspect(c, part, hex(digest.digest()) == want, r.code)?.let { throw Problem(it) }
            target.delete()
            if (!part.renameTo(target)) throw IOException("rename")
        } finally {
            part.delete()
        }
        prefs(c).edit().putLong("ready_code", r.code).putString("ready_notes", r.notes).putString("ready_hash", want).apply()
        notifyReady(c, r)
        readyState(c)
    }

    /** Why this file can't be trusted, or null. */
    @Suppress("DEPRECATION")
    private fun inspect(c: Context, f: File, hashOk: Boolean, code: Long): String? {
        if (!hashOk) return rejectReason(false, null, "", 0, 0, 0, emptySet(), emptySet())
        val pm = c.packageManager
        // The older flag too: some Android versions leave the newer field empty for a file.
        val flags = PackageManager.GET_SIGNATURES or if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else 0
        val it = pm.getPackageArchiveInfo(f.absolutePath, flags)
        val mine = signers(pm.getPackageInfo(c.packageName, flags))
        val itsCode = if (it == null) 0L else if (Build.VERSION.SDK_INT >= 28) it.longVersionCode else it.versionCode.toLong()
        return rejectReason(true, it?.packageName, c.packageName, itsCode, code, installed, it?.let { p -> signers(p) }.orEmpty(), mine)
    }

    @Suppress("DEPRECATION")
    private fun signers(p: PackageInfo): Set<String> {
        val found = (if (Build.VERSION.SDK_INT >= 28) p.signingInfo?.apkContentsSigners else null)?.takeIf { it.isNotEmpty() } ?: p.signatures
        return found.orEmpty().map { s -> hex(MessageDigest.getInstance("SHA-256").digest(s.toByteArray())) }.toSet()
    }

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    /** Null without internet, true when a download costs nothing. */
    private fun network(c: Context): Boolean? {
        val cm = c.getSystemService(ConnectivityManager::class.java) ?: return null
        val n = cm.getNetworkCapabilities(cm.activeNetwork ?: return null) ?: return null
        if (!n.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return null
        return n.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    // Installing

    private fun sosActive(c: Context) = c.getSharedPreferences("guard", Context.MODE_PRIVATE).getBoolean("sos_active", false)

    /** Only ever called from a tap on Install. */
    fun install(context: Context) {
        val c = context.applicationContext
        if (flow.value !is UpdateState.Ready) return
        if (sosActive(c)) {
            flow.value = readyState(c, "An SOS is on. Installing would cut the radio link, so it has to end first.")
            return
        }
        if (!c.packageManager.canRequestPackageInstalls()) {
            // Android may close ROAM while the setting is open, so this is written down.
            prefs(c).edit().putLong("install_after", System.currentTimeMillis()).apply()
            val settings = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${c.packageName}"))
            flow.value = readyState(c, "Allow ROAM to install apps, then come back here.")
            try {
                (screen?.get() ?: context).startActivity(settings.apply { if (screen?.get() == null) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
            } catch (_: Exception) {
                flow.value = readyState(c, "Allow ROAM to install unknown apps in the phone's settings, then try again.")
            }
            return
        }
        prefs(c).edit().remove("install_after").apply()
        val version = readyState(c).version
        flow.value = UpdateState.Installing(version)
        scope.launch {
            try {
                handOver(c)
            } catch (e: Exception) {
                Log.e("ROAM", "Install", e)
                flow.value = if (readyCode(c) == null) UpdateState.Failed(e.message?.takeIf { _ -> e is Problem } ?: "The download is gone. Check for updates again.")
                else readyState(c, "The install couldn't start. Try again.")
            }
        }
    }

    private fun handOver(c: Context) {
        val f = file(c)
        val code = readyCode(c) ?: throw IOException("gone")
        // Checked again: it may have been waiting for days.
        val digest = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { s -> val b = ByteArray(64 * 1024); while (true) { val n = s.read(b); if (n < 0) break; digest.update(b, 0, n) } }
        inspect(c, f, hex(digest.digest()) == prefs(c).getString("ready_hash", null), code)?.let { forget(c); throw Problem(it) }

        val installer = c.packageManager.packageInstaller
        // Left over from tries that never finished.
        installer.mySessions.forEach { s -> try { installer.abandonSession(s.sessionId) } catch (_: Exception) { } }
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(c.packageName)
            setSize(f.length())
            setInstallReason(PackageManager.INSTALL_REASON_USER)
            // Works once ROAM has installed itself before. Otherwise Android asks anyway.
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            f.inputStream().use { input -> session.openWrite("roam.apk", 0, f.length()).use { out -> input.copyTo(out); session.fsync(out) } }
            // An SOS can start while the file is being copied.
            if (sosActive(c)) {
                session.abandon()
                flow.value = readyState(c, "An SOS is on. Installing would cut the radio link, so it has to end first.")
                return
            }
            // Android adds the result to this one, so it has to be changeable. It names its receiver, which newer versions require.
            val answer = PendingIntent.getBroadcast(
                c, id, Intent(c, UpdateReceiver::class.java).setPackage(c.packageName),
                PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0,
            )
            session.commit(answer.intentSender)
        }
    }

    internal fun answered(c: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                question = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java) else intent.getParcelableExtra(Intent.EXTRA_INTENT)
                // Android refuses to open a screen from the background. Then it waits for the user to come back.
                screen?.get()?.let { ask(it) }
            }
            // Usually never seen: a successful install ends this process.
            PackageInstaller.STATUS_SUCCESS -> Unit
            PackageInstaller.STATUS_FAILURE_ABORTED -> flow.value = readyState(c)
            PackageInstaller.STATUS_FAILURE_STORAGE -> flow.value = readyState(c, "There isn't enough free storage to install it.")
            PackageInstaller.STATUS_FAILURE_BLOCKED -> flow.value = readyState(c, "This phone blocked the install.")
            PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> flow.value = readyState(c, "Android says this version doesn't fit this phone.")
            else -> flow.value = readyState(c, "Android couldn't install it. Try again.")
        }
    }

    private fun ask(a: Activity) {
        val i = question ?: return
        question = null
        asked = true
        try { a.startActivity(i) } catch (e: Exception) {
            Log.e("ROAM", "Install question", e)
            flow.value = readyState(a, "Android's install screen couldn't open. Try again.")
        }
    }

    private object Watcher : Application.ActivityLifecycleCallbacks {
        override fun onActivityStarted(activity: Activity) {
            val app = activity.applicationContext
            scope.launch { checkIfDue(app) }
        }
        override fun onActivityResumed(activity: Activity) {
            screen = WeakReference(activity)
            if (question != null) { ask(activity); return }
            // Back on ROAM's own screen, so Android's question was left without a yes.
            if (asked && flow.value is UpdateState.Installing) flow.value = if (readyCode(activity) != null) readyState(activity) else UpdateState.Idle
            asked = false
            val p = prefs(activity)
            val since = p.getLong("install_after", 0)
            if (since == 0L) return
            // Back from "Install unknown apps". The tap on Install still counts for a few minutes.
            p.edit().remove("install_after").apply()
            val fresh = System.currentTimeMillis() - since in 0..5 * 60_000L
            if (!activity.packageManager.canRequestPackageInstalls()) {
                if (flow.value is UpdateState.Ready) flow.value = readyState(activity, "ROAM still isn't allowed to install apps.")
            } else if (fresh && readyCode(activity) != null) {
                if (flow.value !is UpdateState.Ready) flow.value = readyState(activity)
                install(activity)
            }
        }
        override fun onActivityPaused(activity: Activity) { if (screen?.get() === activity) screen = null }
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
        override fun onActivityStopped(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }

    /** Once per version, and not while ROAM is on screen, where the banner says it. */
    private fun notifyReady(c: Context, r: Release) {
        val p = prefs(c)
        if (screen?.get() != null || p.getLong("told", 0) >= r.code) return
        val manager = c.getSystemService(NotificationManager::class.java) ?: return
        if (!manager.areNotificationsEnabled()) return
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "App updates", NotificationManager.IMPORTANCE_LOW))
        val text = r.notes.lineSequence().firstOrNull { it.isNotBlank() } ?: "Open ROAM to install it."
        val note = NotificationCompat.Builder(c, CHANNEL).setColor(0xFF6A4FD8.toInt())
            .setSmallIcon(Notifications.icon(c))
            .setContentTitle("ROAM ${r.version} is ready to install")
            .setContentText(text)
            .setContentIntent(Notifications.open(c, "settings"))
            .setAutoCancel(true)
            .build()
        try {
            manager.notify(NOTE, note)
            p.edit().putLong("told", r.code).apply()
        } catch (e: RuntimeException) {
            Log.e("ROAM", "Update notification", e)
        }
    }
}

class UpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        Updates.checkIfDue(applicationContext)
        return Result.success()
    }
}

/** Android's installer reports back here. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Updates.answered(context.applicationContext, intent)
}
