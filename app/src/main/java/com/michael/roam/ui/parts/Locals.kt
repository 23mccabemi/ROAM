package com.michael.roam.ui.parts

import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import com.michael.roam.ui.clockTime
import kotlinx.coroutines.delay

/** The time ages are measured from. Ticks, so "3 min ago" doesn't go stale on screen. */
val LocalNow = compositionLocalOf { System.currentTimeMillis() }

/** Dialogs are separate windows, so each has to apply the red filter itself. */
val LocalRedNight = staticCompositionLocalOf { false }

/** Practice mode: a pretend group on the same screens. [start] is null where it can't be started. */
class Practice(val on: Boolean = false, val start: (() -> Unit)? = null, val leave: () -> Unit = {})
val LocalPractice = staticCompositionLocalOf { Practice() }

/** Holds endless animations still, because a screenshot test waits for them to finish. */
val LocalStill = staticCompositionLocalOf { false }

@Composable
fun tickingNow(): Long {
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(10_000)
            value = System.currentTimeMillis()
        }
    }
    return now
}

@Composable
fun clock(ms: Long): String = clockTime(ms, DateFormat.is24HourFormat(LocalContext.current))
