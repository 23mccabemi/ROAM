package com.michael.roam.engine

import android.Manifest
import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import androidx.core.app.ServiceCompat
import com.michael.roam.RoamApp
import com.michael.roam.model.GROUP
import com.michael.roam.model.LinkState
import com.michael.roam.model.MySos
import com.michael.roam.model.RadioStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** Keeps the app alive in a pocket while there's a crew and a radio, connected or not. */
class RoamService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    /** Location was allowed once, which lasts as long as the service does. */
    private var hasLocation = false
    private var watching = false

    private val engine: RoamApi get() = (application as RoamApp).engine

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            REPLY -> {
                val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(TEXT)?.toString().orEmpty()
                val thread = intent.getLongExtra(THREAD, GROUP)
                if (text.isNotBlank()) engine.send(thread, text)
                // Also ends the spinner on the notification.
                engine.markRead(thread)
            }
            SILENCE -> engine.silenceSos(intent.getLongExtra(NODE, 0))
            NOT_NOW -> engine.answerLight(false)
            OK -> engine.answerCheckIn(true)
            COMING -> engine.respondToSos(intent.getLongExtra(NODE, 0))
        }
        // Null: the system brought the service back after killing the app. The engine decides if it's still wanted.
        val app = application as RoamApp
        engine
        if (!app.wantsService || !goForeground()) {
            if (!running.value) {
                if (app.wantsService && !app.inFront.value) Notifications.notListening(this, true)
                stopSelf(startId)
            }
            return START_NOT_STICKY
        }
        watch()
        return START_STICKY
    }

    /** False when Android won't allow it right now. The app works on in front, and tries again next time it's opened. */
    private fun goForeground(): Boolean {
        val radio = if (mayUseRadio(this)) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
        // From the background only the radio may be used. The location type follows when the app is opened.
        val mayLocate = mayUseLocation(this) && (hasLocation || (application as RoamApp).inFront.value)
        val location = if (mayLocate) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        val notification = notification(engine.radio.value, engine.mySos.value)
        // Location is refused when the app wasn't opened first. The radio link is still worth having.
        for (types in listOf(radio or location, radio).distinct()) {
            if (types == 0) continue
            try {
                ServiceCompat.startForeground(this, NOTIFICATION, notification, types)
                running.value = true
                hasLocation = types and ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION != 0
                Notifications.notListening(this, false)
                return true
            } catch (e: SecurityException) {
                Log.w("ROAM", "Service type refused", e)
            } catch (e: IllegalStateException) {
                Log.w("ROAM", "Service not allowed now", e)
            }
        }
        return running.value
    }

    private fun watch() {
        if (watching) return
        watching = true
        scope.launch {
            combine(engine.radio, engine.mySos) { radio, sos -> radio to sos }
                .distinctUntilChanged { a, b -> text(a.first, a.second) == text(b.first, b.second) }
                .collect { (radio, sos) ->
                    // Updating a foreground notification needs no notification permission.
                    getSystemService(android.app.NotificationManager::class.java).notify(NOTIFICATION, notification(radio, sos))
                }
        }
    }

    private fun notification(radio: RadioStatus, sos: MySos?): Notification {
        val (title, detail) = text(radio, sos)
        return NotificationCompat.Builder(this, Notifications.LINK)
            .setSmallIcon(Notifications.icon(this))
            .setContentTitle(title)
            .setContentText(detail)
            .setContentIntent(Notifications.open(this, "radio"))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    override fun onDestroy() {
        running.value = false
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val REPLY = "com.michael.roam.REPLY"
        const val SILENCE = "com.michael.roam.SILENCE"
        const val NOT_NOW = "com.michael.roam.NOT_NOW"
        const val COMING = "com.michael.roam.COMING"
        const val OK = "com.michael.roam.OK"
        const val THREAD = "thread"
        const val NODE = "node"
        const val TEXT = "text"
        private const val NOTIFICATION = 100

        private val running = MutableStateFlow(false)
        /** True while the service holds the app in the foreground. */
        val isRunning: StateFlow<Boolean> = running

        private fun granted(context: Context, permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

        private fun mayUseRadio(context: Context) = Build.VERSION.SDK_INT < 31 || granted(context, Manifest.permission.BLUETOOTH_CONNECT)
        private fun mayUseLocation(context: Context) = granted(context, Manifest.permission.ACCESS_FINE_LOCATION)

        /** Safe to call at any time. */
        fun sync(context: Context, wanted: Boolean) {
            val intent = Intent(context, RoamService::class.java)
            if (!wanted) {
                context.stopService(intent)
                Notifications.notListening(context, false)
                return
            }
            val inFront = (context.applicationContext as RoamApp).inFront.value
            if (!mayUseRadio(context)) {
                if (!inFront) Notifications.notListening(context, true)
                return
            }
            try {
                // Not startForegroundService: that one crashes the app if Android then refuses the promotion.
                context.startService(intent)
            } catch (e: IllegalStateException) {
                Log.w("ROAM", "Service can't start from the background", e)
                // Before Android 12 this way is always allowed, and so is the promotion that has to follow.
                if (Build.VERSION.SDK_INT < 31) context.startForegroundService(intent)
                else if (!running.value && !inFront) Notifications.notListening(context, true)
            } catch (e: SecurityException) {
                Log.w("ROAM", "Service refused", e)
            }
        }

        private fun text(radio: RadioStatus, sos: MySos?): Pair<String, String> {
            val link = when (radio.state) {
                LinkState.READY -> when {
                    radio.regionNeeded -> "Radio connected, but it needs a region before it can send"
                    !radio.crewChannelActive -> "Radio connected, but not on the group's channel"
                    else -> "Radio connected"
                }
                LinkState.CONNECTING -> "Looking for your radio"
                LinkState.SYNCING -> "Reading your radio"
                LinkState.LOST -> "Radio out of reach. ROAM keeps looking"
                LinkState.BLUETOOTH_OFF -> "Bluetooth is off"
                LinkState.NEEDS_PERMISSION -> "ROAM isn't allowed to use Bluetooth"
                LinkState.NO_RADIO -> "No radio connected"
            }
            if (sos != null) return when {
                sos.timesSent == 0 -> "Your SOS hasn't gone out yet"
                sos.problem != null -> "Your SOS needs attention"
                else -> "Your SOS is on"
            } to (sos.problem ?: link)
            val battery = radio.battery?.takeIf { radio.state == LinkState.READY }?.let { "Battery $it%" }
            return link to listOfNotNull(radio.deviceName, battery).joinToString(", ")
        }
    }
}
