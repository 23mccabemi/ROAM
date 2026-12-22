package com.michael.roam.ui.screens

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import android.view.WindowManager
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FlashlightOn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.michael.roam.model.*
import com.michael.roam.ui.*
import com.michael.roam.ui.parts.*
import com.michael.roam.ui.theme.RoamTheme
import com.michael.roam.ui.theme.colorWord
import com.michael.roam.ui.theme.memberColor
import kotlinx.coroutines.delay

/** Someone close by can't spot me. Covers everything, also the lock screen, until it's answered. */
@Composable
fun LightRequestScreen(request: LightRequest, myColor: Int, onAnswer: (Boolean) -> Unit) {
    RoamTheme(if (LocalRedNight.current) ThemeChoice.RED else ThemeChoice.DARK) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Gutter, vertical = 56.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Avatar(request.name, request.color, 116.dp)
                    Text(
                        "${request.name} is looking for you", style = MaterialTheme.typography.headlineLarge, textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 28.dp).semantics { heading(); liveRegion = LiveRegionMode.Assertive },
                    )
                    Text(
                        "Your phone will blink ${colorWord(myColor)}. Hold it up high so they can spot you.", style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 12.dp),
                    )
                }
                Column(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    MainButton("Light up", Modifier.heightIn(min = 64.dp)) { onAnswer(true) }
                    QuietButton("Not now") { onAnswer(false) }
                }
            }
        }
    }
}

/**
 * My phone as a beacon: my color, full brightness, and the flashlight. One blink a second, well under the three
 * flashes a second that can bring on a seizure.
 */
@Composable
fun LitScreen(finder: String, myName: String, myColor: Int, onDone: () -> Unit) {
    val still = LocalStill.current
    var white by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    if (!still) LaunchedEffect(owner) {
        val torch = Torch(context)
        // Off whenever the screen is: a flashlight left on in a bag gets hot.
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            try {
                while (true) {
                    white = false; torch.set(false); delay(600)
                    white = true; torch.set(true); delay(400)
                }
            } finally {
                torch.set(false)
            }
        }
    }
    DisposableEffect(context) {
        val window = context.activity()?.window
        fun light(value: Float) { window?.let { it.attributes = it.attributes.apply { screenBrightness = value } } }
        light(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL)
        onDispose { light(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE) }
    }
    val color = memberColor(myColor)
    Column(Modifier.fillMaxSize().background(if (white) Color.White else color).statusBarsPadding().navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text(initials(myName), color = if (white) color else Color.White, fontSize = 150.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
        // A fixed dark card: it has to be readable on both halves of a blink.
        Surface(shape = MaterialTheme.shapes.large, color = Color(0xFF151517), contentColor = Color.White, modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Hold your phone up high", style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center, modifier = Modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite })
                Text("$finder is looking for it", style = MaterialTheme.typography.bodyLarge, color = Color(0xFFB9B9C0), textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp, bottom = 16.dp))
                MainButton("Stop blinking", onClick = onDone)
            }
        }
    }
}

/** The back camera's light. Does nothing on phones without one, or while another app uses the camera. */
private class Torch(context: Context) {
    private val cameras = context.getSystemService(CameraManager::class.java)
    private val id = try {
        cameras?.cameraIdList?.firstOrNull {
            val c = cameras.getCameraCharacteristics(it)
            c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true && c.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        }
    } catch (e: Exception) {
        null
    }

    fun set(on: Boolean) {
        try { id?.let { cameras?.setTorchMode(it, on) } } catch (e: Exception) { Log.w("ROAM", "No flashlight", e) }
    }
}

