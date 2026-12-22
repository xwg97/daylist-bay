package com.daylist.bay.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Clean Local-First task model for DayList Bay v2 (zero CalDAV/VTODO baggage).
 * Serializes identically to Windows `desktop/local_db.py` (`TaskRecord.to_payload()`).
 */
@Entity(tableName = "tasks")
data class TaskEntity(
    @PrimaryKey
    val uid: String,
    val summary: String,
    val description: String = "",
    val status: String = "todo", // "todo" | "done"
    val dueType: String = "none", // "none" | "date" | "datetime"
    val dueLocalDateIso: String? = null, // yyyy-MM-dd
    val dueEpochMillis: Long? = null, // UTC epoch ms
    val completedEpochMillis: Long? = null,
    val priority: Int = 0, // 0, 1, 5, 9
    val pinned: Boolean = false,
    val leadMinutes: Int? = null, // null=no alarm, -1=use default lead, >=0 explicit minutes
    val rrule: String? = null, // FREQ=DAILY|WEEKLY|MONTHLY|YEARLY
    val deletedEpochMillis: Long? = null,
    val version: Long = 1L,
    val baseVersion: Long = 0L,
    val dirty: Boolean = true,
    val updatedAtMillis: Long = System.currentTimeMillis(),
    val deviceId: String = ""
) {
    val isCompleted: Boolean get() = status == "done"
    val isDeleted: Boolean get() = deletedEpochMillis != null
    val dueIsDateOnly: Boolean get() = dueType == "date"

    fun dueLocalDate(): LocalDate? =
        if (dueType == "date") dueLocalDateIso?.let { runCatching { LocalDate.parse(it) }.getOrNull() } else null

    fun dueInstant(): Instant? =
        if (dueType == "datetime") dueEpochMillis?.let { Instant.ofEpochMilli(it) } else null

    fun dueLocalDateTime(zone: ZoneId = ZoneId.systemDefault()): LocalDateTime? {
        if (dueType == "date") {
            return dueLocalDate()?.atTime(23, 59)
        }
        return dueInstant()?.atZone(zone)?.toLocalDateTime()
    }

    fun effectiveLeadMinutes(defaultLead: Int): Int? {
        if (dueType != "datetime" || dueEpochMillis == null) return null
        val lm = leadMinutes ?: return null
        return if (lm < 0) defaultLead else lm
    }

    fun toPayloadJson(): JSONObject = JSONObject().apply {
        put("id", uid)
        put("title", summary)
        put("body", description)
        put("status", status)
        put("due_type", dueType)
        put("due_date", dueLocalDateIso ?: JSONObject.NULL)
        put("due_millis", dueEpochMillis ?: JSONObject.NULL)
        put("completed_millis", completedEpochMillis ?: JSONObject.NULL)
        put("priority", priority)
        put("pinned", pinned)
        put("lead_minutes", leadMinutes ?: JSONObject.NULL)
        put("rrule", rrule ?: JSONObject.NULL)
        put("deleted_millis", deletedEpochMillis ?: JSONObject.NULL)
        put("updated_millis", updatedAtMillis)
        put("device_id", deviceId)
    }

    companion object {
        fun fromPayloadJson(
            json: JSONObject,
            version: Long,
            baseVersion: Long,
            dirty: Boolean
        ): TaskEntity = TaskEntity(
            uid = json.getString("id"),
            summary = json.optString("title", "无标题").ifBlank { "无标题" },
            description = json.optString("body", ""),
            status = if (json.optString("status") == "done") "done" else "todo",
            dueType = json.optString("due_type", "none"),
            dueLocalDateIso = json.optNullableString("due_date"),
            dueEpochMillis = json.optNullableLong("due_millis"),
            completedEpochMillis = json.optNullableLong("completed_millis"),
            priority = json.optInt("priority", 0),
            pinned = json.optBoolean("pinned", false),
            leadMinutes = json.optNullableInt("lead_minutes"),
            rrule = json.optNullableString("rrule"),
            deletedEpochMillis = json.optNullableLong("deleted_millis"),
            version = version,
            baseVersion = baseVersion,
            dirty = dirty,
            updatedAtMillis = json.optLong("updated_millis", System.currentTimeMillis()),
            deviceId = json.optString("device_id", "")
        )

        fun advanceRRuleMillis(dueMillis: Long, rrule: String, refMillis: Long = System.currentTimeMillis()): Long {
            val parts = rrule.split(';').mapNotNull { seg ->
                val idx = seg.indexOf('=')
                if (idx > 0) seg.substring(0, idx).trim().uppercase() to seg.substring(idx + 1).trim().uppercase()
                else null
            }.toMap()
            val freq = parts["FREQ"] ?: throw IllegalArgumentException("无效重复规则")
            val interval = parts["INTERVAL"]?.toLongOrNull()?.coerceAtLeast(1L) ?: 1L
            val zone = ZoneId.systemDefault()
            val dueZdt = Instant.ofEpochMilli(dueMillis).atZone(zone)
            val refZdt = Instant.ofEpochMilli(refMillis).atZone(zone)
            val anchor = if (refZdt.isAfter(dueZdt)) refZdt else dueZdt
            var step = 1L
            while (step < 100_000L) {
                val cand: ZonedDateTime = when (freq) {
                    "DAILY" -> dueZdt.plusDays(interval * step)
                    "WEEKLY" -> dueZdt.plusWeeks(interval * step)
                    "MONTHLY" -> dueZdt.plusMonths(interval * step)
                    "YEARLY" -> dueZdt.plusYears(interval * step)
                    else -> throw IllegalArgumentException("不支持的重复周期: $freq")
                }
                if (cand.toInstant().isAfter(anchor.toInstant())) {
                    return cand.toInstant().toEpochMilli()
                }
                step++
            }
            throw IllegalArgumentException("无法计算下一次重复时间")
        }
    }
}

private fun JSONObject.optNullableString(key: String): String? =
    if (isNull(key) || !has(key)) null else optString(key).takeIf { it.isNotEmpty() }

private fun JSONObject.optNullableLong(key: String): Long? =
    if (isNull(key) || !has(key)) null else optLong(key)

private fun JSONObject.optNullableInt(key: String): Int? =
    if (isNull(key) || !has(key)) null else optInt(key)
