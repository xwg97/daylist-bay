package com.daylist.bay.ui.screens

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.daylist.bay.data.prefs.UserSettings
import com.daylist.bay.ui.components.BayPillButton
import com.daylist.bay.ui.theme.BayColors
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(
    settings: UserSettings,
    deletedCount: Int,
    onUpdate: ((UserSettings) -> UserSettings) -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onOpenTrash: () -> Unit,
    onExportJson: () -> Unit,
    onExportIcs: () -> Unit,
    onImportJson: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedTab by remember { mutableIntStateOf(0) }
    val tabs = listOf("清单", "提醒与保活", "外观与同步")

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
                .padding(bottom = 24.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "日笺设置",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = BayColors.Ink
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = "仅此手机",
                    fontSize = 12.sp,
                    color = BayColors.Muted
                )
            }

            Spacer(Modifier.height(14.dp))

            // Segmented Tabs
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                tabs.forEachIndexed { idx, label ->
                    BayPillButton(
                        text = label,
                        selected = selectedTab == idx,
                        modifier = Modifier.weight(1f),
                        onClick = { selectedTab = idx }
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                when (selectedTab) {
                    0 -> ListSettingsSection(settings, onUpdate)
                    1 -> ReminderAndOriginOsSection(
                        context = context,
                        settings = settings,
                        onUpdate = onUpdate,
                        onRequestNotificationPermission = onRequestNotificationPermission
                    )
                    else -> AppearanceAndSyncSection(
                        settings = settings,
                        deletedCount = deletedCount,
                        onUpdate = onUpdate,
                        onOpenTrash = onOpenTrash,
                        onExportJson = onExportJson,
                        onExportIcs = onExportIcs,
                        onImportJson = onImportJson
                    )
                }
            }
        }
    }
}

@Composable
private fun ListSettingsSection(
    settings: UserSettings,
    onUpdate: ((UserSettings) -> UserSettings) -> Unit
) {
    SettingToggleRow(
        title = "单列本周事项",
        hint = "本周从周一到周日，其他待办归入未完成",
        checked = settings.groupByWeek,
        onCheckedChange = { checked -> onUpdate { it.copy(groupByWeek = checked) } }
    )
    SettingDropdownRow(
        title = "排序方式",
        hint = "置顶项始终排在组内最前",
        options = listOf(0 to "时间从早到晚", 1 to "时间从晚到早", 2 to "按标题排序"),
        selectedValue = settings.sortOrder,
        onSelect = { order -> onUpdate { it.copy(sortOrder = order) } }
    )
    SettingToggleRow(
        title = "隐藏未定时间的任务",
        hint = "只影响显示，不会删除任务或停止同步",
        checked = settings.hideUndated,
        onCheckedChange = { checked -> onUpdate { it.copy(hideUndated = checked) } }
    )
}

