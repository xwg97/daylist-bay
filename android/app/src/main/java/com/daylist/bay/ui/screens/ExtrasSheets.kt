package com.daylist.bay.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import com.daylist.bay.data.local.TaskEntity
import com.daylist.bay.domain.SharedTextDraft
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
    var keepDate by remember(draft) { mutableStateOf(draft.recognized != null) }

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
                text = "从分享文本新建待办",
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
                color = BayColors.Ink
            )

            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text("提取标题") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = BayColors.Accent,
                    unfocusedBorderColor = BayColors.Border,
                    focusedContainerColor = Color.White,
                    unfocusedContainerColor = Color.White
                ),
                modifier = Modifier.fillMaxWidth()
            )

            if (draft.recognized != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(9.dp),
                        color = if (keepDate) BayColors.ChipBg else Color(0xFFF0F4F6),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = if (keepDate) "识别时间：${draft.recognized.label}" else "已忽略识别时间",
                            fontSize = 13.sp,
                            color = if (keepDate) BayColors.Accent else BayColors.Muted,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    BayPillButton(
                        text = if (keepDate) "忽略时间" else "恢复时间",
                        onClick = { keepDate = !keepDate }
                    )
                }
            }

            OutlinedTextField(
                value = body,
                onValueChange = { body = it },
                label = { Text("正文（保留通知原文）") },
                minLines = 3,
                maxLines = 6,
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = BayColors.Accent,
                    unfocusedBorderColor = BayColors.Border,
                    focusedContainerColor = Color.White,
                    unfocusedContainerColor = Color.White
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
                        val rec = if (keepDate) draft.recognized else null
                        onConfirm(title.trim(), body.trim(), rec?.dueDate, rec?.dueDateTime)
                    },
                    enabled = title.isNotBlank(),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = BayColors.Accent),
                    modifier = Modifier
                        .weight(1.4f)
                        .height(42.dp)
                ) {
                    Text("保存待办", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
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
                    text = "最近删除（回收站）",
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
            Text(
                text = "点击「恢复」可将误删的待办重新放回列表并同步到电脑端。",
                fontSize = 12.sp,
                color = BayColors.Muted
            )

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
                            color = Color(0xFFF3F8FA),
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
                                            text = "删除于 $delTime",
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
