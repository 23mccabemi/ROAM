package com.michael.roam.ui.parts

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect

enum class Need(val permissions: List<String>, /** The ones that must be granted. */ val needed: List<String> = permissions) {
    RADIO(
        if (Build.VERSION.SDK_INT >= 31) listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE)
        // Before Android 12, finding Bluetooth devices counts as knowing where you are.
        else listOf(Manifest.permission.ACCESS_FINE_LOCATION),
        // Broadcasting is only for being found up close. The radio works without it.
        needed = if (Build.VERSION.SDK_INT >= 31) listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        else listOf(Manifest.permission.ACCESS_FINE_LOCATION),
    ),
    // Android makes apps ask for both, but only the precise one is any use for finding people.
    LOCATION(listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), needed = listOf(Manifest.permission.ACCESS_FINE_LOCATION)),
    NOTIFICATIONS(if (Build.VERSION.SDK_INT >= 33) listOf("android.permission.POST_NOTIFICATIONS") else emptyList()),
    CAMERA(listOf(Manifest.permission.CAMERA)),
}

fun Context.allowed(need: Need): Boolean {
    return need.needed.all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }
}

fun Context.hasOnlyRoughLocation() = !allowed(Need.LOCATION) &&
    ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

fun Context.activity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

fun Context.openAppSettings() = open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))

/** False when the phone has nothing that can open it. */
fun Context.open(intent: Intent): Boolean = try {
    startActivity(intent)
    true
} catch (_: Exception) {
    false
}

/**
 * [blocked] means Android won't show its prompt again, so the only way left is system settings.
 * [request] does whichever of the two still works.
 */
class Ask(val granted: Boolean, val blocked: Boolean, val request: () -> Unit)

@Composable
fun rememberAsk(need: Need, onChange: (Boolean) -> Unit): Ask {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(context.allowed(need)) }
    var blocked by rememberSaveable { mutableStateOf(false) }
    val changed by rememberUpdatedState(onChange)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = context.allowed(need)
        val activity = context.activity()
        blocked = !granted && activity != null && need.permissions.none { ActivityCompat.shouldShowRequestPermissionRationale(activity, it) }
        changed(granted)
    }
    // Catches a change made in system settings.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val now = context.allowed(need)
        if (now != granted) {
            granted = now
            if (now) blocked = false
            changed(now)
        }
    }
    return Ask(granted, blocked) {
        when {
            granted -> changed(true)
            blocked -> context.openAppSettings()
            else -> launcher.launch(need.permissions.toTypedArray())
        }
    }
}
