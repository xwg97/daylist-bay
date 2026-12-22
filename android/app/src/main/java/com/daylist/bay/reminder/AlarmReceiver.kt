package com.daylist.bay.reminder

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.daylist.bay.DayListApp
import com.daylist.bay.MainActivity
import com.daylist.bay.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? DayListApp ?: return
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                when (intent.action) {
                    ACTION_FIRE -> handleFire(context, app, intent)
                    ACTION_SNOOZE -> handleSnooze(context, app, intent)
                    ACTION_COMPLETE -> handleComplete(context, app, intent)
                    ACTION_DISMISS -> handleDismiss(context, intent)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private suspend fun handleFire(context: Context, app: DayListApp, intent: Intent) {
        val uid = intent.getStringExtra(ReminderScheduler.EXTRA_UID) ?: return
        val isSnooze = intent.getBooleanExtra(ReminderScheduler.EXTRA_IS_SNOOZE, false)
        val task = app.database.taskDao().getByUid(uid)
        if (task == null || task.isCompleted) return

        val dueMillis = task.dueEpochMillis
            ?: intent.getLongExtra(ReminderScheduler.EXTRA_DUE_MILLIS, 0L)
        if (dueMillis <= 0L) return

        val settings = app.prefs.getSettings()
        app.reminders.ensureChannels()
        if (!isSnooze) {
            app.reminders.markSeen(uid, dueMillis)
        }

        val notifId = ReminderScheduler.requestCodeFor(uid, isSnooze)
        val channelId = if (settings.soundEnabled) {
            ReminderScheduler.CHANNEL_SOUND
        } else {
            ReminderScheduler.CHANNEL_SILENT
        }

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_TASK_UID, uid)
        }
        val openPi = PendingIntent.getActivity(
            context,
            notifId,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val snoozeIntent = Intent(context, AlarmReceiver::class.java).apply {
            action = ACTION_SNOOZE
            putExtra(ReminderScheduler.EXTRA_UID, uid)
            putExtra(ReminderScheduler.EXTRA_TITLE, task.summary)
            putExtra(ReminderScheduler.EXTRA_DUE_MILLIS, dueMillis)
            putExtra(ReminderScheduler.EXTRA_NOTIF_ID, notifId)
        }
        val snoozePi = PendingIntent.getBroadcast(
            context,
            notifId + 1,
            snoozeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val completeIntent = Intent(context, AlarmReceiver::class.java).apply {
            action = ACTION_COMPLETE
            putExtra(ReminderScheduler.EXTRA_UID, uid)
            putExtra(ReminderScheduler.EXTRA_NOTIF_ID, notifId)
        }
        val completePi = PendingIntent.getBroadcast(
            context,
            notifId + 2,
            completeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val dismissIntent = Intent(context, AlarmReceiver::class.java).apply {
            action = ACTION_DISMISS
            putExtra(ReminderScheduler.EXTRA_NOTIF_ID, notifId)
        }
        val dismissPi = PendingIntent.getBroadcast(
            context,
            notifId + 3,
            dismissIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val dueText = "到期时间  ${ReminderScheduler.formatDueLabel(dueMillis)}"
        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(task.summary)
            .setContentText(dueText)
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText(
                        if (task.description.isNotBlank()) {
                            "$dueText\n${task.description.take(180)}"
                        } else {
                            dueText
                        }
                    )
            )
            .setColor(0xFF146C80.toInt())
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setContentIntent(openPi)
            .addAction(0, "完成", completePi)
            .addAction(0, "${settings.snoozeMinutes} 分钟后", snoozePi)
            .addAction(0, "知道了", dismissPi)
            .build()

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(notifId, notification)
    }

    private suspend fun handleSnooze(context: Context, app: DayListApp, intent: Intent) {
        val uid = intent.getStringExtra(ReminderScheduler.EXTRA_UID) ?: return
        val title = intent.getStringExtra(ReminderScheduler.EXTRA_TITLE) ?: "待办提醒"
        val dueMillis = intent.getLongExtra(ReminderScheduler.EXTRA_DUE_MILLIS, System.currentTimeMillis())
        val notifId = intent.getIntExtra(ReminderScheduler.EXTRA_NOTIF_ID, 0)
        val settings = app.prefs.getSettings()

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (notifId != 0) nm.cancel(notifId)

        app.reminders.scheduleSnooze(uid, title, dueMillis, settings.snoozeMinutes)
    }

    private suspend fun handleComplete(context: Context, app: DayListApp, intent: Intent) {
        val uid = intent.getStringExtra(ReminderScheduler.EXTRA_UID) ?: return
        val notifId = intent.getIntExtra(ReminderScheduler.EXTRA_NOTIF_ID, 0)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (notifId != 0) nm.cancel(notifId)

        app.repository.completeTaskFromBackground(uid)
    }

    private fun handleDismiss(context: Context, intent: Intent) {
        val notifId = intent.getIntExtra(ReminderScheduler.EXTRA_NOTIF_ID, 0)
        if (notifId != 0) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(notifId)
        }
    }

    companion object {
        const val ACTION_FIRE = "com.daylist.bay.ACTION_ALARM_FIRE"
        const val ACTION_SNOOZE = "com.daylist.bay.ACTION_ALARM_SNOOZE"
        const val ACTION_COMPLETE = "com.daylist.bay.ACTION_ALARM_COMPLETE"
        const val ACTION_DISMISS = "com.daylist.bay.ACTION_ALARM_DISMISS"
    }
}
