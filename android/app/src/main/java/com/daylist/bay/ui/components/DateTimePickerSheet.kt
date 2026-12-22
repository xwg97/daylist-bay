package com.daylist.bay.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.daylist.bay.domain.ChineseDateRecognizer
import com.daylist.bay.domain.RecognizedDate
import com.daylist.bay.ui.theme.BayColors
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter

/**
 * Custom Bay-styled month calendar + hour/minute picker + quick presets
 * mirroring Windows `Picker` (`日期时间选择.png`).
 */
@Composable
fun BayDateTimePickerContent(
    initialDate: LocalDate?,
    initialDateTime: LocalDateTime?,
    allowClear: Boolean,
    isRepeating: Boolean,
    onSelect: (dateOnly: LocalDate?, dateTime: LocalDateTime?) -> Unit,
    onClear: (() -> Unit)? = null
) {
    val today = remember { LocalDate.now() }
    var selectedDate by remember(initialDate, initialDateTime) {
        mutableStateOf(initialDateTime?.toLocalDate() ?: initialDate ?: today)
    }
    var visibleMonth by remember(selectedDate) {
        mutableStateOf(YearMonth.from(selectedDate))
    }
    var dateOnly by remember(initialDate, initialDateTime, isRepeating) {
        mutableStateOf(!isRepeating && initialDateTime == null)
    }
    var hour by remember(initialDateTime) { mutableIntStateOf(initialDateTime?.hour ?: 9) }
    var minute by remember(initialDateTime) { mutableIntStateOf(initialDateTime?.minute ?: 0) }
    var hourMenuOpen by remember { mutableStateOf(false) }
    var minuteMenuOpen by remember { mutableStateOf(false) }

    fun emitSelection(d: LocalDate, onlyDate: Boolean, h: Int, m: Int) {
        if (onlyDate) {
            onSelect(d, null)
        } else {
            onSelect(null, LocalDateTime.of(d, LocalTime.of(h, m)))
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Month header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "${visibleMonth.year}年 ${visibleMonth.monthValue}月",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = BayColors.Ink
            )
            Spacer(Modifier.weight(1f))
            SmallIconChip("‹") {
                if (visibleMonth.year > 1970) visibleMonth = visibleMonth.minusMonths(1)
            }
            Spacer(Modifier.width(8.dp))
            SmallIconChip("›") {
                if (visibleMonth.year < 2100) visibleMonth = visibleMonth.plusMonths(1)
            }
        }

        // Weekday header (Monday first)
        Row(modifier = Modifier.fillMaxWidth()) {
            listOf("一", "二", "三", "四", "五", "六", "日").forEachIndexed { idx, ch ->
                Text(
                    text = ch,
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                    fontSize = 12.sp,
                    color = if (idx < 5) BayColors.Muted else BayColors.Accent,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        // Calendar grid (5 or 6 rows)
        val firstOfMonth = visibleMonth.atDay(1)
        val startOffset = firstOfMonth.dayOfWeek.value - DayOfWeek.MONDAY.value
        val gridStart = firstOfMonth.minusDays(startOffset.toLong())
        val rowCount = if (gridStart.plusDays(35).month == visibleMonth.month) 6 else 5

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for (r in 0 until rowCount) {
                Row(modifier = Modifier.fillMaxWidth()) {
                    for (c in 0 until 7) {
                        val d = gridStart.plusDays((r * 7 + c).toLong())
                        val isSelected = d == selectedDate
                        val isToday = d == today
                        val inMonth = d.month == visibleMonth.month
                        val bg = when {
                            isSelected -> BayColors.Accent
                            isToday -> BayColors.TodayFill
                            else -> Color.Transparent
                        }
                        val fg = when {
                            isSelected -> Color.White
                            !inMonth -> BayColors.OutMonth
                            isToday -> BayColors.Accent
                            else -> BayColors.Ink
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(36.dp)
                                .padding(horizontal = 2.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(bg)
                                .clickable {
                                    selectedDate = d
                                    visibleMonth = YearMonth.from(d)
                                    emitSelection(d, dateOnly, hour, minute)
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = d.dayOfMonth.toString(),
                                fontSize = 14.sp,
                                fontWeight = if (isSelected || isToday) FontWeight.Bold else FontWeight.Normal,
                                color = fg
                            )
                        }
                    }
                }
            }
        }

        // Quick date buttons
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf("今天" to 0L, "明天" to 1L, "一周后" to 7L).forEach { (label, days) ->
                BayPillButton(
                    text = label,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        val target = today.plusDays(days)
                        selectedDate = target
                        visibleMonth = YearMonth.from(target)
                        emitSelection(target, dateOnly, hour, minute)
                    }
                )
            }
            if (allowClear && !isRepeating && onClear != null) {
                BayPillButton(
                    text = "清除日期",
                    modifier = Modifier.weight(1.15f),
                    onClick = onClear
                )
            }
        }

        HorizontalDivider(color = BayColors.Divider)

        // Date-only toggle + hour : minute selectors
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BayPillButton(
                text = if (dateOnly) "仅日期  ✓" else "仅日期",
                selected = dateOnly,
                enabled = !isRepeating,
                onClick = {
                    dateOnly = !dateOnly
                    emitSelection(selectedDate, dateOnly, hour, minute)
                }
            )
            Spacer(Modifier.weight(1f))

            // Hour selector
            Box {
                Surface(
                    color = if (dateOnly) BayColors.DisabledBg else BayColors.TimeActiveBg,
                    shape = RoundedCornerShape(9.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(9.dp))
                        .clickable { hourMenuOpen = true }
                ) {
                    Text(
                        text = if (dateOnly) "时  ▾" else "%02d  ▾".format(hour),
                        color = if (dateOnly) BayColors.DisabledFg else BayColors.TimeActiveFg,
                        fontWeight = if (dateOnly) FontWeight.Normal else FontWeight.Bold,
                        fontSize = 14.sp,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                    )
                }
                DropdownMenu(
                    expanded = hourMenuOpen,
                    onDismissRequest = { hourMenuOpen = false },
                    modifier = Modifier
                        .heightIn(max = 260.dp)
                        .background(BayColors.Surface)
                ) {
                    for (h in 0..23) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    "%02d".format(h),
                                    fontWeight = if (!dateOnly && h == hour) FontWeight.Bold else FontWeight.Normal,
                                    color = if (!dateOnly && h == hour) BayColors.Accent else BayColors.Ink
                                )
                            },
                            onClick = {
                                hour = h
                                dateOnly = false
                                hourMenuOpen = false
                                emitSelection(selectedDate, false, hour, minute)
                            }
                        )
                    }
                }
            }

            Text(
                text = "∶",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = BayColors.Ink,
                modifier = Modifier.padding(horizontal = 6.dp)
            )

            // Minute selector
            Box {
                Surface(
                    color = if (dateOnly) BayColors.DisabledBg else BayColors.TimeActiveBg,
                    shape = RoundedCornerShape(9.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(9.dp))
                        .clickable { minuteMenuOpen = true }
                ) {
                    Text(
                        text = if (dateOnly) "分  ▾" else "%02d  ▾".format(minute),
                        color = if (dateOnly) BayColors.DisabledFg else BayColors.TimeActiveFg,
                        fontWeight = if (dateOnly) FontWeight.Normal else FontWeight.Bold,
                        fontSize = 14.sp,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                    )
                }
                DropdownMenu(
                    expanded = minuteMenuOpen,
                    onDismissRequest = { minuteMenuOpen = false },
                    modifier = Modifier
                        .heightIn(max = 260.dp)
                        .background(BayColors.Surface)
                ) {
                    for (m in 0..59) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    "%02d".format(m),
                                    fontWeight = if (!dateOnly && m == minute) FontWeight.Bold else FontWeight.Normal,
                                    color = if (!dateOnly && m == minute) BayColors.Accent else BayColors.Ink
                                )
                            },
                            onClick = {
                                minute = m
                                dateOnly = false
                                minuteMenuOpen = false
                                emitSelection(selectedDate, false, hour, minute)
                            }
                        )
                    }
                }
            }
        }

        // Preset time buttons
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf(9, 12, 15, 19, 21).forEach { h ->
                BayPillButton(
                    text = "%02d:00".format(h),
                    modifier = Modifier.weight(1f),
                    horizontalPadding = 2,
                    onClick = {
                        hour = h
                        minute = 0
                        dateOnly = false
                        emitSelection(selectedDate, false, h, 0)
                    }
                )
            }
        }
    }
}

