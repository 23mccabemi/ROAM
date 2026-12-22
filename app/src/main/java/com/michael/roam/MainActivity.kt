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
import androidx.lifecycle.lifecycleScope
import com.michael.roam.engine.RoamApi
import com.michael.roam.ui.RealSlots
import com.michael.roam.ui.RoamRoot
import com.michael.roam.ui.unanswered
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var link by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val engine: RoamApi = (application as RoamApp).engine
        // Before the first frame, or the lock screen would cover an incoming SOS.
        overLockScreen(engine.crewSos.value.unanswered() != null || engine.lightRequest.value != null)
        lifecycleScope.launch {
            combine(engine.crewSos, engine.lightRequest) { sos, light -> sos.unanswered() != null || light != null }.distinctUntilChanged().collect { overLockScreen(it) }
        }
        enableEdgeToEdge()
        // Restored state already includes what the intent opened the first time.
        if (savedInstanceState == null) read(intent)
        setContent {
            RoamRoot(engine, RealSlots, link, onLinkHandled = { link = null }, onDarkBars = ::bars)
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
        // Both light up targets only show what the engine already knows, so there's no screen to open.
        when (val open = intent.getStringExtra("open")) {
            null, "light" -> Unit
            "lightYes" -> (application as RoamApp).engine.answerLight(true)
            else -> link = open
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
