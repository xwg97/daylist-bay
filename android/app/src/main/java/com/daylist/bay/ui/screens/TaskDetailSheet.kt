package com.daylist.bay.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.daylist.bay.data.local.TaskEntity
import com.daylist.bay.data.repo.DueEdit
import com.daylist.bay.data.repo.LeadEdit
import com.daylist.bay.data.repo.TaskEditDelta
import com.daylist.bay.domain.ChecklistHelper
import com.daylist.bay.domain.ChineseDateRecognizer
import com.daylist.bay.domain.RecognizedDate
import com.daylist.bay.domain.TaskGrouping
import com.daylist.bay.ui.components.BayDateTimePickerContent
import com.daylist.bay.ui.components.BaySunriseHeaderArt
import com.daylist.bay.ui.theme.BayColors
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

private val LEAD_OPTIONS = listOf(
    null to "不提醒",
    0 to "到点提醒",
    5 to "提前 5 分钟",
    10 to "提前 10 分钟",
    15 to "提前 15 分钟",
    30 to "提前 30 分钟",
    60 to "提前 1 小时",
    120 to "提前 2 小时",
    1440 to "提前 1 天"
)

private val PRIORITY_OPTIONS = listOf(
    0 to "无优先级",
    1 to "高优先级",
    5 to "中优先级",
    9 to "低优先级"
)

