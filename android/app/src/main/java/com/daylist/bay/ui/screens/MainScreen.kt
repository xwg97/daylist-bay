package com.daylist.bay.ui.screens

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.daylist.bay.ui.MainUiState
import com.daylist.bay.ui.TaskRowUi
import com.daylist.bay.ui.components.BaySunriseHeaderArt
import com.daylist.bay.ui.theme.BayColors
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    state: MainUiState,
    onRefresh: () -> Unit,
    onToggleSearch: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSearchFilterChange: (String) -> Unit,
    onOpenSync: () -> Unit,
    onOpenSettings: () -> Unit,
    onToggleComplete: (String) -> Unit,
    onTogglePin: (String) -> Unit,
    onDeleteTask: (String) -> Unit,
    onOpenDetail: (String) -> Unit,
    onToggleHistory: () -> Unit,
    onUndo: () -> Unit,
    onQuickInputChange: (String) -> Unit,
    onIgnoreRecognizedDate: () -> Unit,
    onOpenTimedAdd: () -> Unit,
    onSubmitQuickAdd: () -> Unit,
    onAcceptClipboard: () -> Unit,
    onDismissClipboard: () -> Unit,
    onDismissFeedback: () -> Unit
) {
    val focusRequester = remember { FocusRequester() }
    val mainListState = rememberLazyListState()
    val searchListState = rememberLazyListState()

    LaunchedEffect(state.focusQuickAddSignal) {
        if (state.focusQuickAddSignal > 0) {
            delay(180L)
            runCatching { focusRequester.requestFocus() }
        }
    }

    LaunchedEffect(state.feedbackMessage) {
        if (state.feedbackMessage != null) {
            delay(4000L)
            onDismissFeedback()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BayColors.Bg)
    ) {
        // Bay Sunrise Header matching Windows DayListBay2
        Box(
            modifier = Modifier
                .fillMaxWidth()
        ) {
            BaySunriseHeaderArt(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(178.dp),
                cornerWashLeft = true
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(start = 20.dp, end = 10.dp, top = 8.dp, bottom = 12.dp)
            ) {
                // Row 1: App title + status dot + status message + top-right actions
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "日笺",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = BayColors.Ink
                    )
                    Spacer(Modifier.width(9.dp))
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(if (state.syncStatus.isError) BayColors.Hot else BayColors.StatusOk)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = state.syncStatus.message,
                        fontSize = 12.sp,
                        color = if (state.syncStatus.isError) BayColors.Hot else BayColors.HeaderStatus,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )

                    IconButton(onClick = onToggleSearch, modifier = Modifier.size(34.dp)) {
                        Icon(
                            imageVector = Icons.Outlined.Search,
                            contentDescription = "搜索与筛选",
                            tint = if (state.searchOpen) BayColors.Accent else BayColors.Ink,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    IconButton(onClick = onRefresh, modifier = Modifier.size(34.dp)) {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = "刷新同步",
                            tint = BayColors.Ink,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    IconButton(onClick = onOpenSync, modifier = Modifier.size(34.dp)) {
                        Icon(
                            imageVector = if (state.syncStatus.isCloud) Icons.Outlined.Cloud else Icons.Outlined.CloudOff,
                            contentDescription = "多端同步与扫码配对",
                            tint = if (state.syncStatus.isCloud) BayColors.Accent else BayColors.Ink,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    IconButton(onClick = onOpenSettings, modifier = Modifier.size(34.dp)) {
                        Icon(
                            imageVector = Icons.Outlined.Settings,
                            contentDescription = "设置",
                            tint = BayColors.Ink,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))

                // Row 2: Big Date + Undo button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = state.headerDateLabel,
                            fontSize = 28.sp,
                            fontWeight = FontWeight.Bold,
                            color = BayColors.Ink
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = "${state.headerWeekdayLabel}    ${state.grouped.visiblePendingCount} 项待办",
                            fontSize = 13.sp,
                            color = BayColors.HeaderSub
                        )
                    }

                    AnimatedVisibility(visible = state.undoCandidate != null) {
                        val undoLabel = state.undoCandidate?.label ?: "已完成"
                        Surface(
                            shape = RoundedCornerShape(11.dp),
                            color = BayColors.Accent,
                            modifier = Modifier
                                .padding(end = 10.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .clickable(onClick = onUndo)
                        ) {
                            Text(
                                text = "$undoLabel  ·  撤销",
                                fontSize = 12.sp,
                                color = Color.White,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                            )
                        }
                    }
                }
            }
        }

        // Inline search & filter bar
        AnimatedVisibility(visible = state.searchOpen) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(BayColors.InputBg)
                        .border(1.dp, BayColors.Border, RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Outlined.Search, contentDescription = null, tint = BayColors.Muted, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Box(modifier = Modifier.weight(1f)) {
                        if (state.searchQuery.isEmpty()) {
                            Text("搜索…", fontSize = 14.sp, color = BayColors.Muted)
                        }
                        BasicTextField(
                            value = state.searchQuery,
                            onValueChange = onSearchQueryChange,
                            singleLine = true,
                            textStyle = TextStyle(fontSize = 14.sp, color = BayColors.Ink),
                            cursorBrush = SolidColor(BayColors.Accent),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (state.searchQuery.isNotEmpty()) {
                        Icon(
                            Icons.Outlined.Close,
                            contentDescription = "清空",
                            tint = BayColors.Muted,
                            modifier = Modifier
                                .size(18.dp)
                                .clickable { onSearchQueryChange("") }
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf("all" to "全部", "pinned" to "置顶", "dated" to "有日期", "notes" to "含正文", "done" to "已完成").forEach { (k, label) ->
                        val active = state.searchFilter == k
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (active) BayColors.Accent else BayColors.ChipBg)
                                .clickable { onSearchFilterChange(k) }
                                .padding(horizontal = 11.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = label,
                                fontSize = 12.sp,
                                color = if (active) Color.White else BayColors.ChipFg,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                            )
                        }
                    }
                }
            }
        }

        // Virtualized task list with pull-to-refresh
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            PullToRefreshBox(
                isRefreshing = state.syncStatus.syncing,
                onRefresh = onRefresh,
                modifier = Modifier.fillMaxSize()
            ) {
                val filtering = state.searchOpen && (state.searchQuery.isNotBlank() || state.searchFilter != "all")
                val grouped = state.grouped
                val isEmptyAll = !filtering && grouped.thisWeek.isEmpty() && grouped.todo.isEmpty() && grouped.completed.isEmpty()

                if (filtering) {
                    if (state.searchResults.isEmpty()) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text("未找到匹配的待办", fontSize = 15.sp, color = BayColors.Muted, fontWeight = FontWeight.Medium)
                        }
                    } else {
                        LazyColumn(
                            state = searchListState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 14.dp)
                        ) {
                            item(key = "header_search", contentType = "header") {
                                GroupHeader(title = "搜索结果", count = state.searchResults.size)
                            }
                            items(
                                items = state.searchResults,
                                key = { "srch_${it.uid}" },
                                contentType = { "task" }
                            ) { row ->
                                SwipeableTaskRow(
                                    row = row,
                                    fontSizeSp = state.settings.fontSizeSp,
                                    onToggleComplete = onToggleComplete,
                                    onTogglePin = onTogglePin,
                                    onDeleteTask = onDeleteTask,
                                    onClick = onOpenDetail
                                )
                            }
                        }
                    }
                } else if (isEmptyAll) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (state.allTasksCount > 0) "已隐藏无日期任务" else "还没有待办",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = BayColors.Ink
                        )
                    }
                } else {
                    LazyColumn(
                        state = mainListState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 14.dp)
                    ) {
                        if (grouped.thisWeek.isNotEmpty()) {
                            item(key = "header_week", contentType = "header") {
                                GroupHeader(title = "本周", count = grouped.thisWeek.size)
                            }
                            items(
                                items = grouped.thisWeek,
                                key = { it.uid },
                                contentType = { "task" }
                            ) { row ->
                                SwipeableTaskRow(
                                    row = row,
                                    fontSizeSp = state.settings.fontSizeSp,
                                    onToggleComplete = onToggleComplete,
                                    onTogglePin = onTogglePin,
                                    onDeleteTask = onDeleteTask,
                                    onClick = onOpenDetail
                                )
                            }
                        }

                        if (grouped.todo.isNotEmpty()) {
                            item(key = "header_todo", contentType = "header") {
                                if (grouped.thisWeek.isNotEmpty()) Spacer(Modifier.height(10.dp))
                                GroupHeader(title = "未完成", count = grouped.todo.size)
                            }
                            items(
                                items = grouped.todo,
                                key = { it.uid },
                                contentType = { "task" }
                            ) { row ->
                                SwipeableTaskRow(
                                    row = row,
                                    fontSizeSp = state.settings.fontSizeSp,
                                    onToggleComplete = onToggleComplete,
                                    onTogglePin = onTogglePin,
                                    onDeleteTask = onDeleteTask,
                                    onClick = onOpenDetail
                                )
                            }
                        }

                        if (grouped.completed.isNotEmpty()) {
                            item(key = "header_completed_toggle", contentType = "toggle") {
                                Spacer(Modifier.height(10.dp))
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable(onClick = onToggleHistory)
                                        .padding(horizontal = 6.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = if (state.historyExpanded) {
                                            "▾  收起已完成   ${grouped.completed.size}"
                                        } else {
                                            "▸  查看已完成   ${grouped.completed.size}"
                                        },
                                        fontSize = 13.sp,
                                        color = BayColors.Muted,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }

                            if (state.historyExpanded) {
                                items(
                                    items = grouped.completed,
                                    key = { "done_${it.uid}" },
                                    contentType = { "task" }
                                ) { row ->
                                    SwipeableTaskRow(
                                        row = row,
                                        fontSizeSp = state.settings.fontSizeSp,
                                        onToggleComplete = onToggleComplete,
                                        onTogglePin = onTogglePin,
                                        onDeleteTask = onDeleteTask,
                                        onClick = onOpenDetail
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Floating toast banner matching Windows `tip`
            androidx.compose.animation.AnimatedVisibility(
                visible = state.feedbackMessage != null,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = BayColors.ToastBg,
                    shadowElevation = 2.dp
                ) {
                    Text(
                        text = state.feedbackMessage.orEmpty(),
                        color = BayColors.ToastFg,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)
                    )
                }
            }
        }

        // Bottom Quick-Add dock with Chinese date recognition bar
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(BayColors.Bg)
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val rec = state.recognizedDate
            AnimatedVisibility(visible = rec != null) {
                if (rec != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(9.dp))
                                .background(BayColors.DateHintBg)
                                .clickable(onClick = onOpenTimedAdd)
                                .padding(horizontal = 12.dp, vertical = 7.dp)
                        ) {
                            Text(
                                text = rec.label,
                                fontSize = 12.sp,
                                color = if (rec.manual) BayColors.ManualWarn else BayColors.Accent,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(BayColors.DateHintBg)
                                .clickable(onClick = onIgnoreRecognizedDate),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = "忽略识别日期",
                                tint = BayColors.ChipFg,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }

            val clipBanner = state.clipboardBanner
            AnimatedVisibility(visible = clipBanner != null && rec == null) {
                if (clipBanner != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(BayColors.Card)
                            .border(1.dp, BayColors.Border, RoundedCornerShape(10.dp))
                            .padding(start = 12.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "剪贴板：${clipBanner.title}",
                            fontSize = 12.sp,
                            color = BayColors.Ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(7.dp))
                                .background(BayColors.Accent)
                                .clickable(onClick = onAcceptClipboard)
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = "提取",
                                fontSize = 12.sp,
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .clip(RoundedCornerShape(7.dp))
                                .clickable(onClick = onDismissClipboard),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = "忽略剪贴板",
                                tint = BayColors.Muted,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                }
            }

            // Rounded input capsule matching Windows DayListBay2
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(15.dp))
                    .background(BayColors.InputBg)
                    .border(1.dp, BayColors.Border, RoundedCornerShape(15.dp))
                    .padding(start = 14.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BasicTextField(
                    value = state.quickInput,
                    onValueChange = onQuickInputChange,
                    textStyle = TextStyle(
                        fontSize = 15.sp,
                        color = BayColors.Ink
                    ),
                    singleLine = true,
                    cursorBrush = SolidColor(BayColors.Accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { onSubmitQuickAdd() }),
                    decorationBox = { inner ->
                        Box(modifier = Modifier.padding(vertical = 8.dp)) {
                            if (state.quickInput.isEmpty()) {
                                Text(
                                    text = "添加待办…",
                                    fontSize = 14.sp,
                                    color = BayColors.Muted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            inner()
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(focusRequester)
                )

                IconButton(
                    onClick = onOpenTimedAdd,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Schedule,
                        contentDescription = "安排时间与重复",
                        tint = BayColors.Ink,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Spacer(Modifier.width(2.dp))

                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(BayColors.Accent)
                        .clickable(onClick = onSubmitQuickAdd),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ArrowUpward,
                        contentDescription = "添加待办",
                        tint = Color.White,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun GroupHeader(title: String, count: Int) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            color = BayColors.Accent
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = count.toString(),
            fontSize = 12.sp,
            color = BayColors.Muted
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeableTaskRow(
    row: TaskRowUi,
    fontSizeSp: Int,
    onToggleComplete: (String) -> Unit,
    onTogglePin: (String) -> Unit,
    onDeleteTask: (String) -> Unit,
    onClick: (String) -> Unit
) {
    val dismissState = rememberSwipeToDismissBoxState(
        confirmValueChange = { target ->
            when (target) {
                SwipeToDismissBoxValue.StartToEnd -> {
                    onTogglePin(row.uid)
                    false
                }
                SwipeToDismissBoxValue.EndToStart -> {
                    onDeleteTask(row.uid)
                    true
                }
                SwipeToDismissBoxValue.Settled -> false
            }
        }
    )

    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromStartToEnd = true,
        enableDismissFromEndToStart = true,
        backgroundContent = {
            val dir = dismissState.dismissDirection
            if (dir == SwipeToDismissBoxValue.Settled) {
                Spacer(Modifier.fillMaxSize())
            } else if (dir == SwipeToDismissBoxValue.StartToEnd) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(10.dp))
                        .background(BayColors.ChipBg)
                        .padding(horizontal = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Start
                ) {
                    Icon(
                        imageVector = Icons.Outlined.PushPin,
                        contentDescription = null,
                        tint = BayColors.Accent,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (row.pinned) "取消置顶" else "置顶",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = BayColors.Accent
                    )
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(10.dp))
                        .background(BayColors.DangerBg)
                        .padding(horizontal = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.End
                ) {
                    Text(
                        text = "删除",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = BayColors.Hot
                    )
                    Spacer(Modifier.width(6.dp))
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = null,
                        tint = BayColors.Hot,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    ) {
        TaskRowItem(
            row = row,
            fontSizeSp = fontSizeSp,
            onToggleComplete = onToggleComplete,
            onClick = onClick
        )
    }
}

@Composable
private fun TaskRowItem(
    row: TaskRowUi,
    fontSizeSp: Int,
    onToggleComplete: (String) -> Unit,
    onClick: (String) -> Unit
) {
    val prioColor = if (!row.isCompleted) BayColors.priorityColor(row.priority) else null
    val borderColor = prioColor ?: BayColors.CircleBorder
    val fillColor = prioColor?.copy(alpha = 0.10f) ?: Color.Transparent
    val strokeDp = if (prioColor != null) 2.dp else 1.5.dp
    val dividerColor = BayColors.Divider
    val completedCheckBg = BayColors.CompletedCheckBg

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(BayColors.Bg)
            .clickable { onClick(row.uid) }
            .drawBehind {
                val y = size.height - 0.8.dp.toPx() * 0.5f
                drawLine(
                    color = dividerColor,
                    start = Offset(42.dp.toPx(), y),
                    end = Offset(size.width - 6.dp.toPx(), y),
                    strokeWidth = 0.8.dp.toPx()
                )
            }
            .padding(horizontal = 6.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Lightweight checkbox drawn via drawBehind (no extra Box/clip layers)
        Box(
            modifier = Modifier
                .size(30.dp)
                .clickable { onToggleComplete(row.uid) }
                .drawBehind {
                    val radius = 10.dp.toPx()
                    if (row.isCompleted) {
                        drawCircle(color = completedCheckBg, radius = radius)
                    } else {
                        if (fillColor != Color.Transparent) {
                            drawCircle(color = fillColor, radius = radius)
                        }
                        drawCircle(
                            color = borderColor,
                            radius = radius - strokeDp.toPx() * 0.5f,
                            style = Stroke(width = strokeDp.toPx())
                        )
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            if (row.isCompleted) {
                Icon(
                    imageVector = Icons.Outlined.Check,
                    contentDescription = "恢复待办",
                    tint = Color.White,
                    modifier = Modifier.size(14.dp)
                )
            }
        }

        Spacer(Modifier.width(8.dp))

        Text(
            text = row.displayTitle,
            fontSize = fontSizeSp.sp,
            fontWeight = if (row.pinned && !row.isCompleted) FontWeight.Bold else FontWeight.Normal,
            color = when {
                row.isCompleted -> BayColors.CompletedText
                row.pinned -> BayColors.PinnedText
                else -> BayColors.Ink
            },
            textDecoration = if (row.isCompleted) TextDecoration.LineThrough else TextDecoration.None,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )

        if (row.checklistBadge.isNotEmpty()) {
            Spacer(Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (row.isCompleted) BayColors.DisabledBg else BayColors.BadgeBg)
                    .padding(horizontal = 5.dp, vertical = 1.dp)
            ) {
                Text(
                    text = row.checklistBadge,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (row.isCompleted) BayColors.CompletedText else BayColors.BadgeFg,
                    maxLines = 1
                )
            }
        } else if (row.hasNote) {
            Spacer(Modifier.width(6.dp))
            Icon(
                imageVector = Icons.Outlined.Description,
                contentDescription = null,
                tint = (if (row.isCompleted) BayColors.CompletedText else BayColors.Muted).copy(alpha = 0.65f),
                modifier = Modifier.size(13.dp)
            )
        }

        if (row.hasRepeat) {
            Spacer(Modifier.width(6.dp))
            Icon(
                imageVector = Icons.Outlined.Repeat,
                contentDescription = "重复",
                tint = if (row.isCompleted) BayColors.CompletedText else BayColors.Muted,
                modifier = Modifier.size(14.dp)
            )
        }

        if (row.stamp.isNotEmpty()) {
            Spacer(Modifier.width(8.dp))
            Text(
                text = row.stamp,
                fontSize = (fontSizeSp - 2).coerceIn(12, 14).sp,
                fontWeight = FontWeight.SemiBold,
                color = when {
                    row.isCompleted -> BayColors.CompletedText
                    row.isOverdue -> BayColors.Hot
                    else -> BayColors.Muted
                },
                maxLines = 1
            )
        }
    }
}
