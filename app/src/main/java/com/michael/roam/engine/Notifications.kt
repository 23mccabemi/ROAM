package com.michael.roam.engine

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.graphics.drawable.IconCompat
import com.michael.roam.R
import com.michael.roam.model.*

/** Everything that reaches someone while they aren't looking at the app. */
class Notifications(private val context: Context) : Alerts {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val alarm = Alarm(context)
    /** A ringtone and quick pulses, so nobody mistakes it for an SOS. It still plays as an alarm: a silenced phone in a pocket has to be noticed. */
    private val ringer = Alarm(context, longArrayOf(0, 250, 120, 250, 120, 250, 120, 250, 600), listOf(RingtoneManager.TYPE_RINGTONE, RingtoneManager.TYPE_ALARM, RingtoneManager.TYPE_NOTIFICATION))
    private var sosSounding = false
    private var sosShown = emptySet<NodeNum>()

    init {
        val sosSound = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        manager.createNotificationChannels(
            listOf(
                channel(GROUP_CHAT, "Group messages", NotificationManager.IMPORTANCE_HIGH),
                channel(PRIVATE_CHAT, "Private messages", NotificationManager.IMPORTANCE_HIGH),
                channel(WARNINGS, "Warnings on the map", NotificationManager.IMPORTANCE_HIGH),
                channel(SOS, "SOS", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Someone in your group needs help"
                    // The app plays the alarm itself, so it can keep going until someone reacts.
                    setSound(null, sosSound)
                    enableVibration(false)
                    // Only has an effect when the user allows ROAM to override Do Not Disturb.
                    setBypassDnd(true)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                },
                channel(LIGHT, "Light up requests", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Someone close by is trying to find you"
                    setSound(null, sosSound)
                    enableVibration(false)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                },
                channel(MY_SOS, "Your own SOS", NotificationManager.IMPORTANCE_HIGH).apply { setBypassDnd(true) },
                channel(CHECK_IN, "Check-ins", NotificationManager.IMPORTANCE_HIGH),
                channel(APART, "Separation alerts", NotificationManager.IMPORTANCE_DEFAULT),
                channel(BATTERY, "Radio battery", NotificationManager.IMPORTANCE_DEFAULT),
                channel(LINK, "Radio link", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shown while ROAM keeps the radio connected"
                    setShowBadge(false)
                },
            )
        )
    }

    private fun channel(id: String, name: String, importance: Int) = NotificationChannel(id, name, importance)

    @SuppressLint("MissingPermission")
    private fun show(tag: String, notification: Notification) {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        // A phone has a limit on notifications, and some makers throw when it's reached.
        try { manager.notify(tag, ID, notification) } catch (e: RuntimeException) { Log.e("ROAM", "Couldn't notify", e) }
    }

    private fun base(channel: String, target: String) = NotificationCompat.Builder(context, channel).setColor(0xFF6A4FD8.toInt())
        .setSmallIcon(icon(context))
        .setContentIntent(open(context, target))
        .setAutoCancel(true)

    override fun messages(thread: ThreadId, title: String, group: Boolean, unread: List<Message>) {
        val me = Person.Builder().setName("You").setKey("me").build()
        val style = NotificationCompat.MessagingStyle(me).setGroupConversation(group)
        if (group) style.setConversationTitle(title)
        unread.forEach { m ->
            val text = if (m.kind == MessageKind.PLACE) "Marked a place: ${m.text}" else m.text
            style.addMessage(text, m.timeMs, Person.Builder().setName(m.fromName.ifEmpty { title }).setKey(m.from.toString()).build())
        }
        val reply = NotificationCompat.Action.Builder(
            0, "Reply",
            PendingIntent.getService(
                context, thread.toInt(),
                service(RoamService.REPLY).putExtra(RoamService.THREAD, thread),
                // The system fills in the text, so this one has to be changeable.
                PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0,
            ),
        )
            .addRemoteInput(RemoteInput.Builder(RoamService.TEXT).setLabel("Message").build())
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
            .setAllowGeneratedReplies(false)
            .build()
        val last = unread.lastOrNull() ?: return
        show(
            "thread:$thread",
            base(if (group) GROUP_CHAT else PRIVATE_CHAT, "thread:$thread")
                .setStyle(style)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setWhen(last.timeMs).setShowWhen(true)
                .addAction(reply)
                .build()
        )
    }

    override fun clearThread(thread: ThreadId) = manager.cancel("thread:$thread", ID)

    override fun place(place: Place) = show(
        "place:${place.id}",
        base(WARNINGS, "place:${place.id}")
            .setContentTitle("Warning: ${place.name}")
            .setContentText("${place.byName} marked it on the map")
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setWhen(place.timeMs).setShowWhen(true)
            .build()
    )

