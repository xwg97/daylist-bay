package com.daylist.bay.ui.screens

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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.daylist.bay.data.local.TaskEntity
import com.daylist.bay.domain.SharedTextDraft
import com.daylist.bay.domain.TaskGrouping
import com.daylist.bay.ui.components.BayDateTimePickerContent
import com.daylist.bay.ui.components.BayPillButton
import com.daylist.bay.ui.theme.BayColors
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SharedTextSheet(
    draft: SharedTextDraft,
    onConfirm: (title: String, body: String, dueDate: LocalDate?, dueDateTime: LocalDateTime?) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var title by remember(draft) { mutableStateOf(draft.title) }
    var body by remember(draft) { mutableStateOf(draft.body) }
    var dueDate by remember(draft) { mutableStateOf(draft.recognized?.dueDate) }
    var dueDateTime by remember(draft) { mutableStateOf(draft.recognized?.dueDateTime) }
    var showPicker by remember { mutableStateOf(false) }

    val hasDue = dueDate != null || dueDateTime != null
    val scheduleText = TaskGrouping.formatDetailSchedule(dueDate, dueDateTime)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = BayColors.Bg,
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "新建待办",
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
                color = BayColors.Ink
            )

            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text("标题") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = BayColors.Accent,
                    unfocusedBorderColor = BayColors.Border,
                    focusedContainerColor = BayColors.Surface,
                    unfocusedContainerColor = BayColors.Surface,
                    focusedTextColor = BayColors.Ink,
                    unfocusedTextColor = BayColors.Ink,
                    focusedLabelColor = BayColors.Accent,
                    unfocusedLabelColor = BayColors.Muted,
                    cursorColor = BayColors.Accent
                ),
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(9.dp),
                    color = if (hasDue) BayColors.ChipBg else BayColors.InputBg,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(9.dp))
                        .clickable { showPicker = true }
                ) {
                    Text(
                        text = "$scheduleText  ▾",
                        fontSize = 13.sp,
                        color = if (hasDue) BayColors.Accent else BayColors.Muted,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                    )
                }
                if (hasDue) {
                    Spacer(Modifier.width(8.dp))
                    BayPillButton(
                        text = "清除",
                        onClick = {
                            dueDate = null
                            dueDateTime = null
                        }
                    )
                }
            }

            OutlinedTextField(
                value = body,
                onValueChange = { body = it },
                label = { Text("正文") },
                minLines = 3,
                maxLines = 6,
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = BayColors.Accent,
                    unfocusedBorderColor = BayColors.Border,
                    focusedContainerColor = BayColors.Surface,
                    unfocusedContainerColor = BayColors.Surface,
                    focusedTextColor = BayColors.Ink,
                    unfocusedTextColor = BayColors.Ink,
                    focusedLabelColor = BayColors.Accent,
                    unfocusedLabelColor = BayColors.Muted,
                    cursorColor = BayColors.Accent
                ),
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                BayPillButton(
                    text = "取消",
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = {
                        onConfirm(title.trim(), body.trim(), dueDate, dueDateTime)
                    },
                    enabled = title.isNotBlank(),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = BayColors.Accent),
                    modifier = Modifier
                        .weight(1.4f)
                        .height(42.dp)
                ) {
                    Text("保存", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }

    if (showPicker) {
        Dialog(onDismissRequest = { showPicker = false }) {
            Surface(shape = RoundedCornerShape(18.dp), color = BayColors.Bg, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(18.dp)) {
                    BayDateTimePickerContent(
                        initialDate = dueDate,
                        initialDateTime = dueDateTime,
                        allowClear = true,
                        isRepeating = false,
                        onSelect = { d, dt ->
                            dueDate = d
                            dueDateTime = dt
                        },
                        onClear = {
                            dueDate = null
                            dueDateTime = null
                            showPicker = false
                        }
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        Button(
                            onClick = { showPicker = false },
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = BayColors.Accent),
                            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp)
                        ) { Text("完成", fontSize = 14.sp) }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrashSheet(
    deletedTasks: List<TaskEntity>,
    onRestore: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val fmt = remember { DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = BayColors.Bg,
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "回收站",
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    color = BayColors.Ink,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "${deletedTasks.size} 条",
                    fontSize = 13.sp,
                    color = BayColors.Muted
                )
            }

            if (deletedTasks.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("回收站是空的", fontSize = 14.sp, color = BayColors.Muted)
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(deletedTasks, key = { it.uid }) { task ->
                        val delTime = task.deletedEpochMillis?.let {
                            Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(fmt)
                        } ?: ""
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = BayColors.Card,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = task.summary,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = BayColors.Ink,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (delTime.isNotEmpty()) {
                                        Text(
                                            text = delTime,
                                            fontSize = 11.sp,
                                            color = BayColors.Muted
                                        )
                                    }
                                }
                                Spacer(Modifier.width(10.dp))
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(BayColors.Accent)
                                        .clickable { onRestore(task.uid) }
                                        .padding(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Text("恢复", fontSize = 12.sp, color = Color.White, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
