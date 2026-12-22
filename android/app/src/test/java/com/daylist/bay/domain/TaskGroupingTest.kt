package com.daylist.bay.domain

import com.daylist.bay.data.local.TaskEntity
import com.daylist.bay.data.prefs.UserSettings
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID

class TaskGroupingTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val today = LocalDate.of(2026, 12, 22)

    private fun entity(
        title: String,
        dateOnly: LocalDate? = null,
        dateTime: LocalDateTime? = null,
        pinned: Boolean = false,
        completed: Boolean = false
    ): TaskEntity = TaskEntity(
        uid = UUID.randomUUID().toString(),
        summary = title,
        status = if (completed) "done" else "todo",
        dueType = when {
            dateTime != null -> "datetime"
            dateOnly != null -> "date"
            else -> "none"
        },
        dueLocalDateIso = dateOnly?.toString(),
        dueEpochMillis = dateTime?.atZone(zone)?.toInstant()?.toEpochMilli(),
        completedEpochMillis = if (completed) System.currentTimeMillis() else null,
        pinned = pinned
    )

    @Test
    fun groupsThisWeekMondayToSundayAndSortsPinnedFirst() {
        val tasks = listOf(
            entity("周日考试", dateOnly = LocalDate.of(2026, 12, 27)),
            entity("周一会议", dateTime = LocalDateTime.of(2026, 12, 21, 10, 0)),
            entity("周六置顶", dateOnly = LocalDate.of(2026, 12, 26), pinned = true),
            entity("下周一事项", dateOnly = LocalDate.of(2026, 12, 28)),
            entity("无日期事项"),
            entity("无日期置顶", pinned = true),
            entity("已完成事项", completed = true)
        )
        val grouped = TaskGrouping.group(tasks, UserSettings(groupByWeek = true), today, zone)
        assertEquals(listOf("周六置顶", "周一会议", "周日考试"), grouped.thisWeek.map { it.summary })
        assertEquals(listOf("无日期置顶", "下周一事项", "无日期事项"), grouped.todo.map { it.summary })
        assertEquals(listOf("已完成事项"), grouped.completed.map { it.summary })
        assertEquals(6, grouped.visiblePendingCount)
    }

    @Test
    fun dateOnlyStampOmits2359() {
        val dateOnlyTask = entity("日期型", dateOnly = LocalDate.of(2026, 12, 25))
        val crossYearTask = entity("跨年日期型", dateOnly = LocalDate.of(2027, 1, 6))
        val timedTask = entity("定时型", dateTime = LocalDateTime.of(2026, 12, 22, 19, 30))

        assertEquals("12/25", TaskGrouping.formatRowStamp(dateOnlyTask, today, zone))
        assertEquals("2027/01/06", TaskGrouping.formatRowStamp(crossYearTask, today, zone))
        assertEquals("12/22  19:30", TaskGrouping.formatRowStamp(timedTask, today, zone))
    }
}