    override fun clearPlace(id: Long) = manager.cancel("place:$id", ID)

    override fun sos(open: List<CrewSos>, alarm: Boolean) {
        val nodes = open.mapTo(HashSet()) { it.node }
        (sosShown - nodes).forEach { manager.cancel("sos:$it", ID) }
        sosShown = nodes
        open.forEach { s ->
            val where = if (s.fix == null) "Their location isn't known yet." else "Open ROAM to see where they are."
            val target = open(context, "sos:${s.node}")
            val b = base(SOS, "sos:${s.node}")
                .setContentTitle("SOS from ${s.name}")
                .setContentText(where)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setColor(0xFFB3261E.toInt())
                .setOngoing(true).setAutoCancel(false)
                .setOnlyAlertOnce(s.silenced)
                .setWhen(s.startedMs).setShowWhen(true)
            if (!s.silenced) {
                b.setFullScreenIntent(target, true)
                // Swiping it away has to stop the noise too.
                b.setDeleteIntent(sosAction(RoamService.SILENCE, s.node))
                b.addAction(0, "Silence", sosAction(RoamService.SILENCE, s.node))
            }
            if (!s.iAmComing) b.addAction(0, "I'm on my way", sosAction(RoamService.COMING, s.node))
            show("sos:${s.node}", b.build())
        }
        main.post {
            sosSounding = alarm
            if (alarm) ringer.sound(false)
            this.alarm.sound(alarm)
        }
    }

