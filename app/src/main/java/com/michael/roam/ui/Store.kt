package com.michael.roam.ui

import android.content.Context
import com.michael.roam.model.ThreadId

/** Half-written messages and one-time choices. Written as you type, so a killed app loses nothing. */
/** [practice] keeps what's typed to the pretend group away from the drafts of the user's own. */
class UiStore(context: Context, practice: Boolean = false) {
    private val prefs = context.applicationContext.getSharedPreferences(if (practice) "ui_practice" else "ui", Context.MODE_PRIVATE)

    fun draft(thread: ThreadId): String = prefs.getString("draft:$thread", "") ?: ""

    fun setDraft(thread: ThreadId, text: String) {
        prefs.edit().apply { if (text.isEmpty()) remove("draft:$thread") else putString("draft:$thread", text) }.apply()
    }

    var askedNotifications: Boolean
        get() = prefs.getBoolean("askedNotifications", false)
        set(value) = prefs.edit().putBoolean("askedNotifications", value).apply()

    /** Drafts belong to the group that was left. */
    fun clearDrafts() {
        val edit = prefs.edit()
        prefs.all.keys.filter { it.startsWith("draft:") }.forEach { edit.remove(it) }
        edit.apply()
    }
}