@Composable
fun TimedAddDialog(
    initialText: String,
    initialRecognized: RecognizedDate?,
    onDismiss: () -> Unit,
    onConfirm: (title: String, dueDate: LocalDate?, dueDateTime: LocalDateTime?, freq: String?) -> Unit
) {
    val defaultDt = remember { LocalDateTime.now().plusHours(1).withSecond(0).withNano(0) }
    var text by remember { mutableStateOf(initialText) }
    var selectedDate by remember {
        mutableStateOf(initialRecognized?.dueDate ?: if (initialRecognized != null && initialRecognized.dueDateTime == null) LocalDate.now() else null)
    }
    var selectedDateTime by remember {
        mutableStateOf(
            when {
                initialRecognized?.dueDateTime != null -> initialRecognized.dueDateTime
                initialRecognized != null -> null
                else -> defaultDt
            }
        )
    }
    var freqIndex by remember { mutableIntStateOf(0) }
    var freqMenuOpen by remember { mutableStateOf(false) }
    var hint by remember {
        mutableStateOf(
            initialRecognized?.takeIf { it.manual }?.label
                ?: formatTimedHint(selectedDate, selectedDateTime)
        )
    }
    var hintError by remember { mutableStateOf(initialRecognized?.manual == true) }

    val freqLabels = listOf("不重复", "每天", "每周", "每月")
    val freqValues = listOf(null, "DAILY", "WEEKLY", "MONTHLY")

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = BayColors.Bg,
            tonalElevation = 2.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .padding(18.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "安排时间",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = BayColors.Ink
                    )
                    Spacer(Modifier.weight(1f))
                    SmallIconChip("×", onClick = onDismiss)
                }

                OutlinedTextField(
                    value = text,
                    onValueChange = { updated ->
                        text = updated
                        val m = ChineseDateRecognizer.recognize(updated)
                        if (m != null && m.hasDue) {
                            selectedDate = m.dueDate
                            selectedDateTime = m.dueDateTime
                            if (m.dueDateTime == null) freqIndex = 0
                        }
                        if (m != null && m.manual) {
                            hint = m.label
                            hintError = true
                        } else {
                            hint = formatTimedHint(selectedDate, selectedDateTime)
                            hintError = false
                        }
                    },
                    placeholder = { Text("输入待办内容…", fontSize = 14.sp) },
                    minLines = 2,
                    maxLines = 3,
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = BayColors.Accent,
                        unfocusedBorderColor = BayColors.Border,
                        focusedContainerColor = BayColors.Surface,
                        unfocusedContainerColor = BayColors.Surface,
                        focusedTextColor = BayColors.Ink,
                        unfocusedTextColor = BayColors.Ink,
                        cursorColor = BayColors.Accent
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                Text(
                    text = hint,
                    fontSize = 12.sp,
                    color = if (hintError) BayColors.ManualWarn else BayColors.Accent,
                    fontWeight = FontWeight.Medium
                )

                BayDateTimePickerContent(
                    initialDate = selectedDate,
                    initialDateTime = selectedDateTime,
                    allowClear = false,
                    isRepeating = false,
                    onSelect = { d, dt ->
                        selectedDate = d
                        selectedDateTime = dt
                        if (dt == null) freqIndex = 0
                        hint = formatTimedHint(d, dt)
                        hintError = false
                    }
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val canRepeat = selectedDateTime != null
                    Box {
                        BayPillButton(
                            text = "${freqLabels[freqIndex]}  ▾",
                            enabled = canRepeat,
                            onClick = { freqMenuOpen = true }
                        )
                        DropdownMenu(
                            expanded = freqMenuOpen,
                            onDismissRequest = { freqMenuOpen = false },
                            modifier = Modifier.background(BayColors.Surface)
                        ) {
                            freqLabels.forEachIndexed { i, label ->
                                DropdownMenuItem(
                                    text = { Text(label, color = BayColors.Ink) },
                                    onClick = {
                                        freqIndex = i
                                        freqMenuOpen = false
                                    }
                                )
                            }
                        }
                    }

                    Spacer(Modifier.weight(1f))

                    Button(
                        onClick = {
                            val trimmed = text.trim()
                            if (trimmed.isEmpty()) {
                                hint = "请填写事项内容"
                                hintError = true
                                return@Button
                            }
                            val dt = selectedDateTime
                            if (dt != null && !dt.isAfter(LocalDateTime.now())) {
                                hint = "请选择未来的提醒时间"
                                hintError = true
                                return@Button
                            }
                            onConfirm(trimmed, selectedDate, dt, if (dt != null) freqValues[freqIndex] else null)
                        },
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = BayColors.Accent,
                            contentColor = Color.White
                        ),
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp)
                    ) {
                        Text("添加事项", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

private fun formatTimedHint(dateOnly: LocalDate?, dateTime: LocalDateTime?): String {
    return when {
        dateTime != null -> dateTime.format(DateTimeFormatter.ofPattern("yyyy-MM-dd   HH:mm"))
        dateOnly != null -> "${dateOnly.format(DateTimeFormatter.ofPattern("yyyy-MM-dd"))}   仅日期 · 不提醒"
        else -> ""
    }
}

@Composable
private fun SmallIconChip(text: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(32.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(BayColors.ChipBg)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(text = text, fontSize = 18.sp, color = BayColors.Ink, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun BayPillButton(
    text: String,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    horizontalPadding: Int = 10,
    onClick: () -> Unit
) {
    val bg = when {
        !enabled -> BayColors.DisabledBg
        selected -> BayColors.Accent
        else -> BayColors.ChipBg
    }
    val fg = when {
        !enabled -> BayColors.DisabledFg
        selected -> Color.White
        else -> BayColors.ChipFg
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(9.dp))
            .background(bg)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = horizontalPadding.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            fontSize = 13.sp,
            color = fg,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1
        )
    }
}
