package com.daylist.bay.domain

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter

/**
 * Offline recognition of a single unambiguous Chinese date/time in a task.
 * Faithfully ported from Windows DayListBay2 (`work/BayPlus/dates.py`).
 */
data class RecognizedDate(
    val dueDate: LocalDate? = null,
    val dueDateTime: LocalDateTime? = null,
    val title: String,
    val label: String,
    val manual: Boolean = false
) {
    val hasDue: Boolean get() = dueDate != null || dueDateTime != null
}

object ChineseDateRecognizer {
    private const val CN = "零〇一二两三四五六七八九十"
    private const val CN_DIGITS = "零一二三四五六七八九"
    private const val N = "(?:\\d{1,2}|[零〇一二两三四五六七八九十]{1,3})"
    private const val Y = "(?:[12]\\d{3}|[一二][零〇一二三四五六七八九]{3})"
    private const val PERIOD = "(?:凌晨|清晨|早上|早晨|上午|中午|下午|傍晚|晚上|今晚|明晚|今早|明早)"

    private val urlOrPathRegex = Regex("""https?://\S+|[a-zA-Z]:[\\/][^\s]+""")
    private val parenWeekdayRegex = Regex("""[（(]\s*(?:星期|周|礼拜)[一二三四五六日天]\s*[）)]""")
    private val unitRangeRegex = Regex(
        """(?<!\d)\d{1,2}-\d{1,2}\s*(?=mg|kg|km|cm|mm|mL|%|页|岁|人|次|个|天|分钟|小时)""",
        RegexOption.IGNORE_CASE
    )

    private val dateRegex = Regex(
        "(?<relative>大后天|后天|明天|今天|今日|明日|后日)|" +
            "(?<week>(?:下下|下个|本|这|下)?(?:周|星期|礼拜)[一二三四五六日天1-7])|" +
            "(?<full>(?<!\\d)$Y\\s*[-./]\\s*\\d{1,2}\\s*[-./]\\s*\\d{1,2}(?!\\d)(?:日|号)?)|" +
            "(?<ymd>(?<![\\d$CN])(?:(?:$Y|今年|明年|后年)\\s*年?\\s*)?$N\\s*月\\s*$N\\s*(?:号|日|(?![\\d点时:分])))|" +
            "(?<near>(?:本月|这个月|下个月|下月)\\s*$N\\s*[号日])|" +
            "(?<short>(?<![\\d./:-])\\d{1,2}[-/]\\d{1,2}(?![\\d./:-]))|" +
            "(?<onlyday>(?<![\\d月./-])$N\\s*[号日](?!期|报|常|志|本|历|程|记|益|间|均|线|码))|" +
            "(?<month>(?<!\\d)(?:(?:${Y}年|今年|明年|后年)\\s*)?${N}月(?!份|报|均|度|刊|亮))"
    )

    private val explicitTonightRegex = Regex("(?:明晚|明早|今晚|今早)\\s*$N\\s*[:点时]")

    private val clockRegex = Regex(
        "(?<!\\d)(?:(?<period>$PERIOD)\\s*)?(?<h>$N)" +
            "(?:\\s*:\\s*(?<colon>\\d{1,2})(?::\\d{2})?(?!\\d)|" +
            "\\s*[点时](?!间|候|差|数|位|线|评|击|钟方向|段|水|采样|要求|建议|问题)" +
            "(?:钟|整|\\s*(?<m>半|一刻|三刻|$N)分?)?)(?!\\d)"
    )

    private val rangeConnectorRegex = Regex("""\s*(?:[-—–―~～－]+|至|到)\s*""")
    private val delayRegex = Regex("""(?<!\d)(\d{1,4})\s*(分钟|小时|天)后""")
    private val numTokenRegex = Regex("\\d+|[$CN]+")
    private val nTokenRegex = Regex(N)
    private val yearOnlyRegex = Regex("""(?<!\d)((?:19|20|21)\d{2})年(?!度|代)""")
    private val multiSpaceRegex = Regex("""\s+""")

    private val dateFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    private val dateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd  HH:mm")
    private val yearMonthFormatter = DateTimeFormatter.ofPattern("yyyy 年 MM 月 · 请选择日期")

