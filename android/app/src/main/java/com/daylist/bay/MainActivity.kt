package com.daylist.bay

import android.Manifest
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.view.DragEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.daylist.bay.ui.MainViewModel
import com.daylist.bay.ui.components.TimedAddDialog
import com.daylist.bay.ui.screens.MainScreen
import com.daylist.bay.ui.screens.SettingsSheet
import com.daylist.bay.ui.screens.SharedTextSheet
import com.daylist.bay.ui.screens.SyncConnectSheet
import com.daylist.bay.ui.screens.TaskDetailSheet
import com.daylist.bay.ui.screens.TrashSheet
import com.daylist.bay.ui.theme.DayListBayTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()
    private var pendingClipboardImport = false

    private val requestNotifLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {}

    private val exportJsonLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            runCatching {
                val payload = viewModel.exportJson()
                withContext(Dispatchers.IO) {
                    contentResolver.openOutputStream(uri)?.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                }
            }.onSuccess {
                Toast.makeText(this@MainActivity, "已导出 JSON 备份", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(this@MainActivity, "导出失败：${it.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private val exportIcsLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/calendar")
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            runCatching {
                val payload = viewModel.exportIcs()
                withContext(Dispatchers.IO) {
                    contentResolver.openOutputStream(uri)?.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                }
            }.onSuccess {
                Toast.makeText(this@MainActivity, "已导出通用日历 (.ics)", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(this@MainActivity, "导出失败：${it.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private val importJsonLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            val res = runCatching {
                val raw = withContext(Dispatchers.IO) {
                    contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                }
                viewModel.importJson(raw).getOrThrow()
            }
            res.onSuccess { (added, updated) ->
                Toast.makeText(this@MainActivity, "导入成功：新增 $added 条，更新 $updated 条", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(this@MainActivity, "导入失败：${it.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            ),
            navigationBarStyle = SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            )
        )

        handleLaunchIntent(intent)
        attachDragDropListener()
        registerClipboardShortcut()
        maybeRequestNotificationsOnce()

        setContent {
            val settings by viewModel.settingsFlow.collectAsState()
            val isDark = when (settings.themeMode) {
                1 -> false
                2 -> true
                else -> isSystemInDarkTheme()
            }
            LaunchedEffect(isDark) {
                val barStyle = if (isDark) {
                    SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(
                        android.graphics.Color.TRANSPARENT,
                        android.graphics.Color.TRANSPARENT
                    )
                }
                enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
            }

            DayListBayTheme(darkTheme = isDark) {
                val state by viewModel.uiState.collectAsState()
                val allTasks by viewModel.allTasks.collectAsState()
                val deletedTasks by viewModel.deletedTasks.collectAsState()

                MainScreen(
                    state = state,
                    onRefresh = viewModel::syncNow,
                    onToggleSearch = viewModel::toggleSearch,
                    onSearchQueryChange = viewModel::setSearchQuery,
                    onSearchFilterChange = viewModel::setSearchFilter,
                    onOpenSync = viewModel::openSyncSheet,
                    onOpenSettings = viewModel::openSettings,
                    onToggleComplete = viewModel::toggleComplete,
                    onTogglePin = viewModel::togglePin,
                    onDeleteTask = viewModel::deleteTask,
                    onOpenDetail = viewModel::openTaskDetail,
                    onToggleHistory = viewModel::toggleHistory,
                    onUndo = viewModel::undoLastComplete,
                    onQuickInputChange = viewModel::onQuickInputChange,
                    onIgnoreRecognizedDate = viewModel::ignoreRecognizedDate,
                    onOpenTimedAdd = viewModel::openTimedAdd,
                    onSubmitQuickAdd = viewModel::submitQuickAdd,
                    onAcceptClipboard = {
                        viewModel.acceptClipboardBanner()?.let { persistLastClipHash(it) }
                    },
                    onDismissClipboard = {
                        viewModel.dismissClipboardBanner()?.let { persistLastClipHash(it) }
                    },
                    onDismissFeedback = viewModel::dismissFeedback
                )

                val detailTask = state.selectedTaskUid?.let { uid ->
                    allTasks.firstOrNull { it.uid == uid }
                }
                if (detailTask != null) {
                    TaskDetailSheet(
                        task = detailTask,
                        defaultLeadMinutes = state.settings.defaultLeadMinutes,
                        onSave = viewModel::saveTaskDetail,
                        onDelete = viewModel::deleteTask,
                        onDismiss = viewModel::closeTaskDetail
                    )
                }

                if (state.showTimedAddSheet) {
                    TimedAddDialog(
                        initialText = state.quickInput,
                        initialRecognized = state.recognizedDate,
                        onDismiss = viewModel::closeTimedAdd,
                        onConfirm = viewModel::addTimedTask
                    )
                }

                state.sharedDraft?.let { draft ->
                    SharedTextSheet(
                        draft = draft,
                        onConfirm = viewModel::confirmSharedDraft,
                        onDismiss = viewModel::dismissSharedDraft
                    )
                }

                if (state.showTrashSheet) {
                    TrashSheet(
                        deletedTasks = deletedTasks,
                        onRestore = viewModel::restoreTask,
                        onDismiss = viewModel::closeTrashSheet
                    )
                }

                if (state.showSettingsSheet) {
                    SettingsSheet(
                        settings = state.settings,
                        deletedCount = state.deletedCount,
                        onUpdate = viewModel::updateSettings,
                        onRequestNotificationPermission = ::requestNotificationPermission,
                        onOpenTrash = {
                            viewModel.closeSettings()
                            viewModel.openTrashSheet()
                        },
                        onExportJson = {
                            exportJsonLauncher.launch("DayListBay-backup-${LocalDate.now()}.json")
                        },
                        onExportIcs = {
                            exportIcsLauncher.launch("DayListBay-${LocalDate.now()}.ics")
                        },
                        onImportJson = {
                            importJsonLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                        },
                        onDismiss = viewModel::closeSettings
                    )
                }

                if (state.showSyncSheet) {
                    SyncConnectSheet(
                        initialConfig = viewModel.readSyncConfig(),
                        onPairByQr = viewModel::pairByQr,
                        onRegisterRelay = viewModel::registerRelay,
                        onLoginRelay = viewModel::loginRelay,
                        onSaveWebDav = viewModel::saveWebDav,
                        onSwitchOffline = viewModel::switchOffline,
                        onListDevices = viewModel::listDevices,
                        onRevokeDevice = viewModel::revokeDevice,
                        onDismiss = viewModel::closeSyncSheet
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLaunchIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        viewModel.setForegroundActive(true)
    }

    override fun onStop() {
        viewModel.setForegroundActive(false)
        super.onStop()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            handleClipboardOnFocus()
        }
    }

    private fun uiOncePrefs() = getSharedPreferences("daylist_ui_once", MODE_PRIVATE)

    private fun persistLastClipHash(hash: String) {
        uiOncePrefs().edit().putString("last_clip_hash", hash).apply()
    }

    private fun handleClipboardOnFocus() {
        val cm = getSystemService(ClipboardManager::class.java) ?: return
        val text = runCatching {
            cm.primaryClip?.takeIf { it.itemCount > 0 }
                ?.getItemAt(0)?.coerceToText(this)?.toString()?.trim().orEmpty()
        }.getOrDefault("")

        if (pendingClipboardImport) {
            pendingClipboardImport = false
            if (text.isNotBlank()) {
                persistLastClipHash("${text.length}_${text.hashCode()}")
                viewModel.receiveSharedText(text)
            } else {
                Toast.makeText(this, "剪贴板里还没有文字", Toast.LENGTH_SHORT).show()
            }
            return
        }

        if (text.length in 4..1500) {
            val hash = "${text.length}_${text.hashCode()}"
            if (uiOncePrefs().getString("last_clip_hash", null) != hash) {
                viewModel.offerClipboardText(text, hash)
            }
        }
    }

    private fun registerClipboardShortcut() {
        runCatching {
            val sm = getSystemService(ShortcutManager::class.java) ?: return
            val shortcutIntent = Intent(this, MainActivity::class.java).apply {
                action = ACTION_IMPORT_CLIPBOARD
            }
            val info = ShortcutInfo.Builder(this, "clipboard_import")
                .setShortLabel("剪贴板建待办")
                .setLongLabel("从剪贴板新建待办")
                .setIcon(Icon.createWithResource(this, R.mipmap.ic_launcher))
                .setIntent(shortcutIntent)
                .build()
            sm.dynamicShortcuts = listOf(info)
        }
    }

    private fun attachDragDropListener() {
        window.decorView.setOnDragListener { _, event ->
            when (event.action) {
                DragEvent.ACTION_DRAG_STARTED -> {
                    val desc = event.clipDescription
                    desc?.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) == true ||
                        desc?.hasMimeType(ClipDescription.MIMETYPE_TEXT_HTML) == true
                }
                DragEvent.ACTION_DROP -> {
                    val clip = event.clipData ?: return@setOnDragListener false
                    val parts = buildList {
                        for (i in 0 until clip.itemCount) {
                            val txt = clip.getItemAt(i)?.coerceToText(this@MainActivity)?.toString()?.trim()
                            if (!txt.isNullOrBlank()) add(txt)
                        }
                    }
                    val dropped = parts.joinToString("\n")
                    if (dropped.isNotBlank()) {
                        viewModel.receiveSharedText(dropped)
                        true
                    } else {
                        false
                    }
                }
                DragEvent.ACTION_DRAG_ENDED -> true
                else -> true
            }
        }
    }

    private fun handleLaunchIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.action == Intent.ACTION_SEND && intent.type?.startsWith("text/") == true) {
            val subject = intent.getCharSequenceExtra(Intent.EXTRA_SUBJECT)?.toString()?.trim().orEmpty()
            var shared = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.trim().orEmpty()
            if (shared.isEmpty()) {
                shared = intent.clipData?.takeIf { it.itemCount > 0 }
                    ?.getItemAt(0)?.coerceToText(this)?.toString()?.trim().orEmpty()
            }
            val merged = when {
                subject.isNotEmpty() && shared.isNotEmpty() && !shared.contains(subject) -> "$subject\n$shared"
                shared.isNotEmpty() -> shared
                else -> subject
            }
            if (merged.isNotBlank()) {
                viewModel.receiveSharedText(merged)
                intent.removeExtra(Intent.EXTRA_TEXT)
                intent.removeExtra(Intent.EXTRA_SUBJECT)
                intent.clipData = null
                return
            }
        }
        if (intent.action == Intent.ACTION_PROCESS_TEXT) {
            val selected = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()?.trim().orEmpty()
            if (selected.isNotBlank()) {
                viewModel.receiveSharedText(selected)
                intent.removeExtra(Intent.EXTRA_PROCESS_TEXT)
                return
            }
        }
        if (intent.action == ACTION_IMPORT_CLIPBOARD) {
            pendingClipboardImport = true
            intent.action = Intent.ACTION_MAIN
            if (hasWindowFocus()) {
                window.decorView.post { handleClipboardOnFocus() }
            }
            return
        }
        val openUid = intent.getStringExtra(EXTRA_OPEN_TASK_UID)
        if (!openUid.isNullOrBlank()) {
            viewModel.openTaskDetail(openUid)
            intent.removeExtra(EXTRA_OPEN_TASK_UID)
            return
        }
        if (intent.getBooleanExtra(EXTRA_FOCUS_QUICK_ADD, false)) {
            viewModel.triggerQuickAddFocus()
            intent.removeExtra(EXTRA_FOCUS_QUICK_ADD)
        }
    }

    private fun maybeRequestNotificationsOnce() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val prefs = getSharedPreferences("daylist_ui_once", MODE_PRIVATE)
            if (!prefs.getBoolean("asked_notif", false)) {
                prefs.edit().putBoolean("asked_notif", true).apply()
                requestNotificationPermission()
            }
        }
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) requestNotifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    companion object {
        const val EXTRA_OPEN_TASK_UID = "com.daylist.bay.EXTRA_OPEN_TASK_UID"
        const val EXTRA_FOCUS_QUICK_ADD = "com.daylist.bay.EXTRA_FOCUS_QUICK_ADD"
        const val ACTION_IMPORT_CLIPBOARD = "com.daylist.bay.ACTION_IMPORT_CLIPBOARD"
    }
}
