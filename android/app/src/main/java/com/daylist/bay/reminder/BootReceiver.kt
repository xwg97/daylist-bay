package com.daylist.bay.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.daylist.bay.DayListApp
import com.daylist.bay.sync.SyncWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? DayListApp ?: return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val tasks = app.database.taskDao().getAllActive()
                val settings = app.prefs.getSettings()
                app.reminders.rescheduleAll(tasks, settings)
                SyncWorker.ensurePeriodic(context, settings.syncIntervalMinutes)
            } finally {
                pending.finish()
            }
        }
    }
}