    private val fullWidthMap = mapOf(
        '０' to '0', '１' to '1', '２' to '2', '３' to '3', '４' to '4',
        '５' to '5', '６' to '6', '７' to '7', '８' to '8', '９' to '9',
        '：' to ':', '／' to '/', '－' to '-', '．' to '.'
    )

    private fun translateFullWidth(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            sb.append(fullWidthMap[ch] ?: ch)
        }
        return sb.toString()
    }

    private fun parseNum(raw: String): Int {
        if (raw.isEmpty()) throw IllegalArgumentException("Empty number")
        if (raw.all { it.isDigit() }) return raw.toInt()
        val tenIdx = raw.indexOf('十')
        if (tenIdx >= 0) {
            val a = raw.substring(0, tenIdx)
            val b = raw.substring(tenIdx + 1)
            val tens = if (a.isEmpty()) 1 else parseNum(a)
            val ones = if (b.isEmpty()) 0 else parseNum(b)
            return tens * 10 + ones
        }
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            val normalized = when (ch) {
                '两' -> '二'
                '〇' -> '零'
                else -> ch
            }
            val idx = CN_DIGITS.indexOf(normalized)
            if (idx < 0) throw IllegalArgumentException("Invalid Chinese numeral: $raw")
            sb.append(idx)
        }
        return sb.toString().toInt()
    }

    private fun resolveMonthDay(year: Int?, month: Int, day: Int, ref: LocalDate): LocalDate {
        if (year != null) return LocalDate.of(year, month, day)
        for (y in ref.year..ref.year + 8) {
            if (month in 1..12 && day in 1..YearMonth.of(y, month).lengthOfMonth()) {
                val candidate = LocalDate.of(y, month, day)
                if (!candidate.isBefore(ref)) return candidate
            }
        }
        throw IllegalArgumentException("Invalid month/day: $month/$day")
    }

    private fun monthDayWithDelta(ref: LocalDate, deltaMonths: Int, day: Int): LocalDate {
        val total = ref.year * 12 + (ref.monthValue - 1) + deltaMonths
        val y = Math.floorDiv(total, 12)
        val m = Math.floorMod(total, 12) + 1
        return LocalDate.of(y, m, day)
    }

    private fun matchGroupName(m: MatchResult): String {
        val groups = listOf("relative", "week", "full", "ymd", "near", "short", "onlyday", "month")
        return groups.first { m.groups[it] != null }
    }

    fun recognize(
        raw: String,
        now: LocalDateTime = LocalDateTime.now(),
        defaultHour: Int? = null,
        keepTitle: Boolean = true
    ): RecognizedDate? {
        if (raw.isBlank()) return null
        val today = now.toLocalDate()
        var s = translateFullWidth(raw)
        s = urlOrPathRegex.replace(s) { " ".repeat(it.value.length) }
        s = parenWeekdayRegex.replace(s) { " ".repeat(it.value.length) }
        s = unitRangeRegex.replace(s) { " ".repeat(it.value.length) }

        var dates = dateRegex.findAll(s).toList()
        if (dates.any { matchGroupName(it) != "month" } || explicitTonightRegex.containsMatchIn(s)) {
            dates = dates.filter { matchGroupName(it) != "month" || it.value.contains('年') }
        }
        val delays = delayRegex.findAll(s).toList()
        val delay = delays.firstOrNull()

        fun warning(label: String) = RecognizedDate(
            title = raw.trim(),
            label = label,
            manual = true
        )

        return try {
            val spans = mutableListOf<IntRange>()
            var day: LocalDate? = null
            var hour: Int? = null
            var minute: Int? = null
            var monthly = false

            if (dates.size > 1) return warning("发现多个日期，请选择")
            if (dates.isNotEmpty()) {
                val a = dates[0]
                val key = matchGroupName(a)
                val part = multiSpaceRegex.replace(a.value, "")
                spans.add(a.range)
                when (key) {
                    "relative" -> {
                        val offset = when (part) {
                            "今天", "今日" -> 0L
                            "明天", "明日" -> 1L
                            "后天", "后日" -> 2L
                            "大后天" -> 3L
                            else -> throw IllegalArgumentException("Unknown relative day")
                        }
                        day = today.plusDays(offset)
                    }
                    "week" -> {
                        val lastCh = part.last()
                        val wd = if (lastCh.isDigit()) {
                            lastCh.digitToInt() - 1
                        } else {
                            "一二三四五六日".indexOf(if (lastCh == '天') '日' else lastCh)
                        }
                        if (wd !in 0..6) throw IllegalArgumentException("Invalid weekday")
                        var delta = wd - (today.dayOfWeek.value - 1)
                        when {
                            part.startsWith("下下") -> delta += 14
                            part.startsWith("下") -> delta += 7
                            !part.startsWith("本") && !part.startsWith("这") -> {
                                delta = Math.floorMod(delta, 7)
                            }
                        }
                        day = today.plusDays(delta.toLong())
                    }
                    "full", "short", "ymd", "month" -> {
                        val vals = numTokenRegex.findAll(part).map { parseNum(it.value) }.toMutableList()
                        var year: Int? = null
                        if (part.startsWith("今年") || part.startsWith("明年") || part.startsWith("后年")) {
                            year = today.year + when (part[0]) {
                                '今' -> 0
                                '明' -> 1
                                '后' -> 2
                                else -> 0
                            }
                        }
                        if (vals.isNotEmpty() && vals[0] > 99) {
                            year = vals.removeAt(0)
                        }
                        if (key == "month") {
                            monthly = true
                            vals.add(1)
                        }
                        if (vals.size != 2) throw IllegalArgumentException("Expected month/day")
                        if (monthly && year == null && vals[0] == today.monthValue) {
                            year = today.year
                        }
                        day = resolveMonthDay(year, vals[0], vals[1], today)
                    }
                    "near" -> {
                        val token = nTokenRegex.find(part)?.value ?: throw IllegalArgumentException("Missing day")
                        val delta = if (part.startsWith("下")) 1 else 0
                        day = monthDayWithDelta(today, delta, parseNum(token))
                    }
                    else -> { // onlyday
                        val n = parseNum(part.dropLast(1))
                        if (n !in 1..31) throw IllegalArgumentException("Invalid day")
                        var foundDay: LocalDate? = null
                        for (i in 0..12) {
                            val candidate = runCatching { monthDayWithDelta(today, i, n) }.getOrNull()
                            if (candidate != null && !candidate.isBefore(today)) {
                                foundDay = candidate
                                break
                            }
                        }
                        day = foundDay ?: throw IllegalArgumentException("Day not found")
                    }
                }
            }

            val restChars = s.toCharArray()
            for (span in spans) {
                for (idx in span.first..span.last) {
                    if (idx in restChars.indices) restChars[idx] = ' '
                }
            }
            val rest = String(restChars)
            val clocks = clockRegex.findAll(rest).toMutableList()
            if (clocks.size == 2) {
                val between = rest.substring(clocks[0].range.last + 1, clocks[1].range.first)
                if (rangeConnectorRegex.matches(between)) {
                    val stop = clocks.removeAt(1)
                    val stopH = parseNum(stop.groups["h"]!!.value)
                    val stopColon = stop.groups["colon"]?.value?.toInt()
                    val stopMText = stop.groups["m"]?.value
                    val stopM = when (stopMText) {
                        null -> null
                        "半" -> 30
                        "一刻" -> 15
                        "三刻" -> 45
                        else -> parseNum(stopMText)
                    }
                    if (stopH > 23 || (stopColon != null && stopColon >= 60) || (stopM != null && stopM >= 60)) {
                        return warning("结束时间无效，请修改")
                    }
                    spans.add((clocks[0].range.last + 1)..stop.range.last)
                }
            }
            if (clocks.size > 1 || delays.size > 1 || (delay != null && (clocks.isNotEmpty() || dates.isNotEmpty()))) {
                return warning("有多个时间，请选择")
            }

            var resultDate: LocalDate? = null
            var resultDateTime: LocalDateTime? = null

            if (delay != null) {
                val n = delay.groupValues[1].toLong()
                val minutes = when (delay.groupValues[2]) {
                    "分钟" -> n
                    "小时" -> n * 60L
                    "天" -> n * 1440L
                    else -> throw IllegalArgumentException("Unknown delay unit")
                }
                resultDateTime = now.plusMinutes(minutes).withSecond(0).withNano(0)
                spans.add(delay.range)
            } else {
                if (clocks.isNotEmpty()) {
                    val t = clocks[0]
                    var h = parseNum(t.groups["h"]!!.value)
                    val mRaw = t.groups["colon"]?.value ?: t.groups["m"]?.value ?: "0"
                    val mVal = when (mRaw) {
                        "半" -> 30
                        "一刻" -> 15
                        "三刻" -> 45
                        else -> parseNum(mRaw)
                    }
                    val p = t.groups["period"]?.value ?: ""
                    if (p in setOf("下午", "晚上", "傍晚", "今晚", "明晚") && h in 1..11) {
                        h += 12
                    } else if (p == "中午" && h in 1..5) {
                        h += 12
                    } else if (p in setOf("凌晨", "上午", "早上") && h == 12) {
                        h = 0
                    }
                    if ((p.startsWith("今") || p.startsWith("明")) && day == null) {
                        day = today.plusDays(if (p[0] == '明') 1L else 0L)
                    }
                    hour = h
                    minute = mVal
                    var start = t.range.first
                    while (start <= t.range.last && rest[start].isWhitespace()) start++
                    spans.add(start..t.range.last)
                } else if (day == null) {
                    val yearMatch = yearOnlyRegex.find(s)
                    if (yearMatch != null) {
                        val y = yearMatch.groupValues[1].toInt()
                        return RecognizedDate(
                            dueDate = LocalDate.of(y, 1, 1),
                            title = raw.trim(),
                            label = "$y 年 · 请选择月日",
                            manual = true
                        )
                    }
                    return null
                }

                if (monthly && day != null) {
                    return RecognizedDate(
                        dueDate = day,
                        title = raw.trim(),
                        label = day.format(yearMonthFormatter),
                        manual = true
                    )
                }

                if (hour == null && defaultHour == null) {
                    resultDate = day
                } else {
                    val targetDay = day ?: today
                    val targetTime = LocalTime.of(hour ?: defaultHour!!, minute ?: 0)
                    var dt = LocalDateTime.of(targetDay, targetTime)
                    if (day == null && !dt.isAfter(now)) {
                        dt = dt.plusDays(1)
                    }
                    resultDateTime = dt
                }
            }

            var clean = raw
            for (span in spans.sortedByDescending { it.first }) {
                if (span.first >= 0 && span.last < clean.length) {
                    clean = clean.substring(0, span.first) + " " + clean.substring(span.last + 1)
                }
            }
            clean = multiSpaceRegex.replace(clean, " ").trim { it in " ，,。:：-—、\t\r\n" }
            val title = if (keepTitle || clean.isEmpty()) raw.trim() else clean

            if (resultDate != null) {
                RecognizedDate(
                    dueDate = resultDate,
                    title = title,
                    label = "${resultDate.format(dateFormatter)}  仅日期 · 不提醒",
                    manual = false
                )
            } else {
                val dt = resultDateTime!!
                val past = !dt.isAfter(now)
                val baseLabel = dt.format(dateTimeFormatter)
                RecognizedDate(
                    dueDateTime = dt,
                    title = title,
                    label = if (past) "$baseLabel  已过，请修改" else baseLabel,
                    manual = past
                )
            }
        } catch (_: Exception) {
            warning("日期或时间无效，请修改")
        }
    }

    private val sharePrefixRegex = Regex("""^(?:【[^】]{1,12}】|\[[^\]]{1,12}]|(?:通知|提醒|公告|转发|待办)\s*[：:]|@所有人\s*)\s*""")
    private val titleLabelRegex = Regex("""^(?:主题|标题|事项|会议|议题|活动)\s*[：:]\s*(.+)$""")
    private val dateLabelRegex = Regex("""^(?:时间|会议时间|开始时间|截止(?:时间)?|日期)\s*[：:]""")
    private val salutationRegex = Regex(
        """^(?:@所有人|各位[\u4e00-\u9fa5]{0,4}|大家好|同学们|老师们|同事们|请查收|转发|通知|公告|紧急通知|会议通知|活动通知|温馨提示)[：:，,！!。\s]*$"""
    )

    private fun stripPrefixes(line: String): String {
        var cur = line.trim()
        while (true) {
            val nxt = sharePrefixRegex.replace(cur, "").trim()
            if (nxt == cur) return cur
            cur = nxt
        }
    }

    fun parseSharedText(raw: String, now: LocalDateTime = LocalDateTime.now()): SharedTextDraft {
        val text = raw.replace("\r\n", "\n").replace("\r", "\n").trim()
        if (text.isEmpty()) return SharedTextDraft("", "", null)
        val lines = text.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        val firstLine = lines.firstOrNull() ?: text

        var match = recognize(text, now = now, keepTitle = false)
        if (match == null || match.manual) {
            for (ln in lines) {
                if (dateLabelRegex.containsMatchIn(ln)) {
                    val cand = recognize(ln, now = now, keepTitle = false)
                    if (cand != null && !cand.manual) {
                        match = cand
                        break
                    }
                }
            }
        }
        if (match == null || match.manual) {
            for (ln in lines) {
                val cand = recognize(ln, now = now, keepTitle = false)
                if (cand != null && !cand.manual) {
                    match = cand
                    break
                }
            }
        }
        val cleanMatch = match?.takeIf { !it.manual }

        var baseTitle = ""
        for (ln in lines) {
            val cleanedLn = stripPrefixes(ln)
            val tm = titleLabelRegex.matchEntire(cleanedLn)
            val extracted = tm?.groupValues?.getOrNull(1)?.trim().orEmpty()
            if (extracted.length >= 2) {
                baseTitle = extracted
                break
            }
        }
        if (baseTitle.isEmpty()) {
            for (ln in lines) {
                val cleanedLn = stripPrefixes(ln)
                if (cleanedLn.isEmpty() || salutationRegex.matches(cleanedLn)) continue
                baseTitle = cleanedLn
                break
            }
        }
        if (baseTitle.isEmpty()) {
            baseTitle = stripPrefixes(firstLine).ifEmpty { firstLine }
        }

        val lineRec = recognize(baseTitle, now = now, keepTitle = false)
        var title = if (lineRec != null && !lineRec.manual && lineRec.title.length >= 2) {
            lineRec.title
        } else {
            baseTitle
        }
        if (title.length > 48) {
            title = title.take(48).trimEnd { it in " ，,。:：;；" } + "…"
        }
        val body = if (lines.size > 1 || text.length > title.length + 6) text else ""
        return SharedTextDraft(title = title, body = body, recognized = cleanMatch)
    }
}

