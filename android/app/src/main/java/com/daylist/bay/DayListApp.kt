package com.daylist.bay

import android.app.Application
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import com.daylist.bay.widget.DayListWidgetReceiver
import com.daylist.bay.data.local.DayListDatabase
import com.daylist.bay.data.prefs.PreferencesRepository
import com.daylist.bay.data.repo.TaskRepository
import com.daylist.bay.reminder.ReminderScheduler
import com.daylist.bay.sync.SyncWorker
import com.daylist.bay.widget.DayListWidget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class DayListApp : Application() {
    val database: DayListDatabase by lazy { DayListDatabase.get(this) }
    val prefs: PreferencesRepository by lazy { PreferencesRepository(this) }
    val reminders: ReminderScheduler by lazy { ReminderScheduler(this) }

    val repository: TaskRepository by lazy {
        TaskRepository(
            dao = database.taskDao(),
            prefs = prefs,
            reminders = reminders,
            onTasksChanged = { DayListWidget.refreshAll(this) }
        )
    }

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var screenActive = false

    fun setScreenActive(value: Boolean) {
        screenActive = value
        updateRealtimeDemand()
    }

    fun updateRealtimeDemand(widgetPresent: Boolean = hasWidget()) {
        if (screenActive || widgetPresent) repository.startRealtime()
        else repository.stopRealtime()
    }

    private fun hasWidget() = AppWidgetManager.getInstance(this)
        .getAppWidgetIds(ComponentName(this, DayListWidgetReceiver::class.java)).isNotEmpty()

    override fun onCreate() {
        super.onCreate()
        if (hasWidget()) updateRealtimeDemand(true)
        reminders.ensureChannels()
        appScope.launch {
            val settings = prefs.getSettings()
            SyncWorker.ensurePeriodic(this@DayListApp, settings.syncIntervalMinutes)
            reminders.rescheduleAll(database.taskDao().getAllActive(), settings)
        }
    }
}
