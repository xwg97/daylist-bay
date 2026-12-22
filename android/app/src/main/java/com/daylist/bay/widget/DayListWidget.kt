package com.daylist.bay.widget

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.background
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.state.GlanceStateDefinition
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.daylist.bay.DayListApp
import com.daylist.bay.MainActivity
import com.daylist.bay.R
import com.daylist.bay.data.local.TaskEntity
import com.daylist.bay.data.prefs.UserSettings
import com.daylist.bay.domain.GroupedTasks
import com.daylist.bay.domain.TaskGrouping
import com.daylist.bay.sync.SyncWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * Resizable Bay-style Home Screen Widget tailored for OriginOS 7.
 * Observes Room & DataStore flows directly inside `provideContent` so pinning,
 * editing, completing, and opacity adjustments reflect immediately without stale snapshots.
 */
class DayListWidget : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Exact
    override val stateDefinition: GlanceStateDefinition<*> = PreferencesGlanceStateDefinition

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val app = context.applicationContext as DayListApp
        val (initialTasks, initialSettings) = withContext(Dispatchers.IO) {
            app.database.taskDao().getAllActive() to app.prefs.getSettings()
        }

        provideContent {
            // Read refresh nonce so explicit widget state bumps always recompose
            val widgetPrefs = currentState<Preferences>()
            val refreshNonce = widgetPrefs[REFRESH_NONCE_KEY] ?: 0L

            val taskFlow = androidx.compose.runtime.remember(app) { app.database.taskDao().observeAll() }
            val tasks by taskFlow.collectAsState(initial = initialTasks)
            val settings by app.prefs.settingsFlow.collectAsState(initial = initialSettings)
            val isCloud = app.prefs.readSyncConfig().isCloudActive

            val today = LocalDate.now()
            val now = LocalDateTime.now()
            val grouped = TaskGrouping.group(tasks, settings, today)

            // Reference refreshNonce so Glance tracks the state key cleanly
            if (refreshNonce >= 0L) {
                DayListWidgetContent(
                    context = context,
                    grouped = grouped,
                    settings = settings,
                    isCloud = isCloud,
                    today = today,
                    now = now
                )
            }
        }
    }

    companion object {
        val PARAM_TASK_UID = ActionParameters.Key<String>("task_uid")
        private val REFRESH_NONCE_KEY = longPreferencesKey("refresh_nonce")

        suspend fun refreshAll(context: Context) {
            runCatching {
                val appCtx = context.applicationContext
                val manager = GlanceAppWidgetManager(appCtx)
                val ids = android.appwidget.AppWidgetManager.getInstance(appCtx)
                    .getAppWidgetIds(android.content.ComponentName(appCtx, DayListWidgetReceiver::class.java))
                    .map { manager.getGlanceIdBy(it) }
                val nonce = System.currentTimeMillis()
                val widget = DayListWidget()
                for (gid in ids) {
                    updateAppWidgetState(appCtx, PreferencesGlanceStateDefinition, gid) { prefs ->
                        prefs.toMutablePreferences().apply {
                            this[REFRESH_NONCE_KEY] = nonce
                        }
                    }
                    widget.update(appCtx, gid)
                }
            }
        }
    }
}