data class SharedTextDraft(
    val title: String,
    val body: String,
    val recognized: RecognizedDate?
)

data class ChecklistItem(
    val lineIndex: Int,
    val checked: Boolean,
    val label: String
)

object ChecklistHelper {
    private val lineRegex = Regex("""^(\s*)(?:([-*])\s*\[([ xX])]|([☐☑✓✔]))\s+(.*)$""")

    fun parse(body: String): List<ChecklistItem> {
        if (body.isBlank()) return emptyList()
        return buildList {
            body.lines().forEachIndexed { idx, line ->
                val m = lineRegex.matchEntire(line) ?: return@forEachIndexed
                val bullet = m.groupValues[2]
                val checked = if (bullet.isNotEmpty()) {
                    m.groupValues[3].equals("x", ignoreCase = true)
                } else {
                    m.groupValues[4] in setOf("☑", "✓", "✔")
                }
                add(ChecklistItem(lineIndex = idx, checked = checked, label = m.groupValues[5].trim()))
            }
        }
    }

    fun toggleLine(body: String, lineIndex: Int): String {
        val lines = body.lines().toMutableList()
        if (lineIndex !in lines.indices) return body
        val m = lineRegex.matchEntire(lines[lineIndex]) ?: return body
        val indent = m.groupValues[1]
        val bullet = m.groupValues[2]
        val text = m.groupValues[5]
        lines[lineIndex] = if (bullet.isNotEmpty()) {
            val nextMark = if (m.groupValues[3].equals("x", ignoreCase = true)) " " else "x"
            "$indent$bullet [$nextMark] $text"
        } else {
            val nextSym = if (m.groupValues[4] in setOf("☑", "✓", "✔")) "☐" else "☑"
            "$indent$nextSym $text"
        }
        return lines.joinToString("\n")
    }

    fun appendItem(body: String, itemText: String = "新子项"): String {
        val cleaned = itemText.trim().ifEmpty { "新子项" }
        val cur = body.trimEnd('\n')
        return if (cur.isEmpty()) "- [ ] $cleaned" else "$cur\n- [ ] $cleaned"
    }
}