/** Takes the arrow's place once GPS can't tell the direction any more: a ring that fills as their phone's signal grows. */
@Composable
fun CloseBlock(name: String, color: Int, close: CloseBy?) {
    val c = MaterialTheme.colorScheme
    val strength = close?.strength
    val shown by animateFloatAsState(strength ?: 0f, tween(400), label = "strength")
    if (strength != null) Pulse(strength)
    Column(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(220.dp), contentAlignment = Alignment.Center) {
            val fill = memberColor(color)
            Canvas(Modifier.fillMaxSize()) {
                val r = size.minDimension / 2
                val line = 2.dp.toPx()
                for (i in 1..3) drawCircle(c.outlineVariant, r * (0.4f + 0.2f * i) - line, style = Stroke(line))
                if (strength != null) drawCircle(fill.copy(alpha = 0.35f), r * (0.4f + 0.6f * shown))
            }
            Avatar(name, color, 80.dp)
        }
        Spacer(Modifier.height(20.dp))
        val (title, detail) = closeWords(close)
        Column(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, style = MaterialTheme.typography.headlineLarge, color = c.onSurface, textAlign = TextAlign.Center)
            Text(detail, style = MaterialTheme.typography.bodyLarge, color = c.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

/** Never feet or meters: a crowd weakens the signal as much as distance does. */
fun closeWords(close: CloseBy?): Pair<String, String> {
    val s = close?.strength ?: return "Close by" to if (close?.listening == true) "Listening for their phone" else "Look around"
    return when {
        s > 0.85f -> "Right here" to "Look around you"
        close.trend == Trend.WARMER -> "Getting warmer" to "Keep going this way"
        close.trend == Trend.COLDER -> "Getting colder" to "Try another way"
        s > 0.5f -> "Very close" to "Turn slowly. The ring grows when you face them."
        else -> "Close by" to "Walk a few steps and watch the ring"
    }
}

/** The arrow stays while GPS is still the better guide. */
fun useCloseBlock(where: Where?, close: CloseBy?) = (close?.strength ?: 0f) >= 0.35f || where?.close == true || (where == null && close?.strength != null)

/** Taps faster as the signal grows, so nobody has to look at the phone while walking. */
@Composable
private fun Pulse(strength: Float) {
    if (LocalStill.current) return
    val now by rememberUpdatedState(strength)
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) {
        @Suppress("DEPRECATION")
        val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return@LaunchedEffect
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                vibrator.vibrate(VibrationEffect.createOneShot(35, VibrationEffect.DEFAULT_AMPLITUDE))
                delay((1600 - 1350 * now).toLong())
            }
        }
    }
}

/** Asking them to light up, and how that's going. */
@Composable
fun LightCard(name: String, color: Int, state: LightState?, canAsk: Boolean, onAsk: () -> Unit, onStop: () -> Unit) {
    val c = MaterialTheme.colorScheme
    CardGroup {
        Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            val words = when (state) {
                null -> "Can't spot them?" to "Their phone rings loudly, then blinks when they hold it up."
                LightState.ASKED -> "Waiting for $name" to "It rings once the request reaches their phone. Listen for it."
                LightState.LIT -> "Look up for a blinking ${colorWord(color)} phone" to null
                LightState.DECLINED -> "$name can't right now" to null
                LightState.NO_ANSWER -> "No answer yet" to "They may not have noticed it."
                LightState.UNREACHED -> "Couldn't reach $name" to "Their radio may be off or out of range."
            }
            if (state == LightState.LIT) Box(Modifier.padding(bottom = 12.dp).size(44.dp).clip(CircleShape).background(memberColor(color)), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.FlashlightOn, contentDescription = null, tint = Color.White)
            }
            Text(words.first, style = MaterialTheme.typography.titleMedium, color = c.onSurface, textAlign = TextAlign.Center, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            words.second?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 2.dp)) }
            Spacer(Modifier.height(14.dp))
            when (state) {
                LightState.ASKED -> QuietButton("Cancel", onClick = onStop)
                LightState.LIT -> MainButton("Found them", onClick = onStop)
                else -> MainButton(if (state == null) "Light up their phone" else "Ask again", enabled = canAsk, onClick = onAsk)
            }
        }
    }
}
