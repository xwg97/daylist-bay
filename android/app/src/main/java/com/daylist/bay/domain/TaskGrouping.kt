package com.daylist.bay.domain

import com.daylist.bay.data.local.TaskEntity
import com.daylist.bay.data.prefs.UserSettings
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

data class GroupedTasks(
    val thisWeek: List<TaskEntity>,
    val todo: List<TaskEntity>,
    val completed: List<TaskEntity>,
    val visiblePendingCount: Int
)

/**
 * Exact grouping, pinning, sorting, and date stamp formatting rules
 * matching Windows DayListBay2 (`Bay.py`: `draw()` & `Row`).
 */
object TaskGrouping {
    private val sameYearDateFmt = DateTimeFormatter.ofPattern("MM/dd")
    private val crossYearDateFmt = DateTimeFormatter.ofPattern("yyyy/MM/dd")
    private val timeFmt = DateTimeFormatter.ofPattern("HH:mm")

    fun group(
        allTasks: List<TaskEntity>,
        settings: UserSettings,
        today: LocalDate = LocalDate.now(),
        zone: ZoneId = ZoneId.systemDefault()
    ): GroupedTasks {
        val shown = if (settings.hideUndated) {
            allTasks.filter { it.dueLocalDateTime(zone) != null }
        } else {
            allTasks
        }

        val monday = today.with(DayOfWeek.MONDAY)
        val thisWeek = mutableListOf<TaskEntity>()
        val todo = mutableListOf<TaskEntity>()
        val completed = mutableListOf<TaskEntity>()

        for (task in shown) {
            if (task.isCompleted) {
                completed.add(task)
                continue
            }
            val due = task.dueLocalDateTime(zone)
            val inThisWeek = if (settings.groupByWeek && due != null) {
                val days = ChronoUnit.DAYS.between(monday, due.toLocalDate())
                days in 0..6
            } else {
                false
            }
            if (inThisWeek) thisWeek.add(task) else todo.add(task)
        }

        fun sortBucket(list: MutableList<TaskEntity>) {
            when (settings.sortOrder) {
                1 -> list.sortByDescending { it.dueLocalDateTime(zone) ?: LocalDateTime.MIN }
                2 -> list.sortBy { it.summary.lowercase() }
                else -> list.sortBy { it.dueLocalDateTime(zone) ?: LocalDateTime.MAX }
            }
            // Stable sort: pinned tasks first in each group
            val sorted = list.sortedBy { !it.pinned }
            list.clear()
            list.addAll(sorted)
        }

        sortBucket(thisWeek)
        sortBucket(todo)
        completed.sortByDescending { it.completedEpochMillis ?: 0L }

        return GroupedTasks(
            thisWeek = thisWeek,
            todo = todo,
            completed = completed,
            visiblePendingCount = thisWeek.size + todo.size
        )
    }

    fun formatRowStamp(
        task: TaskEntity,
        today: LocalDate = LocalDate.now(),
        zone: ZoneId = ZoneId.systemDefault()
    ): String {
        val due = task.dueLocalDateTime(zone) ?: return ""
        val dateStr = if (due.year == today.year) {
            due.toLocalDate().format(sameYearDateFmt)
        } else {
            due.toLocalDate().format(crossYearDateFmt)
        }
        return if (task.dueIsDateOnly) {
            dateStr
        } else {
            "$dateStr  ${due.toLocalTime().format(timeFmt)}"
        }
    }

    fun isOverdue(
        task: TaskEntity,
        now: LocalDateTime = LocalDateTime.now(),
        zone: ZoneId = ZoneId.systemDefault()
    ): Boolean {
        if (task.isCompleted) return false
        val due = task.dueLocalDateTime(zone) ?: return false
        return due.isBefore(now)
    }

    fun formatDetailSchedule(
        dueDate: LocalDate?,
        dueDateTime: LocalDateTime?,
        today: LocalDate = LocalDate.now()
    ): String {
        val date = dueDateTime?.toLocalDate() ?: dueDate ?: return "添加日期和时间"
        val yearPrefix = if (date.year != today.year) "${date.year}年" else ""
        val weekday = "一二三四五六日"[date.dayOfWeek.value - 1]
        val base = "$yearPrefix${date.monthValue}月${date.dayOfMonth}日  周$weekday"
        return if (dueDateTime != null) {
            "$base   ${dueDateTime.toLocalTime().format(timeFmt)}"
        } else {
            "$base   添加时间"
        }
    }

    fun formatChineseWeekday(date: LocalDate): String =
        "星期" + "一二三四五六日"[date.dayOfWeek.value - 1]
}
