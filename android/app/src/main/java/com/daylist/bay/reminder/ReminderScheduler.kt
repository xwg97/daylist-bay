package com.daylist.bay.reminder

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import com.daylist.bay.MainActivity
import com.daylist.bay.data.local.TaskEntity
import com.daylist.bay.data.prefs.UserSettings
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class ReminderScheduler(private val context: Context) {
    private val appContext = context.applicationContext
    private val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun ensureChannels() {
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val audioAttr = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        val soundChannel = NotificationChannel(
            CHANNEL_SOUND,
            "任务提醒（响铃）",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "到点或提前弹出日笺定时任务提醒"
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 260, 140, 260)
            setSound(soundUri, audioAttr)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setBypassDnd(false)
        }

        val silentChannel = NotificationChannel(
            CHANNEL_SILENT,
            "任务提醒（静音）",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "关闭提醒声音时仍显示横幅与锁屏通知"
            enableVibration(false)
            setSound(null, null)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        nm.createNotificationChannel(soundChannel)
        nm.createNotificationChannel(silentChannel)
    }

    fun canScheduleExact(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            alarmManager.canScheduleExactAlarms()
        } else {
            true
        }
    }

    fun markSeen(uid: String, dueEpochMillis: Long) {
        val seen = prefs.getStringSet(KEY_SEEN, emptySet())?.toMutableSet() ?: mutableSetOf()
        seen.add(seenKey(uid, dueEpochMillis))
        // Keep set bounded
        if (seen.size > 400) {
            val trimmed = seen.toList().takeLast(200).toSet()
            prefs.edit().putStringSet(KEY_SEEN, trimmed).apply()
        } else {
            prefs.edit().putStringSet(KEY_SEEN, seen).apply()
        }
    }

    fun clearSeenForTask(uid: String) {
        val seen = prefs.getStringSet(KEY_SEEN, emptySet())?.toMutableSet() ?: return
        if (seen.removeAll { it.startsWith("$uid|") }) {
            prefs.edit().putStringSet(KEY_SEEN, seen).apply()
        }
    }

    fun rescheduleAll(tasks: List<TaskEntity>, settings: UserSettings) {
        ensureChannels()

        // Cancel previously registered task alarms
        val previousCodes = prefs.getStringSet(KEY_ACTIVE_CODES, emptySet()).orEmpty()
        for (codeStr in previousCodes) {
            val code = codeStr.toIntOrNull() ?: continue
            val pi = PendingIntent.getBroadcast(
                appContext,
                code,
                Intent(appContext, AlarmReceiver::class.java).apply { action = AlarmReceiver.ACTION_FIRE },
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            )
            if (pi != null) {
                alarmManager.cancel(pi)
                pi.cancel()
            }
        }

        val nowMillis = System.currentTimeMillis()
        val seen = prefs.getStringSet(KEY_SEEN, emptySet()).orEmpty()
        val activeCodes = mutableSetOf<String>()

        for (task in tasks) {
            if (task.isCompleted) continue
            val dueMillis = task.dueEpochMillis ?: continue
            if (task.dueIsDateOnly) continue
            val leadMinutes = task.effectiveLeadMinutes(settings.defaultLeadMinutes) ?: continue

            val triggerMillis = dueMillis - leadMinutes * 60_000L
            val key = seenKey(task.uid, dueMillis)
            if (key in seen) continue

            // Mirror Bay.py grace window: fire if future, or if due was within the last 10 minutes
            val graceDeadline = dueMillis + 10 * 60_000L
            if (nowMillis >= graceDeadline) continue

            val scheduleAt = if (triggerMillis <= nowMillis) nowMillis + 1500L else triggerMillis
            val reqCode = requestCodeFor(task.uid, isSnooze = false)
            scheduleAlarmInternal(
                requestCode = reqCode,
                triggerAtMillis = scheduleAt,
                uid = task.uid,
                title = task.summary,
                dueMillis = dueMillis,
                isSnooze = false
            )
            activeCodes.add(reqCode.toString())
        }

        prefs.edit().putStringSet(KEY_ACTIVE_CODES, activeCodes).apply()
    }

    fun scheduleSnooze(uid: String, title: String, dueMillis: Long, snoozeMinutes: Int) {
        ensureChannels()
        val triggerAt = System.currentTimeMillis() + snoozeMinutes.coerceAtLeast(1) * 60_000L
        val reqCode = requestCodeFor(uid, isSnooze = true)
        scheduleAlarmInternal(
            requestCode = reqCode,
            triggerAtMillis = triggerAt,
            uid = uid,
            title = title,
            dueMillis = dueMillis,
            isSnooze = true
        )
    }

    fun cancelTaskNotificationsAndAlarms(uid: String) {
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(requestCodeFor(uid, isSnooze = false))
        nm.cancel(requestCodeFor(uid, isSnooze = true))
        for (snooze in listOf(false, true)) {
            val code = requestCodeFor(uid, isSnooze = snooze)
            val pi = PendingIntent.getBroadcast(
                appContext,
                code,
                Intent(appContext, AlarmReceiver::class.java).apply { action = AlarmReceiver.ACTION_FIRE },
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            )
            if (pi != null) {
                alarmManager.cancel(pi)
                pi.cancel()
            }
        }
    }

    private fun scheduleAlarmInternal(
        requestCode: Int,
        triggerAtMillis: Long,
        uid: String,
        title: String,
        dueMillis: Long,
        isSnooze: Boolean
    ) {
        val intent = Intent(appContext, AlarmReceiver::class.java).apply {
            action = AlarmReceiver.ACTION_FIRE
            putExtra(EXTRA_UID, uid)
            putExtra(EXTRA_TITLE, title)
            putExtra(EXTRA_DUE_MILLIS, dueMillis)
            putExtra(EXTRA_IS_SNOOZE, isSnooze)
        }
        val pi = PendingIntent.getBroadcast(
            appContext,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val openAppIntent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_TASK_UID, uid)
        }
        val showPi = PendingIntent.getActivity(
            appContext,
            requestCode,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        try {
            if (canScheduleExact()) {
                // setAlarmClock penetrates Doze and OriginOS background freezing reliably
                alarmManager.setAlarmClock(AlarmManager.AlarmClockInfo(triggerAtMillis, showPi), pi)
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
            }
        } catch (_: SecurityException) {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
        }
    }

    companion object {
        const val CHANNEL_SOUND = "daylist_reminders_sound"
        const val CHANNEL_SILENT = "daylist_reminders_silent"
        const val EXTRA_UID = "extra_uid"
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_DUE_MILLIS = "extra_due_millis"
        const val EXTRA_IS_SNOOZE = "extra_is_snooze"
        const val EXTRA_NOTIF_ID = "extra_notif_id"

        private const val PREFS_NAME = "daylist_alarm_state"
        private const val KEY_ACTIVE_CODES = "active_codes"
        private const val KEY_SEEN = "seen_keys"

        private val dueFmt = DateTimeFormatter.ofPattern("MM 月 dd 日  HH:mm")

        fun formatDueLabel(dueMillis: Long): String {
            return Instant.ofEpochMilli(dueMillis)
                .atZone(ZoneId.systemDefault())
                .toLocalDateTime()
                .format(dueFmt)
        }

        fun requestCodeFor(uid: String, isSnooze: Boolean): Int {
            val base = (uid.hashCode() and 0x3FFFFFFF) % 900_000 + 10_000
            return if (isSnooze) base + 1_000_000 else base
        }

        private fun seenKey(uid: String, dueMillis: Long): String = "$uid|$dueMillis"
    }
}
