package com.self.toolbox

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutManager
import android.net.Uri
import android.os.Build
import kotlinx.serialization.json.*

/** Old receiver classes are absent from the installed APK, including before the first new launch.
 *  On upgrade, also retire outstanding alarms, notifications and pinned shortcut targets. */
internal fun retireLegacyAlarms(context: Context) {
    val prefs = context.getSharedPreferences("todo-alarms", Context.MODE_PRIVATE)
    if (prefs.getBoolean("workspaceV2Retired", false)) return
    val alarms = context.getSystemService(AlarmManager::class.java)
    fun cancel(code: Int, action: String? = null, data: Uri? = null) {
        val receiver = if (action == null) "focus.FocusReceiver" else "reminder.ReminderReceiver"
        val intent = Intent().setClassName(context.packageName, "com.self.phonetodo.$receiver")
        if (action != null) intent.action = "com.self.phonetodo.ACTION_$action"
        intent.data = data
        PendingIntent.getBroadcast(context, code, intent, PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)?.let {
            alarms.cancel(it)
            it.cancel()
        }
    }
    // A locked launcher or OEM alarm manager may temporarily reject cleanup. Retry on next cold start.
    runCatching {
        context.getSystemService(NotificationManager::class.java).cancelAll()
        if (Build.VERSION.SDK_INT >= 34) {
            alarms.cancelAll()
        } else {
            cancel(6301)
            cancel(9991, "TEST_STRONG_ALERT")
            cancel(9992, "WEEKLY_REPORT")
            cancel(9993, "DAILY")
            val ids = prefs.getStringSet("ids", emptySet()).orEmpty()
            val fromDisk = runCatching {
                val doc = WorkspaceStorage(context.filesDir, context.noBackupFilesDir).legacy()["data.json"]
                (doc as? JsonObject)?.get("todos")?.jsonArray?.mapNotNull { (it as? JsonObject)?.get("id")?.jsonPrimitive?.content }
            }.getOrNull().orEmpty()
            (ids + fromDisk).forEach { id ->
                val code = (id.hashCode() and 0x0FFFFFFF) + 10_000
                cancel(code, "FIRE_REMINDER")
                cancel(code, "FIRE_REMINDER", Uri.parse("toolbox-todo://alarm/${Uri.encode(id)}"))
            }
        }
        val manager = context.getSystemService(ShortcutManager::class.java)
        val ids = manager.dynamicShortcuts.map { it.id }
        if (ids.isNotEmpty()) manager.disableShortcuts(ids)
        manager.removeAllDynamicShortcuts()
        prefs.edit().remove("ids").putBoolean("workspaceV2Retired", true).apply()
    }
}