    private fun sosAction(action: String, node: NodeNum) = PendingIntent.getService(
        context, node.toInt(), service(action).putExtra(RoamService.NODE, node), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    override fun light(request: LightRequest?, ring: Boolean) {
        main.post { ringer.sound(ring && !sosSounding) }
        if (request == null) return manager.cancel("light", ID)
        val target = open(context, "light")
        val no = PendingIntent.getService(context, 0, service(RoamService.NOT_NOW), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val b = base(LIGHT, "light")
            .setContentTitle("${request.name} is looking for you")
            .setContentText("Light up your phone and hold it high")
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true).setAutoCancel(false)
            .setOnlyAlertOnce(!ring)
            .setWhen(request.startedMs).setShowWhen(true)
            .setDeleteIntent(no)
            .addAction(0, "Light up", open(context, "lightYes"))
            .addAction(0, "Not now", no)
        // Opens over the lock screen, so there's nothing to unlock.
        if (ring) b.setFullScreenIntent(target, true)
        show("light", b.build())
    }

    override fun mySosStuck(reason: String?) {
        if (reason == null) return manager.cancel("mySos", ID)
        show(
            "mySos",
            base(MY_SOS, "radio")
                .setContentTitle("Your SOS isn't going out")
                .setContentText("$reason ROAM keeps trying. If you have phone signal, call for help.")
                .setStyle(NotificationCompat.BigTextStyle().bigText("$reason ROAM keeps trying. If you have phone signal, call for help."))
                .setCategory(NotificationCompat.CATEGORY_ERROR)
                .setOngoing(true).setAutoCancel(false)
                .build()
        )
        main.post { alarm.buzz() }
    }

    override fun mySosStopped(stopped: Boolean) {
        if (!stopped) return manager.cancel("mySosStopped", ID)
        val text = "ROAM has stopped repeating it. If you still need help, open ROAM, end it and start a new one."
        show(
            "mySosStopped",
            base(MY_SOS, "mySos")
                .setContentTitle("Your SOS is no longer being sent")
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setCategory(NotificationCompat.CATEGORY_ERROR)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .build()
        )
        main.post { alarm.buzz() }
    }

    override fun lowRadioBattery(percent: Int?) {
        if (percent == null) return manager.cancel("battery", ID)
        show(
            "battery",
            base(BATTERY, "radio")
                .setContentTitle("Radio battery at $percent%")
                .setContentText("When it runs out, your group can't reach you.")
                .build()
        )
    }

    override fun checkIn(open: CheckIn?) {
        if (open == null) return manager.cancel("checkIn", ID)
        show(
            "checkIn",
            base(CHECK_IN, "checkIn")
                .setContentTitle("${open.byName} asks if you're OK")
                .setContentText("Tap to answer")
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setWhen(open.askedMs).setShowWhen(true)
                .addAction(0, "I'm OK", PendingIntent.getService(context, 0, service(RoamService.OK), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
                .build()
        )
    }

    override fun note(key: String, title: String?, text: String, target: String) {
        if (title == null) return manager.cancel(key, ID)
        show(
            key,
            base(if (key.startsWith("hand")) CHECK_IN else APART, target)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .build()
        )
    }

    override fun clearAll() {
        manager.activeNotifications.filter { it.tag != null && it.tag != "battery" }.forEach { manager.cancel(it.tag, it.id) }
        sosShown = emptySet()
        main.post { sosSounding = false; alarm.sound(false); ringer.sound(false) }
    }

    private fun service(action: String) = Intent(context, RoamService::class.java).setAction(action)

    companion object {
        const val GROUP_CHAT = "group"
        const val PRIVATE_CHAT = "private"
        const val WARNINGS = "warnings"
        const val SOS = "sos"
        const val MY_SOS = "my_sos"
        const val LIGHT = "light"
        const val CHECK_IN = "check_in"
        const val APART = "apart"
        const val BATTERY = "battery"
        const val LINK = "link"
        const val OPEN = "open"
        private const val ID = 1

        private var icon: IconCompat? = null

        private const val NOT_LISTENING = "not_listening"

        /** Android kept the background service from starting, so nothing can be received until ROAM is opened. */
        fun notListening(context: Context, show: Boolean) {
            val manager = context.getSystemService(NotificationManager::class.java)
            if (!show) return manager.cancel(NOT_LISTENING, ID)
            if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
            manager.notify(
                NOT_LISTENING, ID,
                NotificationCompat.Builder(context, LINK).setColor(0xFF6A4FD8.toInt())
                    .setSmallIcon(icon(context))
                    .setContentTitle("ROAM isn't listening")
                    .setContentText("Open ROAM to connect to your radio again.")
                    .setContentIntent(open(context, "radio"))
                    .setAutoCancel(true)
                    .build()
            )
        }

        /** The launcher's white mark, without the wide margin that launcher icons need. */
        @Synchronized
        fun icon(context: Context): IconCompat = icon ?: run {
            val full = BitmapFactory.decodeResource(context.resources, R.mipmap.ic_launcher_foreground)
            val margin = full.width / 5
            val size = full.width - 2 * margin
            IconCompat.createWithBitmap(Bitmap.createBitmap(full, margin, margin, size, size)).also { icon = it }
        }

        /** Opens the app at [target], e.g. "thread:5" or "radio". */
        fun open(context: Context, target: String): PendingIntent {
            val intent = Intent(Intent.ACTION_MAIN)
                .setClassName(context, "com.michael.roam.MainActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(OPEN, target)
            return PendingIntent.getActivity(context, target.hashCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
    }
}

/** Sound and vibration that don't stop by themselves. Main thread only. */
private class Alarm(
    private val context: Context,
    private val pattern: LongArray = longArrayOf(0, 600, 300, 600, 300, 600, 1200),
    private val sounds: List<Int> = listOf(RingtoneManager.TYPE_ALARM, RingtoneManager.TYPE_RINGTONE, RingtoneManager.TYPE_NOTIFICATION),
) {
    private var player: MediaPlayer? = null
    /** For phones with no alarm, ringtone or notification sound set. */
    private var tone: ToneGenerator? = null
    private var on = false
    private val usage = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()

    @Suppress("DEPRECATION")
    private val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator

    fun sound(want: Boolean) {
        if (want == on) return
        on = want
        if (want) {
            vibrate(pattern, repeat = 0)
            player = play()
            if (player == null) tone = try {
                ToneGenerator(AudioManager.STREAM_ALARM, ToneGenerator.MAX_VOLUME).apply { startTone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK) }
            } catch (e: RuntimeException) {
                Log.w("ROAM", "No tone either", e)
                null
            }
        } else {
            vibrator?.cancel()
            player?.run { try { stop() } catch (e: IllegalStateException) { Log.w("ROAM", e) }; release() }
            player = null
            tone?.run { stopTone(); release() }
            tone = null
        }
    }

    fun buzz() { if (!on) vibrate(longArrayOf(0, 400, 200, 400, 200, 400), repeat = -1) }

    // The alarm usage is what lets this through Do Not Disturb and from the background.
    @Suppress("DEPRECATION")
    private fun vibrate(pattern: LongArray, repeat: Int) { vibrator?.vibrate(VibrationEffect.createWaveform(pattern, repeat), usage) }

    private fun play(): MediaPlayer? {
        for (type in sounds) {
            val sound = RingtoneManager.getDefaultUri(type) ?: continue
            val p = MediaPlayer()
            try {
                p.setAudioAttributes(usage)
                p.setDataSource(context, sound)
                p.isLooping = true
                p.prepare()
                p.start()
                return p
            } catch (e: Exception) {
                p.release()
                Log.w("ROAM", "Couldn't play the alarm sound", e)
            }
        }
        return null
    }
}