private val REPEAT_OPTIONS = listOf(
    null to "不重复",
    "FREQ=DAILY" to "每天",
    "FREQ=WEEKLY" to "每周",
    "FREQ=MONTHLY" to "每月"
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TaskDetailSheet(
    task: TaskEntity,
    defaultLeadMinutes: Int,
    onSave: suspend (uid: String, title: String, body: String, delta: TaskEditDelta) -> Result<TaskEntity>,
    onDelete: (uid: String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val zone = remember { ZoneId.systemDefault() }

    var title by remember(task.uid) { mutableStateOf(task.summary) }
    var body by remember(task.uid) { mutableStateOf(task.description) }
    var savedTitle by remember(task.uid) { mutableStateOf(task.summary) }
    var savedBody by remember(task.uid) { mutableStateOf(task.description) }

    var dueDateOnly by remember(task.uid) { mutableStateOf(task.dueLocalDate()) }
    var dueDateTime by remember(task.uid) {
        mutableStateOf(task.dueInstant()?.atZone(zone)?.toLocalDateTime())
    }
    var priority by remember(task.uid) { mutableIntStateOf(task.priority) }
    var pinned by remember(task.uid) { mutableStateOf(task.pinned) }
    var leadMinutes by remember(task.uid) {
        mutableStateOf(task.effectiveLeadMinutes(defaultLeadMinutes))
    }
    var rrule by remember(task.uid) { mutableStateOf(task.rrule) }

    var pendingDelta by remember(task.uid) { mutableStateOf(TaskEditDelta()) }
    var hasDirtyMeta by remember(task.uid) { mutableStateOf(false) }
    var saveState by remember(task.uid) { mutableStateOf("") }
    var copiedFlash by remember(task.uid) { mutableStateOf(false) }

    var showDatePicker by remember { mutableStateOf(false) }
    var showLeadMenu by remember { mutableStateOf(false) }
    var showPriorityMenu by remember { mutableStateOf(false) }
    var showRepeatMenu by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var removed by remember { mutableStateOf(false) }

    var lastRecognizedTitle by remember(task.uid) { mutableStateOf<RecognizedDate?>(null) }
    var lastRecognizedBody by remember(task.uid) { mutableStateOf<RecognizedDate?>(null) }
    var debounceJob by remember { mutableStateOf<Job?>(null) }

    val canEditRemind = dueDateTime != null

    fun hasPendingEdits(): Boolean = hasDirtyMeta || title != savedTitle || body != savedBody

    suspend fun flushNow() {
        if (removed || !hasPendingEdits()) return
        val deltaToSend = pendingDelta
        val effectiveTitle = if (title.isBlank()) {
            saveState = "标题为空，保留原标题"
            savedTitle.ifBlank { "未命名事项" }
        } else {
            title
        }
        val bodyToSend = body
        pendingDelta = TaskEditDelta()
        hasDirtyMeta = false
        saveState = "保存中…"

        val res = onSave(task.uid, effectiveTitle, bodyToSend, deltaToSend)
        if (res.isSuccess) {
            savedTitle = effectiveTitle
            savedBody = bodyToSend
            saveState = "已保存"
        } else {
            saveState = res.exceptionOrNull()?.message ?: "保存失败"
        }
    }

    fun scheduleAutoSave() {
        saveState = "编辑中"
        debounceJob?.cancel()
        debounceJob = scope.launch {
            delay(550L)
            flushNow()
        }
    }

    fun applyDue(newDateOnly: LocalDate?, newDateTime: LocalDateTime?) {
        if (!rrule.isNullOrBlank() && newDateTime == null) {
            saveState = "重复任务需保留时间"
            return
        }
        if (dueDateOnly == newDateOnly && dueDateTime == newDateTime) return
        val hadDateTime = dueDateTime != null
        dueDateOnly = newDateOnly
        dueDateTime = newDateTime

        val dueEdit = when {
            newDateTime != null -> DueEdit.DateTime(newDateTime.atZone(zone).toInstant())
            newDateOnly != null -> DueEdit.DateOnly(newDateOnly)
            else -> DueEdit.Clear
        }
        val leadEdit = when {
            newDateTime == null -> {
                leadMinutes = null
                LeadEdit.Disabled
            }
            !hadDateTime -> {
                leadMinutes = defaultLeadMinutes
                LeadEdit.Default
            }
            else -> pendingDelta.lead
        }
        pendingDelta = pendingDelta.copy(due = dueEdit, lead = leadEdit)
        hasDirtyMeta = true
        scheduleAutoSave()
    }

    fun inferDateFromText(text: String, isBody: Boolean) {
        val result = ChineseDateRecognizer.recognize(text)
        val prev = if (isBody) lastRecognizedBody else lastRecognizedTitle
        if (isBody) lastRecognizedBody = result else lastRecognizedTitle = result
        if (result != null && prev != null &&
            prev.dueDate == result.dueDate &&
            prev.dueDateTime == result.dueDateTime &&
            !prev.manual
        ) return
        if (result != null && !result.manual) {
            if (isBody && result.dueDate != null && result.dueDateTime == null && dueDateTime != null) return
            applyDue(result.dueDate, result.dueDateTime)
        } else if (result != null && result.manual) {
            saveState = "请核对时间"
        }
    }

    DisposableEffect(task.uid) {
        onDispose {
            debounceJob?.cancel()
            if (!removed && hasPendingEdits()) {
                val snapTitle = if (title.isBlank()) savedTitle.ifBlank { "未命名事项" } else title
                val snapBody = body
                val snapDelta = pendingDelta
                scope.launch { onSave(task.uid, snapTitle, snapBody, snapDelta) }
            }
        }
    }

    LaunchedEffect(copiedFlash) {
        if (copiedFlash) {
            delay(1400L)
            copiedFlash = false
        }
    }

    ModalBottomSheet(
        onDismissRequest = {
            debounceJob?.cancel()
            scope.launch {
                flushNow()
                onDismiss()
            }
        },
        sheetState = sheetState,
        containerColor = BayColors.Bg,
        dragHandle = null,
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(104.dp)
            ) {
                BaySunriseHeaderArt(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(104.dp),
                    cornerWashLeft = true
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 22.dp, end = 12.dp, top = 16.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(if (task.isCompleted) Color(0xFF80A0A9) else Color(0xFF188A82))
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (task.isCompleted) "已完成" else "待办",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = BayColors.Accent
                        )
                        Spacer(Modifier.weight(1f))
                        IconButton(
                            onClick = {
                                debounceJob?.cancel()
                                scope.launch {
                                    flushNow()
                                    onDismiss()
                                }
                            },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(Icons.Outlined.Close, contentDescription = "关闭", tint = BayColors.Ink, modifier = Modifier.size(20.dp))
                        }
                    }

                    Spacer(Modifier.height(4.dp))
                    val scheduleLabel = TaskGrouping.formatDetailSchedule(dueDateOnly, dueDateTime)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { showDatePicker = true }
                            .padding(horizontal = 4.dp, vertical = 4.dp)
                    ) {
                        Icon(Icons.Outlined.Schedule, contentDescription = null, tint = BayColors.Muted, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("$scheduleLabel  ▾", fontSize = 13.sp, color = Color(0xFF26566B), fontWeight = FontWeight.Medium)
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .heightIn(min = 240.dp, max = 460.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 22.dp)
            ) {
                BasicTextField(
                    value = title,
                    onValueChange = {
                        title = it
                        scheduleAutoSave()
                        inferDateFromText(it, isBody = false)
                    },
                    textStyle = TextStyle(fontSize = 21.sp, fontWeight = FontWeight.Bold, color = BayColors.Ink, lineHeight = 28.sp),
                    cursorBrush = SolidColor(BayColors.Accent),
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(Modifier.height(12.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box {
                        val leadText = if (!canEditRemind) "不提醒" else LEAD_OPTIONS.firstOrNull { it.first == leadMinutes }?.second ?: "提前 ${leadMinutes} 分钟"
                        DetailChip("$leadText  ▾", enabled = canEditRemind) { showLeadMenu = true }
                        DropdownMenu(expanded = showLeadMenu, onDismissRequest = { showLeadMenu = false }, modifier = Modifier.background(BayColors.Bg)) {
                            LEAD_OPTIONS.forEach { (v, lbl) ->
                                DropdownMenuItem(text = { Text(lbl, color = BayColors.Ink) }, onClick = {
                                    leadMinutes = v
                                    pendingDelta = pendingDelta.copy(lead = if (v == null) LeadEdit.Disabled else LeadEdit.Minutes(v))
                                    hasDirtyMeta = true
                                    showLeadMenu = false
                                    scheduleAutoSave()
                                })
                            }
                        }
                    }

                    Box {
                        val pLabel = PRIORITY_OPTIONS.firstOrNull { it.first == priority }?.second ?: "无优先级"
                        val pCol = when (priority) {
                            1 -> Color(0xFFB84436)
                            5 -> Color(0xFFA96510)
                            9 -> Color(0xFF3079B5)
                            else -> Color(0xFF245B6B)
                        }
                        DetailChip("$pLabel  ▾", textColor = pCol) { showPriorityMenu = true }
                        DropdownMenu(expanded = showPriorityMenu, onDismissRequest = { showPriorityMenu = false }, modifier = Modifier.background(BayColors.Bg)) {
                            PRIORITY_OPTIONS.forEach { (v, lbl) ->
                                DropdownMenuItem(text = { Text(lbl, color = BayColors.Ink) }, onClick = {
                                    priority = v
                                    pendingDelta = pendingDelta.copy(priority = v)
                                    hasDirtyMeta = true
                                    showPriorityMenu = false
                                    scheduleAutoSave()
                                })
                            }
                        }
                    }

                    DetailChip(if (pinned) "已置顶" else "置顶", selected = pinned) {
                        pinned = !pinned
                        pendingDelta = pendingDelta.copy(pinned = pinned)
                        hasDirtyMeta = true
                        scheduleAutoSave()
                    }

                    Box {
                        val repLabel = REPEAT_OPTIONS.firstOrNull { it.first == rrule }?.second ?: "不重复"
                        DetailChip("$repLabel  ▾", enabled = dueDateTime != null) { showRepeatMenu = true }
                        DropdownMenu(expanded = showRepeatMenu, onDismissRequest = { showRepeatMenu = false }, modifier = Modifier.background(BayColors.Bg)) {
                            REPEAT_OPTIONS.forEach { (v, lbl) ->
                                DropdownMenuItem(text = { Text(lbl, color = BayColors.Ink) }, onClick = {
                                    rrule = v
                                    pendingDelta = pendingDelta.copy(rruleChanged = true, rrule = v)
                                    hasDirtyMeta = true
                                    showRepeatMenu = false
                                    scheduleAutoSave()
                                })
                            }
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("详细内容", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = BayColors.Muted)
                    Spacer(Modifier.width(10.dp))
                    HorizontalDivider(modifier = Modifier.weight(1f), color = Color(0xFFDFEBEF))
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(7.dp))
                            .background(BayColors.ChipBg)
                            .clickable {
                                body = ChecklistHelper.appendItem(body, "新子项")
                                scheduleAutoSave()
                            }
                            .padding(horizontal = 9.dp, vertical = 4.dp)
                    ) {
                        Text("+ 清单项", fontSize = 11.sp, color = BayColors.Accent, fontWeight = FontWeight.Medium)
                    }
                }
                Spacer(Modifier.height(10.dp))

                val checklistItems = remember(body) { ChecklistHelper.parse(body) }
                if (checklistItems.isNotEmpty()) {
                    val doneCount = checklistItems.count { it.checked }
                    Surface(
                        shape = RoundedCornerShape(11.dp),
                        color = Color(0xFFF2F8FA),
                        border = BorderStroke(1.dp, Color(0xFFDCEAF0)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "子项清单  $doneCount/${checklistItems.size}",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = BayColors.Accent
                            )
                            checklistItems.forEach { item ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(7.dp))
                                        .clickable {
                                            body = ChecklistHelper.toggleLine(body, item.lineIndex)
                                            scheduleAutoSave()
                                        }
                                        .padding(vertical = 2.dp)
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .size(20.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(if (item.checked) BayColors.Accent else Color.White)
                                            .border(
                                                width = if (item.checked) 0.dp else 1.5.dp,
                                                color = if (item.checked) Color.Transparent else Color(0xFF8FAEBB),
                                                shape = RoundedCornerShape(6.dp)
                                            )
                                    ) {
                                        if (item.checked) {
                                            Icon(
                                                imageVector = Icons.Outlined.Check,
                                                contentDescription = null,
                                                tint = Color.White,
                                                modifier = Modifier.size(14.dp)
                                            )
                                        }
                                    }
                                    Spacer(Modifier.width(9.dp))
                                    Text(
                                        text = item.label.ifEmpty { "（空白项）" },
                                        fontSize = 14.sp,
                                        color = if (item.checked) BayColors.Muted else BayColors.Ink,
                                        textDecoration = if (item.checked) TextDecoration.LineThrough else TextDecoration.None,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                }

                BasicTextField(
                    value = body,
                    onValueChange = {
                        body = it
                        scheduleAutoSave()
                        inferDateFromText(it, isBody = true)
                    },
                    textStyle = TextStyle(fontSize = 15.sp, color = BayColors.Ink, lineHeight = 23.sp),
                    cursorBrush = SolidColor(BayColors.Accent),
                    decorationBox = { inner ->
                        if (body.isEmpty()) Text("添加详细说明、会议通知或备注（停顿半秒自动保存）…", fontSize = 14.sp, color = Color(0xFF9CB0BB))
                        inner()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 140.dp)
                )
                Spacer(Modifier.height(16.dp))
            }

            HorizontalDivider(modifier = Modifier.padding(horizontal = 22.dp), color = Color(0xFFDDE9ED))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (body.isNotBlank()) {
                    Text(
                        text = if (copiedFlash) "已复制" else "复制正文",
                        fontSize = 13.sp,
                        color = Color(0xFF497382),
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("日笺正文", body))
                                copiedFlash = true
                            }
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                    )
                }
                Spacer(Modifier.weight(1f))
                if (saveState.isNotEmpty()) {
                    Text(saveState, fontSize = 12.sp, color = BayColors.Muted, modifier = Modifier.padding(end = 12.dp))
                }
                Text(
                    text = "删除",
                    fontSize = 14.sp,
                    color = Color(0xFFAF5143),
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { showDeleteConfirm = true }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }
    }

    if (showDatePicker) {
        Dialog(onDismissRequest = { showDatePicker = false }) {
            Surface(shape = RoundedCornerShape(18.dp), color = BayColors.Bg, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(18.dp)) {
                    BayDateTimePickerContent(
                        initialDate = dueDateOnly,
                        initialDateTime = dueDateTime,
                        allowClear = true,
                        isRepeating = !rrule.isNullOrBlank(),
                        onSelect = { d, dt -> applyDue(d, dt) },
                        onClear = {
                            applyDue(null, null)
                            showDatePicker = false
                        }
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        Button(
                            onClick = { showDatePicker = false },
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = BayColors.Accent),
                            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp)
                        ) { Text("完成", fontSize = 14.sp) }
                    }
                }
            }
        }
    }

    if (showDeleteConfirm) {
        DeleteConfirmDialog(
            title = title.ifBlank { task.summary },
            repeating = !rrule.isNullOrBlank(),
            onCancel = { showDeleteConfirm = false },
            onConfirm = {
                removed = true
                debounceJob?.cancel()
                showDeleteConfirm = false
                onDelete(task.uid)
            }
        )
    }
}