@Composable
private fun DayListWidgetContent(
    context: Context,
    grouped: GroupedTasks,
    settings: UserSettings,
    isCloud: Boolean,
    today: LocalDate,
    now: LocalDateTime
) {
    val size = LocalSize.current
    val compactWidth = size.width < 220.dp
    val compactHeight = size.height < 168.dp
    val showBottomBar = size.height >= 265.dp && !compactWidth

    val opacity = (settings.widgetOpacityPercent.coerceIn(60, 100) / 100f)
    val isDark = when (settings.themeMode) {
        1 -> false
        2 -> true
        else -> (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }
    val bgCard = (if (isDark) Color(0xFF0F1B24) else Color(0xFFFBFDFE)).copy(alpha = opacity)
    val ink = if (isDark) Color(0xFFE5F1F6) else Color(0xFF18354C)
    val accent = if (isDark) Color(0xFF39A8B8) else Color(0xFF146C80)
    val muted = if (isDark) Color(0xFF8AA5B5) else Color(0xFF577080)
    val hot = if (isDark) Color(0xFFEE7A64) else Color(0xFFB54D37)
    val pinnedColor = if (isDark) Color(0xFF56C8D6) else Color(0xFF126E78)
    val dividerColor = if (isDark) Color(0xFF1D313F) else Color(0xFFE6EEF1)
    val headerSub = if (isDark) Color(0xFFA6C3D2) else Color(0xFF3A6173)
    val pinnedPillBg = if (isDark) Color(0xFF1A3440) else Color(0xFFDDF0F2)
    val refreshPillBg = if (isDark) Color(0x50162632) else Color(0x70FFFFFF)
    val bottomBarBg = (if (isDark) Color(0xFF162632) else Color(0xFFEFF5F8)).copy(alpha = (opacity + 0.05f).coerceAtMost(1f))
    val bottomBarFg = if (isDark) Color(0xFF8AA5B5) else Color(0xFF7B95A3)

    val headerHeightDp = when {
        compactHeight -> 50.dp
        compactWidth -> 58.dp
        else -> 78.dp
    }

    val headerBitmap = BaySceneBitmapRenderer.renderHeader(
        widthPx = (size.width.value * 2.4f).toInt().coerceIn(320, 960),
        heightPx = (headerHeightDp.value * 2.4f).toInt().coerceIn(110, 240),
        opacityPercent = settings.widgetOpacityPercent,
        dark = isDark
    )

    val openMainIntent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        data = Uri.parse("daylist://home")
    }
    val openQuickAddIntent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        putExtra(MainActivity.EXTRA_FOCUS_QUICK_ADD, true)
        data = Uri.parse("daylist://quick_add")
    }

    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .cornerRadius(20.dp)
            .background(bgCard)
    ) {
        // Bay Sunrise header bar
        Box(
            modifier = GlanceModifier
                .fillMaxWidth()
                .height(headerHeightDp)
        ) {
            Image(
                provider = ImageProvider(headerBitmap),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = GlanceModifier.fillMaxSize()
            )

            Row(
                modifier = GlanceModifier
                    .fillMaxSize()
                    .padding(
                        horizontal = if (compactWidth) 10.dp else 14.dp,
                        vertical = if (compactHeight) 6.dp else 10.dp
                    ),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = GlanceModifier
                        .defaultWeight()
                        .clickable(actionStartActivity(openMainIntent))
                ) {
                    if (compactHeight || compactWidth) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "${today.monthValue}月${today.dayOfMonth}日",
                                style = TextStyle(
                                    color = ColorProvider(ink),
                                    fontSize = if (compactWidth) 15.sp else 17.sp,
                                    fontWeight = FontWeight.Bold
                                ),
                                maxLines = 1
                            )
                            Spacer(GlanceModifier.width(6.dp))
                            Text(
                                text = "${grouped.visiblePendingCount}项",
                                style = TextStyle(
                                    color = ColorProvider(headerSub),
                                    fontSize = 11.sp
                                ),
                                maxLines = 1
                            )
                        }
                    } else {
                        Text(
                            text = "日笺",
                            style = TextStyle(
                                color = ColorProvider(accent),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            ),
                            maxLines = 1
                        )
                        Text(
                            text = "${today.monthValue}月${today.dayOfMonth}日",
                            style = TextStyle(
                                color = ColorProvider(ink),
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold
                            ),
                            maxLines = 1
                        )
                        Text(
                            text = "${TaskGrouping.formatChineseWeekday(today)}  ·  ${grouped.visiblePendingCount} 项待办",
                            style = TextStyle(
                                color = ColorProvider(headerSub),
                                fontSize = 11.sp
                            ),
                            maxLines = 1
                        )
                    }
                }

                // Refresh button
                if (isCloud) {
                    Box(
                        modifier = GlanceModifier
                            .size(30.dp)
                            .cornerRadius(9.dp)
                            .background(refreshPillBg)
                            .clickable(actionRunCallback<SyncWidgetAction>()),
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            provider = ImageProvider(R.drawable.ic_widget_refresh),
                            contentDescription = "刷新",
                            modifier = GlanceModifier.size(16.dp)
                        )
                    }
                    Spacer(GlanceModifier.width(6.dp))
                }

                // Quick add '+' button
                Box(
                    modifier = GlanceModifier
                        .size(30.dp)
                        .cornerRadius(9.dp)
                        .background(accent)
                        .clickable(actionStartActivity(openQuickAddIntent)),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        provider = ImageProvider(R.drawable.ic_widget_add),
                        contentDescription = "新增待办",
                        modifier = GlanceModifier.size(16.dp)
                    )
                }
            }
        }

        // Scrollable pending task list (keep right gutter clear of Android ListView scrollbar)
        val hasPending = grouped.thisWeek.isNotEmpty() || grouped.todo.isNotEmpty()
        if (!hasPending) {
            Box(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .defaultWeight()
                    .clickable(actionStartActivity(openMainIntent))
                    .padding(12.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "今天没有待办事项",
                    style = TextStyle(
                        color = ColorProvider(muted),
                        fontSize = 13.sp
                    )
                )
            }
        } else {
            LazyColumn(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .defaultWeight()
                    .padding(start = if (compactWidth) 8.dp else 12.dp, end = 2.dp)
            ) {
                if (grouped.thisWeek.isNotEmpty()) {
                    item {
                        WidgetGroupHeader(title = "本周", count = grouped.thisWeek.size, accent = accent, muted = muted)
                    }
                    items(grouped.thisWeek, itemId = { it.uid.hashCode().toLong() }) { task ->
                        WidgetTaskRow(
                            context = context,
                            task = task,
                            today = today,
                            now = now,
                            compactWidth = compactWidth,
                            compactHeight = compactHeight,
                            ink = ink,
                            pinnedColor = pinnedColor,
                            pinnedPillBg = pinnedPillBg,
                            muted = muted,
                            hot = hot,
                            dividerColor = dividerColor
                        )
                    }
                }

                if (grouped.todo.isNotEmpty()) {
                    item {
                        WidgetGroupHeader(
                            title = "未完成",
                            count = grouped.todo.size,
                            accent = accent,
                            muted = muted,
                            topSpace = grouped.thisWeek.isNotEmpty()
                        )
                    }
                    items(grouped.todo, itemId = { it.uid.hashCode().toLong() }) { task ->
                        WidgetTaskRow(
                            context = context,
                            task = task,
                            today = today,
                            now = now,
                            compactWidth = compactWidth,
                            compactHeight = compactHeight,
                            ink = ink,
                            pinnedColor = pinnedColor,
                            pinnedPillBg = pinnedPillBg,
                            muted = muted,
                            hot = hot,
                            dividerColor = dividerColor
                        )
                    }
                }

                item { Spacer(GlanceModifier.height(6.dp)) }
            }
        }

        // Expanded widget height: show subtle quick-add footer bar mirroring Windows Bay2
        if (showBottomBar) {
            Box(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 10.dp)
            ) {
                Row(
                    modifier = GlanceModifier
                        .fillMaxWidth()
                        .height(34.dp)
                        .cornerRadius(11.dp)
                        .background(bottomBarBg)
                        .clickable(actionStartActivity(openQuickAddIntent))
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "添加待办…",
                        style = TextStyle(
                            color = ColorProvider(bottomBarFg),
                            fontSize = 12.sp
                        ),
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun WidgetGroupHeader(
    title: String,
    count: Int,
    accent: Color,
    muted: Color,
    topSpace: Boolean = false
) {
    Row(
        modifier = GlanceModifier
            .fillMaxWidth()
            .padding(top = if (topSpace) 6.dp else 2.dp, bottom = 2.dp, start = 2.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = TextStyle(
                color = ColorProvider(accent),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
        )
        Spacer(GlanceModifier.width(6.dp))
        Text(
            text = count.toString(),
            style = TextStyle(
                color = ColorProvider(muted),
                fontSize = 11.sp
            )
        )
    }
}

@Composable
private fun WidgetTaskRow(
    context: Context,
    task: TaskEntity,
    today: LocalDate,
    now: LocalDateTime,
    compactWidth: Boolean,
    compactHeight: Boolean,
    ink: Color,
    pinnedColor: Color,
    pinnedPillBg: Color,
    muted: Color,
    hot: Color,
    dividerColor: Color
) {
    val openDetailIntent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        putExtra(MainActivity.EXTRA_OPEN_TASK_UID, task.uid)
        data = Uri.parse("daylist://task/${task.uid}")
    }

    val checkDrawable = when (task.priority) {
        1 -> R.drawable.ic_widget_check_high
        5 -> R.drawable.ic_widget_check_medium
        9 -> R.drawable.ic_widget_check_low
        else -> R.drawable.ic_widget_check_default
    }

    val rawStamp = TaskGrouping.formatRowStamp(task, today)
    val stamp = if (compactWidth && rawStamp.contains("  ")) {
        rawStamp.substringBefore("  ")
    } else {
        rawStamp
    }
    val overdue = TaskGrouping.isOverdue(task, now)

    Column(
        modifier = GlanceModifier
            .fillMaxWidth()
            .padding(end = 12.dp) // Leave clear space so scrollbar never overlaps timestamps
    ) {
        Row(
            modifier = GlanceModifier
                .fillMaxWidth()
                .padding(vertical = if (compactHeight) 5.dp else 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = GlanceModifier
                    .size(26.dp)
                    .clickable(
                        actionRunCallback<CompleteTaskAction>(
                            actionParametersOf(DayListWidget.PARAM_TASK_UID to task.uid)
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    provider = ImageProvider(checkDrawable),
                    contentDescription = "完成",
                    modifier = GlanceModifier.size(18.dp)
                )
            }

            Spacer(GlanceModifier.width(6.dp))

            if (task.pinned) {
                Box(
                    modifier = GlanceModifier
                        .cornerRadius(5.dp)
                        .background(pinnedPillBg)
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                        .clickable(actionStartActivity(openDetailIntent))
                ) {
                    Text(
                        text = "置顶",
                        style = TextStyle(
                            color = ColorProvider(pinnedColor),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        maxLines = 1
                    )
                }
                Spacer(GlanceModifier.width(5.dp))
            }

            Text(
                text = task.summary.replace("\n", " "),
                style = TextStyle(
                    color = ColorProvider(if (task.pinned) pinnedColor else ink),
                    fontSize = if (compactWidth) 13.sp else 14.sp,
                    fontWeight = if (task.pinned) FontWeight.Bold else FontWeight.Normal
                ),
                maxLines = 1,
                modifier = GlanceModifier
                    .defaultWeight()
                    .clickable(actionStartActivity(openDetailIntent))
            )

            if (stamp.isNotEmpty()) {
                Spacer(GlanceModifier.width(6.dp))
                Text(
                    text = stamp,
                    style = TextStyle(
                        color = ColorProvider(if (overdue) hot else muted),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    maxLines = 1,
                    modifier = GlanceModifier.clickable(actionStartActivity(openDetailIntent))
                )
            }
        }

        Box(
            modifier = GlanceModifier
                .fillMaxWidth()
                .padding(start = 30.dp)
                .height(0.8.dp)
                .background(dividerColor)
        ) {}
    }
}

class CompleteTaskAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        val uid = parameters[DayListWidget.PARAM_TASK_UID] ?: return
        val app = context.applicationContext as? DayListApp ?: return
        app.repository.completeTaskFromBackground(uid)
        SyncWorker.enqueueImmediate(context)
    }
}

class SyncWidgetAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        val app = context.applicationContext as? DayListApp ?: return
        app.repository.syncNow()
        DayListWidget.refreshAll(context)
    }
}

class DayListWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = DayListWidget()

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        (context.applicationContext as DayListApp).updateRealtimeDemand(true)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        (context.applicationContext as DayListApp).updateRealtimeDemand(false)
    }
}