@SuppressLint("BatteryLife")
@Composable
private fun ReminderAndOriginOsSection(
    context: Context,
    settings: UserSettings,
    onUpdate: ((UserSettings) -> UserSettings) -> Unit,
    onRequestNotificationPermission: () -> Unit
) {
    SettingToggleRow(
        title = "提醒声音",
        hint = "关闭声音后仍显示横幅与锁屏通知",
        checked = settings.soundEnabled,
        onCheckedChange = { checked -> onUpdate { it.copy(soundEnabled = checked) } }
    )
    SettingDropdownRow(
        title = "默认提前提醒",
        hint = "用于未单独设置提前量的定时任务",
        options = listOf(
            0 to "到点提醒",
            5 to "提前 5 分钟",
            10 to "提前 10 分钟",
            15 to "提前 15 分钟",
            30 to "提前 30 分钟",
            60 to "提前 1 小时"
        ),
        selectedValue = settings.defaultLeadMinutes,
        onSelect = { lead -> onUpdate { it.copy(defaultLeadMinutes = lead) } }
    )
    SettingDropdownRow(
        title = "稍后提醒",
        hint = "点击通知栏“稍后提醒”按钮后的延迟",
        options = listOf(
            5 to "5 分钟",
            10 to "10 分钟",
            15 to "15 分钟",
            30 to "30 分钟",
            60 to "1 小时"
        ),
        selectedValue = settings.snoozeMinutes,
        onSelect = { min -> onUpdate { it.copy(snoozeMinutes = min) } }
    )

    Spacer(Modifier.height(14.dp))

    // OriginOS 7 / vivo reliability self-check card
    val hasNotifPerm = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    val hasExactAlarm = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
    val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    val ignoringBattery = pm.isIgnoringBatteryOptimizations(context.packageName)

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = BayColors.InputBg,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "OriginOS 7 锁屏提醒防延迟体检",
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = BayColors.Ink
            )
            CheckItemRow(
                label = "通知与锁屏显示权限",
                ok = hasNotifPerm,
                actionLabel = if (hasNotifPerm) "通知设置" else "去开启",
                onAction = {
                    if (!hasNotifPerm) {
                        onRequestNotificationPermission()
                    } else {
                        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                        }
                        runCatching { context.startActivity(intent) }
                    }
                }
            )
            CheckItemRow(
                label = "精准闹钟权限（到点唤醒）",
                ok = hasExactAlarm,
                actionLabel = if (hasExactAlarm) "已允许" else "去授权",
                onAction = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                            data = Uri.parse("package:${context.packageName}")
                        }
                        runCatching { context.startActivity(intent) }
                    }
                }
            )
            CheckItemRow(
                label = "后台高耗电 / 电池不优化",
                ok = ignoringBattery,
                actionLabel = if (ignoringBattery) "已放行" else "去放行",
                onAction = {
                    val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                        data = Uri.parse("package:${context.packageName}")
                    }
                    runCatching { context.startActivity(intent) }
                }
            )
            Text(
                text = "vivo 手机建议在「应用详情 → 权限与耗电」中允许“自启动”和“允许后台高耗电”，并在通知管理中打开“锁屏通知”。",
                fontSize = 12.sp,
                color = BayColors.Muted,
                lineHeight = 17.sp
            )
            BayPillButton(
                text = "打开本应用系统详情页",
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.parse("package:${context.packageName}")
                    }
                    runCatching { context.startActivity(intent) }
                }
            )
        }
    }
}

@Composable
private fun AppearanceAndSyncSection(
    settings: UserSettings,
    deletedCount: Int,
    onUpdate: ((UserSettings) -> UserSettings) -> Unit,
    onOpenTrash: () -> Unit,
    onExportJson: () -> Unit,
    onExportIcs: () -> Unit,
    onImportJson: () -> Unit
) {
    SettingSliderRow(
        title = "列表字号",
        hint = "调整任务标题和时间的大小",
        valueText = "${settings.fontSizeSp} sp",
        value = settings.fontSizeSp.toFloat(),
        range = 13f..19f,
        steps = 5,
        onValueChangeFinished = { v -> onUpdate { it.copy(fontSizeSp = v.roundToInt()) } }
    )
    SettingSliderRow(
        title = "桌面小组件不透明度",
        hint = "降低后可透出手机桌面壁纸，调整后立即生效",
        valueText = "${settings.widgetOpacityPercent}%",
        value = settings.widgetOpacityPercent.toFloat(),
        range = 60f..100f,
        steps = 7,
        onValueChangeFinished = { v -> onUpdate { it.copy(widgetOpacityPercent = v.roundToInt()) } }
    )
    SettingDropdownRow(
        title = "前台自动刷新",
        hint = "打开日笺时的自动同步间隔",
        options = listOf(
            15 to "15 秒",
            30 to "30 秒",
            60 to "1 分钟",
            180 to "3 分钟",
            300 to "5 分钟"
        ),
        selectedValue = settings.foregroundPollSeconds,
        onSelect = { sec -> onUpdate { it.copy(foregroundPollSeconds = sec) } }
    )
    SettingDropdownRow(
        title = "后台定时同步",
        hint = "桌面小组件和锁屏提醒的后台周期同步",
        options = listOf(
            15 to "每 15 分钟",
            30 to "每 30 分钟",
            60 to "每 1 小时"
        ),
        selectedValue = settings.syncIntervalMinutes,
        onSelect = { min -> onUpdate { it.copy(syncIntervalMinutes = min) } }
    )

    Spacer(Modifier.height(14.dp))
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Color(0xFFF3F8FA),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "数据备份与回收站",
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = BayColors.Ink
            )
            Text(
                text = "支持一键恢复误删事项，以及无损导出 JSON / 通用日历 (.ics)。",
                fontSize = 12.sp,
                color = BayColors.Muted
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                BayPillButton(
                    text = "回收站 ($deletedCount)",
                    onClick = onOpenTrash,
                    modifier = Modifier.weight(1f)
                )
                BayPillButton(
                    text = "导出 JSON",
                    onClick = onExportJson,
                    modifier = Modifier.weight(1f)
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                BayPillButton(
                    text = "导出日历 (.ics)",
                    onClick = onExportIcs,
                    modifier = Modifier.weight(1f)
                )
                BayPillButton(
                    text = "导入 JSON 恢复",
                    onClick = onImportJson,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun CheckItemRow(
    label: String,
    ok: Boolean,
    actionLabel: String,
    onAction: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = if (ok) "✓  $label" else "!  $label",
            fontSize = 13.sp,
            color = if (ok) BayColors.StatusOk else BayColors.Hot,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f)
        )
        BayPillButton(text = actionLabel, onClick = onAction)
    }
}