@Composable
private fun DetailChip(
    text: String,
    selected: Boolean = false,
    enabled: Boolean = true,
    textColor: Color = Color(0xFF245B6B),
    onClick: () -> Unit
) {
    val bg = if (selected) BayColors.Accent else BayColors.ChipBg
    val fg = when {
        !enabled -> Color(0xFF69818A)
        selected -> Color.White
        else -> textColor
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(bg)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 7.dp)
    ) {
        Text(text, fontSize = 13.sp, color = fg, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1)
    }
}

@Composable
fun DeleteConfirmDialog(
    title: String,
    repeating: Boolean,
    onCancel: () -> Unit,
    onConfirm: () -> Unit
) {
    Dialog(onDismissRequest = onCancel) {
        Surface(shape = RoundedCornerShape(18.dp), color = BayColors.Bg, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (repeating) "删除重复事项？" else "删除这条事项？", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = BayColors.Ink)
                Text(title.replace("\n", " "), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = BayColors.Accent, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    if (repeating) "删除后，所有同步设备都会移除这条事项、正文和后续重复安排。" else "这条事项和正文将从所有同步设备中删除。",
                    fontSize = 14.sp,
                    color = Color(0xFF425E71),
                    lineHeight = 20.sp
                )
                Spacer(Modifier.height(6.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Button(
                        onClick = onCancel,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = BayColors.ChipBg, contentColor = Color(0xFF215B69))
                    ) { Text("取消") }
                    Spacer(Modifier.width(10.dp))
                    Button(
                        onClick = onConfirm,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = BayColors.Danger, contentColor = Color.White)
                    ) { Text("删除") }
                }
            }
        }
    }
}
