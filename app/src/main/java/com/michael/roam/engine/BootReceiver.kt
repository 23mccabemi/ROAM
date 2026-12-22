package com.michael.roam.engine

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.michael.roam.RoamApp

/** Picks the radio up again after the phone restarts or ROAM is updated, without anyone opening the app. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val app = context.applicationContext as RoamApp
        // Building the engine reads what was saved, which decides whether the service is wanted.
        app.engine
        if (app.wantsService && !RoamService.isRunning.value) RoamService.sync(app, true)
    }
}
