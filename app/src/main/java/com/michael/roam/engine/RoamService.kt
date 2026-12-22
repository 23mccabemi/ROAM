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
import android.os.PowerManager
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
    private var awake: PowerManager.WakeLock? = null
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
            COMING -> engine.respondToSos(intent.getLongExtra(NODE, 0))
        }
        // Null: the system brought the service back after killing the app. The engine decides if it's still wanted.
        val app = application as RoamApp
        engine
        if (!app.wantsService || !goForeground()) {
            if (!running.value) stopSelf(startId)
            return START_NOT_STICKY
        }
        watch()
        return START_STICKY
    }

    /** False when Android won't allow it right now. The app works on in front, and tries again next time it's opened. */
    private fun goForeground(): Boolean {
        val radio = if (mayUseRadio(this)) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
        val location = if (mayUseLocation(this)) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        val notification = notification(engine.radio.value, engine.mySos.value)
        // Location is refused when the app wasn't opened first. The radio link is still worth having.
        for (types in listOf(radio or location, radio).distinct()) {
            if (types == 0) continue
            try {
                ServiceCompat.startForeground(this, NOTIFICATION, notification, types)
                running.value = true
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
                .distinctUntilChanged { a, b -> text(a.first, a.second) == text(b.first, b.second) && (a.second == null) == (b.second == null) }
                .collect { (radio, sos) ->
                    keepAwake(sos != null)
                    // Updating a foreground notification needs no notification permission.
                    getSystemService(android.app.NotificationManager::class.java).notify(NOTIFICATION, notification(radio, sos))
                }
        }
    }

    /** Timers stop when the phone sleeps, and an SOS has to be repeated on time. */
    private fun keepAwake(on: Boolean) {
        if (on && awake == null) {
            awake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "roam:sos").apply {
                setReferenceCounted(false)
                acquire(3 * HOUR)
            }
        } else if (!on) {
            awake?.let { if (it.isHeld) it.release() }
            awake = null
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
        keepAwake(false)
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val REPLY = "com.michael.roam.REPLY"
        const val SILENCE = "com.michael.roam.SILENCE"
        const val COMING = "com.michael.roam.COMING"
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
            if (!wanted) { context.stopService(intent); return }
            if (!mayUseRadio(context)) return
            try {
                // Not startForegroundService: that one crashes the app if Android then refuses the promotion.
                context.startService(intent)
            } catch (e: IllegalStateException) {
                Log.w("ROAM", "Service can't start from the background", e)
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
            if (sos != null) return (if (sos.timesSent == 0) "Your SOS hasn't gone out yet" else "Your SOS is on") to link
            val battery = radio.battery?.takeIf { radio.state == LinkState.READY }?.let { "Battery $it%" }
            return link to listOfNotNull(radio.deviceName, battery).joinToString(", ")
        }
    }
}