@Composable
private fun SettingToggleRow(
    title: String,
    hint: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, color = BayColors.Ink, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(2.dp))
            Text(hint, fontSize = 12.sp, color = BayColors.Muted)
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = BayColors.Accent,
                uncheckedThumbColor = Color.White,
                uncheckedTrackColor = Color(0xFFBCCCD1),
                uncheckedBorderColor = Color.Transparent
            )
        )
    }
    HorizontalDivider(color = Color(0xFFE4EDF0))
}

@Composable
private fun <T> SettingDropdownRow(
    title: String,
    hint: String,
    options: List<Pair<T, String>>,
    selectedValue: T,
    onSelect: (T) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val currentLabel = options.firstOrNull { it.first == selectedValue }?.second ?: ""
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, color = BayColors.Ink, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(2.dp))
            Text(hint, fontSize = 12.sp, color = BayColors.Muted)
        }
        Spacer(Modifier.width(10.dp))
        Box {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(9.dp))
                    .background(BayColors.ChipBg)
                    .clickable { expanded = true }
                    .padding(horizontal = 12.dp, vertical = 7.dp)
            ) {
                Text(
                    text = "$currentLabel  ▾",
                    fontSize = 13.sp,
                    color = BayColors.Accent,
                    fontWeight = FontWeight.Medium
                )
            }
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                modifier = Modifier.background(BayColors.Bg)
            ) {
                options.forEach { (value, label) ->
                    DropdownMenuItem(
                        text = { Text(label, color = BayColors.Ink) },
                        onClick = {
                            expanded = false
                            onSelect(value)
                        }
                    )
                }
            }
        }
    }
    HorizontalDivider(color = Color(0xFFE4EDF0))
}

@Composable
private fun SettingSliderRow(
    title: String,
    hint: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    onValueChangeFinished: (Float) -> Unit
) {
    var sliderVal by remember(value) { mutableStateOf(value) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontSize = 15.sp, color = BayColors.Ink, fontWeight = FontWeight.Medium)
            Spacer(Modifier.weight(1f))
            Text(valueText, fontSize = 13.sp, color = BayColors.Accent, fontWeight = FontWeight.Bold)
        }
        Text(hint, fontSize = 12.sp, color = BayColors.Muted)
        Slider(
            value = sliderVal,
            onValueChange = { sliderVal = it },
            onValueChangeFinished = { onValueChangeFinished(sliderVal) },
            valueRange = range,
            steps = steps,
            colors = SliderDefaults.colors(
                thumbColor = BayColors.Accent,
                activeTrackColor = Color(0xFF42949D),
                inactiveTrackColor = Color(0xFFD6E5EB)
            )
        )
    }
    HorizontalDivider(color = Color(0xFFE4EDF0))
}
