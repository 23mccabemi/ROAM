package com.michael.roam

import android.content.Intent
import android.content.res.Resources
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.michael.roam.engine.RoamApi
import com.michael.roam.ui.RealSlots
import com.michael.roam.ui.RoamRoot
import com.michael.roam.ui.parts.Practice
import com.michael.roam.ui.unanswered
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var link by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as RoamApp
        val engine: RoamApi = app.engine
        // Before the first frame, or the lock screen would cover an incoming SOS.
        overLockScreen(engine.crewSos.value.unanswered() != null || engine.lightRequest.value != null)
        lifecycleScope.launch {
            combine(engine.crewSos, engine.lightRequest) { sos, light -> sos.unanswered() != null || light != null }.distinctUntilChanged().collect { overLockScreen(it) }
        }
        // An SOS always wins over practice, and so does someone looking for me.
        lifecycleScope.launch { engine.crewSos.collect { if (it.unanswered() != null) app.leavePractice() } }
        lifecycleScope.launch { engine.lightRequest.collect { if (it != null) app.leavePractice() } }
        enableEdgeToEdge()
        // Restored state already includes what the intent opened the first time.
        if (savedInstanceState == null) read(intent)
        setContent {
            val pretend by app.practice.collectAsStateWithLifecycle()
            RoamRoot(
                pretend ?: engine, RealSlots, link, onLinkHandled = { link = null }, onDarkBars = ::bars,
                practice = Practice(pretend != null, start = if (pretend == null) app::startPractice else null, leave = app::leavePractice),
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        read(intent)
    }

    private fun read(intent: Intent?) {
        // Coming back from the recent apps list repeats the old intent.
        if (intent == null || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val app = application as RoamApp
        // A notification is about the user's own group.
        when (val open = intent.getStringExtra("open") ?: return) {
            // These two only show what the engine already knows, so there's no screen to open.
            "light" -> app.leavePractice()
            "lightYes" -> { app.leavePractice(); app.engine.answerLight(true) }
            else -> { app.leavePractice(); link = open }
        }
    }

    private fun bars(status: Boolean, navigation: Boolean) {
        fun style(dark: Boolean) = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { _: Resources -> dark }
        enableEdgeToEdge(style(status), style(navigation))
    }

    /** Only while an SOS is unanswered or someone asks this phone to light up: the rest of the app stays behind the phone's lock. */
    @Suppress("DEPRECATION")
    private fun overLockScreen(on: Boolean) {
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(on)
            setTurnScreenOn(on)
        } else {
            val flags = WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            if (on) window.addFlags(flags) else window.clearFlags(flags)
        }
    }
}
